package app.fireplayer.vod.data

import app.fireplayer.subs.Tmdb
import app.fireplayer.vod.Card
import app.fireplayer.vod.Kind
import app.fireplayer.vod.KidsVerdict
import app.fireplayer.vod.Source
import app.fireplayer.vod.Title

/**
 * What a kids profile may see (pure). Films rated G or PG (the US certification, a film's theatrical one first, as
 * [TmdbDetails.ageRating] reads it) and shows rated TV-Y, TV-Y7, TV-Y7-FV or TV-G (the US content rating). Nothing
 * else: an adult title, one not rated ("NR", "Unrated"), one with no US rating, and one not checked yet are never shown.
 *
 * Ratings are looked up once per title and kept on this TV for every profile ([RatingMap]): a rating found
 * [FOUND_KEPT_MS], none found [NONE_KEPT_MS] (new releases often get theirs within a week).
 */
object KidsRules {
    val FILM_OK = setOf("G", "PG")
    val SHOW_OK = setOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G")

    /**
     * At most this many look-ups are started for one answer of a row; an answer asked for more cards (See all's pages)
     * looks up as many as it asked for ([split]'s ask).
     */
    const val MAX_ASK = 20

    /** A look-up TMDB answered but that couldn't be read is tried again after this. */
    const val FAILED_RETRY_MS = 10 * 60_000L

    /**
     * TMDB couldn't be reached (offline, a blocked or failing server): the title is tried again after this, and every
     * other look-up waits as long ([unreachable]), so an answer's other titles don't each wait for their own timeout.
     */
    const val UNREACHABLE_RETRY_MS = 60_000L

    /** While an answer's look-ups run, the cards allowed so far are sent again at most every this many look-ups. */
    const val SEND_EVERY = 4

    /** How long a rating found is kept. */
    const val FOUND_KEPT_MS = 60 * 24 * 3600_000L

    /** How long "no rating" ("" stored) is kept. */
    const val NONE_KEPT_MS = 7 * 24 * 3600_000L

    /** A rating as compared: trimmed, upper case, spaces as "-" ("tv y7" → "TV-Y7"); blank gives null. */
    fun normal(r: String?): String? = r?.trim()?.uppercase()?.replace(Regex("\\s+"), "-")?.ifEmpty { null }

    /** Whether a [kind] rated [rating] may be shown. A TV rating on a film, or a film rating on a show, may not. */
    fun allows(kind: Kind, rating: String?): Boolean {
        val r = normal(rating) ?: return false
        return if (kind == Kind.MOVIE) r in FILM_OK else r in SHOW_OK
    }

    /**
     * The verdict from what's stored: null (never looked up, or kept too long) is [KidsVerdict.UNKNOWN]; "" (no rating:
     * not rated, no US entry, adult, or not on TMDB) is [KidsVerdict.DENIED].
     */
    fun verdict(kind: Kind, stored: String?): KidsVerdict = when {
        stored == null -> KidsVerdict.UNKNOWN
        allows(kind, stored) -> KidsVerdict.ALLOWED
        else -> KidsVerdict.DENIED
    }

    /**
     * Where [title]'s rating is kept, TMDB's id first: "m|603" or "s|1399" (its TMDB id, or a More Like This stand-in's),
     * then "m|tt0133093" for its IMDb id. None for a title with neither (a service's card): it's never shown.
     */
    fun keys(title: Title): List<String> =
        keys(title.kind, title.tmdbId ?: MoreLikeThis.tmdbIdOfStandIn(title.id), title.id.takeIf { it.startsWith("tt") })

    /** The same from its parts. */
    fun keys(kind: Kind, tmdbId: Int?, imdb: String?): List<String> {
        val k = if (kind == Kind.MOVIE) "m" else "s"
        return listOfNotNull(tmdbId?.takeIf { it > 0 }?.let { "$k|$it" }, imdb?.takeIf { it.startsWith("tt") }?.let { "$k|$it" })
    }

    /** A title as the session's "passed" set knows it ([RatingMap.pass]). */
    fun titleKey(t: Title): String = "${t.kind.type}|${t.id}"

    /** Whether a [rating] looked up at [at] still counts at [now]. */
    fun fresh(rating: String, at: Long, now: Long): Boolean =
        now >= at && now - at < (if (rating.isEmpty()) NONE_KEPT_MS else FOUND_KEPT_MS)

    /** Whether a row of [source] is checked in a kids profile: all but genre chips and the title page's own rows. */
    fun gated(source: Source): Boolean = source !is Source.Genres && source !is Source.Fixed

    /** Whether a look-up's failure means TMDB couldn't be reached (no answer, or a server error), not a bad answer. */
    fun unreachable(t: Throwable): Boolean = t is java.io.IOException || (t is Tmdb.HttpError && t.code >= 500)

    /** How long a title whose look-up failed with [t] waits before it's tried again. */
    fun retryAfter(t: Throwable): Long = if (unreachable(t)) UNREACHABLE_RETRY_MS else FAILED_RETRY_MS

    /** An answer's cards sorted: those that may show now, in order, and the titles still to look up (at most [ask]). */
    class Split(val allowed: List<Card>, val unknown: List<Title>)

    /** [cards] by [verdictOf]: denied ones and unknown ones past [ask] go; the unknown ones wait for their look-up. */
    fun split(cards: List<Card>, ask: Int = MAX_ASK, verdictOf: (Title) -> KidsVerdict): Split {
        val allowed = ArrayList<Card>()
        val unknown = LinkedHashMap<String, Title>()
        for (c in cards) {
            when (verdictOf(c.title)) {
                KidsVerdict.ALLOWED -> allowed += c
                KidsVerdict.DENIED -> Unit
                KidsVerdict.UNKNOWN -> {
                    val key = titleKey(c.title)
                    if (unknown.size < ask || key in unknown) unknown.putIfAbsent(key, c.title)
                }
            }
        }
        return Split(allowed, unknown.values.toList())
    }

    /** How many titles an answer of [limit] cards looks up: [MAX_ASK], or the whole of a longer page (See all's). */
    fun askFor(limit: Int): Int = maxOf(MAX_ASK, limit)

    /**
     * What an answer sends before its look-ups end: the cards allowed, as fresh as the answer, when nothing is left to
     * look up; the cards allowed so far, not fresh, while some are; nothing (null) when none are allowed yet. So the
     * look-ups never make an empty answer that more would follow, and the answer after them is the last one.
     */
    fun firstSend(split: Split, fresh: Boolean): Pair<List<Card>, Boolean>? = when {
        split.unknown.isEmpty() -> split.allowed to fresh
        split.allowed.isNotEmpty() -> split.allowed to false
        else -> null
    }

    /**
     * One answer's look-ups as they end, one by one, on any thread: what to send after each ([end]). The cards allowed
     * so far go out as soon as one passes when nothing was sent yet, then at most every [SEND_EVERY] look-ups (each
     * send redraws the row); the last look-up sends the answer whole ([Step.LAST]). [sent]: the answer sent its cards
     * before its look-ups began ([firstSend]).
     */
    class Batch(private val total: Int, private var sent: Boolean) {
        enum class Step { NONE, SEND, LAST }

        private var ended = 0
        private var sinceSend = 0
        private var passedSinceSend = 0

        /** The last look-up has ended: nothing but [Step.LAST] is sent after that. */
        @Volatile var done = false
            private set

        /** Look-ups that couldn't be read. */
        var notRead = 0
            private set

        /** A look-up ended: [passed] its title may show now; [read] its rating was read. */
        @Synchronized
        fun end(passed: Boolean, read: Boolean): Step {
            if (!read) notRead++
            ended++
            if (ended >= total) {
                done = true
                return Step.LAST
            }
            sinceSend++
            if (passed) passedSinceSend++
            if (passedSinceSend == 0 || (sent && sinceSend < SEND_EVERY)) return Step.NONE
            sent = true
            sinceSend = 0
            passedSinceSend = 0
            return Step.SEND
        }
    }
}
