package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Held out, second round: names with the release group between dots before the language (as Addic7ed's are on
 * OpenSubtitles), which the first round's one miss (H3) was about. Written before the rule for them, run once it was
 * fixed; another show and other groups than the case it was tuned on. What's expected is what a person would pick.
 *
 * 8 Dec: a file whose name doesn't say its type is now taken for an SRT, as OpenSubtitles serves them (the rule is the
 * same file type or the same pack). R3 and R6, written when such a name was no likeness, now pick this episode's file
 * by its type alone, without last episode's delay: what they were about, no group to go by, is checked by how.
 */
class LikeLastHeldOut2Test {

    private class Case(
        val name: String, val last: String, val results: List<String>, val want: String?, val wantSeason: Int = 3, val wantNumber: Int = 6,
        /** Picked by its file type alone: no group, so last episode's delay doesn't go with it. */
        val typeOnly: Boolean = false,
    )

    private val cases = listOf(
        Case("R1 hearing-impaired last time, the same group without",
            "Lantern Bay - 03x05 - Driftwood.FLEET.English.HI.C.orig.Addic7ed.com",
            listOf("Lantern Bay - 03x06 - Low Tide.AVS.English.HI.C.orig.Addic7ed.com", "Lantern Bay - 03x06 - Low Tide.FLEET.English.C.orig.Addic7ed.com"),
            "Lantern Bay - 03x06 - Low Tide.FLEET.English.C.orig.Addic7ed.com"),
        Case("R2 two groups joined last time, one of them now",
            "Lantern Bay - 03x05 - Driftwood.KILLERS-AVS.English.C.orig.Addic7ed.com",
            listOf("Lantern Bay - 03x06 - Low Tide.DIMENSION.English.C.orig.Addic7ed.com", "Lantern Bay - 03x06 - Low Tide.AVS.English.C.orig.Addic7ed.com"),
            "Lantern Bay - 03x06 - Low Tide.AVS.English.C.orig.Addic7ed.com"),
        Case("R3 other groups only",
            "Lantern Bay - 03x05 - Driftwood.FLEET.English.C.orig.Addic7ed.com",
            listOf("Lantern Bay - 03x06 - Low Tide.LOL.English.C.orig.Addic7ed.com", "Lantern Bay - 03x06 - Low Tide.SVA.English.C.orig.Addic7ed.com"),
            "Lantern Bay - 03x06 - Low Tide.LOL.English.C.orig.Addic7ed.com", typeOnly = true),
        Case("R4 between dots last time, after a hyphen now",
            "Lantern Bay - 03x05 - Driftwood.FLEET.English.C.orig.Addic7ed.com",
            listOf("Lantern.Bay.S03E06.720p.HDTV.x264-AVS", "Lantern.Bay.S03E06.720p.HDTV.x264-FLEET"),
            "Lantern.Bay.S03E06.720p.HDTV.x264-FLEET"),
        Case("R5 after a hyphen last time, between dots now",
            "Lantern.Bay.S03E05.HDTV.x264-LOL",
            listOf("Lantern Bay - 03x06 - Low Tide.DIMENSION.English.C.orig.Addic7ed.com", "Lantern Bay - 03x06 - Low Tide.LOL.English.C.orig.Addic7ed.com"),
            "Lantern Bay - 03x06 - Low Tide.LOL.English.C.orig.Addic7ed.com"),
        Case("R6 a group's name in last episode's title is no group",
            "Lantern Bay - 03x05 - The Killers.LOL.English.C.orig.Addic7ed.com",
            listOf("Lantern Bay - 03x06 - Low Tide.KILLERS.English.C.orig.Addic7ed.com"),
            "Lantern Bay - 03x06 - Low Tide.KILLERS.English.C.orig.Addic7ed.com", typeOnly = true),
        Case("R7 releases joined with a plus",
            "Lantern Bay - 03x05 - Driftwood.HDTV.LOL+720p.DIMENSION.English.C.orig.Addic7ed.com",
            listOf("Lantern Bay - 03x06 - Low Tide.720p.SVA.English.C.orig.Addic7ed.com", "Lantern Bay - 03x06 - Low Tide.720p.DIMENSION.English.C.orig.Addic7ed.com"),
            "Lantern Bay - 03x06 - Low Tide.720p.DIMENSION.English.C.orig.Addic7ed.com"),
        Case("R8 numbered for this episode by the site, named for another",
            "Lantern Bay - 03x05 - Driftwood.FLEET.English.C.orig.Addic7ed.com",
            listOf("Lantern Bay - 03x07 - Storm.FLEET.English.C.orig.Addic7ed.com"),
            null),
    )

    @Test
    fun heldOut() {
        var id = 5_000L
        val wrong = ArrayList<String>()
        for (c in cases) {
            val last = LikeLast.Last(3, 5, downloaded = true, synced = true, language = "en", release = c.last, uploader = null, delayMs = 0L)
            val results = c.results.mapIndexed { i, r ->
                OpenSubtitles.Result(fileId = id++, release = r, language = "en", downloads = 500 - i * 100, episode = "S3 E6", season = 3, number = 6)
            }
            val pk = LikeLast.pick(results, last, c.wantSeason, c.wantNumber)
            val got = pk?.result?.release
            if (got != c.want) wrong += "${c.name}: expected ${c.want}, got $got"
            else if (c.typeOnly && (pk?.how != LikeLast.How.FORMAT || pk.carriesDelay)) wrong += "${c.name}: by ${pk?.how}, not its type alone"
        }
        println("Held out (round 2): ${cases.size - wrong.size} of ${cases.size} as expected")
        wrong.forEach { println("  $it") }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }
}
