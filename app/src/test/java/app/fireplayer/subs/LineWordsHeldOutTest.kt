package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs

/**
 * Held out: cases [LineWords] was never tuned on, written before its rules and run once they were fixed. Made-up scenes
 * shaped like what the Max sees: the film's own track (SDH notes, speakers, italics, lines split or joined, its own
 * timing) against a downloaded file (another source's timing, capitals, dashes, a few words different), and the
 * cases where it must not be sure (another episode, a recap, another language, a break). What's expected is what a
 * person comparing the two would say.
 */
class LineWordsHeldOutTest {

    private class Case(
        val name: String,
        val film: List<Pair<Long, String>>,
        val file: List<Pair<Long, String>>,
        /** The delay expected (within [tolMs]), or null: not sure. */
        val want: Long?,
        val tolMs: Long = 150,
        /** Only the film's cues starting before this count (what has loaded). */
        val loadedMs: Long = Long.MAX_VALUE,
        val rangeMs: Long = 60_000,
    )

    // A talky scene, as the downloaded file has it (start times, ms).
    private val harbor = listOf(
        2_000L to "Where were you last night?",
        4_500L to "At the lighthouse. Dad needed help with the lamp.",
        8_600L to "The lamp's been broken for weeks.",
        11_000L to "Not anymore. We fixed it.",
        13_500L to "You could have called me.",
        15_800L to "My phone died somewhere near the pier.",
        19_400L to "That's what you said last time.",
        21_600L to "Because it happened last time, too!",
        24_400L to "Okay. Okay.",
        27_000L to "Did anyone see the boat come in?",
        29_800L to "Mrs. Calloway did. She saw lights on the water around midnight.",
        35_000L to "Nobody goes out that late in winter.",
        38_100L to "Somebody did.",
        39_600L to "Then we should talk to the harbor master before he leaves.",
        44_000L to "He leaves at six.",
        45_800L to "Then we'd better hurry.",
    )

    private fun at(lines: List<Pair<Long, String>>, delay: Long, jitter: LongArray = LongArray(0)) =
        lines.mapIndexed { i, (t, s) -> t + delay + (jitter.getOrNull(i % maxOf(jitter.size, 1)) ?: 0L) to s }

    private val cases = listOf(
        Case("H1 the film's SDH track, the same timing, its first 15 s only",
            film = listOf(500L to "[wind howling]") + at(harbor, -500).map { (t, s) ->
                t to when {
                    s.startsWith("Where") -> "JUNE: $s"
                    s.startsWith("Not anymore") -> "(sighs) $s"
                    s.startsWith("My phone") -> "<i>$s</i>"
                    else -> s
                }
            },
            file = harbor, want = -500, loadedMs = 15_000),
        Case("H2 the film splits long lines, another source's timing, +6.4 s",
            film = at(harbor, 6_400, longArrayOf(-210, 120, 250, -90, 30, -180, 160, 0)).flatMap { (t, s) ->
                when {
                    s.startsWith("At the lighthouse") -> listOf(t to "At the lighthouse.", t + 1_700 to "Dad needed help with the lamp.")
                    s.startsWith("Mrs. Calloway") -> listOf(t to "Mrs. Calloway did.", t + 1_500 to "She saw lights on the water around midnight.")
                    s.startsWith("Then we should") -> listOf(t to "Then we should talk to the harbor master", t + 2_100 to "before he leaves.")
                    else -> listOf(t to s)
                }
            },
            file = harbor, want = 6_400, loadedMs = 30_000),
        Case("H3 another episode of the show: some of the same short and common lines, elsewhere",
            film = harbor,
            file = listOf(
                1_500L to "Okay. Okay.",
                6_000L to "The ferry's late again.",
                9_800L to "Then we'd better hurry.",
                14_000L to "Did anyone see Dad this morning?",
                18_500L to "He went out before sunrise.",
                23_000L to "Somebody did.",
                31_000L to "That's what you said last time.",
                36_000L to "I'll ask the harbor master.",
                41_000L to "Where were you last night?",
            ),
            want = null),
        Case("H4 the file in capitals with dashes, the film joining two lines, +2.0 s",
            film = at(harbor, 2_000).let { l ->
                val i = l.indexOfFirst { it.second == "Somebody did." }
                l.take(i) + listOf(l[i].first to "- Somebody did.\n- Then we should talk to the harbor master before he leaves.") + l.drop(i + 2)
            },
            file = harbor.map { (t, s) -> t to "- " + s.uppercase() },
            want = 2_000),
        Case("H5 the film opens on a recap of last episode, and the file is last episode's",
            film = listOf(
                1_000L to "Previously: the lamp went dark the night the boat went missing.",
                3_400L to "If it comes back, we'll be ready for it.",
                5_600L to "Nobody is ready for that storm.",
            ) + at(harbor, 9_000),
            file = listOf(
                12_000L to "Did you hear what happened at the dock?",
                30_000L to "The lamp went dark the night the boat went missing.",
                32_400L to "If it comes back, we'll be ready for it.",
                34_600L to "Nobody is ready for that storm.",
                60_000L to "Get some sleep, all of you.",
                75_000L to "We leave before first light.",
            ),
            want = null),
        Case("H6 the film's track in Spanish, the file in English",
            film = listOf(
                2_000L to "¿Dónde estuviste anoche?",
                4_500L to "En el faro. Papá necesitaba ayuda con la lámpara.",
                8_600L to "La lámpara lleva semanas rota.",
                11_000L to "Ya no. La arreglamos.",
                13_500L to "Podrías haberme llamado.",
                15_800L to "Se me murió el teléfono cerca del muelle.",
            ),
            file = harbor, want = null),
        Case("H7 a few words different in many lines, +3.0 s",
            film = at(harbor, 3_000).map { (t, s) ->
                t to when (s) {
                    "Where were you last night?" -> "So, where were you last night?"
                    "The lamp's been broken for weeks." -> "The lamp has been broken for weeks."
                    "You could have called me." -> "You could've called me, you know."
                    "That's what you said last time." -> "That's what you said the last time."
                    "Nobody goes out that late in winter." -> "No one goes out that late in winter."
                    "Then we'd better hurry." -> "Then we had better hurry."
                    else -> s
                }
            },
            file = harbor, want = 3_000),
        Case("H8 sparse lines, one every eight seconds",
            film = at(harbor.filterIndexed { i, _ -> i % 3 == 0 }.mapIndexed { i, (_, s) -> 3_000L + i * 8_000 to s }, -1_200),
            file = harbor.filterIndexed { i, _ -> i % 3 == 0 }.mapIndexed { i, (_, s) -> 3_000L + i * 8_000 to s },
            want = -1_200, loadedMs = 40_000),
        Case("H9 a break in the stretch: half the lines one delay, half another",
            film = harbor.mapIndexed { i, (t, s) -> t + (if (i < 8) 1_000L else 31_000L) to s },
            file = harbor, want = null),
    )

    @Test
    fun heldOut() {
        val wrong = ArrayList<String>()
        for (c in cases) {
            val film = c.film.filter { it.first < c.loadedMs }.map { LineWords.Line(it.first, LineWords.words(it.second)) }
            val file = LineWords.Index(c.file.map { LineWords.Line(it.first, LineWords.words(it.second)) })
            val m = LineWords.match(film, file, 0, c.rangeMs)
            val got = m?.takeIf { it.sure }?.delayMs
            val ok = if (c.want == null) got == null else got != null && abs(got - c.want) <= c.tolMs
            println("${if (ok) "ok  " else "MISS"} ${c.name}: ${m ?: "nothing alike"}")
            if (!ok) wrong += c.name
        }
        assertEquals("missed: $wrong", 0, wrong.size)
    }
}
