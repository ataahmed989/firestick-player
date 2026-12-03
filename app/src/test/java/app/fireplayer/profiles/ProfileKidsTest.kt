package app.fireplayer.profiles

import app.fireplayer.data.MemoryPrefs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kids profiles: kept apart from the list, so an older FirePlayer rewriting the list never drops them. */
class ProfileKidsTest {

    private val g1 = GroupRef("p1", "g7")
    private val g2 = GroupRef("p1", "g9")
    private val g3 = GroupRef("p2", "g1")

    // ---- ProfileRules ----

    @Test
    fun kidsRoundTrip() {
        val list = listOf(
            Profile("1", "Anna"),
            Profile("2", "Bo", kids = true),
            Profile("3", "Cy", kids = true, liveGroups = listOf(g2, g1, g3)),
            Profile("4", "Di", kids = true, liveGroups = emptyList()),
        )
        val text = ProfileRules.encodeKids(list)!!
        val map = ProfileRules.decodeKids(text)
        assertEquals(setOf("2", "3", "4"), map.keys)
        assertNull(map["2"])
        assertEquals(listOf(g2, g1, g3), map["3"])
        assertEquals(emptyList<GroupRef>(), map["4"])
        assertEquals(list, ProfileRules.withKids(list.map { it.copy(kids = false, liveGroups = null) }, map))
    }

    @Test
    fun hiddenHasNoLiveField() {
        val o = JSONObject(ProfileRules.encodeKids(listOf(Profile("2", "Bo", kids = true)))!!)
        assertEquals(0, o.getJSONObject("2").length())
        assertEquals(mapOf("2" to null), ProfileRules.decodeKids("""{"2":{}}"""))
        assertEquals(mapOf("2" to null), ProfileRules.decodeKids("""{"2":{"live":"no"}}"""))
    }

    @Test
    fun encodeKidsDropsRepeatsAndGivesNullWithoutKids() {
        assertNull(ProfileRules.encodeKids(listOf(Profile("1", "Anna"), Profile("2", "Bo"))))
        // A Live TV choice on a profile that isn't a kids profile isn't kept.
        assertNull(ProfileRules.encodeKids(listOf(Profile("2", "Bo", liveGroups = listOf(g1)))))
        val text = ProfileRules.encodeKids(listOf(Profile("2", "Bo", kids = true, liveGroups = listOf(g1, g1, g2))))
        assertEquals(listOf(g1, g2), ProfileRules.decodeKids(text)["2"])
    }

    @Test
    fun decodeKidsIsTolerant() {
        for (text in listOf(null, "", "garbage", "[]", "[1]", "42", "\"x\"")) {
            assertTrue(text, ProfileRules.decodeKids(text).isEmpty())
        }
        val map = ProfileRules.decodeKids(
            """{"2":{"live":[["p1","g7"],["p1"],["p1","g7","x"],[1,2],["","g1"],["p1"," "],"p1/g1",["p2","g1"]],"pin":"1234"},
               "3":"not an object", "4":{"later":true}}""",
        )
        assertEquals(setOf("2", "4"), map.keys)
        assertEquals(listOf(g1, g3), map["2"])
        assertNull(map["4"])
    }

    @Test
    fun withKidsIgnoresIdsNotListed() {
        val list = listOf(Profile("1", "Anna"), Profile("3", "Cy"))
        val out = ProfileRules.withKids(list, mapOf("2" to null, "3" to listOf(g1)))
        assertEquals(listOf(Profile("1", "Anna"), Profile("3", "Cy", kids = true, liveGroups = listOf(g1))), out)
        assertTrue(ProfileRules.withKids(list, emptyMap()) === list)
    }

    @Test
    fun theListIsWrittenAsBeforeForAKidsProfile() {
        // The compatibility guard: the list an older FirePlayer reads (and rewrites) is the same text either way.
        val kid = Profile("2", "Bo", 3, false, 9L, kids = true, liveGroups = listOf(g1))
        assertEquals(
            ProfileRules.encode(listOf(ProfileRules.implicitFirst, kid.copy(kids = false, liveGroups = null))),
            ProfileRules.encode(listOf(ProfileRules.implicitFirst, kid)),
        )
        assertEquals(listOf(ProfileRules.implicitFirst, Profile("2", "Bo", 3, false, 9L)), ProfileRules.decode(ProfileRules.encode(listOf(kid))))
    }

    @Test
    fun kidsStateAndLiveValue() {
        val p = Profile("2", "Bo")
        assertEquals("", ProfileRules.kidsState(p))
        assertEquals("", ProfileRules.kidsState(p.copy(liveGroups = listOf(g1))))
        assertEquals("k|-", ProfileRules.kidsState(p.copy(kids = true)))
        assertEquals("k|", ProfileRules.kidsState(p.copy(kids = true, liveGroups = emptyList())))
        assertEquals("k|p1/g7,p2/g1", ProfileRules.kidsState(p.copy(kids = true, liveGroups = listOf(g1, g3))))

        assertEquals("Hidden", ProfileRules.liveValue(p.copy(kids = true)))
        assertEquals("No groups chosen", ProfileRules.liveValue(p.copy(kids = true, liveGroups = emptyList())))
        assertEquals("1 group", ProfileRules.liveValue(p.copy(kids = true, liveGroups = listOf(g1))))
        assertEquals("3 groups", ProfileRules.liveValue(p.copy(kids = true, liveGroups = listOf(g1, g2, g3))))
    }

    @Test
    fun thePagesFollowTheFlagAndWhetherLiveTvIsHiddenOnly() {
        val p = Profile("2", "Bo")
        val one = p.copy(kids = true, liveGroups = listOf(g1))
        val two = p.copy(kids = true, liveGroups = listOf(g1, g2))
        // Another group chosen: Live TV follows, the film pages stay as they are.
        assertFalse(ProfileRules.kidsState(one) == ProfileRules.kidsState(two))
        assertEquals(ProfileRules.kidsPagesState(one), ProfileRules.kidsPagesState(two))
        // Kids on or off, or Live TV hidden or shown: the pages are made again.
        val states = listOf(p, p.copy(kids = true), p.copy(kids = true, liveGroups = emptyList()), one).map(ProfileRules::kidsPagesState)
        assertEquals(listOf("", "k|no-live", "k|no-live", "k|live"), states)
        assertEquals("", ProfileRules.kidsPagesState(p.copy(liveGroups = listOf(g1))))
    }

    // ---- Profiles ----

    private val sp = MemoryPrefs()
    private val profiles = Profiles(sp)

    @Test
    fun turningKidsOnWritesItsOwnKey() {
        val bo = profiles.add("Bo")!!
        profiles.update(bo.copy(kids = true))
        assertTrue(profiles.list()[1].kids)
        assertNull(profiles.list()[1].liveGroups)
        assertEquals(mapOf("2" to null), ProfileRules.decodeKids(sp.values[Profiles.KIDS] as String))
        // The list as an older FirePlayer reads it: the same five fields.
        assertEquals(listOf(ProfileRules.implicitFirst, bo), ProfileRules.decode(sp.values[Profiles.LIST] as String))

        profiles.update(profiles.list()[1].copy(liveGroups = listOf(g1)))
        assertEquals(listOf(g1), profiles.list()[1].liveGroups)
    }

    @Test
    fun theFirstProfileCanBeAKidsProfile() {
        profiles.update(ProfileRules.implicitFirst.copy(kids = true))
        assertTrue(profiles.current().kids)
        assertEquals(setOf(Profiles.LIST, Profiles.KIDS), sp.values.keys)
    }

    @Test
    fun turningKidsOffRemovesTheKeyWhenNoneAreLeft() {
        val bo = profiles.add("Bo")!!
        val cy = profiles.add("Cy")!!
        profiles.update(bo.copy(kids = true))
        profiles.update(cy.copy(kids = true))
        profiles.update(profiles.list()[1].copy(kids = false))
        assertEquals(setOf("3"), ProfileRules.decodeKids(sp.values[Profiles.KIDS] as String).keys)
        profiles.update(profiles.list()[2].copy(kids = false))
        assertFalse(sp.contains(Profiles.KIDS))
        assertTrue(profiles.list().none { it.kids })
    }

    @Test
    fun removingAKidsProfileDropsIt() {
        val bo = profiles.add("Bo")!!
        val cy = profiles.add("Cy")!!
        profiles.update(bo.copy(kids = true))
        profiles.update(cy.copy(kids = true, liveGroups = listOf(g1)))
        profiles.remove(bo.id)
        assertEquals(setOf("3"), ProfileRules.decodeKids(sp.values[Profiles.KIDS] as String).keys)
        profiles.remove(cy.id)
        assertFalse(sp.contains(Profiles.KIDS))
    }

    @Test
    fun theCacheNoticesAKidsChangeAlone() {
        val bo = profiles.add("Bo")!!
        val once = profiles.list()
        assertTrue(once === profiles.list())
        // Written elsewhere (a restore, another writer): the list's text is the same.
        sp.values[Profiles.KIDS] = """{"2":{}}"""
        assertTrue(profiles.list()[1].kids)
        sp.values.remove(Profiles.KIDS)
        assertEquals(bo, profiles.list()[1])
    }

    @Test
    fun anOlderFirePlayerRewritingTheListKeepsKids() {
        val bo = profiles.add("Bo")!!
        profiles.update(bo.copy(kids = true, liveGroups = listOf(g1)))
        // An older FirePlayer renames Bo: it writes only the list, with the fields it knows.
        sp.edit().putString(Profiles.LIST, ProfileRules.encode(listOf(ProfileRules.implicitFirst, bo.copy(name = "Bobby")))).apply()
        val after = profiles.list()[1]
        assertEquals("Bobby", after.name)
        assertTrue(after.kids)
        assertEquals(listOf(g1), after.liveGroups)
        // It deletes a kids profile: the stale id is ignored, and dropped at the next write.
        sp.edit().putString(Profiles.LIST, ProfileRules.encode(listOf(ProfileRules.implicitFirst))).apply()
        assertEquals(listOf(ProfileRules.implicitFirst), profiles.list())
        profiles.update(ProfileRules.implicitFirst.copy(name = "Anna"))
        assertFalse(sp.contains(Profiles.KIDS))
    }

    @Test
    fun aNewProfileIsNeverAKidsProfile() {
        profiles.update(ProfileRules.implicitFirst.copy(kids = true))
        val bo = profiles.add("Bo")!!
        assertFalse(bo.kids)
        assertFalse(profiles.list()[1].kids)
        assertTrue(profiles.list()[0].kids)
    }
}
