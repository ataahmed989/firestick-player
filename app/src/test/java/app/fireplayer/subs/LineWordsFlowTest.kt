package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/**
 * Lining up by the words as AutoSync does it ([EmbeddedCues.Source.loadedLines], [LineWords.match] every second): made-up
 * episodes whose film track (SDH notes, speakers, lines split and joined, its own timing) loads the way the Max loads
 * it, fast (4× until 90 s ahead) and slow (2× until only 5 s ahead). How many seconds of playing from the first line
 * until it's sure (nothing can be before), and that it's never sure of a wrong delay: another episode's file (common lines shared), another language, a break in the window.
 */
class LineWordsFlowTest {

    private val min = 60_000L

    // Lines every episode has, word for word.
    private val common = listOf("What?", "Okay.", "Let's go.", "I don't know.", "Come on.", "Where are you going?",
        "We have to go.", "Thank you.", "Are you okay?", "What happened?", "I'm sorry.", "Yeah.", "Wait!", "Look out!",
        "Get down!", "Hurry up.", "What do you mean?", "I can't do this.", "Leave me alone.", "We need to talk.")

    private fun word(rnd: Random, vowels: String = "aeiou", consonants: String = "bcdfghklmnprstvwz"): String {
        val n = 1 + rnd.nextInt(3)
        return buildString { repeat(n) { append(consonants[rnd.nextInt(consonants.length)]).append(vowels[rnd.nextInt(vowels.length)]) } }
    }

    /** A show's words: [size] of them, the same for every episode of it (by [seed]). */
    private fun vocabulary(seed: Long, size: Int = 600, vowels: String = "aeiou", consonants: String = "bcdfghklmnprstvwz"): List<String> {
        val rnd = Random(seed)
        return List(size) { word(rnd, vowels, consonants) }
    }

    private class Line(val startMs: Long, val endMs: Long, val text: String)

    /** An episode as a downloaded file has it: talky (about 13 lines a minute) or sparse (about 6), a fifth common lines. */
    private fun episode(seed: Long, words: List<String>, talky: Boolean, minutes: Int = 12): List<Line> {
        val rnd = Random(seed * 17 + 3)
        val out = ArrayList<Line>()
        var t = 4_000L + rnd.nextInt(3_000)
        while (t < minutes * min) {
            val len = (if (talky) 1_500L else 2_000L) + rnd.nextInt(if (talky) 2_500 else 3_000)
            val text = if (rnd.nextDouble() < 0.2) common[rnd.nextInt(common.size)]
                else (0 until 3 + rnd.nextInt(7)).joinToString(" ") { words[rnd.nextInt(words.size)] }.replaceFirstChar { it.uppercase() } + "."
            out += Line(t, t + len, text)
            t += len + (if (talky) 300L else 1_000L) + rnd.nextInt(if (talky) 2_400 else 11_000)
        }
        return out
    }

    /**
     * The film's own track for [file] at [delayMs] (film = file + delay; [breakAtMs]: [breakMs] more from there on):
     * its own timing (±250 ms), SDH sound notes and speakers, lines split and joined.
     */
    private fun ownTrack(file: List<Line>, delayMs: Long, seed: Long, breakAtMs: Long = Long.MAX_VALUE, breakMs: Long = 0): List<Line> {
        val rnd = Random(seed * 31 + 7)
        val out = ArrayList<Line>()
        var i = 0
        while (i < file.size) {
            val l = file[i]
            val d = delayMs + if (l.startMs + delayMs >= breakAtMs) breakMs else 0
            val s = l.startMs + d + rnd.nextInt(500) - 250
            val e = l.endMs + d
            val r = rnd.nextDouble()
            val words = l.text.split(' ')
            when {
                r < 0.12 && words.size >= 6 -> {
                    val half = words.size / 2
                    out += Line(s, (s + e) / 2, words.take(half).joinToString(" "))
                    out += Line((s + e) / 2 + 80, e, words.drop(half).joinToString(" "))
                }
                r < 0.2 && i + 1 < file.size && file[i + 1].startMs - l.endMs < 800 -> {
                    out += Line(s, file[i + 1].endMs + d, "- ${l.text}\n- ${file[i + 1].text}")
                    i++
                }
                r < 0.3 -> out += Line(s, e, "KORRA: ${l.text}")
                r < 0.36 -> {
                    out += Line(s - 1_200, s - 300, "[grunts]")
                    out += Line(s, e, l.text)
                }
                else -> out += Line(s, e, l.text)
            }
            i++
        }
        return out.sortedBy { it.startMs }
    }

    /** Plays from [fromMs] with [track] loading as on the Max; seconds of playing until words are sure, and of what. */
    private fun play(track: List<Line>, file: List<Line>, aheadMs: Long, speed: Long, fromMs: Long = 0, forMs: Long = 4 * min,
                     centerMs: Long = 0): Pair<Long, LineWords.Match>? {
        val source = EmbeddedCues.Source("film")
        source.track(1, ReferenceCues.Info("3", "en", null, false, true, false))
        source.tracksKnown = true
        val key = ReferenceCues.Info("3", "en", null, false, true, false).key
        val index = LineWords.Index(file.map { LineWords.Line(it.startMs, LineWords.words(it.text)) })
        var loaded = fromMs
        var next = track.indexOfFirst { it.startMs >= fromMs }.let { if (it < 0) track.size else it }
        source.loaded(fromMs)
        var playMs = fromMs
        while (playMs < fromMs + forMs) {
            playMs += 1_000
            val to = minOf(playMs + aheadMs, loaded + speed * 1_000)
            while (loaded < to) {
                val step = minOf(loaded + 40, to)
                while (next < track.size && track[next].startMs < step) {
                    val c = track[next++]
                    source.cue(1, c.startMs, c.endMs - c.startMs, 1, listOf(c.text))
                }
                source.loaded(step)
                loaded = step
            }
            val m = LineWords.match(source.loadedLines(key, LineWords.WINDOW_MS).first, index, centerMs, LineWords.RANGE_MS)
            if (System.getenv("WORDS_VERBOSE") != null) println("    ${(playMs - fromMs) / 1000} s: $m")
            if (m != null && m.sure) return (playMs - fromMs) / 1000 to m
        }
        return null
    }

    private val fast = 90_000L to 4L
    private val slow = 5_000L to 2L
    private val seeds = 1L..12L

    @Test
    fun sureWithinSecondsOfOpening() {
        val words = vocabulary(1)
        val slowest = HashMap<String, Long>()
        for ((paceName, talky) in listOf("talky" to true, "sparse" to false)) {
            for ((loadName, load) in listOf("fast" to fast, "slow" to slow)) {
                val times = ArrayList<Long>()
                for (seed in seeds) {
                    val file = episode(seed, words, talky)
                    val delay = listOf(-2_300L, 0L, 1_300L, 6_400L, 41_000L)[(seed % 5).toInt()]
                    val track = ownTrack(file, delay, seed)
                    // Opened at the start, and at a resume point five minutes in.
                    for (from in listOf(0L, 5 * min + 7_000)) {
                        if (System.getenv("WORDS_VERBOSE") != null) println("  $paceName/$loadName seed $seed from ${from / 1000}")
                        val got = play(track, file, load.first, load.second, fromMs = from)
                        assertNotNull("$paceName/$loadName seed $seed from ${from / 1000} s: never sure", got)
                        val (t, m) = got!!
                        assertTrue("$paceName/$loadName seed $seed: $m, want ${SyncMatcher.formatShift(delay)}", abs(m.delayMs - delay) <= 300)
                        // From when the first line plays (an episode opening on its theme has nothing to go by before).
                        val first = (track.first { it.startMs >= from }.startMs - from) / 1000
                        times += maxOf(0L, t - first)
                    }
                }
                times.sort()
                println("  %-6s %-4s loading: sure %d s after the first line (median), worst %d s".format(paceName, loadName, times[times.size / 2], times.last()))
                slowest["$paceName/$loadName"] = times.last()
            }
        }
        // Talky episodes (as Korra is): under 15 s from the first line however it loads.
        assertTrue("$slowest", slowest.getValue("talky/fast") <= 15 && slowest.getValue("talky/slow") <= 15)
        // Sparse ones need a few lines, a while apart: under 45 s.
        assertTrue("$slowest", slowest.getValue("sparse/fast") <= 45 && slowest.getValue("sparse/slow") <= 45)
    }

    @Test
    fun neverSureOfAnotherEpisodesFile() {
        val words = vocabulary(1)
        for (seed in seeds) for (talky in listOf(true, false)) {
            val film = episode(seed, words, talky)
            val other = episode(seed + 100, words, talky)
            val got = play(ownTrack(film, 1_300, seed), other, fast.first, fast.second, forMs = 10 * min)
            assertNull("seed $seed talky=$talky: ${got?.second}", got)
        }
    }

    @Test
    fun neverSureOfAnotherLanguage() {
        val en = vocabulary(1)
        // Another language: other words for the same lines (and none of the common ones).
        val es = vocabulary(2, vowels = "aeioué", consonants = "bcdglmnñrstvy")
        for (seed in seeds) {
            val file = episode(seed, en, talky = true)
            val rnd = Random(seed)
            val spanish = episode(seed, es, talky = true).map { Line(it.startMs, it.endMs, if (it.text in common) "¿${es[rnd.nextInt(es.size)]}?" else it.text) }
            val got = play(ownTrack(spanish, 0, seed), file, fast.first, fast.second, forMs = 10 * min)
            assertNull("seed $seed: ${got?.second}", got)
        }
    }

    @Test
    fun aBreakInTheWindowIsNeverSureOfAWrongDelay() {
        val words = vocabulary(1)
        for (seed in seeds) {
            val file = episode(seed, words, talky = true)
            // An ad break 40 s in, 45 s long, in the film but not the file: opened just before it.
            val track = ownTrack(file, 1_300, seed, breakAtMs = 40_000, breakMs = 45_000)
            val got = play(track, file, fast.first, fast.second, fromMs = 20_000)
            assertNotNull("seed $seed", got)
            val m = got!!.second
            // Sure of one of the two, and of the lines it says it's of.
            assertTrue("seed $seed: $m", abs(m.delayMs - 1_300) <= 300 && m.toMs < 40_000 || abs(m.delayMs - 46_300) <= 300 && m.fromMs >= 40_000)
        }
    }

    // ---- What AutoSync takes the words through -----

    @Test
    fun filmCuesKeepTheirWords() {
        val cues = ReferenceCues(ReferenceCues.Info("3", "en", null, false, true, false))
        cues.add(1_000, 1_500, 1, listOf("<i>KORRA: Wait, don’t go!</i>"))
        cues.add(3_000, 1_500, 1, listOf("[door slams]"))
        cues.add(5_000, 1_500, 2, listOf("- Hi.", "- Hello there."))
        assertEquals(listOf(1_000L to "wait dont go", 5_000L to "hi hello there"), cues.lines(0, 10_000).map { it.startMs to it.words })
        assertEquals(listOf(5_000L), cues.lines(2_000, 6_000).map { it.startMs })
        // As many as the cues kept: the oldest go with them.
        repeat(7_000) { cues.add(10_000L + it * 1_000, 500, 1, listOf("line number $it")) }
        val kept = cues.lines(0, Long.MAX_VALUE)
        assertEquals(6_000, kept.size)
        assertEquals("line number 6999", kept.last().words)
    }

    @Test
    fun fileLinesKeepTheirWords() {
        val srt = "1\n00:00:01,000 --> 00:00:02,500\n<i>Where were you</i>\nlast night?\n\n2\n00:00:04,000 --> 00:00:05,000\n[MUSIC]\n"
        val lines = SubtitleTimes.parse(srt, ass = false)
        assertEquals(listOf("where were you last night"), lines.map { it.words })
        val ass = "Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,{\\i1}Where were you\\Nlast night?{\\i0}\n"
        assertEquals(listOf("where were you last night"), SubtitleTimes.parse(ass, ass = true).map { it.words })
        // Scaled for another speed: the words stay.
        assertEquals("where were you last night", SyncMatcher.Lines(lines).scaled(1.04).lines.single().words)
    }

    @Test
    fun theTrackerTakesTheWordsDelayOnlyWhileNothingIsKnown() {
        val lines = SyncMatcher.Lines((0 until 40).map { SubtitleTimes.Line(5_000L + it * 4_000, 7_000L + it * 4_000, "line $it") })
        val tr = OffsetTracker(lines, clean = true)
        val d = tr.learnedByWords(SpeechTimeline(), 6_400, 10_000, 24_000, "by the words: test")
        assertNotNull(d)
        assertEquals(OffsetTracker.Outcome.LEARNED, d!!.outcome)
        assertEquals(6_400L, tr.delayAt(60_000))
        assertEquals("the film's own subtitles, by the words", AutoSync.methodOf(d.note, onTrack = true))
        // Known now: the timing follows it from here, the words aren't asked again.
        assertNull(tr.learnedByWords(SpeechTimeline(), 1_000, 30_000, 44_000, "by the words: test"))
        assertEquals(6_400L, tr.delayAt(60_000))
    }
}
