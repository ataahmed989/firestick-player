package app.fireplayer.vod.ui

import android.view.KeyEvent
import app.fireplayer.vod.KidsVerdict
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun aKidsListGoesOnPastAnEmptyAnswer() {
        val end = RowRules.EmptyMore.END
        // Any other list: an empty answer is its end, as before.
        assertEquals(end, RowRules.emptyMore(checked = false, waiting = false, emptyBefore = 0))
        assertEquals(end, RowRules.emptyMore(checked = false, waiting = true, emptyBefore = 0))
        // A kids profile's list checked as it comes: on to the next, until a few in a row came back empty.
        assertEquals(RowRules.EmptyMore.NEXT, RowRules.emptyMore(checked = true, waiting = false, emptyBefore = 0))
        assertEquals(RowRules.EmptyMore.NEXT, RowRules.emptyMore(true, false, RowRules.KIDS_EMPTY_RUN - 2))
        assertEquals(end, RowRules.emptyMore(true, false, RowRules.KIDS_EMPTY_RUN - 1))
        // Its look-ups waiting: the same titles again later, however many came back empty.
        assertEquals(RowRules.EmptyMore.AGAIN, RowRules.emptyMore(true, true, 0))
        assertEquals(RowRules.EmptyMore.AGAIN, RowRules.emptyMore(true, true, RowRules.KIDS_EMPTY_RUN))
    }

    @Test
    fun whichListsAKidsProfileChecksAsTheyCome() {
        val kidsRow = app.fireplayer.vod.data.KidsRows.browse(app.fireplayer.vod.Page.HOME)[0].source
        assertTrue(RowRules.kidsChecked(true, kidsRow))
        assertTrue(RowRules.kidsParts(true, kidsRow))
        assertTrue(RowRules.kidsChecked(true, Source.Search(Kind.MOVIE, "cars")))
        // The library's come in parts but are filtered whole: an empty one is the end.
        for (s in listOf(Source.MyList, Source.MyListOf(Kind.MOVIE), Source.ContinueWatching(null), Source.NextEpisodes())) {
            assertTrue("$s", RowRules.kidsParts(true, s))
            assertFalse("$s", RowRules.kidsChecked(true, s))
        }
        // Genre chips and a title page's own rows aren't checked; nothing is for another profile.
        assertFalse(RowRules.kidsParts(true, Source.Genres(Kind.MOVIE)))
        assertFalse(RowRules.kidsParts(true, Source.Fixed("title.more")))
        assertFalse(RowRules.kidsParts(false, kidsRow))
        assertFalse(RowRules.kidsChecked(false, kidsRow))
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
