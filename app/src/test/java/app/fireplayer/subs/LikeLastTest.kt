package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Subtitles like last episode's ([LikeLast]): which of this episode's search results is the same kind as the file the
 * show's last episode synced with (its release group, source or uploader), for this exact episode only, and when to
 * look for one at all. The tuning set: the rule was made against these. [LikeLastHeldOutTest] holds the cases it never
 * saw.
 */
class LikeLastTest {

    private var id = 1L

    private fun res(
        release: String,
        season: Int = 2,
        number: Int = 4,
        uploader: String = "",
        language: String = "en",
        downloads: Int = 0,
        machine: Boolean = false,
    ) = OpenSubtitles.Result(
        fileId = id++, release = release, language = language, downloads = downloads,
        episode = if (season > 0 && number > 0) "S$season E$number" else null, season = season, number = number,
        machine = machine, uploader = uploader,
    )

    private fun last(release: String, uploader: String? = null, language: String? = "en", season: Int = 2, number: Int = 3) =
        LikeLast.Last(season, number, downloaded = true, synced = true, language = language, release = release,
            uploader = uploader, delayMs = 1_250L)

    private fun pick(last: LikeLast.Last, vararg results: OpenSubtitles.Result, season: Int = 2, number: Int = 4) =
        LikeLast.pick(results.toList(), last, season, number)

    @Test
    fun sameGroupAtAnotherResolutionIsPicked() {
        val want = res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ")
        val p = pick(last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ"), res("Harbor.Lights.S02E04.1080p.WEB.H264-CAKES", downloads = 900), want)
        assertEquals(want, p?.result)
        assertEquals(LikeLast.How.GROUP, p?.how)
        // Another resolution of the same group's release still counts.
        val p2 = pick(last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ"), res("Harbor.Lights.S02E04.1080p.WEB.H264-CAKES"), want)
        assertEquals(want, p2?.result)
    }

    @Test
    fun theSameSourceWithoutAGroupIsPicked() {
        val want = res("Harbor Lights S02E04 1080p WEB H264")
        val p = pick(last("Harbor Lights S02E03 1080p WEB H264"), res("Harbor.Lights.S02E04.1080p.WEB.H264-CAKES", downloads = 500), want)
        assertEquals(want, p?.result)
        assertEquals(LikeLast.How.SOURCE, p?.how)
        assertEquals("1080p WEB H264", p?.shown)
    }

    @Test
    fun theSourceIsShownAsTheReleaseWritesIt() {
        // As seen on the TV: Netflix rips named by episode, no group.
        val want = res("Iron.Man.Armored.Adventures.S02E04.Hide.and.Seek.WEBRip.NF.en[cc]")
        val p = pick(last("Iron.Man.Armored.Adventures.S02E03.Whiplash.WEBRip.NF.en[cc]"), want)
        assertEquals(want, p?.result)
        assertEquals("WEBRip NF", p?.shown)
    }

    @Test
    fun theSameUploaderIsPicked() {
        val want = res("HL S02E04 web", uploader = "subsmith")
        val p = pick(last("Harbor.Lights.S02E03.WEBRip", uploader = "subsmith"),
            res("Harbor.Lights.S02E04.1080p.WEB.H264-CAKES", uploader = "other", downloads = 2_000), want)
        assertEquals(want, p?.result)
        assertEquals(LikeLast.How.UPLOADER, p?.how)
    }

    @Test
    fun anonymousUploadsAreNoUploader() {
        for (who in listOf("anonymous", "Anonymous", "", "  ")) {
            assertNull(who, pick(last("Harbor.Lights.S02E03.WEBRip", uploader = who), res("Some.Other.S02E04.HDTV", uploader = who)))
        }
    }

    @Test
    fun onlyThisVeryEpisode() {
        val l = last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ")
        // The next episode's, the last one's again, and one the site doesn't number.
        assertNull(pick(l, res("Harbor.Lights.S02E05.720p.WEB.H264-GGEZ", number = 5), res("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ", number = 3),
            res("Harbor.Lights.720p.WEB.H264-GGEZ", season = 0, number = 0)))
        // Numbered for this one by the site, but the release names another.
        assertNull(pick(l, res("Harbor.Lights.S02E05.720p.WEB.H264-GGEZ")))
        assertNull(pick(l, res("Harbor.Lights.2x05.720p.WEB.H264-GGEZ")))
        // Two episodes in one file.
        assertNull(pick(l, res("Harbor.Lights.S02E04E05.720p.WEB.H264-GGEZ")))
        assertNull(pick(l, res("Harbor.Lights.S02E04-E05.720p.WEB.H264-GGEZ")))
        // Named for this one, either way of writing it.
        assertTrue(pick(l, res("Harbor.Lights.2x04.720p.WEB.H264-GGEZ")) != null)
        assertTrue(pick(l, res("harbor.lights.s02e04.720p.web.h264-ggez")) != null)
    }

    @Test
    fun anotherLanguageOrMachineTranslationIsNotTheSameKind() {
        val l = last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ")
        assertNull(pick(l, res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", language = "ar")))
        assertNull(pick(l, res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", machine = true)))
        // Written another way, the same language.
        assertTrue(pick(last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ", language = "pt-BR"),
            res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", language = "pt-br")) != null)
    }

    @Test
    fun aSiteTagAfterTheGroupDoesNotHideIt() {
        val want = res("Harbor.Lights.S02E04.720p.HDTV.x264-KILLERS")
        assertEquals(want, pick(last("Harbor.Lights.S02E03.720p.HDTV.x264-KILLERS[ettv]"), want)?.result)
        assertEquals(LikeLast.How.GROUP, pick(last("Harbor.Lights.S02E03.720p.HDTV.x264-KILLERS[ettv]"), want)?.how)
        // A file's extension neither.
        assertEquals(want, pick(last("Harbor.Lights.S02E03.720p.HDTV.x264-KILLERS.srt"), want)?.result)
    }

    @Test
    fun aHyphenInTheShowsNameIsNoGroup() {
        assertNull(pick(last("Brooklyn Nine-Nine S03E03 720p HDTV x264", season = 3, number = 3),
            res("Brooklyn Nine-Nine S03E04 1080p WEB", season = 3, number = 4), season = 3, number = 4))
        assertNull(pick(last("Spider-Verse.S01E03.WEB.H264", season = 1, number = 3),
            res("Spider-Verse.S01E04.HDTV.x264", season = 1, number = 4), season = 1, number = 4))
    }

    @Test
    fun groupAndUploaderBeatGroupAlone() {
        val want = res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", uploader = "subsmith")
        val p = pick(last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ", uploader = "subsmith"),
            res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", uploader = "other", downloads = 3_000), want)
        assertEquals(want, p?.result)
    }

    @Test
    fun theResultsOwnOrderBreaksATie() {
        val first = res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", downloads = 10)
        val second = res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", downloads = 5_000)
        assertEquals(first, pick(last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ"), first, second)?.result)
    }

    @Test
    fun aGroupAnywhereInAListOfReleases() {
        val want = res("Harbor.Lights.S02E04.720p.HDTV.x264-AVS, Harbor.Lights.S02E04.720p.WEB.H264-GGEZ")
        assertEquals(want, pick(last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ"), want)?.result)
    }

    @Test
    fun groupsAreTheSameWhateverTheirCase() {
        val want = res("Harbor.Lights.S02E04.1080p.ATVP.WEB-DL.DDP5.1.H.264-ntb")
        assertEquals(want, pick(last("Harbor.Lights.S02E03.1080p.ATVP.WEB-DL.DDP5.1.H.264-NTb"), want)?.result)
    }

    @Test
    fun wordsThatAreNoGroup() {
        // "WEB-DL" ends in DL, which is no group: these two share only "web".
        assertNull(pick(last("Harbor.Lights.S02E03.1080p.WEB-DL"), res("Harbor.Lights.S02E04.720p.HDTV-DL")))
        assertNull(pick(last("Harbor.Lights.S02E03.720p.HDTV.x264-ENG"), res("Harbor.Lights.S02E04.1080p.WEB.H264-ENG")))
    }

    @Test
    fun aReleaseThatSaysNothingIsNotTheSameSource() {
        assertNull(pick(last("Harbor.Lights.S02E03"), res("Harbor.Lights.S02E04")))
        assertNull(pick(last("English"), res("English")))
    }

    @Test
    fun aGroupBetweenDotsBeforeTheLanguage() {
        // The first held-out round's one miss (its H3), tuned on since.
        val want = res("Old Town - 04x10 - The Bridge.LOL.English.C.orig.Addic7ed.com", season = 4, number = 10)
        val p = pick(last("Old Town - 04x09 - The Well.LOL.English.C.orig.Addic7ed.com", season = 4, number = 9),
            res("Old Town - 04x10 - The Bridge.DIMENSION.English.C.orig.Addic7ed.com", season = 4, number = 10, downloads = 700), want,
            season = 4, number = 10)
        assertEquals(want, p?.result)
        assertEquals(LikeLast.How.GROUP, p?.how)
        assertEquals("LOL", p?.shown)
        // Its source and group after the title's words.
        val web = res("Harbor - 02x04 - Second Wind.WEB.TBS.English.C.orig.Addic7ed.com")
        assertEquals(web, pick(last("Harbor - 02x03 - First Light.WEB.TBS.English.HI.C.orig.Addic7ed.com"), web)?.result)
        // No group, only the title's words: nothing to go by.
        assertNull(pick(last("Harbor - 02x03 - Pilot Part 2.English.C.orig.Addic7ed.com"), res("Harbor - 02x04 - Part 3.English.C.orig.Addic7ed.com")))
        assertNull(pick(last("Harbor - 02x03 - Pilot.English.C.orig.Addic7ed.com"), res("Harbor - 02x04 - Pilot.English.C.orig.Addic7ed.com")))
    }

    // When to look for one at all.

    private val synced = last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ")

    @Test
    fun lookedForOnlyAfterADownloadedFileThatSynced() {
        assertTrue(LikeLast.wanted(synced, 2, 4, embedded = listOf("ar", null), saved = emptyList()))
        assertFalse(LikeLast.wanted(null, 2, 4, emptyList(), emptyList()))
        // The film's own subtitles or none, last time.
        assertFalse(LikeLast.wanted(LikeLast.Last.none(2, 3), 2, 4, emptyList(), emptyList()))
        // Auto sync never got there (gave up, or a delay set by hand).
        assertFalse(LikeLast.wanted(synced.copy(synced = false), 2, 4, emptyList(), emptyList()))
    }

    @Test
    fun notForTheSameEpisodeAgain() {
        assertFalse(LikeLast.wanted(synced, 2, 3, emptyList(), emptyList()))
        // Last time's was another season's: this one is still another episode.
        assertTrue(LikeLast.wanted(synced, 3, 3, emptyList(), emptyList()))
    }

    @Test
    fun notWhenTheFilmHasItsOwnInThatLanguage() {
        assertFalse(LikeLast.wanted(synced, 2, 4, embedded = listOf("ar", "en"), saved = emptyList()))
        assertFalse(LikeLast.wanted(synced, 2, 4, embedded = listOf("en-US"), saved = emptyList()))
        assertFalse(LikeLast.wanted(synced, 2, 4, embedded = listOf("EN"), saved = emptyList()))
        assertTrue(LikeLast.wanted(synced, 2, 4, embedded = listOf("und", null, "fr"), saved = emptyList()))
    }

    @Test
    fun oneDownloadAnEpisode() {
        // Downloaded for this episode before (on, or turned off since): nothing more.
        assertFalse(LikeLast.wanted(synced, 2, 4, emptyList(), saved = listOf("en")))
        // One in another language doesn't count.
        assertTrue(LikeLast.wanted(synced, 2, 4, emptyList(), saved = listOf("ar")))
        // A file whose language isn't known might be it.
        assertFalse(LikeLast.wanted(synced, 2, 4, emptyList(), saved = listOf(null)))
    }

    @Test
    fun whyNotIsSaid() {
        // For the log. As on the TV (Korra S2): every episode has its own English subtitles, so none was looked for.
        assertEquals("the film has its own English subtitles", LikeLast.whyNot(synced, 2, 4, embedded = listOf("ar", "en-US"), saved = emptyList()))
        assertNull(LikeLast.whyNot(synced, 2, 4, embedded = listOf("ar"), saved = emptyList()))
        assertEquals("S2 E3's file wasn't lined up", LikeLast.whyNot(synced.copy(synced = false), 2, 4, emptyList(), emptyList()))
        assertEquals("it's the episode they were for", LikeLast.whyNot(synced, 2, 3, emptyList(), emptyList()))
        assertEquals("English subtitles were downloaded for it before", LikeLast.whyNot(synced, 2, 4, emptyList(), saved = listOf("en")))
        assertEquals("subtitles were downloaded for it before", LikeLast.whyNot(synced, 2, 4, emptyList(), saved = listOf(null)))
        assertEquals("last episode had no downloaded subtitles", LikeLast.whyNot(LikeLast.Last.none(2, 3), 2, 4, emptyList(), emptyList()))
        assertEquals("the language of last episode's file isn't known", LikeLast.whyNot(synced.copy(language = null), 2, 4, emptyList(), emptyList()))
    }

    // Kept per show: read back as written, and nothing that can't be read is taken for something it isn't.

    @Test
    fun keptAndReadBack() {
        val l = LikeLast.Last(5, 12, downloaded = true, synced = true, language = "en", release = "Show.S05E12.720p\tHDTV.x264-AVS",
            uploader = "subs\tmith", delayMs = -2_340L)
        val back = LikeLast.Last.decode(l.encode())!!
        assertEquals(5, back.season)
        assertEquals(12, back.number)
        assertTrue(back.downloaded && back.synced)
        assertEquals("en", back.language)
        assertEquals("Show.S05E12.720p HDTV.x264-AVS", back.release)
        assertEquals("subs mith", back.uploader)
        assertEquals(-2_340L, back.delayMs)
        assertEquals(LikeLast.Last.none(1, 2), LikeLast.Last.decode(LikeLast.Last.none(1, 2).encode()))
        val noUploader = l.copy(uploader = null, language = null)
        assertEquals(noUploader.copy(release = "Show.S05E12.720p HDTV.x264-AVS"), LikeLast.Last.decode(noUploader.encode()))
    }

    @Test
    fun whatCantBeReadIsNothing() {
        for (text in listOf(null, "", "garbage", "1\t2", "x\ty\t1\t1\ten\tr\tu\t0", "2\t3\t1\t1\ten\trel\t\tnotanumber")) {
            assertNull(text, LikeLast.Last.decode(text))
        }
        // Written by a later version with more in it: what this one knows is still read.
        val later = LikeLast.Last.decode(synced.encode() + "\tsomething\tmore")
        assertEquals(synced, later)
    }

    // Find subtitles' list: the one like last episode's first and marked, the rest as ranked.

    @Test
    fun findSubtitlesPutsItFirstAndMarksIt() {
        fun ranked(vararg r: OpenSubtitles.Result) = r.mapIndexed { i, x -> SubtitleRanker.Ranked(x, 90 - i, emptyList(), 1f) }
        val a = res("Harbor.Lights.S02E04.1080p.WEB.H264-CAKES")
        val b = res("Harbor.Lights.S02E04.720p.HDTV.x264-AVS")
        val c = res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ")
        val l = last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ")
        val list = SubtitleRanker.lastFirst(ranked(a, b, c), l, 2, 4)
        assertEquals(listOf(c, a, b), list.map { it.result })
        assertEquals(LikeLast.How.GROUP, list[0].like?.how)
        assertEquals("GGEZ", list[0].like?.shown)
        assertEquals(listOf(true, false, false), list.map { it.best })
        assertTrue(list.drop(1).all { it.like == null })
        // Without last episode's (or for another episode than this): as ranked, the first the best.
        for (again in listOf(SubtitleRanker.lastFirst(ranked(a, b, c), null, 2, 4), SubtitleRanker.lastFirst(ranked(a, b, c), l, 2, 5))) {
            assertEquals(listOf(a, b, c), again.map { it.result })
            assertEquals(listOf(true, false, false), again.map { it.best })
            assertTrue(again.all { it.like == null })
        }
    }
}
