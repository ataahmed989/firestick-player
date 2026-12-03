package app.fireplayer.vod.ui

import android.view.KeyEvent
import app.fireplayer.vod.KidsVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** A kids profile's title page Play, and Search with Live TV hidden. */
class KidsUiRulesTest {

    @Test
    fun kidsPlay() {
        assertNull(TitleRules.kidsPlay(KidsVerdict.ALLOWED))
        val checking = TitleRules.kidsPlay(null)!!
        assertEquals("Checking…", checking.label)
        assertFalse(checking.enabled)
        val denied = TitleRules.kidsPlay(KidsVerdict.DENIED)!!
        assertEquals("Not available in a kids profile", denied.label)
        assertEquals("Not for kids", denied.compact)
        assertFalse(denied.enabled)
        assertFalse(denied.restart)
        val unknown = TitleRules.kidsPlay(KidsVerdict.UNKNOWN)!!
        assertEquals("Can't check this title right now", unknown.label)
        assertFalse(unknown.enabled)
    }

    @Test
    fun pillsPassOverTheOnesNotShown() {
        val left = KeyEvent.KEYCODE_DPAD_LEFT
        val right = KeyEvent.KEYCODE_DPAD_RIGHT
        // As before with every kind.
        for (k in SearchKind.entries) {
            assertEquals(SearchKind.entries.getOrNull(k.ordinal - 1), SearchRules.pillMove(k, left))
            assertEquals(SearchKind.entries.getOrNull(k.ordinal + 1), SearchRules.pillMove(k, right))
            assertEquals(SearchRules.pillMove(k, left), SearchRules.pillMove(k, left, SearchKind.entries))
        }
        val vodOnly = listOf(SearchKind.VOD)
        assertNull(SearchRules.pillMove(SearchKind.VOD, left, vodOnly))
        assertNull(SearchRules.pillMove(SearchKind.VOD, right, vodOnly))
        assertNull(SearchRules.pillMove(SearchKind.LIVE, right, vodOnly))
        assertNull(SearchRules.pillMove(SearchKind.VOD, KeyEvent.KEYCODE_DPAD_UP))
    }
}
