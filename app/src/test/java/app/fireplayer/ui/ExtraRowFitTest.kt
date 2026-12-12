package app.fireplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ExtraRowFitTest {
    // The bottom block on a 960 dp wide screen, at 2 px per dp: 876 dp.
    private val row = 876 * 2
    private val slot = (ExtraRowFit.MAX_SLOT_DP * 2).toInt()

    @Test
    fun aFewItemsSitCentredInWiderSlots() {
        // VOD's seven (Subtitles and Audio are on the main row): 7 slots of 116 dp, the rest split on both sides.
        val side = ExtraRowFit.sidePadding(row, 7, slot)
        assertEquals((row - 7 * slot) / 2, side)
        assertEquals(row - 2 * side, 7 * slot)
        // Five (Simple mode) sit further in, still centred.
        assertEquals((row - 5 * slot) / 2, ExtraRowFit.sidePadding(row, 5, slot))
    }

    @Test
    fun aFullRowSpreadsOverTheWholeWidthAsBefore() {
        // Live TV's nine don't fit at 116 dp: no padding, each item the row's ninth (about 97 dp).
        assertEquals(0, ExtraRowFit.sidePadding(row, 9, slot))
        assertEquals(0, ExtraRowFit.sidePadding(row, 20, slot))
    }

    @Test
    fun slotsWiderThanBeforeWhenFewerShow() {
        assertEquals(true, ExtraRowFit.MAX_SLOT_DP > 876f / 9)
    }

    @Test
    fun nothingToFitGivesNoPadding() {
        assertEquals(0, ExtraRowFit.sidePadding(0, 5, slot))
        assertEquals(0, ExtraRowFit.sidePadding(row, 0, slot))
        assertEquals(0, ExtraRowFit.sidePadding(row, 5, 0))
    }
}
