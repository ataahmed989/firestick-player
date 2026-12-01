package app.fireplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveReconnectTest {

    @Test fun oneTwoFourEightThenEveryThirtySeconds() {
        val r = LiveReconnect()
        val waits = (1..7).map { r.failed(now = it * 100L) }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 30_000L, 30_000L, 30_000L), waits)
    }

    @Test fun slowOnceTheQuickTriesAreUsedUp() {
        val r = LiveReconnect()
        repeat(4) { r.failed(0); assertFalse(r.slow) }
        r.failed(0)
        assertTrue(r.slow)
    }

    @Test fun aStreamThatEndedIsOpenedAgainAlmostAtOnceTheFirstTimeOnly() {
        val r = LiveReconnect()
        assertEquals(150L, r.failed(0, ended = true))
        assertEquals(2_000L, r.failed(10, ended = true))
        assertEquals(4_000L, r.failed(20, ended = true))
    }

    @Test fun playingSteadilyStartsTheCountAgain() {
        val r = LiveReconnect()
        r.failed(0); r.failed(0); r.failed(0)
        r.playing(1_000)
        r.notPlaying(1_000 + LiveReconnect.STEADY_MS)
        assertEquals(0, r.attempt)
        assertEquals(1_000L, r.failed(20_000))
    }

    @Test fun aStreamThatDiesAfterASecondKeepsBackingOff() {
        val r = LiveReconnect()
        assertEquals(1_000L, r.failed(0))
        r.playing(1_500)
        // Fails while still counted as playing: a second and a half isn't steady.
        assertEquals(2_000L, r.failed(3_000))
        r.playing(5_500)
        r.notPlaying(6_000)
        assertEquals(4_000L, r.failed(6_100))
    }

    @Test fun steadyPlayingIsCountedFromItsStartNotFromEachReport() {
        val r = LiveReconnect()
        r.failed(0)
        r.playing(1_000)
        r.playing(9_000)
        // Still playing when it fails, 10 s after it started.
        assertEquals(1_000L, r.failed(11_000))
    }

    @Test fun toSlowSkipsTheQuickTries() {
        val r = LiveReconnect()
        r.toSlow()
        assertEquals(LiveReconnect.SLOW_MS, r.failed(0))
        assertTrue(r.slow)
        r.reset()
        assertEquals(1_000L, r.failed(0))
    }

    @Test fun toSlowDoesNotShortenAnAlreadySlowRun() {
        val r = LiveReconnect()
        repeat(6) { r.failed(0) }
        val before = r.attempt
        r.toSlow()
        assertEquals(before, r.attempt)
        assertEquals(LiveReconnect.SLOW_MS, r.failed(0))
    }

    @Test fun aDecodingFailureIsTriedAgainQuicklyOncePerSteadyPeriod() {
        val r = LiveReconnect()
        assertEquals(300L, r.failed(0, decoder = true))
        // The quick try is used (and counted): the usual waits follow.
        assertEquals(2_000L, r.failed(10, decoder = true))
        assertEquals(4_000L, r.failed(20, decoder = true))
        // Played steadily: the quick try is back.
        r.playing(1_000)
        r.notPlaying(1_000 + LiveReconnect.STEADY_MS)
        assertEquals(300L, r.failed(20_000, decoder = true))
        assertEquals(2_000L, r.failed(20_010, decoder = true))
        // Another channel: back too.
        r.reset()
        assertEquals(300L, r.failed(30_000, decoder = true))
    }

    @Test fun decodingFailedIsNotACantDecodeError() {
        assertFalse(androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED in PlayerHost.CANT_DECODE)
        assertTrue(androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED in PlayerHost.DECODER_ERRORS)
        // A picture this TV can't decode still gives up after two tries; a decoding failure keeps being tried.
        assertEquals(2, PlayerHost.CANT_DECODE_TRIES)
    }

    @Test fun anotherChannelStartsAfresh() {
        val r = LiveReconnect()
        repeat(6) { r.failed(0) }
        r.reset()
        assertFalse(r.slow)
        assertEquals(1_000L, r.failed(0))
    }
}
