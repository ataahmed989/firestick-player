package app.fireplayer.sports

import app.fireplayer.vod.data.Dates
import app.fireplayer.vod.data.JsonCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.nio.file.Files
import java.util.concurrent.Executor

/** The feed's manners: cache first, one request at a time for a page, refreshed only while on screen, backing off when refused. */
class SportsFeedTest {

    private var now = Dates.parse("2026-12-31T17:00Z")!!
    private val dir = Files.createTempDirectory("sports").toFile()
    private val asked = ArrayList<String>()
    private var answer: (String) -> String = { "{}" }
    private var cancelled = 0
    private val background = ArrayDeque<Runnable>()
    private var wait: Pair<Long, Runnable>? = null
    private val told = ArrayList<League>()

    private val source = object : SportsFeed.Source {
        override fun <T> get(url: String, read: (Reader) -> T): T {
            asked += url.substringAfter("/sports/")
            return read(StringReader(answer(url)))
        }
        override fun cancel() { cancelled++ }
    }
    private val timer = object : SportsFeed.Timer {
        override fun start(delayMs: Long, run: Runnable) { wait = delayMs to run }
        override fun stop() { wait = null }
    }

    private fun feed() = SportsFeed(source, JsonCache(dir) { now }, { background += it }, Executor { it.run() }, timer, { now }, { Boards.NEW_YORK }).also { f -> f.listener = { told += it } }

    @After
    fun clean() { dir.deleteRecursively() }

    /** Runs what's waiting in the background, and what that brings. */
    private fun settle() { while (background.isNotEmpty()) background.removeFirst().run() }

    /** Lets time pass to the timer's moment, and wakes it. */
    private fun wake(): Long {
        val (ms, run) = wait!!
        wait = null
        now += ms
        run.run()
        settle()
        return ms
    }

    private fun event(id: String, date: String, state: String = "pre", score: Int = 0) =
        """{"id":"$id","date":"$date","competitions":[{"competitors":[{"homeAway":"home","score":"$score","team":{"id":"1","displayName":"Home Team"}},{"homeAway":"away","score":"0","team":{"id":"2","displayName":"Away Team"}}]}],"status":{"type":{"name":"X","state":"$state","shortDetail":"d"}}}"""

    private val days = """"leagues":[{"calendarIsWhitelist":true,"calendar":["2026-12-31T08:00Z","2027-01-01T08:00Z","2027-01-02T08:00Z"]}]"""

    private fun nba(today: String, tomorrow: String = "") = { url: String ->
        when {
            "dates=20270101" in url -> """{$days,"events":[$tomorrow]}"""
            "dates=" in url -> """{$days,"events":[${(1..4).joinToString(",") { event("later$it", "2027-01-03T01:00Z") }}]}"""
            else -> """{$days,"day":{"date":"2026-12-31"},"events":[$today]}"""
        }
    }

    @Test
    fun readsWhatIsNeededOnceAndThenOnlyWhatGoesStale() {
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 7), event("b", "2027-01-02T00:00Z"))
        val feed = feed()
        feed.want(setOf(League.NBA))
        assertTrue(feed.status(League.NBA).loading)
        // Wanted by a second screen while on its way: not asked for twice.
        feed.want(setOf(League.NBA))
        settle()
        assertEquals(listOf("basketball/nba/scoreboard", "basketball/nba/scoreboard?dates=20270101", "basketball/nba/scoreboard?dates=20270102"), asked)
        assertEquals(listOf("a", "b", "later1", "later2", "later3", "later4"), feed.games(League.NBA).map { it.id })
        assertFalse(feed.status(League.NBA).loading)
        // A game is on: a minute later only its own page is read again.
        asked.clear()
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 9), event("b", "2027-01-02T00:00Z"))
        assertEquals(60_000L, wake())
        assertEquals(listOf("basketball/nba/scoreboard"), asked)
        assertEquals("9", feed.games(League.NBA)[0].home.score)
        // It's over: nothing to hurry for.
        answer = nba(event("a", "2026-12-31T16:00Z", "post", 11), event("b", "2027-01-02T00:00Z"))
        wake()
        assertTrue(feed.games(League.NBA).first { it.id == "a" }.over)
        assertTrue(wait!!.first >= 25 * 60_000L)
    }

    @Test
    fun nothingRunsWhenNothingIsOnScreen() {
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 7))
        val feed = feed()
        feed.want(setOf(League.NBA))
        settle()
        asked.clear()
        told.clear()
        feed.rest()
        settle()
        assertNull(wait)
        assertEquals(1, cancelled)
        assertEquals(0, asked.size)
        // An answer that comes after the page went isn't told.
        now += 10 * 60_000L
        feed.want(setOf(League.NBA))
        val late = background.toList()
        background.clear()
        feed.rest()
        late.forEach { it.run() }
        settle()
        assertEquals(0, asked.size)
        assertEquals(0, told.size)
        // Back on screen: the games are there, and asked for again at once.
        feed.want(setOf(League.NBA))
        assertEquals("a", feed.games(League.NBA)[0].id)
        settle()
        assertTrue(asked.isNotEmpty())
    }

    @Test
    fun whatWasReadLastTimeShowsFirst() {
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 7))
        feed().apply { want(setOf(League.NBA)); settle(); rest(); settle() }
        now += 5 * 60_000L
        val again = feed()
        again.want(setOf(League.NBA))
        asked.clear()
        answer = { throw IOException("no network") }
        settle()
        assertEquals("7", again.games(League.NBA).first { it.id == "a" }.home.score)
        // Offline: the last good games stay, and it says as of when.
        assertEquals(Dates.parse("2026-12-31T17:00Z"), again.status(League.NBA).asOf)
        assertFalse(again.status(League.NBA).loading)
        assertEquals(1, asked.size)
    }

    @Test
    fun theScoresSayWhenTheyAreFrom() {
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 7))
        val feed = feed()
        feed.want(setOf(League.NBA))
        settle()
        wake()
        // The other days' pages were read a minute before the scores.
        val scores = now
        answer = { throw IOException("no network") }
        wake()
        assertEquals(scores, feed.status(League.NBA).asOf)
    }

    @Test
    fun aGameLeftOnHoursAgoIsNotShownAsLive() {
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 7), event("b", "2027-01-02T00:00Z"))
        feed().apply { want(setOf(League.NBA)); settle(); rest(); settle() }
        now += 9 * 3600_000L
        val again = feed()
        answer = { throw IOException() }
        again.want(setOf(League.NBA))
        settle()
        assertEquals(listOf("b", "later1", "later2", "later3", "later4"), again.games(League.NBA).map { it.id })
    }

    @Test
    fun refusedItTriesLaterAndLater() {
        answer = { throw IOException("HTTP 503") }
        val feed = feed()
        feed.want(setOf(League.NBA))
        settle()
        assertEquals(listOf(1, 2, 4, 8, 15, 15), (1..6).map { SportsFeed.backOff(it) / 60_000L }.map { it.toInt() })
        val waits = (1..4).map { wake() / 60_000L }
        assertEquals(listOf(1L, 2L, 4L, 8L), waits)
        assertEquals(5, asked.size)
        assertEquals(0L, feed.status(League.NBA).asOf)
        // Answered again: back to normal.
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 7))
        wake()
        assertNull(feed.status(League.NBA).asOf)
        assertEquals(60_000L, wait!!.first)
        // The viewer asks: at once.
        asked.clear()
        feed.again()
        settle()
        assertEquals(3, asked.size)
    }

    @Test
    fun brokenAnswersAreAsIfNoneCame() {
        answer = { "<html>Sorry</html>" }
        val feed = feed()
        feed.want(setOf(League.NBA))
        settle()
        assertEquals(0, feed.games(League.NBA).size)
        assertEquals(0L, feed.status(League.NBA).asOf)
    }

    @Test
    fun waitsWhileThePictureIsInTrouble() {
        val feed = feed()
        var trouble = true
        feed.hold = { trouble }
        feed.want(setOf(League.NBA))
        settle()
        assertEquals(0, asked.size)
        trouble = false
        assertEquals(10_000L, wake())
        assertTrue(asked.isNotEmpty())
    }

    @Test
    fun everyCollegeTeamsGamesOnlyWhenOneIsFollowed() {
        val feed = feed()
        feed.want(setOf(League.COLLEGE_BASKETBALL))
        settle()
        assertFalse(asked.any { "groups" in it })
        asked.clear()
        feed.want(setOf(League.COLLEGE_BASKETBALL), wide = setOf(League.COLLEGE_BASKETBALL))
        settle()
        assertTrue(asked.isNotEmpty() && asked.all { "groups=50" in it })
    }

    @Test
    fun aTeamsSeasonIsKeptAndShownWhileItIsReadAgain() {
        val team = Team("nba:1", "Home Team")
        answer = { """{"events":[${event("a", "2026-12-20T16:00Z", "post", 9)},${event("b", "2027-01-20T16:00Z")}]}""" }
        val heard = ArrayList<Pair<List<String>?, Boolean>>()
        val feed = feed()
        fun ask() { feed.schedule(League.NBA, team) { games, old -> heard += games?.map { it.id } to old }; settle() }
        ask()
        assertEquals(listOf(listOf("a", "b") to false), heard)
        ask()
        // Once, with the list of teams its sides' colours come from.
        assertEquals(listOf("basketball/nba/teams/1/schedule", "basketball/nba/teams?limit=1000"), asked)
        now += 7 * 3600_000L
        heard.clear()
        answer = { throw IOException() }
        ask()
        // Old, and no newer one to be had: it's told as such.
        assertEquals(listOf<Pair<List<String>?, Boolean>>(listOf("a", "b") to true), heard)
        heard.clear()
        feed.schedule(League.NBA, Team("nba:9", "Other")) { games, old -> heard += games?.map { it.id } to old }
        settle()
        assertEquals(listOf<Pair<List<String>?, Boolean>>(null to false), heard)
        // Let go before it came: not told.
        heard.clear()
        feed.schedule(League.NBA, team) { games, old -> heard += games?.map { it.id } to old }.cancel()
        settle()
        assertEquals(0, heard.size)
    }

    @Test
    fun aSoccerClubsSeasonIsItsResultsAndItsFixtures() {
        answer = { url -> if ("fixture" in url) """{"events":[${event("b", "2027-01-20T16:00Z")}]}""" else """{"events":[${event("a", "2026-12-20T16:00Z", "post", 9)}]}""" }
        var got: List<Game>? = null
        feed().schedule(League.PREMIER_LEAGUE, Team("soccer:1", "Club")) { games, _ -> got = games }
        settle()
        assertEquals(listOf("soccer/all/teams/1/schedule", "soccer/all/teams/1/schedule?fixture=true"), asked.take(2))
        assertEquals(listOf("a", "b"), got!!.map { it.id })
    }

    @Test
    fun aSeasonsColorsAreFromItsCompetitionsTeams() {
        val season = """{"events":[${event("a", "2026-12-20T16:00Z", "post", 9)},${event("b", "2027-01-20T16:00Z")}]}"""
        var list = """{"sports":[{"leagues":[{"teams":[{"team":{"id":"1","displayName":"Home Team","color":"860038","alternateColor":"bc945c"}}]}]}]}"""
        answer = { url -> if ("schedule" in url) season else list.ifEmpty { throw IOException() } }
        val feed = feed()
        var got: List<Game> = emptyList()
        fun ask(id: String) { asked.clear(); feed.schedule(League.NBA, Team("nba:$id", "Home Team")) { games, _ -> got = games!! }; settle() }
        ask("1")
        assertEquals(listOf(0xFF860038.toInt() to 0xFFBC945C.toInt(), 0 to 0), got[0].let { g -> listOf(g.home, g.away).map { it.color to it.other } })
        // Another team's season: the list is good for days.
        ask("2")
        assertEquals(listOf("basketball/nba/teams/2/schedule"), asked)
        assertEquals(0xFF860038.toInt(), got[1].home.color)
        // Kept with its colours.
        ask("2")
        assertEquals(0, asked.size)
        assertEquals(0xFF860038.toInt(), got[1].home.color)
        // No list to be had: the season shows without, and is asked for again soon.
        now += 8 * 24 * 3600_000L
        list = ""
        ask("2")
        assertEquals(2, asked.size)
        assertEquals(listOf("a", "b") to 0, got.map { it.id } to got[1].home.color)
        now += 11 * 60_000L
        ask("2")
        assertEquals(2, asked.size)
    }

    @Test
    fun keptAsItWas() {
        val sets = listOf(SetScore(6, null, true), SetScore(6, 4, false))
        val games = listOf(
            Game("1", League.MENS_TENNIS, 5, Game.State.LIVE, Side("3", "Á Player", "Á. P", score = "1", rank = 2, sets = sets, serving = true), Side.UNKNOWN,
                timed = false, mark = Game.Mark.SUSPENDED, detail = "d", note = "Open", round = "Final", venue = "Court", networks = listOf("A", "B")),
            Game("2", League.NFL, 6, Game.State.OVER, Side("1", "A", "a", "AA", "Place", "3", true, 0, "1-2", color = 0xFF000000.toInt(), other = 0xFF860038.toInt()), Side("2", "B"), week = 3, cup = "Cup", neutral = true),
        )
        assertEquals(games, GameJson.games(GameJson.ofGames(games)))
        val week = Espn.Week(2, 17, 1, 2)
        val read = Read(Page(week = week), 99, Espn.Board(games, "20270101", listOf("20270101", "20270102"), week, listOf(week, week.copy(number = 18))))
        val back = GameJson.read(org.json.JSONObject(GameJson.of(read).toString()))
        assertEquals(read.page, back.page)
        assertEquals(99, back.at)
        assertEquals(games, back.board.games)
        assertEquals(read.board.days, back.board.days)
        assertEquals(read.board.weeks, back.board.weeks)
        assertEquals(week, back.board.week)
        val teams = listOf(Team("nba:5", "Cleveland Cavaliers", "Cavaliers", "CLE", 0xFF860038.toInt(), 0xFFBC945C.toInt()), Team("atp:1", "One"))
        assertEquals(teams, GameJson.teams(GameJson.ofTeams(teams)))
    }

    @Test
    fun saysWhenAllThatsWantedIsRead() {
        answer = nba(event("a", "2026-12-31T16:00Z", "in", 7))
        val feed = feed()
        var settled = 0
        feed.settled = { settled++ }
        feed.want(setOf(League.NBA, League.NHL))
        assertEquals(0, settled)
        while (background.size > 1) background.removeFirst().run()
        assertEquals(0, settled)
        settle()
        assertEquals(1, settled)
        // What can't be had is settled too: it's tried again later.
        answer = { throw IOException("no network") }
        now += 60_000L
        feed.want(setOf(League.MLB))
        settle()
        assertEquals(2, settled)
    }

    @Test
    fun aCompetitionsRecentResults() {
        answer = { url -> if ("dates=20261229" in url) """{"events":[${event("old", "2026-12-30T00:00Z", "post", 3)}]}""" else """{"leagues":[{"calendarIsWhitelist":true,"calendar":["2026-12-29T08:00Z","2026-12-31T08:00Z"]}],"day":{"date":"2026-12-31"},"events":[]}""" }
        val feed = feed()
        var got: List<Game>? = null
        assertNull(feed.past(League.NBA) { games, _ -> got = games })
        feed.want(setOf(League.NBA))
        settle()
        val ask = feed.past(League.NBA) { games, _ -> got = games }
        assertTrue(ask != null)
        settle()
        assertEquals(listOf("old"), got!!.map { it.id })
        // Read once: kept for next time.
        asked.clear()
        got = null
        feed.past(League.NBA) { games, _ -> got = games }
        settle()
        assertEquals(listOf("old"), got!!.map { it.id })
        assertEquals(0, asked.size)
    }

    // ---- Who can be followed ----

    private val noRanking = """{"rankings":[],"availableRankings":[]}"""
    private fun ranking(vararg players: Pair<String, String>) =
        """{"rankings":[{"name":"ATP","ranks":[${players.joinToString(",") { (id, name) -> """{"athlete":{"id":"$id","displayName":"$name"}}""" }}]}]}"""

    private fun entrant(id: String, name: String, seed: Int = 0) =
        """{"id":"$id","curatedRank":{"current":${if (seed == 0) 99 else seed}},"athlete":{"displayName":"$name"}}"""

    private fun tournament(vararg matches: Pair<String, String>) =
        """{"events":[{"id":"t","name":"Open","groupings":[{"grouping":{"displayName":"Men's Singles"},"competitions":[${
            matches.withIndex().joinToString(",") { (i, m) ->
                """{"id":"m$i","date":"2027-01-04T02:00Z","round":{"displayName":"Round 1"},"status":{"type":{"name":"STATUS_SCHEDULED","state":"pre"}},"competitors":[${m.first},${m.second}]}"""
            }
        }]}]}]}"""

    /** What [SportsFeed.teams] tells, in order: who, and whether they're old. */
    private fun whoIn(feed: SportsFeed, league: League): List<Pair<List<String>?, Boolean>> {
        val out = ArrayList<Pair<List<String>?, Boolean>>()
        feed.teams(league) { teams, old -> out += teams?.map { it.name } to old }
        settle()
        return out
    }

    @Test
    fun theWorldsFirstPlayersWhileThereIsARanking() {
        answer = { ranking("2375" to "Alexander Zverev", "3782" to "Carlos Alcaraz") }
        assertEquals(listOf(listOf("Alexander Zverev", "Carlos Alcaraz") to false), whoIn(feed(), League.MENS_TENNIS))
        assertEquals(listOf("tennis/atp/rankings"), asked)
        // Kept for a day, for it changes by the week.
        asked.clear()
        now += 23 * 3600_000L
        assertEquals(1, whoIn(feed(), League.MENS_TENNIS).size)
        assertEquals(0, asked.size)
        now += 2 * 3600_000L
        answer = { ranking("3782" to "Carlos Alcaraz", "2375" to "Alexander Zverev") }
        assertEquals(
            listOf(listOf("Alexander Zverev", "Carlos Alcaraz") to true, listOf("Carlos Alcaraz", "Alexander Zverev") to false),
            whoIn(feed(), League.MENS_TENNIS),
        )
    }

    @Test
    fun withoutARankingThePlayersOfTheTournamentsOnNow() {
        answer = { url ->
            if ("rankings" in url) noRanking
            else tournament(
                entrant("1", "Un Seeded") to entrant("2", "Third Seed", 3),
                entrant("3", "First Seed", 1) to """{"id":"-4","athlete":{"displayName":"TBD"}}""",
                entrant("2", "Third Seed", 3) to entrant("4", "Another One"),
            )
        }
        val feed = feed()
        assertEquals(listOf(listOf("First Seed", "Third Seed", "Un Seeded", "Another One") to false), whoIn(feed, League.MENS_TENNIS))
        assertEquals(listOf("tennis/atp/rankings", "tennis/atp/scoreboard"), asked)
        // Followed by the same key as from a ranking.
        var keys: List<String>? = null
        feed.teams(League.MENS_TENNIS) { teams, _ -> keys = teams?.map { it.key } }
        settle()
        assertEquals(listOf("atp:3", "atp:2", "atp:1", "atp:4"), keys)
        // A day later there is one again.
        now += 25 * 3600_000L
        answer = { ranking("2375" to "Alexander Zverev") }
        assertEquals(listOf("Alexander Zverev") to false, whoIn(feed(), League.MENS_TENNIS).last())
    }

    @Test
    fun anEmptyListIsNoAnswer() {
        // Neither a ranking nor anyone playing, and a competition without teams: said to have failed, and asked for again next time.
        for ((league, none) in listOf(League.MENS_TENNIS to noRanking, League.NBA to """{"sports":[{"leagues":[{"teams":[]}]}]}""", League.NHL to "{}")) {
            answer = { none }
            assertEquals(listOf<Pair<List<String>?, Boolean>>(null to false), whoIn(feed(), league))
            asked.clear()
            assertEquals(listOf<Pair<List<String>?, Boolean>>(null to false), whoIn(feed(), league))
            assertTrue(asked.isNotEmpty())
        }
        // The teams that were known stay.
        answer = { """{"sports":[{"leagues":[{"teams":[{"team":{"id":"13","displayName":"Los Angeles Lakers"}}]}]}]}""" }
        whoIn(feed(), League.NBA)
        now += 8 * 24 * 3600_000L
        answer = { "{}" }
        repeat(2) { assertEquals(listOf(listOf("Los Angeles Lakers") to true), whoIn(feed(), League.NBA)) }
    }

    @Test
    fun theRankingBeforeStaysOnTheListUntilThereIsANewOne() {
        answer = { ranking("2375" to "Alexander Zverev", "3782" to "Carlos Alcaraz") }
        whoIn(feed(), League.MENS_TENNIS)
        now += 25 * 3600_000L
        // Nobody plays either.
        answer = { noRanking }
        assertEquals(listOf("Alexander Zverev", "Carlos Alcaraz") to false, whoIn(feed(), League.MENS_TENNIS).last())
        now += 25 * 3600_000L
        answer = { url -> if ("rankings" in url) noRanking else tournament(entrant("3782", "Carlos Alcaraz", 1) to entrant("9", "Some One")) }
        assertEquals(listOf("Carlos Alcaraz", "Some One", "Alexander Zverev") to false, whoIn(feed(), League.MENS_TENNIS).last())
        now += 25 * 3600_000L
        answer = { url -> if ("rankings" in url) noRanking else throw IOException("no network") }
        assertEquals(listOf(listOf("Carlos Alcaraz", "Some One", "Alexander Zverev") to true), whoIn(feed(), League.MENS_TENNIS))
        answer = { ranking("3782" to "Carlos Alcaraz") }
        assertEquals(listOf("Carlos Alcaraz") to false, whoIn(feed(), League.MENS_TENNIS).last())
    }

    @Test
    fun anEmptyListKeptByAnEarlierVersionIsNotBelieved() {
        val cache = JsonCache(dir) { now }
        for (key in listOf("atp", "nba")) cache.write("2/teams/$key", org.json.JSONObject().put("list", org.json.JSONArray()), 7 * 24 * 3600_000L)
        answer = { url -> if ("rankings" in url) ranking("3782" to "Carlos Alcaraz") else """{"sports":[{"leagues":[{"teams":[{"team":{"id":"13","displayName":"Los Angeles Lakers"}}]}]}]}""" }
        assertEquals(listOf(listOf("Carlos Alcaraz") to false), whoIn(feed(), League.MENS_TENNIS))
        assertEquals(listOf(listOf("Los Angeles Lakers") to false), whoIn(feed(), League.NBA))
    }

    @Test
    fun anyPlayerIsFoundByName() {
        answer = { """{"items":[{"id":"11685","displayName":"Jacob Fearnley","shortName":"J. Fearnley","league":"atp"}]}""" }
        val feed = feed()
        val got = ArrayList<List<Team>?>()
        feed.search(League.MENS_TENNIS, "fearn") { got += it }
        assertEquals(0, got.size)
        settle()
        assertEquals(listOf(listOf(Team("atp:11685", "Jacob Fearnley", "J. Fearnley"))), got)
        // Nobody of that name is an answer too; no answer is another thing.
        answer = { """{"count":0,"items":[]}""" }
        feed.search(League.MENS_TENNIS, "zzzz") { got += it }
        settle()
        assertEquals(emptyList<Team>(), got.last())
        answer = { throw IOException("no network") }
        feed.search(League.MENS_TENNIS, "fearn") { got += it }
        settle()
        assertEquals(3, got.size)
        assertNull(got.last())
        // Other words were typed meanwhile, or the window closed.
        answer = { """{"items":[]}""" }
        feed.search(League.MENS_TENNIS, "fe") { got += it }.cancel()
        settle()
        val late = feed.search(League.MENS_TENNIS, "fe") { got += it }
        background.removeFirst().let { late.cancel(); it.run() }
        settle()
        assertEquals(3, got.size)
    }
}
