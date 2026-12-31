package app.fireplayer.sports.ui

import app.fireplayer.sports.Entry
import app.fireplayer.sports.Game
import app.fireplayer.sports.League
import app.fireplayer.sports.Side
import app.fireplayer.sports.SportsChoice
import app.fireplayer.sports.SportsRows
import app.fireplayer.sports.Team
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class SportsScreensTest {

    private val zone = TimeZone.getTimeZone("America/New_York")
    /** 2026-12-31, 7 PM in New York. */
    private val now = 1_798_761_600_000L
    private val hour = 3600_000L

    private fun game(
        id: String, league: League, home: String, away: String, start: Long = now + hour, state: Game.State = Game.State.SOON,
        cup: String = "", mark: Game.Mark = Game.Mark.NONE, score: String? = null,
    ) = Game(id, league, start, state, Side(away, "Team $away", score = score), Side(home, "Team $home", score = score), cup = cup, mark = mark)

    private fun follow(league: League, id: String) = Entry(league, Team(league.teamKey(id), "Team $id"))

    private fun screens(choice: SportsChoice, vararg games: Game) =
        SportsScreens(choice, { l -> games.filter { it.league == l } }, now, zone)

    private fun List<RowModel>.ids() = map { it.id }
    private fun RowModel.keys() = items.map { it.key }
    private fun List<RowModel>.row(id: String) = first { it.id == id }

    @Test
    fun allTeamsInItsUsualOrderWithoutEmptyRows() {
        val choice = SportsChoice(leagues = setOf(League.NBA, League.PREMIER_LEAGUE, League.NHL), follows = listOf(follow(League.NBA, "1")))
        val s = screens(
            choice,
            game("a", League.NBA, "1", "2", now - hour, Game.State.LIVE),
            game("b", League.NBA, "3", "4"),
            game("c", League.PREMIER_LEAGUE, "5", "6"),
        )
        val rows = s.all(emptyList())
        assertEquals(listOf(SportsRows.LIVE, SportsRows.MINE, "epl", "nba"), rows.ids())
        assertEquals(listOf("game:a"), rows.row(SportsRows.LIVE).keys())
        // A competition's row ends with the way to its page.
        assertEquals(listOf("game:a", "game:b", "entry:nba"), rows.row("nba").keys())
        assertTrue((rows.row("nba").items.last() as Item.OfEntry).all)
        assertTrue((rows.row(SportsRows.LIVE).items[0] as Item.OfGame).mixed)
        assertFalse((rows.row("nba").items[0] as Item.OfGame).mixed)
    }

    @Test
    fun aRowTheViewerIsOnKeepsItsGamesInTheirPlaces() {
        fun card(id: String, state: Game.State, start: Long = now) = Item.OfGame(game(id, League.NBA, "1", "2", start, state), mixed = false)
        val end = Item.OfEntry(Entry(League.NBA), all = true)
        val on = RowModel("nba", "NBA", listOf(card("a", Game.State.LIVE), card("b", Game.State.LIVE), card("c", Game.State.SOON), end))
        // One ends, one that's new comes, one isn't listed any more: only what they say changes.
        val over = card("b", Game.State.OVER)
        val gone = card("c", Game.State.OVER).game
        val now = RowModel("nba", "NBA", listOf(card("n", Game.State.LIVE), card("a", Game.State.LIVE), over, end.copy(followed = true)))
        val held = on.held(now) { if (it.id == "c") gone else it }
        assertEquals(listOf("game:a", "game:b", "game:c", "game:n", "entry:nba"), held.keys())
        assertEquals(over, held.items[1])
        assertEquals(gone, (held.items[2] as Item.OfGame).game)
        assertEquals(end.copy(followed = true), held.items.last())
        // Gone altogether: it stays as it was until they leave it.
        assertEquals(on, on.held(null) { it })
    }

    @Test
    fun allTeamsAsTheViewerOrderedThem() {
        val choice = SportsChoice(
            leagues = setOf(League.NBA, League.PREMIER_LEAGUE), order = listOf("nba", SportsRows.CHANNELS, SportsRows.LIVE, "epl", SportsRows.MINE), hidden = setOf("epl"),
        )
        val s = screens(choice, game("a", League.NBA, "1", "2", now - hour, Game.State.LIVE), game("c", League.PREMIER_LEAGUE, "5", "6"))
        assertEquals(listOf("nba", SportsRows.LIVE), s.all(emptyList()).ids())
        val channels = listOf(Item.Act(Item.What.SEARCH))
        assertEquals(listOf("nba", SportsRows.CHANNELS, SportsRows.LIVE), s.all(channels).ids())
    }

    @Test
    fun aCompetitionNotChosenShowsOnlyItsFollowedTeam() {
        val choice = SportsChoice(leagues = setOf(League.NBA), follows = listOf(follow(League.NHL, "9")))
        val s = screens(
            choice,
            game("a", League.NHL, "9", "2", now - hour, Game.State.LIVE),
            game("b", League.NHL, "3", "4", now - hour, Game.State.LIVE),
        )
        val rows = s.all(emptyList())
        assertEquals(listOf(SportsRows.LIVE, SportsRows.MINE), rows.ids())
        assertEquals(listOf("game:a"), rows.row(SportsRows.LIVE).keys())
    }

    @Test
    fun myTeamsShowsEachGameOnceAndAsLastHeard() {
        val choice = SportsChoice(leagues = setOf(League.NBA), whole = setOf(League.MENS_TENNIS), follows = listOf(follow(League.NBA, "1"), follow(League.NBA, "2")))
        val s = screens(
            choice,
            // Both sides followed.
            game("a", League.NBA, "1", "2", now - hour, Game.State.LIVE, score = "10"),
            game("t", League.MENS_TENNIS, "7", "8"),
            game("b", League.NBA, "3", "4", now - hour, Game.State.LIVE),
        )
        val season = listOf(
            game("a", League.NBA, "1", "2", now - hour, Game.State.SOON),
            game("f", League.NBA, "5", "1", now + 48 * hour),
            game("p", League.NBA, "5", "1", now - 48 * hour, Game.State.OVER, score = "99"),
            // More than a month ahead.
            game("z", League.NBA, "5", "1", now + 40 * 24 * hour),
        )
        val rows = s.mine(season)
        assertEquals(listOf(SportsRows.LIVE, SportsScreens.NEXT, SportsScreens.FOLLOWING, SportsScreens.LATEST), rows.ids())
        assertEquals(listOf("game:a"), rows.row(SportsRows.LIVE).keys())
        assertEquals("10", (rows.row(SportsRows.LIVE).items[0] as Item.OfGame).game.home.score)
        assertEquals(listOf("game:t", "game:f"), rows.row(SportsScreens.NEXT).keys())
        assertEquals(listOf("entry:atp", "entry:nba:1", "entry:nba:2", "act:CHOOSE"), rows.row(SportsScreens.FOLLOWING).keys())
        assertEquals(listOf("game:p"), rows.row(SportsScreens.LATEST).keys())
        // Nobody followed: nothing but the way to choose, which the page itself shows.
        assertEquals(emptyList<RowModel>(), screens(SportsChoice(leagues = setOf(League.NBA))).mine(emptyList()))
    }

    @Test
    fun results() {
        val choice = SportsChoice(leagues = setOf(League.NBA, League.NHL), follows = listOf(follow(League.NBA, "1")), seen = listOf(Entry(League.NHL), follow(League.NBA, "1")))
        val s = screens(
            choice,
            game("a", League.NBA, "1", "2", now - 5 * hour, Game.State.OVER, score = "1"),
            game("b", League.NBA, "3", "4", now - 4 * hour, Game.State.OVER, score = "1"),
            game("c", League.NBA, "5", "6", now - 4 * hour, Game.State.OVER, mark = Game.Mark.POSTPONED),
            game("d", League.NHL, "5", "6"),
        )
        val rows = s.results(emptyList())
        assertEquals(listOf(SportsScreens.SEEN, SportsRows.MINE, "nba"), rows.ids())
        assertEquals(listOf("entry:nhl", "entry:nba:1"), rows.row(SportsScreens.SEEN).keys())
        assertEquals(listOf(false, true), rows.row(SportsScreens.SEEN).items.map { (it as Item.OfEntry).followed })
        assertEquals(listOf("game:b", "game:a", "entry:nba"), rows.row("nba").keys())
    }

    @Test
    fun aClubsPageAcrossItsCompetitions() {
        val club = follow(League.PREMIER_LEAGUE, "1")
        val s = screens(
            SportsChoice(leagues = setOf(League.CHAMPIONS_LEAGUE)),
            game("a", League.PREMIER_LEAGUE, "1", "2"),
            game("b", League.CHAMPIONS_LEAGUE, "3", "1", now + 48 * hour),
            game("x", League.PREMIER_LEAGUE, "5", "6"),
        )
        val rows = s.entry(club, listOf(game("c", League.PREMIER_LEAGUE, "1", "9", now - 72 * hour, Game.State.OVER, cup = "FA Cup")))
        assertEquals(listOf(SportsScreens.NEXT, SportsScreens.LATEST, SportsScreens.EXPLORE), rows.ids())
        assertEquals(listOf("game:a", "game:b"), rows.row(SportsScreens.NEXT).keys())
        assertEquals(listOf("entry:epl", "entry:ucl"), rows.row(SportsScreens.EXPLORE).keys())
    }

    @Test
    fun aGamesPage() {
        val s = screens(SportsChoice(follows = listOf(follow(League.NBA, "2"))))
        val live = game("a", League.NBA, "1", "2", now - hour, Game.State.LIVE)
        val channel = Item.OfChannel(app.fireplayer.live.ChannelKey("p", "c"), "One", null, "", "Channel match")
        assertEquals("Looking for channels", s.game(live, emptyList(), looking = true)[0].title)
        assertEquals("No channel found", s.game(live, emptyList(), looking = false)[0].title)
        val rows = s.game(live, listOf(channel), looking = true)
        assertEquals("Watch live", rows[0].title)
        assertEquals(listOf(channel.key, "act:SEARCH"), rows[0].keys())
        // The visitors first, as the American leagues are shown; then the competition.
        assertEquals(listOf("entry:nba:2", "entry:nba:1", "entry:nba"), rows.row(SportsScreens.EXPLORE).keys())
        assertTrue((rows.row(SportsScreens.EXPLORE).items[0] as Item.OfEntry).followed)
        assertEquals("Where to watch", s.game(game("b", League.NBA, "1", "2"), listOf(channel), looking = false)[0].title)
        // Over: nothing to watch it on.
        assertEquals(listOf(SportsScreens.EXPLORE), s.game(live.copy(state = Game.State.OVER), emptyList(), looking = false).ids())
        // A cup on a club's page, against someone not known yet.
        val cup = game("c", League.PREMIER_LEAGUE, "1", "2", cup = "FA Cup").copy(away = Side.UNKNOWN)
        assertEquals(listOf("entry:soccer:1"), s.game(cup, emptyList(), looking = false).row(SportsScreens.EXPLORE).keys())
    }
}
