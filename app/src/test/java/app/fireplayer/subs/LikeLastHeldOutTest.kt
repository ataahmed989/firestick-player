package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Held out: cases [LikeLast.pick] was never tuned on, written before the rule and run once it was fixed. Other shows,
 * groups and ways of naming releases than [LikeLastTest]'s; what's expected is what a person would pick as "the same
 * kind as last episode's" (or none), not what the rule happens to do.
 *
 * Run once with the rule fixed: 15 of 16. The miss was H3 (no file picked: a group between dots, Addic7ed's way). H3
 * then went into the tuning set ([LikeLastTest.aGroupBetweenDotsBeforeTheLanguage]), so it passes now without
 * counting as held out; the rule for it was checked on a second round written before it ([LikeLastHeldOut2Test]).
 *
 * 8 Dec: a file whose name doesn't say its type is now taken for an SRT, as OpenSubtitles serves them (the rule is the
 * same file type or the same pack; on the TV, Legion's episode got nothing for want of it). H5 and H6, written when
 * such a name was no likeness, now pick this episode's file by its type alone, without last episode's delay: what
 * they were about, nothing of the pack, is checked by how it's picked.
 */
class LikeLastHeldOutTest {

    private class Case(
        val name: String,
        val last: LikeLast.Last,
        val season: Int,
        val number: Int,
        val results: List<OpenSubtitles.Result>,
        /** The release expected to be picked; null for none. */
        val want: String?,
        /** Picked by its file type alone: nothing of the pack, so last episode's delay doesn't go with it. */
        val typeOnly: Boolean = false,
    )

    private var id = 1_000L

    private fun r(release: String, season: Int, number: Int, downloads: Int = 0, uploader: String = "", language: String = "en") =
        OpenSubtitles.Result(fileId = id++, release = release, language = language, downloads = downloads,
            episode = "S$season E$number", season = season, number = number, uploader = uploader)

    private fun last(release: String, season: Int, number: Int, uploader: String? = null) =
        LikeLast.Last(season, number, downloaded = true, synced = true, language = "en", release = release, uploader = uploader, delayMs = 0L)

    private val cases = listOf(
        Case("H1 same group and service, 1080p over 720p",
            last("Quiet.Valley.S01E05.1080p.AMZN.WEB-DL.DDP5.1.H.264-NTb", 1, 5), 1, 6,
            listOf(
                r("Quiet.Valley.S01E06.1080p.WEB.H264-GLHF", 1, 6, downloads = 900),
                r("Quiet.Valley.S01E06.1080p.AMZN.WEB-DL.DDP5.1.H.264-NTb", 1, 6, downloads = 300),
                r("Quiet.Valley.S01E06.720p.AMZN.WEB-DL.DDP5.1.H.264-NTb", 1, 6, downloads = 100),
            ),
            "Quiet.Valley.S01E06.1080p.AMZN.WEB-DL.DDP5.1.H.264-NTb"),
        Case("H2 HDTV group over a more downloaded one",
            last("Old.Town.S04E09.HDTV.x264-LOL", 4, 9), 4, 10,
            listOf(
                r("Old.Town.S04E10.720p.HDTV.X264-DIMENSION", 4, 10, downloads = 2_000),
                r("Old.Town.S04E10.HDTV.x264-LOL", 4, 10, downloads = 1_500),
            ),
            "Old.Town.S04E10.HDTV.x264-LOL"),
        Case("H3 Addic7ed-style names, group between dots",
            last("Old Town - 04x09 - The Well.LOL.English.C.orig.Addic7ed.com", 4, 9), 4, 10,
            listOf(
                r("Old Town - 04x10 - The Bridge.DIMENSION.English.C.orig.Addic7ed.com", 4, 10, downloads = 700),
                r("Old Town - 04x10 - The Bridge.LOL.English.C.orig.Addic7ed.com", 4, 10, downloads = 400),
            ),
            "Old Town - 04x10 - The Bridge.LOL.English.C.orig.Addic7ed.com"),
        Case("H4 the same uploader's plain WEB",
            last("Night.Shift.S02E01.WEB", 2, 1, uploader = "kaiser77"), 2, 2,
            listOf(
                r("Night.Shift.S02E02.1080p.WEB.H264-SKYFiRE", 2, 2, downloads = 800, uploader = "x"),
                r("Night.Shift.S02E02.WEB", 2, 2, downloads = 50, uploader = "kaiser77"),
            ),
            "Night.Shift.S02E02.WEB"),
        Case("H5 nothing of the same kind",
            last("Night.Shift.S02E01.1080p.WEB.H264-SKYFiRE", 2, 1), 2, 2,
            listOf(
                r("Night.Shift.S02E02.720p.HDTV.x264-SVA", 2, 2),
                r("Night.Shift.S02E02.1080p.AMZN.WEB-DL-NTb", 2, 2),
            ),
            "Night.Shift.S02E02.720p.HDTV.x264-SVA", typeOnly = true),
        Case("H6 only last episode's own file comes back",
            last("Deep.Water.S03E07.1080p.WEB.h264-ETHEL", 3, 7), 3, 8,
            listOf(
                r("Deep.Water.S03E07.1080p.WEB.h264-ETHEL", 3, 7),
                r("Deep.Water.S03E08.720p.WEB.h264-GOSSIP", 3, 8),
            ),
            "Deep.Water.S03E08.720p.WEB.h264-GOSSIP", typeOnly = true),
        Case("H7 a season's release listed under this episode",
            last("Deep.Water.S03E07.1080p.WEB.h264-ETHEL", 3, 7), 3, 8,
            listOf(
                r("Deep.Water.S03E08.720p.WEB.h264-GOSSIP", 3, 8, downloads = 600),
                r("Deep.Water.S03.1080p.WEB.h264-ETHEL", 3, 8, downloads = 90),
            ),
            "Deep.Water.S03.1080p.WEB.h264-ETHEL"),
        Case("H8 lower case last time",
            last("the.marsh.s01e02.1080p.web.h264-successfulcrab", 1, 2), 1, 3,
            listOf(
                r("The.Marsh.S01E03.1080p.WEB.H264-NHTFS", 1, 3, downloads = 500),
                r("The.Marsh.S01E03.1080p.WEB.H264-SuccessfulCrab", 1, 3, downloads = 200),
            ),
            "The.Marsh.S01E03.1080p.WEB.H264-SuccessfulCrab"),
        Case("H9 the same group's 2160p over another group's 1080p",
            last("The.Marsh.S01E02.1080p.WEB.H264-SuccessfulCrab", 1, 2), 1, 3,
            listOf(
                r("The.Marsh.S01E03.1080p.WEB.H264-NHTFS", 1, 3, downloads = 500),
                r("The.Marsh.S01E03.2160p.WEB.H265-SuccessfulCrab", 1, 3, downloads = 10),
            ),
            "The.Marsh.S01E03.2160p.WEB.H265-SuccessfulCrab"),
        Case("H10 the group second in a list of releases",
            last("The.Marsh.S01E02.1080p.WEB.H264-SuccessfulCrab", 1, 2), 1, 3,
            listOf(
                r("The.Marsh.S01E03.720p.WEB.H264-GLHF", 1, 3, downloads = 300),
                r("The.Marsh.S01E03.720p.WEB.H264-NHTFS / The.Marsh.S01E03.1080p.WEB.H264-SuccessfulCrab", 1, 3, downloads = 40),
            ),
            "The.Marsh.S01E03.720p.WEB.H264-NHTFS / The.Marsh.S01E03.1080p.WEB.H264-SuccessfulCrab"),
        Case("H11 two episodes in one file",
            last("The.Marsh.S01E02.1080p.WEB.H264-SuccessfulCrab", 1, 2), 1, 3,
            listOf(r("The.Marsh.S01E03-E04.1080p.WEB.H264-SuccessfulCrab", 1, 3)),
            null),
        Case("H12 site tags after both groups",
            last("Iron.Coast.S05E01.720p.HDTV.x264-AVS[eztv]", 5, 1), 5, 2,
            listOf(
                r("Iron.Coast.S05E02.720p.HDTV.x264-SVA[rarbg]", 5, 2, downloads = 900),
                r("Iron.Coast.S05E02.720p.HDTV.x264-AVS[rarbg]", 5, 2, downloads = 100),
            ),
            "Iron.Coast.S05E02.720p.HDTV.x264-AVS[rarbg]"),
        Case("H13 the same release's group over the same uploader on another release",
            last("Iron.Coast.S05E01.720p.HDTV.x264-AVS", 5, 1, uploader = "duke"), 5, 2,
            listOf(
                r("Iron.Coast.S05E02.1080p.WEB.H264-CAKES", 5, 2, downloads = 300, uploader = "duke"),
                r("Iron.Coast.S05E02.720p.HDTV.x264-AVS", 5, 2, downloads = 100, uploader = "elsa"),
            ),
            "Iron.Coast.S05E02.720p.HDTV.x264-AVS"),
        Case("H14 the same group by the same uploader",
            last("Iron.Coast.S05E01.720p.HDTV.x264-AVS", 5, 1, uploader = "duke"), 5, 2,
            listOf(
                r("Iron.Coast.S05E02.720p.HDTV.x264-AVS", 5, 2, downloads = 900, uploader = "elsa"),
                r("Iron.Coast.S05E02.720p.HDTV.x264-AVS", 5, 2, downloads = 80, uploader = "duke"),
            ),
            "Iron.Coast.S05E02.720p.HDTV.x264-AVS#duke"),
        Case("H15 the same group in another language",
            last("Iron.Coast.S05E01.720p.HDTV.x264-AVS", 5, 1), 5, 2,
            listOf(r("Iron.Coast.S05E02.720p.HDTV.x264-AVS", 5, 2, language = "ar")),
            null),
        Case("H16 the same plain source name",
            last("Iron Coast S05E01 WEB-DL", 5, 1), 5, 2,
            listOf(
                r("Iron.Coast.S05E02.1080p.WEB-DL.DDP5.1.H.264-FLUX", 5, 2, downloads = 700),
                r("Iron Coast S05E02 WEB-DL", 5, 2, downloads = 60),
            ),
            "Iron Coast S05E02 WEB-DL"),
    )

    @Test
    fun heldOut() {
        val wrong = ArrayList<String>()
        for (c in cases) {
            val pk = LikeLast.pick(c.results, c.last, c.season, c.number)
            val p = pk?.result
            // "release#uploader" where two results share a release.
            val got = p?.let { if (c.want?.contains('#') == true) "${it.release}#${it.uploader}" else it.release }
            if (got != c.want) wrong += "${c.name}: expected ${c.want}, got $got"
            else if (c.typeOnly && (pk?.how != LikeLast.How.FORMAT || pk.carriesDelay)) wrong += "${c.name}: by ${pk?.how}, not its type alone"
        }
        println("Held out: ${cases.size - wrong.size} of ${cases.size} as expected")
        wrong.forEach { println("  $it") }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }
}
