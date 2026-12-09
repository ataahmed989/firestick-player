package app.fireplayer.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether a picture just decoded is kept in memory ([DecodedKeep]). */
class DecodedKeepTest {

    @Test
    fun aPictureSomeoneWaitsForIsAlwaysKept() {
        assertTrue(DecodedKeep.kept(waited = true, dropped = false, warmedOnly = false, filmUp = false))
        assertTrue(DecodedKeep.kept(waited = true, dropped = true, warmedOnly = true, filmUp = true))
    }

    @Test
    fun theHeadersNextBannerDecodedOnceAFilmIsUpIsNotKeptThroughIt() {
        assertFalse(DecodedKeep.kept(waited = false, dropped = false, warmedOnly = true, filmUp = true))
        // With no film up it's kept, so the header's switch never waits.
        assertTrue(DecodedKeep.kept(waited = false, dropped = false, warmedOnly = true, filmUp = false))
    }

    @Test
    fun aPictureForSpareTimeThatEndedIsNotKept() {
        assertFalse(DecodedKeep.kept(waited = false, dropped = true, warmedOnly = false, filmUp = false))
    }
}
