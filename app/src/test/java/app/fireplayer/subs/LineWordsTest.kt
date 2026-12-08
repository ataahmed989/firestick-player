package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Lining downloaded subtitles up against the film's own subtitles by their words ([LineWords]): the tuning set the
 * rules were made on. [LineWordsHeldOutTest] holds the cases they were never tuned on.
 */
class LineWordsTest {

    private fun cues(vararg c: Pair<Long, String>) = c.map { LineWords.Line(it.first, LineWords.words(it.second)) }

    private fun index(vararg c: Pair<Long, String>) = LineWords.Index(cues(*c))

    private fun match(film: List<LineWords.Line>, file: LineWords.Index, center: Long = 0, range: Long = 60_000) =
        LineWords.match(film, file, center, range)

    // ---- Words as compared -----

    @Test
    fun wordsLeaveOutCaseTagsSoundNotesAndSpeakers() {
        assertEquals("wait dont go", LineWords.words("<i>KORRA: Wait,</i> don’t go!"))
        assertEquals("where were you", LineWords.words("{\\an8}[DOOR SLAMS] Where were you?"))
        assertEquals("hi hello there", LineWords.words("- Hi.\n- Hello there."))
        assertEquals("get down", LineWords.words("MAN: (whispering) Get down!"))
        assertEquals("this mission is too dangerous", LineWords.words("- THIS MISSION IS TOO DANGEROUS."))
        assertEquals("mr obriens 2nd car", LineWords.words("Mr. O'Brien's 2nd car"))
    }

    @Test
    fun lyricsAndSoundNotesHaveNoWords() {
        assertEquals("", LineWords.words("♪ Over the hills and far away ♪"))
        assertEquals("", LineWords.words("(laughs)"))
        assertEquals("", LineWords.words("[MUSIC PLAYING]"))
    }

    // ---- When it's sure -----

    private val scene = listOf(
        2_000L to "We have to get to the island before the storm hits.",
        5_500L to "The boats won't go out in this wind.",
        9_000L to "Then we take the old ferry from the north dock.",
        12_500L to "Nobody has sailed that thing in years.",
        16_000L to "Somebody is going to have to.",
        19_500L to "I'll talk to the harbor master tonight.",
    )

    private fun shifted(delay: Long, lines: List<Pair<Long, String>> = scene, jitter: (Int) -> Long = { 0L }) =
        cues(*lines.mapIndexed { i, (t, s) -> t + delay + jitter(i) to s }.toTypedArray())

    @Test
    fun sureOnAFewLinesWordForWord() {
        val m = match(shifted(6_400).take(4), index(*scene.toTypedArray()))
        assertNotNull(m)
        assertTrue("$m", m!!.sure)
        assertEquals(6_400L, m.delayMs)
        assertEquals(4, m.lines)
    }

    @Test
    fun twoLinesAreNotEnough() {
        val m = match(shifted(6_400).take(2), index(*scene.toTypedArray()))
        assertFalse("$m", m?.sure ?: false)
    }

    @Test
    fun threeLinesCloseTogetherAreNotEnoughButSpreadOutTheyAre() {
        // A recap's few lines come one after another: three within a few seconds aren't enough on their own.
        val close = listOf(1_000L to "Find the spirit portal before it closes.", 3_200L to "The ice is too thin up here.",
            5_400L to "Then we fly over it.")
        assertFalse(match(shifted(0, close), index(*close.toTypedArray()))?.sure ?: false)
        // Spread over ten seconds or more, three are.
        val spread = listOf(1_000L to "Find the spirit portal before it closes.", 6_200L to "The ice is too thin up here.",
            11_400L to "Then we fly over it, all of us.")
        assertTrue(match(shifted(0, spread), index(*spread.toTypedArray()))?.sure ?: false)
    }

    @Test
    fun theDelayIsTheMiddleOfTheLines() {
        val j = longArrayOf(-50, 0, 20, 80, -10, 40)
        val m = match(shifted(6_400) { j[it] }, index(*scene.toTypedArray()))!!
        assertTrue(m.sure)
        // Middle of 6350, 6400, 6420, 6480, 6390, 6440.
        assertTrue("${m.delayMs}", abs(m.delayMs - 6_410) <= 10)
    }

    @Test
    fun linesTimedALittleDifferentlyStillAgree() {
        // Another source's timing: each line up to a quarter second off either way.
        val j = longArrayOf(-240, 180, 0, 250, -120, 90)
        val m = match(shifted(-500) { j[it] }, index(*scene.toTypedArray()))!!
        assertTrue("$m", m.sure)
        assertTrue("${m.delayMs}", abs(m.delayMs + 500) <= 150)
    }

    // ---- Which lines count -----

    @Test
    fun shortLinesDontCount() {
        val short = listOf(1_000L to "What?", 4_000L to "Yeah.", 7_000L to "No!", 10_000L to "Come on.", 13_000L to "Okay.",
            16_000L to "Korra!")
        assertFalse(match(shifted(2_000, short), index(*short.toTypedArray()))?.sure ?: false)
    }

    @Test
    fun aLineSplitOrJoinedStillCounts() {
        val file = index(
            10_000L to "We have to get to the island before the storm hits.",
            14_000L to "Then we leave at dawn.",
            15_200L to "Pack light.",
            21_000L to "Nobody has sailed that thing in years.",
        )
        // The film's track splits the first line in two, and joins the next two.
        val film = cues(
            16_400L to "We have to get to the island",
            18_900L to "before the storm hits.",
            20_400L to "Then we leave at dawn. Pack light.",
            27_400L to "Nobody has sailed that thing in years.",
        )
        val m = match(film, file)!!
        assertTrue("$m", m.sure)
        assertEquals(6_400L, m.delayMs)
        assertEquals(3, m.lines)
    }

    @Test
    fun aWordDifferentStillCounts() {
        val file = index(
            1_000L to "We need to find the spirit portal before tonight.",
            6_000L to "Tell your father I said goodbye, would you?",
            12_000L to "The council will never agree to any of this.",
        )
        val film = cues(
            3_000L to "We need to find the spirit portal tonight.",
            8_000L to "Tell your father I said goodbye, will you?",
            14_000L to "The council will never agree to any of it.",
        )
        val m = match(film, file)!!
        assertTrue("$m", m.sure)
        assertEquals(2_000L, m.delayMs)
    }

    @Test
    fun aLineSaidOftenIsLeftOut() {
        // "Let's go, we're late" three times nearby: which one the film's is can't be told, so it doesn't count.
        val file = index(
            1_000L to "Let's go, we're late again.",
            8_000L to "Find the spirit portal before it closes.",
            15_000L to "Let's go, we're late again.",
            22_000L to "Let's go, we're late again.",
            30_000L to "The ice is too thin up here, turn back.",
        )
        val film = cues(
            11_000L to "Find the spirit portal before it closes.",
            18_000L to "Let's go, we're late again.",
            33_000L to "The ice is too thin up here, turn back.",
        )
        assertFalse(match(film, file)?.sure ?: false)
    }

    // ---- Not sure: another file, two delays, another language -----

    @Test
    fun anotherEpisodesLinesAreNotSure() {
        // Another episode: common lines here and there, at times that have nothing to do with these.
        val file = index(
            3_000L to "What are you doing here?",
            9_000L to "We have to hurry, they're coming.",
            26_000L to "I don't know what you mean.",
            40_000L to "Then we'd better hurry.",
            51_000L to "You should get some sleep.",
        )
        val film = cues(
            2_000L to "Where were you last night?",
            7_500L to "What are you doing here?",
            15_000L to "Then we'd better hurry.",
            22_000L to "I don't know what you mean.",
            31_000L to "You should get some sleep.",
            44_000L to "The lamp has been broken for weeks.",
        )
        assertFalse(match(film, file)?.sure ?: false)
    }

    @Test
    fun twoDelaysAsStrongAsEachOtherAreNotSure() {
        // A break in the window: the first lines at +5 s, the rest at +35 s.
        val lines = scene + listOf(23_000L to "Bring the lantern, the big one.", 26_500L to "We leave as soon as it's dark.")
        val film = cues(*lines.mapIndexed { i, (t, s) -> t + (if (i < 4) 5_000L else 35_000L) to s }.toTypedArray())
        assertFalse(match(film, index(*lines.toTypedArray()))?.sure ?: false)
    }

    @Test
    fun anotherLanguageHasNoLinesAlike() {
        val film = cues(8_400L to "Tenemos que llegar a la isla antes de la tormenta.", 11_900L to "Los barcos no saldrán con este viento.",
            15_400L to "Entonces tomamos el viejo ferry del muelle norte.")
        val m = match(film, index(*scene.toTypedArray()))
        assertFalse(m?.sure ?: false)
    }

    // ---- How far it looks -----

    @Test
    fun aDelayFarOffIsFoundWhenInReach() {
        val film = shifted(150_000)
        assertEquals(150_000L, match(film, index(*scene.toTypedArray()), range = 180_000)?.takeIf { it.sure }?.delayMs)
        assertFalse(match(film, index(*scene.toTypedArray()), range = 60_000)?.sure ?: false)
        // Around a center: +150 s within 60 s of +120 s.
        assertEquals(150_000L, match(film, index(*scene.toTypedArray()), center = 120_000, range = 60_000)?.takeIf { it.sure }?.delayMs)
    }

    @Test
    fun nearestLineForTheLog() {
        val idx = LineWords.Index(listOf(LineWords.Line(10_000, "wait dont go"), LineWords.Line(20_000, "and good luck to you chief beifong")))
        assertEquals("wait dont go", idx.near(0))
        assertEquals("wait dont go", idx.near(14_000))
        assertEquals("and good luck to you chief beifong", idx.near(16_000))
        assertEquals("and good luck to you chief beifong", idx.near(99_000))
        assertEquals("", LineWords.Index(emptyList()).near(5_000))
    }
}
