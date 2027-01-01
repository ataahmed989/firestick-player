package app.fireplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCategoryTest {

    @Test fun theCategoriesAreInTheApprovedOrder() {
        assertEquals(
            listOf(
                "Playlists & EPG", "Live TV", "Picture-in-picture", "Sports", "Playback", "Remote & skipping", "Subtitles & audio", "Look",
                "Accounts & services", "Rows", "Home Header", "Add-ons", "This TV", "TiviMate titles", "Profiles", "App",
            ),
            SettingsCategory.entries.map { it.title },
        )
    }

    @Test fun onlyPlaylistsAndLiveTvAreLiveTvsOwnWindows() {
        assertEquals(
            listOf(SettingsCategory.PLAYLISTS_EPG, SettingsCategory.LIVE_TV),
            SettingsCategory.entries.filter { it.isLive },
        )
    }

    @Test fun everySettingIsInExactlyOneCategory() {
        val all = SettingsCategory.entries.flatMap { it.settings }
        assertEquals(all.groupBy { it }.filterValues { it.size > 1 }.keys.toString(), all.size, all.toSet().size)
        assertTrue(SettingsCategory.entries.all { it.settings.isNotEmpty() })
    }

    @Test fun nothingTheOldAppSettingsWindowHadIsLost() {
        // Every row the one long App settings window showed, and the Settings tab's old rows.
        val before = listOf(
            "Menu button opens", "Info pods", "Glass look", "Glass refresh", "D-pad left / right",
            "Rewind / fast-forward", "Hold to speed up", "Preview while skipping", "Subtitle language", "Audio language",
            "Resume where I left off", "Play next episode", "Match frame rate", "Surround passthrough",
            "English titles in TiviMate", "Check playlists now", "Font from your phone", "Auto sync subtitles",
            "OpenSubtitles API key", "OpenSubtitles username", "OpenSubtitles password", "TMDB API key",
            "Check the keys now", "Skip buttons", "Next episode / Exit countdown", "Check for updates",
            // Settings tab: Playlists, EPG, Live TV and Subtitle style windows.
            "Add playlist", "Update all playlists", "Reorder playlists", "EPG sources", "Past days to keep EPG",
            "Update interval", "Update EPG", "Clear EPG", "Channel ▲▼", "Hide controls after",
            "Full screen after no key presses", "Subtitle style",
        )
        // Renamed since by the user's outline for Playlists and EPG, and rows added since.
        val renamed = mapOf(
            "Update all playlists" to "Update playlists", "Past days to keep EPG" to "Days to keep EPG",
            // Told apart from a playlist's own update interval.
            "Update interval" to "EPG update interval",
        )
        val added = listOf(
            "Manage playlists", "Manage EPG sources", "Live TV buffer",
            // Live TV: whether opening it starts the channel watched last (on, as it always did).
            "Play the last channel on opening",
            // Live TV Remote: the optional Right-to-previous-channel shortcut.
            "Right: previous channel",
            // Manage playlists and Update playlists sit under it, as Manage EPG sources does under EPG sources.
            "Playlists",
            // Films & Shows step 3: the add-ons and This TV.
            "Torrentio", "MediaFusion", "Check again", "Best for this TV",
            // The third add-on.
            "StremThru Torz",
            // Add-ons: every saved add-on checked, as Accounts & services' Check the keys now.
            "Check the add-ons now",
            // Films & Shows step 4: Settings › Rows, a window per page.
            "Home", "Movies", "TV Shows",
            // Home Header: whether Home's banner shows the focused Continue Watching title.
            "Match the focused Continue Watching title",
            // ...and how long every tab's banner shows each title while idle.
            "Time on each title",
            // Playback: what a film from the add-ons does when it keeps stopping to load (once "...keeps buffering").
            "When a film keeps stalling",
            // Playback: a film read with two requests at a time, Off by default.
            "Faster downloads",
            // Playback: the data rate Best for this TV leans toward, 60 Mb/s unless changed.
            "Preferred bitrate",
            // Multiview: how many pictures at most, and how 3 or 4 open.
            "Multiview pictures", "Multiview with 3 or 4",
            // Picture-in-picture: the live picture on every page but Live TV ("...on Home and Search" until 2026-12-11),
            // and whether it starts with its sound.
            "Keep live TV playing on other pages", "Start with sound",
            // ...and whether Home, Movies and TV Shows have Recent channels at their top right, on by default ("Live TV
            // on Home" until 2026-12-11, when the picture went to every page).
            "Recent channels on Home, Movies and TV Shows",
            // Sports: everything about it in a group of its own, once a window under Settings › Rows.
            "Competitions", "Teams and players", "Rows", "Recent channels from", "Team & League Logos",
            "Show on Home", "Games from", "Show", "Card in Streaming Services", "Shortcut on the rail",
            // Settings › Rows: the order of Home's streaming services, and the rail's service shortcuts.
            "Reorder services", "Show streaming services on rail", "First shortcut", "Second shortcut",
            // Look: the app's accent colour (blue, or another), and the three glasses, each a dropdown of its Tint and
            // Dimness, the row that keeps their changes, and the row that puts them back.
            "Accent color",
            "App glass", "Rail, cards & header", "Playback glass", "Save", "Reset to defaults",
            // Profiles: the profile to start with, and the profiles themselves.
            "Start with", "Manage profiles",
            // App: what the update installed brought.
            "What's new",
            // App: whose the team and league names and logos are.
            "About",
            // App: each profile's Simple / Advanced Mode.
            "Simple / Advanced Mode",
        )
        val kept = before.map { renamed[it] ?: it }
        val now = SettingsCategory.entries.flatMap { it.settings }.toSet()
        assertEquals(emptyList<String>(), kept.filter { it !in now })
        assertEquals(emptyList<String>(), now.filter { it !in kept && it !in added })
    }

    @Test fun settingsSitWhereTheUserPutThem() {
        fun where(setting: String) = SettingsCategory.entries.single { setting in it.settings }
        assertEquals(SettingsCategory.PLAYBACK, where("Resume where I left off"))
        assertEquals(SettingsCategory.PLAYBACK, where("Skip buttons"))
        assertEquals(SettingsCategory.PLAYBACK, where(SettingsCategory.WHEN_STALLING))
        assertEquals("When a film keeps stalling", SettingsCategory.WHEN_STALLING)
        assertEquals(SettingsCategory.SUBTITLES_AUDIO, where("Auto sync subtitles"))
        assertEquals(SettingsCategory.SUBTITLES_AUDIO, where("Subtitle style"))
        assertEquals(SettingsCategory.REMOTE, where("Hold to speed up"))
        assertEquals(SettingsCategory.ACCOUNTS, where("TMDB API key"))
        assertEquals(SettingsCategory.LOOK, where("Info pods"))
        assertEquals(SettingsCategory.LOOK, where("Accent color"))
        assertEquals(SettingsCategory.LOOK, where("App glass"))
        assertEquals(SettingsCategory.LOOK, where("Rail, cards & header"))
        assertEquals(SettingsCategory.LOOK, where("Playback glass"))
        assertEquals(SettingsCategory.LIVE_TV, where("Live TV buffer"))
        assertEquals(SettingsCategory.PLAYLISTS_EPG, where("Manage EPG sources"))
        assertEquals(SettingsCategory.ADDONS, where("MediaFusion"))
        assertEquals(SettingsCategory.THIS_TV, where("Best for this TV"))
        assertEquals(SettingsCategory.HOME_HEADER, where(SettingsCategory.HOME_HEADER_MATCH))
        assertEquals(SettingsCategory.HOME_HEADER, where(SettingsCategory.HOME_HEADER_TIME))
        assertEquals(SettingsCategory.PICTURE_IN_PICTURE, where("Keep live TV playing on other pages"))
        assertEquals(SettingsCategory.PICTURE_IN_PICTURE, where("Start with sound"))
        assertEquals(SettingsCategory.SPORTS, where("Team & League Logos"))
        assertEquals(SettingsCategory.SPORTS, where("Games from"))
    }

    /** The Settings tab's sizes: rows 44 dp + 8 dp, the title 34 + 16 dp, 27 dp kept clear above and below. */
    private fun columns(rows: Int, screenDp: Int, titleDp: Int = 50) =
        SettingsCategory.columnsFor(rows, screenDp, rowDp = 44, gapDp = 8, titleDp = titleDp, edgeDp = 27)

    @Test fun theSettingsTabStillTakesTwoColumnsWithProfiles() {
        // Sixteen categories and Open a link: nine and eight, as the tab has no title; nine are the most a column takes
        // on the Fire TV.
        assertEquals(17, SettingsCategory.entries.size + 1)
        assertEquals(2, columns(17, 540, titleDp = 0))
        assertEquals(2, columns(18, 540, titleDp = 0))
        assertEquals(3, columns(19, 540, titleDp = 0))
        assertEquals(listOf(9, 8), SettingsCategory.inColumns((1..17).toList(), 2).map { it.size })
    }

    @Test fun simpleModesSettingsTabStillTakesTwoColumns() {
        // Simple Mode leaves out TiviMate titles and Open a link: fifteen rows, eight and seven; a kids profile has no
        // Sports: two columns of seven.
        fun rows(kids: Boolean) = SettingsCategory.entries.count { ModeRules.showsCategory(simple = true, category = it, kids = kids) } +
            (if (ModeRules.showsOpenLink(true)) 1 else 0)
        assertEquals(15 to 14, rows(kids = false) to rows(kids = true))
        assertEquals(2, columns(15, 540))
        assertEquals(listOf(8, 7), SettingsCategory.inColumns((1..15).toList(), 2).map { it.size })
        assertEquals(listOf(7, 7), SettingsCategory.inColumns((1..14).toList(), 2).map { it.size })
    }

    @Test fun profilesSitJustBeforeAppWithTheirOwnIcon() {
        val all = SettingsCategory.entries
        assertEquals(all.indexOf(SettingsCategory.APP) - 1, all.indexOf(SettingsCategory.PROFILES))
        assertEquals(listOf("Start with", "Manage profiles"), SettingsCategory.PROFILES.settings)
        assertEquals(listOf(ModeRules.LABEL, "Check for updates", "What's new", "About"), SettingsCategory.APP.settings)
        assertEquals(1, all.count { it.icon == SettingsCategory.PROFILES.icon })
        assertEquals(all.size, all.map { it.title }.toSet().size)
    }

    @Test fun tenRowsTakeTwoColumnsOnTheFireTv() {
        // 960 x 540 dp: 10 x 52 = 520 dp of rows, with only 436 dp left under the title.
        assertEquals(2, columns(10, 540))
        // Eight fit one column (8 x 52 = 416 dp); nine don't.
        assertEquals(1, columns(8, 540))
        assertEquals(2, columns(9, 540))
        // A taller screen takes them all in one.
        assertEquals(1, columns(10, 720))
    }

    @Test fun aScreenWithNoRoomStillGivesEachRowAPlace() {
        assertEquals(10, columns(10, 100))
        assertEquals(1, columns(0, 540))
    }

    @Test fun columnsFillTopToBottomThenLeftToRight() {
        val rows = (1..10).toList()
        assertEquals(listOf((1..5).toList(), (6..10).toList()), SettingsCategory.inColumns(rows, 2))
        assertEquals(listOf(rows), SettingsCategory.inColumns(rows, 1))
        // An odd count leaves the shorter column on the right.
        assertEquals(listOf((1..5).toList(), (6..9).toList()), SettingsCategory.inColumns((1..9).toList(), 2))
        assertEquals(emptyList<List<Int>>(), SettingsCategory.inColumns(emptyList<Int>(), 2))
        assertEquals(listOf(listOf(1)), SettingsCategory.inColumns(listOf(1), 0))
    }
}
