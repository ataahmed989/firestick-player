package app.fireplayer.sports

import android.database.Cursor
import android.os.CancellationSignal
import app.fireplayer.live.ChannelKey
import app.fireplayer.live.LiveDb
import app.fireplayer.live.LiveLimit
import app.fireplayer.live.LiveSearch

/**
 * The channels that may show a game, the likeliest first ([GameMatch] judges them): by their names, then by the guide's
 * programmes at the time, over all playlists. What's stored is read, nothing is fetched or tuned. Channels blocked, of a
 * hidden group or that the profile hasn't ([limit]) aren't among them.
 *
 * Off the main thread; stops early once cancelled. The database picks out the rows with one of the names wanted (and,
 * of the guide, only those hours of the channels there are, through the table's key); only those are judged.
 */
class ChannelFinder(private val db: LiveDb, private val limit: LiveLimit?, /** The viewer's group of sports channels. */ private val group: String) {

    /** A channel to watch the game on. [where]: its playlist and group. */
    class Found(val key: ChannelKey, val name: String, val logo: String?, val where: String, val evidence: GameMatch.Evidence)

    private class Listed(val key: ChannelKey, val name: String, val logo: String?, val list: String, val group: String?, val ref: String?, val favorite: Boolean, val order: Int)

    /**
     * The channels for [match]. [early] is told those found by name, before the guide is looked through. Channels only
     * guessed at ([GameMatch.Why.TRY]) are left out when the guide has something else on them then.
     */
    fun find(match: GameMatch, cancel: CancellationSignal, early: (List<Found>) -> Unit): List<Found> {
        val best = HashMap<ChannelKey, Pair<Listed, GameMatch.Evidence>>()
        val own = db.savedMembers(group).toHashSet()
        fun add(c: Listed, e: GameMatch.Evidence?) {
            if (e != null && best[c.key].let { it == null || e < it.second }) best[c.key] = c to e
        }
        val names = likes(match.nameWords())
        if (names.isNotEmpty()) {
            for (c in channels("(" + names.joinToString(" OR ") { "c.name LIKE ?" } + ")", names, cancel)) add(c, match.channel(c.name, c.group))
        }
        val sources = db.sourcesWithEpg()
        // What the names alone tell surely needn't wait for the guide.
        best.values.filter { it.second.why == GameMatch.Why.CHANNEL }.let { if (it.isNotEmpty()) early(ordered(it, own)) }
        for ((source, physical) in sources) {
            val on = programmes(match, source, physical, sources.keys, cancel)
            if (on.isEmpty()) continue
            val byRef = on.groupBy { it.ref }
            for (refs in byRef.keys.chunked(CHUNK)) {
                for (c in channels("c.epg_ref IN (${marks(refs.size)}) AND ${takes(sources.keys)}", refs + source + others(sources.keys), cancel)) {
                    for (p in byRef[c.ref].orEmpty()) add(c, match.programme(p.title, p.text, p.category, p.start, p.stop, c.name, c.group))
                }
            }
        }
        if (match.timed) for ((c, e) in best.values.filter { it.second.why == GameMatch.Why.TRY && it.second.programme == null }) {
            cancel.throwIfCanceled()
            val now = c.ref?.let { on(sources[c.key.playlistId]?.let(::listOf) ?: sources.values.toList(), it, match.mustReach, cancel) } ?: continue
            if (!match.suits(now.title, now.text, now.category)) best.remove(c.key) else best[c.key] = c to e.copy(programme = now.title)
        }
        return ordered(best.values, own)
    }

    /** The surest first; of those as sure, the viewer's own (their Sports group, their favorites), then as listed. Guesses are few. */
    private fun ordered(found: Collection<Pair<Listed, GameMatch.Evidence>>, own: Set<ChannelKey>): List<Found> {
        val all = found.sortedWith(compareBy<Pair<Listed, GameMatch.Evidence>> { it.second }.thenBy { !(it.first.favorite || it.first.key in own) }.thenBy { it.first.order })
        var guesses = 0
        return all.filter { it.second.why != GameMatch.Why.TRY || guesses++ < MOST_GUESSES }.take(MOST)
            .map { (c, e) -> Found(c.key, c.name, c.logo, GameWords.join(c.list, c.group.orEmpty()), e) }
    }

    private fun channels(where: String, args: List<String>, cancel: CancellationSignal): List<Listed> {
        val out = ArrayList<Listed>()
        db.readableDatabase.rawQuery("$CHANNELS WHERE $where AND ${LiveSearch.VISIBLE} ORDER BY p.position, c.position LIMIT $CAP", args.toTypedArray(), cancel).use { c ->
            while (c.moveToNext()) {
                val group = c.text(4)
                if (limit?.allows(c.getString(0), group) == false) continue
                out += Listed(ChannelKey(c.getString(0), c.getString(1)), c.getString(2), c.text(3), c.getString(5), c.text(6), c.text(7), c.getInt(8) != 0, out.size)
            }
        }
        return out
    }

    private class Listing(val ref: String, val start: Long, val stop: Long, val title: String, val text: String?, val category: String?)

    private fun programmes(match: GameMatch, source: String, physical: String, sources: Set<String>, cancel: CancellationSignal): List<Listing> {
        val words = likes(match.guideWords())
        if (words.isEmpty()) return emptyList()
        val args = listOf(source) + others(sources) + physical + match.earliest.toString() + match.latest.toString() + match.mustReach.toString() + words + words
        return db.readableDatabase.rawQuery(programmesSql(sources.size, words.size), args.toTypedArray(), cancel).use { c ->
            buildList { while (c.moveToNext()) add(Listing(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3), c.text(4), c.text(5))) }
        }
    }

    /** What's on [ref]'s channel at [at], by the first of [physical] guides that says. */
    private fun on(physical: List<String>, ref: String, at: Long, cancel: CancellationSignal): Listing? = physical.firstNotNullOfOrNull { source ->
        db.readableDatabase.rawQuery(ON_SQL, arrayOf(source, ref, at.toString(), at.toString()), cancel).use { c ->
            if (c.moveToFirst()) Listing(ref, c.getLong(0), c.getLong(1), c.getString(2), c.text(3), c.text(4)) else null
        }
    }

    companion object {
        const val MOST = 30
        /** Channels only guessed at: a page of them helps nobody. */
        private const val MOST_GUESSES = 8
        /** Rows judged of one question at most. */
        private const val CAP = 1500
        private const val CHUNK = 400

        private fun Cursor.text(i: Int): String? = if (isNull(i)) null else getString(i)

        internal const val CHANNELS = "SELECT c.playlist_id, c.id, c.name, c.logo, c.group_id, p.name, g.name, c.epg_ref, " +
            "(EXISTS (SELECT 1 FROM favorite f WHERE f.playlist_id = c.playlist_id AND f.channel_id = c.id)) FROM channel c JOIN playlist p ON p.id = c.playlist_id " +
            "LEFT JOIN channel_group g ON g.playlist_id = c.playlist_id AND g.id = c.group_id"

        internal const val ON_SQL = "SELECT start, stop, title, description, category FROM program WHERE source = ? AND epg_ref = ? AND start <= ? AND stop > ? ORDER BY start DESC LIMIT 1"

        /** A channel takes its listings from its own playlist's guide, or from any when that has none. */
        internal fun takes(sources: Set<String>): String = takes(sources.size)
        private fun takes(sources: Int) = "(c.playlist_id = ? OR c.playlist_id NOT IN (${marks(sources)}))"
        private fun others(sources: Set<String>): List<String> = sources.toList()

        /**
         * The guide's programmes in the hours of a game that hold one of [words] names in the title or the text: those of
         * the channels there are, each found by its place in the table (a guide holds many thousands of others).
         */
        internal fun programmesSql(sources: Int, words: Int): String =
            "SELECT p.epg_ref, p.start, p.stop, p.title, p.description, p.category FROM " +
                "(SELECT DISTINCT c.epg_ref AS ref FROM channel c WHERE c.epg_ref IS NOT NULL AND ${takes(sources)} AND ${LiveSearch.VISIBLE}) r " +
                "CROSS JOIN program p WHERE p.source = ? AND p.epg_ref = r.ref AND p.start >= ? AND p.start <= ? AND p.stop > ? AND (" +
                (List(words) { "p.title LIKE ?" } + List(words) { "p.description LIKE ?" }).joinToString(" OR ") + ") LIMIT $CAP"

        private fun marks(n: Int): String = List(n) { "?" }.joinToString(",")

        /** [words] as LIKE's patterns, those that find nothing another doesn't left out. */
        internal fun likes(words: Set<String>): List<String> {
            val short = words.filter { w -> words.none { it != w && it in w } }
            return short.map { like(it) }.distinct()
        }

        /**
         * [word] (lower case, no accents: [SportsText]) anywhere in a text. LIKE knows an accented letter only as another
         * one: letters that often have an accent stand for any, as long as enough others are left.
         */
        internal fun like(word: String): String {
            fun open(letters: String) = word.map { if (it in letters) '_' else it }.joinToString("")
            fun left(pattern: String) = pattern.count { it != '_' }
            val all = open("aeiouycnszl")
            val vowels = open("aeiouy")
            return "%" + (if (left(all) >= 4) all else if (left(vowels) >= 3) vowels else word) + "%"
        }
    }
}
