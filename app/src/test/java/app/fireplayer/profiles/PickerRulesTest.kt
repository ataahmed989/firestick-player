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
    fun applyWhenScreenOrLibraryIsOnAnotherProfile() {
        // A pick of another profile, or the first pick at the start.
        assertTrue(ProfileRules.needsApply("2", "1", "1"))
        assertTrue(ProfileRules.needsApply("1", null, null))
        // The same profile everywhere: back where it was.
        assertFalse(ProfileRules.needsApply("1", "1", "1"))
        assertFalse("no library made yet: it is made on the current one", ProfileRules.needsApply("1", "1", null))
        // A Glass Home resume moved the library to 2 while the picker showed, then 1 is picked again.
        assertTrue(ProfileRules.needsApply("1", "1", "2"))
        // The profile in use deleted while the picker showed: the library already fell back to the first.
        assertTrue(ProfileRules.needsApply("1", "2", "1"))
    }

    @Test
    fun eightDistinctOpaqueColours() {
        assertEquals(ProfileRules.COLORS, ProfileRules.COLOR_VALUES.size)
        assertEquals(ProfileRules.COLORS, ProfileRules.COLOR_VALUES.toSet().size)
        assertTrue(ProfileRules.COLOR_VALUES.all { it ushr 24 == 0xFF })
        assertEquals(ProfileRules.COLOR_VALUES[0], ProfileRules.colorValue(99))
    }
}
