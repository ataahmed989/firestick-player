package app.fireplayer.live.ui

import app.fireplayer.live.ui.PipRules.Arrow
import app.fireplayer.live.ui.PipRules.BackAct
import app.fireplayer.live.ui.PipRules.Button
import app.fireplayer.live.ui.PipRules.Move
import app.fireplayer.live.ui.PipRules.Page
import app.fireplayer.live.ui.PipRules.Step
import app.fireplayer.ui.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live picture: the user's answers of 2026-11-19 (DECISIONS.md), and of 2026-12-11: it follows to every page, at
 * the same place on each, and Recent channels shows on Home, Movies and TV Shows.
 */
class PipRulesTest {

    private val notLive = Page.entries.filter { it != Page.LIVE }

    @Test fun everyPageButLiveTvShowsThePicture() {
        assertEquals(notLive, Page.entries.filter { PipRules.keepsPicture(it) })
    }

    @Test fun leavingLiveTvKeepsAPlayingChannelForEveryPage() {
        for (to in notLive) {
            assertTrue(to.name, PipRules.keepOnLeavingLive(enabled = true, to = to, playing = true, multiview = false, paused = false))
        }
    }

    @Test fun switchedOffNothingPlayingOrMultiviewLeavingLiveTvStopsTheChannelAsBefore() {
        assertFalse(PipRules.keepOnLeavingLive(enabled = false, to = Page.HOME, playing = true, multiview = false, paused = false))
        assertFalse(PipRules.keepOnLeavingLive(enabled = true, to = Page.HOME, playing = false, multiview = false, paused = false))
        assertFalse(PipRules.keepOnLeavingLive(enabled = true, to = Page.SEARCH, playing = true, multiview = true, paused = false))
    }

    @Test fun aChannelPausedOnLiveTvDoesNotFollow() {
        // Still in the corner with no Play on the strip (and Play/Pause unused on the pages): it stops, remembered.
        for (to in notLive) {
            assertFalse(to.name, PipRules.keepOnLeavingLive(enabled = true, to = to, playing = true, multiview = false, paused = true))
        }
    }

    @Test fun whileThePicturePlaysEveryPageKeepsItAndLiveTvTakesItBack() {
        for (to in notLive) assertEquals(to.name, Move.KEEP, PipRules.whenGoingTo(to))
        assertEquals(Move.LIVE, PipRules.whenGoingTo(Page.LIVE))
    }

    @Test fun searchAndSettingsHaveItAtSearchsSpotTheOthersInRecentChannelsPlace() {
        assertEquals(PipRules.Spot.SEARCH, PipRules.spot(Page.SEARCH))
        assertEquals(PipRules.Spot.SEARCH, PipRules.spot(Page.SETTINGS))
        for (page in listOf(Page.HOME, Page.MOVIES, Page.TV_SHOWS, Page.MY_LIST)) {
            assertEquals(page.name, PipRules.Spot.TOP_RIGHT, PipRules.spot(page))
        }
    }

    @Test fun theStripShowsOnlyWhileItHasFocus() {
        assertTrue(PipRules.stripShown(focusInStrip = true))
        assertFalse(PipRules.stripShown(focusInStrip = false))
    }

    @Test fun focusArrivesOnVolumeAndTheButtonsAreInTheMockUpsOrder() {
        assertEquals(Button.VOLUME, PipRules.ARRIVES_ON)
        assertEquals(listOf(Button.VOLUME, Button.FULL_SCREEN, Button.CLOSE), Button.entries.toList())
    }

    @Test fun arrowsMoveAlongTheStripAndOutLeftOrDown() {
        assertEquals(Step.To(Button.FULL_SCREEN), PipRules.step(Button.VOLUME, Arrow.RIGHT))
        assertEquals(Step.To(Button.CLOSE), PipRules.step(Button.FULL_SCREEN, Arrow.RIGHT))
        assertEquals(Step.Stay, PipRules.step(Button.CLOSE, Arrow.RIGHT))
        assertEquals(Step.To(Button.FULL_SCREEN), PipRules.step(Button.CLOSE, Arrow.LEFT))
        assertEquals(Step.To(Button.VOLUME), PipRules.step(Button.FULL_SCREEN, Arrow.LEFT))
        // Left from Volume: back to where focus came from (the banner's Details, Search's bin).
        assertEquals(Step.OutLeft, PipRules.step(Button.VOLUME, Arrow.LEFT))
        for (b in Button.entries) {
            assertEquals(Step.Stay, PipRules.step(b, Arrow.UP))
            assertEquals(Step.OutDown, PipRules.step(b, Arrow.DOWN))
        }
    }

    @Test fun backFromTheStripReturnsFocusAndHeldBackOpensFullScreen() {
        assertEquals(BackAct.RETURN_FOCUS, PipRules.back(held = false, inStrip = true, playing = true, pageInFront = true))
        // Held anywhere on the page while the picture plays (sound on or off): full screen.
        assertEquals(BackAct.FULL_SCREEN, PipRules.back(held = true, inStrip = true, playing = true, pageInFront = true))
        assertEquals(BackAct.FULL_SCREEN, PipRules.back(held = true, inStrip = false, playing = true, pageInFront = true))
        // A short Back elsewhere is the page's (or the rail's) as ever.
        assertEquals(BackAct.PAGE, PipRules.back(held = false, inStrip = false, playing = true, pageInFront = true))
    }

    @Test fun heldBackIsThePagesWhenSomethingCoversItOrNothingPlays() {
        assertEquals(BackAct.PAGE, PipRules.back(held = true, inStrip = false, playing = true, pageInFront = false))
        assertEquals(BackAct.PAGE, PipRules.back(held = true, inStrip = false, playing = false, pageInFront = true))
        assertEquals(BackAct.PAGE, PipRules.back(held = false, inStrip = true, playing = false, pageInFront = true))
    }

    @Test fun closeFocusesTheFirstRecentChannelWhereThePageHasThemElseWhereItWas() {
        for (page in listOf(Page.HOME, Page.MOVIES, Page.TV_SHOWS)) {
            assertEquals(page.name, PipRules.AfterClose.FIRST_RECENT, PipRules.focusAfterClose(page))
        }
        for (page in listOf(Page.SEARCH, Page.MY_LIST, Page.SETTINGS)) {
            assertEquals(page.name, PipRules.AfterClose.WHERE_IT_WAS, PipRules.focusAfterClose(page))
        }
    }

    @Test fun thePictureShowsUnlessCoveredAndFollowsThePageWhereItCan() {
        assertTrue(PipRules.pictureShows(covered = false, shift = 0f, canFollow = true))
        assertTrue(PipRules.pictureShows(covered = false, shift = -120f, canFollow = true))
        assertFalse(PipRules.pictureShows(covered = true, shift = 0f, canFollow = true))
        // Android 6 and older: only at rest.
        assertTrue(PipRules.pictureShows(covered = false, shift = 0f, canFollow = false))
        assertFalse(PipRules.pictureShows(covered = false, shift = -120f, canFollow = false))
    }

    @Test fun theSettingsDefaultsKeepThePictureWithSound() {
        assertTrue(PipRules.KEEP_DEFAULT)
        assertTrue(PipRules.SOUND_DEFAULT)
        assertFalse(PipRules.mutedAtStart(startWithSound = PipRules.SOUND_DEFAULT))
        assertTrue(PipRules.mutedAtStart(startWithSound = false))
    }

    @Test fun theSettingsAreInTheirOwnCategory() {
        assertEquals(
            listOf(SettingsCategory.PICTURE_IN_PICTURE),
            SettingsCategory.entries.filter { PipRules.KEEP_LABEL in it.settings },
        )
        assertEquals(listOf(PipRules.HOME_LABEL, PipRules.KEEP_LABEL, PipRules.SOUND_LABEL), SettingsCategory.PICTURE_IN_PICTURE.settings)
        assertEquals("Picture-in-picture", SettingsCategory.PICTURE_IN_PICTURE.title)
    }

    // ---- Settings › Picture-in-picture › Recent channels on Home, Movies and TV Shows ------------------------------

    @Test fun recentChannelsShowOnHomeMoviesAndTvShowsOnly() {
        assertTrue(PipRules.HOME_DEFAULT)
        for (page in listOf(Page.HOME, Page.MOVIES, Page.TV_SHOWS)) {
            assertTrue(page.name, PipRules.recentChannels(page, servicePage = false, liveShown = true, liveOnHome = PipRules.HOME_DEFAULT))
            // Not on a service's page or a studio's (which are laid out as Home is).
            assertFalse(page.name, PipRules.recentChannels(page, servicePage = true, liveShown = true, liveOnHome = true))
            // Switched off, or a kids profile's hidden Live TV: none.
            assertFalse(page.name, PipRules.recentChannels(page, servicePage = false, liveShown = true, liveOnHome = false))
            assertFalse(page.name, PipRules.recentChannels(page, servicePage = false, liveShown = false, liveOnHome = true))
        }
        for (page in listOf(Page.SEARCH, Page.MY_LIST, Page.LIVE, Page.SETTINGS)) {
            assertFalse(page.name, PipRules.recentChannels(page, servicePage = false, liveShown = true, liveOnHome = true))
        }
    }

    @Test fun bannersWithAContinueWatchingRowUnderThemNarrowTheOthersLieUnderThePicture() {
        // Home, Movies and TV Shows (a Continue Watching row right under the banner): beside the picture's window, as
        // beside Recent channels, whether Recent channels shows or not.
        for (page in listOf(Page.HOME, Page.MOVIES, Page.TV_SHOWS)) {
            assertEquals(page.name, PipRules.Banner.NARROWS, PipRules.banner(page, servicePage = false))
            // A service's page and a studio's (Home's tab, laid out as Home is, without Continue Watching): under it.
            assertEquals(page.name, PipRules.Banner.UNDER, PipRules.banner(page, servicePage = true))
        }
        // My List's, at its full width, the picture over its right part (the user's request of 2026-12-11).
        assertEquals(PipRules.Banner.UNDER, PipRules.banner(Page.MY_LIST, servicePage = false))
        // No banner: Search (its bar and history make room), Settings and Live TV.
        for (page in listOf(Page.SEARCH, Page.SETTINGS, Page.LIVE)) {
            assertEquals(page.name, PipRules.Banner.NONE, PipRules.banner(page, servicePage = false))
        }
    }

    @Test fun recentChannelsOffNoLongerStopsThePicture() {
        // Only Keep live TV playing stops it, anywhere; switching Recent channels off or on stops nothing.
        for (page in notLive) {
            assertFalse(page.name, PipRules.stopsAfterChange(pipOn = true, page = page, keep = true))
            assertTrue(page.name, PipRules.stopsAfterChange(pipOn = true, page = page, keep = false))
        }
        // Nothing is stopped where no picture plays (Live TV's own channel, the player's).
        assertFalse(PipRules.stopsAfterChange(pipOn = false, page = Page.LIVE, keep = false))
        assertFalse(PipRules.stopsAfterChange(pipOn = false, page = Page.HOME, keep = false))
    }

    @Test fun theLabelsSayWhatTheyDoNow() {
        assertEquals("Recent channels on Home, Movies and TV Shows", PipRules.HOME_LABEL)
        assertEquals("Keep live TV playing on other pages", PipRules.KEEP_LABEL)
    }
}
