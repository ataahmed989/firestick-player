package app.fireplayer.live.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderListTest {

    @Test fun focusGoesToTheEntryThatWasUnderTheMovedOne() {
        // Five entries; the third (index 2) goes to the top, and the one under it is now at index 2.
        assertEquals(2, focusAfterTop(2, 5))
        assertEquals(1, focusAfterTop(1, 5))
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
