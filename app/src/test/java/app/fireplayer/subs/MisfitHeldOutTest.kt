package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/**
 * Held out from [MisfitTest]: written before [LineWords.fit]'s numbers were settled, run once after. English-like talk
 * (common words far more often than rare ones, as people talk), so lines of other episodes are alike by chance more
 * often than in [MisfitTest]'s made-up words.
 */
class MisfitHeldOutTest {

    private val min = 60_000L

    private val vocab = ("i you the to a it that and is of what we in this me my your for he do on be have no not are know " +
        "just with was all can get so but there like they she here go if him right about her out up now come want one " +
        "think well yes how why who see did will okay back going had would could let tell when got take them where " +
        "time look then need never good been something mean really were make us way thing over still say did off " +
        "people anything nothing help sorry wait stop please father mother house night home door water money city " +
        "police doctor captain ship island boat road river town school friend brother sister husband wife king " +
        "power fire light dark morning tomorrow tonight today year again around always maybe sure gone left found " +
        "kill dead alive run hide fight trust believe remember forget leave stay talk listen hear watch call bring " +
        "keep find give lose lost happened happen whole first last long little old new big small enough together").split(' ')

    private fun word(rnd: Random): String {
        // Zipf: the r-th word about 1/r as often as the first.
        val total = vocab.indices.sumOf { 1.0 / (it + 1) }
        var x = rnd.nextDouble() * total
        for (i in vocab.indices) { x -= 1.0 / (i + 1); if (x <= 0) return vocab[i] }
        return vocab.last()
    }

    private val everyday = listOf("I don't know.", "What are you doing here?", "Are you all right?", "I'm sorry.",
        "Let's get out of here.", "What's going on?", "We need to talk.", "Thank you.", "Are you sure?", "I'll be right back.")

    private class Line(val startMs: Long, val text: String)

    private fun episode(seed: Long, talky: Boolean, minutes: Int = 22, names: List<String> = listOf("Mara", "Tobias", "Linh")): List<Line> {
        val rnd = Random(seed * 101 + 13)
        val out = ArrayList<Line>()
        var t = 5_000L + rnd.nextInt(10_000)
        while (t < minutes * min) {
            val text = when {
                rnd.nextDouble() < 0.15 -> everyday[rnd.nextInt(everyday.size)]
                else -> {
                    val w = (0 until 2 + rnd.nextInt(9)).map { word(rnd) }.toMutableList()
                    if (rnd.nextDouble() < 0.3) w[rnd.nextInt(w.size)] = names[rnd.nextInt(names.size)]
                    w.joinToString(" ").replaceFirstChar { it.uppercase() } + if (rnd.nextBoolean()) "." else "?"
                }
            }
            out += Line(t, text)
            t += (if (talky) 1_500L else 3_000L) + rnd.nextInt(if (talky) 3_500 else 14_000)
        }
        return out
    }

    /** The film's own track: its own timing (±300 ms), SDH notes, speakers in capitals, [reword] of lines said otherwise. */
    private fun track(file: List<Line>, delayMs: Long, seed: Long, reword: Double = 0.0): List<Line> {
        val rnd = Random(seed * 7 + 1)
        return file.flatMap { l ->
            val s = l.startMs + delayMs + rnd.nextInt(600) - 300
            var text = l.text
            if (rnd.nextDouble() < reword) {
                val w = text.trimEnd('.', '?').split(' ').toMutableList()
                repeat(1 + rnd.nextInt(2)) { w[rnd.nextInt(w.size)] = word(rnd) }
                if (w.size > 3 && rnd.nextBoolean()) w.removeAt(rnd.nextInt(w.size))
                text = w.joinToString(" ") + "."
            }
            when (rnd.nextInt(10)) {
                0 -> listOf(Line(s - 1_000, "(GLASS SHATTERS)"), Line(s, text))
                1 -> listOf(Line(s, "MARA: $text"))
                2 -> listOf(Line(s, "<i>$text</i>"))
                else -> listOf(Line(s, text))
            }
        }.sortedBy { it.startMs }
    }

    private class Case(val name: String, val film: List<Line>, val file: List<Line>, val toMs: Long, val fromMs: Long = 0,
        /** true: doesn't fit; false: fits; null: too little to tell. */
        val different: Boolean?)

    private fun cases(): List<Case> {
        val e1 = episode(1, talky = true)
        val e2 = episode(2, talky = false)
        val e3 = episode(3, talky = true)
        val e4 = episode(4, talky = true)
        val e5 = episode(5, talky = false)
        val e6 = episode(6, talky = true)
        val e7 = episode(7, talky = true)
        val e8 = episode(8, talky = true)
        val otherShow = episode(9, talky = true, names = listOf("Rourke", "Delia", "Sam"))
        val recap = e6.filter { it.startMs in 12 * min..(13 * min + 30_000) }.mapIndexed { i, l -> Line(3_000L + i * 4_000L, l.text) }
        val afterRecap = episode(10, talky = true).map { Line(it.startMs + 100_000L, it.text) }
        return listOf(
            Case("H1 the film's own file, talky, +0.8 s", track(e1, 800, 1), e1, 10 * min, different = false),
            Case("H2 the film's own file, sparse, -2.4 s", track(e2, -2_400, 2), e2, 16 * min, different = false),
            Case("H3 the film's own file, 4 minutes later", track(e3, 4 * min, 3), e3, 16 * min, fromMs = 4 * min, different = false),
            Case("H4 another episode, talky", track(e4, 1_000, 4), e7, 12 * min, different = true),
            Case("H5 another episode, sparse", track(e5, 0, 5), e2, 20 * min, different = true),
            Case("H6 the episode before, after this one's recap of it", track(recap + afterRecap, 500, 6), e6, 15 * min, different = true),
            Case("H7 the film's own file said otherwise (60% of lines)", track(e8, 1_500, 8, reword = 0.6), e8, 12 * min, different = false),
            Case("H8 two and a half minutes of another episode", track(e4, 0, 4), e7, 150_000L, different = null),
            Case("H9 an episode of another show", track(e1, 0, 1), otherShow, 12 * min, different = true),
        )
    }

    @Test
    fun heldOut() {
        val results = cases().map { c ->
            val film = c.film.filter { it.startMs in c.fromMs..c.toMs }.map { LineWords.Line(it.startMs, LineWords.words(it.text)) }
                .filter { it.words.isNotEmpty() }
            val f = LineWords.fit(film, LineWords.Index(c.file.map { LineWords.Line(it.startMs, LineWords.words(it.text)) }), 0)
            val got = f?.different
            Triple(c.name, got == c.different, "want ${c.different}, got $got: $f")
        }
        val passed = results.count { it.second }
        println("misfit held-out: $passed of ${results.size}")
        for ((name, ok, note) in results) println("  ${if (ok) "ok  " else "FAIL"} $name: $note")
        assertEquals(results.filter { !it.second }.joinToString("\n") { "${it.first}: ${it.third}" }, results.size, passed)
    }
}
