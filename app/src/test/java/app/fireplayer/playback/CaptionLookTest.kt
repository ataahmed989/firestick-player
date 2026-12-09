package app.fireplayer.playback

import androidx.media3.common.text.Cue
import app.fireplayer.playback.CaptionLook.Found
import app.fireplayer.playback.CaptionLook.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A live channel's captions are offered only once text has come, looked for only while the Captions window asks, for a
 * few seconds at most, and read unseen only when the viewer's own captions are off.
 */
class CaptionLookTest {

    private val look = CaptionLook(lookMs = 8_000)

    @Test
    fun nothingIsKnownOrReadUntilAsked() {
        assertEquals(Found.UNKNOWN, look.found)
        assertFalse(look.looking)
    }

    @Test
    fun askedWithCaptionsOffReadsThemUnseenUntilTextComes() {
        assertEquals(Step.READ, look.look(now = 1_000, shown = false))
        assertEquals(Found.LOOKING, look.found)
        assertTrue(look.looking)
        // Text: offered at once, and the unseen reading stops.
        assertEquals(Step.STOP, look.cues(text = true))
        assertEquals(Found.YES, look.found)
        assertFalse(look.looking)
    }

    @Test
    fun emptyCuesAreNotText() {
        look.look(now = 0, shown = false)
        assertEquals(Step.NOTHING, look.cues(text = false))
        assertEquals(Found.LOOKING, look.found)
    }

    @Test
    fun noTextBeforeTheEndSaysNoneAndStopsReading() {
        look.look(now = 1_000, shown = false)
        assertEquals(Step.NOTHING, look.due(now = 8_999))
        assertEquals(Found.LOOKING, look.found)
        assertEquals(Step.STOP, look.due(now = 9_000))
        assertEquals(Found.NO, look.found)
        assertFalse(look.looking)
    }

    @Test
    fun withTheViewersCaptionsOnNothingMoreIsRead() {
        // They're read (and shown) already: the look only waits for text, and stops nothing at its end.
        assertEquals(Step.NOTHING, look.look(now = 0, shown = true))
        assertEquals(Found.LOOKING, look.found)
        assertEquals(Step.NOTHING, look.due(now = 8_000))
        assertEquals(Found.NO, look.found)
    }

    @Test
    fun theViewersOwnCaptionsShowingTextCountWithoutALook() {
        assertEquals(Step.NOTHING, look.cues(text = true))
        assertEquals(Found.YES, look.found)
        // Asked then: offered at once, nothing read.
        assertEquals(Step.NOTHING, look.look(now = 0, shown = true))
        assertEquals(Found.YES, look.found)
    }

    @Test
    fun closingTheWindowStopsTheLookWithoutAnAnswer() {
        look.look(now = 0, shown = false)
        assertEquals(Step.STOP, look.closed())
        assertEquals(Found.UNKNOWN, look.found)
        // Its timer, still to come, changes nothing.
        assertEquals(Step.NOTHING, look.due(now = 8_000))
        assertEquals(Found.UNKNOWN, look.found)
    }

    @Test
    fun anotherChannelForgetsWhatWasFoundAndStopsReading() {
        look.cues(text = true)
        assertEquals(Step.NOTHING, look.tuned())
        assertEquals(Found.UNKNOWN, look.found)
        look.look(now = 0, shown = false)
        assertEquals(Step.STOP, look.tuned())
        assertEquals(Found.UNKNOWN, look.found)
        assertFalse(look.looking)
    }

    @Test
    fun askingAgainWhileLookingDoesntStartAnother() {
        look.look(now = 0, shown = false)
        assertEquals(Step.NOTHING, look.look(now = 4_000, shown = false))
        // The first look's end stands.
        assertEquals(Step.STOP, look.due(now = 8_000))
    }

    @Test
    fun askingAgainAfterNoneLooksAgain() {
        // A channel's captions can start with its next programme: a new opening of the window looks again.
        look.look(now = 0, shown = false)
        look.due(now = 8_000)
        assertEquals(Found.NO, look.found)
        assertEquals(Step.READ, look.look(now = 60_000, shown = false))
        assertEquals(Found.LOOKING, look.found)
    }

    @Test
    fun turningTheViewersCaptionsOffMidLookCarriesOnUnseen() {
        look.look(now = 0, shown = true)
        look.shownOff()
        // Its end stops the reading now that nobody's captions are on.
        assertEquals(Step.STOP, look.due(now = 8_000))
        assertEquals(Found.NO, look.found)
    }

    @Test
    fun textMeansWords() {
        // (A picture cue, DVB subtitles, counts too; a Bitmap can't be made in these tests.)
        assertFalse(CaptionLook.hasText(emptyList()))
        assertFalse(CaptionLook.hasText(listOf(Cue.Builder().setText(" \n").build())))
        assertTrue(CaptionLook.hasText(listOf(Cue.Builder().setText(" ").build(), Cue.Builder().setText("NEWS AT TEN").build())))
    }
}
