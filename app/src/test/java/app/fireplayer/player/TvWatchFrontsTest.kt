package app.fireplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** [Fronts]: the app coming back to the front, told from one screen opening over another. */
class TvWatchFrontsTest {
    private val home = 1
    private val film = 2

    @Test
    fun madeWhileAScreenShowsScreenChangesAreNeverComingBack() {
        // The watch is made on the first use, from a screen already started (home).
        val f = Fronts()
        val back = ArrayList<Boolean>()
        repeat(3) {
            back += f.started(film)
            f.stopped(home)
            back += f.started(home)
            f.stopped(film)
        }
        assertEquals(List(6) { false }, back)
    }

    @Test
    fun leavingAndComingBackIsComingBackEvenForAScreenStartedBeforeTheWatch() {
        val f = Fronts()
        f.stopped(home)
        assertEquals(true, f.started(home))
    }

    @Test
    fun theFirstScreenIsNotComingBack() {
        val f = Fronts()
        assertEquals(false, f.started(home))
        assertEquals(false, f.started(film))
        f.stopped(home)
        f.stopped(film)
        assertEquals(true, f.started(film))
        assertEquals(false, f.started(home))
    }

    @Test
    fun aFilmLeftForAnotherAppAndBackIsComingBack() {
        val f = Fronts()
        assertEquals(false, f.started(film))
        f.stopped(home)
        f.stopped(film)
        assertEquals(true, f.started(film))
    }
}
