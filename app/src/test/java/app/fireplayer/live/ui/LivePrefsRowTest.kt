package app.fireplayer.live.ui

import android.content.ContextWrapper
import android.content.SharedPreferences
import app.fireplayer.data.MemoryPrefs
import app.fireplayer.ui.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** Live TV's own preference rows are listed under the category whose window draws them. */
class LivePrefsRowTest {
    @Test fun previousChannelSitsImmediatelyAfterChannelControlsInLiveTv() {
        val rows = SettingsCategory.LIVE_TV.settings
        assertEquals(rows.indexOf(CHANNEL_ROW) + 1, rows.indexOf(PREVIOUS_CHANNEL_ROW))
        assertEquals(listOf(SettingsCategory.LIVE_TV), SettingsCategory.entries.filter { PREVIOUS_CHANNEL_ROW in it.settings })
    }

    @Test fun previousChannelDefaultsOnAndKeepsTheChoiceAcrossPreferenceInstances() {
        val saved = MemoryPrefs()
        val context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = saved
        }
        val first = LivePrefs(context)
        assertTrue(first.rightPreviousChannel)
        first.rightPreviousChannel = false
        val reopened = LivePrefs(context)
        assertFalse(reopened.rightPreviousChannel)
        reopened.rightPreviousChannel = true
        assertTrue(first.rightPreviousChannel)
    }


    @Test fun playTheLastChannelOnOpeningIsALiveTvSetting() {
        val where = SettingsCategory.entries.filter { LivePrefs.PLAY_LAST_ON_OPENING in it.settings }
        assertEquals(listOf(SettingsCategory.LIVE_TV), where)
    }

    @Test fun multiviewsRowsAreLiveTvSettings() {
        for (row in listOf(MULTIVIEW_PICTURES, MULTIVIEW_LAYOUT)) {
            assertEquals(listOf(SettingsCategory.LIVE_TV), SettingsCategory.entries.filter { row in it.settings })
        }
    }

    @Test fun itSitsWithLiveTvsPlaybackRowsBeforeTheBuffer() {
        // The window lists it under Playback, just before Live TV buffer: the category names them in that order.
        val rows = SettingsCategory.LIVE_TV.settings
        assertTrue(rows.indexOf(LivePrefs.PLAY_LAST_ON_OPENING) in 0 until rows.indexOf("Live TV buffer"))
    }
}
