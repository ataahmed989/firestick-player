package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Held out: like last episode's when a file's type isn't in its name ([LikeLast.pick]): OpenSubtitles serves SRT, so a
 * file that doesn't say is taken for one. Written before that rule and run once it was in. On the TV, Legion of Super
 * Heroes E8 got nothing after E7's file ("none of the 3 results is of the same kind"): no group, no source, an anonymous
 * uploader, so only the file type could say.
 */
class LikeLastHeldOut4Test {

    private var id = 1L

    private class Case(val name: String, val last: String, val lastBy: String?, val lastFormat: String,
                       val results: List<Triple<String, String, String>>, val want: Int?, val delay: Boolean? = null)

    private val cases = listOf(
        Case("L1 the first episode file for this one, neither saying its type, last time's an .srt",
            "Legion Of Super Heroes - S01e07 - Brain Drain", "Anonymous", "srt", listOf(
                Triple("Legion Of Super Heroes - S01e08 - Lightning Storm", "Anonymous", "Legion Of Super Heroes - S01e08 - Lightning Storm"),
                Triple("Legion.of.Super.Heroes.S01E08.DVDRip.XviD-SAiNTS", "someone", "Legion.of.Super.Heroes.S01E08.DVDRip.XviD-SAiNTS"),
            ), want = 0, delay = false),
        Case("L2 last time's type not kept (an older record): the first", "Show.S01E02.HDTV.x264-LOL", null, "", listOf(
            Triple("Show S01E03", "", "Show S01E03"),
            Triple("Show.S01E03.720p.WEB-DL", "", "Show.S01E03.720p.WEB-DL.srt"),
        ), want = 0, delay = false),
        Case("L3 one not saying its type over an .ass, last time's an .srt", "Show.S01E02.HDTV.x264-LOL", null, "srt", listOf(
            Triple("Show.S01E03.720p.WEB-DL", "", "Show.S01E03.720p.WEB-DL.ass"),
            Triple("Show S01E03 English", "", "Show S01E03 English"),
        ), want = 1, delay = false),
        Case("L4 last time's an .ass: one not saying its type isn't one", "Show.S01E02.HDTV.x264-LOL", null, "ass", listOf(
            Triple("Show S01E03 English", "", "Show S01E03 English"),
            Triple("Show.S01E03.720p.WEB-DL", "", "Show.S01E03.720p.WEB-DL.srt"),
        ), want = null),
        Case("L5 the pack, neither saying its type", "Show.S01E02.1080p.WEB-DL.DDP5.1.H.264-NTb", null, "srt", listOf(
            Triple("Show S01E03", "", "Show S01E03"),
            Triple("Show.S01E03.1080p.WEB-DL.DDP5.1.H.264-NTb", "", "Show.S01E03.1080p.WEB-DL.DDP5.1.H.264-NTb"),
        ), want = 1, delay = true),
    )

    @Test
    fun heldOut() {
        val wrong = ArrayList<String>()
        for (c in cases) {
            val (s, e) = 1 to 3
            val results = c.results.mapIndexed { i, (release, by, file) ->
                OpenSubtitles.Result(fileId = id++, release = release, language = "en", downloads = 1_000 - i * 100, episode = null,
                    season = s, number = if (release.contains("e08", ignoreCase = true)) 8 else e, uploader = by, fileName = file)
            }
            val number = results.first().number
            val last = LikeLast.Last(s, number - 1, downloaded = true, synced = true, language = "en", release = c.last, uploader = c.lastBy,
                delayMs = 1_000L, format = c.lastFormat)
            val p = LikeLast.pick(results, last, s, number)
            val got = p?.let { results.indexOf(it.result) }
            val ok = got == c.want && (c.delay == null || p?.carriesDelay == c.delay)
            println("${if (ok) "ok  " else "MISS"} ${c.name}: ${p?.let { "#$got ${it.how} (${it.shown}), delay ${it.carriesDelay}" } ?: "none"}")
            if (!ok) wrong += c.name
        }
        assertEquals("held-out misses: $wrong", emptyList<String>(), wrong)
    }
}
