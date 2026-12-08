package app.fireplayer.subs

import java.util.Locale
import kotlin.math.abs

/**
 * Downloaded subtitles lined up against the film's own subtitles in the same language by their words. Timing alone
 * ([OffsetTracker], matching when lines are on screen the way it matches talking) wants minutes of lines to be sure; a
 * line the film's track has too, word for word, says the delay to within the two timings at once. So a few such lines
 * at one delay are sure: seconds of film.
 *
 * Alike: the same [words]; or one starting the other (a line split in two, or two joined), the shorter of at least
 * [MIN_PREFIX_TOKENS] words; or all but a word or two the same ([NEAR_SHARE] of the longer's words in both, at least
 * [NEAR_MIN_COMMON]). Only lines worth telling apart count (two words and [MIN_LETTERS] letters, or more), and not one
 * alike more than [MAX_CANDIDATES] lines within reach: which of them the film's is can't be told.
 *
 * Sure ([Match.sure]): [MIN_LINES] lines at one delay (all within [AGREE_MS] of each other) spread over [MIN_SPAN_MS]
 * of film, or [MANY_LINES] of them (a recap's few lines come one after another, a downloaded file of the episode before
 * may have them too); and no delay more than [APART_MS] away with more than a [RUNNER_UP_DIV]th as many (a break in
 * the stretch: two delays).
 *
 * Plain Kotlin (no Android), so tests drive it directly.
 */
object LineWords {

    /** A line or cue: where it starts (subtitle or film time, ms) and its [words]. */
    class Line(val startMs: Long, val words: String)

    /** The downloaded lines, by start, ready for a film cue to be looked up among those within reach. */
    class Index(lines: List<Line>) {
        internal val entries: List<Entry> = lines.mapNotNull { Entry.of(it.startMs, it.words) }.sortedBy { it.startMs }
        private val starts = LongArray(entries.size) { entries[it].startMs }

        /** Lines with words, for the log. */
        val size: Int get() = entries.size

        /** The entries starting within [fromMs]..[toMs]. */
        internal fun within(fromMs: Long, toMs: Long): List<Entry> {
            var i = java.util.Arrays.binarySearch(starts, fromMs).let { if (it < 0) -it - 1 else it }
            while (i > 0 && starts[i - 1] >= fromMs) i--
            val out = ArrayList<Entry>()
            while (i < entries.size && starts[i] <= toMs) out += entries[i++]
            return out
        }

        /** The words of the line starting nearest [ms] ("" for none), for the log. */
        fun near(ms: Long): String {
            val i = java.util.Arrays.binarySearch(starts, ms).let { if (it < 0) -it - 1 else it }
            return listOfNotNull(entries.getOrNull(i - 1), entries.getOrNull(i)).minByOrNull { abs(it.startMs - ms) }
                ?.tokens?.joinToString(" ").orEmpty()
        }
    }

    internal class Entry(val startMs: Long, val tokens: List<String>, val letters: Int) {
        /** Worth telling apart on its own. */
        val distinct: Boolean get() = tokens.size >= 2 && letters >= MIN_LETTERS

        companion object {
            fun of(startMs: Long, words: String): Entry? {
                if (words.isEmpty()) return null
                val tokens = words.split(' ')
                return Entry(startMs, tokens, tokens.sumOf { it.length })
            }
        }
    }

    /**
     * The best delay found: [lines] of the film's cues alike at it (the first starting at [fromMs], the last at [toMs],
     * film time), and [runnerUp] at the best delay more than [APART_MS] away.
     */
    class Match(val delayMs: Long, val lines: Int, val runnerUp: Int, val fromMs: Long, val toMs: Long) {
        val sure: Boolean
            get() = lines >= MIN_LINES && (toMs - fromMs >= MIN_SPAN_MS || lines >= MANY_LINES) && runnerUp * RUNNER_UP_DIV <= lines

        override fun toString() = "${SyncMatcher.formatShift(delayMs)}, $lines lines alike " +
            "(${OffsetTracker.clock(fromMs)}-${OffsetTracker.clock(toMs)}), next best $runnerUp" + if (sure) ", sure" else ""
    }

    // Sound notes in brackets ("[door slams]", "(laughs)"), lyrics ("♪ ... ♪"), formatting tags, a speaker's name.
    private val TAGS = Regex("""\{[^}]*\}|<[^>]*>""")
    private val NOTES = Regex("""\[[^\]]*]|\([^)]*\)""")
    private val LYRICS = Regex("""[♪♫#*][^♪♫#*]*[♪♫#*]?""")
    private val SPEAKER = Regex("""(?m)^\s*[-–—]?\s*[\p{Lu}][\p{Lu}\d .'’-]{1,24}:""")
    private val APOSTROPHES = Regex("""['’`ʼ]""")

    /**
     * A line's words as compared: lower case letters and digits, a space between words; no formatting, sound notes,
     * lyrics or speaker's name, apostrophes joined ("don't" is "dont"). Empty when nobody talks in it.
     */
    fun words(text: String): String {
        val t = text.replace(TAGS, " ").replace(NOTES, " ").replace(LYRICS, " ").replace(SPEAKER, " ")
            .lowercase(Locale.ROOT).replace(APOSTROPHES, "")
        val out = StringBuilder(t.length)
        var space = true
        for (c in t) {
            if (c.isLetterOrDigit()) {
                out.append(c)
                space = false
            } else if (!space) {
                out.append(' ')
                space = true
            }
        }
        return out.toString().trimEnd()
    }

    /** Whether two lines are alike enough for their starts to be the same moment (see [LineWords]). */
    internal fun alike(a: Entry, b: Entry): Boolean {
        if (a.tokens == b.tokens) return a.distinct
        val (s, l) = if (a.tokens.size <= b.tokens.size) a to b else b to a
        if (s.tokens.size >= MIN_PREFIX_TOKENS && s.letters >= MIN_PREFIX_LETTERS && l.tokens.subList(0, s.tokens.size) == s.tokens) return true
        if (s.tokens.size < NEAR_MIN_TOKENS) return false
        val common = common(s.tokens, l.tokens)
        return common >= NEAR_MIN_COMMON && common >= NEAR_SHARE * l.tokens.size
    }

    /** Words in both (each counted as often as it's in both). */
    private fun common(a: List<String>, b: List<String>): Int {
        val used = BooleanArray(b.size)
        var n = 0
        for (w in a) {
            for (j in b.indices) {
                if (!used[j] && b[j] == w) {
                    used[j] = true
                    n++
                    break
                }
            }
        }
        return n
    }

    /**
     * The delay [film]'s cues (film time) and [index]'s lines (subtitle time) are most alike at, within [rangeMs] of
     * [centerMs] (a line shown that much later is at the film's cue): null when no cue is alike any line.
     */
    fun match(film: List<Line>, index: Index, centerMs: Long, rangeMs: Long): Match? {
        val delays = ArrayList<Long>()
        val cue = ArrayList<Int>()
        val at = ArrayList<Long>()
        for ((k, line) in film.withIndex()) {
            val e = Entry.of(line.startMs, line.words) ?: continue
            if (e.tokens.size < 2) continue
            val found = index.within(line.startMs - centerMs - rangeMs, line.startMs - centerMs + rangeMs).filter { alike(e, it) }
            if (found.isEmpty() || found.size > MAX_CANDIDATES) continue
            for (f in found) {
                delays += line.startMs - f.startMs
                cue += k
                at += line.startMs
            }
        }
        if (delays.isEmpty()) return null
        val order = delays.indices.sortedBy { delays[it] }
        val best = densest(order, delays, cue, at) ?: return null
        val others = order.filter { abs(delays[it] - best.delayMs) > APART_MS }
        val runnerUp = densest(others, delays, cue, at)?.lines ?: 0
        return Match(best.delayMs, best.lines, runnerUp, best.fromMs, best.toMs)
    }

    /**
     * How a downloaded file goes with the film's own track in its language, over the [film] lines loaded: [distinct] of
     * them worth telling apart, [alike] of those alike the file's lines at the best delay (at [delayMs]; within
     * [MISFIT_RANGE_MS] of the one expected). [different]: few alike at any one delay, so other talk: the file is for
     * another episode or version. Any translation of this one in that language has many alike; a recap of the episode
     * before has a few, among many more of this one's.
     */
    class Fit(val distinct: Int, val alike: Int, val delayMs: Long?) {
        val different: Boolean get() = alike <= maxOf(MISFIT_MAX_ALIKE, distinct / MISFIT_SHARE_DIV)

        override fun toString() = "$alike of the film's $distinct lines alike" +
            (delayMs?.let { " (at ${SyncMatcher.formatShift(it)})" } ?: "") + if (different) ", other talk" else ""
    }

    /**
     * [Fit] of the film's [film] lines (its own track, in the file's language) and the file's [index], around [centerMs];
     * null while there's too little to tell from: fewer than [MISFIT_LINES] lines worth telling apart, or over less
     * than [MISFIT_SPAN_MS] of film.
     */
    fun fit(film: List<Line>, index: Index, centerMs: Long): Fit? {
        val distinct = film.mapNotNull { Entry.of(it.startMs, it.words) }.filter { it.distinct }
        if (distinct.size < MISFIT_LINES || distinct.maxOf { it.startMs } - distinct.minOf { it.startMs } < MISFIT_SPAN_MS) return null
        val m = match(film, index, centerMs, MISFIT_RANGE_MS)
        return Fit(distinct.size, m?.lines ?: 0, m?.delayMs)
    }

    /**
     * Of the pairs in [order] (by delay), the stretch of delays at most twice [AGREE_MS] wide with the most cues: its
     * middle delay, how many cues, and where the first and last of them start.
     */
    private fun densest(order: List<Int>, delays: List<Long>, cue: List<Int>, at: List<Long>): Match? {
        if (order.isEmpty()) return null
        var best: Match? = null
        var bestSpread = Long.MAX_VALUE
        var j = 0
        for (i in order.indices) {
            if (j < i) j = i
            while (j + 1 < order.size && delays[order[j + 1]] - delays[order[i]] <= 2 * AGREE_MS) j++
            val picked = order.subList(i, j + 1)
            val cues = picked.map { cue[it] }.distinct().size
            val spread = delays[order[j]] - delays[order[i]]
            if (best == null || cues > best.lines || cues == best.lines && spread < bestSpread) {
                val sorted = picked.map { delays[it] }.sorted()
                val mid = sorted.size / 2
                val delay = if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
                best = Match(delay, cues, 0, picked.minOf { at[it] }, picked.maxOf { at[it] })
                bestSpread = spread
            }
        }
        return best
    }

    /** The film's cues looked at: those loaded lately, this far back from where loading has got (a break further back would be a second delay). */
    const val WINDOW_MS = 2 * 60_000L
    /** How far either way of the delay expected a line is looked for. */
    const val RANGE_MS = 3 * 60_000L

    // Lines worth telling apart: at least this many letters (and two words).
    private const val MIN_LETTERS = 8
    // One line starting another: the shorter has at least this many words and letters.
    private const val MIN_PREFIX_TOKENS = 3
    private const val MIN_PREFIX_LETTERS = 10
    // All but a word or two the same: both this long, this many words in both, this share of the longer's.
    private const val NEAR_MIN_TOKENS = 4
    private const val NEAR_MIN_COMMON = 4
    private const val NEAR_SHARE = 0.7
    // A line alike more than this many within reach: which one can't be told.
    private const val MAX_CANDIDATES = 2
    // One delay: its lines' delays all within twice this of each other.
    const val AGREE_MS = 300L
    // Another delay: further than this.
    private const val APART_MS = 1_000L
    // A file for another episode or version ([fit]): judged on this many of the film's lines worth telling apart, over this
    // much film; other talk when at most this many of them (or this share) are alike at any one delay.
    private const val MISFIT_LINES = 40
    private const val MISFIT_SPAN_MS = 4 * 60_000L
    private const val MISFIT_MAX_ALIKE = 2
    private const val MISFIT_SHARE_DIV = 10
    /** How far either way of the delay expected a file's lines are looked for when telling whether it fits at all. */
    const val MISFIT_RANGE_MS = 10 * 60_000L
    // Sure: this many lines spread over this much film, or this many in any case; the next best at most 1/this as many.
    private const val MIN_LINES = 3
    private const val MIN_SPAN_MS = 10_000L
    private const val MANY_LINES = 5
    private const val RUNNER_UP_DIV = 3
}
