package app.fireplayer.playback

import app.fireplayer.playback.SpareRules.Inputs
import app.fireplayer.playback.SpareRules.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpareRulesTest {
    private val now = 1_000_000L
    /** Home in front, nothing playing or starting. */
    private val idle = Inputs(shellScreens = 1, filmScreens = 0, filmAskedAt = 0L, live = false, multiview = false, liveTab = false, tightUntil = 0L)

    @Test fun nothingGoingOnIsNoReason() {
        assertNull(SpareRules.busyReason(idle, now))
    }

    @Test fun eachReasonAlone() {
        assertEquals("bench", SpareRules.busyReason(idle.copy(benchOff = true), now))
        assertEquals("film", SpareRules.busyReason(idle.copy(filmScreens = 1), now))
        assertEquals("film starting", SpareRules.busyReason(idle.copy(filmAskedAt = now - 1), now))
        assertEquals("live", SpareRules.busyReason(idle.copy(live = true), now))
        assertEquals("multiview", SpareRules.busyReason(idle.copy(multiview = true), now))
        assertEquals("live tab", SpareRules.busyReason(idle.copy(liveTab = true), now))
        assertEquals("away", SpareRules.busyReason(idle.copy(shellScreens = 0), now))
        assertEquals("low memory", SpareRules.busyReason(idle.copy(tightUntil = now + 1), now))
    }

    @Test fun reasonsInOrder() {
        val all = Inputs(shellScreens = 0, filmScreens = 1, filmAskedAt = now - 1, live = true, multiview = true, liveTab = true, tightUntil = now + 1, benchOff = true)
        assertEquals("bench", SpareRules.busyReason(all, now))
        val noBench = all.copy(benchOff = false)
        assertEquals("film", SpareRules.busyReason(noBench, now))
        val noFilm = noBench.copy(filmScreens = 0)
        assertEquals("film starting", SpareRules.busyReason(noFilm, now))
        val noStart = noFilm.copy(filmAskedAt = 0L)
        assertEquals("live", SpareRules.busyReason(noStart, now))
        val noLive = noStart.copy(live = false)
        assertEquals("multiview", SpareRules.busyReason(noLive, now))
        val noMultiview = noLive.copy(multiview = false)
        assertEquals("live tab", SpareRules.busyReason(noMultiview, now))
        val noTab = noMultiview.copy(liveTab = false)
        assertEquals("away", SpareRules.busyReason(noTab, now))
        val shown = noTab.copy(shellScreens = 1)
        assertEquals("low memory", SpareRules.busyReason(shown, now))
        assertNull(SpareRules.busyReason(shown.copy(tightUntil = 0L), now))
    }

    @Test fun busyThenSettlingThenSpareAtExactlyTheSettleTime() {
        val since = now
        assertEquals(State.SETTLING, SpareRules.next(State.BUSY, null, now, since, null))
        assertEquals(State.SETTLING, SpareRules.next(State.SETTLING, null, since + SpareRules.SETTLE_MS - 1, since, true))
        assertEquals(State.SPARE, SpareRules.next(State.SETTLING, null, since + SpareRules.SETTLE_MS, since, true))
        assertEquals(3_000L, SpareRules.SETTLE_MS)
    }

    @Test fun noRoomKeepsSettling() {
        val since = now
        assertEquals(State.SETTLING, SpareRules.next(State.SETTLING, null, since + 60_000L, since, false))
        // Memory and sound not read on this probe: still settling.
        assertEquals(State.SETTLING, SpareRules.next(State.SETTLING, null, since + 60_000L, since, null))
    }

    @Test fun spareWithoutRoomGoesBackToSettlingAndLetsGo() {
        val to = SpareRules.next(State.SPARE, null, now, 0L, false)
        assertEquals(State.SETTLING, to)
        assertTrue(SpareRules.releases(State.SPARE, to))
        // Room still there, or not read: spare stays.
        assertEquals(State.SPARE, SpareRules.next(State.SPARE, null, now, 0L, true))
        assertEquals(State.SPARE, SpareRules.next(State.SPARE, null, now, 0L, null))
        assertFalse(SpareRules.releases(State.SPARE, State.SPARE))
    }

    @Test fun anyReasonMakesSpareBusyAndLetsGo() {
        for (why in listOf("bench", "film", "film starting", "live", "multiview", "live tab", "away", "low memory")) {
            for (from in State.values()) {
                val to = SpareRules.next(from, why, now, 0L, true)
                assertEquals(State.BUSY, to)
                assertEquals(from == State.SPARE, SpareRules.releases(from, to))
            }
        }
        assertFalse(SpareRules.releases(State.SETTLING, State.SPARE))
        assertFalse(SpareRules.releases(State.BUSY, State.SETTLING))
    }

    @Test fun aFilmOverHomeIsAFilmUntilItStops() {
        // Back from a film: Home's screen starts before the player's stops.
        val back = idle.copy(shellScreens = 1, filmScreens = 1)
        assertEquals("film", SpareRules.busyReason(back, now))
        val stopped = back.copy(filmScreens = 0)
        assertNull(SpareRules.busyReason(stopped, now))
        assertEquals(State.SETTLING, SpareRules.next(State.BUSY, SpareRules.busyReason(stopped, now), now, now, null))
    }

    @Test fun aFilmAskedForCountsAsStartingForTenSecondsAtMost() {
        val asked = idle.copy(filmAskedAt = now)
        assertEquals("film starting", SpareRules.busyReason(asked, now))
        assertEquals("film starting", SpareRules.busyReason(asked, now + SpareRules.FILM_START_MAX_MS - 1))
        assertNull(SpareRules.busyReason(asked, now + SpareRules.FILM_START_MAX_MS))
    }

    @Test fun aMemoryWarningHoldsUntilItsTime() {
        val tight = idle.copy(tightUntil = now + SpareRules.TIGHT_MS)
        assertEquals("low memory", SpareRules.busyReason(tight, now))
        assertEquals("low memory", SpareRules.busyReason(tight, now + SpareRules.TIGHT_MS - 1))
        assertNull(SpareRules.busyReason(tight, now + SpareRules.TIGHT_MS))
    }

    @Test fun roomToStayIsExactlyOneTwentyEightMiBOverTheMark() {
        val mark = 144L shl 20
        assertTrue(SpareRules.roomFor(mark + (128L shl 20), mark, false, staying = true))
        assertFalse(SpareRules.roomFor(mark + (128L shl 20) - 1, mark, false, staying = true))
        assertFalse(SpareRules.roomFor(2L shl 30, mark, true))
        // Memory that couldn't be read (0) is no room.
        assertFalse(SpareRules.roomFor(0L, 0L, false))
    }

    @Test fun spareBeginsWithThirtyTwoMiBMoreThanItNeedsToStay() {
        val mark = 144L shl 20
        // To begin: 160 MiB over the mark.
        assertEquals(160L shl 20, SpareRules.START_ROOM)
        assertTrue(SpareRules.roomFor(mark + (160L shl 20), mark, false))
        assertFalse(SpareRules.roomFor(mark + (160L shl 20) - 1, mark, false))
        // Once spare, 128 MiB keeps it: the extras' own memory and a few MB of jitter don't end it.
        assertTrue(SpareRules.roomFor(mark + (130L shl 20), mark, false, staying = true))
        assertTrue(SpareRules.roomFor(mark + (128L shl 20), mark, false, staying = true))
        assertFalse(SpareRules.roomFor(mark + (128L shl 20) - 1, mark, false, staying = true))
        assertFalse(SpareRules.roomFor(2L shl 30, mark, true, staying = true))
        // The pictures' cache grown at the bar to begin still leaves room to stay.
        val room = SpareRules.START_ROOM
        val grown = SpareRules.imageBudget(mark + room, mark) - SpareRules.BASE_IMAGES
        assertTrue(SpareRules.roomFor(mark + room - grown, mark, false, staying = true))
    }

    @Test fun aSecondMemoryEndWithinFiveMinutesWaitsLonger() {
        assertEquals(SpareRules.RECHECK_MS, SpareRules.memoryWait(0L, now))
        assertEquals(SpareRules.TIGHT_MS, SpareRules.memoryWait(now - 1, now))
        assertEquals(SpareRules.TIGHT_MS, SpareRules.memoryWait(now - SpareRules.FLAP_MS + 1, now))
        assertEquals(SpareRules.RECHECK_MS, SpareRules.memoryWait(now - SpareRules.FLAP_MS, now))
    }

    @Test fun theBenchFlagIsAlwaysBusy() {
        assertEquals("bench", SpareRules.busyReason(idle.copy(benchOff = true), now))
        assertEquals(State.BUSY, SpareRules.next(State.SPARE, "bench", now, 0L, true))
    }

    @Test fun theLogLineSaysCountsOnly() {
        assertEquals("2 pages, 1 titles, 9 MiB pictures", SpareRules.letGoOf(listOf(2 to "pages", 1 to "titles", 0 to "glass"), 9L shl 20))
        assertEquals("", SpareRules.letGoOf(listOf(0 to "pages"), 1000L))
    }
}
