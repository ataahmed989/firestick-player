package app.fireplayer.subs

import app.fireplayer.subs.OffsetTracker.Outcome
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The delay one look was sure of ([OffsetTracker.tentativeMs]), put in use before it's confirmed: how often it's shown for
 * a wrong file, and, where listening gives up without confirming, whether it or the delay from before (the prior) is the
 * better one to leave. Off unless TENTATIVE_BENCH is set; TENTATIVE_SEEDS picks the seeds ("1-8", "301-332").
 */
class TentativeBench {

    private val min = 60_000L

    private fun seeds(): LongRange {
        val (a, b) = (System.getenv("TENTATIVE_SEEDS") ?: "1-8").split('-').map { it.trim().toLong() }
        return a..b
    }

    /** One run to the first give-up (or [toMs]): what was shown, and for how long. */
    private class Run(film: FakeFilm, lines: SyncMatcher.Lines, val prior: Long?) {
        val p = Playback(film, if (prior == null) OffsetTracker(lines) else OffsetTracker(lines, learnCenterMs = prior, priorMs = prior))
        var tentatives = 0
        var tentativeShownMs = 0L
        var gaveUp = false
        var learned: Long? = null
        /** What a tentative left in use when listening gave up (null: none was). */
        var leftAtGiveUp: Long? = null
        fun go(toMs: Long): Run {
            var n = 0
            var shown: Long? = null
            while (p.posMs < toMs && !gaveUp && learned == null) {
                val before = p.posMs
                p.play(minOf(p.posMs + 1_010, toMs))
                while (n < p.decisions.size) {
                    val d = p.decisions[n++]
                    when (d.outcome) {
                        Outcome.NOT_SURE -> p.tracker.tentativeMs?.let { t -> if (shown == null || abs(t - shown!!) > 300) tentatives++; shown = t }
                        Outcome.LEARNED -> learned = d.delayMs
                        Outcome.GAVE_UP -> { gaveUp = true; leftAtGiveUp = shown }
                        else -> {}
                    }
                }
                if (shown != null) tentativeShownMs += p.posMs - before
            }
            return this
        }
    }

    private fun film(seed: Long, talky: Boolean, noise: Double) =
        FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = if (talky) FakeFilm.TALKY else FakeFilm.SPARSE,
            noise = noise, missed = if (noise > 0.1) 0.3 else 0.1)

    @Test
    fun bench() {
        assumeTrue("set TENTATIVE_BENCH to run", System.getenv("TENTATIVE_BENCH") != null)
        val seeds = seeds()
        println("seeds $seeds")
        // 1. A wrong file in use (another film's lines), the last episode's delay as the prior, as on the TV.
        var runs = 0; var withTentative = 0; var shownMs = 0L; var leftAfter = 0; var wrongLearned = 0
        for (seed in seeds) for (talky in listOf(true, false)) for (noise in listOf(0.08, 0.3, 0.5)) for (prior in listOf<Long?>(300, null)) {
            val f = film(seed, talky, noise)
            val wrong = film(seed + 7_919, talky, 0.08).subs
            val r = Run(f, wrong, prior).go(8 * min)
            runs++
            if (r.tentatives > 0) withTentative++
            shownMs += r.tentativeShownMs
            if (r.leftAtGiveUp != null) leftAfter++
            if (r.learned != null) {
                wrongLearned++
                val d = r.p.decisions.first { it.outcome == Outcome.LEARNED }
                println("  LEARNED on a wrong file: seed $seed talky $talky noise $noise prior $prior at ${d.toMs / 1000} s: ${d.delayMs} ms ${d.note} | ${d.result}")
            }
        }
        println("wrong file: runs $runs, a one-look delay shown in $withTentative (${shownMs / 1000} s in all), left in use at the give-up in $leftAfter, learned (wrong) $wrongLearned")

        // 2. The right file, hard to match: where listening gives up with a one-look delay in use, is it right? And is the
        // prior (right, 1 s off, or none) better or worse to leave?
        for (prior in listOf<Long?>(1_300, 300, null)) {
            var n = 0; var gave = 0; var left = 0; var leftRight = 0; var tent = 0; var tentWrong = 0; var learnedN = 0
            for (seed in seeds) for (talky in listOf(true, false)) for (noise in listOf(0.3, 0.5, 0.6)) {
                val f = film(seed, talky, noise)
                val r = Run(f, film(seed, talky, 0.0).subs, prior).go(8 * min)
                n++
                tent += r.tentatives
                if (r.learned != null) learnedN++
                if (r.gaveUp) gave++
                r.leftAtGiveUp?.let { left++; if (abs(it - 1_300) <= 300) leftRight++ else tentWrong++ }
            }
            println("right file, prior $prior: runs $n, learned $learnedN, gave up $gave, one-look delay left at give-up $left (right $leftRight, wrong $tentWrong), one-look delays shown $tent")
        }
    }
}
