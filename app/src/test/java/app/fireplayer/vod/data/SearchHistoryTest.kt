package app.fireplayer.vod.data

import app.fireplayer.data.MemoryPrefs
import app.fireplayer.profiles.ProfileRules
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryTest {

    @Test
    fun aSearchGoesFirstAndAnOlderCopyOfItGoes() {
        var list = SearchHistoryRules.add(emptyList(), "dune")
        list = SearchHistoryRules.add(list, "alien")
        list = SearchHistoryRules.add(list, "  DUNE ")
        assertEquals(listOf("DUNE", "alien"), list)
    }

    @Test
    fun spacesAreTrimmedAndBlankSearchesAreNotKept() {
        assertEquals(listOf("the bear"), SearchHistoryRules.add(emptyList(), "  the   bear "))
        assertEquals(listOf("x"), SearchHistoryRules.add(listOf("x"), "   "))
    }

    @Test
    fun atMostTwentyAreKeptTheOldestGoingFirst() {
        var list = emptyList<String>()
        for (i in 1..25) list = SearchHistoryRules.add(list, "s$i")
        assertEquals(SearchHistoryRules.MAX, list.size)
        assertEquals("s25", list.first())
        assertEquals("s6", list.last())
    }

    @Test
    fun removeTakesOutThatSearchInAnyCase() {
        assertEquals(listOf("alien"), SearchHistoryRules.remove(listOf("Dune", "alien"), "dune"))
        assertEquals(listOf("alien"), SearchHistoryRules.remove(listOf("alien"), "missing"))
    }

    @Test
    fun theStoredListReadsBackAndBadTextReadsAsNone() {
        val list = listOf("dune", "the bear", "alien")
        assertEquals(list, SearchHistoryRules.read(SearchHistoryRules.write(list)))
        assertEquals(emptyList<String>(), SearchHistoryRules.read(null))
        assertEquals(emptyList<String>(), SearchHistoryRules.read("not json"))
        // Written by hand or an older build: cleaned, duplicates dropped (the newer kept), capped.
        assertEquals(listOf("dune", "alien"), SearchHistoryRules.read("""[" dune ","alien","DUNE",""]"""))
    }

    @Test
    fun eachProfileKeepsItsOwnHistory() {
        // The first profile's history is today's (kept on update); another's starts empty and stays apart.
        val sp = MemoryPrefs("history" to """["dune"]""", "history_live" to """["news"]""")
        val first = SearchHistory(sp, ProfileRules.key("history", ProfileRules.FIRST))
        val kid = SearchHistory(sp, ProfileRules.key("history", "2"))
        val kidLive = SearchHistory(sp, ProfileRules.key("history_live", "2"))
        assertEquals(listOf("dune"), first.entries)
        assertEquals(emptyList<String>(), kid.entries)
        assertEquals(emptyList<String>(), kidLive.entries)
        kid.add("bluey")
        kidLive.add("cartoons")
        assertEquals(listOf("dune"), SearchHistory(sp, "history").entries)
        assertEquals(listOf("bluey"), SearchHistory(sp, "history@2").entries)
        assertEquals(listOf("news"), SearchHistory(sp, "history_live").entries)
    }

    @Test
    fun aDeletedProfilesHistoriesGoAndNoOtherOnes() {
        val sp = MemoryPrefs(
            "history" to """["dune"]""", "history_live" to """["news"]""",
            "history@2" to """["bluey"]""", "history_live@2" to """["cartoons"]""", "history@12" to """["alien"]""",
        )
        SearchHistory.forget(sp, "2")
        assertEquals(setOf("history", "history_live", "history@12"), sp.values.keys)
        SearchHistory.forget(sp, ProfileRules.FIRST)
        assertEquals(setOf("history", "history_live", "history@12"), sp.values.keys)
    }
}
