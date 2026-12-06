package app.fireplayer.subs

import kotlin.math.abs

/**
 * Other downloaded subtitle files for the same film, matched against the same heard talking while the file in use isn't
 * sure of a delay yet: a wrong file is ruled out by a right one fitting, in about a minute, instead of the 6 minutes it
 * takes to give up on it. At most [MAX] of them, each held as [SyncMatcher.Lines] (about 0.6 MB for two hours).
 *
 * One of them is picked ([look]) only when it fits far better than the one in use on the same stretch, by a stricter bar
 * than a file in use gets (more files looked at, more chances for one to stand out by chance), and does so twice, with
 * more talking heard in between, at the same delay. Nothing here changes what's on screen: the caller switches files.
 */
class OtherFiles {

    class Candidate(val name: String, val lines: SyncMatcher.Lines) {
        /** The delay a look first found it fit by the bar, and where that look's stretch ended. */
        internal var firstDelayMs: Long? = null
        internal var firstToMs = 0L
        /** Looks so far, and the best overlap any had: for the log. */
        var looks = 0
            internal set
        var bestR = 0.0
            internal set
        /** Heard plenty of talking and never came near fitting: not looked at again. */
        var ruledOut = false
            internal set
    }

    /** A file that fits where the one in use doesn't: [delayMs] to show its lines with, and the look that found it. */
    class Pick(val name: String, val delayMs: Long, val result: SyncMatcher.Result, val inUseR: Double) {
        override fun toString() = "$name fits at ${SyncMatcher.formatShift(delayMs)} ($result); the file in use r=${"%.3f".format(java.util.Locale.ROOT, inUseR)}"
    }

    private val list = ArrayList<Candidate>()
    /** What the last [look] found for each file, for the log. */
    var lastNote = ""
        private set
    val candidates: List<Candidate> get() = list
    val isEmpty get() = list.none { !it.ruledOut }

    /** Adds a file to try; false when [MAX] are held already or it's held already. */
    fun add(name: String, lines: SyncMatcher.Lines): Boolean {
        if (list.size >= MAX || list.any { it.name == name }) return false
        if (lines.lines.size < MIN_FILE_LINES) return false
        list += Candidate(name, lines)
        return true
    }

    fun clear() = list.clear()

    /**
     * Matches each file held against the talking heard between [fromMs] and [toMs] of [timeline], shifts within
     * [centerMs] ± [rangeMs], and returns the one that fits, if one does. [inUse] is the file in use's best look on the
     * same stretch (null: none); a sure one there means nothing is picked.
     */
    fun look(timeline: SpeechTimeline, fromMs: Long, toMs: Long, inUse: SyncMatcher.Result?,
             centerMs: Long = 0, rangeMs: Long = SyncMatcher.RANGE_MS): Pick? {
        if (inUse?.confident == true || isEmpty) return null
        val (speech, heard) = timeline.snapshot()
        val h = SyncMatcher.heard(speech, heard, (fromMs / 10).toInt(), (toMs / 10).toInt()) ?: return null
        val inUseR = inUse?.r ?: 0.0
        val fits = ArrayList<Fit>()
        val notes = ArrayList<String>()
        for (c in list) {
            if (c.ruledOut) continue
            val res = SyncMatcher.match(h, c.lines, centerMs, rangeMs)
            c.looks++
            if (res.r > c.bestR) c.bestR = res.r
            if (h.speechMs >= RULE_OUT_SPEECH_MS && c.bestR < RULE_OUT_R) {
                c.ruledOut = true
                notes += "${c.name}: ruled out ($res)"
                continue
            }
            if (!passes(res, inUseR)) {
                notes += "${c.name}: $res"
                continue
            }
            // Where its lines start, as for the file in use ([OffsetTracker.lineStarts]): lines staying up after the
            // talking pull the overlap's best early.
            val (delay, why) = OffsetTracker.lineStarts(timeline, c.lines, res.delayMs, fromMs, toMs)
            notes += "${c.name}: $res${if (why.isNotEmpty()) "; $why" else ""}"
            if (delay == null) continue
            // A second way, on its own: where lines start against where sentences start, over every shift in reach, at
            // its best within [ONSETS_AGREE_MS] of it. A wrong file fitting by chance by the overlap seldom does so too.
            // (None over the whole stretch can also be far too many line starts to go by, in fast talk: then the latest
            // part alone.)
            val om = SyncMatcher.onsetMatch(timeline, c.lines, fromMs, toMs, centerMs, rangeMs)
                ?: if (OffsetTracker.REVIEW_FIX && toMs - fromMs > ONSETS_SHORT_MS) SyncMatcher.onsetMatch(timeline, c.lines, toMs - ONSETS_SHORT_MS, toMs, centerMs, rangeMs) else null
            if (om == null || abs(om.delayMs - OffsetTracker.ONSET_LATE_MS - delay) > ONSETS_AGREE_MS) {
                notes += "  (line starts best elsewhere: ${om ?: "too few"})"
                continue
            }
            val first = c.firstDelayMs
            if (first == null || abs(first - delay) > AGREE_MS) {
                // The first time by the bar, or by it at another delay: counted from here.
                c.firstDelayMs = delay
                c.firstToMs = toMs
                continue
            }
            // Talking heard since the first look's stretch ended (the stretches looked at slide, so how much each has
            // says nothing of what's new).
            if (speechBetween(speech, heard, c.firstToMs, toMs) >= AGAIN_SPEECH_MS) fits += Fit(c, res, delay)
        }
        lastNote = notes.joinToString(" | ")
        if (fits.isEmpty()) return null
        val best = fits.maxByOrNull { it.result.r }!!
        // Two fitting at once: only one far ahead of the other is picked (two releases of the same timing are both right,
        // but then either does; a close call between different delays is no call).
        val other = fits.filter { it !== best }.maxByOrNull { it.result.r }
        if (other != null && abs(other.delayMs - best.delayMs) > AGREE_MS && other.result.r > best.result.r * CLEAR_OF_OTHER) return null
        return Pick(best.candidate.name, best.delayMs, best.result, inUseR)
    }

    private fun speechBetween(speech: java.util.BitSet, heard: java.util.BitSet, fromMs: Long, toMs: Long): Long {
        if (toMs <= fromMs) return 0L
        val s = speech.get((fromMs / 10).toInt(), (toMs / 10).toInt())
        s.and(heard.get((fromMs / 10).toInt(), (toMs / 10).toInt()))
        return s.cardinality() * 10L
    }

    private class Fit(val candidate: Candidate, val result: SyncMatcher.Result, val delayMs: Long)

    private fun passes(res: SyncMatcher.Result, inUseR: Double): Boolean =
        res.confident && res.z >= MIN_Z && res.r >= MIN_R && res.runnerUp <= res.r * MAX_RUNNER_UP && inUseR <= res.r * IN_USE_SHARE

    companion object {
        /** Files held besides the one in use. */
        const val MAX = 2
        // Stricter than a file in use is held to ([SyncMatcher]: z 4.5, r 0.15, runner-up 0.8 of the best), and the file in use
        // on the same stretch fitting far worse ([IN_USE_SHARE]).
        const val MIN_Z = 4.5
        const val MIN_R = 0.2
        const val MAX_RUNNER_UP = 0.7
        /** The file in use fits at most this share of the other's overlap on the same stretch. */
        const val IN_USE_SHARE = 0.6
        /** The second look by the bar: within this of the first one's delay, with this much talking heard after the first one's stretch. */
        const val AGREE_MS = 300L
        const val AGAIN_SPEECH_MS = 10_000L
        /** Where lines start, at their best over every shift in reach, within this of the delay picked. */
        const val ONSETS_AGREE_MS = 300L
        /** Where the whole stretch has too many line starts to match by, the latest this much of it. */
        const val ONSETS_SHORT_MS = 150_000L
        /** Of two fitting at once at different delays, the second must be under this share of the first's overlap. */
        const val CLEAR_OF_OTHER = 0.7
        /** Ruled out: never better than this overlap with this much talking heard. */
        const val RULE_OUT_SPEECH_MS = 120_000L
        const val RULE_OUT_R = 0.08
        /** Fewer lines than this: not a subtitle file worth trying. */
        const val MIN_FILE_LINES = 20
    }
}
