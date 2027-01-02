package app.fireplayer.sports.ui

import app.fireplayer.sports.League
import app.fireplayer.sports.Team
import app.fireplayer.sports.ui.TeamPicks.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a competition's window lists and says, whatever came and whatever didn't. */
class TeamPicksTest {

    private fun player(id: String, name: String) = Team("atp:$id", name, name[0] + ". " + name.substringAfter(' '))
    private val first = listOf(player("1", "Alexander Zverev"), player("2", "Carlos Alcaraz"), player("3", "Félix Auger-Aliassime"), player("4", "Alex de Minaur"))
    private val nba = listOf(Team("nba:13", "Los Angeles Lakers", "Lakers", "LAL"), Team("nba:12", "LA Clippers", "Clippers", "LAC"), Team("nba:5", "Cleveland Cavaliers", "Cavaliers", "CLE"))

    private fun TeamPicks.names() = shown.map { it.name }

    @Test
    fun aListComesAndIsSearched() {
        val p = TeamPicks(League.NBA)
        assertEquals(Line.LOADING, p.line)
        assertFalse(p.canSearch)
        assertTrue(p.listed(nba))
        assertEquals(Line.ALL, p.line)
        assertEquals(nba, p.shown)
        assertTrue(p.canSearch)
        // The same again: nothing to draw.
        assertFalse(p.listed(nba.toList()))
        // All of a competition's teams are on its list: nobody else is asked.
        assertFalse(p.search(" la "))
        assertEquals("la", p.words)
        assertEquals(listOf("Los Angeles Lakers", "LA Clippers"), p.names())
        assertEquals(Line.RESULTS, p.line)
        assertFalse(p.search("chelsea"))
        assertEquals(Line.NOTHING, p.line)
        assertFalse(p.search("  "))
        assertEquals(Line.ALL, p.line)
        assertEquals(nba, p.shown)
    }

    @Test
    fun aListThatCantBeHad() {
        val p = TeamPicks(League.NBA)
        assertTrue(p.listed(null))
        assertEquals(Line.FAILED, p.line)
        assertFalse(p.canSearch)
        p.again()
        assertEquals(Line.LOADING, p.line)
        assertTrue(p.listed(nba))
        assertEquals(Line.ALL, p.line)
        // Once there is one it stays, whatever a newer question brings.
        assertFalse(p.listed(null))
        assertEquals(Line.ALL, p.line)
    }

    @Test
    fun playersAreAlsoLookedForByTheFeed() {
        val p = TeamPicks(League.MENS_TENNIS)
        p.listed(first)
        assertTrue(p.search("al"))
        // Those of the list at once, by any part of their names.
        assertEquals(listOf("Alexander Zverev", "Carlos Alcaraz", "Félix Auger-Aliassime", "Alex de Minaur"), p.names())
        assertEquals(Line.RESULTS, p.line)
        // Then whoever else has such a name; nobody twice.
        p.found(listOf(player("2", "Carlos Alcaraz"), player("70", "Quentin Halys"), player("4", "Alex de Minaur")))
        assertEquals(listOf("Alexander Zverev", "Carlos Alcaraz", "Félix Auger-Aliassime", "Alex de Minaur", "Quentin Halys"), p.names())
        // Other words: what was found for the last ones goes.
        assertTrue(p.search("felix"))
        assertEquals(listOf("Félix Auger-Aliassime"), p.names())
        assertFalse(p.search(""))
        assertEquals(first, p.shown)
        assertEquals(Line.ALL, p.line)
    }

    @Test
    fun playersAreFoundWithoutAList() {
        // The list on its way, and one that can't be had.
        for (failed in listOf(false, true)) {
            val p = TeamPicks(League.MENS_TENNIS)
            if (failed) p.listed(null)
            assertEquals(if (failed) Line.FAILED else Line.LOADING, p.line)
            assertTrue(p.canSearch)
            assertTrue(p.search("fearnley"))
            assertEquals(Line.SEARCHING, p.line)
            p.found(listOf(player("11685", "Jacob Fearnley")))
            assertEquals(Line.RESULTS, p.line)
            assertEquals(listOf("Jacob Fearnley"), p.names())
            // The list comes after all: those on it with that name would come first.
            assertTrue(p.listed(first))
            assertEquals(listOf("Jacob Fearnley"), p.names())
            p.search("")
            assertEquals(first, p.shown)
        }
    }

    @Test
    fun whatIsSaidWhenNobodyIsFound() {
        val p = TeamPicks(League.MENS_TENNIS)
        p.listed(first)
        assertTrue(p.search("fearnley"))
        assertEquals(Line.SEARCHING, p.line)
        p.found(emptyList())
        assertEquals(Line.NOTHING, p.line)
        // It couldn't be asked: that's not the same as nobody.
        p.search("fearnley")
        p.found(null)
        assertEquals(Line.SEARCH_FAILED, p.line)
        assertTrue(p.search(p.words))
        assertEquals(Line.SEARCHING, p.line)
        // With some of the list to show there's no need to say so.
        p.search("zver")
        p.found(null)
        assertEquals(Line.RESULTS, p.line)
        // The feed takes two letters or more.
        assertFalse(p.search("q"))
        assertEquals(Line.NOTHING, p.line)
        assertFalse(p.search("z"))
        assertEquals(listOf("Alexander Zverev"), p.names())
        // No letter at all finds nobody, not everybody.
        assertFalse(p.search("?!"))
        assertEquals(Line.NOTHING, p.line)
    }
}
