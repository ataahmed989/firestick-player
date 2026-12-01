package app.fireplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadBeatTest {

    /** A player's thread: answers each note at once while [blocked] is false; holds them while it's true. */
    private class FakeThread {
        var blocked = false
        var gone = false
        val held = ArrayList<Runnable>()
        fun post(r: Runnable): Boolean {
            if (gone) return false
            if (blocked) held += r else r.run()
            return true
        }
        fun unblock() { blocked = false; held.toList().also { held.clear() }.forEach { it.run() } }
    }

    @Test fun anAnsweringThreadIsNeverSilent() {
        val t = FakeThread()
        val beat = ThreadBeat(t::post)
        for (now in 0L..20_000L step 4_000) assertEquals(0L, beat.silentMs(now))
        assertTrue(beat.answers(100))
    }

    @Test fun silenceIsCountedFromTheUnansweredNote() {
        val t = FakeThread()
        val beat = ThreadBeat(t::post)
        t.blocked = true
        assertEquals(0L, beat.silentMs(1_000))
        assertEquals(500L, beat.silentMs(1_500))
        assertEquals(3_000L, beat.silentMs(4_000))
        t.unblock()
        assertEquals(0L, beat.silentMs(5_000))
    }

    @Test fun aThreadThatBlockedAfterItsLastAnswerIsCaughtByAskingNow() {
        val t = FakeThread()
        val beat = ThreadBeat(t::post)
        assertEquals(0L, beat.silentMs(0)) // answered at once
        t.blocked = true                    // then blocked in a codec call
        // Its last note was answered: the silence isn't seen yet...
        assertEquals(0L, beat.silentMs(3_000))
        // ...but a note asked for now isn't answered.
        val t0 = System.nanoTime()
        assertFalse(beat.answers(50))
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 1_000)
    }

    @Test fun aThreadThatEndedNeverAnswersAndIsNotSilent() {
        val t = FakeThread()
        t.gone = true
        val beat = ThreadBeat(t::post)
        assertFalse(beat.answers(10))
        assertEquals(0L, beat.silentMs(1_000))
        assertEquals(0L, beat.silentMs(9_000))
    }
}
