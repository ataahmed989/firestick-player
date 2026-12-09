package app.fireplayer.player

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Process
import android.util.Log
import app.fireplayer.data.Settings
import app.fireplayer.history.ContinueWatching
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import app.fireplayer.subs.SavedSubtitles
import app.fireplayer.vod.sources.CopyKey

/**
 * The daily pass of [Retention] over what was found of the copies played ([QualitySeen.FILE]) and the downloaded
 * subtitles kept ([SavedSubtitles]): at most once a day, after a film is left (never at the app's start, on the main
 * thread or while a film plays), on a thread of its own at the lowest priority. Whatever any profile's Continue Watching
 * has stays, and so do the copies the player had (the one just played, the next episode queued). When what Continue
 * Watching has can't be read, nothing goes. Logs counts only, never a key or a link.
 */
object RetentionPass {
    private const val TAG = "FirePlayer"

    /** When the pass last ran, in [Settings.records]. */
    private const val LAST = "retention|at"

    /**
     * A film was left: the pass, if one is due, on a thread of its own. [playing]: the keys of the copies the player had
     * ([QualitySeen.FILE]). Returns at once.
     */
    fun after(context: Context, playing: Set<String>) {
        val app = context.applicationContext
        val records = Settings.records(app)
        val now = System.currentTimeMillis()
        if (!Retention.due(records.getLong(LAST, 0L), now)) return
        // Taken at once: another film left meanwhile starts no second pass.
        records.edit().putLong(LAST, now).apply()
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
            try {
                run(app, playing, now)
            } catch (e: Exception) {
                Log.w(TAG, "Retention pass stopped: ${e.javaClass.simpleName}")
            }
        }, "FirePlayerRetention").start()
    }

    private fun run(app: Context, playing: Set<String>, now: Long) {
        val kept = kept(app, playing) ?: run {
            Log.i(TAG, "Retention pass: Continue Watching unread, nothing let go")
            return
        }
        // A film started meanwhile: left for the next pass.
        if (FilmRoom.film != null) return
        val copies = pruneCopies(app, kept, now)
        if (FilmRoom.film != null) return
        SavedSubtitles.prune(app, kept::keepsSubtitles)
        Log.i(TAG, "Retention pass: $copies copies let go")
    }

    /** What every profile's Continue Watching has, and [playing]; null when any of it can't be read. */
    private fun kept(app: Context, playing: Set<String>): Retention.Kept? {
        val copyKeys = HashSet(playing)
        val hashes = HashSet<String>()
        val titles = HashSet<String>()
        for (profile in Profiles.of(app).list()) {
            val file = app.getDatabasePath(ProfileRules.vodDbName(profile.id))
            if (!file.exists()) continue
            val read = runCatching {
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT id FROM progress WHERE hidden = 0", null).use { c ->
                        while (c.moveToNext()) titles += c.getString(0)
                    }
                    val releases = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'last_release'", null)
                        .use { it.moveToFirst() }
                    if (releases) db.rawQuery("SELECT hash FROM last_release", null).use { c ->
                        while (c.moveToNext()) {
                            val h = c.getString(0) ?: continue
                            if (CopyKey.isCopyKey(h)) copyKeys += h else hashes += h
                        }
                    }
                }
            }
            if (read.isFailure) return null
        }
        // The provider's films and episodes (one history for every profile): by their key, and their subtitles by link.
        val links = HashSet<String>()
        for (r in runCatching { ContinueWatching.played(app) }.getOrElse { return null }) {
            links += r.resume.uri
            QualitySeen.providerKey(Uri.parse(r.resume.uri))?.let { copyKeys += it }
        }
        return Retention.Kept(copyKeys, hashes, titles, links)
    }

    /** Lets go of the copies [Retention.copiesToDrop] names, every entry of each in one write; how many went. */
    private fun pruneCopies(app: Context, kept: Retention.Kept, now: Long): Int {
        val store = app.getSharedPreferences(QualitySeen.FILE, Context.MODE_PRIVATE)
        val dated = HashMap<String, Long>()
        for ((key, value) in store.all) {
            val copy = Retention.copyOf(key)
            val at = when {
                key.length == copy.length -> (value as? String)?.let { MediaSpec.decode(it) }?.playedAt ?: 0L
                key.startsWith("h|") -> CopyHealth.decode(value as? String)?.at ?: 0L
                else -> 0L
            }
            dated[copy] = maxOf(dated[copy] ?: 0L, at)
        }
        val drop = Retention.copiesToDrop(dated, kept::keepsCopy, now)
        if (drop.isEmpty()) return 0
        val edit = store.edit()
        for (copy in drop) for (entry in Retention.entriesOf(copy)) edit.remove(entry)
        edit.apply()
        return drop.size
    }
}
