package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TreeMap
import kotlin.random.Random

/**
 * The film's own subtitle cues as [ReferenceCues] keeps them: in two plain arrays rather than a map of boxed numbers
 * (a full film with many tracks took about 8 MB that way), cue for cue the same as before. [Model] is the map it was,
 * word for word, and every way cues come (in order, loaded again, after a skip back, pictures with no end, clears, past
 * the limit) must leave both the same.
 */
class ReferenceCuesStoreTest {

    /** [ReferenceCues] as it was kept in a map: what the arrays must match. */
    private class Model {
        val cues = TreeMap<Long, Long>()
        var openFrom = -1L
        val words = TreeMap<Long, String>()

        fun add(startMs: Long, durationMs: Long?, cueCount: Int, texts: List<String>, keepWords: Boolean) {
            if (startMs < 0) return
            closeOpen(startMs)
            if (cueCount == 0) return
            if (texts.size == cueCount && texts.none { ReferenceCues.talks(it) }) return
            if (durationMs != null && durationMs > 0) {
                val end = startMs + minOf(durationMs, 10_000L)
                cues[startMs] = maxOf(end, cues[startMs]?.takeIf { it != OPEN } ?: end)
            } else {
                if (cues[startMs].let { it == null || it == OPEN }) cues[startMs] = OPEN
                openFrom = startMs
            }
            if (keepWords) texts.joinToString(" ") { LineWords.words(it) }.trim().replace(Regex(" +"), " ").takeIf { it.isNotEmpty() }?.let { words[startMs] = it }
            while (cues.size > MAX) cues.pollFirstEntry()
            cues.firstKey().let { first -> if (words.isNotEmpty() && words.firstKey() < first) words.headMap(first).clear() }
        }

        fun closeOpen(atMs: Long) {
            val from = openFrom
            if (from < 0) return
            openFrom = -1
            if (cues[from] == OPEN && atMs > from) cues[from] = from + minOf(atMs - from, 10_000L)
        }

        fun intervals(untilMs: Long): List<List<Long>> = cues.entries.map { (s, e) ->
            listOf(s, if (e == OPEN) minOf(s + 10_000L, maxOf(untilMs, s + 1)) else e)
        }

        companion object {
            const val OPEN = Long.MIN_VALUE
            const val MAX = 6_000
        }
    }

    private fun info(picture: Boolean = false) = ReferenceCues.Info("1", "en", null, forced = false, hearingImpaired = false, picture = picture)

    private fun ReferenceCues.flat(untilMs: Long) = intervals(untilMs).map { it.toList() }

    private fun assertSame(model: Model, cues: ReferenceCues, untilMs: Long, what: String) {
        assertEquals("$what: count", model.cues.size, cues.count)
        assertEquals("$what: cues", model.intervals(untilMs), cues.flat(untilMs))
        assertEquals("$what: words", model.words.map { LineWords.Line(it.key, it.value).let { l -> l.startMs to l.words } },
            cues.lines(0, Long.MAX_VALUE).map { it.startMs to it.words })
    }

    @Test
    fun cuesComingAnyWayAreKeptAsTheMapKeptThem() {
        val texts = listOf("Where is he?", "[door slams]", "♪ la la ♪", "JOHN: Over there.", "- No.\n- Yes.", "")
        for (seed in 1L..40L) {
            val rnd = Random(seed)
            val model = Model()
            val cues = ReferenceCues(info())
            var at = rnd.nextLong(0, 60_000)
            repeat(1_500) { step ->
                // Mostly in order; now and then loaded again, or from somewhere else (a skip either way).
                at = when (rnd.nextInt(20)) {
                    0 -> maxOf(0L, at - rnd.nextLong(0, 600_000))
                    1 -> at + rnd.nextLong(0, 900_000)
                    2 -> at
                    else -> at + rnd.nextLong(300, 6_000)
                }
                val count = if (rnd.nextInt(12) == 0) 0 else 1 + rnd.nextInt(2)
                val words = List(count) { texts[rnd.nextInt(texts.size)] }
                val duration = when (rnd.nextInt(6)) { 0 -> null; 1 -> 0L; else -> rnd.nextLong(1, 14_000) }
                val keep = rnd.nextInt(5) != 0
                model.add(at, duration, count, words, keep)
                cues.add(at, duration, count, words, keepWords = keep)
                if (step % 97 == 0) assertSame(model, cues, at + 3_000, "seed $seed step $step")
            }
            assertSame(model, cues, at + 3_000, "seed $seed end")
        }
    }

    @Test
    fun picturesWithNoEndAreClosedByTheNextOneOrAClear() {
        val model = Model()
        val cues = ReferenceCues(info(picture = true))
        for ((s, n) in listOf(1_000L to 1, 4_000L to 0, 9_000L to 1, 9_000L to 1, 30_000L to 1, 31_000L to 1, 70_000L to 0)) {
            model.add(s, null, n, emptyList(), keepWords = false)
            cues.add(s, null, n, emptyList(), keepWords = false)
            assertSame(model, cues, s + 2_000, "picture at $s")
        }
        assertEquals(listOf(listOf(1_000L, 4_000L), listOf(9_000L, 19_000L), listOf(30_000L, 31_000L), listOf(31_000L, 41_000L)), cues.flat(100_000))
    }

    @Test
    fun pastTheLimitTheOldestGoWithTheirWords() {
        val model = Model()
        val cues = ReferenceCues(info())
        for (k in 0 until Model.MAX + 700) {
            val s = 1_000L + k * 2_000L
            model.add(s, 1_500, 1, listOf("Line $k."), keepWords = true)
            cues.add(s, 1_500, 1, listOf("Line $k."), keepWords = true)
        }
        assertSame(model, cues, Long.MAX_VALUE / 4, "past the limit")
        assertEquals(Model.MAX, cues.count)
        assertTrue(cues.lines(0, Long.MAX_VALUE).first().startMs >= cues.flat(0).first()[0])
        // A skip back before them all: kept in its place, the oldest going again.
        model.add(500, 1_000, 1, listOf("Early."), keepWords = true)
        cues.add(500, 1_000, 1, listOf("Early."), keepWords = true)
        assertSame(model, cues, Long.MAX_VALUE / 4, "a skip back past the limit")
    }

    @Test
    fun aTracksWordsCanBeLetGoAndItsTimingStays() {
        val cues = ReferenceCues(info())
        for (k in 0 until 50) cues.add(k * 3_000L, 2_000, 1, listOf("Words $k."))
        assertEquals(50, cues.lines(0, Long.MAX_VALUE).size)
        cues.forgetWords()
        assertEquals(0, cues.lines(0, Long.MAX_VALUE).size)
        assertEquals(50, cues.count)
        // Words not kept for it from here on either.
        cues.add(200_000, 2_000, 1, listOf("More."), keepWords = false)
        assertEquals(0, cues.lines(0, Long.MAX_VALUE).size)
        assertEquals(51, cues.count)
    }

    @Test
    fun eachCueAddedIsCountedSoReadersSeeSomethingNew() {
        val cues = ReferenceCues(info())
        val v0 = cues.version
        cues.add(1_000, 1_000, 1, listOf("One."))
        cues.add(5_000, 1_000, 1, listOf("Two."))
        assertEquals(v0 + 2, cues.version)
        // Sound notes alone aren't talking: nothing kept, nothing new.
        cues.add(9_000, 1_000, 1, listOf("[thunder]"))
        assertEquals(v0 + 2, cues.version)
    }
}
