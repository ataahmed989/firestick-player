package app.fireplayer.sports

import app.fireplayer.vod.data.Dates
import org.junit.Assert.assertEquals
import org.junit.Test

/** The rows, their order, what's in each, and what a search finds. */
class SportsRowsTest {

    private val ny = Boards.NEW_YORK
    private fun at(text: String) = Dates.parse(text)!!
    private val now = at("2026-12-31T23:00Z")

    private fun side(id: String, name: String, short: String = name, abbr: String = "", place: String = "", rank: Int = 0) =
        Side(id, name, short, abbr, place, rank = rank)

    private val lakers = side("13", "Los Angeles Lakers", "Lakers", "LAL", "Los Angeles")
    private val cavaliers = side("5", "Cleveland Cavaliers", "Cavaliers", "CLE", "Cleveland")
    private val knicks = side("18", "New York Knicks", "Knicks", "NY", "New York")
    private val arsenal = side("359", "Arsenal")
    private val united = side("360", "Manchester United", "Man United", "MAN")

    private fun game(id: String, start: String, state: Game.State = Game.State.SOON, league: League = League.NBA, away: Side = cavaliers, home: Side = lakers, mark: Game.Mark = Game.Mark.NONE, note: String = "") =
        Game(id, league, at(start), state, away, home, mark = mark, note = note)

    private fun List<Game>.ids() = map { it.id }
    private fun team(side: Side, league: League) = Entry(league, Team(league.teamKey(side.id), side.name, side.short))

    @Test
    fun theUsualOrder() {
        val c = SportsChoice(leagues = setOf(League.NHL, League.LA_LIGA, League.NBA, League.PREMIER_LEAGUE))
        assertEquals(listOf("live", "mine", "channels", "epl", "nba", "laliga", "nhl"), SportsRows.order(c))
        assertEquals(listOf("live", "mine", "channels"), SportsRows.order(SportsChoice()))
    }

    @Test
    fun theViewersOrderWithACompetitionChosenLater() {
        val c = SportsChoice(leagues = setOf(League.NBA, League.LA_LIGA), order = listOf("nba", "laliga", "live", "mine", "channels"))
        assertEquals(listOf("nba", "laliga", "live", "mine", "channels"), SportsRows.order(c))
        // The Premier League usually comes after the channels; the NHL after La Liga.
        assertEquals(listOf("nba", "laliga", "nhl", "live", "mine", "channels", "epl"), SportsRows.order(c.show(League.PREMIER_LEAGUE, true).show(League.NHL, true)))
        // One that's gone leaves no gap, and has its place when it's back.
        assertEquals(listOf("laliga", "live", "mine", "channels"), SportsRows.order(c.show(League.NBA, false)))
        // Nothing stored of what's there: before all others, nothing.
        assertEquals(listOf("live", "mine", "channels", "nba"), SportsRows.order(SportsChoice(leagues = setOf(League.NBA), order = listOf("mlb"))))
    }

    @Test
    fun liveNowPutsTheViewersFirstAndScoresMoveNothing() {
        val c = SportsChoice(leagues = setOf(League.NBA, League.PREMIER_LEAGUE)).follow(team(knicks, League.NBA), true)
        val a = game("a", "2026-12-31T22:00Z", Game.State.LIVE)
        val b = game("b", "2026-12-31T22:30Z", Game.State.LIVE, away = knicks)
        val s = game("s", "2026-12-31T22:10Z", Game.State.LIVE, League.PREMIER_LEAGUE, arsenal, united)
        val h = game("h", "2026-12-31T20:10Z", Game.State.LIVE, League.NHL)
        assertEquals(listOf("b", "s", "a", "h"), SportsRows.live(listOf(h, a, b, s, game("x", "2027-01-01T00:00Z")), c).ids())
        val scored = a.copy(home = a.home.copy(score = "99"))
        assertEquals(listOf("b", "s", "a", "h"), SportsRows.live(listOf(scored, s, h, b, b), c).ids())
    }

    @Test
    fun aCompetitionsRow() {
        val games = listOf(
            game("early", "2026-12-31T17:00Z", Game.State.OVER), game("late", "2026-12-31T20:00Z", Game.State.OVER), game("on", "2026-12-31T22:00Z", Game.State.LIVE),
            game("next", "2027-01-01T01:00Z"), game("then", "2027-01-02T01:00Z"), game("old", "2026-12-28T01:00Z", Game.State.OVER), game("far", "2027-03-01T01:00Z"),
        )
        assertEquals(listOf("on", "next", "then", "late", "early"), SportsRows.league(games.shuffled(java.util.Random(1)), SportsChoice(), now, ny).ids())
    }

    @Test
    fun everyCollegesGamesInOnlyTheRankedOnesAndTheViewersOwn() {
        val duke = side("150", "Duke Blue Devils", "Duke", rank = 4)
        val many = List(40) { game("g$it", "2027-01-01T0${it % 5}:00Z", league = League.COLLEGE_BASKETBALL, away = side("a$it", "A$it"), home = side("h$it", "H$it")) }
        val ranked = game("ranked", "2027-01-01T04:00Z", league = League.COLLEGE_BASKETBALL, away = duke, home = side("9", "Nine"))
        val c = SportsChoice().follow(team(side("h7", "H7"), League.COLLEGE_BASKETBALL), true)
        assertEquals(listOf("g7", "ranked"), SportsRows.league(many + ranked, c, now, ny).ids())
        // None ranked nor followed: the first ones.
        assertEquals(20, SportsRows.league(many, SportsChoice(), now, ny).size)
        assertEquals(emptyList<String>(), SportsRows.league(emptyList(), c, now, ny).ids())
    }

    @Test
    fun bothSidesFollowedIsOneGame() {
        val c = SportsChoice().follow(team(lakers, League.NBA), true).follow(team(cavaliers, League.NBA), true)
        val g = game("g", "2027-01-01T03:30Z")
        val other = game("o", "2027-01-01T00:30Z", away = knicks, home = side("2", "Boston Celtics", "Celtics"))
        // The same game from the schedule, read earlier, is the same game.
        val all = SportsRows.together(listOf(g.copy(detail = "new"), other), listOf(g, game("next", "2027-01-04T00:30Z")))
        assertEquals(listOf("g", "next"), SportsRows.mine(all, c, now, ny).ids())
        assertEquals("new", SportsRows.mine(all, c, now, ny)[0].detail)
    }

    @Test
    fun resultsAndWhatsToCome() {
        val games = listOf(
            game("w1", "2026-12-20T01:00Z", Game.State.OVER), game("w2", "2026-12-30T01:00Z", Game.State.OVER), game("off", "2026-12-31T01:00Z", Game.State.OVER, mark = Game.Mark.POSTPONED),
            game("on", "2026-12-31T22:00Z", Game.State.LIVE), game("n2", "2027-01-09T01:00Z"), game("n1", "2027-01-02T01:00Z"), game("lost", "2026-12-29T01:00Z"),
        )
        assertEquals(listOf("w2", "w1"), SportsRows.results(games).ids())
        assertEquals(listOf("n1", "n2"), SportsRows.toCome(games, now).ids())
    }

    @Test
    fun searchFindsSidesMatchupsAndCompetitions() {
        val nba = game("nba", "2027-01-01T03:30Z", note = "NBA Cup")
        val epl = game("epl", "2027-01-01T20:00Z", league = League.PREMIER_LEAGUE, away = united, home = arsenal)
        val liga = game("liga", "2027-01-02T20:00Z", league = League.LA_LIGA, away = side("83", "Barcelona"), home = side("1068", "Atlético Madrid", "Atlético"))
        val old = game("old", "2026-12-20T03:30Z", Game.State.OVER)
        val all = listOf(liga, epl, nba, old)
        fun find(q: String) = SportsRows.search(all, q, now, ny).ids()
        assertEquals(listOf("nba"), find("lakers"))
        assertEquals(listOf("nba"), find("Lakers vs. Cavaliers"))
        assertEquals(listOf("nba"), find("cavs lakers"))
        assertEquals(listOf("nba"), find("lake"))
        assertEquals(listOf("epl"), find("premier league"))
        assertEquals(listOf("epl"), find("man utd"))
        assertEquals(listOf("liga"), find("ATLETICO"))
        assertEquals(listOf("liga"), find("barça"))
        assertEquals(emptyList<String>(), find("lakers arsenal"))
        assertEquals(emptyList<String>(), find("la"))
        assertEquals(emptyList<String>(), find("vs"))
        assertEquals(emptyList<String>(), find(""))
        // Not from the middle of a word.
        assertEquals(emptyList<String>(), find("eland"))
    }

    // ---- Home's row ------------------------------------------------------------------------------------------------------

    private fun home(games: List<Game>, c: SportsChoice) = SportsRows.home(games, c, now, ny)

    @Test
    fun homesRowHasWhatIsOnThenWhatIsToCome() {
        val c = SportsChoice(leagues = setOf(League.NBA, League.PREMIER_LEAGUE)).follow(team(knicks, League.NBA), true)
        val games = listOf(
            game("later", "2027-01-02T01:00Z"),
            game("over", "2026-12-31T18:00Z", Game.State.OVER),
            game("on", "2026-12-31T22:00Z", Game.State.LIVE),
            game("mine", "2026-12-31T22:30Z", Game.State.LIVE, away = knicks),
            game("soon", "2027-01-01T00:00Z", league = League.PREMIER_LEAGUE, away = arsenal, home = united),
            // Not chosen, sides not known yet, put off, too far away.
            game("ice", "2026-12-31T22:00Z", Game.State.LIVE, League.NHL),
            game("tbd", "2027-01-01T00:00Z", away = Side("", "TBD")),
            game("off", "2027-01-01T00:00Z", Game.State.OVER, mark = Game.Mark.POSTPONED),
            game("far", "2027-03-01T00:00Z"),
        )
        assertEquals(listOf("mine", "on", "soon", "later"), home(games, c).ids())
        assertEquals(listOf("mine", "on"), home(games, c.copy(homeLive = true)).ids())
        assertEquals(listOf("mine"), home(games, c.copy(homeMine = true)).ids())
        assertEquals(emptyList<String>(), home(games, SportsChoice(leagues = setOf(League.MLB))).ids())
        // The same game from two lists is one card.
        assertEquals(4, home(games + games, c).size)
    }

    @Test
    fun homesRowShowsEveryCompetitionWhenThereIsMoreThanFits() {
        val c = SportsChoice(leagues = setOf(League.NBA, League.MENS_TENNIS, League.PREMIER_LEAGUE)).follow(team(knicks, League.NBA), true)
        val a = side("901", "One")
        val b = side("902", "Two")
        val tennis = (0 until 40).map { game("t$it", "2027-01-01T%02d:%02dZ".format(it / 4, it % 4 * 15), league = League.MENS_TENNIS, away = a, home = b) }
        val nba = (0 until 9).map { game("n$it", "2027-01-02T0$it:00Z") }
        val epl = (0 until 3).map { game("e$it", "2027-01-02T1$it:00Z", league = League.PREMIER_LEAGUE, away = arsenal, home = united) }
        val mine = game("knicks", "2027-01-02T23:00Z", away = knicks)
        val got = home(tennis + nba + epl + mine, c)
        assertEquals(SportsRows.MOST_HOME, got.size)
        // The viewer's own last of all by its time, but in; the three rounds are shared, then the two that have more.
        assertEquals("knicks", got.last().id)
        assertEquals(listOf(6, 5, 3), listOf(League.MENS_TENNIS, League.NBA, League.PREMIER_LEAGUE).map { l -> got.count { it.league == l && it.id != "knicks" } })
        assertEquals(got.sortedWith(Boards.BY_START), got)
        assertEquals(listOf("t0", "t1", "t2"), got.take(3).ids())
        // One competition alone fills the row; what's on now goes before all that's to come.
        assertEquals(15, home(tennis, c).size)
        val on = (0 until 12).map { game("on$it", "2026-12-31T22:%02dZ".format(it), Game.State.LIVE, League.MENS_TENNIS, a, b) }
        assertEquals(12, home(on + nba, c).count { it.live })
        assertEquals(listOf("n0", "n1", "n2"), home(on + nba, c).takeLast(3).ids())
        // Following all of men's tennis doesn't push the viewer's team out.
        val all = c.follow(Entry(League.MENS_TENNIS), true)
        assertEquals(true, home(tennis + nba + mine, all).any { it.id == "knicks" })
    }

    @Test
    fun homesRowHasACollegeSportsRankedTeams() {
        val duke = side("150", "Duke Blue Devils", "Duke")
        val c = SportsChoice(leagues = setOf(League.COLLEGE_BASKETBALL))
        val plain = game("plain", "2027-01-01T01:00Z", league = League.COLLEGE_BASKETBALL, away = side("1", "A"), home = side("2", "B"))
        val ranked = game("ranked", "2027-01-01T02:00Z", league = League.COLLEGE_BASKETBALL, away = side("3", "C", rank = 4), home = side("2", "B"))
        val mine = game("duke", "2027-01-01T03:00Z", league = League.COLLEGE_BASKETBALL, away = duke, home = side("2", "B"))
        // Left to itself the feed gives those worth showing.
        assertEquals(listOf("plain", "ranked", "duke"), home(listOf(plain, ranked, mine), c).ids())
        // With every team's games in, for the one followed: not all of them.
        assertEquals(listOf("ranked", "duke"), home(listOf(plain, ranked, mine), c.follow(team(duke, League.COLLEGE_BASKETBALL), true)).ids())
    }
}
