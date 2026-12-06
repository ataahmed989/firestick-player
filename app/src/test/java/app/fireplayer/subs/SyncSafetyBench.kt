package app.fireplayer.subs

import app.fireplayer.subs.FakeFilm.Break
import app.fireplayer.subs.OffsetTracker.Outcome
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Wrong "sure" delays and time to Matched / Synced over many made-up films: lines that stay up after the talking,
 * bumpers that shift the timing by 0.4–0.6 s, and wrong last-episode delays. Prints one table per group to compare
 * versions by. Off unless SYNC_BENCH is set (it takes minutes); SYNC_BENCH_SEEDS picks the seeds ("1-8", or
 * "1001-1032" for the held-out set), SYNC_BENCH_OUT a file to write the tables to.
 *
 * Matched: the first time a delay is in use from a look (the tentative a NOT_SURE look leaves, or a learned one).
 * Synced: the first LEARNED. Wrong: more than 300 ms from the truth where the proof ended.
 */
class SyncSafetyBench {

    private val min = 60_000L
    private val out = StringBuilder()
    private fun say(s: String) { println(s); out.append(s).append('\n') }

    private fun seeds(): LongRange {
        val s = System.getenv("SYNC_BENCH_SEEDS") ?: "1-8"
        val (a, b) = s.split('-').map { it.trim().toLong() }
        return a..b
    }

    private class Run(val label: String, val film: FakeFilm, val tracker: OffsetTracker, val truth: (Long) -> Long?, val prior: Long?) {
        val p = Playback(film, tracker)
        var matchedAt: Long? = null
        var matchedDelay: Long? = null
        var shownWrongMs = 0L
        var mapWrongMs = 0L
        fun go(toMs: Long): Run {
            var shown = prior
            var n = 0
            while (p.posMs < toMs) {
                val before = p.posMs
                p.play(minOf(p.posMs + 1_010, toMs))
                while (n < p.decisions.size) {
                    val d = p.decisions[n]
                    if (d.outcome == Outcome.NOT_SURE) p.tracker.tentativeMs?.let {
                        shown = it
                        if (matchedAt == null) { matchedAt = d.toMs; matchedDelay = it }
                    }
                    if (d.outcome == Outcome.LEARNED && matchedAt == null) { matchedAt = d.toMs; matchedDelay = d.delayMs }
                    n++
                }
                val m = p.tracker.delayAt(p.posMs)
                if (m != null) shown = m
                val t = truth(p.posMs) ?: continue
                val span = p.posMs - before
                val s = shown
                if (s != null && abs(s - t) > 300) shownWrongMs += span
                if (m != null && abs(m - t) > 300) mapWrongMs += span
            }
            return this
        }
        val learned get() = p.decisions.filter { it.outcome == Outcome.LEARNED }
        val syncedAt get() = learned.firstOrNull()?.toMs
        /** LEARNED decisions more than 300 ms from the truth where their proof ended (in an ad: from both sides). */
        fun wrongLearned(): List<OffsetTracker.Decision> = learned.filter { d ->
            val t = truth(d.toMs)
            if (t != null) abs(d.delayMs - t) > 300 else true
        }
        /** MOVED / TUNED decisions (a new delay put in force) more than 300 ms from the truth where their proof ended. */
        fun wrongMoves(): List<OffsetTracker.Decision> = p.decisions.filter { d ->
            (d.outcome == Outcome.MOVED || d.outcome == Outcome.TUNED) && truth(d.toMs)?.let { abs(d.delayMs - it) > 300 } == true
        }
        /** KEPT decisions (the delay in use called right) more than 300 ms from the truth. */
        fun wrongKept(): Int = p.decisions.count { d -> d.outcome == Outcome.KEPT && truth(d.toMs)?.let { abs(d.delayMs - it) > 300 } == true }
        val matchedWrong get() = matchedDelay?.let { md -> matchedAt?.let { truth(it) }?.let { abs(md - it) > 300 } } ?: false
    }

    private class Group(val name: String) {
        val runs = ArrayList<Run>()
        fun q(xs: List<Long>, f: Double) = if (xs.isEmpty()) -1 else xs.sorted()[minOf(xs.size - 1, (xs.size * f).toInt())] / 1000
        fun row(): String {
            val n = runs.size
            val wrong = runs.count { it.wrongLearned().isNotEmpty() }
            val matched = runs.mapNotNull { it.matchedAt }
            val synced = runs.mapNotNull { it.syncedAt }
            val m30 = matched.count { it <= 30_000 }
            val s60 = synced.count { it <= 60_000 }
            val err = runs.mapNotNull { r -> r.learned.firstOrNull()?.let { d -> r.truth(d.toMs)?.let { d.delayMs - it } } }
            val meanErr = if (err.isEmpty()) 0.0 else err.average()
            val absErr = if (err.isEmpty()) 0.0 else err.map { abs(it).toDouble() }.average()
            return String.format(java.util.Locale.ROOT,
                "%-34s n=%4d wrongSure=%3d wrongMove=%3d keptWrong=%4d matchedWrong=%3d synced=%4d unsynced=%3d | matched s med %3d p75 %3d | synced s med %3d p75 %3d | <=30s matched %3d <=60s synced %3d | err mean %+5.0f |err| %4.0f ms | shownWrong s %6d mapWrong s %6d",
                name, n, wrong, runs.count { it.wrongMoves().isNotEmpty() }, runs.sumOf { it.wrongKept() }, runs.count { it.matchedWrong }, synced.size, n - synced.size, q(matched, 0.5), q(matched, 0.75), q(synced, 0.5), q(synced, 0.75),
                m30, s60, meanErr, absErr, runs.sumOf { it.shownWrongMs } / 1000, runs.sumOf { it.mapWrongMs } / 1000)
        }
    }

    private fun tracker(film: FakeFilm, prior: Long?) =
        if (prior == null) OffsetTracker(film.subs) else OffsetTracker(film.subs, learnCenterMs = prior, priorMs = prior)

    @Test
    fun bench() {
        assumeTrue("set SYNC_BENCH to run", System.getenv("SYNC_BENCH") != null)
        val seeds = seeds()
        say("seeds $seeds")
        val groups = LinkedHashMap<String, Group>()
        fun g(name: String) = groups.getOrPut(name) { Group(name) }
        val wrongs = ArrayList<String>()
        val moves = ArrayList<String>()
        val all = ArrayList<Run>()
        val only = System.getenv("SYNC_BENCH_ONLY")
        fun keep(r: Run, vararg names: String) {
            all += r
            for (n in names) g(n).runs += r
            r.wrongLearned().firstOrNull()?.let { wrongs += "${r.label}: $it" }
            r.wrongMoves().firstOrNull()?.let { moves += "${r.label}: $it" }
        }

        // 1. Lines that stay up after the talking, no prior and the right prior.
        if (only == null || only == "linger") for (seed in seeds) for (pace in listOf(FakeFilm.TALKY, FakeFilm.SPARSE)) for (noise in listOf(0.08, 0.3)) for (linger in listOf(0, 300, 600, 900, 1500)) {
            val film = FakeFilm.make(seed, minutes = 8, delayMs = 1_300, pace = pace, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1, lingerMs = linger)
            val truth: (Long) -> Long? = { 1_300L }
            val kind = if (noise > 0.1) "blurred" else "clear"
            val label = "linger $linger $kind ${if (pace === FakeFilm.TALKY) "talky" else "sparse"} seed $seed"
            keep(Run("$label no prior", film, tracker(film, null), truth, null).go(8 * min), "linger $linger, no prior", "all no prior", "$kind no prior")
            keep(Run("$label right prior", film, tracker(film, 1_300), truth, 1_300).go(8 * min), "linger $linger, right prior", "all right prior")
        }

        // 2. A bumper (no lines, no ad talk, no format hint) shifting the timing by 0.4–0.6 s, early in the film.
        if (only == null || only == "bump") for (seed in seeds) for (noise in listOf(0.08, 0.3)) for (linger in listOf(0, 900)) for (bump in listOf(400L, -400L, 500L, -500L, 600L, -600L)) for (at in listOf(60_000L, 150_000L)) {
            val film = FakeFilm.make(seed, minutes = 10, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise,
                missed = if (noise > 0.1) 0.3 else 0.1, breaks = listOf(Break(at, adMs = 30_000, skipMs = 30_000 - bump)), adTalk = false, lingerMs = linger)
            val bumper = film.ads.first()
            val post = 1_300L + bump
            val truth: (Long) -> Long? = { ms -> if (ms < bumper.fromMs) 1_300L else if (ms < bumper.toMs) null else post }
            val label = "bump $bump at ${at / 1000} linger $linger noise $noise seed $seed"
            for (prior in listOf(null, 1_300L)) {
                val r = Run("$label prior $prior", film, tracker(film, prior), truth, prior)
                r.go(10 * min)
                keep(r, "bump ${if (prior == null) "no prior" else "right prior"} linger $linger", "all bumps")
            }
        }

        // 3. Wrong last-episode delays.
        if (only == null || only == "prior") for (seed in seeds) for (noise in listOf(0.08, 0.3)) for (off in listOf(-1_300L, 300L, -300L, 500L, -500L, 5_000L, -5_000L, 30_000L, -30_000L)) {
            val film = FakeFilm.make(seed, minutes = 10, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise,
                missed = if (noise > 0.1) 0.3 else 0.1, lingerMs = if (seed % 3 == 0L) 900 else 0)
            val prior = 1_300 + off
            val r = Run("wrong prior $off noise $noise seed $seed", film, tracker(film, prior), { 1_300L }, prior).go(10 * min)
            keep(r, "wrong prior ${if (abs(off) <= 500) "0.3-0.5 s" else if (off == -1_300L) "0 (default)" else "5-30 s"}", "all wrong priors")
        }

        for (gr in groups.values) say(gr.row())
        say("wrong sure (${wrongs.size}):")
        for (w in wrongs.take(80)) say("  $w")
        say("wrong moves (${moves.size}):")
        for (w in moves.take(40)) say("  $w")
        // The runs whose delay in use was wrong longest, and the decisions that left it so.
        say("longest wrong in the map:")
        for (r in all.sortedByDescending { it.mapWrongMs }.take(8).filter { it.mapWrongMs > 0 }) {
            say("  ${r.label}: ${r.mapWrongMs / 1000} s")
            for (d in r.p.decisions.filter { it.outcome != Outcome.WAIT && it.outcome != Outcome.NOT_SURE }) {
                val t = r.truth(d.toMs)
                say("    ${d.toMs / 1000} s ${d.outcome} ${d.delayMs} (truth ${t ?: "ad"})")
            }
            say("    map: " + r.p.tracker.segments.joinToString { "${it.fromMs / 1000} s: ${it.delayMs}" })
        }
        System.getenv("SYNC_BENCH_OUT")?.let { File(it).writeText(out.toString()) }
    }
}
