package app.fireplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Live TV's frame timing ([LivePacer]) on a modelled screen at 59.94 Hz, the TV's own rate (live channels never switch
 * it): Media3's times wobble [jitterMs] either way; the screen shows a frame at its first refresh from the time it's
 * given, and only the newest of those due at one refresh; the pacer hears of a frame shown three frames later. Counted
 * from the second second on: the first frames go out on Media3's times until one has been seen on the screen.
 */
class LivePacerTest {

    private class Channel(
        val fps: Double,
        val jitterMs: Double = 0.0,
        val phase: Double = 0.0,
        val driftPpm: Double = 0.0,
        val dropEvery: Int = 0,
        val tvHz: Double = 59.94,
        seed: Long = 1,
    ) {
        val tvNs = (1e9 / tvHz).toLong()
        val frameNs = (1e9 / fps).toLong()
        val pacer = LivePacer()
        private val random = java.util.Random(seed)
        private val sent = ArrayList<Long>()
        private val warm = fps.toInt()
        /** Refresh → the frame shown at it. */
        val shown = java.util.TreeMap<Long, Int>()
        var replaced = 0
        var skipped = 0
        var dropped = 0
        /** The furthest a frame was shown from its time (without the wobble), in refreshes. */
        var furthest = 0.0

        fun play(frames: Int, jumpAt: Int = -1, jumpNs: Long = 0L): Channel {
            val base = 1_000L * tvNs + (phase * tvNs).toLong()
            var missing = 0
            for (k in 0 until frames) {
                val ideal = base + (k * frameNs * (1 + driftPpm * 1e-6)).toLong() + if (jumpAt in 0..k) jumpNs else 0L
                val release = ideal + ((random.nextDouble() * 2 - 1) * jitterMs * 1e6).toLong()
                val counted = k >= warm
                if (dropEvery > 0 && k % dropEvery == dropEvery - 1) {
                    if (counted && k < frames - 1) dropped++
                    missing++
                    continue
                }
                val out = pacer.paced(release, true, tvNs, 1, frameNs, missing)
                missing = 0
                if (pacer.move == FramePacer.SAME) {
                    if (counted) skipped++
                    continue
                }
                sent += out
                val refresh = Math.floorDiv(out + tvNs - 1, tvNs)
                val before = shown.put(refresh, k)
                if (before != null && before >= warm) replaced++
                if (counted && (jumpAt < 0 || k !in jumpAt until jumpAt + warm)) {
                    furthest = maxOf(furthest, abs(refresh * tvNs - ideal).toDouble() / tvNs)
                }
                if (sent.size >= 3) {
                    val heard = Math.floorDiv(sent[sent.size - 3] + tvNs - 1, tvNs) * tvNs
                    pacer.rendered(heard, true, tvNs, 1)
                }
            }
            return this
        }

        /** Frames lost: two sent for one refresh (only one shows), or not sent at all. */
        val lost: Int get() = replaced + skipped

        /** How many refreshes each frame stayed on the screen, after the first second. */
        val gaps: List<Long> get() = shown.entries.zipWithNext().filter { (a, _) -> a.value >= warm }.map { (a, b) -> b.key - a.key }
    }

    @Test
    fun aChannelAtAWholeNumberOfRefreshesShowsEachFrameForThatMany() {
        // 29.97 fps (each frame 2 refreshes) and 59.94 fps (1), with Media3's wobble, wherever their times sit.
        for ((fps, each) in listOf(29.97 to 2L, 59.94 to 1L)) {
            for (jitter in listOf(0.0, 8.0, 12.0)) {
                for (phase in listOf(0.0, 0.25, 0.5, 0.75)) {
                    val c = Channel(fps, jitter, phase).play(FRAMES)
                    val case = "$fps fps, ±$jitter ms at $phase of a refresh"
                    assertEquals(case, 0, c.lost)
                    // Right between two refreshes with the wobble at its widest, a frame may move now and then.
                    val moved = c.gaps.count { it != each }
                    assertTrue("$case: $moved moved, ${c.gaps.toSet()}", moved <= FRAMES / 2000)
                    assertTrue("$case: ${c.furthest} refreshes off", c.furthest < 1.5)
                }
            }
        }
    }

    @Test
    fun aChannelBetweenTwoCadencesShowsBothInTurnAndLosesNoFrame() {
        // 25 fps is 2.4 refreshes a frame at 59.94 Hz (2 and 3 in turn), 50 fps 1.2 (1 and 2): never 1 or 4 for 25 fps,
        // two frames on one refresh, or the longer one twice running; as many longer ones as the rates make.
        for ((fps, short) in listOf(25.0 to 2L, 50.0 to 1L)) {
            val share = 1e9 / fps / (1e9 / 59.94) - short
            for (jitter in listOf(0.0, 8.0, 12.0)) {
                for (phase in listOf(0.0, 0.3, 0.5, 0.8)) {
                    for (seed in 1L..2L) {
                        val c = Channel(fps, jitter, phase, seed = seed).play(FRAMES)
                        val case = "$fps fps, ±$jitter ms at $phase of a refresh, seed $seed"
                        val gaps = c.gaps
                        assertEquals(case, 0, c.lost)
                        assertTrue("$case: ${gaps.toSet()}", gaps.all { it == short || it == short + 1 })
                        val longer = gaps.count { it == short + 1 }.toDouble() / gaps.size
                        assertTrue("$case: ${longer * 100}% longer", abs(longer - share) < 0.01)
                        val twice = gaps.zipWithNext().count { (a, b) -> a == short + 1 && b == short + 1 }
                        assertTrue("$case: longer twice running $twice times", twice <= gaps.size / 200)
                        assertTrue("$case: ${c.furthest} refreshes off", c.furthest < 1.0)
                    }
                }
            }
        }
    }

    @Test
    fun aChannelNotQuiteAtTheTvsRateIsKeptInStep() {
        // 30 fps on 59.94 Hz: 0.1% faster than every other refresh, so now and then a frame is shown a refresh less (once
        // for each refresh the frames get ahead), and none is lost.
        val c = Channel(30.0, jitterMs = 5.0, phase = 0.4).play(FRAMES)
        val ahead = ((FRAMES - 30) * (2 * c.tvNs - c.frameNs).toDouble() / c.tvNs).toInt()
        assertEquals(0, c.lost)
        assertTrue("${c.gaps.toSet()}", c.gaps.all { it == 1L || it == 2L })
        val shorter = c.gaps.count { it == 1L }
        assertTrue("$shorter shorter, $ahead expected", shorter in ahead - 2..ahead + 2)
    }

    @Test
    fun framesThatNeverCameLeaveTheirRefreshesEmptyAndNoMore() {
        for ((fps, phase) in listOf(29.97 to 0.3, 25.0 to 0.3, 50.0 to 0.6)) {
            val c = Channel(fps, jitterMs = 8.0, phase = phase, dropEvery = 37).play(FRAMES)
            assertEquals("$fps fps", 0, c.lost)
            assertTrue("$fps fps: ${c.furthest} refreshes off", c.furthest < 1.5)
        }
        // Each one a gap of two frames' length: 4 refreshes at 29.97 fps.
        val whole = Channel(29.97, dropEvery = 37, phase = 0.3).play(FRAMES)
        assertEquals(whole.dropped, whole.gaps.count { it == 4L })
    }

    @Test
    fun aJumpInTheChannelsTimesIsFollowedAtOnce() {
        // The sound's delay changed, or the channel paused and went on: its frames' new times are kept to at once.
        // Back in time, the frames it goes back over can't all be shown: as many as fit in it go, and no more.
        for (fps in listOf(25.0, 29.97, 50.0)) {
            for (jump in listOf(60_000_000L, -60_000_000L, 700_000_000L)) {
                val c = Channel(fps, jitterMs = 8.0, phase = 0.2).play(FRAMES / 4, jumpAt = FRAMES / 8, jumpNs = jump)
                val case = "$fps fps, ${jump / 1_000_000} ms"
                assertTrue("$case: ${c.furthest} refreshes off", c.furthest < 1.5)
                val inherent = if (jump < 0) Math.ceil(-jump.toDouble() / c.frameNs).toInt() else 0
                assertTrue("$case: ${c.lost} lost", c.lost <= inherent + 1)
            }
        }
    }

    @Test
    fun aScreenThatDisagreesWithTheRefreshMeasuredGetsMedia3sTimes() {
        val pacer = LivePacer()
        val tvNs = (1e9 / 59.94).toLong()
        val frameNs = (1e9 / 25.0).toLong()
        // Frames reach the screen 1.5 refreshes apart: not this TV's refreshes as measured.
        var at = 1_000_000_000L
        repeat(FramePacer.JUDGED + 1) {
            pacer.rendered(at, true, tvNs, 1)
            at += tvNs * 3 / 2
        }
        val release = at + 5 * frameNs + 1_234_567L
        assertEquals(release, pacer.paced(release, true, tvNs, 1, frameNs))
        assertEquals(FramePacer.MEDIA3, pacer.move)
    }

    @Test
    fun whileMedia3LinesFramesUpTheyGoOutOnItsTimes() {
        // Before the TV's refresh is measured, or after its mode changed: Media3's own lining up is on.
        for (fps in listOf(25.0, 29.97)) {
            val pacer = LivePacer()
            val tvNs = (1e9 / 59.94).toLong()
            val frameNs = (1e9 / fps).toLong()
            var at = 1_000_000_000L
            repeat(10) {
                pacer.rendered(at, false, tvNs, 1)
                at += 2 * tvNs
            }
            val release = at + 1_234_567L
            assertEquals(release, pacer.paced(release, false, tvNs, 1, frameNs))
            assertEquals(FramePacer.MEDIA3, pacer.move)
        }
    }

    @Test
    fun whichChannelsLastAWholeNumberOfRefreshes() {
        val tv = TvRefresh.periodNs(59.94f)
        assertTrue(TvRefresh.whole((1e9 / 29.97).toLong(), tv))
        assertTrue(TvRefresh.whole((1e9 / 59.94).toLong(), tv))
        assertTrue(TvRefresh.whole((1e9 / 30.0).toLong(), tv))
        assertFalse(TvRefresh.whole((1e9 / 25.0).toLong(), tv))
        assertFalse(TvRefresh.whole((1e9 / 50.0).toLong(), tv))
        assertFalse(TvRefresh.whole((1e9 / 23.976).toLong(), tv))
        assertFalse(TvRefresh.whole(0L, tv))
        // On a TV at 50 Hz, 25 fps is two refreshes a frame.
        assertTrue(TvRefresh.whole((1e9 / 25.0).toLong(), TvRefresh.periodNs(50f)))
    }

    @Test
    fun liveIsPacedWhereverItsFrameCallbacksComeWhileAFilmOnlyWhenTheyMissTheTv() {
        val tv = TvRefresh.periodNs(59.94f)
        // Live TV: the TV at the screen's own rate, the frame callbacks with it.
        assertTrue(TvRefresh.paces(always = true, callbackNs = tv, tvNs = tv))
        // A film: only on a TV switched to another rate than the callbacks come at.
        assertFalse(TvRefresh.paces(always = false, callbackNs = tv, tvNs = tv))
        assertTrue(TvRefresh.paces(always = false, callbackNs = tv, tvNs = TvRefresh.periodNs(23.976f)))
    }

    private companion object {
        /** About 10 minutes of a channel at 30 fps. */
        const val FRAMES = 18_000
    }
}
