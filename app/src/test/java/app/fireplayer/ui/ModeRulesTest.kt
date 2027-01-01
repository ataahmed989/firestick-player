package app.fireplayer.ui

import app.fireplayer.data.MemoryPrefs
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeRulesTest {

    /** The VOD player's Extra row, as PlayerActivity builds it (Subtitles and Audio are the main row's only). */
    private val vodRow = listOf("subDelay", "style", "audioDelay", "display", "dim", "sleep", "settings")

    /** Live TV's Extra row, as LiveControls builds it. */
    private val liveRow = listOf("multiview", "pip", "audio", "audioDelay", "subStyle", "display", "dim", "sleep", "settings")

    @Test
    fun everyProfileStartsInSimpleMode() {
        assertTrue(ModeRules.SIMPLE_DEFAULT)
        assertEquals("Simple", ModeRules.label(true))
        assertEquals("Advanced", ModeRules.label(false))
    }

    @Test
    fun simpleVodExtraRowKeepsItsFiveInOrder() {
        val shown = vodRow.filter { ModeRules.showsExtra(simple = true, live = false, key = it) }
        assertEquals(listOf("subDelay", "style", "display", "dim", "sleep"), shown)
    }

    @Test
    fun simpleLiveExtraRowKeepsItsSixInOrderWithAudio() {
        val shown = liveRow.filter { ModeRules.showsExtra(simple = true, live = true, key = it) }
        assertEquals(listOf("multiview", "audio", "subStyle", "display", "dim", "sleep"), shown)
    }

    @Test
    fun advancedShowsEveryExtraItem() {
        assertEquals(vodRow, vodRow.filter { ModeRules.showsExtra(simple = false, live = false, key = it) })
        assertEquals(liveRow, liveRow.filter { ModeRules.showsExtra(simple = false, live = true, key = it) })
    }

    @Test
    fun focusOnAHiddenItemMovesRightThenLeft() {
        val shown = { key: String -> ModeRules.showsExtra(simple = true, live = false, key = key) }
        // Audio delay goes: focus moves on to Display size, the next one shown.
        assertEquals("display", ModeRules.focusAfterHiding(vodRow, "audioDelay", shown))
        // Settings, the last, goes: back to Sleep timer.
        assertEquals("sleep", ModeRules.focusAfterHiding(vodRow, "settings", shown))
        // Still shown, or not in the row: focus stays.
        assertNull(ModeRules.focusAfterHiding(vodRow, "style", shown))
        assertNull(ModeRules.focusAfterHiding(vodRow, null, shown))
        assertNull(ModeRules.focusAfterHiding(vodRow, "audioDelay") { false })
    }

    @Test
    fun simplePodsStartAllHiddenAndAreKeptApartFromAdvanced() {
        assertEquals(ModeRules.PODS.toSet(), ModeRules.hiddenPods(simple = true, saved = null))
        assertEquals(emptySet<String>(), ModeRules.hiddenPods(simple = false, saved = null))
        // A choice made is kept, whatever it is (all shown included).
        assertEquals(emptySet<String>(), ModeRules.hiddenPods(simple = true, saved = emptySet()))
        assertEquals(setOf("fps"), ModeRules.hiddenPods(simple = false, saved = setOf("fps")))
        assertFalse(ModeRules.podsKey(true) == ModeRules.podsKey(false))
        // Advanced Mode keeps the key every earlier version saved its choice under.
        assertEquals("chips_hidden", ModeRules.podsKey(false))
        assertEquals(5, ModeRules.PODS.size)
    }

    @Test
    fun simpleHidesTiviMateTitlesAndOpenALinkOnly() {
        for (category in SettingsCategory.entries) {
            assertTrue(ModeRules.showsCategory(simple = false, category = category))
            assertEquals(category != SettingsCategory.TITLES, ModeRules.showsCategory(simple = true, category = category))
            // A kids profile has no Sports.
            assertEquals(category != SettingsCategory.SPORTS, ModeRules.showsCategory(simple = false, category = category, kids = true))
        }
        assertFalse(ModeRules.showsOpenLink(true))
        assertTrue(ModeRules.showsOpenLink(false))
    }

    @Test
    fun simpleTitlePageLeavesOutTheTechnicalSourceLine() {
        assertFalse(ModeRules.showsSourceDetails(true))
        assertTrue(ModeRules.showsSourceDetails(false))
    }

    /** Switched in a player's menu while Home waited behind it: Home's Settings tab and live controls follow it. */
    @Test
    fun homeFollowsAModeSwitchedWhileItWaited() {
        assertTrue(ModeRules.needsReapply(applied = false, current = true))
        assertTrue(ModeRules.needsReapply(applied = true, current = false))
        assertFalse(ModeRules.needsReapply(applied = true, current = true))
        assertFalse(ModeRules.needsReapply(applied = false, current = false))
        // Nothing made yet: it's made for the mode of the moment when it is.
        assertFalse(ModeRules.needsReapply(applied = null, current = true))
        assertFalse(ModeRules.needsReapply(applied = null, current = false))
    }

    @Test
    fun aProfilesOwnRowSwitchesTheSettingAppSwitches() {
        // The first profile keeps the key it always had, so a mode switched before reads the same; the others have
        // their own.
        assertEquals("simple_mode", ModeRules.key(ProfileRules.FIRST))
        assertEquals("simple_mode@3", ModeRules.key("3"))
        // Settings › App switches the profile in use's ("simple_mode", as Profiles keys it); Settings › Profiles ›
        // a profile's row switches that profile's: for the profile in use, the same key.
        val sp = MemoryPrefs()
        val profiles = Profiles(sp)
        val second = profiles.add("Second")!!
        for (id in listOf(ProfileRules.FIRST, second.id)) {
            profiles.setCurrent(id)
            assertEquals(profiles.key("simple_mode"), ModeRules.key(id))
        }
        // Another profile's switch leaves the one in use as it was.
        assertTrue(ModeRules.key(second.id) != ModeRules.key(ProfileRules.FIRST))
    }
}
