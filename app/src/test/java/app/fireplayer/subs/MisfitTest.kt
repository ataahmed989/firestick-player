package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * A downloaded file that clearly isn't for the film ([LineWords.fit]): the film's own track in the file's language has
 * other talk. Made-up episodes of one show (its words, and lines every episode has); the film's track times them its own
 * way, with sound notes, speakers, lines split and joined.
 */
class MisfitTest {

    private val min = 60_000L
    private val seeds = 1L..8L

    private val common = listOf("What?", "Okay.", "I don't know.", "Where are you going?", "We have to go.", "Thank you.",
        "Are you okay?", "What happened?", "I'm sorry.", "What do you mean?", "I can't do this.", "Leave me alone.",
        "We need to talk.", "Get out of here.", "Did you hear that?")

    private fun vocabulary(seed: Long, size: Int = 500): List<String> {
        val rnd = Random(seed)
        return List(size) { buildString { repeat(1 + rnd.nextInt(3)) { append("bcdfghklmnprstvwz"[rnd.nextInt(17)]).append("aeiou"[rnd.nextInt(5)]) } } }
    }

    private class Line(val startMs: Long, val text: String)

    /** An episode as a file has it: talky (about 13 lines a minute) or sparse (about 5), a fifth of them common lines. */
    private fun episode(seed: Long, words: List<String>, talky: Boolean, minutes: Int = 20): List<Line> {
        val rnd = Random(seed * 13 + 5)
        val out = ArrayList<Line>()
        var t = 3_000L + rnd.nextInt(4_000)
        while (t < minutes * min) {
            out += Line(t, if (rnd.nextDouble() < 0.2) common[rnd.nextInt(common.size)]
                else (0 until 3 + rnd.nextInt(7)).joinToString(" ") { words[rnd.nextInt(words.size)] }.replaceFirstChar { it.uppercase() } + ".")
            t += (if (talky) 1_800L else 2_500L) + rnd.nextInt(if (talky) 4_500 else 16_000)
        }
        return out
    }

    /** The film's own track for [file] at [delayMs]: ±250 ms, sound notes, speakers, some lines split; [reword] of them in other words. */
    private fun ownTrack(file: List<Line>, delayMs: Long, seed: Long, words: List<String>, reword: Double = 0.0): List<Line> {
        val rnd = Random(seed * 29 + 11)
        val out = ArrayList<Line>()
        for (l in file) {
            val s = l.startMs + delayMs + rnd.nextInt(500) - 250
            var text = l.text
            if (rnd.nextDouble() < reword) {
                // Said another way: two words of it others.
                val w = text.trimEnd('.', '?', '!').split(' ').toMutableList()
                repeat(2) { w[rnd.nextInt(w.size)] = words[rnd.nextInt(words.size)] }
                text = w.joinToString(" ") + "."
            }
            val r = rnd.nextDouble()
            val ws = text.split(' ')
            when {
                r < 0.1 && ws.size >= 6 -> {
                    out += Line(s, ws.take(ws.size / 2).joinToString(" "))
                    out += Line(s + 1_200, ws.drop(ws.size / 2).joinToString(" "))
                }
                r < 0.2 -> out += Line(s, "ASAMI: $text")
                r < 0.26 -> { out += Line(s - 900, "[door slams]"); out += Line(s, text) }
                else -> out += Line(s, text)
            }
        }
        return out.sortedBy { it.startMs }
    }

    private fun index(file: List<Line>) = LineWords.Index(file.map { LineWords.Line(it.startMs, LineWords.words(it.text)) })

    /** The track's lines loaded from [fromMs] to [toMs], as [EmbeddedCues] keeps them. */
    private fun loaded(track: List<Line>, fromMs: Long, toMs: Long) =
        track.filter { it.startMs in fromMs..toMs }.map { LineWords.Line(it.startMs, LineWords.words(it.text)) }.filter { it.words.isNotEmpty() }

    private fun fit(track: List<Line>, file: List<Line>, toMs: Long, fromMs: Long = 0, centerMs: Long = 0) =
        LineWords.fit(loaded(track, fromMs, toMs), index(file), centerMs)

    @Test
    fun theFilmsOwnFileFits() {
        val words = vocabulary(1)
        for (seed in seeds) for (talky in listOf(true, false)) {
            val file = episode(seed, words, talky)
            for (delay in listOf(1_300L, -2_000L)) {
                val f = fit(ownTrack(file, delay, seed, words), file, 12 * min)
                assertNotNull("seed $seed talky=$talky", f)
                assertFalse("seed $seed talky=$talky delay $delay: $f", f!!.different)
                assertTrue("seed $seed: $f", f.alike * 2 >= f.distinct)
            }
        }
    }

    @Test
    fun aFileMinutesOffStillFits() {
        val words = vocabulary(1)
        for (seed in seeds) {
            val file = episode(seed, words, talky = true)
            // A version with a longer opening: 7 minutes later, beyond what's lined up to, but the same talk.
            val f = fit(ownTrack(file, 7 * min, seed, words), file, 19 * min, fromMs = 7 * min)
            assertFalse("seed $seed: $f", f!!.different)
        }
    }

    @Test
    fun anotherTranslationInTheSameLanguageFits() {
        val words = vocabulary(1)
        for (seed in seeds) for (talky in listOf(true, false)) {
            val file = episode(seed, words, talky)
            // Most lines said another way (dub and sub scripts): a few still the same are enough.
            val f = fit(ownTrack(file, 900, seed, words, reword = 0.8), file, 15 * min)
            assertFalse("seed $seed talky=$talky: $f", f!!.different)
        }
    }

    @Test
    fun anotherEpisodesFileDoesntFit() {
        val words = vocabulary(1)
        for (seed in seeds) for (talky in listOf(true, false)) {
            val film = episode(seed, words, talky)
            val other = episode(seed + 100, words, talky)
            val f = fit(ownTrack(film, 1_300, seed, words), other, 15 * min)
            assertNotNull("seed $seed talky=$talky: too little to tell", f)
            assertTrue("seed $seed talky=$talky: $f", f!!.different)
        }
    }

    @Test
    fun theEpisodeBeforesFileDoesntFitPastItsRecap() {
        val words = vocabulary(1)
        for (seed in seeds) {
            val before = episode(seed + 200, words, talky = true)
            // This episode opens with a minute and a half of the one before's lines, then its own.
            val recap = before.filter { it.startMs in 9 * min..10 * min }.mapIndexed { i, l -> Line(2_000L + i * 4_500L, l.text) }
            val own = episode(seed, words, talky = true).map { Line(it.startMs + 95_000L, it.text) }
            val film = ownTrack(recap + own, 0, seed, words)
            // Early on the recap is much of what's loaded: not judged either way yet.
            val early = fit(film, before, 4 * min)
            assertTrue("seed $seed: $early", early == null || !early.different)
            val later = fit(film, before, 14 * min)
            assertTrue("seed $seed: $later", later!!.different)
        }
    }

    @Test
    fun anotherLanguageDoesntFit() {
        val words = vocabulary(1)
        val spanish = vocabulary(77)
        for (seed in seeds) {
            val film = episode(seed, words, talky = true)
            val translated = episode(seed, spanish, talky = true)
            assertTrue("seed $seed", fit(ownTrack(film, 0, seed, words), translated, 10 * min)!!.different)
        }
    }

    @Test
    fun tooLittleToTell() {
        val words = vocabulary(1)
        val film = episode(3, words, talky = true)
        val other = episode(103, words, talky = true)
        // Three minutes of a talky episode: under four minutes of lines.
        assertNull(fit(ownTrack(film, 0, 3, words), other, 3 * min))
        // A sparse one over five minutes: under 40 lines worth telling apart.
        val sparse = episode(4, words, talky = false)
        assertNull(fit(ownTrack(sparse, 0, 4, words), episode(104, words, talky = false), 5 * min))
        assertNull(LineWords.fit(emptyList(), index(other), 0))
    }

    @Test
    fun theFitSaysWhereForTheLog() {
        val words = vocabulary(1)
        val file = episode(5, words, talky = true)
        val f = fit(ownTrack(file, 1_300, 5, words), file, 12 * min)!!
        assertEquals(1_300.0, f.delayMs!!.toDouble(), 300.0)
        assertTrue(f.toString(), f.toString().startsWith("${f.alike} of the film's ${f.distinct} lines alike"))
    }
}
