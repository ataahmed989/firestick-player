package app.fireplayer.sports

import app.fireplayer.sports.Game.Mark
import app.fireplayer.sports.Game.State
import app.fireplayer.vod.data.Dates
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

/** The scores feed's answers made into games, with made-up answers in its shape: nothing it doesn't say is made up. */
class EspnTest {

    private fun read(text: String): JSONObject = Espn.open(StringReader(text))
    private fun board(text: String, league: League) = Espn.readBoard(read(text), league)

    private fun team(id: String, name: String, short: String, abbr: String, where: String, more: String = "") =
        """{"id":"$id","homeAway":"$where","team":{"id":"$id","displayName":"$name","shortDisplayName":"$short","abbreviation":"$abbr","location":"${name.substringBeforeLast(' ')}","logo":"https://a.espncdn.com/i/$abbr.png","links":[{"href":"x"}]},"statistics":[{"name":"rebounds","value":4}]$more}"""

    private fun event(id: String, date: String, state: String, status: String, detail: String, sides: String, more: String = "", inner: String = "") =
        """{"id":"$id","date":"$date","name":"ignored","competitions":[{"id":"$id","competitors":[$sides]$inner}],"status":{"clock":0.0,"type":{"id":"2","name":"$status","state":"$state","shortDetail":"$detail"}}$more}"""

    private val cavsLakers = team("13", "Los Angeles Lakers", "Lakers", "LAL", "home", ""","score":"88","records":[{"summary":"20-10","type":"total"}]""") + "," +
        team("5", "Cleveland Cavaliers", "Cavaliers", "CLE", "away", ""","score":"91","records":[{"summary":"24-6"}]""")

    @Test
    fun aGameOnNow() {
        val b = board(
            """{"leagues":[{"calendarIsWhitelist":true,"calendar":["2027-01-01T08:00Z","2027-01-03T08:00Z","x"]}],"day":{"date":"2027-01-02"},"events":[${event("1", "2027-01-03T03:00Z", "in", "STATUS_IN_PROGRESS", "4:12 - 3rd", cavsLakers, inner = ""","notes":[{"type":"event","headline":"NBA Cup"}],"venue":{"fullName":"Arena"},"broadcasts":[{"market":"national","names":["ESPN","ABC"]},{"names":["ESPN"]}],"odds":[{"details":"LAL -3"}]""")}]}""",
            League.NBA,
        )
        val g = b.games.single()
        assertEquals("1", g.id)
        assertEquals(Dates.parse("2027-01-03T03:00Z"), g.start)
        assertTrue(g.live)
        assertEquals("4:12 - 3rd", g.detail)
        assertEquals("NBA Cup", g.note)
        assertEquals("Arena", g.venue)
        assertEquals(listOf("ESPN", "ABC"), g.networks)
        assertEquals("Cleveland Cavaliers", g.away.name)
        assertEquals("91", g.away.score)
        assertEquals("24-6", g.away.record)
        assertEquals("Lakers", g.home.short)
        assertEquals("LAL", g.home.abbr)
        // The visitors first in the American leagues.
        assertEquals(g.away, g.first)
        assertTrue(g.has("nba:13"))
        assertFalse(g.has("nhl:13"))
        assertEquals("20270102", b.day)
        assertEquals(listOf("20270101", "20270103"), b.days)
    }

    @Test
    fun theSidesColorsAndWhetherOneIsAtHome() {
        val sides = cavsLakers.replace("\"location\":\"Los Angeles\"", "\"location\":\"Los Angeles\",\"color\":\"552583\",\"alternateColor\":\"fdb927\"")
            .replace("\"location\":\"Cleveland\"", "\"location\":\"Cleveland\",\"color\":\"000000\",\"alternateColor\":null")
        fun game(inner: String) = board("""{"events":[${event("1", "2027-01-03T03:00Z", "pre", "STATUS_SCHEDULED", "x", sides, inner = inner)}]}""", League.NBA).games.single()
        val g = game(""","neutralSite":true""")
        assertEquals(0xFF552583.toInt() to 0xFFFDB927.toInt(), g.home.color to g.home.other)
        // Black is a colour; none given is none.
        assertEquals(0xFF000000.toInt() to 0, g.away.color to g.away.other)
        assertTrue(g.neutral)
        assertFalse(game(""","neutralSite":false""").neutral)
        assertFalse(game("").neutral)
    }

    @Test
    fun noScoreBeforeTheStartNorWhenOneIsMissing() {
        val sides = { s: String -> team("13", "Los Angeles Lakers", "Lakers", "LAL", "home", s) + "," + team("5", "Cleveland Cavaliers", "Cavaliers", "CLE", "away", s) }
        val soon = board("""{"events":[${event("1", "2027-01-03T03:00Z", "pre", "STATUS_SCHEDULED", "1/2 - 10:00 PM EST", sides(""","score":"0""""))}]}""", League.NBA).games.single()
        assertEquals(State.SOON, soon.state)
        assertNull(soon.home.score)
        for (s in listOf("", ""","score":""""", ""","score":null""")) {
            val live = board("""{"events":[${event("1", "2027-01-03T03:00Z", "in", "STATUS_IN_PROGRESS", "1st", sides(s))}]}""", League.NBA).games.single()
            assertNull(live.home.score)
            assertNull(live.away.score)
        }
        val nil = board("""{"events":[${event("1", "2027-01-03T03:00Z", "in", "STATUS_IN_PROGRESS", "1st", sides(""","score":"0""""))}]}""", League.NBA).games.single()
        assertEquals("0", nil.home.score)
    }

    @Test
    fun soccerNamesTheHomeSideFirstAndSharesItsClubs() {
        val sides = team("359", "Arsenal", "Arsenal", "ARS", "home", ""","score":"2","winner":true""") + "," + team("363", "Chelsea", "Chelsea", "CHE", "away", ""","score":"1"""")
        val g = board("""{"events":[${event("9", "2027-01-02T15:00Z", "post", "STATUS_FULL_TIME", "FT", sides)}]}""", League.PREMIER_LEAGUE).games.single()
        assertEquals("Arsenal", g.first.name)
        assertEquals("Chelsea", g.second.name)
        assertTrue(g.over && g.home.winner && !g.away.winner)
        // Followed as a club: the same one in the Champions League.
        assertEquals(League.CHAMPIONS_LEAGUE.teamKey("359"), League.PREMIER_LEAGUE.teamKey("359"))
        assertTrue(g.has("soccer:359"))
        // A college's two teams, and two leagues' same numbers, stay apart.
        assertFalse(League.COLLEGE_FOOTBALL.teamKey("194") == League.COLLEGE_BASKETBALL.teamKey("194"))
        assertFalse(League.NBA.teamKey("5") == League.NFL.teamKey("5"))
    }

    @Test
    fun putOffAndTimeNotSet() {
        val sides = team("1", "Home Town", "Town", "HOM", "home", ""","score":"0"""") + "," + team("2", "Away City", "City", "AWA", "away", ""","score":"0"""")
        val games = board(
            """{"events":[${event("1", "2027-01-02T18:00Z", "post", "STATUS_POSTPONED", "Postponed", sides)},
            ${event("2", "2027-01-09T05:00Z", "pre", "STATUS_SCHEDULED", "TBD", sides)},
            ${event("3", "2027-01-10T05:00Z", "pre", "STATUS_SCHEDULED", "1/10", sides, more = ""","timeValid":false""")},
            ${event("4", "2027-01-10T18:00Z", "in", "STATUS_RAIN_DELAY", "Rain Delay, Top 5th", sides)},
            ${event("5", "2027-01-10T18:00Z", "post", "STATUS_SUSPENDED", "Suspended", sides)}]}""",
            League.MLB,
        ).games
        assertEquals(Mark.POSTPONED, games[0].mark)
        assertTrue(games[0].over && games[0].off)
        assertNull(games[0].home.score)
        assertFalse(games[1].timed)
        assertFalse(games[2].timed)
        assertEquals(Mark.DELAYED, games[3].mark)
        assertTrue(games[3].live)
        assertEquals(Mark.SUSPENDED, games[4].mark)
        assertFalse(games[4].over)
    }

    @Test
    fun aBrokenGameIsLeftOutAlone() {
        val good = event("7", "2027-01-03T03:00Z", "pre", "STATUS_SCHEDULED", "x", cavsLakers)
        val games = board(
            """{"events":[{"id":"1"},{"id":"2","date":"soon","competitions":[{}]},null,3,{"id":"3","date":"2027-01-03T03:00Z","competitions":[{"competitors":[{"homeAway":"home"},{"homeAway":"away"}]}]},$good]}""",
            League.NBA,
        ).games
        assertEquals(listOf("7"), games.map { it.id })
        assertEquals(0, board("""{"leagues":[]}""", League.NBA).games.size)
        // A list of the days without games says nothing here.
        assertEquals(0, board("""{"leagues":[{"calendarIsWhitelist":false,"calendar":["2027-07-12T07:00Z"]}]}""", League.MLB).days.size)
    }

    @Test
    fun collegeRankingsAndTheWeek() {
        val sides = team("194", "Ohio State Buckeyes", "Ohio State", "OSU", "home", ""","curatedRank":{"current":4}""") + "," + team("2", "Auburn Tigers", "Auburn", "AUB", "away", ""","curatedRank":{"current":99}""")
        val calendar = """"leagues":[{"calendar":[{"label":"Regular","value":"2","entries":[{"value":"1","startDate":"2026-08-22T07:00Z","endDate":"2026-09-08T06:59Z"}]},{"label":"Post","value":"3","entries":[{"value":"2","startDate":"2027-01-01T08:00Z","endDate":"2027-01-08T07:59Z"},{"value":"x"}]},{"label":"Off","value":"4"}]}]"""
        val b = board("""{$calendar,"season":{"type":3,"year":2026},"week":{"number":2},"events":[${event("1", "2027-01-02T01:00Z", "pre", "STATUS_SCHEDULED", "x", sides)}]}""", League.COLLEGE_FOOTBALL)
        assertEquals(listOf(2 to 1, 3 to 2), b.weeks.map { it.type to it.number })
        assertEquals(b.weeks[1], b.week)
        assertEquals(2, b.games[0].week)
        assertEquals(4, b.games[0].home.rank)
        assertEquals(0, b.games[0].away.rank)
    }

    @Test
    fun aTeamsOwnSchedule() {
        fun side(id: String, name: String, where: String, score: String) =
            """{"id":"$id","homeAway":"$where","winner":false,$score"team":{"id":"$id","displayName":"$name","shortDisplayName":"$name","logos":[{"href":"https://a.espncdn.com/i/$id.png","rel":["full"]},{"href":"dark"}]},"record":[{"type":"total","displayValue":"3-1"}]}"""
        fun e(id: String, slug: String, name: String, state: String, status: String) =
            """{"id":"$id","date":"2026-12-30T19:30Z","timeValid":true,"league":{"slug":"$slug","name":"$name"},"competitions":[{"competitors":[${side("370", "Fulham", "home", "\"score\":{\"value\":1.0,\"displayValue\":\"1\"},")},${side("359", "Arsenal", "away", "\"score\":{\"value\":3.0,\"displayValue\":\"3\"},")}],"broadcasts":[{"media":{"shortName":"Peacock"}},{"media":{"shortName":"Peacock"}}],"status":{"type":{"name":"$status","state":"$state","shortDetail":"FT"}}}]}"""
        val games = Espn.readSchedule(read("""{"events":[${e("1", "eng.1", "English Premier League", "post", "STATUS_FULL_TIME")},${e("2", "eng.fa", "English FA Cup", "pre", "STATUS_SCHEDULED")},${e("3", "uefa.champions", "UEFA Champions League", "post", "STATUS_FULL_TIME")}]}"""), League.LA_LIGA)
        assertEquals(League.PREMIER_LEAGUE, games[0].league)
        assertEquals("Premier League", games[0].competition)
        assertEquals("3", games[0].away.score)
        assertEquals("3-1", games[0].home.record)
        assertEquals(listOf("Peacock"), games[0].networks)
        // A cup that isn't one of ours keeps its own name.
        assertEquals("English FA Cup", games[1].competition)
        assertNull(games[1].away.score)
        assertEquals(League.CHAMPIONS_LEAGUE, games[2].league)
    }

    // ---- Tennis ----

    private fun player(id: String, name: String, seed: Int, winner: Boolean, vararg sets: String) =
        """{"id":"$id","winner":$winner,"curatedRank":{"current":$seed},"linescores":[${sets.joinToString(",")}],"athlete":{"guid":"x","displayName":"$name","shortName":"${name.first()}. ${name.substringAfter(' ')}","flag":{"href":"https://a.espncdn.com/i/$id.png","alt":"X"}}}"""

    private fun set(games: Int, won: Boolean, tiebreak: Int? = null) = """{"value":$games.0,${if (tiebreak != null) "\"tiebreak\":$tiebreak," else ""}"winner":$won}"""

    private fun match(id: String, round: String, state: String, status: String, a: String, b: String, more: String = "") =
        """{"id":"$id","date":"2026-08-30T18:00Z","timeValid":true,"round":{"displayName":"$round"},"venue":{"fullName":"Some City","court":"Court 6"},"status":{"type":{"name":"$status","state":"$state","shortDetail":"x"}},"competitors":[$a,$b]$more}"""

    private fun tournament(vararg matches: String, draw: String = "Men's Singles") =
        """{"events":[{"id":"9","name":"Summer Open","major":true,"groupings":[{"grouping":{"displayName":"$draw"},"competitions":[${matches.joinToString(",")}]}]}]}"""

    @Test
    fun aTennisMatchSetBySet() {
        val a = player("1", "Björn Test", 3, false, set(6, true), set(6, false, 4), set(2, false))
        val b = player("2", "Juan Prueba", 99, false, set(4, false), set(7, true, 7), set(3, false)).replaceFirst("\"winner\":false", "\"possession\":true,\"winner\":false")
        val g = board(tournament(match("m", "Round 1", "in", "STATUS_IN_PROGRESS", a, b)), League.MENS_TENNIS).games.single()
        assertEquals("Summer Open", g.note)
        assertEquals("Round 1", g.round)
        assertEquals("Court 6 • Some City", g.venue)
        assertEquals("Court 6", g.court)
        assertEquals("Some City", g.copy(venue = "Some City").court)
        assertEquals("Björn Test", g.first.name)
        assertEquals("B. Test", g.first.short)
        assertEquals(3, g.first.rank)
        assertEquals(0, g.second.rank)
        // Sets won so far: the one being played counts for nobody.
        assertEquals("1", g.first.score)
        assertEquals("1", g.second.score)
        assertEquals(listOf(6, 6, 2), g.first.sets.map { it.games })
        assertEquals(listOf(null, 4, null), g.first.sets.map { it.tiebreak })
        assertTrue(g.second.serving)
        assertFalse(g.first.serving)
        assertTrue(g.has("atp:1"))
    }

    @Test
    fun walkoversRetirementsAndMatchesNotSetYet() {
        val games = board(
            tournament(
                match("w", "Round 2", "post", "STATUS_WALKOVER", player("1", "A One", 1, true), player("2", "B Two", 99, false)),
                match("r", "Round 2", "post", "STATUS_RETIRED", player("3", "C Three", 99, true, set(6, true), set(3, false)), player("4", "D Four", 99, false, set(4, false), set(0, false))),
                match("t", "Quarterfinal", "pre", "STATUS_SCHEDULED", player("1", "A One", 1, false), """{"id":"-1","athlete":{"displayName":"TBD"}}""", ""","timeValid":false"""),
                match("n", "Semifinal", "pre", "STATUS_SCHEDULED", """{"id":"-1","athlete":{"displayName":"TBD"}}""", """{"id":"-2"}"""),
                match("q", "Qualifying 1st Round", "post", "STATUS_FINAL", player("8", "Q One", 99, true), player("9", "Q Two", 99, false)),
            ),
            League.MENS_TENNIS,
        ).games
        assertEquals(listOf("w", "r", "t"), games.map { it.id })
        assertEquals(Mark.WALKOVER, games[0].mark)
        assertNull(games[0].first.score)
        assertTrue(games[0].first.winner)
        assertEquals(Mark.RETIRED, games[1].mark)
        assertEquals("1", games[1].first.score)
        assertEquals("0", games[1].second.score)
        // The opponent isn't known yet, nor made up.
        assertTrue(games[2].first.known)
        assertFalse(games[2].second.known)
        assertFalse(games[2].timed)
    }

    @Test
    fun aDrawIsKnownWhereverItIsNamed() {
        val m = match("m", "Round 1", "pre", "STATUS_SCHEDULED", player("1", "A One", 1, false), player("2", "B Two", 2, false))
        // The women's draw is passed over unread when it's named first, and left out when it's named last.
        for (order in listOf("""{"grouping":{"displayName":"%s"},"competitions":[$m]}""", """{"competitions":[$m],"grouping":{"displayName":"%s"}}""")) {
            fun of(draw: String) = board("""{"events":[{"id":"9","name":"Open","groupings":[${order.replace("%s", draw)}]}]}""", League.MENS_TENNIS).games.size
            assertEquals(0, of("Women's Singles"))
            assertEquals(1, of("Men's Singles"))
        }
    }

    @Test
    fun onlyTheMensSingles() {
        val m = match("m", "Round 1", "pre", "STATUS_SCHEDULED", player("1", "A One", 1, false), player("2", "B Two", 2, false))
        for (draw in listOf("Women's Singles", "Men's Doubles", "Mixed Doubles", "")) assertEquals(0, board(tournament(m, draw = draw), League.MENS_TENNIS).games.size)
        assertEquals(1, board(tournament(m), League.MENS_TENNIS).games.size)
    }

    // ---- Who can be followed ----

    @Test
    fun teamsAndPlayers() {
        val teams = Espn.readTeams(
            read("""{"sports":[{"leagues":[{"teams":[{"team":{"id":"13","displayName":"Los Angeles Lakers","shortDisplayName":"Lakers","abbreviation":"LAL","color":"552583","alternateColor":"fdb927","logos":[{"href":"https://a.espncdn.com/i/lal.png"}]}},{"team":{"id":"","displayName":"Nobody"}},{"x":1}]}]}]}"""),
            League.NBA,
        )
        assertEquals(listOf(Team("nba:13", "Los Angeles Lakers", "Lakers", "LAL", 0xFF552583.toInt(), 0xFFFDB927.toInt())), teams)
        val players = Espn.readPlayers(
            read("""{"rankings":[{"name":"ATP","ranks":[{"current":1,"athlete":{"id":"7","displayName":"Ánd Player","shortname":"Á. Player","flag":"https://a.espncdn.com/i/x.png"}},{"current":2,"athlete":{"id":"7","displayName":"Ánd Player"}}]}]}"""),
            League.MENS_TENNIS,
        )
        assertEquals(listOf(Team("atp:7", "Ánd Player", "Á. Player")), players)
    }

    @Test
    fun aNewSeasonHasNoRankingYet() {
        // As the feed answered on 2 January 2027.
        val none = read("""{"sports":[{"id":"850","name":"Tennis"}],"leagues":[{"id":"851","name":"ATP"}],"rankings":[],"availableRankings":[]}""")
        assertEquals(emptyList<Team>(), Espn.readPlayers(none, League.MENS_TENNIS))
    }

    @Test
    fun playersTheFeedsSearchFinds() {
        fun found(text: String) = Espn.readFound(Espn.openFound(StringReader(text)), League.MENS_TENNIS)
        val about = """"type":"player","sport":"tennis","leagueRelationships":[{"type":"league","displayName":"Men's Tennis","core":{"id":"851","slug":"atp"}}]"""
        assertEquals(
            listOf(Team("atp:3209", "Felix Auger-Aliassime", "F. Auger-Aliassime"), Team("atp:3998", "Felix Gill")),
            found(
                """{"count":5,"items":[
                {"id":"3209","displayName":"Felix Auger-Aliassime","shortName":"F. Auger-Aliassime",$about,"league":"atp","headshot":{"href":"x"}},
                {"id":"3998","displayName":"Felix Gill",$about,"league":"atp"},
                {"id":"5128","displayName":"Esther Lopez Alcaraz","shortName":"E. Lopez Alcaraz",$about,"league":"wta"},
                {"id":"3209","displayName":"Felix Auger-Aliassime",$about,"league":"atp"},
                {"id":"","displayName":"Nobody",$about,"league":"atp"},
                {"displayName":"No Number",$about,"league":"atp"}]}""",
            ),
        )
        assertEquals(emptyList<Team>(), found("""{"count":0,"pageIndex":0,"pageSize":5,"pageCount":0,"items":[]}"""))
    }

    @Test
    fun addresses() {
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/basketball/nba/scoreboard?dates=20270102", Espn.board(League.NBA, Page("20270102")))
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/tennis/atp/scoreboard", Espn.board(League.MENS_TENNIS, Page()))
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/football/nfl/scoreboard?seasontype=2&week=18", Espn.board(League.NFL, Page(week = Espn.Week(2, 18, 0, 1))))
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/basketball/mens-college-basketball/scoreboard?dates=20270102&groups=50&limit=400", Espn.board(League.COLLEGE_BASKETBALL, Page("20270102"), wide = true))
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/basketball/nba/scoreboard", Espn.board(League.NBA, Page(), wide = true))
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/359/schedule?fixture=true", Espn.schedule(League.PREMIER_LEAGUE, "359", fixtures = true))
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/hockey/nhl/teams/5/schedule", Espn.schedule(League.NHL, "5"))
        assertEquals(
            "https://site.web.api.espn.com/apis/common/v3/search?query=F%C3%A9lix+O%27C%26x%3D1&limit=20&type=player&sport=tennis&league=atp",
            Espn.search(League.MENS_TENNIS, "Félix O'C&x=1"),
        )
    }

    @Test
    fun theSeventeenCompetitions() {
        assertEquals(17, League.entries.size)
        assertEquals(17, League.entries.map { it.key }.toSet().size)
        assertEquals(listOf("epl", "nba", "laliga", "ucl", "ligue1"), League.DEFAULT_ORDER.take(5).map { it.key })
        assertEquals(17, League.DEFAULT_ORDER.toSet().size)
        assertEquals(listOf("worldcup", "nations", "concacaf", "friendlies"), League.entries.filter { it.countries }.map { it.key })
    }
}
