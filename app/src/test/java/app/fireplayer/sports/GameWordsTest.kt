package app.fireplayer.sports

import app.fireplayer.vod.data.Dates
import org.junit.Assert.assertEquals
import org.junit.Test

/** What's said of a game's time and state, by the viewer's clock. */
class GameWordsTest {

    private val words = GameWords(hour24 = false, zone = Boards.NEW_YORK)
    private fun at(text: String) = Dates.parse(text)!!
    /** Thursday, December 31, 6:00 PM in New York. */
    private val now = at("2026-12-31T23:00Z")

    private fun game(start: String, state: Game.State = Game.State.SOON, detail: String = "", mark: Game.Mark = Game.Mark.NONE, timed: Boolean = true, league: League = League.NBA) =
        Game("g", league, at(start), state, Side("5", "Cleveland Cavaliers", "Cavaliers"), Side("13", "Los Angeles Lakers", "Lakers"), timed, mark, detail)

    @Test
    fun whenAGameStarts() {
        assertEquals("Today 7:30 PM", words.state(game("2027-01-01T00:30Z"), now))
        // Past midnight by the feed's clock is still this evening here; past ours it's tomorrow.
        assertEquals("Today 10:30 PM", words.state(game("2027-01-01T03:30Z"), now))
        assertEquals("Tomorrow 12:05 AM", words.state(game("2027-01-01T05:05Z"), now))
        assertEquals("Sat 3:00 PM", words.state(game("2027-01-02T20:00Z"), now))
        assertEquals("Wed 7:00 PM", words.state(game("2027-01-07T00:00Z"), now))
        assertEquals("Jan 7, 7:00 PM", words.state(game("2027-01-08T00:00Z"), now))
        assertEquals("Sep 9, 2027, 8:20 PM", words.state(game("2027-09-10T00:20Z"), now))
        assertEquals("Today 19:30", GameWords(true, Boards.NEW_YORK).state(game("2027-01-01T00:30Z"), now))
        assertEquals("Tomorrow 12:30 AM", GameWords(false, java.util.TimeZone.getTimeZone("Europe/London")).state(game("2027-01-01T00:30Z"), now))
    }

    @Test
    fun noTimeIsMadeUp() {
        assertEquals("Sat, time to be set", words.state(game("2027-01-02T20:00Z", timed = false), now))
        assertEquals("Time to be set", words.state(game("2027-01-02T20:00Z", timed = false, league = League.MENS_TENNIS), now))
        assertEquals("Delayed \u00B7 Today 7:30 PM", words.state(game("2027-01-01T00:30Z", mark = Game.Mark.DELAYED), now))
    }

    @Test
    fun onNow() {
        val g = game("2026-12-31T22:00Z", Game.State.LIVE, "Q3 4:12")
        assertEquals("Q3 4:12", words.state(g, now))
        assertEquals("Delayed \u00B7 Q3 4:12", words.state(g.copy(mark = Game.Mark.DELAYED), now))
        assertEquals("Q3 4:12 \u00B7 as of 5:41 PM", words.state(g, now, asOf = at("2026-12-31T22:41Z")))
        assertEquals("Q3 4:12", words.state(g, now, asOf = 0))
    }

    @Test
    fun over() {
        assertEquals("Final/OT", words.state(game("2026-12-31T18:00Z", Game.State.OVER, "Final/OT"), now))
        assertEquals("Final \u00B7 Yesterday", words.state(game("2026-12-31T00:00Z", Game.State.OVER), now))
        assertEquals("Final \u00B7 Mon", words.state(game("2026-12-29T00:00Z", Game.State.OVER), now))
        assertEquals("Final \u00B7 Dec 20", words.state(game("2026-12-20T18:00Z", Game.State.OVER), now))
        assertEquals("Final \u00B7 Mar 1, 2026", words.state(game("2026-03-01T18:00Z", Game.State.OVER), now))
        assertEquals("Postponed", words.state(game("2026-12-31T18:00Z", Game.State.OVER, "Postponed", Game.Mark.POSTPONED), now))
        assertEquals("Walkover \u00B7 Yesterday", words.state(game("2026-12-30T18:00Z", Game.State.OVER, "Walkover", Game.Mark.WALKOVER), now))
    }

    /** Its day and its hour apart, and under it the day of one that's over or put off. */
    @Test
    fun onItsCard() {
        fun said(g: Game, asOf: Long? = null) = words.card(g, now, asOf).run { listOf(top, time, foot) }
        assertEquals(listOf("Today", "7:30 PM", ""), said(game("2027-01-01T00:30Z")))
        assertEquals(listOf("Jan 7", "7:00 PM", ""), said(game("2027-01-08T00:00Z")))
        assertEquals(listOf("Sat, time to be set", "", ""), said(game("2027-01-02T20:00Z", timed = false)))
        assertEquals(listOf("Time to be set", "", ""), said(game("2027-01-02T20:00Z", timed = false, league = League.MENS_TENNIS)))
        assertEquals(listOf("Delayed", "", "Today 7:30 PM"), said(game("2027-01-01T00:30Z", mark = Game.Mark.DELAYED)))
        assertEquals(listOf("Q3 4:12", "", ""), said(game("2026-12-31T22:00Z", Game.State.LIVE, "Q3 4:12")))
        assertEquals(listOf("Q3 4:12 \u00B7 as of 5:41 PM", "", ""), said(game("2026-12-31T22:00Z", Game.State.LIVE, "Q3 4:12"), asOf = at("2026-12-31T22:41Z")))
        assertEquals(listOf("Final/OT", "", "Today"), said(game("2026-12-31T18:00Z", Game.State.OVER, "Final/OT")))
        assertEquals(listOf("Final", "", "Yesterday"), said(game("2026-12-31T00:00Z", Game.State.OVER)))
        assertEquals(listOf("Postponed", "", "Today"), said(game("2026-12-31T18:00Z", Game.State.OVER, "Postponed", Game.Mark.POSTPONED)))
    }

    @Test
    fun whatItsCardSaysItIsPartOf() {
        val final = game("2027-01-01T00:30Z").copy(note = "Conference Final")
        assertEquals(listOf("NBA \u00B7 Conference Final", "Conference Final", "NBA"), GameWords.about(final, mixed = true))
        assertEquals(listOf("Conference Final"), GameWords.about(final, mixed = false))
        // Its competition isn't said twice.
        val cup = final.copy(note = "NBA Cup")
        assertEquals(listOf("NBA Cup", "NBA"), GameWords.about(cup, mixed = true))
        assertEquals(listOf("NBA Cup"), GameWords.about(cup, mixed = false))
        assertEquals(listOf("NBA \u00B7 WNBA Night", "WNBA Night", "NBA"), GameWords.about(final.copy(note = "WNBA Night"), mixed = true))
        assertEquals(listOf("NBA"), GameWords.about(cup.copy(note = ""), mixed = true))
        assertEquals(emptyList<String>(), GameWords.about(cup.copy(note = ""), mixed = false))
    }

    @Test
    fun whoPlays() {
        assertEquals("Cavaliers vs Lakers \u00B7 7:30 PM", words.list(game("2027-01-01T00:30Z")))
        assertEquals("Lakers vs Cavaliers", words.list(game("2027-01-01T00:30Z", timed = false, league = League.PREMIER_LEAGUE)))
        assertEquals("NBA \u00B7 NBA Cup", GameWords.of(game("2027-01-01T00:30Z").copy(note = "NBA Cup")))
        assertEquals("NFL \u00B7 Week 18", GameWords.of(game("2027-01-01T00:30Z", league = League.NFL).copy(week = 18)))
        assertEquals("FA Cup", GameWords.of(game("2027-01-01T00:30Z", league = League.PREMIER_LEAGUE).copy(cup = "FA Cup")))
        assertEquals("4 Duke", GameWords.side(Side("150", "Duke Blue Devils", "Duke", rank = 4)))
    }

    @Test
    fun whoIsAtHome() {
        val g = game("2027-01-01T00:30Z")
        assertEquals("Cavaliers at Lakers" to "@", GameWords.title(g) to GameWords.between(g))
        // Nobody is on neutral ground, and soccer names the home side first anyway.
        assertEquals("Cavaliers vs Lakers" to "vs", g.copy(neutral = true).let { GameWords.title(it) to GameWords.between(it) })
        assertEquals("Lakers vs Cavaliers" to "vs", g.copy(league = League.PREMIER_LEAGUE).let { GameWords.title(it) to GameWords.between(it) })
        assertEquals("Cavaliers vs Lakers" to "vs", g.copy(league = League.MENS_TENNIS).let { GameWords.title(it) to GameWords.between(it) })
    }
}
