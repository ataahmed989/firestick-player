package app.fireplayer.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Icy Mist + Sky Rim's shape: the mist inside the rim and the band, concentric, never turned inside out. */
class FocusLookTest {

    @Test fun theMistStartsInsideTheRimAndTheBand() {
        // 2 dp of rim and 1.5 dp of band at the TV's density of 2: 7 px in from every edge.
        assertEquals(7f, FocusLook.mistInset(2f), 0.001f)
        assertArrayEquals(floatArrayOf(7f, 7f, 193f, 71f), FocusLook.mistBox(0f, 0f, 200f, 78f, 2f), 0.001f)
    }

    @Test fun theMistsCornersFollowTheShapesSoTheBandIsEven() {
        // A 39 dp pill's round ends (39 px radius at density 2) stay round inside: 32 px.
        assertEquals(32f, FocusLook.mistRadius(39f, 2f), 0.001f)
        // A row's 9 dp corners: 18 px outside, 11 px inside.
        assertEquals(11f, FocusLook.mistRadius(18f, 2f), 0.001f)
    }

    @Test fun cornersTighterThanTheInsetBecomeSquareNotInsideOut() {
        assertEquals(0f, FocusLook.mistRadius(4f, 2f), 0.001f)
    }

    @Test fun aShapeTooSmallForTheRimAndBandHasNoMist() {
        // 14 px across at density 2 is all rim and band.
        assertNull(FocusLook.mistBox(0f, 0f, 14f, 40f, 2f))
        assertNull(FocusLook.mistBox(0f, 0f, 40f, 13f, 2f))
    }
}
