package app.fireplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live buffer's stall wait, memory ceiling and stall watch. */
class LiveLoadControlTest {

    // Medium: 3 s after a stall, 15 s minimum.
    private fun medium() = LiveCushion(afterStallUs = 3_000_000, minBufferUs = 15_000_000)

    @Test fun waitAfterAStallGrowsWithEachStallUpToThreeTimes() {
        val c = medium()
        c.stalls = 1
        assertEquals(3_000_000, c.afterStallNeedUs(0))
        c.stalls = 2
        assertEquals(6_000_000, c.afterStallNeedUs(0))
        c.stalls = 3
        assertEquals(9_000_000, c.afterStallNeedUs(0))
        c.stalls = 9
        assertEquals(9_000_000, c.afterStallNeedUs(0))
    }

    @Test fun neverWaitsForMoreThanTheMinimumBuffer() {
        // Small: 2 s after a stall, 5 s minimum.
        val c = LiveCushion(2_000_000, 5_000_000)
        c.stalls = 3
        assertEquals(5_000_000, c.afterStallNeedUs(0))
    }

    @Test fun aLiveWindowWaitsForAtMostHalfItsOffset() {
        val c = medium()
        c.stalls = 3
        assertEquals(4_000_000, c.afterStallNeedUs(8_000_000))
    }

    @Test fun memoryStepsLowerTheCeilingButKeepAFloor() {
        val c = medium()
        assertEquals(LiveCushion.NORMAL_BYTES, c.capBytes())
        c.memoryStep = 1
        assertEquals(LiveCushion.SQUEEZE_1_BYTES, c.capBytes())
        c.memoryStep = 2
        assertEquals(LiveCushion.SQUEEZE_2_BYTES, c.capBytes())
        c.stalls = 3
        assertEquals(9_000_000, c.floorUs())
        c.stalls = 0
        assertEquals(LiveCushion.FLOOR_US, c.floorUs())
    }

    @Test fun takeOverRebufferNeedsOnlyStartBuffer() {
        // Medium starts after 1.5 s.
        val c = LiveCushion(afterStallUs = 3_000_000, minBufferUs = 15_000_000, startUs = 1_500_000)
        c.stalls = 2
        assertEquals(1_500_000, c.startNeedUs(rebuffering = true, takeOver = true, targetLiveOffsetUs = 0))
        assertEquals(c.afterStallNeedUs(0), c.startNeedUs(rebuffering = true, takeOver = false, targetLiveOffsetUs = 0))
        assertEquals(6_000_000, c.startNeedUs(rebuffering = true, takeOver = false, targetLiveOffsetUs = 0))
        // Not rebuffering: Media3's own start rule alone.
        assertEquals(0, c.startNeedUs(rebuffering = false, takeOver = true, targetLiveOffsetUs = 0))
        assertEquals(0, c.startNeedUs(rebuffering = false, takeOver = false, targetLiveOffsetUs = 0))
    }

    @Test fun trimLevelsMapToSteps() {
        assertEquals(0, LiveCushion.stepFor(5))
        assertEquals(1, LiveCushion.stepFor(10))
        assertEquals(2, LiveCushion.stepFor(15))
    }

    @Test fun refillRateIsReportedOnceAfterTenSeconds() {
        val w = LiveStallWatch()
        w.started(1_000, 2_000)
        assertNull(w.refillPerS(4_000, 2_900))
        assertNull(w.refillPerS(10_999, 4_000))
        // 3 s loaded over 10 s waited.
        assertEquals(0.3f, w.refillPerS(11_000, 5_000)!!, 0.0001f)
        assertNull(w.refillPerS(15_000, 6_000))
        // The next stall is reported again.
        w.started(20_000, 0)
        assertNull(w.refillPerS(25_000, 1_000))
        assertEquals(0.3f, w.refillPerS(30_000, 3_000)!!, 0.0001f)
    }

    @Test fun aStallThatRefillsIsLeftAlone() {
        val w = LiveStallWatch(limitMs = 12_000, progressMs = 500)
        w.started(0, 0)
        assertFalse(w.stuck(4_000, 1_000))
        assertFalse(w.stuck(8_000, 2_000))
        assertFalse(w.stuck(16_000, 3_000))
        assertFalse(w.stuck(20_000, 4_000))
    }

    @Test fun aStallWithNothingArrivingReconnects() {
        val w = LiveStallWatch(limitMs = 12_000, progressMs = 500)
        w.started(0, 200)
        assertFalse(w.stuck(4_000, 300))
        assertFalse(w.stuck(8_000, 300))
        assertTrue(w.stuck(12_000, 400))
    }

    @Test fun progressAfterAQuietSpellStartsTheCountAgain() {
        val w = LiveStallWatch(limitMs = 12_000, progressMs = 500)
        w.started(0, 0)
        assertFalse(w.stuck(8_000, 0))
        assertFalse(w.stuck(10_000, 800))
        assertFalse(w.stuck(20_000, 900))
        assertTrue(w.stuck(22_000, 900))
    }
}
