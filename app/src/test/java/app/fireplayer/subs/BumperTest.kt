package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bumpers on a file lined up by the film's own subtitles ([BumperRuns]), on episodes the rules weren't tuned on (the
 * bench's are seeds 1-10): each bumper caught before the film comes back, a skip past two set right within seconds,
 * the Rechecking badge gone as soon as it's borne out, Check sync right at once, nothing stuck, and next to no line
 * left at a wrong delay. In the file's language the words catch it; in another language the timing alone does, more
 * slowly. A clip of the episode shown in a bumper ("coming up") doesn't leave the delay wrong after it.
 */
class BumperTest {

    private fun worst(values: List<Long?>) = values.maxOf { it ?: Long.MAX_VALUE }

    @Test
    fun onTheFilmsOwnSubtitlesInTheFilesLanguage() {
        val r = BumperRuns.all(seeds = 301L..306L)
        val why = r.notes.joinToString("\n")
        assertEquals(why, 0, r.stuck)
        assertTrue(why, r.wrong <= 2)
        assertTrue("played through: ${r.through}", worst(r.through) <= 0)
        assertTrue("skip: ${r.skip}", worst(r.skip) <= 20)
        assertTrue("badge: ${r.badge}", worst(r.badge) <= 20)
        assertTrue("back: ${r.back}", worst(r.back) <= 20)
        assertTrue("Check sync: ${r.check}", worst(r.check) <= 5)
    }

    @Test
    fun onTheFilmsOwnSubtitlesInAnotherLanguage() {
        val r = BumperRuns.all(seeds = 311L..316L, otherLanguage = true)
        val why = r.notes.joinToString("\n")
        assertEquals(why, 0, r.stuck)
        assertTrue(why, r.wrong <= 3)
        assertTrue("played through: ${r.through}", worst(r.through) <= 30)
        assertTrue("skip: ${r.skip}", worst(r.skip) <= 60)
        assertTrue("badge: ${r.badge}", worst(r.badge) <= 60)
        assertTrue("back: ${r.back}", worst(r.back) <= 45)
        assertTrue("Check sync: ${r.check}", worst(r.check) <= 30)
    }

    @Test
    fun aClipOfTheEpisodeInABumperDoesntLeaveItWrong() {
        val r = BumperRuns.all(seeds = 321L..324L, promos = true)
        val why = r.notes.joinToString("\n")
        assertEquals(why, 0, r.stuck)
        assertTrue(why, r.wrong <= 3)
        assertTrue("played through: ${r.through}", worst(r.through) <= 5)
        assertTrue("skip: ${r.skip}", worst(r.skip) <= 20)
    }
}
