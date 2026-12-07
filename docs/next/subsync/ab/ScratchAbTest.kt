package app.fireplayer.subs

import app.fireplayer.subs.FakeFilm.Break
import app.fireplayer.subs.OffsetTracker.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * SCRATCH A/B (not for commit): what the backed fast path adds, on identical films and seeds.
 *  A = backing OFF: the same tracker (prior and its short look unchanged), its private backingMs set to null.
 *  B = backing ON: the default (backingMs = the prior).
 * "Shown" models what AutoSync puts on screen: the prior from the start, a tentative when a NOT_SURE look leaves one,
 * the learned map once there is one.
 */
class ScratchAbTest {

    private val min = 60_000L
    private val out = StringBuilder()
    private fun say(s: String) { println(s); out.append(s).append('\n') }
    private fun save(name: String) { File(OUT_DIR).mkdirs(); File(OUT_DIR, name).writeText(out.toString()) }

    companion object {
        const val OUT_DIR = "docs/next/subsync/ab"
        private val backingField = OffsetTracker::class.java.getDeclaredField("backingMs").apply { isAccessible = true }
    }

    private fun near(expected: Long, actual: Long?, within: Long = 300) = actual != null && abs(expected - actual) <= within

    private fun tracker(lines: SyncMatcher.Lines, priorMs: Long?, backing: Boolean): OffsetTracker {
        val t = if (priorMs == null) OffsetTracker(lines) else OffsetTracker(lines, learnCenterMs = priorMs, priorMs = priorMs)
        assertEquals(priorMs, backingField.get(t))
        if (!backing) { backingField.set(t, null); assertEquals(null, backingField.get(t)) }
        return t
    }

    private inner class Run(val film: FakeFilm, lines: SyncMatcher.Lines, val priorMs: Long, backing: Boolean, hints: Boolean = true) {
        val p = Playback(film, tracker(lines, priorMs, backing), formatHints = hints)
        var shownWrongMs = 0L
        var mapWrongMs = 0L

        fun go(toMs: Long = film.lengthMs, truth: ((Long) -> Long?)? = null): Run {
            var shown = priorMs
            var n = 0
            while (p.posMs < toMs) {
                val before = p.posMs
                p.play(minOf(p.posMs + 1_010, toMs))
                val span = p.posMs - before
                while (n < p.decisions.size) {
                    if (p.decisions[n].outcome == Outcome.NOT_SURE) p.tracker.tentativeMs?.let { shown = it }
                    n++
                }
                val m = p.tracker.delayAt(p.posMs)
                if (m != null) shown = m
                val t = truth?.invoke(p.posMs) ?: continue
                if (abs(shown - t) > 300) shownWrongMs += span
                if (m != null && abs(m - t) > 300) mapWrongMs += span
            }
            return this
        }

        val learned get() = p.decisions.filter { it.outcome == Outcome.LEARNED }
        val first get() = learned.firstOrNull()
        val learnedAt get() = first?.toMs
        val backedLearned get() = first?.let { OffsetTracker.BACKED in it.note } == true
        val backedNotes get() = p.decisions.count { OffsetTracker.BACKED in it.note }
        val backedOnce get() = p.decisions.count { OffsetTracker.BACKED in it.note && it.outcome == Outcome.NOT_SURE && it.note.startsWith("sure once") }
    }

    /** Truth for a film without ads in the way: none inside an ad piece. */
    private fun plainTruth(film: FakeFilm): (Long) -> Long? = { ms -> if (film.ads.any { ms >= it.fromMs && ms < it.toMs }) null else film.truthAt(ms) }

    // Harness self-checks: A never backed; where B's backed path said nothing, A and B decided exactly the same.
    private var pairs = 0
    private var aBackedNotes = 0
    private var silent = 0
    private var silentSame = 0
    private var notBackedLearnedSameTime = 0
    private var notBackedLearned = 0

    private fun pair(a: Run, b: Run) {
        pairs++
        aBackedNotes += a.backedNotes
        if (b.backedNotes == 0) {
            silent++
            if (a.p.decisions.map { it.toString() } == b.p.decisions.map { it.toString() }) silentSame++
        }
        if (!b.backedLearned) {
            notBackedLearned++
            if (a.learnedAt == b.learnedAt && a.first?.delayMs == b.first?.delayMs) notBackedLearnedSameTime++
        }
    }

    private fun harness(): String =
        "harness: pairs $pairs, A backed notes $aBackedNotes, B silent $silent (A==B decisions in $silentSame), " +
            "B not learned by backed path $notBackedLearned (same learned time+delay as A in $notBackedLearnedSameTime)"

    private fun median(xs: List<Long>): Double {
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] / 1000.0 else (s[s.size / 2 - 1] + s[s.size / 2]) / 2000.0
    }

    private fun timing(name: String, rows: List<Triple<String, Run, Run>>) {
        val ta = rows.map { (_, a, _) -> a.learnedAt ?: a.film.lengthMs }
        val tb = rows.map { (_, _, b) -> b.learnedAt ?: b.film.lengthMs }
        val sooner = ta.indices.count { tb[it] <= ta[it] - 5_000 }
        val later = ta.indices.count { tb[it] >= ta[it] + 5_000 }
        val soonerAny = ta.indices.count { tb[it] < ta[it] }
        val laterAny = ta.indices.count { tb[it] > ta[it] }
        val kept = rows.count { it.third.backedLearned }
        val unA = rows.count { it.second.learnedAt == null }
        val unB = rows.count { it.third.learnedAt == null }
        val wrongA = rows.count { (_, a, _) -> a.learned.any { !near(1_300, it.delayMs) } }
        val wrongB = rows.count { (_, _, b) -> b.learned.any { !near(1_300, it.delayMs) } }
        say("== $name: films ${rows.size}")
        say(String.format(java.util.Locale.ROOT, "%-34s %8s %8s %8s %s", "film", "A s", "B s", "B-A s", "B how"))
        for ((label, a, b) in rows) {
            val x = a.learnedAt ?: a.film.lengthMs
            val y = b.learnedAt ?: b.film.lengthMs
            say(String.format(java.util.Locale.ROOT, "%-34s %8.1f %8.1f %8.1f dA=%s dB=%s %s%s%s", label, x / 1000.0, y / 1000.0, (y - x) / 1000.0, a.first?.delayMs, b.first?.delayMs,
                if (b.backedLearned) "BACKED" else b.first?.note?.take(40) ?: "not learned",
                if (a.learnedAt == null) " [A unlearned]" else "", if (b.learnedAt == null) " [B unlearned]" else ""))
        }
        say(String.format(java.util.Locale.ROOT,
            "SUMMARY $name films=%d soonerB(>=5s)=%d laterB(>=5s)=%d soonerAny=%d laterAny=%d meanA=%.1f meanB=%.1f medianA=%.1f medianB=%.1f keptByBacked=%d unlearnedA=%d unlearnedB=%d wrongA=%d wrongB=%d",
            rows.size, sooner, later, soonerAny, laterAny, ta.average() / 1000, tb.average() / 1000, median(ta), median(tb), kept, unA, unB, wrongA, wrongB))
        say(harness())
    }

    @Test
    fun case1Blurred() {
        // The same 24 films as aRightPriorIsBorneOutSoonerWhereMusicBlursTheTalking.
        val rows = ArrayList<Triple<String, Run, Run>>()
        for (seed in 1L..12L) for (noise in listOf(0.2, 0.3)) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = FakeFilm.SPARSE, noise = noise, missed = 0.3)
            val a = Run(film, film.subs, 1_300, backing = false).go(truth = plainTruth(film))
            val b = Run(film, film.subs, 1_300, backing = true).go(truth = plainTruth(film))
            pair(a, b)
            rows += Triple("seed $seed noise $noise", a, b)
        }
        timing("case1 blurred", rows)
        say("shown-wrong s A=${rows.sumOf { it.second.shownWrongMs } / 1000} B=${rows.sumOf { it.third.shownWrongMs } / 1000}; map-wrong s A=${rows.sumOf { it.second.mapWrongMs } / 1000} B=${rows.sumOf { it.third.mapWrongMs } / 1000}")
        save("case1.txt")
    }

    @Test
    fun case2Clear() {
        // The short-look tests' films with clear talking: aRightPriorIsKeptAsItIsByTheShortLook's (noise 0.08, played
        // to the end) and aRightPriorLinesUpWithinTheFirstLines'.
        val rows = ArrayList<Triple<String, Run, Run>>()
        for (seed in 1L..16L) for (pace in listOf(FakeFilm.TALKY, FakeFilm.SPARSE)) for (linger in listOf(0, 900)) {
            val film = FakeFilm.make(seed, minutes = 8, delayMs = 1_300, pace = pace, noise = 0.08, missed = 0.1, lingerMs = linger)
            val a = Run(film, film.subs, 1_300, backing = false).go(truth = plainTruth(film))
            val b = Run(film, film.subs, 1_300, backing = true).go(truth = plainTruth(film))
            pair(a, b)
            rows += Triple("8m seed $seed ${if (pace === FakeFilm.TALKY) "talky" else "sparse"} linger $linger", a, b)
        }
        for (seed in 1L..10L) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = FakeFilm.TALKY)
            val a = Run(film, film.subs, 1_300, backing = false).go(truth = plainTruth(film))
            val b = Run(film, film.subs, 1_300, backing = true).go(truth = plainTruth(film))
            pair(a, b)
            rows += Triple("20m talky seed $seed", a, b)
        }
        timing("case2 clear", rows)
        val shortLook = rows.count { "the last episode's delay" in (it.third.first?.note ?: "") }
        say("B learned by the prior's short look in $shortLook of ${rows.size}")
        say("shown-wrong s A=${rows.sumOf { it.second.shownWrongMs } / 1000} B=${rows.sumOf { it.third.shownWrongMs } / 1000}; map-wrong s A=${rows.sumOf { it.second.mapWrongMs } / 1000} B=${rows.sumOf { it.third.mapWrongMs } / 1000}")
        save("case2.txt")
    }

    private class Tally(val name: String) {
        var runs = 0
        var wrongA = 0
        var wrongB = 0
        var wrongByBackedB = 0
        var backedOnceB = 0
        var backedNotesB = 0
        var learnedA = 0
        var learnedB = 0
        var sooner = 0
        var later = 0
        var shownA = 0L
        var shownB = 0L
        override fun toString() = "$name: runs $runs, wrong LEARNED A $wrongA B $wrongB (B by backed path $wrongByBackedB); learned A $learnedA B $learnedB; " +
            "B sooner(>=5s) $sooner later(>=5s) $later; B sure-once-backed $backedOnceB, B backed notes $backedNotesB; shown-wrong s A ${shownA / 1000} B ${shownB / 1000}"
    }

    private fun tally(t: Tally, a: Run, b: Run, isWrong: (OffsetTracker.Decision) -> Boolean, label: String) {
        pair(a, b)
        t.runs++
        val wa = a.learned.filter(isWrong)
        val wb = b.learned.filter(isWrong)
        if (wa.isNotEmpty()) t.wrongA++
        if (wb.isNotEmpty()) {
            t.wrongB++
            if (wb.any { OffsetTracker.BACKED in it.note }) t.wrongByBackedB++
        }
        if (wa.isNotEmpty() || wb.isNotEmpty()) say("  $label: wrong A=${wa.firstOrNull()} | B=${wb.firstOrNull()}")
        if (a.learnedAt != null) t.learnedA++
        if (b.learnedAt != null) t.learnedB++
        val x = a.learnedAt ?: a.film.lengthMs
        val y = b.learnedAt ?: b.film.lengthMs
        if (y <= x - 5_000) t.sooner++
        if (y >= x + 5_000) t.later++
        t.backedOnceB += b.backedOnce
        t.backedNotesB += b.backedNotes
        t.shownA += a.shownWrongMs
        t.shownB += b.shownWrongMs
    }

    @Test
    fun case3Wrong() {
        val tallies = ArrayList<Tally>()
        // W1: aWrongPriorIsNotTakenWhereMusicBlursTheTalkingEither (144 runs).
        val w1 = Tally("W1 blurred prior 0.6-25 s off").also { tallies += it }
        for (seed in 1L..12L) for (off in listOf(600L, -900L, 1_200L, -2_000L, 4_000L, 25_000L)) for (noise in listOf(0.2, 0.3)) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = 0.3)
            val a = Run(film, film.subs, 1_300 + off, backing = false).go(truth = plainTruth(film))
            val b = Run(film, film.subs, 1_300 + off, backing = true).go(truth = plainTruth(film))
            tally(w1, a, b, { !near(1_300, it.delayMs) }, "W1 seed $seed off $off noise $noise")
        }
        // W2: aWrongPriorIsNeverTaken (60 runs, clear talking).
        val w2 = Tally("W2 clear prior 1.2-25 s off").also { tallies += it }
        for (seed in 1L..10L) for (off in listOf(1_200L, -4_000L, 25_000L)) for (pace in listOf(FakeFilm.TALKY, FakeFilm.SPARSE)) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = pace)
            val a = Run(film, film.subs, 1_300 + off, backing = false).go(truth = plainTruth(film))
            val b = Run(film, film.subs, 1_300 + off, backing = true).go(truth = plainTruth(film))
            tally(w2, a, b, { !near(1_300, it.delayMs) }, "W2 seed $seed off $off")
        }
        // W3/W4: aPriorPlacedOnAWrongBestOfTheSearchIsNotLearned.
        val w3 = Tally("W3 prior on the film's own wrong best").also { tallies += it }
        val w4 = Tally("W4 prior on another film's best (other lines)").also { tallies += it }
        fun worstCase(t: Tally, film: FakeFilm, lines: SyncMatcher.Lines, right: Long?, what: String) {
            val alone = Playback(film, OffsetTracker(lines))
            alone.play(film.lengthMs)
            val wrong = alone.decisions.filter { it.outcome == Outcome.NOT_SURE && it.result != null && (right == null || !near(right, it.delayMs, 400)) }
                .groupBy { Math.floorDiv(it.delayMs + 50, 100L) }.maxByOrNull { it.value.size }?.value?.first()?.delayMs ?: return
            val truth: ((Long) -> Long?)? = if (right == null) null else plainTruth(film)
            val a = Run(film, lines, wrong, backing = false).go(truth = truth)
            val b = Run(film, lines, wrong, backing = true).go(truth = truth)
            // Another film's lines: no delay is right, anything learned is wrong.
            tally(t, a, b, { right == null || !near(right, it.delayMs) }, "$what prior $wrong")
        }
        for (seed in 1L..10L) for (noise in listOf(0.2, 0.3)) {
            val pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)
            worstCase(w3, film, film.subs, 1_300, "W3 seed $seed noise $noise")
        }
        for (seed in 1L..10L) {
            val pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = pace, noise = 0.3, missed = 0.3)
            val other = FakeFilm.make(seed + 100, minutes = 12, delayMs = 1_300, pace = pace, noise = 0.3, missed = 0.3)
            worstCase(w4, film, other.subs, null, "W4 seed $seed")
        }
        // W5: anotherFilmsSubtitlesAreNotBackedByAPrior (16 runs): anything learned is wrong.
        val w5 = Tally("W5 another film's subtitles, saved prior").also { tallies += it }
        for (seed in 1L..8L) for (prior in listOf(1_300L, -25_600L)) {
            val noise = if (seed % 2 == 0L) 0.08 else 0.3
            val pace = if (seed % 4 < 2) FakeFilm.SPARSE else FakeFilm.TALKY
            val film = FakeFilm.make(seed, minutes = 10, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)
            val other = FakeFilm.make(seed + 100, minutes = 10, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)
            val a = Run(film, other.subs, prior, backing = false).go()
            val b = Run(film, other.subs, prior, backing = true).go()
            tally(w5, a, b, { true }, "W5 seed $seed prior $prior")
        }
        // Extra (not in the totals): aPriorALittleOffLeavesTheRightDelayLearned (150-500 ms off, 84 runs).
        val lx = Tally("X prior 150-500 ms off (extra, not in totals)")
        for (seed in 1L..12L) for (off in listOf(150L, -200L, 250L, 300L, -300L, 400L, -500L)) {
            val noise = if (seed % 3 == 0L) 0.08 else 0.3
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1)
            val a = Run(film, film.subs, 1_300 + off, backing = false).go(truth = plainTruth(film))
            val b = Run(film, film.subs, 1_300 + off, backing = true).go(truth = plainTruth(film))
            tally(lx, a, b, { !near(1_300, it.delayMs) }, "X seed $seed off $off")
        }
        for (t in tallies) say(t.toString())
        say(lx.toString())
        say("SUMMARY case3 runs=${tallies.sumOf { it.runs }} wrongA=${tallies.sumOf { it.wrongA }} wrongB=${tallies.sumOf { it.wrongB }} wrongByBackedB=${tallies.sumOf { it.wrongByBackedB }}")
        say(harness())
        save("case3.txt")
    }

    @Test
    fun caseXLittleOff() {
        // aPriorALittleOffLeavesTheRightDelayLearned's 84 runs: where B's backed path made a tentative, what it was and
        // how what is shown differed from A.
        var diff = 0
        for (seed in 1L..12L) for (off in listOf(150L, -200L, 250L, 300L, -300L, 400L, -500L)) {
            val noise = if (seed % 3 == 0L) 0.08 else 0.3
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1)
            val a = Run(film, film.subs, 1_300 + off, backing = false).go(truth = plainTruth(film))
            val b = Run(film, film.subs, 1_300 + off, backing = true).go(truth = plainTruth(film))
            pair(a, b)
            if (b.backedNotes > 0 || a.shownWrongMs != b.shownWrongMs) {
                diff++
                say("seed $seed off $off noise $noise: shown-wrong s A ${a.shownWrongMs / 1000.0} B ${b.shownWrongMs / 1000.0}; learned A ${a.first?.delayMs}@${a.learnedAt?.div(1000)} B ${b.first?.delayMs}@${b.learnedAt?.div(1000)}")
                for (d in b.p.decisions.filter { OffsetTracker.BACKED in it.note }) say("    B: $d")
            }
        }
        say("caseX runs with a backed note or a shown difference: $diff")
        say(harness())
        save("caseX.txt")
    }

    @Test
    fun case4HeldOut() {
        // Held out: seeds 301-304 (no test or tuning used them), bumper (no lines, no ad talk, no format hint) of 30 s
        // at 2, 3 or 4 min, the film then off by the jump; right prior for the cold open.
        val bumps = listOf(400L, 450L, 500L, -400L, -500L, 600L, 1_000L)
        val all = Tally("ALL")
        val byKey = LinkedHashMap<String, Tally>()
        var acrossA = 0
        var acrossB = 0
        var acrossBBacked = 0
        val rows = ArrayList<Triple<String, Run, Run>>()
        for (kind in listOf("blurred", "clear")) for (linger in listOf(0, 900)) for (bump in bumps) for (at in listOf(120_000L, 180_000L, 240_000L)) for (seed in 301L..304L) {
            val noise = if (kind == "blurred") 0.3 else 0.08
            val missed = if (kind == "blurred") 0.3 else 0.1
            val pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = pace, noise = noise, missed = missed,
                breaks = listOf(Break(at, adMs = 30_000, skipMs = 30_000 - bump)), adTalk = false, lingerMs = linger)
            val bumper = film.ads.first()
            val pre = 1_300L
            val post = 1_300L + bump
            val truth: (Long) -> Long? = { ms -> if (ms < bumper.fromMs) pre else if (ms < bumper.toMs) null else post }
            val a = Run(film, film.subs, 1_300, backing = false, hints = false).go(truth = truth)
            val b = Run(film, film.subs, 1_300, backing = true, hints = false).go(truth = truth)
            val isWrong: (OffsetTracker.Decision) -> Boolean = { d ->
                when {
                    d.toMs < bumper.fromMs -> !near(pre, d.delayMs)
                    d.toMs < bumper.toMs -> !near(pre, d.delayMs) && !near(post, d.delayMs)
                    else -> !near(post, d.delayMs)
                }
            }
            val label = "$kind linger $linger bump $bump at ${at / 1000} seed $seed"
            tally(all, a, b, isWrong, label)
            for (key in listOf("$kind", "linger $linger", "bump $bump", "$kind linger $linger")) {
                val t = byKey.getOrPut(key) { Tally(key) }
                t.runs++
                if (a.learned.any(isWrong)) t.wrongA++
                val wb = b.learned.filter(isWrong)
                if (wb.isNotEmpty()) { t.wrongB++; if (wb.any { OffsetTracker.BACKED in it.note }) t.wrongByBackedB++ }
                t.shownA += a.shownWrongMs
                t.shownB += b.shownWrongMs
                if (b.backedLearned) t.learnedB++   // here: B learned by the backed path
            }
            // As aBumperRightAfterTheColdOpenIsNotLearnedAcrossWithAPrior: the cold open's delay learned with 10 s of talking after the bumper heard.
            fun across(r: Run) = r.first?.let { near(pre, it.delayMs, 300) && film.talkMs(bumper.toMs, it.toMs) >= 10_000 } == true
            if (across(a)) acrossA++
            if (across(b)) { acrossB++; if (b.backedLearned) acrossBBacked++ }
            rows += Triple(label, a, b)
        }
        say(all.toString())
        for (t in byKey.values) say("  ${t.name}: runs ${t.runs} wrong A ${t.wrongA} B ${t.wrongB} (backed ${t.wrongByBackedB}); B learned by backed path ${t.learnedB}; shown-wrong s A ${t.shownA / 1000} B ${t.shownB / 1000}")
        say("across the bumper with >=10 s talking after it (as the bumper test): A $acrossA, B $acrossB (B by backed path $acrossBBacked)")
        val ta = rows.map { it.second.learnedAt ?: it.second.film.lengthMs }
        val tb = rows.map { it.third.learnedAt ?: it.third.film.lengthMs }
        say(String.format(java.util.Locale.ROOT, "learn time: meanA %.1f meanB %.1f medianA %.1f medianB %.1f; B learned by backed path %d; B backed sure-once %d",
            ta.average() / 1000, tb.average() / 1000, median(ta), median(tb), rows.count { it.third.backedLearned }, rows.sumOf { it.third.backedOnce }))
        // Where B learned by the backed path: when, against the bumper, and what A did on the same film.
        for ((label, a, b) in rows) if (b.backedLearned) {
            val f = b.first!!
            say("  backed: $label: B ${f.delayMs} at ${f.toMs / 1000} s | A ${a.first?.delayMs} at ${a.first?.toMs?.div(1000)} s | bumper ${b.film.ads.first().fromMs / 1000}-${b.film.ads.first().toMs / 1000} s | shown-wrong s A ${a.shownWrongMs / 1000} B ${b.shownWrongMs / 1000}")
        }
        say("SUMMARY case4 runs=${all.runs} wrongA=${all.wrongA} wrongB=${all.wrongB} wrongByBackedB=${all.wrongByBackedB} shownWrongA=${all.shownA / 1000} shownWrongB=${all.shownB / 1000} soonerB=${all.sooner} laterB=${all.later}")
        say(harness())
        save("case4.txt")
    }
}
