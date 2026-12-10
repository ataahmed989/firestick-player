package app.fireplayer.player

import app.fireplayer.player.Hdr10PlusFrames.frame
import app.fireplayer.player.Hdr10PlusFrames.payload
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the film's decoder is made afresh at a jump instead of flushed ([Hdr10PlusRenew]): only the 4K Max's MediaTek
 * HEVC decoder, only where it has been given the film's HDR10+ and the film's still goes to it; never for a decoder that
 * has had nothing with HDR10+ since it was made, and never for a film whose HDR10+ is hidden or that has none.
 */
class Hdr10PlusRenewTest {

    private val mtk = Hdr10PlusRenew.DECODER
    private val max = "AFTKRT"

    /** A renewal state as after the affected decoder was made, [sent] HDR10+ samples given to it. */
    private fun started(sent: Int = 1, affected: Boolean = true) = Hdr10PlusRenew().apply {
        decoderStarted(affected)
        repeat(sent) { sampleQueued(passing = true) }
    }

    @Test
    fun onlyTheMediaTekHevcDecoderOfThe4kMaxIsAffected() {
        assertTrue(Hdr10PlusRenew.affects(mtk, max))
        // Other decoders on the same TV: the Dolby Vision one, H.264, Android's own.
        assertFalse(Hdr10PlusRenew.affects("OMX.MTK.VIDEO.DECODER.DVHE.STN", max))
        assertFalse(Hdr10PlusRenew.affects("OMX.MTK.VIDEO.DECODER.AVC", max))
        assertFalse(Hdr10PlusRenew.affects("c2.android.hevc.decoder", max))
        assertFalse(Hdr10PlusRenew.affects("OMX.MTK.VIDEO.DECODER.HEVC.secure", max))
        // The same decoder on a device it wasn't seen on, and nothing known.
        assertFalse(Hdr10PlusRenew.affects(mtk, "AFTMM"))
        assertFalse(Hdr10PlusRenew.affects(mtk, null))
        assertFalse(Hdr10PlusRenew.affects(null, max))
    }

    @Test
    fun aJumpWithTheFilmsHdr10PlusGoingToTheDecoderMakesItAfresh() {
        val r = started()
        assertTrue(r.jumped(decoder = true, passing = true))
        // Asking again changes nothing until a decoder is made.
        assertTrue(r.jumped(decoder = true, passing = true))
    }

    @Test
    fun aFilmWithoutHdr10PlusOrWithItHiddenIsLeftToMedia3sFlush() {
        // Plain HDR10, SDR, or HDR10+ hidden (the TV's, the setting's, a Dolby Vision hybrid's, a saved or found fallback):
        // nothing with HDR10+ went to the decoder.
        val none = Hdr10PlusRenew().apply {
            decoderStarted(affected = true)
            repeat(100) { sampleQueued(passing = false) }
        }
        assertFalse(none.jumped(decoder = true, passing = false))
        // HDR10+ went to it, then was hidden for the rest of the film (a frame without it, a broken message, the TV or the
        // setting): from then on the decoder gets none, so a flush costs it nothing.
        val fellBack = started(sent = 30)
        assertFalse(fellBack.jumped(decoder = true, passing = false))
    }

    @Test
    fun anotherDecoderOrDeviceIsLeftToMedia3sFlush() {
        assertFalse(started(affected = false).jumped(decoder = true, passing = true))
    }

    @Test
    fun noDecoderNoRenewal() {
        // The renderer's first position (no decoder made yet), or one Media3 released itself.
        assertFalse(started().jumped(decoder = false, passing = true))
    }

    @Test
    fun aDecoderMadeAfreshNeedsNothingUntilItIsGivenHdr10Plus() {
        val r = started()
        assertTrue(r.jumped(decoder = true, passing = true))
        // The new decoder; another jump before any sample reached it (jumps close together): its flush loses nothing.
        r.decoderStarted(affected = true)
        assertFalse(r.jumped(decoder = true, passing = true))
        // Its first keyframe with HDR10+, then a jump: made afresh again.
        r.sampleQueued(passing = true)
        assertTrue(r.jumped(decoder = true, passing = true))
    }

    @Test
    fun aDecoderMadeForAnyOtherReasonStartsClean() {
        // Media3 made a decoder itself (a new film, a new surface, its own reasons): nothing given to it yet.
        val r = started(sent = 200)
        r.decoderStarted(affected = true)
        assertFalse(r.jumped(decoder = true, passing = true))
    }

    @Test
    fun theStreamSaysWhetherItsHdr10PlusIsGoingToTheDecoder() {
        val pass = Hdr10PlusWatch.PASS
        val s = Hdr10PlusStreams()
        s.start("film", "1", "video/hevc")
        assertFalse(s.passing)
        s.sample(frame(payload()), pass, false)
        assertTrue(s.passing)
        // Hidden by the TV or the setting: not going to the decoder.
        s.sample(frame(payload()), Hdr10PlusWatch.TV, false)
        assertFalse(s.passing)
        // A film without HDR10+.
        val bare = Hdr10PlusStreams()
        bare.start("plain", "1", "video/hevc")
        repeat(3) { bare.sample(frame(null), pass, false) }
        assertFalse(bare.passing)
        // A frame without it after frames with it: hidden from there to the film's end.
        val gaps = Hdr10PlusStreams()
        gaps.start("gaps", "1", "video/hevc")
        gaps.sample(frame(payload()), pass, false)
        gaps.sample(frame(null), pass, false)
        assertFalse(gaps.passing)
        gaps.sample(frame(payload()), pass, false)
        assertFalse(gaps.passing)
    }
}
