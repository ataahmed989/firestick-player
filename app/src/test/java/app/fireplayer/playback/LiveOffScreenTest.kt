package app.fireplayer.playback

import app.fireplayer.playback.LiveOffScreen.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveOffScreenTest {
    private val after = LiveOffScreen.AFTER_MS

    /** Out of sight from 1000 ms. */
    private fun unseen(): LiveOffScreen = LiveOffScreen().also { assertEquals(Action.ARM, it.seen(false, 1_000)) }

    private fun LiveOffScreen.dueAt(now: Long, moved: Long = now, open: Boolean = true, paused: Boolean = false,
                                    parked: Boolean = false, decoderOk: Boolean = true) =
        due(now, open, paused, parked, decoderOk, moved)

    @Test fun dropsOnlyAfterSixtySecondsUnseen() {
        val o = unseen()
        assertFalse(o.dueAt(1_000 + after - 1))
        assertFalse(o.off)
        assertTrue(o.dueAt(1_000 + after))
        assertTrue(o.off)
    }

    @Test fun neverDropsUnhealthyOrIntentionalStates() {
        val now = 1_000 + after
        assertFalse(unseen().dueAt(now, paused = true))
        assertFalse(unseen().dueAt(now, parked = true))
        assertFalse(unseen().dueAt(now, open = false))
        assertFalse(unseen().dueAt(now, decoderOk = false))
        assertFalse(unseen().dueAt(now, moved = now - 10_001))
        // A picture that never moved (the watch's "never") is not healthy either.
        assertFalse(unseen().dueAt(now, moved = Long.MIN_VALUE))
        // Seen again before the wait ended: nothing to drop.
        val o = unseen()
        o.seen(true, 2_000)
        assertFalse(o.dueAt(now))
    }

    @Test fun healthyBoundaryIsTenSeconds() {
        val now = 1_000 + after
        assertTrue(unseen().dueAt(now, moved = now - 10_000))
        assertFalse(unseen().dueAt(now, moved = now - 10_001))
    }

    @Test fun backExactlyOnce() {
        val o = unseen()
        assertTrue(o.dueAt(1_000 + after))
        assertEquals(Action.BACK, o.seen(true, 70_000))
        assertFalse(o.off)
        assertEquals(Action.NONE, o.seen(true, 70_100))
        assertFalse(o.coming())
    }

    @Test fun comingWhileOnDoesNothing() {
        val o = unseen()
        assertFalse(o.coming())
        assertFalse(o.off)
        // The wait goes on as it was.
        assertTrue(o.dueAt(1_000 + after))
    }

    @Test fun notDroppedTwice() {
        val o = unseen()
        assertTrue(o.dueAt(1_000 + after))
        assertFalse(o.dueAt(1_000 + 2 * after))
        // Out of sight again while already out: no second wait.
        assertEquals(Action.NONE, o.seen(false, 200_000))
    }

    @Test fun resetClearsOffAndTimer() {
        val o = unseen()
        assertTrue(o.dueAt(1_000 + after))
        o.reset()
        assertFalse(o.off)
        assertFalse(o.unseen)
        assertFalse(o.dueAt(1_000 + 3 * after))
        // Out of sight again after the reset: a new wait.
        assertEquals(Action.ARM, o.seen(false, 500_000))
    }

    @Test fun stillUnseenAfterComingRearms() {
        val o = unseen()
        assertTrue(o.dueAt(1_000 + after))
        assertTrue(o.coming())
        assertFalse(o.off)
        assertFalse(o.coming())
        // Focus only passed by: still out of sight, so the next wait can let the video go again.
        assertTrue(o.unseen)
        assertTrue(o.dueAt(1_000 + 2 * after + 5_000))
    }
}
