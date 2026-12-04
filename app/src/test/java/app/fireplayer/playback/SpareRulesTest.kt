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

    // ---- Work for a still screen (SpareRoom.whenStill) --------------------------------------------------------------

    @Test fun stillWorkWaitsForTheKeyThenForThePauseInFrames() {
        val key = now
        // Just after a key: until STILL_KEY_MS after it, whatever the frames.
        assertEquals(SpareRules.STILL_KEY_MS, SpareRules.stillWait(key, key, key, key))
        assertEquals(100L, SpareRules.stillWait(key + SpareRules.STILL_KEY_MS - 100, key, 0L, key))
        // Past that, the row still gliding (a frame just drawn): until no frame for STILL_FRAME_MS.
        val t = key + SpareRules.STILL_KEY_MS + 200
        assertEquals(SpareRules.STILL_FRAME_MS - 10, SpareRules.stillWait(t, key, t - 10, key))
        // No frame for that long: now.
        assertEquals(0L, SpareRules.stillWait(t, key, t - SpareRules.STILL_FRAME_MS, key))
        assertEquals(0L, SpareRules.stillWait(t, key, 0L, key))
    }

    @Test fun aBannerCrossfadeWithNoKeyIsWaitedFor() {
        // The banner turning by itself, long after the last key: work asked for at its start waits for it to end.
        val since = now
        val key = now - 60_000L
        assertEquals(SpareRules.STILL_FRAME_MS, SpareRules.stillWait(since, key, since, since))
        val mid = since + 600
        assertEquals(SpareRules.STILL_FRAME_MS - 16, SpareRules.stillWait(mid, key, mid - 16, since))
    }

    @Test fun aScreenThatNeverStopsDrawingHoldsWorkOffOnlySoLong() {
        val since = now
        val key = now - 60_000L
        val late = since + SpareRules.STILL_MAX_MS - 30
        assertEquals(30L, SpareRules.stillWait(late, key, late, since))
        assertEquals(0L, SpareRules.stillWait(since + SpareRules.STILL_MAX_MS, key, since + SpareRules.STILL_MAX_MS, since))
        assertEquals(0L, SpareRules.stillWait(since + 5_000L, key, since + 5_000L, since))
        // The key's own wait is never cut short.
        assertEquals(SpareRules.STILL_KEY_MS, SpareRules.stillWait(since + 5_000L, since + 5_000L, since + 5_000L, since))
    }

    @Test fun workAskedForBeforeALongHeldKeyStillWaitsForTheGlideAfterIt() {
        // Asked for at the first move of a key held for 4 s: once it's let go, the row's glide is still waited for,
        // the most counted from when the key's wait ended, not from when it was asked for.
        val since = now
        val lastKey = since + 4_000L
        val t = lastKey + SpareRules.STILL_KEY_MS + 100
        assertEquals(SpareRules.STILL_FRAME_MS - 16, SpareRules.stillWait(t, lastKey, t - 16, since))
        val cap = lastKey + SpareRules.STILL_KEY_MS + SpareRules.STILL_MAX_MS
        assertEquals(10L, SpareRules.stillWait(cap - 10, lastKey, cap - 10, since))
        assertEquals(0L, SpareRules.stillWait(cap, lastKey, cap, since))
    }

    @Test fun stillTasksRunAGapApartHoweverTheyWereAskedFor() {
        // The screen is still (key long ago, no frame for a while): a task that just ran keeps the next one off for
        // STILL_GAP_MS, even when it's asked for afresh from outside (a decode ahead finishing with nothing drawn).
        val key = now - 60_000L
        val ran = now - 10
        assertEquals(SpareRules.STILL_GAP_MS - 10, SpareRules.stillWait(now, key, 0L, now, ran))
        assertEquals(0L, SpareRules.stillWait(ran + SpareRules.STILL_GAP_MS, key, 0L, now, ran))
        // None run yet: no gap to keep.
        assertEquals(0L, SpareRules.stillWait(now, key, 0L, now, 0L))
        // A longer wait (the key's, the frames') still wins.
        assertEquals(SpareRules.STILL_KEY_MS, SpareRules.stillWait(now, now, 0L, now, ran))
        assertEquals(SpareRules.STILL_FRAME_MS, SpareRules.stillWait(now, key, now, now, ran))
        // Past the most a moving screen holds work off, the gap is still kept.
        val late = now + SpareRules.STILL_MAX_MS
        assertEquals(SpareRules.STILL_GAP_MS - 5, SpareRules.stillWait(late, key, late, now, late - 5))
    }

    @Test fun theLogLineSaysCountsOnly() {
        assertEquals("2 pages, 1 titles, 9 MiB pictures", SpareRules.letGoOf(listOf(2 to "pages", 1 to "titles", 0 to "glass"), 9L shl 20))
        assertEquals("", SpareRules.letGoOf(listOf(0 to "pages"), 1000L))
    }
}
