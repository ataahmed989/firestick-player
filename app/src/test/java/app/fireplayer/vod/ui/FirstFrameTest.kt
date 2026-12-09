package app.fireplayer.vod.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A page's opening frame holds only the rows on screen: the others' cards wait until it's drawn, then go in a row a
 * frame, each row's answers in the order they came.
 */
class FirstFrameTest {

    private val ff = FirstFrame<String>()
    private val ran = ArrayList<String>()
    private fun job(name: String) = Runnable { ran += name }

    @Test
    fun rowsOnScreenGoInAtOnce() {
        // Opening at the top: the first three rows are on screen.
        assertFalse(ff.waits("a", index = 0, opensAt = 0, shown = true))
        assertFalse(ff.waits("b", index = 1, opensAt = 0, shown = true))
        assertFalse(ff.waits("c", index = 2, opensAt = 0, shown = true))
        assertTrue(ff.waits("d", index = 3, opensAt = 0, shown = true))
        assertTrue(ff.waits("z", index = 9, opensAt = 0, shown = true))
    }

    @Test
    fun aPageMadeAgainOpensAtItsRowWithTheOneAboveAndTwoBelow() {
        assertTrue(ff.waits("r3", index = 3, opensAt = 5, shown = true))
        assertFalse(ff.waits("r4", index = 4, opensAt = 5, shown = true))
        assertFalse(ff.waits("r5", index = 5, opensAt = 5, shown = true))
        assertFalse(ff.waits("r7", index = 7, opensAt = 5, shown = true))
        assertTrue(ff.waits("r8", index = 8, opensAt = 5, shown = true))
    }

    @Test
    fun aPageMadeAheadOutOfSightWaitsForNothing() {
        // Its rows are bound while hidden, so it opens whole.
        assertFalse(ff.waits("z", index = 9, opensAt = 0, shown = false))
    }

    @Test
    fun onceDrawnNothingNewWaits() {
        ff.markDrawn()
        assertFalse(ff.waits("z", index = 9, opensAt = 0, shown = true))
    }

    @Test
    fun aLaterAnswerForAWaitingRowQueuesBehindTheFirstEvenOnceDrawn() {
        assertTrue(ff.waits("d", index = 3, opensAt = 0, shown = true))
        ff.add("d", job("d cached"))
        ff.markDrawn()
        // The fresh answer mustn't go in before the cached one that came first.
        assertTrue(ff.waits("d", index = 3, opensAt = 0, shown = true))
        ff.add("d", job("d fresh"))
        ff.next()!!.forEach { it.run() }
        assertEquals(listOf("d cached", "d fresh"), ran)
        assertFalse(ff.waits("d", index = 3, opensAt = 0, shown = true))
    }

    @Test
    fun waitingRowsGoInOneAtATimeInTheOrderTheyCame() {
        ff.add("d", job("d"))
        ff.add("e", job("e"))
        ff.add("f", job("f"))
        ff.markDrawn()
        assertFalse(ff.isEmpty)
        ff.next()!!.forEach { it.run() }
        assertEquals(listOf("d"), ran)
        ff.next()!!.forEach { it.run() }
        ff.next()!!.forEach { it.run() }
        assertEquals(listOf("d", "e", "f"), ran)
        assertTrue(ff.isEmpty)
        assertNull(ff.next())
    }

    @Test
    fun clearedNothingWaitsOrRuns() {
        ff.add("d", job("d"))
        ff.clear()
        assertTrue(ff.isEmpty)
        assertNull(ff.next())
        assertTrue(ran.isEmpty())
    }
}
