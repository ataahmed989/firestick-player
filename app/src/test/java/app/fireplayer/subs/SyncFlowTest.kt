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
        // the same keeps it when the talking heard since bears it out by itself.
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
            // Never kept on the one look: sure once first (told, unless the search had a delay of its own to tell).
            a.decisions.firstOrNull { it.outcome == Outcome.LEARNED && OffsetTracker.BACKED in it.note }?.let { kept ->
                // And not on the same talking twice: it says since when it had been sure once, and what was heard
                // since then bears the delay out by itself.
                val since = sinceMs(kept)
                assertTrue("seed $seed: $kept", since != null && since < kept.toMs - 5_000)
                assertTrue("seed $seed: $kept", freshZ(a, since!!, kept.toMs, kept.delayMs) >= 1.8)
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
        // It only ever adds a way to be sure (the search goes on the same beside it): sooner in some films, later in none.
        assertTrue("$gains", gains.count { it > 0 } >= 3 && gains.count { it < 0 } == 0)
        assertTrue("$with $without", with.average() < without.average() - 10_000)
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
            // Not even put in use for a look ("sure once"): no look of any run is backed by a delay this far off.
            backed += p.backedNotes().size
            if (learned != null && !near(1_300, learned.delayMs)) { wrongTaken++; println("  seed $seed off $off noise $noise: $learned") }
        }
        println("blurred talking, the last episode's delay wrong: a wrong delay learned $wrongTaken times in $runs ($backed looks with it agreeing)")
        assertEquals(0, wrongTaken)
        assertEquals(0, backed)
    }

    private fun blurred(seed: Long, noise: Double = 0.3, pace: FakeFilm.Pace = FakeFilm.SPARSE, minutes: Int = 20) =
        FakeFilm.make(seed, minutes = minutes, delayMs = 1_300, pace = pace, noise = noise, missed = 0.3)

    private fun Playback.backedNotes() = decisions.filter { OffsetTracker.BACKED in it.note }

    @Test
    fun turnedOnWithTheDelaySavedForTheseSubtitlesItBacksTheSearchAndNeverSlowsIt() {
        // Auto sync turned on where it had found and saved a delay for these subtitles before: handed over as such, a
        // search landing on it counts as with the last episode's. Against the same turning on with nothing saved (the
        // only difference is the delay handed over, and the search itself goes on the same beside it): never later, and
        // in some films it's what keeps the delay. Turned down with Resync, it backs nothing.
        var sooner = 0
        var later = 0
        var backedRuns = 0
        for (seed in 1L..12L) {
            val film = blurred(seed)
            val on = Playback(film, OffsetTracker(film.subs))
            on.tracker.relearn(0, 1_300, on.timeline, reject = false, backingMs = 1_300)
            on.play(film.lengthMs)
            val plain = Playback(film, OffsetTracker(film.subs))
            plain.tracker.relearn(0, 1_300, plain.timeline, reject = false, backingMs = null)
            plain.play(film.lengthMs)
            val resync = Playback(film, OffsetTracker(film.subs))
            resync.tracker.relearn(0, 1_300, resync.timeline, reject = true, backingMs = 1_300)
            resync.play(film.lengthMs)
            on.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.let { assertTrue("seed $seed\n${on.story()}", near(1_300, it.delayMs)) }
            assertTrue("seed $seed\n${resync.story()}", resync.backedNotes().isEmpty())
            assertTrue("seed $seed\n${plain.story()}", plain.backedNotes().isEmpty())
            if (on.decisions.any { it.outcome == Outcome.LEARNED && OffsetTracker.BACKED in it.note }) backedRuns++
            val a = learnedAt(on) ?: film.lengthMs
            val b = learnedAt(plain) ?: film.lengthMs
            if (a < b) sooner++ else if (a > b) later++
        }
        println("turned on with the delay saved for these subtitles: learned sooner than with nothing saved in $sooner of 12, later in $later; kept with it agreeing in $backedRuns")
        assertTrue("sooner $sooner later $later backed $backedRuns", later == 0 && backedRuns >= 1 && backedRuns >= sooner)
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
        // The tracker carries on through Check sync (the same lines): the last episode's delay it was made with is the
        // delay the viewer doubts, so the short look at it is over too. Clear talking, where that look would be sure
        // within seconds: nothing after the press is put down to the last episode's delay, by any way.
        var shortLookBefore = 0
        for (seed in 1L..8L) for (pressAt in listOf(8_000L, 20_000L)) {
            val film = FakeFilm.make(seed, minutes = 6, delayMs = 1_300, pace = FakeFilm.TALKY)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            p.play(pressAt)
            val before = p.decisions.size
            p.tracker.relearn(pressAt, 1_300, p.timeline, reject = false, backingMs = AutoSync.backingOf(asked = true, byHand = false, savedMs = 1_300))
            p.play(film.lengthMs)
            val after = p.decisions.drop(before)
            assertTrue("seed $seed press $pressAt\n${p.story()}", after.none { "the last episode's delay" in it.note || OffsetTracker.BACKED in it.note })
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
        // ever kept as it is within 300 ms of right. A look backed by it is this film's talking saying where: within
        // 150 ms of right, or (where the film's first minutes themselves read a little off, by no more than 300 ms)
        // what the same film learns with no last episode at all.
        var learnedRuns = 0
        var backed = 0
        var worst = 0L
        var runs = 0
        var offButOwn = 0
        var worstBacked = 0L
        for (seed in 1L..12L) for (off in listOf(150L, -200L, 250L, 300L, -300L, 400L, -500L)) {
            val noise = if (seed % 3 == 0L) 0.08 else 0.3
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = if (seed % 2 == 0L) FakeFilm.SPARSE else FakeFilm.TALKY, noise = noise, missed = if (noise > 0.1) 0.3 else 0.1)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300 + off, priorMs = 1_300 + off))
            p.play(film.lengthMs)
            runs++
            for (d in p.backedNotes()) worstBacked = maxOf(worstBacked, abs(d.delayMs - 1_300))
            for (d in p.backedNotes().filter { !near(1_300, it.delayMs, 150) }) {
                val alone = Playback(film, OffsetTracker(film.subs))
                alone.play(film.lengthMs)
                val own = alone.decisions.firstOrNull { it.outcome == Outcome.LEARNED }?.delayMs
                offButOwn++
                // Only looked like it for a look or two (in use, not kept), it's within 150 ms of the last episode's;
                // kept, it's within 300 ms of right.
                assertTrue("seed $seed off $off: $d, alone $own\n${p.story()}", near(d.delayMs, own, 100) && near(1_300, own, 300) &&
                    near(1_300, d.delayMs, if (d.outcome == Outcome.LEARNED) 300 else abs(off) + 150))
            }
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED } ?: continue
            learnedRuns++
            if (OffsetTracker.BACKED in learned.note) backed++
            val err = abs(learned.delayMs - 1_300)
            worst = maxOf(worst, err)
            // The short look at the last episode's delay, early on little talking, can't always tell delays this close
            // apart: it may start out on it (put right by the fine-tuning later). Any search does better than it.
            // (From 300 ms off on; closer than that, a search's own first reading of a film is no nearer than the prior.)
            if ("the last episode's delay" !in learned.note && abs(off) >= 300) assertTrue("seed $seed off $off: $learned\n${p.story()}", err < abs(off))
            assertTrue("seed $seed off $off: $learned\n${p.story()}", err <= maxOf(abs(off), 300L) && err <= 300)
            if (learned.delayMs == 1_300 + off) assertTrue("seed $seed off $off: the last episode's own delay kept\n${p.story()}", abs(off) <= 300)
        }
        println("the last episode's delay 150-500 ms off: learned in $learnedRuns of $runs ($backed with it agreeing; looks backed by it at most $worstBacked ms off, $offButOwn of them over 150 ms off: the same as the film learns with no last episode), at most $worst ms from the right delay")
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

    /** Since when (film ms, to the second) a delay kept with the delay from before agreeing had been sure once. */
    private fun sinceMs(kept: OffsetTracker.Decision): Long? =
        Regex("since (\\d+):(\\d\\d):(\\d\\d)").find(kept.note)?.destructured?.let { (h, m, s) -> (h.toLong() * 3600 + m.toLong() * 60 + s.toLong()) * 1000 }

    /** How far [delayMs] stands out on the talking heard from [fromMs] to [toMs] alone (as the tracker measures it). */
    private fun freshZ(p: Playback, fromMs: Long, toMs: Long, delayMs: Long): Double {
        val h = SyncMatcher.heard(p.timeline.speech, p.timeline.heard, (fromMs / 10).toInt(), (toMs / 10).toInt() + 1) ?: return 0.0
        return SyncMatcher.zAt(h, p.film.subs, delayMs, 1_300, SyncMatcher.RANGE_MS)
    }

    @Test
    fun aDelayBackedOnceIsDroppedWhenTheTalkingSinceIsAtAnotherDelay() {
        // The delay from before agreeing makes a search's best sure once. From that very look on, the film is at
        // another delay (0.6 to 1.5 s off: what a bumper does, too close for the search to tell from the first while
        // most of what it looks at is the old talking). The next look is of nearly the same talking and says the same
        // again; only the talking since can tell, and it must: the delay from before is never kept by that look.
        var planted = 0
        var keptAcross = 0
        var anyAcross = 0
        for (seed in 1L..12L) for (noise in listOf(0.2, 0.3)) for (bump in listOf(1_000L, -800L, 600L, 1_500L)) {
            val film = blurred(seed, noise)
            val after = FakeFilm.make(seed, minutes = 20, delayMs = 1_300 + bump, pace = FakeFilm.SPARSE, noise = noise, missed = 0.3)
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300))
            var once: OffsetTracker.Decision? = null
            while (p.posMs < film.lengthMs - 5 * min && once == null && p.tracker.learning) {
                val n = p.decisions.size
                p.play(p.posMs + 1_010)
                once = p.decisions.drop(n).firstOrNull { it.outcome == Outcome.NOT_SURE && OffsetTracker.BACKED in it.note && it.note.startsWith("sure once") }
            }
            if (once == null) continue
            planted++
            val n = p.decisions.size
            p.film = after
            p.play(once.toMs + 4 * min)
            val first = p.decisions.drop(n).firstOrNull { it.outcome == Outcome.LEARNED } ?: continue
            if (near(1_300, first.delayMs, 300)) {
                anyAcross++
                if (OffsetTracker.BACKED in first.note) { keptAcross++; println("  seed $seed noise $noise bump $bump: $first") }
            }
        }
        println("sure once with the delay from before agreeing, then the talking at another delay: $planted films, the old delay kept by the next look in $keptAcross (by any way in $anyAcross)")
        assertTrue("planted $planted", planted >= 20)
        assertEquals(0, keptAcross)
    }

    @Test
    fun aBumperRightAfterTheColdOpenIsNotLearnedAcrossWithAPrior() {
        // A new episode with the last one's start delay known and right for the cold open; a bumper with no lines and
        // no change of format at 2.5 to 4 min, and the film 0.6 to 1 s off after it. Blurred talking, so no look is sure
        // of everything heard: with ten seconds of talking heard after the bumper, the delay from before agreeing
        // never makes the cold open's delay the one learned.
        var runs = 0
        var backedAcross = 0
        var otherAcross = 0
        for (seed in 1L..8L) for (at in listOf(150_000L, 200_000L, 240_000L)) for (bump in listOf(1_000L, -800L, 600L)) {
            val film = FakeFilm.make(seed, minutes = 12, delayMs = 1_300, pace = FakeFilm.SPARSE, noise = 0.3, missed = 0.3,
                breaks = listOf(Break(at, adMs = 30_000, skipMs = 30_000 - bump)), adTalk = false)
            val bumperEnd = film.ads.first().toMs
            val p = Playback(film, OffsetTracker(film.subs, learnCenterMs = 1_300, priorMs = 1_300), formatHints = false)
            p.play(film.lengthMs)
            runs++
            val learned = p.decisions.firstOrNull { it.outcome == Outcome.LEARNED } ?: continue
            if (near(1_300, learned.delayMs, 300) && film.talkMs(bumperEnd, learned.toMs) >= 10_000) {
                if (OffsetTracker.BACKED in learned.note) { backedAcross++; println("  seed $seed at $at bump $bump: $learned") } else otherAcross++
            }
        }
        println("a bumper after the cold open, the last episode's delay known: the cold open's delay learned with 10 s of talking after it heard, " +
            "with the delay from before agreeing in $backedAcross of $runs (by the other ways in $otherAcross)")
        assertEquals(0, backedAcross)
    }

    @Test
    fun aPriorPlacedOnAWrongBestOfTheSearchIsNotLearned() {
        // The worst a wrong prior can be: just where this film's own search has a best that isn't the right delay (the
        // one its unsure looks pointed to most often, at least 400 ms off). Then looks do land on the delay from before,
        // and what stands between that and a wrong delay kept is the rest of the proof. Never learned there.
        var runs = 0
        var onIt = 0
        var tentative = 0
        var longest = 0L
        fun worstCase(film: FakeFilm, lines: SyncMatcher.Lines, right: Long?, what: String) {
            val alone = Playback(film, OffsetTracker(lines))
            alone.play(film.lengthMs)
            val wrong = alone.decisions.filter { it.outcome == Outcome.NOT_SURE && it.result != null && (right == null || !near(right, it.delayMs, 400)) }
                .groupBy { Math.floorDiv(it.delayMs + 50, 100L) }.maxByOrNull { it.value.size }?.value?.first()?.delayMs ?: return
            val p = Playback(film, OffsetTracker(lines, learnCenterMs = wrong, priorMs = wrong))
            p.play(film.lengthMs)
            runs++
            if (p.decisions.any { it.result != null && near(wrong, it.delayMs, 150) }) onIt++
            val once = p.backedNotes().filter { it.outcome == Outcome.NOT_SURE && it.note.startsWith("sure once") }
            tentative += once.size
            for (o in once) {
                val next = p.decisions.firstOrNull { it.toMs > o.toMs && it.outcome != Outcome.WAIT && !(OffsetTracker.BACKED in it.note && it.outcome == Outcome.NOT_SURE) }
                longest = maxOf(longest, (next?.toMs ?: film.lengthMs) - o.toMs)
            }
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
        println("the prior placed on a wrong best of the film's own search: $runs films, a look's best on it again in $onIt, " +
            "sure once with it agreeing $tentative times (in use ${longest / 1000} s at most), never learned")
        assertTrue("runs $runs on it $onIt", runs >= 20 && onIt >= runs / 2)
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
