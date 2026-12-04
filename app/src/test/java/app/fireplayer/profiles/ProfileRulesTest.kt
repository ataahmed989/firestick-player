package app.fireplayer.profiles

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRulesTest {

    private val first = ProfileRules.implicitFirst

    @Test
    fun decodesNothingAsTheFirstProfileOnly() {
        for (text in listOf(null, "", "garbage", "{}", "[]", "[1,2]")) {
            assertEquals(text, listOf(first), ProfileRules.decode(text))
        }
        assertEquals(Profile("1", "Profile 1", 0, true, 0L), first)
    }

    @Test
    fun decodeSkipsBadEntriesAndKeepsFirstFirst() {
        val text = """[
            {"id":"3","name":"Sam","color":2,"initials":false,"pic":5},
            {"name":"no id"},
            {"id":"","name":"empty id"},
            {"id":"x7","name":"not a number"},
            {"id":"3","name":"Sam again"},
            "not an object",
            {"id":"1","name":"Anna","color":12},
            {"id":"4","name":"   ","color":-1}
        ]"""
        val list = ProfileRules.decode(text)
        assertEquals(listOf("1", "3", "4"), list.map { it.id })
        assertEquals(Profile("1", "Anna", 0, true, 0L), list[0])
        assertEquals(Profile("3", "Sam", 2, false, 5L), list[1])
        assertTrue(list[2].name.isNotBlank())
        // No first profile written: it's implied, still first.
        assertEquals(listOf("1", "2"), ProfileRules.decode("""[{"id":"2","name":"Bo"}]""").map { it.id })
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val list = listOf(first.copy(name = "Anna", color = 3), Profile("2", "Bo", 1, false, 1_764_000_000_000L), Profile("5", "Cy", 7))
        assertEquals(list, ProfileRules.decode(ProfileRules.encode(list)))
        assertEquals(3, JSONArray(ProfileRules.encode(list)).length())
    }

    @Test
    fun firstProfileKeysAreTodays() {
        for (base in listOf("vod_services_order", "recent_services", "service_shortcuts", "pinned_services")) {
            assertEquals(base, ProfileRules.key(base, "1"))
        }
        assertEquals("vod.db", ProfileRules.vodDbName("1"))
        assertEquals("resume_tracks", ProfileRules.keptFile("1"))
    }

    @Test
    fun otherProfilesKeysAreSuffixed() {
        assertEquals("vod_services_order@2", ProfileRules.key("vod_services_order", "2"))
        assertEquals("recent_services@12", ProfileRules.key("recent_services", "12"))
        assertEquals("vod_p2.db", ProfileRules.vodDbName("2"))
        assertEquals("resume_tracks_p2", ProfileRules.keptFile("2"))
        // None starts like a key an older version sweeps the settings file for.
        for (key in listOf(ProfileRules.key("recent_services", "2"), ProfileRules.key("vod_services_order", "3"))) {
            assertFalse(key.startsWith("pos:") || key.startsWith("sync") || key.startsWith("subdelay|") || key.startsWith("tmdb|"))
        }
    }

    @Test
    fun ownKeysAreOnlyThatProfiles() {
        val keys = listOf("history", "history_live", "history@2", "history_live@2", "history@12", "history@3", "focus@22")
        assertEquals(listOf("history@2", "history_live@2"), ProfileRules.ownKeys(keys, "2"))
        assertEquals(listOf("history@12"), ProfileRules.ownKeys(keys, "12"))
        assertEquals(emptyList<String>(), ProfileRules.ownKeys(keys, "4"))
        // The first profile's are today's keys: never any.
        assertEquals(emptyList<String>(), ProfileRules.ownKeys(keys, ProfileRules.FIRST))
    }

    @Test
    fun removalNeverFallsBackToAnotherProfile() {
        val list = listOf(first, Profile("2", "Bo"))
        assertEquals("an older Glass Home names none: the first", "1", ProfileRules.removalProfile(null, list))
        assertEquals("2", ProfileRules.removalProfile("2", list))
        assertEquals("1", ProfileRules.removalProfile("1", list))
        assertEquals("a deleted profile: nothing removed", null, ProfileRules.removalProfile("3", list))
        assertEquals(null, ProfileRules.removalProfile("", list))
    }

    @Test
    fun unknownIdResolvesToFirst() {
        val list = listOf(first, Profile("2", "Bo"))
        assertEquals("2", ProfileRules.resolve("2", list))
        assertEquals("1", ProfileRules.resolve("7", list))
        assertEquals("1", ProfileRules.resolve(null, list))
        assertEquals("1", ProfileRules.resolve("", list))
        assertEquals("2", ProfileRules.resolveStart("2", list))
        assertEquals(null, ProfileRules.resolveStart("7", list))
        assertEquals(null, ProfileRules.resolveStart(null, list))
    }

    @Test
    fun namesAreTrimmedCutAndNeverBlank() {
        assertEquals("Anna", ProfileRules.cleanName("  Anna  ", 2))
        assertEquals("Profile 3", ProfileRules.cleanName("   ", 3))
        assertEquals("Profile 2", ProfileRules.cleanName(null, 2))
        assertEquals("A".repeat(20), ProfileRules.cleanName("A".repeat(30), 2))
        assertEquals(20, ProfileRules.cleanName(" " + "B".repeat(25), 2).length)
    }

    @Test
    fun nextColorSkipsUsedOnes() {
        assertEquals(1, ProfileRules.nextColor(listOf(first)))
        assertEquals(2, ProfileRules.nextColor(listOf(first, Profile("2", "B", 1))))
        assertEquals(0, ProfileRules.nextColor(listOf(first.copy(color = 3), Profile("2", "B", 1))))
        assertEquals(0, ProfileRules.nextColor((0 until ProfileRules.COLORS).map { Profile("${it + 1}", "P", it) }))
        assertEquals("AL", ProfileRules.initialsOf("Anna Lee"))
    }

    @Test
    fun asksAtStartOnlyColdWithTwoAndNoStartProfile() {
        val two = listOf(first, Profile("2", "Bo"))
        assertTrue(ProfileRules.asksAtStart(true, 2, null, two))
        assertTrue(ProfileRules.asksAtStart(true, 2, "9", two))
        assertFalse(ProfileRules.asksAtStart(false, 2, null, two))
        assertFalse(ProfileRules.asksAtStart(true, 1, null, listOf(first)))
        assertFalse(ProfileRules.asksAtStart(true, 2, "2", two))
        assertFalse(ProfileRules.asksAtStart(true, 2, "1", two))
    }
}
