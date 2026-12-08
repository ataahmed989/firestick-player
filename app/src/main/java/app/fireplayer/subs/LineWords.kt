package app.fireplayer.subs

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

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

        /** How much each of the file's words weighs in telling its lines apart ([akin]), and which words it has. */
        internal val weights: Weights by lazy { Weights(entries) }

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

        /** Its words, each once. */
        val set: Set<String> by lazy(LazyThreadSafetyMode.NONE) { tokens.toHashSet() }

        // What its words weigh all told ([Weights.mass]), and by which weights.
        @JvmField var mass = 0.0
        @JvmField var massBy: Weights? = null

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

    /**
     * A word of a file weighs more the fewer of its lines have it: ln((lines + 1) / (lines with it + 1)). A word every
     * other line has ("you", "the") tells little; a name or a thing talked of in a few lines, much.
     */
    internal class Weights(entries: List<Entry>) {
        private val weights: HashMap<String, Double>
        // A word none of its lines has.
        private val unknown = ln(entries.size + 1.0)

        init {
            val counts = HashMap<String, Int>()
            for (e in entries) for (t in e.set) counts.merge(t, 1, Int::plus)
            weights = HashMap(counts.size * 2)
            for ((t, n) in counts) weights[t] = ln((entries.size + 1.0) / (n + 1.0))
        }

        fun of(word: String): Double = weights[word] ?: unknown

        fun has(word: String): Boolean = word in weights

        /** What [e]'s words weigh all told (kept on it). */
        fun mass(e: Entry): Double {
            if (e.massBy !== this) {
                e.mass = e.set.sumOf { of(it) }
                e.massBy = this
            }
            return e.mass
        }
    }

    /**
     * Whether two lines are the same line in other words (another translation, the dub's script: some words the same,
     * others not): [alike]; or both worth telling apart, and the words they share weigh at least [AKIN_MIN_WEIGHT] and
     * [AKIN_SHARE] of both lines' words ([Weights], so sharing only "you" and "the" isn't enough). Only for telling whether
     * a file is for the film at all ([fit]), not for lining it up.
     */
    internal fun akin(a: Entry, b: Entry, w: Weights): Boolean {
        val (small, big) = if (a.set.size <= b.set.size) a.set to b.set else b.set to a.set
        var shared = 0.0
        var words = 0
        for (t in small) if (t in big) {
            shared += w.of(t)
            words++
        }
        if (words == 0) return false
        if (a.distinct && b.distinct && shared >= AKIN_MIN_WEIGHT && 2 * shared >= AKIN_SHARE * (w.mass(a) + w.mass(b))) return true
        return alike(a, b)
    }

    /**
     * Whether the film's [lines] read as the same language as the file: [LANGUAGE_SHARE] of their [LANGUAGE_TOP] commonest
     * words (by how many lines have them) in the file too. A language's commonest words are in any talk in it; another
     * language has few of them, even one close to it.
     */
    internal fun sameLanguage(lines: List<Entry>, index: Index): Boolean {
        val counts = HashMap<String, Int>()
        for (e in lines) for (t in e.set) if (t.any { it.isLetter() }) counts.merge(t, 1, Int::plus)
        val top = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(LANGUAGE_TOP)
        return top.isNotEmpty() && top.count { index.weights.has(it.key) } >= LANGUAGE_SHARE * top.size
    }

    /**
     * Whether the film's [lines] are mostly written without spaces between words (Chinese, Japanese, Thai, Lao, Khmer,
     * Myanmar, Tibetan): a "word" is then a phrase, and other words for a line share none of it.
     */
    internal fun unspaced(lines: List<Entry>): Boolean {
        var letters = 0
        var without = 0
        for (e in lines) for (t in e.tokens) for (c in t) {
            if (!c.isLetter()) continue
            letters++
            val x = c.code
            // Thai, Lao, Tibetan, Myanmar; Khmer; kana; CJK ideographs; half-width katakana.
            if (x in 0x0E00..0x109F || x in 0x1780..0x17FF || x in 0x3040..0x30FF || x in 0x3400..0x9FFF ||
                x in 0xF900..0xFAFF || x in 0xFF66..0xFF9F
            ) without++
        }
        return without * 3 > letters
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
    fun match(film: List<Line>, index: Index, centerMs: Long, rangeMs: Long): Match? =
        match(film, index, centerMs, rangeMs, MAX_CANDIDATES, ::alike)

    /** [match] with lines [like] each other, and not one like more than [candidates] lines within reach. */
    private fun match(film: List<Line>, index: Index, centerMs: Long, rangeMs: Long, candidates: Int, like: (Entry, Entry) -> Boolean): Match? {
        val delays = ArrayList<Long>()
        val cue = ArrayList<Int>()
        val at = ArrayList<Long>()
        for ((k, line) in film.withIndex()) {
            val e = Entry.of(line.startMs, line.words) ?: continue
            if (e.tokens.size < 2) continue
            val found = index.within(line.startMs - centerMs - rangeMs, line.startMs - centerMs + rangeMs).filter { like(e, it) }
            if (found.isEmpty() || found.size > candidates) continue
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
     * The start of the last of [film]'s cues before [beforeMs] that is alike one of [index]'s lines at [delayMs] (within
     * [AGREE_MS]): the last line the film had at that delay. Null when none is.
     */
    fun lastAlike(film: List<Line>, index: Index, delayMs: Long, beforeMs: Long): Long? {
        for (line in film.asReversed()) {
            if (line.startMs >= beforeMs) continue
            val e = Entry.of(line.startMs, line.words) ?: continue
            if (e.tokens.size < 2) continue
            if (index.within(line.startMs - delayMs - AGREE_MS, line.startMs - delayMs + AGREE_MS).any { alike(e, it) }) return line.startMs
        }
        return null
    }

    /**
     * How a downloaded file goes with the film's own track in its language, over the [film] lines loaded: [distinct] of
     * them worth telling apart; [alike] of those alike the file's lines at one delay, and [akin] ([LineWords.akin]: the
     * same lines in other words too) at one delay, the best of them at [delayMs] (within [MISFIT_RANGE_MS] of the one
     * expected). [different]: few either way at any one delay, so other talk: the file is for another episode or version.
     * Any translation of this one in that language has many akin; a recap of the episode before has a few, among many
     * more of this one's. [unjudged]: why it isn't told at all (never [different]): the film's lines read as another
     * language than the file's, or are written without spaces between words.
     */
    class Fit(val distinct: Int, val alike: Int, val delayMs: Long?, val akin: Int = alike, val unjudged: String? = null) {
        val different: Boolean get() = unjudged == null && maxOf(alike, akin) <= maxOf(MISFIT_MAX_ALIKE, distinct / MISFIT_SHARE_DIV)

        override fun toString() = unjudged?.let { "not told ($it, $distinct lines)" } ?: ("$alike of the film's $distinct lines alike" +
            (if (akin > alike) ", $akin akin" else "") + (delayMs?.let { " (at ${SyncMatcher.formatShift(it)})" } ?: "") +
            if (different) ", other talk" else "")
    }

    /**
     * [Fit] of the film's [film] lines (its own track, in the file's language) and the file's [index], around [centerMs];
     * null while there's too little to tell from: fewer than [MISFIT_LINES] lines worth telling apart, or over less
     * than [MISFIT_SPAN_MS] of film.
     */
    fun fit(film: List<Line>, index: Index, centerMs: Long): Fit? {
        val distinct = film.mapNotNull { Entry.of(it.startMs, it.words) }.filter { it.distinct }
        if (distinct.size < MISFIT_LINES || distinct.maxOf { it.startMs } - distinct.minOf { it.startMs } < MISFIT_SPAN_MS) return null
        if (unspaced(distinct)) return Fit(distinct.size, 0, null, unjudged = "written without spaces between words")
        if (!sameLanguage(distinct, index)) return Fit(distinct.size, 0, null, unjudged = "the film's lines read as another language")
        val m = match(film, index, centerMs, MISFIT_RANGE_MS)
        val strict = Fit(distinct.size, m?.lines ?: 0, m?.delayMs)
        if (!strict.different) return strict
        val w = index.weights
        val loose = match(film, index, centerMs, MISFIT_RANGE_MS, AKIN_CANDIDATES) { a, b -> akin(a, b, w) } ?: return strict
        return if (loose.lines > strict.alike) Fit(distinct.size, strict.alike, loose.delayMs, loose.lines) else strict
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
    // The same line in other words ([akin]): the words both have weigh this much, and this share of both lines' words.
    private const val AKIN_MIN_WEIGHT = 2.5
    private const val AKIN_SHARE = 0.4
    // A line akin more than this many within reach: which one can't be told.
    private const val AKIN_CANDIDATES = 3
    // The same language: this share of the film's lines' commonest words, this many of them, in the file too.
    private const val LANGUAGE_TOP = 15
    private const val LANGUAGE_SHARE = 0.7
    // Sure: this many lines spread over this much film, or this many in any case; the next best at most 1/this as many.
    private const val MIN_LINES = 3
    private const val MIN_SPAN_MS = 10_000L
    private const val MANY_LINES = 5
    private const val RUNNER_UP_DIV = 3
}
