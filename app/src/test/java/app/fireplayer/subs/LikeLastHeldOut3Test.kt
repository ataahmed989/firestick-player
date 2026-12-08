package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Held out: like last episode's by file type and pack ([LikeLast.pick]), cases the rule was never tuned on, written before
 * it and run once it was fixed. What's expected is what a person keeping a show's subtitles alike would pick.
 */
class LikeLastHeldOut3Test {

    private var id = 1L

    private class Case(val name: String, val last: String, val lastBy: String?, val lastFormat: String,
                       val results: List<Triple<String, String, String>>, val want: Int?, val delay: Boolean? = null)

    private val cases = listOf(
        Case("K1 the same Blu-ray release, another uploader, over the uploader's HDTV file", "Avatar.The.Legend.of.Korra.S02E04.1080p.BluRay.x264-DEiMOS",
            "kitkat", "srt", listOf(
                Triple("Korra S02E05 WEB-DL", "someone", "Korra S02E05 WEB-DL.ass"),
                Triple("The.Legend.of.Korra.S02E05.1080p.BluRay.x264-DEiMOS", "other", "The.Legend.of.Korra.S02E05.1080p.BluRay.x264-DEiMOS.srt"),
                Triple("Legend of Korra 2x05 720p HDTV", "kitkat", "Legend of Korra 2x05 720p HDTV.srt"),
            ), want = 1, delay = true),
        Case("K2 nothing of the pack, an .ass like last time over the more downloaded .srt", "Show.S01E02.WEBRip.x264-ION10", null, "ass", listOf(
            Triple("Show.S01E03.HDTV.x264-KILLERS", "", "Show.S01E03.HDTV.x264-KILLERS.srt"),
            Triple("Show S01E03 subs", "", "Show S01E03 subs.ass"),
        ), want = 1, delay = false),
        Case("K3 neither pack nor file type", "Show.S01E02.WEBRip.x264-ION10", null, "srt", listOf(
            Triple("Show.S01E03.720p.HDTV.x264-KILLERS", "", "Show.S01E03.720p.HDTV.x264-KILLERS.ass"),
            Triple("Show.S01E03.1080p.AMZN.WEB-DL-NTb", "", "Show.S01E03.1080p.AMZN.WEB-DL-NTb.sub"),
        ), want = null),
        Case("K4 the uploader's batch over another release of the same type", "Show 1x02", "subscene_guy", "srt", listOf(
            Triple("Show.S01E03.1080p.WEB-NTb", "other", "Show.S01E03.1080p.WEB-NTb.srt"),
            Triple("Show 1x03", "subscene_guy", "Show 1x03.srt"),
        ), want = 1, delay = true),
        Case("K5 the pack in another file type over another release in the same type", "Show.S03E01.720p.HDTV.x264-AVS", null, "srt", listOf(
            Triple("Show.S03E02.1080p.WEB-DL-NTb", "", "Show.S03E02.1080p.WEB-DL-NTb.srt"),
            Triple("Show.S03E02.720p.HDTV.x264-AVS", "", "Show.S03E02.720p.HDTV.x264-AVS.ass"),
        ), want = 1, delay = true),
        Case("K6 two of the pack: the one in last time's file type", "Show.S03E01.720p.HDTV.x264-AVS", null, "ass", listOf(
            Triple("Show.S03E02.720p.HDTV.x264-AVS", "a", "Show.S03E02.720p.HDTV.x264-AVS.srt"),
            Triple("Show.S03E02.720p.HDTV.x264-AVS", "b", "Show.S03E02.720p.HDTV.x264-AVS.ass"),
        ), want = 1, delay = true),
    )

    @Test
    fun heldOut() {
        val wrong = ArrayList<String>()
        for (c in cases) {
            val results = c.results.mapIndexed { i, (release, by, file) ->
                OpenSubtitles.Result(fileId = id++, release = release, language = "en", downloads = 1_000 - i * 100, episode = null,
                    season = c.ep().first, number = c.ep().second, uploader = by, fileName = file)
            }
            val (s, e) = c.ep()
            val last = LikeLast.Last(s, e - 1, downloaded = true, synced = true, language = "en", release = c.last, uploader = c.lastBy,
                delayMs = 1_000L, format = c.lastFormat)
            val p = LikeLast.pick(results, last, s, e)
            val got = p?.let { results.indexOf(it.result) }
            val ok = got == c.want && (c.delay == null || p?.carriesDelay == c.delay)
            println("${if (ok) "ok  " else "MISS"} ${c.name}: ${p?.let { "#$got ${it.how} (${it.shown}), delay ${it.carriesDelay}" } ?: "none"}")
            if (!ok) wrong += c.name
        }
        assertEquals("missed: $wrong", 0, wrong.size)
    }

    private fun Case.ep(): Pair<Int, Int> = when {
        last.contains("S02E04") -> 2 to 5
        last.contains("S03E01") -> 3 to 2
        else -> 1 to 3
    }
}
