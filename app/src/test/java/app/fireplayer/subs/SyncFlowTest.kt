package app.fireplayer.subs

import app.fireplayer.subs.FakeFilm.Break
import app.fireplayer.subs.OffsetTracker.Outcome
import app.fireplayer.subs.OffsetTracker.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The parts of auto sync that make its sources work together, on made-up films: Resync checking one stretch again and
 * keeping the rest, a new episode starting from the last one's delay, and the talking checking the film's own subtitles.
 */
class SyncFlowTest {

    private val min = 60_000L

    private fun near(expected: Long, actual: Long?, within: Long = 300) = actual != null && abs(expected - actual) <= within

    private fun Playback.story() = decisions.filter { it.outcome != Outcome.WAIT }.joinToString("\n") { "  $it" }

    private fun threeBreaks(seed: Long) = FakeFilm.make(seed, minutes = 48, delayMs = 1_300, pace = FakeFilm.TALKY,
        breaks = listOf(Break(12 * min, adMs = 45_000, skipMs = 41_300), Break(24 * min, adMs = 30_000, skipMs = 25_000),
            Break(36 * min, adMs = 60_000, skipMs = 52_000)))

    private fun truth(film: FakeFilm) = film.pieces.filter { it.delayMs != null }.map { Segment(it.fromMs, it.delayMs!!) }

    @Test
    fun linesStayingUpAfterTheTalkingAreNotLearnedEarly() {
        // Lines that stay up 0.6-0.9 s after the talking pull the overlap's best early while it reports sure: these films
        // were all learned 0.4-0.6 s early before line starts checked the overlap (SyncSafetyBench, seeds 1-2). Now
        // regressions: each learned within 300 ms, or not learned yet.
        val cases = listOf(
            Triple(1L, FakeFilm.SPARSE, 0.08 to 600), Triple(1L, FakeFilm.SPARSE, 0.08 to 900),
            Triple(1L, FakeFilm.TALKY, 0.3 to 600), Triple(1L, FakeFilm.TALKY, 0.3 to 900), Triple(2L, FakeFilm.TALKY, 0.3 to 600),
        )
        var learned = 0
        for ((seed, pace, nl) in cases) {
            val (noise, linger) = nl
            val film = FakeFilm.make(seed, minutes = 8, delayMs = 1_300, pace = pace, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1, lingerMs = linger)
            val p = Playback(film, OffsetTracker(film.subs))
            p.play(8 * min)
            val first = p.decisions.filter { it.outcome == Outcome.LEARNED }
            assertTrue("seed $seed linger $linger noise $noise: $first", first.all { near(1_300, it.delayMs) })
            if (first.isNotEmpty()) learned++
        }
        assertTrue("learned $learned of ${cases.size}", learned >= 4)
    }

    @Test
    fun resyncWithEverythingRightKeepsEveryDelay() {
        // All four delays known and right; Resync in the third stretch: nothing changes, anywhere.
        for (seed in 1L..6L) {
            val film = threeBreaks(seed)
            val known = truth(film)
            val p = Playback(film, OffsetTracker(film.subs, known))
            p.play(30 * min)
            p.tracker.recheck(30 * min, p.timeline, reject = true)
            p.play(40 * min)
            val segs = p.tracker.segments
            assertTrue("seed $seed: $segs\n${p.story()}", segs.size == known.size && segs.indices.all { near(known[it].delayMs, segs[it].delayMs, 150) && near(known[it].fromMs, segs[it].fromMs, 1_000) })
            assertTrue("seed $seed\n${p.story()}", p.moves.isEmpty())
        }
    }

    @Test
    fun resyncFixesTheStretchItsInAndKeepsTheRest() {
        // The third stretch's delay is wrong by 3 s (found wrongly, say); the others are right. Resync there puts the
        // third right, from where it starts, and leaves the first, second and fourth as they were.
        var fixed = 0
        val seeds = 1L..8L
        for (seed in seeds) {
            val film = threeBreaks(seed)
            val right = truth(film)
            val wrong = right.mapIndexed { k, s -> if (k == 2) Segment(s.fromMs, s.delayMs + 3_000) else s }
            val p = Playback(film, OffsetTracker(film.subs, wrong, guessing = false))
            p.play(28 * min)
            p.tracker.recheck(28 * min, p.timeline, reject = true)
            p.play(35 * min)
            val segs = p.tracker.segments
            // Never anything else touched.
            assertTrue("seed $seed: $segs\n${p.story()}", near(right[0].delayMs, p.tracker.delayAt(5 * min)))
            assertTrue("seed $seed: $segs\n${p.story()}", near(right[1].delayMs, p.tracker.delayAt(20 * min)))
            assertTrue("seed $seed: $segs\n${p.story()}", near(right[3].delayMs, p.tracker.delayAt(45 * min)))
            if (near(right[2].delayMs, p.tracker.delayAt(30 * min)) && near(right[2].delayMs, p.tracker.delayAt(26 * min))) fixed++
        }
        println("Resync in a stretch 3 s off: put right within 7 min in $fixed of ${seeds.count()}, the other stretches kept in all")
        assertTrue("fixed $fixed", fixed >= seeds.count() - 1)
    }

    @Test
    fun aRightPriorLinesUpWithinTheFirstLines() {
        val gains = ArrayList<Long>()
        for (seed in 1L..10L) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = FakeFilm.TALKY)
            val withPrior = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            withPrior.play(10 * min)
            val without = Playback(film, OffsetTracker(film.subs))
            without.play(10 * min)
            val a = withPrior.decisions.first { it.outcome == Outcome.LEARNED }
            val b = without.decisions.first { it.outcome == Outcome.LEARNED }
            assertTrue("seed $seed\n${withPrior.story()}", near(1_300, a.delayMs))
            gains += b.toMs - a.toMs
        }
        gains.sort()
        println("the last episode's delay, right: learned ${gains.first() / 1000}..${gains.last() / 1000} s sooner (median ${gains[gains.size / 2] / 1000})")
        assertTrue("$gains", gains[gains.size / 2] > 0)
    }

    /** When the first delay was learned (film ms heard), or null. */
    private fun learnedAt(p: Playback): Long? = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.toMs

    @Test
    fun aRightPriorIsNeverWrongWhereMusicBlursTheTalking() {
        // Music and effects marked as talking, and lines missed: the short look at the last episode's delay seldom
        // stands out, and the search takes minutes either way. Whatever is learned with the last episode's delay known
        // is the right delay, and no later than with nothing known.
        val with = ArrayList<Long>()
        val without = ArrayList<Long>()
        var shortLook = 0
        for (seed in 1L..12L) for (noise in listOf(0.2, 0.3)) {
            val film = blurred(seed, noise)
            val a = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            a.play(film.lengthMs)
            val b = Playback(film, OffsetTracker(film.subs))
            b.play(film.lengthMs)
            a.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.let {
                assertTrue("seed $seed\n${a.story()}", near(1_300, it.delayMs))
                if ("the last episode's delay" in it.note) shortLook++
            }
            with += learnedAt(a) ?: film.lengthMs
            without += learnedAt(b) ?: film.lengthMs
        }
        val gains = with.indices.map { without[it] - with[it] }.sorted()
        println("blurred talking, the last episode's delay right: learned after ${with.sorted()[with.size / 2] / 1000} s (median; " +
            "${without.sorted()[without.size / 2] / 1000} s without it), mean ${with.average().toLong() / 1000} s (${without.average().toLong() / 1000} s without); " +
            "by the short look in $shortLook of ${with.size}; gains ${gains.map { it / 1000 }}")
        // And knowing it never makes the search itself later.
        assertTrue("$gains", gains.none { it < 0 })
    }

    @Test
    fun aWrongPriorIsNotTakenWhereMusicBlursTheTalkingEither() {
        // The same blurred films, the last episode's delay off by 0.6 s to 25 s either way: the search's best landing
        // on it mustn't make it the delay learned. Whatever is learned is the right one.
        var wrongTaken = 0
        var runs = 0
        for (seed in 1L..12L) for (off in listOf(600L, -900L, 1_200L, -2_000L, 4_000L, 25_000L)) for (noise in listOf(0.2, 0.3)) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = 0.3)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300 + off, priorMs = 1_300 + off))
            p.play(film.lengthMs)
            runs++
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED }
            if (learned != null && !near(1_300, learned.delayMs)) { wrongTaken++; println("  seed $seed off $off noise $noise: $learned") }
        }
        println("blurred talking, the last episode's delay wrong: a wrong delay learned $wrongTaken times in $runs")
        assertEquals(0, wrongTaken)
    }

    private fun blurred(seed: Long, noise: Double = 0.3, pace: FakeFilm.Pace = FakeFilm.SPARSE, minutes: Int = 20) =
        FakeFilm.make(seed, minutes = minutes, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)

    @Test
    fun checkSyncEndsTheShortLookAtTheLastEpisodesDelay() {
        // The tracker carries on through Check sync (the same lines): the last episode's delay it was made with is the
        // delay the viewer doubts, so the short look at it is over too. Clear talking, where that look would be sure
        // within seconds: nothing after the press is put down to the last episode's delay.
        var shortLookBefore = 0
        for (seed in 1L..8L) for (pressAt in listOf(8_000L, 20_000L)) {
            val film = FakeFilm.make(seed, minutes = 6, delayMs = 1_300, pace = FakeFilm.TALKY)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            p.play(pressAt)
            val before = p.decisions.size
            p.tracker.relearn(pressAt, 1_300, p.timeline, reject = false)
            p.play(film.lengthMs)
            val after = p.decisions.drop(before)
            assertTrue("seed $seed press $pressAt\n${p.story()}", after.none { "the last episode's delay" in it.note })
            // Without the press, the same film is learned by that short look (so the check above means something).
            val plain = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            plain.play(film.lengthMs)
            if (plain.decisions.any { it.outcome == Outcome.LEARNED && "the last episode's delay" in it.note }) shortLookBefore++
        }
        assertTrue("short look without the press: $shortLookBefore", shortLookBefore >= 12)
    }

    @Test
    fun aPriorALittleOffLeavesTheRightDelayLearned() {
        // The last episode's delay 150 to 500 ms off this one's. Whichever way the first delay is found, it's within
        // 300 ms of right and no further from it than the last episode's was; the last episode's own delay is only
        // ever kept as it is within 300 ms of right.
        var learnedRuns = 0
        var worst = 0L
        var runs = 0
        for (seed in 1L..12L) for (off in listOf(150L, -200L, 250L, 300L, -300L, 400L, -500L)) {
            val noise = if (seed % 3 == 0L) 0.08 else 0.3
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300 + off, priorMs = 1_300 + off))
            p.play(film.lengthMs)
            runs++
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED } ?: continue
            learnedRuns++
            val err = abs(learned.delayMs - 1_300)
            worst = maxOf(worst, err)
            // The short look at the last episode's delay, early on little talking, can't always tell delays this close
            // apart: it may start out on it (put right by the fine-tuning later). Any search does better than it.
            // (From 300 ms off on; closer than that, a search's own first reading of a film is no nearer than the prior.)
            if ("the last episode's delay" !in learned.note && abs(off) >= 300) assertTrue("seed $seed off $off: $learned\n${p.story()}", err < abs(off))
            assertTrue("seed $seed off $off: $learned\n${p.story()}", err <= maxOf(abs(off), 300L) && err <= 300)
            if (learned.delayMs == 1_300 + off) assertTrue("seed $seed off $off: the last episode's own delay kept\n${p.story()}", abs(off) <= 300)
        }
        println("the last episode's delay 150-500 ms off: learned in $learnedRuns of $runs, at most $worst ms from the right delay")
        assertTrue("learned $learnedRuns of $runs", learnedRuns >= runs * 3 / 4)
        assertTrue("worst $worst", worst <= 300)
    }

    @Test
    fun aRightPriorIsKeptAsItIsByTheShortLook() {
        // The last episode's delay right for this one too (the usual case), and the short look bearing it out on a few
        // lines: it's that delay that is kept as it is, not wherever those few lines' best happens to fall, unless the
        // talking clearly fits its own best better (seldom, and never over 300 ms away). Also where lines stay up after the talking, so that a
        // whole range of delays fits a few lines equally.
        var kept = 0
        var moved = 0
        var worst = 0L
        for (seed in 1L..16L) for (pace in listOf(FakeFilm.TALKY, FakeFilm.SPARSE)) for (noise in listOf(0.08, 0.3)) for (linger in listOf(0, 900)) {
            val film = FakeFilm.make(seed, minutes = 8, delayMs = 1_300, pace = pace, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1, lingerMs = linger)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            p.play(6 * min)
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.takeIf { "the last episode's delay" in it.note } ?: continue
            val err = abs(learned.delayMs - 1_300)
            worst = maxOf(worst, err)
            if (err == 0L) kept++ else { moved++; println("  seed $seed noise $noise linger $linger: $learned") }
        }
        println("the last episode's delay right, borne out by the short look: kept as it is in $kept of ${kept + moved}, else at most $worst ms off")
        // (Taking the few lines' own best whenever it was over 150 ms off, as for a while, kept 43 of these 59.)
        assertTrue("kept $kept of ${kept + moved}", kept >= 50 && kept >= (kept + moved) * 5 / 6)
        assertTrue("moved $moved of ${kept + moved}, worst $worst", worst <= 300)
    }

    @Test
    fun aPriorPlacedOnAWrongBestOfTheSearchIsNotLearned() {
        // The worst a wrong prior can be: just where this film's own search has a best that isn't the right delay (the
        // one its unsure looks pointed to most often, at least 400 ms off). Then looks do land on the last episode's
        // delay, and what stands between that and a wrong delay kept is the proof the short look and the search each
        // need. Never learned there.
        var runs = 0
        var onIt = 0
        fun worstCase(film: FakeFilm, lines: SyncMatcher.Lines, right: Long?, what: String) {
            val alone = Playback(film, OffsetTracker(lines))
            alone.play(film.lengthMs)
            val wrong = alone.decisions.filter { it.outcome == Outcome.NOT_SURE && it.result != null && (right == null || !near(right, it.delayMs, 400)) }
                .groupBy { Math.floorDiv(it.delayMs + 50, 100L) }.maxByOrNull { it.value.size }?.value?.first()?.delayMs ?: return
            val p = Playback(film, OffsetTracker(lines, learnCenterMs = wrong, priorMs = wrong))
            p.play(film.lengthMs)
            runs++
            if (p.decisions.any { it.result != null && near(wrong, it.delayMs, 150) }) onIt++
            val learned = p.decisions.filter { it.outcome == Outcome.LEARNED }
            assertTrue("$what, prior on the wrong best $wrong: $learned\n${p.story()}", learned.none { near(wrong, it.delayMs, 300) })
        }
        for (seed in 1L..10L) for (noise in listOf(0.2, 0.3)) {
            val pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY
            worstCase(blurred(seed, noise, pace), blurred(seed, noise, pace).subs, 1_300, "seed $seed noise $noise")
        }
        // And with another film's lines altogether, where every best is a wrong one.
        for (seed in 1L..10L) {
            val pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY
            val film = blurred(seed, 0.3, pace, minutes = 12)
            worstCase(film, blurred(seed + 100, 0.3, pace, minutes = 12).subs, null, "seed $seed, another film's lines")
        }
        println("the prior placed on a wrong best of the film's own search: $runs films, a look's best on it again in $onIt, never learned")
        assertTrue("runs $runs on it $onIt", runs >= 20 && onIt >= runs / 2)
    }

    @Test
    fun anotherFilmsSubtitlesAreNotLearnedAtAPrior() {
        // The wrong subtitles altogether (another film's lines against this film's talking), with a delay saved from the
        // last episode: it's never the delay learned.
        var learnedAny = 0
        var runs = 0
        for (seed in 1L..8L) for (prior in listOf(1_300L, -25_600L)) {
            val noise = if (seed % 2 == 0L) 0.08 else 0.3
            val pace = if (seed % 4 < 2) FakeFilm.SPARSE else FakeFilm.TALKY
            val film = FakeFilm.make(seed, minutes = 10, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)
            val other = FakeFilm.make(seed + 100, minutes = 10, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)
            val p = Playback(film, OffsetTracker(other.subs, learnCenterMs = prior, priorMs = prior))
            p.play(film.lengthMs)
            runs++
            val learned = p.decisions.filter { it.outcome == Outcome.LEARNED }
            if (learned.isNotEmpty()) learnedAny++
            assertTrue("learned: seed $seed prior $prior noise $noise: $learned", learned.none { near(prior, it.delayMs, 300) })
        }
        println("another film's subtitles with a saved prior: $runs runs, something learned (elsewhere) in $learnedAny")
    }

    @Test
    fun givingUpSaysWhyOnceAndTellsSubtitlesTimedForAnotherSpeed() {
        // Subtitles that run 25/23.976 too fast (timed for a film at 25 pictures a second, this one at 23.976), from a
        // quarter of an hour in: the lines drift off by 2.5 s a minute, no delay fits, and it gives up. The log gets
        // one line of numbers then (and one more only after it has begun afresh), and in it the lines stretched by
        // 25/23.976 are what fits.
        var gaveUp = 0
        for (seed in 1L..8L) {
            val film = FakeFilm.make(seed, minutes = 40, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY)
            val fast = film.subs.scaled(23.976 / 25)
            val p = Playback(film, OffsetTracker(fast), startMs = 15 * min)
            p.play(15 * min + OffsetTracker.LEARN_MAX_MS + 2 * min)
            // (A drifting file taken for right on some short stretch isn't this test's.)
            if (p.decisions.any { it.outcome == Outcome.LEARNED }) continue
            gaveUp++
            val first = p.decisions.first { it.outcome == Outcome.GAVE_UP }
            val told = p.decisions.mapNotNull { it.diagnosis }
            assertEquals("seed $seed: $told", 1, told.size)
            assertEquals(first.diagnosis, told[0])
            assertTrue("seed $seed: ${told[0]}", told[0].startsWith("gave up, by the numbers: heard 360 s, ") && told[0].endsWith("best speed: ×25/23.976"))
            // Only giving up carries it, and what was decided reads as it did.
            assertTrue(p.decisions.all { it.diagnosis == null || it.outcome == Outcome.GAVE_UP })
            assertTrue(first.toString(), "by the numbers" !in first.toString())
            if (seed == 1L) println("  ${told[0]}")
            p.tracker.learnAgain()
            p.play(p.posMs + OffsetTracker.LEARN_MAX_MS + min)
            if (p.decisions.none { it.outcome == Outcome.LEARNED }) assertEquals(2, p.decisions.mapNotNull { it.diagnosis }.size)
        }
        assertTrue("gave up in $gaveUp of 8", gaveUp >= 6)
        // The right speed, lines that fit nowhere (another film's): no speed is made out to be the answer by standing
        // far out, and what it costs, against an ordinary search of the same six minutes.
        val film = FakeFilm.make(3, minutes = 20, delayMs = 1_300, pace = FakeFilm.TALKY)
        val other = FakeFilm.make(103, minutes = 20, delayMs = 1_300, pace = FakeFilm.TALKY)
        val p = Playback(film, OffsetTracker(other.subs))
        p.play(6 * min)
        var line = ""
        val t0 = System.nanoTime()
        repeat(20) { line = p.tracker.giveUpDiagnosis(p.timeline, 0, 6 * min) }
        val t1 = System.nanoTime()
        repeat(20) { SyncMatcher.match(SyncMatcher.heard(p.timeline.speech, p.timeline.heard, 0, 36_001)!!, other.subs, 0, SyncMatcher.RANGE_MS) }
        val t2 = System.nanoTime()
        println("  $line\n  the numbers at giving up: ${(t1 - t0) / 20_000_000.0} ms here, one search of the same six minutes ${(t2 - t1) / 20_000_000.0} ms")
        assertEquals(line, 6, Regex("×[0-9./]+ \\S+ s r=").findAll(line.substringAfter("another speed")).count())
        assertTrue(line, line.endsWith("best speed: none stands out"))
    }

    @Test
    fun theTimingLinesForTheLogSayHowLongAndHow() {
        assertEquals("sync timing: estimate after 12.3 s of listening (14.0 s after the subtitle was chosen), prior confirmed, short look: +1.3 s",
            AutoSync.timingLine("estimate", 12_300, 14_000, AutoSync.methodOf("the last episode's delay, borne out (z=3.1 since)", false), 1_300))
        assertEquals("full search", AutoSync.methodOf("sure once", false))
        assertEquals("full search, sentence starts", AutoSync.methodOf("by sentence starts, borne out", false))
        assertEquals("the film's own subtitles", AutoSync.methodOf("", true))
        assertTrue(AutoSync.timingLine("sure", -5, 0, "full search", 0).startsWith("sync timing: sure after 0.0 s of listening (0.0 s after"))
    }

    @Test
    fun aWrongPriorIsNeverTaken() {
        // The last episode started 1.2 s, 4 s or 25 s off this one: never learned, the right one is.
        var wrongTaken = 0
        var runs = 0
        for (seed in 1L..10L) for (off in listOf(1_200L, -4_000L, 25_000L)) for (pace in listOf(FakeFilm.TALKY, FakeFilm.SPARSE)) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = pace)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300 + off, priorMs = 1_300 + off))
            p.play(film.lengthMs)
            runs++
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED }
            if (learned != null && !near(1_300, learned.delayMs)) wrongTaken++
        }
        println("the last episode's delay, wrong: taken $wrongTaken times in $runs")
        assertEquals(0, wrongTaken)
    }

    @Test
    fun theTalkingAgreesWithRightDelaysAndNotWithWrongOnes() {
        val verdicts = HashMap<String, Int>()
        for (seed in 1L..10L) {
            val film = threeBreaks(seed)
            val p = Playback(film, OffsetTracker(film.subs, truth(film)))
            p.play(film.lengthMs)
            for (from in listOf(3 * min, 15 * min, 27 * min)) {
                val right = CrossCheck.judge(p.timeline, film.subs, truth(film), from, from + 2 * min)
                val off = CrossCheck.judge(p.timeline, film.subs, truth(film).map { Segment(it.fromMs, it.delayMs + 5_000) }, from, from + 2 * min)
                val little = CrossCheck.judge(p.timeline, film.subs, truth(film), from, from + 15_000)
                if (off.verdict != CrossCheck.Verdict.DISAGREES) println("  off, seed $seed: $off")
                verdicts.merge("right ${right.verdict}", 1, Int::plus)
                verdicts.merge("off ${off.verdict}", 1, Int::plus)
                assertTrue("seed $seed right: $right", right.verdict != CrossCheck.Verdict.DISAGREES)
                assertTrue("seed $seed off: $off", off.verdict != CrossCheck.Verdict.AGREES)
                assertEquals(CrossCheck.Verdict.UNSURE, little.verdict)
            }
        }
        println("checked against the talking (2 min): $verdicts")
        assertTrue("$verdicts", (verdicts["right AGREES"] ?: 0) >= 25)
        assertTrue("$verdicts", (verdicts["off DISAGREES"] ?: 0) >= 25)
    }

    @Test
    fun howLongSyncingTookReads() {
        // The Subtitle delay window's badge: "Synced in 14 s", or in minutes from 100 s on.
        assertEquals("1 s", AutoSync.tookText(400))
        assertEquals("14 s", AutoSync.tookText(14_200))
        assertEquals("99 s", AutoSync.tookText(99_400))
        assertEquals("2 min", AutoSync.tookText(100_000))
        assertEquals("2 min", AutoSync.tookText(125_000))
        assertEquals("4 min", AutoSync.tookText(215_000))
    }

    @Test
    fun subtitleSources() {
        assertEquals("720p hdtv x264 avs", AutoSync.sourceOf("Legion.S01E04.720p.HDTV.x264-AVS"))
        assertEquals(AutoSync.sourceOf("Legion.S01E04.720p.HDTV.x264-AVS"), AutoSync.sourceOf("Legion.S01E05.Chapter.5.720p.HDTV.x264-AVS.srt"))
        assertEquals("1080p web h264 ntb", AutoSync.sourceOf("The.Show.S02E01.1080p.WEB.H264-NTb"))
        assertEquals("any", AutoSync.sourceOf("Legion 1x04"))
    }

    @Test
    fun aFileSayingNothingOfItsSourceStartsWithoutTheShowsDelay() {
        // On the TV: Legion of Super Heroes E1's file started at E7's delay (−5.2 s, the words found −0.6 s), as neither
        // name says how it's timed. Only files of a source named alike share the show's start.
        assertNull(AutoSync.startSource("Legion of Super Heroes - S01 E01 - Man of Tomorrow"))
        assertNull(AutoSync.startSource("Legion Of Super Heroes - S01e07 - Brain Drain"))
        assertNull(AutoSync.startSource("Legion 1x04"))
        assertNull(AutoSync.startSource(null))
        assertEquals("720p hdtv x264 avs", AutoSync.startSource("Legion.S01E04.720p.HDTV.x264-AVS"))
    }
}
