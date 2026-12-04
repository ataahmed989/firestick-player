package app.fireplayer.subs

import app.fireplayer.subs.FakeFilm.Break
import app.fireplayer.subs.OffsetTracker.Outcome
import app.fireplayer.subs.OffsetTracker.Segment
import org.junit.Assert.assertEquals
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
    fun aRightPriorIsBorneOutSoonerWhereMusicBlursTheTalking() {
        // Music and effects marked as talking, and lines missed: the short look at the last episode's delay seldom
        // stands out, and a search sure on its own takes minutes. The search's best landing on the delay from before
        // (one shift in the thousands it tries), and each half of the talking's too, is sure once; the next look saying
        // the same keeps it.
        val with = ArrayList<Long>()
        val without = ArrayList<Long>()
        var backedKept = 0
        for (seed in 1L..12L) for (noise in listOf(0.2, 0.3)) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = FakeFilm.SPARSE, noise = noise, missed = 0.3)
            val a = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            a.play(film.lengthMs)
            val b = Playback(film, OffsetTracker(film.subs))
            b.play(film.lengthMs)
            a.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.let { assertTrue("seed $seed\n${a.story()}", near(1_300, it.delayMs)) }
            // Never kept on the one look: sure once first, then a later look the same.
            a.decisions.firstOrNull { it.outcome == Outcome.LEARNED && OffsetTracker.BACKED in it.note }?.let { kept ->
                val once = a.decisions.firstOrNull { it.outcome == Outcome.NOT_SURE && OffsetTracker.BACKED in it.note && it.note.startsWith("sure once") }
                assertTrue("seed $seed\n${a.story()}", once != null && once.toMs < kept.toMs && near(once.delayMs, kept.delayMs, 100))
                assertTrue("seed $seed: $kept", kept.result!!.z >= 3.0 && kept.result!!.runnerUp <= kept.result!!.r * SyncMatcher.MAX_RUNNER_UP)
                backedKept++
            }
            with += learnedAt(a) ?: film.lengthMs
            without += learnedAt(b) ?: film.lengthMs
        }
        val gains = with.indices.map { without[it] - with[it] }.sorted()
        println("blurred talking, the last episode's delay right: learned after ${with.sorted()[with.size / 2] / 1000} s (median; " +
            "${without.sorted()[without.size / 2] / 1000} s without it), mean ${with.average().toLong() / 1000} s (${without.average().toLong() / 1000} s without); " +
            "kept with it agreeing in $backedKept of ${with.size}; gains ${gains.map { it / 1000 }}")
        // Before this rule the same films took 257 s (median) with the last episode's delay known, as without it. It
        // only ever adds a way to be sure: sooner in a good part of the films, later in none.
        assertTrue("$gains", gains.count { it > 0 } >= with.size / 4 && gains.count { it < 0 } == 0)
        assertTrue("$with $without", with.average() < without.average() - 15_000)
        assertTrue("$with $without", with.sorted()[with.size / 2] < without.sorted()[without.size / 2])
    }

    @Test
    fun aWrongPriorIsNotTakenWhereMusicBlursTheTalkingEither() {
        // The same blurred films, the last episode's delay off by 0.6 s to 25 s either way: the search's best landing
        // on it mustn't make it the delay learned. Whatever is learned is the right one.
        var wrongTaken = 0
        var backed = 0
        var runs = 0
        for (seed in 1L..12L) for (off in listOf(600L, -900L, 1_200L, -2_000L, 4_000L, 25_000L)) for (noise in listOf(0.2, 0.3)) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = 0.3)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300 + off, priorMs = 1_300 + off))
            p.play(film.lengthMs)
            runs++
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED }
            if (learned != null && OffsetTracker.BACKED in learned.note) backed++
            if (learned != null && !near(1_300, learned.delayMs)) { wrongTaken++; println("  seed $seed off $off noise $noise: $learned") }
        }
        println("blurred talking, the last episode's delay wrong: a wrong delay learned $wrongTaken times in $runs ($backed learned with it agreeing)")
        assertEquals(0, wrongTaken)
    }

    private fun blurred(seed: Long, noise: Double = 0.3, pace: FakeFilm.Pace = FakeFilm.SPARSE, minutes: Int = 20) =
        FakeFilm.make(seed, minutes = minutes, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)

    private fun Playback.backedNotes() = decisions.filter { OffsetTracker.BACKED in it.note }

    @Test
    fun turnedOnWithTheDelaySavedForTheseSubtitlesItIsBorneOutSooner() {
        // Auto sync turned on where it had found and saved a delay for these subtitles before: handed over as such, a
        // search landing on it counts as with the last episode's; turned down with Resync, it doesn't.
        var sooner = 0
        var later = 0
        for (seed in 1L..12L) {
            val film = blurred(seed)
            val on = Playback(film, OffsetTracker(film.subs))
            on.tracker.relearn(0, 1_300, on.timeline, reject = false, backingMs = 1_300)
            on.play(film.lengthMs)
            val resync = Playback(film, OffsetTracker(film.subs))
            resync.tracker.relearn(0, 1_300, resync.timeline, reject = true, backingMs = 1_300)
            resync.play(film.lengthMs)
            on.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.let { assertTrue("seed $seed\n${on.story()}", near(1_300, it.delayMs)) }
            assertTrue("seed $seed\n${resync.story()}", resync.backedNotes().isEmpty())
            val a = learnedAt(on) ?: film.lengthMs
            val b = learnedAt(resync) ?: film.lengthMs
            if (a < b) sooner++ else if (a > b) later++
        }
        println("turned on with the delay saved for these subtitles: learned sooner than after Resync in $sooner of 12, later in $later")
        assertTrue("sooner $sooner later $later", sooner > later)
    }

    @Test
    fun theDelayMerelyInUseNeverBacksASearch() {
        // Found afresh with a delay in use that nobody vouches for: the 0 it starts at, or one left over (right by
        // chance here, the worst case: every search lands on it). In use isn't proof: nothing is ever backed by it.
        for (seed in 1L..6L) for ((inUse, delay) in listOf(0L to 0L, 1_300L to 1_300L, 1_500L to 1_300L, -25_600L to 1_300L)) {
            val film = FakeFilm.make(seed, minutes = 10, delayMs = delay, pace = FakeFilm.SPARSE, noise = 0.3, missed = 0.3)
            val p = Playback(film, OffsetTracker(film.subs))
            p.tracker.relearn(0, inUse, p.timeline, reject = false)
            p.play(film.lengthMs)
            assertTrue("seed $seed in use $inUse\n${p.story()}", p.backedNotes().isEmpty())
            // Nor with nothing said at all (no last episode, no Resync): the 0 it looks around.
            if (inUse == 0L) {
                val plain = Playback(film, OffsetTracker(film.subs))
                plain.play(film.lengthMs)
                assertTrue("seed $seed\n${plain.story()}", plain.backedNotes().isEmpty())
            }
        }
    }

    @Test
    fun checkSyncAndHandDelaysBackNothing() {
        // What AutoSync hands the search when it starts afresh with a delay in use: only what auto sync itself saved
        // for these subtitles, and only when it's turned on; never after Check sync, never the viewer's own delay.
        assertEquals(1_300L, AutoSync.backingOf(asked = false, byHand = false, savedMs = 1_300))
        assertEquals(0L, AutoSync.backingOf(asked = false, byHand = false, savedMs = 0))
        assertEquals(null, AutoSync.backingOf(asked = false, byHand = false, savedMs = null))
        assertEquals(null, AutoSync.backingOf(asked = true, byHand = false, savedMs = 1_300))
        assertEquals(null, AutoSync.backingOf(asked = false, byHand = true, savedMs = 1_300))
        assertEquals(null, AutoSync.backingOf(asked = true, byHand = true, savedMs = 1_300))
        // Check sync on the tracker: found afresh from the right delay in use, nothing handed over, nothing backed.
        for (seed in 1L..6L) {
            val film = blurred(seed, minutes = 10)
            val p = Playback(film, OffsetTracker(film.subs))
            p.play(90_000)
            p.tracker.relearn(90_000, 1_300, p.timeline, reject = false, backingMs = AutoSync.backingOf(asked = true, byHand = false, savedMs = 1_300))
            p.play(film.lengthMs)
            assertTrue("seed $seed\n${p.story()}", p.backedNotes().isEmpty())
        }
    }

    @Test
    fun aPriorALittleOffLeavesTheRightDelayLearned() {
        // The last episode's delay 300 to 500 ms off this one's. A search's best must be closer to it than that to count
        // as "on it", so it backs next to nothing; where it does, what's kept is what this film's talking says, within
        // 150 ms of right. Whichever way the first delay is found, it's nearer the right one than the last episode's was.
        var learnedRuns = 0
        var backed = 0
        var worst = 0L
        var runs = 0
        var offButOwn = 0
        for (seed in 1L..12L) for (off in listOf(300L, -300L, 400L, -500L)) {
            val noise = if (seed % 3 == 0L) 0.08 else 0.3
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300 + off, priorMs = 1_300 + off))
            p.play(film.lengthMs)
            runs++
            // Backed, it's still this film's talking that says where: within 150 ms of right, or (where the film's
            // first minutes themselves read a little off) what the same film learns with no last episode at all.
            for (d in p.backedNotes().filter { !near(1_300, it.delayMs, 150) }) {
                val alone = Playback(film, OffsetTracker(film.subs))
                alone.play(film.lengthMs)
                val own = alone.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.delayMs
                offButOwn++
                assertTrue("seed $seed off $off: $d, alone $own\n${p.story()}", near(d.delayMs, own, 100))
            }
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED } ?: continue
            learnedRuns++
            if (OffsetTracker.BACKED in learned.note) backed++
            worst = maxOf(worst, abs(learned.delayMs - 1_300))
            // The short look at the last episode's delay, early on little talking, can't tell delays this close apart:
            // it may start out on it (put right by the fine-tuning later). Any search does better than it.
            if ("the last episode's delay" !in learned.note) assertTrue("seed $seed off $off: $learned\n${p.story()}", abs(learned.delayMs - 1_300) < abs(off))
            assertTrue("seed $seed off $off: $learned\n${p.story()}", abs(learned.delayMs - 1_300) <= abs(off))
        }
        println("the last episode's delay 300-500 ms off: learned in $learnedRuns of $runs ($backed with it agreeing, $offButOwn look(s) of those over 150 ms off: the same as the film learns with no last episode), at most $worst ms from the right delay")
        assertTrue("learned $learnedRuns of $runs", learnedRuns >= runs * 3 / 4)
    }

    @Test
    fun anotherFilmsSubtitlesAreNotBackedByAPrior() {
        // The wrong subtitles altogether (another film's lines against this film's talking), with a delay saved from the
        // last episode: no look is ever backed by it, and it's never the delay learned or put in use.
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
            assertTrue("backed: seed $seed prior $prior noise $noise\n${p.story()}", p.backedNotes().isEmpty())
            val learned = p.decisions.filter { it.outcome == Outcome.LEARNED }
            if (learned.isNotEmpty()) learnedAny++
            assertTrue("learned: seed $seed prior $prior noise $noise: $learned", learned.none { near(prior, it.delayMs, 300) })
        }
        println("another film's subtitles with a saved prior: backed 0 times in $runs, something learned (elsewhere) in $learnedAny")
    }

    @Test
    fun theTimingLinesForTheLogSayHowLongAndHow() {
        assertEquals("sync timing: estimate after 12.3 s of listening (14.0 s after the subtitle was chosen), prior confirmed, short look: +1.3 s",
            AutoSync.timingLine("estimate", 12_300, 14_000, AutoSync.methodOf("the last episode's delay, borne out (z=3.1 since)", false), 1_300))
        assertEquals("prior confirmed, full search agreeing", AutoSync.methodOf("sure once, ${OffsetTracker.BACKED}", false))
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
}
