package app.fireplayer.vod.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AskedOnceTest {

    private val minute = 60_000L

    @Test
    fun anAnsweredShowIsAskedAboutOnce() {
        val a = AskedOnce(5 * minute)
        assertTrue(a.ask("tt1", 0))
        assertFalse(a.ask("tt1", 0))
        assertFalse(a.ask("tt1", 60 * minute))
        assertTrue(a.ask("tt2", 0))
    }

    @Test
    fun aFailedAskingIsTriedAgainAfterAWhileNotNeverAgain() {
        val a = AskedOnce(5 * minute)
        assertTrue(a.ask("tt1", 0))
        a.failed("tt1", 10_000)
        assertFalse(a.ask("tt1", 10_000 + 4 * minute))
        assertTrue(a.ask("tt1", 10_000 + 5 * minute))
        // On its way again: not asked twice at once.
        assertFalse(a.ask("tt1", 10_000 + 6 * minute))
    }

    @Test
    fun aClockGoneBackLetsItBeAskedAgain() {
        val a = AskedOnce(5 * minute)
        assertTrue(a.ask("tt1", 100 * minute))
        a.failed("tt1", 100 * minute)
        assertTrue(a.ask("tt1", 10 * minute))
    }
}
