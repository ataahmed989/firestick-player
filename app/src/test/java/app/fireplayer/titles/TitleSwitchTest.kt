package app.fireplayer.titles

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a start of the app (or a Settings change) does with the title server, by TiviMate titles and the switch. */
class TitleSwitchTest {

    @Test
    fun titlesOnStartsTheServerWhateverTheSwitch() {
        assertEquals(TitleService.Change.START, TitleService.change(run = true, switchedOff = true))
        assertEquals(TitleService.Change.START, TitleService.change(run = true, switchedOff = false))
    }

    @Test
    fun titlesTurnedOffStopsAServerStillSwitchedOn() {
        assertEquals(TitleService.Change.STOP, TitleService.change(run = false, switchedOff = false))
    }

    @Test
    fun titlesOffWithTheServerAlreadySwitchedOffDoesNothing() {
        // No stop request: Android can't find a switched-off server and says so in the log ("not found").
        assertEquals(TitleService.Change.NONE, TitleService.change(run = false, switchedOff = true))
    }
}
