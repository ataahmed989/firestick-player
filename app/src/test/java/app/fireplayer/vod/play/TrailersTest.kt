package app.fireplayer.vod.play

import app.fireplayer.vod.Trailers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The title page's Trailer button: when it's there, what it opens, and when SmartTube is closed after it. */
class TrailersTest {

    @Test
    fun theButtonNeedsATrailerAndSmartTubeAndNoKidsProfile() {
        assertTrue(Trailers.shown("U2Qp5pL3ovA", app = true, kids = false))
        // A title without a trailer; a TV without SmartTube.
        assertFalse(Trailers.shown(null, app = true, kids = false))
        assertFalse(Trailers.shown("U2Qp5pL3ovA", app = false, kids = false))
        // SmartTube opens all of YouTube: never from a kids profile.
        assertFalse(Trailers.shown("U2Qp5pL3ovA", app = true, kids = true))
    }

    @Test
    fun theLinkIsYouTubesOwn() {
        assertEquals("https://www.youtube.com/watch?v=U2Qp5pL3ovA", Trailers.link("U2Qp5pL3ovA"))
        assertEquals("https://www.youtube.com/watch?v=_YUzQa_1RCE", Trailers.link("_YUzQa_1RCE"))
    }

    @Test
    fun onlyAnIdIsAnId() {
        for (id in listOf("U2Qp5pL3ovA", "_YUzQa_1RCE", "a-b_c0D1e2F")) assertTrue(id, Trailers.isId(id))
        for (odd in listOf("", "short", "twelve_chars", "has space 1", "abc&list=PL", "https://yt/", "éééééééééé1", "U2Qp5pL3ovA\n")) {
            assertFalse(odd, Trailers.isId(odd))
        }
    }

    // ---- Closing SmartTube ----

    private val ticker = FakeTicker()
    private val closes = ArrayList<Long>()
    private val start = ticker.time
    private val trip = TrailerTrip(ticker) { closes += ticker.time - start }

    @Test
    fun smartTubeIsClosedOnceTheTitlePageIsBack() {
        trip.opened()
        // Playing, however long: left alone.
        ticker.advance(300_000)
        assertTrue(closes.isEmpty())
        assertTrue(trip.out)
        // Back: closed as soon as Android has it in the background, asked again a few times as that can take a while.
        trip.back()
        assertFalse(trip.out)
        assertTrue(closes.isEmpty())
        ticker.advance(60_000)
        assertEquals(TrailerTrip.CLOSE_AT_MS.map { 300_000 + it }, closes)
        assertTrue("within a second", TrailerTrip.CLOSE_AT_MS.first() in 300..1_000)
        assertTrue("until Android's own limit for it (10 s) has passed", TrailerTrip.CLOSE_AT_MS.last() in 10_001..15_000)
        assertEquals(TrailerTrip.CLOSE_AT_MS.sorted(), TrailerTrip.CLOSE_AT_MS)
        // And that's all: nothing keeps running for it.
        assertEquals(0, ticker.pending)
    }

    @Test
    fun smartTubeIsNeverClosedWithoutATrailerOpenedHere() {
        // The user's own SmartTube, left running behind: this screen coming and going does nothing to it.
        trip.back()
        trip.away()
        trip.back()
        ticker.advance(60_000)
        assertTrue(closes.isEmpty())
        assertEquals(0, ticker.pending)
        // After a trailer, once: the next returns are none of its business.
        trip.opened()
        trip.back()
        ticker.advance(60_000)
        val n = closes.size
        trip.away()
        trip.back()
        ticker.advance(60_000)
        assertEquals(n, closes.size)
    }

    @Test
    fun aTrailerOpenedAgainRightAwayIsNotClosed() {
        trip.opened()
        trip.back()
        ticker.advance(TrailerTrip.CLOSE_AT_MS.first())
        assertEquals(1, closes.size)
        // Trailer again, the closing of the last one still under way: it stops, or it would close this one as it starts.
        trip.opened()
        trip.away()
        ticker.advance(60_000)
        assertEquals(1, closes.size)
        assertEquals(0, ticker.pending)
        // That one's own return closes it.
        trip.back()
        ticker.advance(60_000)
        assertEquals(1 + TrailerTrip.CLOSE_AT_MS.size, closes.size)
    }

    @Test
    fun leavingBeforeItIsClosedClosesItThen() {
        trip.opened()
        trip.back()
        // A film started (or Home pressed) before the first try: closed now, so the film has its memory; no later tries,
        // which could meet SmartTube opened by the user meanwhile.
        ticker.advance(100)
        trip.away()
        assertEquals(listOf(100L), closes)
        assertEquals(0, ticker.pending)
        ticker.advance(60_000)
        assertEquals(1, closes.size)
    }
}
