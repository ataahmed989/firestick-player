package app.fireplayer.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a profile chose: kept as text and read again, followed across competitions, and read from anything. */
class SportsChoiceTest {

    private val lakers = Entry(League.NBA, Team("nba:13", "Los Angeles Lakers", "Lakers", "LAL"))
    private val cavaliers = Entry(League.NBA, Team("nba:5", "Cleveland Cavaliers", "Cavaliers", "CLE"))
    private val arsenal = Entry(League.PREMIER_LEAGUE, Team("soccer:359", "Arsenal"))
    private val alcaraz = Entry(League.MENS_TENNIS, Team("atp:3782", "Carlos Alcaraz", "C. Alcaraz"))

    private fun game(league: League, away: String, home: String, cup: String = "") =
        Game("g", league, 0, Game.State.SOON, Side(away, "Away $away"), Side(home, "Home $home"), cup = cup)

    @Test
    fun whatWasChosenIsReadAgain() {
        val c = SportsChoice().show(League.NBA, true).show(League.PREMIER_LEAGUE, true).show(League.MENS_TENNIS, true)
            .follow(lakers, true).follow(arsenal, true).follow(alcaraz, true).follow(Entry(League.MENS_TENNIS), true)
            .hide(SportsRows.CHANNELS, true).copy(order = listOf("nba", "live")).saw(arsenal).saw(Entry(League.NBA)).saw(lakers)
        val again = SportsChoice.read(c.text())
        assertEquals(c, again)
        assertEquals(listOf(League.NBA, League.PREMIER_LEAGUE, League.MENS_TENNIS), again.leagues.toList())
        assertEquals(listOf("nba:13", "nba", "soccer:359"), again.seen.map { it.key })
        assertEquals("LAL", again.follows[0].team!!.abbr)
    }

    @Test
    fun whatAnOlderVersionKeptIsReadToo() {
        // Until logos came from the viewer's phone, a team was kept with the address of a picture of it.
        val c = SportsChoice.read("""{"leagues":["nba"],"follows":[{"league":"nba","team":{"key":"nba:5","name":"Cleveland Cavaliers","short":"Cavaliers","abbr":"CLE","logo":"https://example.com/cle.png"}}]}""")
        assertEquals(listOf(cavaliers), c.follows)
    }

    @Test
    fun nothingChosenAndWhatCantBeRead() {
        assertEquals(SportsChoice(), SportsChoice.read(""))
        assertEquals(SportsChoice(), SportsChoice.read(null))
        assertEquals(SportsChoice(), SportsChoice.read("{\"leagues\":[\"nb"))
        assertEquals("{}", SportsChoice().text())
        // A competition this version hasn't, a team without a key or of another space, entries of the wrong kind.
        val odd = """{"leagues":["nba","quidditch","nba",7],"whole":"atp","follows":[{"league":"quidditch","team":{"key":"quidditch:1","name":"A"}},
            {"league":"nba"},{"league":"nba","team":{"key":"nba:","name":"B"}},{"league":"nba","team":{"key":"soccer:5","name":"C"}},4,
            {"league":"nba","team":{"key":"nba:5","name":"Cleveland Cavaliers"}},{"league":"nba","team":{"key":"nba:5","name":"Twice"}}],"order":{},"seen":null}"""
        val c = SportsChoice.read(odd)
        assertEquals(setOf(League.NBA), c.leagues)
        assertEquals(emptySet<League>(), c.whole)
        assertEquals(listOf("Cleveland Cavaliers"), c.follows.map { it.team!!.name })
        assertEquals(emptyList<String>(), c.order)
        assertEquals(emptyList<Entry>(), c.seen)
    }

    @Test
    fun aClubIsFollowedInEveryCompetitionAndNobodyElseIs() {
        val c = SportsChoice().follow(arsenal, true).follow(cavaliers, true)
        assertTrue(c.mine(game(League.PREMIER_LEAGUE, "1", "359")))
        assertTrue(c.mine(game(League.CHAMPIONS_LEAGUE, "359", "1")))
        assertTrue(c.mine(game(League.PREMIER_LEAGUE, "359", "1", cup = "FA Cup")))
        // The same number in another sport is another team.
        assertFalse(c.mine(game(League.NBA, "359", "1")))
        assertFalse(c.mine(game(League.COLLEGE_BASKETBALL, "5", "1")))
        // A side that isn't known yet is nobody's.
        assertFalse(c.mine(game(League.NBA, "", "")))
        // Found again in another competition: still followed once.
        val twice = c.follow(Entry(League.CHAMPIONS_LEAGUE, arsenal.team), true)
        assertEquals(2, twice.follows.size)
        assertTrue(twice.follows(Entry(League.CHAMPIONS_LEAGUE, arsenal.team)))
        assertFalse(twice.follow(Entry(League.CHAMPIONS_LEAGUE, arsenal.team), false).mine(game(League.PREMIER_LEAGUE, "1", "359")))
    }

    @Test
    fun aWholeCompetitionFollowed() {
        val c = SportsChoice().show(League.MENS_TENNIS, true)
        assertFalse(c.mine(game(League.MENS_TENNIS, "1", "2")))
        val all = c.follow(Entry(League.MENS_TENNIS), true)
        assertTrue(all.mine(game(League.MENS_TENNIS, "1", "2")))
        assertTrue(all.follows(Entry(League.MENS_TENNIS)))
        // A cup on a club's page counts as the competition the club was asked for in: it isn't of that one.
        assertFalse(SportsChoice().follow(Entry(League.PREMIER_LEAGUE), true).mine(game(League.PREMIER_LEAGUE, "1", "2", cup = "FA Cup")))
        assertEquals(emptySet<League>(), all.follow(Entry(League.MENS_TENNIS), false).whole)
    }

    @Test
    fun theGamesNeeded() {
        val duke = Entry(League.COLLEGE_BASKETBALL, Team("college-basketball:150", "Duke Blue Devils", "Duke"))
        val c = SportsChoice().show(League.NBA, true).follow(arsenal, true).follow(duke, true)
        assertEquals(setOf(League.NBA, League.PREMIER_LEAGUE, League.COLLEGE_BASKETBALL), c.needed)
        assertEquals(setOf(League.COLLEGE_BASKETBALL), c.wide)
        // Hiding a row, or a competition that isn't shown any more, changes nobody followed.
        assertEquals(c.follows, c.hide("nba", true).show(League.NBA, false).follows)
    }

    @Test
    fun whatHomesRowNeeds() {
        val c = SportsChoice().show(League.NBA, true).show(League.CHAMPIONS_LEAGUE, true).show(League.NHL, true)
            .follow(arsenal, true).follow(Entry(League.MENS_TENNIS), true)
        assertEquals(c.needed, c.homeNeeds)
        // Only the viewer's own: a club can play in any soccer competition shown.
        val mine = c.copy(homeMine = true)
        assertEquals(setOf(League.MENS_TENNIS, League.PREMIER_LEAGUE, League.CHAMPIONS_LEAGUE), mine.homeNeeds)
        assertEquals(emptySet<League>(), SportsChoice().show(League.NBA, true).copy(homeMine = true).homeNeeds)
        assertEquals(mine.copy(homeLive = true), SportsChoice.read(mine.copy(homeLive = true).text()))
        assertFalse("home" in c.text())
    }

    @Test
    fun lookedAtLast() {
        var c = SportsChoice()
        for (i in 1..15) c = c.saw(Entry(League.NBA, Team("nba:$i", "Team $i")))
        assertEquals(12, c.seen.size)
        assertEquals("nba:15", c.seen[0].key)
        assertEquals(listOf("nba:9", "nba:15"), c.saw(Entry(League.NBA, Team("nba:9", "Team 9"))).seen.take(2).map { it.key })
        assertEquals(12, c.saw(Entry(League.NBA, Team("nba:9", "Team 9"))).seen.size)
    }
}
