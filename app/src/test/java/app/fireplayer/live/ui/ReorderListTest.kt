package app.fireplayer.live.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderListTest {

    @Test fun focusGoesToTheEntryThatWasUnderTheMovedOne() {
        // Five entries (A B C D E); the third, C (index 2), goes to the top: C A B D E. D, the one under it, is still at
        // index 3.
        assertEquals(3, focusAfterTop(2, 5))
        assertEquals(2, focusAfterTop(1, 5))
        // Sports, News, Kids: News to the top gives News, Sports, Kids, and focus goes to Kids.
        assertEquals(2, focusAfterTop(1, 3))
    }

    @Test fun theLastEntryTakesFocusToTheTopWithIt() {
        assertEquals(0, focusAfterTop(4, 5))
        assertEquals(0, focusAfterTop(1, 2))
    }

    @Test fun theTopEntryKeepsFocus() {
        assertEquals(0, focusAfterTop(0, 5))
        assertEquals(0, focusAfterTop(0, 1))
    }
}
