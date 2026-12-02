package app.fireplayer.profiles

import app.fireplayer.data.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesTest {

    private val sp = MemoryPrefs()
    private val changes = ArrayList<ProfileChange>()
    private fun profiles(leftover: (String) -> Boolean = { false }) = Profiles(sp, leftover).also { p -> p.addListener { changes += it } }

    @Test
    fun addTakesNeverReusedIds() {
        val p = profiles()
        assertEquals("2", p.add("Bo")!!.id)
        assertTrue(p.remove("2"))
        assertEquals("3", p.add("Cy")!!.id)
        assertEquals(listOf("1", "3"), p.list().map { it.id })
        assertEquals(4, sp.values[Profiles.NEXT_ID])
    }

    @Test
    fun addSkipsIdsWithLeftoverFilesWhenNextIdIsLost() {
        // The settings came back without the next id, while profile 2's database is still on the TV.
        val p = profiles { id -> id == "2" }
        assertEquals("3", p.add(null)!!.id)
        assertEquals("Profile 2", p.list()[1].name)
    }

    @Test
    fun staleCurrentIdReadsFirstProfilesRailKeys() {
        sp.values["recent_services"] = "netflix"
        sp.values["recent_services@7"] = "hulu"
        sp.values[Profiles.CURRENT] = "7"
        val p = profiles()
        assertEquals("1", p.current().id)
        assertEquals("recent_services", p.key("recent_services"))
        assertEquals("netflix", sp.getString(p.key("recent_services"), null))
    }

    @Test
    fun railShortcutsArePerProfile() {
        val p = profiles()
        assertEquals("service_shortcuts", p.key("service_shortcuts"))
        val bo = p.add("Bo")!!
        p.setCurrent(bo.id)
        assertEquals("service_shortcuts@2", p.key("service_shortcuts"))
        assertEquals("pinned_services@2", p.key("pinned_services"))
        p.setCurrent("1")
        assertEquals("pinned_services", p.key("pinned_services"))
        assertFalse(sp.contains(Profiles.CURRENT))
    }

    @Test
    fun addStopsAtFive() {
        val p = profiles()
        repeat(4) { assertTrue(p.add("P$it") != null) }
        assertEquals(5, p.list().size)
        assertNull(p.add("Six"))
        assertEquals(5, p.list().size)
        assertEquals(listOf(0, 1, 2, 3, 4), p.list().map { it.color })
    }

    @Test
    fun firstCannotBeRemoved() {
        val p = profiles()
        p.add("Bo")
        assertFalse(p.remove("1"))
        assertFalse(p.remove("9"))
        assertEquals(listOf("1", "2"), p.list().map { it.id })
    }

    @Test
    fun removingCurrentFallsBackToFirst() {
        val p = profiles()
        val bo = p.add("Bo")!!
        p.setCurrent(bo.id)
        assertEquals("2", p.current().id)
        changes.clear()
        assertTrue(p.remove("2"))
        assertEquals("1", p.current().id)
        assertFalse(sp.contains(Profiles.CURRENT))
        assertEquals(
            listOf(ProfileChange(ProfileChange.What.LIST, "2"), ProfileChange(ProfileChange.What.CURRENT, "1")),
            changes,
        )
    }

    @Test
    fun removingStartProfileResetsToAsk() {
        val p = profiles()
        val bo = p.add("Bo")!!
        p.setStart(bo.id)
        assertEquals("2", p.start())
        p.remove("2")
        assertNull(p.start())
        assertFalse(sp.contains(Profiles.START))
        // A start profile that isn't listed is never stored.
        p.setStart("8")
        assertFalse(sp.contains(Profiles.START))
    }

    @Test
    fun nothingIsWrittenUntilAnEdit() {
        val p = profiles()
        p.list()
        p.current()
        p.start()
        p.key("recent_services")
        p.setCurrent("1")
        p.setStart(null)
        p.update(ProfileRules.implicitFirst)
        assertTrue(sp.values.isEmpty())
        assertTrue(changes.isEmpty())
        // The first edit writes the first profile into the list.
        p.update(ProfileRules.implicitFirst.copy(name = "Anna"))
        assertEquals(listOf(ProfileRules.implicitFirst.copy(name = "Anna")), ProfileRules.decode(sp.values[Profiles.LIST] as String))
        assertEquals(setOf(Profiles.LIST), sp.values.keys)
        assertEquals("Anna", p.current().name)
    }

    @Test
    fun listIsDecodedOnlyWhenItChanges() {
        val p = profiles()
        p.add("Bo")
        val once = p.list()
        assertTrue(once === p.list())
        p.update(once[1].copy(color = 5))
        assertEquals(5, p.list()[1].color)
    }
}
