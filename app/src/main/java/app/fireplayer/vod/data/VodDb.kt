package app.fireplayer.vod.data

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.fireplayer.vod.EpisodeRef
import app.fireplayer.vod.Kind
import org.json.JSONObject

/**
 * Films & Shows storage (`vod.db`), this TV only: the user's library (My List, watched marks, where playback stopped)
 * and the TMDB → IMDb ids Top 10 has learnt. Opened by the main app process only. Library rows are never deleted:
 * leaving a list flips a flag with its time, so a sync could be added later.
 *
 * Version 2 (the title page) adds `episode_progress`, where playback of each episode stopped. A single episode's watched
 * mark is a `watched` row with the episode's id ("tt…:S:E", kind series), so no other table changes: the upgrade from
 * version 1 only creates the new table, and My List, watched marks and Continue Watching stay as they were.
 *
 * Version 3 (sources and playback) adds `last_release`: the release each film or episode last played from, as info hash
 * + file index + add-on name (never a link). The upgrade only creates that table. Its rows are deleted when forgotten
 * (the title left Continue Watching): what a resume plays, not a list to sync. A copy whose add-on gave no info hash is
 * kept in the same columns, its key ([app.fireplayer.vod.sources.CopyKey]) as the hash and -1 as the file index: no
 * schema change, and a version that knows no such key reads no release from it ([app.fireplayer.vod.ReleaseKey.of]).
 *
 * A profile other than the first has its own file of the same schema ([app.fireplayer.profiles.ProfileRules.vodDbName]):
 * only the name differs.
 *
 * Kids profiles' ratings ([RatingStore]) are kept in the first profile's file, in `title_rating`, made the first time
 * one is kept (`IF NOT EXISTS`, no new version: an older FirePlayer never looks at it, and a TV with no kids profile
 * never has it).
 */
class VodDb(context: Context, name: String = "vod.db") :
    SQLiteOpenHelper(context, name, null, VERSION), LibraryStore, IdStore, RatingStore {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE my_list(kind TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, at INTEGER NOT NULL, " +
                "in_list INTEGER NOT NULL, PRIMARY KEY(kind, id)) WITHOUT ROWID",
        )
        db.execSQL(
            "CREATE TABLE watched(kind TEXT NOT NULL, id TEXT NOT NULL, at INTEGER NOT NULL, watched INTEGER NOT NULL, " +
                "PRIMARY KEY(kind, id)) WITHOUT ROWID",
        )
        // One row per title: a series' row is about its latest episode.
        db.execSQL(
            "CREATE TABLE progress(kind TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, season INTEGER, " +
                "episode INTEGER, episode_name TEXT, position INTEGER NOT NULL, duration INTEGER NOT NULL, " +
                "at INTEGER NOT NULL, hidden INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(kind, id)) WITHOUT ROWID",
        )
        // imdb is "" for "TMDB had none" (kept a short while, see IdMap).
        db.execSQL(
            "CREATE TABLE tmdb_imdb(kind TEXT NOT NULL, tmdb INTEGER NOT NULL, imdb TEXT NOT NULL, at INTEGER NOT NULL, " +
                "PRIMARY KEY(kind, tmdb)) WITHOUT ROWID",
        )
        db.execSQL(CREATE_EPISODE_PROGRESS)
        db.execSQL(CREATE_LAST_RELEASE)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 1 → 2: where each episode stopped. Nothing else changes.
        if (oldVersion < 2) db.execSQL(CREATE_EPISODE_PROGRESS)
        // 2 → 3: the release each film or episode last played from.
        if (oldVersion < 3) db.execSQL(CREATE_LAST_RELEASE)
    }

    /** Each time it's opened: ids learnt more than [IdMap.HIT_KEPT_MS] ago go (TMDB's 6-month limit). */
    override fun onOpen(db: SQLiteDatabase) {
        if (db.isReadOnly) return
        val before = System.currentTimeMillis() - IdMap.HIT_KEPT_MS
        if (before > 0) runCatching { db.delete("tmdb_imdb", "at < ?", arrayOf(before.toString())) }
    }

    // ---- LibraryStore ----

    override fun load(): LibraryStore.Saved {
        val db = readableDatabase
        val listed = db.rawQuery("SELECT title, at, in_list FROM my_list", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val title = parseTitle(c.getString(0)) ?: continue
                    add(Listed(title, c.getLong(1), c.getInt(2) != 0))
                }
            }
        }
        val watched = db.rawQuery("SELECT kind, id, at, watched FROM watched", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val kind = kindOf(c.getString(0)) ?: continue
                    add(Watched(kind, c.getString(1), c.getLong(2), c.getInt(3) != 0))
                }
            }
        }
        val progress = db.rawQuery(
            "SELECT title, season, episode, episode_name, position, duration, at, hidden FROM progress", null,
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val title = parseTitle(c.getString(0)) ?: continue
                    val episode = if (c.isNull(1) || c.isNull(2)) null else EpisodeRef(c.getInt(1), c.getInt(2), c.getString(3))
                    add(Progress(title, episode, c.getLong(4), c.getLong(5), c.getLong(6), c.getInt(7) != 0))
                }
            }
        }
        val positions = db.rawQuery("SELECT id, position, duration, at FROM episode_progress", null).use { c ->
            buildList {
                while (c.moveToNext()) add(EpisodePosition(c.getString(0), c.getLong(1), c.getLong(2), c.getLong(3)))
            }
        }
        val releases = db.rawQuery("SELECT kind, id, addon, hash, file_idx, at FROM last_release", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val kind = kindOf(c.getString(0)) ?: continue
                    add(ReleaseRow(kind, c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getLong(5)))
                }
            }
        }
        return LibraryStore.Saved(listed, watched, progress, positions, releases)
    }

    override fun saveListed(l: Listed) {
        writableDatabase.insertWithOnConflict("my_list", null, ContentValues().apply {
            put("kind", l.title.kind.type)
            put("id", l.title.id)
            put("title", TitleJson.write(l.title).toString())
            put("at", l.at)
            put("in_list", if (l.inList) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun saveWatched(w: Watched) {
        writableDatabase.insertWithOnConflict("watched", null, watchedValues(w, ContentValues()), SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * One transaction for all of them: "Mark watched up to here" on a long show is hundreds of rows, a mark unwatched
     * also clears positions and a Continue Watching record, playback writes its record with a position and a mark. One
     * commit instead of one per row (each a journal sync on the TV's flash).
     */
    override fun saveAll(change: LibraryStore.Change) {
        if (change.isEmpty) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues()
            for (w in change.watched) {
                values.clear()
                db.insertWithOnConflict("watched", null, watchedValues(w, values), SQLiteDatabase.CONFLICT_REPLACE)
            }
            for (p in change.positions) {
                values.clear()
                db.insertWithOnConflict("episode_progress", null, positionValues(p, values), SQLiteDatabase.CONFLICT_REPLACE)
            }
            for (p in change.progress) {
                values.clear()
                db.insertWithOnConflict("progress", null, progressValues(p, values), SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun watchedValues(w: Watched, values: ContentValues) = values.apply {
        put("kind", w.kind.type)
        put("id", w.id)
        put("at", w.at)
        put("watched", if (w.watched) 1 else 0)
    }

    override fun saveEpisodePosition(p: EpisodePosition) {
        writableDatabase.insertWithOnConflict("episode_progress", null, positionValues(p, ContentValues()), SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun positionValues(p: EpisodePosition, values: ContentValues) = values.apply {
        put("id", p.id)
        put("position", p.positionMs)
        put("duration", p.durationMs)
        put("at", p.at)
    }

    override fun saveProgress(p: Progress) {
        writableDatabase.insertWithOnConflict("progress", null, progressValues(p, ContentValues()), SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun progressValues(p: Progress, values: ContentValues) = values.apply {
        put("kind", p.title.kind.type)
        put("id", p.title.id)
        put("title", TitleJson.write(p.title).toString())
        if (p.episode != null) {
            put("season", p.episode.season)
            put("episode", p.episode.episode)
            put("episode_name", p.episode.name)
        } else {
            putNull("season")
            putNull("episode")
            putNull("episode_name")
        }
        put("position", p.positionMs)
        put("duration", p.durationMs)
        put("at", p.at)
        put("hidden", if (p.hidden) 1 else 0)
    }

    override fun saveRelease(r: ReleaseRow) {
        writableDatabase.insertWithOnConflict("last_release", null, ContentValues().apply {
            put("kind", r.kind.type)
            put("id", r.id)
            put("addon", r.addon)
            put("hash", r.hash)
            put("file_idx", r.fileIdx)
            put("at", r.at)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun dropReleases(rows: List<ReleaseRow>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (r in rows) db.delete("last_release", "kind = ? AND id = ?", arrayOf(r.kind.type, r.id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- IdStore ----

    override fun idFor(kind: Kind, tmdbId: Int): Pair<String, Long>? =
        readableDatabase.rawQuery(
            "SELECT imdb, at FROM tmdb_imdb WHERE kind = ? AND tmdb = ?", arrayOf(kind.type, tmdbId.toString()),
        ).use { c -> if (c.moveToFirst()) c.getString(0) to c.getLong(1) else null }

    override fun putIds(kind: Kind, entries: List<Triple<Int, String, Long>>) {
        if (entries.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues()
            for ((tmdb, imdb, at) in entries) {
                values.clear()
                values.put("kind", kind.type)
                values.put("tmdb", tmdb)
                values.put("imdb", imdb)
                values.put("at", at)
                db.insertWithOnConflict("tmdb_imdb", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- RatingStore ----

    /**
     * Whether `title_rating` is there and its old rows went (once while the app runs, before the first rating is kept:
     * on the thread that keeps them, never a reader's).
     */
    @Volatile private var ratingsReady = false

    private fun ensureRatings(): SQLiteDatabase = if (ratingsReady) writableDatabase else makeRatings()

    @Synchronized
    private fun makeRatings(): SQLiteDatabase {
        val db = writableDatabase
        if (ratingsReady) return db
        db.execSQL(CREATE_TITLE_RATING)
        val now = System.currentTimeMillis()
        runCatching {
            db.delete(
                "title_rating",
                "(rating <> '' AND at < ?) OR (rating = '' AND at < ?)",
                arrayOf((now - KidsRules.FOUND_KEPT_MS).toString(), (now - KidsRules.NONE_KEPT_MS).toString()),
            )
        }
        ratingsReady = true
        return db
    }

    /** Whether `title_rating` is there to read: made by the first rating kept, in this run or an earlier one. */
    @Volatile private var ratingsThere = false

    /**
     * A read only, never a write: Glass Home's checks read on the main thread ([app.fireplayer.history.VodContinue]).
     * None before any rating was kept (no table yet); rows kept too long are left to [RatingMap], which doesn't count
     * them, until the next rating kept clears them.
     */
    override fun rating(key: String): Pair<String, Long>? {
        val db = readableDatabase
        if (!ratingsThere) {
            ratingsThere = ratingsReady ||
                DatabaseUtils.queryNumEntries(db, "sqlite_master", "type = 'table' AND name = 'title_rating'") > 0
            if (!ratingsThere) return null
        }
        return db.rawQuery("SELECT rating, at FROM title_rating WHERE key = ?", arrayOf(key))
            .use { c -> if (c.moveToFirst()) c.getString(0) to c.getLong(1) else null }
    }

    override fun putRatings(rows: List<Triple<String, String, Long>>) {
        if (rows.isEmpty()) return
        val db = ensureRatings()
        db.beginTransaction()
        try {
            val values = ContentValues()
            for ((key, rating, at) in rows) {
                values.clear()
                values.put("key", key)
                values.put("rating", rating)
                values.put("at", at)
                db.insertWithOnConflict("title_rating", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun parseTitle(json: String?): app.fireplayer.vod.Title? =
        json?.let { runCatching { TitleJson.read(JSONObject(it)) }.getOrNull() }

    private companion object {
        const val VERSION = 3

        /** Where playback of each episode ("tt…:S:E") stopped (version 2). */
        const val CREATE_EPISODE_PROGRESS =
            "CREATE TABLE IF NOT EXISTS episode_progress(id TEXT NOT NULL PRIMARY KEY, position INTEGER NOT NULL, " +
                "duration INTEGER NOT NULL, at INTEGER NOT NULL) WITHOUT ROWID"

        /** The release a film or episode ("tt…" or "tt…:S:E") last played from (version 3): hash + file index, no link. */
        const val CREATE_LAST_RELEASE =
            "CREATE TABLE IF NOT EXISTS last_release(kind TEXT NOT NULL, id TEXT NOT NULL, addon TEXT NOT NULL, " +
                "hash TEXT NOT NULL, file_idx INTEGER NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(kind, id)) WITHOUT ROWID"

        /**
         * A title's US rating for kids profiles: key is [KidsRules.keys]' ("m|603", "s|tt0944947"), rating as TMDB gives
         * it ("" for none), at when it was looked up. Made on first use, not by a version change.
         */
        const val CREATE_TITLE_RATING =
            "CREATE TABLE IF NOT EXISTS title_rating(key TEXT PRIMARY KEY, rating TEXT NOT NULL, at INTEGER NOT NULL) WITHOUT ROWID"
    }
}
