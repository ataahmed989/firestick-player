package app.fireplayer.vod

import app.fireplayer.history.LibraryContinue
import app.fireplayer.vod.data.Callouts
import app.fireplayer.vod.data.CinemetaDetails
import app.fireplayer.vod.data.Dates
import app.fireplayer.vod.data.DetailsMerge
import app.fireplayer.vod.data.EpisodeMarks
import app.fireplayer.vod.data.MemoryLibraryStore
import app.fireplayer.vod.data.VodLibrary
import app.fireplayer.vod.play.PlayRules
import app.fireplayer.vod.play.PlayerMeta
import app.fireplayer.vod.ui.TitleRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.Executor

/**
 * What comes out on a day plays all that day, by the TV's clock. Cinemeta lists an episode at the evening hour its
 * channel is known for ("2026-12-26T04:00Z": 11 PM in New York on December 25), though it may have come out at 3 AM:
 * waiting for that hour kept Play and Sources away from episodes that were out already.
 */
class AirDayTest {

    @get:Rule
    val tv = TvZone()

    /** A wall-clock time in [zone], as epoch ms. */
    private fun at(text: String, zone: String = TvZone.NEW_YORK): Long =
        LocalDateTime.parse(text).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()

    private fun utc(text: String): Long = Instant.parse(text).toEpochMilli()

    /** A new show as Cinemeta listed one on its first day: two episodes at 11 PM New York time, the third nine days on. */
    private val meta = """{"meta":{"id":"tt0000200","type":"series","name":"New Show","runtime":"58 min","status":"Upcoming","videos":[
        {"id":"tt0000200:1:1","season":1,"episode":1,"name":"One","released":"2026-12-26T04:00:00.000Z"},
        {"id":"tt0000200:1:2","season":1,"episode":2,"name":"Two","released":"2026-12-26T04:00:00.000Z"},
        {"id":"tt0000200:1:3","season":1,"episode":3,"name":"Three","released":"2027-01-04T04:00:00.000Z"},
        {"id":"tt0000200:1:4","season":1,"episode":4,"name":"TBA"}]}}"""

    private val show = Title("tt0000200", Kind.SERIES, "New Show")
    private val details: TitleDetails =
        DetailsMerge.compose(show, CinemetaDetails.parse(meta, Kind.SERIES), null, null, null)
    private val e1 = details.episodes[0]
    private val e2 = details.episodes[1]
    private val e3 = details.episodes[2]
    private val undated = details.episodes[3]

    private val noon = at("2026-12-25T12:53:00")

    // ---- The rule ----

    @Test
    fun anEpisodeIsOutFromTheStartOfItsDayNotItsListedHour() {
        assertEquals(Day(2026, 12, 25), e1.day)
        assertFalse(e1.aired(at("2026-12-24T23:59:59")))
        assertTrue(e1.aired(at("2026-12-25T00:00:00")))
        // 3 AM, when it really came out; the afternoon; the listed hour; and ever after.
        for (t in listOf("2026-12-25T03:00:00", "2026-12-25T12:53:00", "2026-12-25T22:59:59", "2026-12-25T23:00:00", "2026-12-26T00:00:00", "2031-01-01T00:00:00")) {
            assertTrue(t, e1.aired(at(t)))
        }
        // Another day's isn't, nor one with no date.
        assertFalse(e3.aired(noon))
        assertFalse(e3.aired(at("2027-01-02T23:59:59")))
        assertTrue(e3.aired(at("2027-01-03T00:00:00")))
        assertFalse(undated.aired(noon))
    }

    @Test
    fun theDayIsTheOneOnTheTvsOwnClock() {
        // The page says "Airs Dec 25": out once it's December 25 where the TV is, wherever that is.
        val places = listOf("Pacific/Kiritimati", "Asia/Tokyo", "Asia/Riyadh", "Europe/London", "America/Sao_Paulo", TvZone.NEW_YORK, "America/Los_Angeles", "Pacific/Honolulu", "Pacific/Pago_Pago")
        for (z in places) {
            tv.moveTo(z)
            val midnight = LocalDate.of(2026, 12, 25).atStartOfDay(ZoneId.of(z)).toInstant().toEpochMilli()
            assertFalse(z, e1.aired(midnight - 1))
            assertTrue(z, e1.aired(midnight))
        }
    }

    @Test
    fun aListedTimeThatPassedIsOutThoughTheTvsDayIsBehind() {
        // A film of December 25 (midnight UTC) is out in New York from 7 PM on the 24th, as before.
        val film = film("2026-12-25T00:00:00.000Z")
        assertEquals(Day(2026, 12, 25), film.released)
        assertFalse(film.isOut(at("2026-12-24T18:59:59"), 2026))
        assertTrue(film.isOut(at("2026-12-24T19:00:00"), 2026))
        // An episode listed at 1 AM Pacific is out then in Honolulu, where it's still the day before.
        tv.moveTo("Pacific/Honolulu")
        val early = Episode("tt0000200:1:1", 1, 1, "One", released = utc("2026-12-25T09:00:00Z"), day = Day(2026, 12, 25))
        assertTrue(early.aired(at("2026-12-24T23:30:00", "Pacific/Honolulu")))
    }

    @Test
    fun aFilmIsOutAllOfItsDayWhateverTheHour() {
        val late = film("2026-12-25T21:00:00.000Z")
        assertFalse(late.isOut(at("2026-12-24T23:59:59"), 2026))
        assertTrue(late.isOut(at("2026-12-25T00:00:00"), 2026))
        assertTrue(late.isOut(noon, 2026))
        assertFalse(film("2026-12-26T21:00:00.000Z").isOut(noon, 2026))
        // East of Greenwich: from the day's start there, not from midnight UTC.
        tv.moveTo("Asia/Riyadh")
        val midnightUtc = film("2026-12-25T00:00:00.000Z")
        assertFalse(midnightUtc.isOut(at("2026-12-24T23:59:59", "Asia/Riyadh"), 2026))
        assertTrue(midnightUtc.isOut(at("2026-12-25T00:00:00", "Asia/Riyadh"), 2026))
        // No date at all: by its year, as before.
        val undatedFilm = TitleDetails(Title("tt1", Kind.MOVIE, "Film", year = "2027"))
        assertFalse(undatedFilm.isOut(noon, 2026))
        assertTrue(undatedFilm.isOut(noon, 2027))
    }

    @Test
    fun aDayKeepsItsStartWhenTheClocksChange() {
        val spring = Day(2027, 3, 14)
        val autumn = Day(2026, 11, 1)
        val zone = TimeZone.getTimeZone(TvZone.NEW_YORK)
        assertEquals(at("2027-03-14T00:00:00"), Dates.startOf(spring, zone))
        assertEquals(at("2026-11-01T00:00:00"), Dates.startOf(autumn, zone))
        // Midnight itself is skipped in Santiago on 2026-09-06: the day starts at 1 AM.
        val santiago = ZoneId.of("America/Santiago")
        assertEquals(
            LocalDate.of(2026, 9, 6).atStartOfDay(santiago).toInstant().toEpochMilli(),
            Dates.startOf(Day(2026, 9, 6), TimeZone.getTimeZone("America/Santiago")),
        )
        // Listed at 8 PM Pacific on the 25-hour day.
        val e = Episode("tt0000200:1:1", 1, 1, "One", released = utc("2026-11-02T04:00:00Z"), day = autumn)
        assertFalse(e.aired(at("2026-10-31T23:59:59")))
        assertTrue(e.aired(at("2026-11-01T00:00:00")))
    }

    @Test
    fun withoutADayOnlyTheListedTimeCounts() {
        val e = Episode("tt0000200:1:1", 1, 1, "One", released = e1.released)
        assertFalse(e.aired(noon))
        assertTrue(e.aired(e1.released!!))
        assertFalse(Episode("tt0000200:1:1", 1, 1, "One", day = Day(2026, 12, 25)).aired(noon))
    }

    // ---- The title page ----

    @Test
    fun aNewShowOffersPlayAndItsEpisodesOnTheDay() {
        val target = playTarget(details.episodes, null, noon)
        assertEquals(e1, target?.episode)
        val play = TitleRules.showPlay(details, target, 2026)
        assertEquals("Play S1 E1", play.label)
        assertTrue(play.enabled)
        // Its card: playable, new, with its day and length in place of "Airs Dec 25".
        val card = TitleRules.episodeCard(show, e1, watched = false, position = null, now = noon, thisYear = 2026)
        assertTrue(card.playable)
        assertNotNull(card.badge)
        assertEquals("58m · Dec 25, 2026", card.caption)
        val third = TitleRules.episodeCard(show, e3, watched = false, position = null, now = noon, thisYear = 2026)
        assertFalse(third.playable)
        assertNull(third.badge)
        assertEquals("Airs Jan 3, 2027", third.caption)
        // The evening before, it says when.
        val before = at("2026-12-24T23:00:00")
        assertNull(playTarget(details.episodes, null, before))
        assertEquals("Coming Dec 25", TitleRules.showPlay(details, null, 2026).label)
        assertFalse(TitleRules.episodeCard(show, e1, watched = false, position = null, now = before, thisYear = 2026).playable)
    }

    @Test
    fun aFilmOffersPlayOnItsDay() {
        val film = film("2026-12-25T21:00:00.000Z")
        assertEquals("Play", TitleRules.filmPlay(film, null, noon, 2026).label)
        val before = TitleRules.filmPlay(film, null, at("2026-12-24T12:00:00"), 2026)
        assertEquals("Coming Dec 25", before.label)
        assertFalse(before.enabled)
    }

    @Test
    fun theNewChipLastsAWeekFromTheListedTime() {
        assertTrue(e1.isNew(at("2026-12-25T00:00:00")))
        assertTrue(e1.isNew(at("2027-01-01T22:59:59")))
        assertFalse(e1.isNew(at("2027-01-01T23:00:00")))
        assertFalse(e1.isNew(at("2026-12-24T23:59:59")))
    }

    @Test
    fun aShowCaughtUpOnHasNewEpisodesOnTheDayAndIsUpToDateAfterThem() {
        fun finished(e: Episode, at: Long) = LastPlayed(e.ref, Position(57 * 60_000L, 58 * 60_000L, at))
        // Both seen on the 25th: up to date, the third one named; on its day it's the one to play, and new.
        val seen = { e: Episode -> e == e1 || e == e2 }
        val caughtUp = playTarget(details.episodes, finished(e2, at("2026-12-25T16:00:00")), at("2027-01-02T12:00:00"), seen)!!
        assertEquals(PlayAction.WATCH_AGAIN, caughtUp.action)
        assertEquals(e3, caughtUp.upcoming)
        val onTheDay = playTarget(details.episodes, finished(e2, at("2026-12-25T16:00:00")), at("2027-01-03T12:00:00"), seen)!!
        assertEquals(e3, onTheDay.episode)
        assertTrue(onTheDay.newEpisodes)
        // The first one finished on the day: the second is simply next, not new since.
        val second = playTarget(details.episodes, finished(e1, at("2026-12-25T15:00:00")), at("2026-12-25T15:05:00")) { it == e1 }!!
        assertEquals(e2, second.episode)
        assertFalse(second.newEpisodes)
        // Watched all, once today's are.
        assertTrue(TitleRules.allWatched(details.episodes, noon, seen))
        assertFalse(TitleRules.allWatched(details.episodes, noon) { it == e1 })
        assertEquals(Callout.WatchedAll, Callouts.choose(details, false, seen, null, noon))
        assertEquals(listOf(e1, e2), EpisodeMarks.upTo(details.episodes, e2, noon))
    }

    // ---- The library: marks, Continue Watching, Next Episodes ----

    private var now = 0L
    private val library = VodLibrary(MemoryLibraryStore(), { now }, Executor { it.run() }, { if (it.id == show.id) details.episodes else null }) { }

    private fun finish(e: Episode, time: String) {
        now = at(time)
        library.recordProgress(show, e.ref, 57 * 60_000L, 58 * 60_000L)
    }

    @Test
    fun continueWatchingGoesOnToTheSecondEpisodeOfTheDay() {
        finish(e1, "2026-12-25T14:00:00")
        now = at("2026-12-25T14:01:00")
        // With Next Episodes on or off: it was out when the first one ended, so it isn't a new one since.
        for (withNew in listOf(false, true)) {
            val entry = library.continueEntries(Kind.SERIES, withNew).single()
            assertEquals(e2.ref, entry.episode)
            assertEquals(at("2026-12-25T14:00:00"), entry.at)
        }
        assertTrue(library.nextEpisodes().isEmpty())
        assertEquals(e2.ref, library.upNext(show))
        // Past the listed hour, and the day after: still so.
        now = at("2026-12-26T09:00:00")
        assertEquals(e2.ref, library.continueEntries(Kind.SERIES, withNew = false).single().episode)
        assertTrue(library.nextEpisodes().isEmpty())
        // The second one finished too: done until the third one's day, then a new episode.
        finish(e2, "2026-12-26T10:00:00")
        now = at("2027-01-02T23:59:59")
        assertTrue(library.continueEntries(Kind.SERIES, withNew = true).isEmpty())
        assertTrue(library.nextEpisodes().isEmpty())
        now = at("2027-01-03T00:00:00")
        assertEquals(listOf(show to e3), library.nextEpisodes())
        assertTrue(library.continueEntries(Kind.SERIES, withNew = false).isEmpty())
    }

    @Test
    fun aNewEpisodeInContinueWatchingIsPlacedByWhenItCameOutNeverInTheFuture() {
        val film = Title("tt0000300", Kind.MOVIE, "Film")
        val other = Title("tt0000301", Kind.MOVIE, "Other film")
        finish(e1, "2026-12-26T09:00:00")
        finish(e2, "2026-12-26T10:00:00")
        now = at("2027-01-02T20:00:00")
        library.recordProgress(film, null, 40 * 60_000L, 100 * 60_000L)
        now = at("2027-01-03T10:00:00")
        library.recordProgress(other, null, 40 * 60_000L, 100 * 60_000L)
        // On its day, before the listed hour: from the day's start, under what was played since, over what was before.
        now = at("2027-01-03T12:00:00")
        val day = library.continueEntries(null, withNew = true)
        assertEquals(listOf(other.id, show.id, film.id), day.map { it.title.id })
        assertEquals(at("2027-01-03T00:00:00"), day[1].at)
        assertEquals(e3.ref, day[1].episode)
        // The same whenever it's asked that day.
        now = at("2027-01-03T18:00:00")
        assertEquals(day, library.continueEntries(null, withNew = true))
        // Once the listed time has come: by that, as before.
        now = at("2027-01-04T08:00:00")
        val after = library.continueEntries(null, withNew = true)
        assertEquals(listOf(show.id, other.id, film.id), after.map { it.title.id })
        assertEquals(e3.released, after[0].at)
    }

    @Test
    fun markWatchedOnTheShowTakesInTheEpisodesOfTheDay() {
        now = noon
        library.setWatched(show, true)
        assertTrue(library.isEpisodeWatched(e1))
        assertTrue(library.isEpisodeWatched(e2))
        assertFalse(library.isEpisodeWatched(e3))
        assertFalse(library.isEpisodeWatched(undated))
        // Marked the evening before: not the ones to come.
        now = at("2026-12-24T22:00:00")
        val eve = VodLibrary(MemoryLibraryStore(), { now }, Executor { it.run() }) { }
        eve.setWatched(show, true)
        now = noon
        assertFalse(eve.isEpisodeWatched(e1))
    }

    // ---- Glass Home and the player ----

    @Test
    fun glassHomesEpisodesAndThePlayersGuideHaveThem() {
        assertEquals(listOf("1:1", "1:2"), LibraryContinue.episodeRows(details.episodes, null, noon) { 0 }.map { it.episodeId })
        assertEquals(listOf(1, 2), PlayerMeta.guide(details, noon)!!.episodes.map { it.number })
        assertNull(PlayerMeta.guide(details, at("2026-12-24T23:59:59")))
    }

    @Test
    fun thePlayersNextEpisodeIsTheDaysAndKnownToBeOutByItsDayAlone() {
        assertEquals(e2, PlayRules.nextEpisode(details.episodes, EpisodeRef(1, 1), noon))
        assertNull(PlayRules.nextEpisode(details.episodes, EpisodeRef(1, 2), noon))
        // Its listed hour still to come, there may be nothing of it to play yet; after it, as any other.
        assertTrue(PlayRules.outByDayOnly(details.episodes, EpisodeRef(1, 2), noon))
        assertFalse(PlayRules.outByDayOnly(details.episodes, EpisodeRef(1, 2), e2.released!!))
        // Not out at all, no date, or not listed.
        assertFalse(PlayRules.outByDayOnly(details.episodes, EpisodeRef(1, 3), noon))
        assertFalse(PlayRules.outByDayOnly(details.episodes, EpisodeRef(1, 4), noon))
        assertFalse(PlayRules.outByDayOnly(details.episodes, EpisodeRef(7, 1), noon))
        assertFalse(PlayRules.outByDayOnly(emptyList(), EpisodeRef(1, 2), noon))
    }

    private fun film(released: String): TitleDetails {
        val text = """{"meta":{"id":"tt0000300","type":"movie","name":"Film","released":"$released"}}"""
        return DetailsMerge.compose(Title("tt0000300", Kind.MOVIE, "Film"), CinemetaDetails.parse(text, Kind.MOVIE), null, null, null)
    }
}
