package app.fireplayer.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerRulesTest {

    private val three = listOf(Profile("1", "Alex"), Profile("2", "Maya"), Profile("4", "Kids"))

    @Test
    fun addCircleHidesAtFive() {
        assertTrue(ProfileRules.canAdd(1))
        assertTrue(ProfileRules.canAdd(4))
        assertFalse(ProfileRules.canAdd(5))
        assertFalse(ProfileRules.canAdd(ProfileRules.MAX))
    }

    @Test
    fun firstFocusIsCurrent() {
        assertEquals(1, ProfileRules.firstFocus(three, "2"))
        assertEquals(2, ProfileRules.firstFocus(three, "4"))
        // One no longer listed (or none): the first profile.
        assertEquals(0, ProfileRules.firstFocus(three, "3"))
        assertEquals(0, ProfileRules.firstFocus(three, null))
    }

    @Test
    fun pickSameProfileIsNoSwitch() {
        assertFalse(ProfileRules.isSwitch("2", "2"))
        assertTrue(ProfileRules.isSwitch("4", "2"))
        // The picker at the start: nothing applied yet, so any pick applies one.
        assertTrue(ProfileRules.isSwitch("1", null))
    }

    @Test
    fun eightDistinctOpaqueColours() {
        assertEquals(ProfileRules.COLORS, ProfileRules.COLOR_VALUES.size)
        assertEquals(ProfileRules.COLORS, ProfileRules.COLOR_VALUES.toSet().size)
        assertTrue(ProfileRules.COLOR_VALUES.all { it ushr 24 == 0xFF })
        assertEquals(ProfileRules.COLOR_VALUES[0], ProfileRules.colorValue(99))
    }
}
