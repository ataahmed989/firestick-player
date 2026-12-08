package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/**
 * Held out from [MisfitTest]: written before [LineWords.fit] took lines said in other words as the same lines and left
 * other languages alone, run once after. The film's own track from another source: the same talk with some words the
 * same and others not, split and joined otherwise, timed its own way. Files in another language (or a track that is):
 * never said not to fit.
 */
class MisfitLooseHeldOutTest {

    private val min = 60_000L

    // English-like talk, the r-th word about 1/r as often as the first.
    private val english = ("you i the to a it that and is what we in this me of my your no for do he not on be have are " +
        "know just with was so all can but get there here like go they she if him right now about out up her come " +
        "want one think well yes how why see who will okay back going had would could let tell when got take them " +
        "where time look then need never good been something mean really were make us way thing over still say off " +
        "people anything nothing help sorry wait stop please father mother house night home door water money city " +
        "council spirit bending arena match team brother sister uncle chief officer metal fire earth air storm " +
        "portal avatar temple island ferry harbor market factory warehouse airship radio train ticket letter " +
        "secret plan trap attack escape rescue promise chance mistake truth lie fight lose win trust believe " +
        "remember forget leave stay talk listen hear watch call bring keep find give lost happened whole first " +
        "last long little old new big small enough together tonight tomorrow morning against inside outside").split(' ')

    // Another language, with a few of its commonest words spelled as English ones are.
    private val spanish = ("que de no a la el es y en lo un por me se con para una mi te los qué está eso esto pero " +
        "si ya bien muy todo cuando hay donde como más nada algo aquí ahora vamos tengo tiene puedo quiero sé creo " +
        "hacer ser estar ir ver dar saber decir padre madre casa noche puerta agua dinero ciudad consejo espíritu " +
        "arena equipo hermano hermana tío jefe oficial metal fuego tierra aire tormenta portal templo isla puerto " +
        "mercado fábrica radio tren carta secreto plan trampa ataque promesa verdad mentira pelea confianza").split(' ')

    // A language close to that one: many of its commonest words the same.
    private val portuguese = ("que de não a o é e em no um por me se com para uma meu te os na está isso isto mas sim " +
        "já bem muito tudo quando há onde como mais nada algo aqui agora vamos tenho tem posso quero sei acho " +
        "fazer ser estar ir ver dar saber dizer pai mãe casa noite porta água dinheiro cidade conselho espírito " +
        "arena equipe irmão irmã tio chefe oficial metal fogo terra ar tempestade portal templo ilha porto " +
        "mercado fábrica rádio trem carta segredo plano armadilha ataque promessa verdade mentira luta").split(' ')

    private val kana = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをん"

    private val names = listOf("Senna", "Doru", "Ivo")

    private fun zipf(words: List<String>, rnd: Random): String {
        val total = words.indices.sumOf { 1.0 / (it + 1) }
        var x = rnd.nextDouble() * total
        for (i in words.indices) {
            x -= 1.0 / (i + 1)
            if (x <= 0) return words[i]
        }
        return words.last()
    }

    private class Line(val startMs: Long, val text: String)

    /** An episode's lines as a file has them: talky or sparse, some naming one of [names]. */
    private fun episode(seed: Long, talky: Boolean, minutes: Int = 22): List<Line> {
        val rnd = Random(seed * 211 + 17)
        val out = ArrayList<Line>()
        var t = 4_000L + rnd.nextInt(8_000)
        while (t < minutes * min) {
            val w = (0 until 2 + rnd.nextInt(10)).map { zipf(english, rnd) }.toMutableList()
            if (rnd.nextDouble() < 0.3) w.add(rnd.nextInt(w.size + 1), names[rnd.nextInt(names.size)])
            out += Line(t, w.joinToString(" ").replaceFirstChar { it.uppercase() } + listOf(".", "?", "!")[rnd.nextInt(3)])
            t += (if (talky) 1_400L else 3_500L) + rnd.nextInt(if (talky) 3_600 else 15_000)
        }
        return out
    }

    /** [text] said another way: about [share] of its words others (names kept); a word dropped, added or moved now and then. */
    private fun inOtherWords(text: String, share: Double, rnd: Random): String {
        val w = text.trimEnd('.', '?', '!').split(' ').toMutableList()
        for (i in w.indices) if (w[i] !in names && rnd.nextDouble() < share) w[i] = zipf(english, rnd)
        if (w.size > 3 && rnd.nextDouble() < 0.25) w.removeAt(rnd.nextInt(w.size))
        if (rnd.nextDouble() < 0.25) w.add(rnd.nextInt(w.size + 1), listOf("well", "oh", "just", "so", "now", "hey")[rnd.nextInt(6)])
        if (w.size > 2 && rnd.nextDouble() < 0.25) {
            val i = rnd.nextInt(w.size - 1)
            val x = w[i]
            w[i] = w[i + 1]
            w[i + 1] = x
        }
        return w.joinToString(" ") + "."
    }

    /** [text] in another language: as many of its words, the names kept. */
    private fun translated(text: String, words: List<String>, rnd: Random): String =
        text.trimEnd('.', '?', '!').split(' ').joinToString(" ") { if (it in names) it else zipf(words, rnd) } + "."

    /** [text] as Japanese is written: no spaces between words, now and then one between a line's two parts. */
    private fun japanese(text: String, rnd: Random): String {
        val n = text.split(' ').size
        fun part() = (0 until 2 + n).map { kana[rnd.nextInt(kana.length)] }.joinToString("")
        return if (rnd.nextDouble() < 0.7) "${part()} ${part()}" else part()
    }

    /**
     * The film's own track of [file]'s talk from another source, [delayMs] on: its own timing (±400 ms), each line as
     * [say] has it, some long ones split in two and short ones joined to the next, sound notes and speakers.
     */
    private fun track(file: List<Line>, delayMs: Long, seed: Long, say: (String, Random) -> String = { t, _ -> t }): List<Line> {
        val rnd = Random(seed * 31 + 3)
        val out = ArrayList<Line>()
        var i = 0
        while (i < file.size) {
            val l = file[i]
            val s = l.startMs + delayMs + rnd.nextInt(800) - 400
            val text = say(l.text, rnd)
            val ws = text.split(' ')
            val r = rnd.nextDouble()
            when {
                r < 0.1 && ws.size >= 7 -> {
                    out += Line(s, ws.take(ws.size / 2).joinToString(" "))
                    out += Line(s + 1_500, ws.drop(ws.size / 2).joinToString(" "))
                }
                r < 0.2 && ws.size <= 4 && i + 1 < file.size && file[i + 1].startMs - l.startMs < 3_000 -> {
                    out += Line(s, text + " " + say(file[i + 1].text, rnd))
                    i++
                }
                r < 0.27 -> {
                    out += Line(s - 800, "[THUNDER RUMBLES]")
                    out += Line(s, text)
                }
                r < 0.35 -> out += Line(s, "SENNA: $text")
                else -> out += Line(s, text)
            }
            i++
        }
        return out.sortedBy { it.startMs }
    }

    private enum class Want { FITS, DOESNT_FIT, NOT_SAID_NOT_TO_FIT, TOO_LITTLE }

    private class Case(val name: String, val film: List<Line>, val file: List<Line>, val toMs: Long, val want: Want)

    private fun cases(): List<Case> {
        val rnd = Random(99)
        val e1 = episode(31, talky = true)
        val e2 = episode(32, talky = false)
        val e3 = episode(33, talky = true)
        val e4 = episode(34, talky = true)
        val e5 = episode(35, talky = false)
        val e6 = episode(36, talky = true)
        val e7 = episode(37, talky = true)
        val e8 = episode(38, talky = true)
        val e9 = episode(39, talky = false)
        fun other(share: Double) = { t: String, r: Random -> inOtherWords(t, share, r) }
        // The episode before's file, for an episode opening with a minute and a half of it, then its own talk.
        val recap = e6.filter { it.startMs in 12 * min..(13 * min + 30_000) }.mapIndexed { i, l -> Line(3_000L + i * 3_500L, l.text) }
        val afterRecap = episode(40, talky = true).map { Line(it.startMs + 100_000L, it.text) }
        val spanishE1 = e1.map { Line(it.startMs, translated(it.text, spanish, rnd)) }
        return listOf(
            Case("L1 the film's own talk, half its words others, talky", track(e1, 1_200, 1, other(0.5)), e1, 12 * min, Want.FITS),
            Case("L2 the film's own talk, half its words others, sparse", track(e2, -3_000, 2, other(0.5)), e2, 18 * min, Want.FITS),
            Case("L3 the film's own talk, two thirds of its words others", track(e3, 600, 3, other(0.65)), e3, 15 * min, Want.FITS),
            Case("L4 the film's own talk, a word in five other", track(e8, 2_500, 8, other(0.2)), e8, 10 * min, Want.FITS),
            Case("L5 another episode's file, talky", track(e4, 0, 4), e6, 14 * min, Want.DOESNT_FIT),
            Case("L6 another episode's file, sparse", track(e5, 800, 5), e9, 20 * min, Want.DOESNT_FIT),
            Case("L7 another episode's file, the film's track in other words", track(e4, 0, 4, other(0.5)), e7, 14 * min, Want.DOESNT_FIT),
            Case("L8 the episode before's file, past this one's recap of it, in other words", track(recap + afterRecap, 500, 13, other(0.5)), e6, 16 * min, Want.DOESNT_FIT),
            Case("L9 the film's talk, the file in another language", track(e1, 1_200, 1), spanishE1, 12 * min, Want.NOT_SAID_NOT_TO_FIT),
            Case("L10 the film's talk in that language, the file in a close one", track(spanishE1, 700, 9),
                e1.map { Line(it.startMs, translated(it.text, portuguese, rnd)) }, 12 * min, Want.NOT_SAID_NOT_TO_FIT),
            Case("L11 another episode's file in another language", track(e4, 0, 4), e7.map { Line(it.startMs, translated(it.text, spanish, rnd)) },
                14 * min, Want.NOT_SAID_NOT_TO_FIT),
            Case("L12 Japanese from two sources", e3.map { Line(it.startMs + 900, japanese(it.text, rnd)) },
                e3.map { Line(it.startMs, japanese(it.text, rnd)) }, 15 * min, Want.NOT_SAID_NOT_TO_FIT),
            Case("L13 two and a half minutes of another episode", track(e4, 0, 4, other(0.5)), e7, 150_000L, Want.TOO_LITTLE),
        )
    }

    @Test
    fun heldOut() {
        val results = cases().map { c ->
            val film = c.film.filter { it.startMs <= c.toMs }.map { LineWords.Line(it.startMs, LineWords.words(it.text)) }
                .filter { it.words.isNotEmpty() }
            val f = LineWords.fit(film, LineWords.Index(c.file.map { LineWords.Line(it.startMs, LineWords.words(it.text)) }), 0)
            val ok = when (c.want) {
                Want.FITS -> f != null && !f.different && f.unjudged == null
                Want.DOESNT_FIT -> f != null && f.different
                Want.NOT_SAID_NOT_TO_FIT -> f?.different != true
                Want.TOO_LITTLE -> f == null
            }
            Triple(c.name, ok, "want ${c.want}, got $f")
        }
        val passed = results.count { it.second }
        println("misfit loose held-out: $passed of ${results.size}")
        for ((name, ok, note) in results) println("  ${if (ok) "ok  " else "FAIL"} $name: $note")
        assertEquals(results.filter { !it.second }.joinToString("\n") { "${it.first}: ${it.third}" }, results.size, passed)
    }
}
