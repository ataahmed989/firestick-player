package app.fireplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The test-only switch for comparing the fix with main's flush in one build ([Hdr10PlusJumpSwitch]): only "flush" turns
 * it to main's way, it never makes a decoder afresh that the fix wouldn't, and the first-sample line says which way a
 * jump went.
 */
class Hdr10PlusJumpSwitchTest {

    @Test
    fun onlyFlushTurnsTheFixOff() {
        assertEquals(Hdr10PlusJumpSwitch.FLUSH, Hdr10PlusJumpSwitch.parse("flush"))
        assertEquals(Hdr10PlusJumpSwitch.FLUSH, Hdr10PlusJumpSwitch.parse(" flush\n"))
        for (v in listOf(null, "", "0", "1", "renew", "FLUSH", "flushed", "no flush")) {
            assertEquals("'$v'", Hdr10PlusJumpSwitch.RENEW, Hdr10PlusJumpSwitch.parse(v))
        }
    }

    @Test
    fun theSwitchOnlyEverTakesTheRenewalAway() {
        assertTrue(Hdr10PlusJumpSwitch.afresh(wanted = true, set = Hdr10PlusJumpSwitch.RENEW))
        assertFalse(Hdr10PlusJumpSwitch.afresh(wanted = true, set = Hdr10PlusJumpSwitch.FLUSH))
        // Where the fix flushes (another decoder, HDR10+ hidden or none, nothing given yet), the switch changes nothing.
        assertFalse(Hdr10PlusJumpSwitch.afresh(wanted = false, set = Hdr10PlusJumpSwitch.RENEW))
        assertFalse(Hdr10PlusJumpSwitch.afresh(wanted = false, set = Hdr10PlusJumpSwitch.FLUSH))
    }

    @Test
    fun theFirstSampleLineSaysHowTheJumpWent() {
        assertEquals(
            "TEST jump: first sample to the HEVC decoder 412 ms after the jump (made afresh)",
            Hdr10PlusJumpSwitch.firstSampleLine(412, Hdr10PlusJumpSwitch.how(wanted = true, afresh = true)),
        )
        assertEquals(
            "TEST jump: first sample to the HEVC decoder 0 ms after the jump (flushed by the switch)",
            Hdr10PlusJumpSwitch.firstSampleLine(0, Hdr10PlusJumpSwitch.how(wanted = true, afresh = false)),
        )
        assertEquals(
            "TEST jump: first sample to the HEVC decoder 95 ms after the jump (flushed)",
            Hdr10PlusJumpSwitch.firstSampleLine(95, Hdr10PlusJumpSwitch.how(wanted = false, afresh = false)),
        )
    }

    @Test
    fun theAffectedDecoderIsKnownFromItsStart() {
        val r = Hdr10PlusRenew()
        assertFalse(r.affected)
        r.decoderStarted(affected = true)
        assertTrue(r.affected)
        r.decoderStarted(affected = false)
        assertFalse(r.affected)
    }
}
