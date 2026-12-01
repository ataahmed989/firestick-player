package app.fireplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chain-on-close: when a plain stream's next connection is queued, how far the queue goes, and its grace. */
class LiveChainTest {

    /** A load that should chain, with one condition changed at a time. */
    private fun LiveChain.should(
        progressive: Boolean = true,
        mediaLoad: Boolean = true,
        currentPeriod: Boolean = true,
        items: Int = 1,
        playedMs: Long = 30_000,
        paused: Boolean = false,
        decoderOk: Boolean = true,
        now: Long = 100_000,
    ) = shouldChain(progressive, mediaLoad, currentPeriod, items, playedMs, paused, decoderOk, now)

    @Test fun onlyProgressiveMediaLoadOfPlayingPeriod() {
        val c = LiveChain()
        assertTrue(c.should())
        // HLS/DASH, a load that isn't the stream's media, or one of an item not playing never chain.
        assertFalse(c.should(progressive = false))
        assertFalse(c.should(mediaLoad = false))
        assertFalse(c.should(currentPeriod = false))
    }

    @Test fun queueBoundedToTwo() {
        val c = LiveChain()
        assertFalse(c.should(items = 2))
        assertFalse(c.should(items = 0))
        c.queued(100_000)
        // Queued and not yet taken over: nothing more, even once the ended item has left the list.
        assertTrue(c.isQueued)
        assertFalse(c.should(items = 1, now = 110_000))
        c.transitioned(101_000)
        assertTrue(c.awaitingReady)
        assertFalse(c.should(items = 1, now = 110_000))
        c.tookOver(102_000)
        assertFalse(c.isQueued)
        assertTrue(c.should(items = 1, now = 130_000))
    }

    @Test fun playedThreshold() {
        val c = LiveChain()
        assertFalse(c.should(playedMs = 4_999))
        assertTrue(c.should(playedMs = 5_000))
    }

    @Test fun sixPerMinuteThenWindowSlides() {
        val c = LiveChain()
        for (i in 0 until 6) {
            val t = i * 10_000L
            assertTrue(c.should(now = t))
            c.queued(t)
            c.transitioned(t + 1_000)
            c.tookOver(t + 1_500)
        }
        assertFalse(c.should(now = 59_999))
        // The first one is a minute old: one more is allowed, then the window is full again.
        assertTrue(c.should(now = 60_000))
        c.queued(60_000)
        c.tookOver(61_000)
        assertFalse(c.should(now = 69_999))
        assertTrue(c.should(now = 70_000))
    }

    @Test fun pausedOrUnhealthyDecoderNeverChains() {
        val c = LiveChain()
        assertFalse(c.should(paused = true))
        assertFalse(c.should(decoderOk = false))
    }

    @Test fun graceIsBounded() {
        val c = LiveChain()
        assertFalse(c.inGrace(0))
        c.queued(0)
        c.transitioned(3_000)
        assertTrue(c.inGrace(4_999))
        assertFalse(c.inGrace(5_001))

        val d = LiveChain()
        d.queued(0)
        assertTrue(d.inGrace(20_000))
        assertFalse(d.inGrace(20_001))
    }

    @Test fun takeOverWaitCountsFromTheFirstStall() {
        val c = LiveChain()
        c.queued(0)
        c.transitioned(2_000)
        c.stalled(2_000)
        c.stalled(3_000)
        assertEquals(1_500L, c.tookOver(3_500))
        // A take-over with no wait.
        c.queued(10_000)
        c.transitioned(12_000)
        assertEquals(0L, c.tookOver(12_000))
    }

    @Test fun sourceErrorWhileQueuedEndsLikeEnded() {
        val c = LiveChain()
        assertEquals(LiveChain.After.ENDED_PATH, c.afterError(queued = true, sourceError = true))
        assertEquals(LiveChain.After.NORMAL, c.afterError(queued = true, sourceError = false))
        assertEquals(LiveChain.After.NORMAL, c.afterError(queued = false, sourceError = true))
    }

    @Test fun resetClearsQueueAndGraceButNewChannelClearsWindow() {
        val c = LiveChain()
        for (i in 0 until 6) c.queued(i * 1_000L).also { c.tookOver(i * 1_000L + 500) }
        c.queued(6_000)
        c.reset(sameChannel = true)
        assertFalse(c.isQueued)
        assertFalse(c.awaitingReady)
        assertFalse(c.inGrace(6_500))
        // The same channel keeps its minute's count.
        assertFalse(c.should(now = 7_000))
        c.reset(sameChannel = false)
        assertTrue(c.should(now = 7_000))
    }
}
