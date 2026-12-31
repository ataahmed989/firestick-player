package app.fireplayer.sports

import app.fireplayer.vod.data.Dates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Which schedule pages are asked for, over midnight, time zones, breaks and weeks, and how long they stay good. */
class BoardsTest {

    private val ny = Boards.NEW_YORK
    private fun at(text: String) = Dates.parse(text)!!

    private fun game(id: String, start: String, state: Game.State = Game.State.SOON, league: League = League.NBA, mark: Game.Mark = Game.Mark.NONE) =
        Game(id, league, at(start), state, Side("1", "A"), Side("2", "B"), mark = mark)

    private fun board(day: String, days: List<String> = emptyList(), vararg games: Game) = Espn.Board(games.toList(), day, days)
    private fun read(page: Page, board: Espn.Board, at: Long = 0) = page.key to Read(page, at, board)
    private fun List<Page>.days() = map { it.key }

    @Test
    fun theDaysShownByTheViewersClock() {
        assertEquals(listOf("20261231", "20270101", "20270102"), Boards.shownDays(at("2026-12-31T17:00Z"), ny))
        // 1:30 in the morning: last night's late games are still on.
        assertEquals(listOf("20261231", "20270101", "20270102", "20270103"), Boards.shownDays(at("2027-01-01T06:30Z"), ny))
        // London's days begin on New York's evening before.
        assertEquals(listOf("20261230", "20261231", "20270101", "20270102"), Boards.shownDays(at("2026-12-31T12:00Z"), TimeZone.getTimeZone("Europe/London")))
        // The clocks change on March 14: still three days.
        assertEquals(listOf("20270313", "20270314", "20270315"), Boards.shownDays(at("2027-03-13T18:00Z"), ny))
    }

    @Test
    fun aLeagueWithGamesEveryDay() {
        val now = at("2026-12-31T17:00Z")
        assertEquals(listOf("now"), Boards.pages(League.NBA, emptyMap(), now, ny).days())
        val days = listOf("20261230", "20261231", "20270102", "20270103", "20270104")
        val games = Array(5) { game("g$it", "2027-01-01T01:00Z") }
        val first = read(Page(), board("20261231", days, *games))
        // January 1 has none, so it isn't asked for.
        assertEquals(listOf("now", "20270102"), Boards.pages(League.NBA, mapOf(first), now, ny).days())
        // Enough to come: nothing more.
        assertEquals(listOf("now", "20270102"), Boards.pages(League.NBA, mapOf(first, read(Page("20270102"), board("", days))), now, ny).days())
    }

    @Test
    fun theFeedStillOnYesterdayAtThreeInTheMorning() {
        val now = at("2026-12-31T08:00Z")
        val over = game("a", "2026-12-31T00:00Z", Game.State.OVER)
        val first = read(Page(), board("20261230", listOf("20261230", "20261231", "20270101", "20270102"), over))
        assertEquals(listOf("now", "20261231", "20270101", "20270102"), Boards.pages(League.NBA, mapOf(first), now, ny).days())
    }

    @Test
    fun aWeekBetweenRoundsShowsAllOfTheNext() {
        val now = at("2027-01-05T17:00Z")
        val days = listOf("20270102", "20270103", "20270109", "20270110", "20270111", "20270116")
        val first = read(Page(), board("20270109", days, *Array(6) { game("g$it", "2027-01-09T15:00Z", league = League.PREMIER_LEAGUE) }))
        assertEquals(listOf("now", "20270110", "20270111"), Boards.pages(League.PREMIER_LEAGUE, mapOf(first), now, ny).days())
        // One postponed game tonight isn't enough: the weekend is asked for too.
        val one = read(Page(), board("20270105", listOf("20270105") + days, game("x", "2027-01-05T20:00Z", league = League.PREMIER_LEAGUE)))
        assertEquals(listOf("now", "20270109", "20270110", "20270111"), Boards.pages(League.PREMIER_LEAGUE, mapOf(one), now, ny).days())
    }

    @Test
    fun aCompetitionThatDoesntListItsDays() {
        val now = at("2027-01-18T17:00Z")
        // Its next matches are tomorrow: today isn't asked for, the day after is, then those that follow.
        val first = read(Page(), board("20270119", emptyList(), *Array(8) { game("g$it", "2027-01-19T20:00Z", league = League.CHAMPIONS_LEAGUE) }))
        assertEquals(listOf("now", "20270120"), Boards.pages(League.CHAMPIONS_LEAGUE, mapOf(first), now, ny).days())
        // Two weeks off: the round's days.
        val far = at("2027-01-05T17:00Z")
        assertEquals(listOf("now", "20270120", "20270121", "20270122"), Boards.pages(League.CHAMPIONS_LEAGUE, mapOf(first), far, ny).days())
        // The season's over: its last day long past, only the days shown are looked at.
        val done = read(Page(), board("20261117", emptyList(), game("z", "2026-11-17T20:00Z", Game.State.OVER, League.CONCACAF)))
        val asked = Boards.pages(League.CONCACAF, mapOf(done), far, ny)
        assertEquals(listOf("now", "20270105", "20270106", "20270107"), asked.days())
        val all = asked.drop(1).map { read(it, board("")) }.toMap() + done
        assertEquals(asked, Boards.pages(League.CONCACAF, all, far, ny))
    }

    @Test
    fun footballByTheWeek() {
        val weeks = listOf(
            Espn.Week(2, 17, at("2026-12-30T08:00Z"), at("2027-01-06T07:59Z")), Espn.Week(2, 18, at("2027-01-06T08:00Z"), at("2027-01-13T07:59Z")),
            Espn.Week(3, 1, at("2027-01-13T08:00Z"), at("2027-01-20T07:59Z")), Espn.Week(4, 1, at("2027-02-16T08:00Z"), at("2027-08-01T06:59Z")),
        )
        fun now(week: Espn.Week, vararg g: Game) = mapOf(read(Page(), Espn.Board(g.toList(), week = week, weeks = weeks)))
        val on = game("a", "2027-01-04T18:00Z", league = League.NFL)
        val over = game("b", "2027-01-03T18:00Z", Game.State.OVER, League.NFL)
        assertEquals(listOf("now"), Boards.pages(League.NFL, now(weeks[0], on, over), at("2027-01-04T12:00Z"), ny).days())
        assertEquals(listOf("now", "w2.18"), Boards.pages(League.NFL, now(weeks[0], over), at("2027-01-05T12:00Z"), ny).days())
        // The playoffs follow the last week of the season; after them there's nothing near.
        assertEquals(listOf("now", "w3.1"), Boards.pages(League.NFL, now(weeks[1], over), at("2027-01-12T12:00Z"), ny).days())
        assertEquals(listOf("now"), Boards.pages(League.NFL, now(weeks[2], over), at("2027-01-19T12:00Z"), ny).days())
    }

    @Test
    fun tennisLooksAheadOnlyWhenLittleIsLeft() {
        val now = at("2026-12-31T17:00Z")
        val asked = Boards.pages(League.MENS_TENNIS, emptyMap(), now, ny)
        assertEquals(listOf("20261231"), asked.days())
        val many = mapOf(read(asked[0], board("", emptyList(), *Array(4) { game("m$it", "2027-01-01T03:00Z", league = League.MENS_TENNIS) })))
        assertEquals(listOf("20261231"), Boards.pages(League.MENS_TENNIS, many, now, ny).days())
        val none = mapOf(read(asked[0], board("")))
        assertEquals(listOf("20261231", "20270102"), Boards.pages(League.MENS_TENNIS, none, now, ny).days())
        assertEquals(listOf("20261231", "20270102", "20270105"), Boards.pages(League.MENS_TENNIS, none + read(Page("20270102"), board("")), now, ny).days())
    }

    @Test
    fun howLongAPageStaysGood() {
        val now = at("2026-12-31T17:00Z")
        fun fresh(page: Page, vararg g: Game, readAt: Long = now) = Boards.freshFor(Read(page, readAt, board("", emptyList(), *g)), now)
        val today = Page("20261231")
        assertEquals(Boards.LIVE, fresh(today, game("a", "2026-12-31T16:00Z", Game.State.LIVE)))
        // Due, and not started yet: asked every minute, but not for ever.
        assertEquals(Boards.LIVE, fresh(today, game("a", "2026-12-31T16:50Z")))
        assertEquals(Boards.SOON, fresh(today, game("a", "2026-12-31T02:50Z")))
        // Until the next one starts.
        assertEquals(10 * 60_000L, fresh(today, game("a", "2026-12-31T17:10Z")))
        assertEquals(Boards.SOON, fresh(today, game("a", "2026-12-31T20:10Z")))
        assertEquals(Boards.LATER, fresh(Page("20270101"), game("a", "2027-01-01T20:10Z")))
        assertEquals(Boards.SOON, fresh(today, game("a", "2026-12-31T14:00Z", Game.State.OVER)))
        assertEquals(Boards.PAST, fresh(Page("20261230"), game("a", "2026-12-31T00:00Z", Game.State.OVER)))
    }

    @Test
    fun aGameMovedToAnotherDayIsShownOnce() {
        val before = Read(Page("20270102"), 100, board("", emptyList(), game("a", "2027-01-02T20:00Z"), game("b", "2027-01-02T21:00Z")))
        val after = Read(Page("20270103"), 200, board("", emptyList(), game("a", "2027-01-03T20:00Z")))
        for (order in listOf(listOf(before, after), listOf(after, before))) {
            val merged = Boards.merge(order).associateBy { it.id }
            assertEquals(2, merged.size)
            assertEquals(at("2027-01-03T20:00Z"), merged.getValue("a").start)
        }
    }

    @Test
    fun whatIsShownOverMidnight() {
        val evening = game("a", "2027-01-01T00:00Z", Game.State.OVER)
        assertTrue(Boards.Shown(at("2027-01-01T04:00Z"), ny).has(evening))
        // Just past midnight in New York it's still there; the next noon it isn't.
        assertTrue(Boards.Shown(at("2027-01-01T05:30Z"), ny).has(evening))
        assertFalse(Boards.Shown(at("2027-01-01T17:00Z"), ny).has(evening))
        assertTrue(Boards.Shown(at("2027-01-01T17:00Z"), ny).has(game("b", "2027-01-01T02:00Z", Game.State.LIVE)))
        assertFalse(Boards.Shown(at("2027-01-01T17:00Z"), ny).has(game("c", "2027-02-19T18:00Z")))
        assertTrue(Boards.Shown(at("2027-01-01T17:00Z"), ny).has(game("d", "2027-01-19T18:00Z")))
        // Put off from today to a day far ahead: over, and not today's any more.
        assertFalse(Boards.Shown(at("2027-01-01T17:00Z"), ny).has(game("e", "2027-03-01T18:00Z", Game.State.OVER, mark = Game.Mark.POSTPONED)))
    }

    @Test
    fun recentResultsAreOfTheLastGamesBeforeTheDaysShown() {
        val now = at("2026-12-31T17:00Z")
        val days = listOf("20261225", "20261228", "20261229", "20261231", "20270101")
        val nba = mapOf(read(Page(), board("20261231", days, game("a", "2027-01-01T01:00Z"))))
        assertEquals(listOf("20261228", "20261229"), Boards.before(League.NBA, nba, now, ny).days())
        assertEquals(listOf("20261225", "20261228", "20261229"), Boards.before(League.PREMIER_LEAGUE, nba, now, ny).days())
        // Not known yet, or never said.
        assertEquals(emptyList<Page>(), Boards.before(League.NBA, emptyMap(), now, ny))
        assertEquals(emptyList<Page>(), Boards.before(League.CHAMPIONS_LEAGUE, mapOf(read(Page(), board("20270119", emptyList(), game("c", "2027-01-19T20:00Z")))), now, ny))
        // Baseball: the days before, in its season only.
        val june = at("2027-06-10T17:00Z")
        assertEquals(listOf("20270609", "20270608"), Boards.before(League.MLB, mapOf(read(Page(), board("20270610", emptyList(), game("m", "2027-06-10T23:00Z", league = League.MLB)))), june, ny).days())
        assertEquals(emptyList<Page>(), Boards.before(League.MLB, mapOf(read(Page(), board("20270610"))), june, ny))
        // Tennis: the weeks before.
        assertEquals(listOf("20261224", "20261217", "20261210"), Boards.before(League.MENS_TENNIS, emptyMap(), now, ny).days())
        // Football: last week.
        val weeks = (15..18).map { Espn.Week(2, it, at("2026-12-0${it - 10}T08:00Z"), at("2026-12-0${it - 9}T08:00Z")) }
        val nfl = mapOf(read(Page(), Espn.Board(emptyList(), week = weeks[2], weeks = weeks)))
        assertEquals(listOf(weeks[1]), Boards.before(League.NFL, nfl, now, ny).map { it.week })
        assertEquals(emptyList<Page>(), Boards.before(League.NFL, mapOf(read(Page(), Espn.Board(emptyList(), week = weeks[0], weeks = weeks))), now, ny))
    }
}
