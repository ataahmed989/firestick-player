package app.fireplayer.sports.ui

import app.fireplayer.sports.Entry
import app.fireplayer.sports.Game
import app.fireplayer.sports.League
import app.fireplayer.sports.Side
import app.fireplayer.sports.ui.SportsTrail.Back
import app.fireplayer.sports.ui.SportsTrail.OfEntry
import app.fireplayer.sports.ui.SportsTrail.OfGame
import app.fireplayer.sports.ui.SportsTrail.OfTab
import app.fireplayer.sports.ui.SportsTrail.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsTrailTest {

    private val game = OfGame(Game("g", League.NBA, 0, Game.State.SOON, Side("1", "A"), Side("2", "B")))

    @Test
    fun backGoesPageByPageToTheCardItCameFrom() {
        val t = SportsTrail()
        val tab = t.here
        assertEquals(Tab.ALL, (tab as OfTab).tab)
        tab.row = "nba"
        tab.card = "game:g"
        val team = OfEntry(Entry(League.NBA))
        t.open(game)
        t.open(team)
        assertSame(team, t.here)
        assertEquals(Back.PAGE, t.back())
        assertSame(game, t.here)
        assertEquals(Back.PAGE, t.back())
        assertEquals("nba", t.here.row)
        assertEquals("game:g", t.here.card)
        assertEquals(Back.RAIL, t.back())
        assertSame(tab, t.here)
    }

    @Test
    fun eachTabKeepsItsPlace() {
        val t = SportsTrail()
        t.here.row = "live"
        t.pick(Tab.RESULTS)
        assertEquals(null, t.here.row)
        t.open(game)
        t.pick(Tab.ALL)
        assertEquals("live", t.here.row)
        assertEquals(Back.RAIL, t.back())
    }

    @Test
    fun aVisitFromSearchLeavesThePagesAsTheyWere() {
        val t = SportsTrail()
        t.pick(Tab.MINE)
        val team = OfEntry(Entry(League.NBA))
        t.open(team)
        assertFalse(t.visiting)
        t.visit(game)
        t.open(OfEntry(Entry(League.NHL)))
        assertTrue(t.visiting)
        assertEquals(Back.PAGE, t.back())
        assertSame(game, t.here)
        assertEquals(Back.LEAVE, t.back())
        assertFalse(t.visiting)
        assertSame(team, t.here)
        // Sports opened itself from there.
        t.visit(game)
        t.home()
        assertSame(team, t.here)
    }

    @Test
    fun aVisitedGameKnowsWhereItsSearchWasOpened() {
        val t = SportsTrail()
        // Sports, a search, a game, a search from that game's page, another game: Back leads to Sports in the end.
        t.visit(game, searched = true)
        t.visit(game, searched = true)
        assertEquals(Back.LEAVE, t.back())
        assertTrue(t.searched)
        // Live TV, a search, a game, a search from that game's page, another game: not to Sports, which was never open.
        t.visit(game)
        assertFalse(t.searched)
        t.visit(game, searched = true)
        assertEquals(Back.LEAVE, t.back())
        assertFalse(t.searched)
        // That's over: the next search from Sports is its own again.
        t.visit(game, searched = true)
        assertTrue(t.searched)
    }

    @Test
    fun goneElsewhereItOpensOnItsTabAgain() {
        val t = SportsTrail()
        t.pick(Tab.RESULTS)
        t.here.row = "nba"
        t.open(OfEntry(Entry(League.NBA)))
        t.close()
        assertEquals("nba", t.here.row)
        assertEquals(Tab.RESULTS, (t.here as SportsTrail.OfTab).tab)
        // A search's game too: Back from it, had it stayed, would leave Sports.
        t.visit(game)
        t.close()
        assertEquals(Back.RAIL, t.back())
    }

    @Test
    fun theTrailIsNeverEndless() {
        val t = SportsTrail()
        repeat(50) { t.open(OfEntry(Entry(League.NBA))) }
        var n = 0
        while (t.back() == Back.PAGE) n++
        assertEquals(20, n)
    }
}
