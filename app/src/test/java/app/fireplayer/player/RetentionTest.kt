package app.fireplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetentionTest {
    private val day = 24L * 3600_000L
    private val now = 1_800_000_000_000L

    @Test
    fun runsAtMostOnceADay() {
        assertTrue(Retention.due(lastAt = 0, now = now))
        assertFalse(Retention.due(lastAt = now - 23 * 3600_000L, now = now))
        assertTrue(Retention.due(lastAt = now - day, now = now))
        // The TV's clock gone back (a day it hadn't the time yet): not stuck for years.
        assertTrue(Retention.due(lastAt = now + 400 * day, now = now))
    }

    @Test
    fun aCopysThreeEntriesGoTogether() {
        assertEquals("rd|abc|3", Retention.copyOf("rd|abc|3"))
        assertEquals("rd|abc|3", Retention.copyOf("h|rd|abc|3"))
        assertEquals("rd|abc|3", Retention.copyOf("fps|rd|abc|3"))
        assertEquals(listOf("rd|abc|3", "h|rd|abc|3", "fps|rd|abc|3"), Retention.entriesOf("rd|abc|3"))
    }

    @Test
    fun aCopyNotPlayedForAYearGoesUnlessContinueWatchingHasIt() {
        val dated = mapOf(
            "old" to now - 366 * day,
            "undated" to 0L,
            "recent" to now - 30 * day,
            "inContinue" to now - 500 * day,
            // A date ahead of the clock (it went back): not old.
            "ahead" to now + 10 * day,
        )
        val drop = Retention.copiesToDrop(dated, kept = { it == "inContinue" }, now = now)
        assertEquals(setOf("old", "undated"), drop)
    }

    @Test
    fun pastAThousandCopiesTheOldestGoUntilEightHundredAreLeft() {
        val dated = (1..1_100).associate { "c$it" to now - it * 3600_000L }
        val kept = setOf("c1100", "c1099")
        val drop = Retention.copiesToDrop(dated, kept = { it in kept }, now = now)
        assertEquals(300, drop.size)
        // The oldest unprotected went; the protected two (the very oldest) stayed and count among the 800.
        assertFalse("c1100" in drop)
        assertFalse("c1099" in drop)
        assertTrue("c1098" in drop)
        assertTrue("c799" in drop)
        assertFalse("c798" in drop)
        assertFalse("c1" in drop)
    }

    @Test
    fun aThousandOrFewerRecentCopiesAreLeftAlone() {
        val dated = (1..1_000).associate { "c$it" to now - it * 3600_000L }
        assertTrue(Retention.copiesToDrop(dated, kept = { false }, now = now).isEmpty())
    }

    @Test
    fun continueWatchingsCopiesAreFoundByTheirReleaseOrOwnKey() {
        val kept = Retention.Kept(copyKeys = setOf("x|addon|p1|tt1"), releaseHashes = setOf("abc"), subtitleTitles = emptySet(), subtitleVideos = emptySet())
        // Any file of a kept release (a season pack's episodes, with or without an index).
        assertTrue(kept.keepsCopy("rd|abc|3"))
        assertTrue(kept.keepsCopy("rd|abc|-1|2:5"))
        assertTrue(kept.keepsCopy("x|addon|p1|tt1"))
        assertFalse(kept.keepsCopy("rd|abcd|3"))
        assertFalse(kept.keepsCopy("rd|xyz|3"))
        assertFalse(kept.keepsCopy("x|addon|p2|tt1"))
    }

    @Test
    fun continueWatchingsSubtitlesAreFoundByTitleOrLink() {
        val kept = Retention.Kept(copyKeys = emptySet(), releaseHashes = emptySet(), subtitleTitles = setOf("tt100", "tt200"), subtitleVideos = setOf("provider-link"))
        // A film's, on any copy; a show's, any episode.
        assertTrue(kept.keepsSubtitles("vod|tt100|abc|0"))
        assertTrue(kept.keepsSubtitles("vod|tt100|addon"))
        assertTrue(kept.keepsSubtitles("vod|tt200:1:4|abc|-1"))
        // Another title whose id only starts the same.
        assertFalse(kept.keepsSubtitles("vod|tt1000|abc|0"))
        assertFalse(kept.keepsSubtitles("vod|tt2000:1:4|abc|0"))
        // A provider's film, by its link.
        assertTrue(kept.keepsSubtitles("provider-link"))
        assertFalse(kept.keepsSubtitles("another-link"))
    }
}
