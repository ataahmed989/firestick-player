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
        file: String = "",
        hash: Boolean = false,
    ) = OpenSubtitles.Result(
        fileId = id++, release = release, language = language, downloads = downloads,
        episode = if (season > 0 && number > 0) "S$season E$number" else null, season = season, number = number,
        machine = machine, uploader = uploader, fileName = file, hashMatch = hash,
    )

    private fun last(release: String, uploader: String? = null, language: String? = "en", season: Int = 2, number: Int = 3, format: String = "") =
        LikeLast.Last(season, number, downloaded = true, synced = true, language = language, release = release,
            uploader = uploader, delayMs = 1_250L, format = format)

    private fun pick(last: LikeLast.Last, vararg results: OpenSubtitles.Result, season: Int = 2, number: Int = 4) =
        LikeLast.pick(results.toList(), last, season, number)

    /** Nothing of the pack: only the file type goes (both SRTs, a name not saying being one), and no delay with it. */
    private fun typeOnly(p: LikeLast.Pick?, what: String? = null) {
        assertEquals(what, LikeLast.How.FORMAT, p?.how)
        assertFalse(what, p!!.carriesDelay)
    }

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
            typeOnly(pick(last("Harbor.Lights.S02E03.WEBRip", uploader = who), res("Some.Other.S02E04.HDTV", uploader = who)), who)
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
        typeOnly(pick(last("Brooklyn Nine-Nine S03E03 720p HDTV x264", season = 3, number = 3),
            res("Brooklyn Nine-Nine S03E04 1080p WEB", season = 3, number = 4), season = 3, number = 4))
        typeOnly(pick(last("Spider-Verse.S01E03.WEB.H264", season = 1, number = 3),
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
    fun theSameReleaseBeatsGroupAndUploader() {
        // The very release (group and source both): timed as last episode's file was, whoever uploaded it.
        val want = res("Harbor.Lights.S02E04.1080p.WEB.H264-GGEZ", uploader = "other")
        val p = pick(last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ", uploader = "subsmith"),
            res("Harbor.Lights.S02E04.720p.HDTV.x264-GGEZ", uploader = "subsmith"), want)
        assertEquals(want, p?.result)
        assertEquals(LikeLast.How.GROUP, p?.how)
    }

    @Test
    fun theSameFileTypeAloneIsPicked() {
        // Nothing alike in the release or uploader: the first of the same file type (as the results are ordered).
        val want = res("Harbor Lights 2x04", file = "Harbor Lights 2x04.ass")
        val p = pick(last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ", format = "ass"),
            res("Harbor.Lights.S02E04.720p.HDTV.x264-AVS", file = "Harbor.Lights.S02E04.720p.HDTV.x264-AVS.srt", downloads = 9_000), want)
        assertEquals(want, p?.result)
        assertEquals(LikeLast.How.FORMAT, p?.how)
        assertEquals("ASS", p?.shown)
    }

    @Test
    fun neitherTheSamePackNorFileTypeIsNotPicked() {
        assertNull(pick(last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ", format = "ass"),
            res("Harbor.Lights.S02E04.720p.HDTV.x264-AVS", file = "Harbor.Lights.S02E04.720p.HDTV.x264-AVS.srt")))
        // A file whose name doesn't say its type is taken for an SRT (what the site serves): no likeness to an .ass.
        assertNull(pick(last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ", format = "ass"), res("Harbor.Lights.S02E04.720p.HDTV.x264-AVS")))
    }

    @Test
    fun aFileNotSayingItsTypeIsTakenForAnSrt() {
        // As on the TV (Legion of Super Heroes E7 to E8): no group, no source, an anonymous uploader, and the type
        // unsaid on one side or the other: an SRT either way, so the first for this episode is picked.
        val want = res("Harbor Lights - S02e04 - The Pier", uploader = "Anonymous")
        val p = pick(last("Harbor Lights - S02e03 - The Storm", uploader = "Anonymous", format = "srt"), want,
            res("Harbor.Lights.S02E04.720p.HDTV.x264-AVS", file = "Harbor.Lights.S02E04.720p.HDTV.x264-AVS.ass"))
        assertEquals(want, p?.result)
        assertEquals(LikeLast.How.FORMAT, p?.how)
        assertEquals("SRT", p?.shown)
        assertFalse(p!!.carriesDelay)
        // Last episode's type not kept (an older record): an SRT too.
        assertEquals(LikeLast.How.FORMAT, pick(last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ"), res("Harbor Lights 2x04", file = "a.srt"))?.how)
    }

    @Test
    fun whyNoneSaysWhatKeptEachOut() {
        val l = last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ", uploader = "subsmith", format = "ass")
        val why = LikeLast.whyNone(listOf(res("Harbor.Lights.S02E04.720p.HDTV.x264-AVS", file = "x.srt", uploader = "other"),
            res("Harbor.Lights.S02E05.720p.HDTV.x264-AVS", number = 5), res("Harbor Lights 2x04", machine = true)), l, 2, 4)
        assertEquals("last: ass, by subsmith; Harbor.Lights.S02E04.720p.HDTV.x264-AVS: type srt, by other, not of the pack; " +
            "Harbor.Lights.S02E05.720p.HDTV.x264-AVS: listed as S2 E5; Harbor Lights 2x04: machine translated", why)
    }

    @Test
    fun theSamePackBeatsTheSameFileType() {
        val want = res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", file = "x.srt")
        val p = pick(last("Harbor.Lights.S02E03.1080p.WEB.H264-GGEZ", format = "ass"), res("Harbor Lights 2x04", file = "y.ass"), want)
        assertEquals(want, p?.result)
    }

    @Test
    fun theSameFileTypeBreaksATieInThePack() {
        val want = res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", file = "b.ass")
        val p = pick(last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ", format = "ass"),
            res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", file = "a.srt", downloads = 5_000), want)
        assertEquals(want, p?.result)
    }

    @Test
    fun lastEpisodesDelayGoesWithTheSamePackOnly() {
        val l = last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ", uploader = "subsmith", format = "srt")
        // The same group, or the same uploader: timed alike, so last episode's delay is the best start.
        assertTrue(pick(l, res("Harbor.Lights.S02E04.1080p.WEB.H264-GGEZ"))!!.carriesDelay)
        assertTrue(pick(l, res("Harbor Lights 2x04", uploader = "subsmith"))!!.carriesDelay)
        // Only the source or the file type alike: another timing as likely as not.
        val bySource = pick(last("Harbor.Lights.S02E03.720p.WEB.H264", format = "srt"), res("Harbor.Lights.S02E04.720p.WEB.H264"))!!
        assertEquals(LikeLast.How.SOURCE, bySource.how)
        assertFalse(bySource.carriesDelay)
        assertFalse(pick(l, res("Harbor Lights 2x04", file = "a.srt"))!!.carriesDelay)
        // Made for this very video (its hash): timed to it, whatever last episode's needed.
        assertFalse(pick(l, res("Harbor.Lights.S02E04.1080p.WEB.H264-GGEZ", hash = true))!!.carriesDelay)
    }

    @Test
    fun fileTypes() {
        assertEquals("srt", LikeLast.formatOf("Show.S01E02.SRT"))
        assertEquals("ass", LikeLast.formatOf("a/b/Show.S01E02.en.ass"))
        assertEquals("vtt", LikeLast.formatOf("x.vtt"))
        assertEquals("", LikeLast.formatOf("Show.S01E02.720p.WEB-GGEZ"))
        assertEquals("", LikeLast.formatOf(""))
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
        typeOnly(pick(last("Harbor.Lights.S02E03.1080p.WEB-DL"), res("Harbor.Lights.S02E04.720p.HDTV-DL")))
        typeOnly(pick(last("Harbor.Lights.S02E03.720p.HDTV.x264-ENG"), res("Harbor.Lights.S02E04.1080p.WEB.H264-ENG")))
    }

    @Test
    fun aReleaseThatSaysNothingIsNotTheSameSource() {
        typeOnly(pick(last("Harbor.Lights.S02E03"), res("Harbor.Lights.S02E04")))
        typeOnly(pick(last("English"), res("English")))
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
        // No group, only the title's words: nothing of the pack to go by, only the file type.
        typeOnly(pick(last("Harbor - 02x03 - Pilot Part 2.English.C.orig.Addic7ed.com"), res("Harbor - 02x04 - Part 3.English.C.orig.Addic7ed.com")))
        typeOnly(pick(last("Harbor - 02x03 - Pilot.English.C.orig.Addic7ed.com"), res("Harbor - 02x04 - Pilot.English.C.orig.Addic7ed.com")))
    }

    // When to look for one at all.

    private val synced = last("Harbor.Lights.S02E03.720p.WEB.H264-GGEZ")

    @Test
    fun lookedForAfterADownloadedFileWhetherOrNotItWasLinedUp() {
        // Null: looked for. Whatever this episode has of its own (as Korra's English) or had downloaded, it's looked for.
        assertNull(LikeLast.whyNot(synced, 2, 4))
        assertEquals("nothing kept for the show", LikeLast.whyNot(null, 2, 4))
        // The film's own subtitles or none, last time.
        assertEquals("last episode had no downloaded subtitles", LikeLast.whyNot(LikeLast.Last.none(2, 3), 2, 4))
        // A downloaded file was last on, whether or not auto sync got there (it gave up, or a delay was set by hand).
        assertNull(LikeLast.whyNot(synced.copy(synced = false), 2, 4))
        assertEquals("the language of last episode's file isn't known", LikeLast.whyNot(synced.copy(language = null), 2, 4))
    }

    @Test
    fun lastEpisodesDelayOnlyFromAFileLinedUpAndOfTheSamePack() {
        val group = LikeLast.Pick(res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ"), LikeLast.How.GROUP, "GGEZ")
        val uploader = LikeLast.Pick(res("Harbor.Lights.S02E04.720p.WEB.H264", uploader = "subsmith"), LikeLast.How.UPLOADER, "subsmith")
        val type = LikeLast.Pick(res("Harbor.Lights.S02E04.1080p.WEB.H264-OTHER"), LikeLast.How.FORMAT, "SRT")
        val forThisFile = LikeLast.Pick(res("Harbor.Lights.S02E04.720p.WEB.H264-GGEZ", hash = true), LikeLast.How.GROUP, "GGEZ")
        assertEquals(1_250L, LikeLast.startDelay(synced, group))
        assertEquals(1_250L, LikeLast.startDelay(synced, uploader))
        // Not lined up last time: nothing to start from, it's found afresh.
        assertNull(LikeLast.startDelay(synced.copy(synced = false), group))
        // Another kind of file, or one made for this very video: timed its own way.
        assertNull(LikeLast.startDelay(synced, type))
        assertNull(LikeLast.startDelay(synced, forThisFile))
    }

    @Test
    fun notForTheSameEpisodeAgain() {
        assertEquals("it's the episode they were for", LikeLast.whyNot(synced, 2, 3))
        // Last time's was another season's: this one is still another episode.
        assertNull(LikeLast.whyNot(synced, 3, 3))
    }

    @Test
    fun offUnlessTurnedOn() {
        // Never set (or not readable): Off. What's kept stays as it was.
        assertEquals(LikeLast.Mode.OFF, LikeLast.Mode.of(null))
        assertEquals(LikeLast.Mode.OFF, LikeLast.Mode.of("later"))
        assertEquals(LikeLast.Mode.ASK, LikeLast.Mode.of("ask"))
        assertEquals(LikeLast.Mode.AUTO, LikeLast.Mode.of("auto"))
        assertEquals(LikeLast.Mode.OFF, LikeLast.Mode.of("off"))
    }

    // Kept per show: read back as written, and nothing that can't be read is taken for something it isn't.

    @Test
    fun keptAndReadBack() {
        val l = LikeLast.Last(5, 12, downloaded = true, synced = true, language = "en", release = "Show.S05E12.720p\tHDTV.x264-AVS",
            uploader = "subs\tmith", delayMs = -2_340L, format = "ass")
        val back = LikeLast.Last.decode(l.encode())!!
        assertEquals(5, back.season)
        assertEquals(12, back.number)
        assertTrue(back.downloaded && back.synced)
        assertEquals("en", back.language)
        assertEquals("Show.S05E12.720p HDTV.x264-AVS", back.release)
        assertEquals("subs mith", back.uploader)
        assertEquals(-2_340L, back.delayMs)
        assertEquals("ass", back.format)
        // Kept before the file type was: read with none.
        assertEquals("", LikeLast.Last.decode(l.encode().substringBeforeLast('\t'))!!.format)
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
