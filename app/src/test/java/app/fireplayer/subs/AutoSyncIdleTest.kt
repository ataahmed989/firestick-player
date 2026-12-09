package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

/**
 * Auto sync with nothing to do (no downloaded subtitles on): its thread waits without waking ([IdleWait]) rather than
 * looking every half second, and lets go of what it heard of the film ([SpeechTimeline.release]). And once the
 * downloaded file is lined up by the words, the talking checks it now and then rather than all along
 * ([AutoSync.checkAheadAllAlong]); the words are only looked for in the file's language ([AutoSync.wordKeys]).
 */
class AutoSyncIdleTest {

    private fun now() = System.nanoTime() / 1_000_000

    @Test
    fun aWakeBeforeTheWaitIsNotLost() {
        val idle = IdleWait()
        idle.wake()
        val t0 = now()
        assertTrue(idle.await(0) { false })
        assertTrue(now() - t0 < 500)
        // Used up: the next wait waits.
        val t1 = now()
        assertFalse(idle.await(120) { false })
        assertTrue(now() - t1 >= 100)
    }

    @Test
    fun somethingToDoMeansNoWait() {
        val idle = IdleWait()
        val t0 = now()
        assertFalse(idle.await(0) { true })
        assertTrue(now() - t0 < 500)
    }

    @Test
    fun aWaitWithNoLimitEndsWhenWokenAndNotBefore() {
        val idle = IdleWait()
        val waker = thread { Thread.sleep(300); idle.wake() }
        val t0 = now()
        assertTrue(idle.await(0) { false })
        val took = now() - t0
        assertTrue("took $took ms", took in 250..5_000)
        waker.join()
    }

    @Test
    fun interruptingEndsTheWait() {
        val idle = IdleWait()
        var ended = false
        val waiter = thread {
            try {
                idle.await(0) { false }
            } catch (_: InterruptedException) {
                ended = true
            }
        }
        Thread.sleep(150)
        waiter.interrupt()
        waiter.join(2_000)
        assertTrue(ended)
    }

    @Test
    fun theTimelineLetsGoOfWhatWasHeard() {
        val tl = SpeechTimeline()
        for (f in 0 until 1_000_000 step 3) tl.mark(f, f % 2 == 0)
        val speech = tl.speech
        val heard = tl.heard
        tl.release()
        assertEquals(0, tl.heard.cardinality())
        assertEquals(0, tl.speech.cardinality())
        // New, empty sets: the old ones' memory (a bit for every 10 ms heard) goes with them.
        assertNotSame(speech, tl.speech)
        assertNotSame(heard, tl.heard)
        assertTrue(tl.mark(5, true))
    }

    @Test
    fun linedUpByTheWordsAndBorneOutTheTalkingChecksNowAndThen() {
        assertFalse(AutoSync.checkAheadAllAlong(byTheWords = true, verdict = CrossCheck.Verdict.AGREES, fineTuning = false))
        // Anything else keeps checking as the film loads: lined up by the timing (the talking may let the track go),
        // a check unsure or against, or the talking about to fine-tune it.
        assertTrue(AutoSync.checkAheadAllAlong(byTheWords = false, verdict = CrossCheck.Verdict.AGREES, fineTuning = false))
        assertTrue(AutoSync.checkAheadAllAlong(byTheWords = true, verdict = CrossCheck.Verdict.UNSURE, fineTuning = false))
        assertTrue(AutoSync.checkAheadAllAlong(byTheWords = true, verdict = CrossCheck.Verdict.DISAGREES, fineTuning = false))
        assertTrue(AutoSync.checkAheadAllAlong(byTheWords = true, verdict = CrossCheck.Verdict.AGREES, fineTuning = true))
    }

    @Test
    fun theWordsAreLookedForInTheFilesLanguageOnly() {
        val keys = listOf("en|BTM|text|", "en|BTM SDH|text|sdh", "es|BTM LA|text|", "eng|Other|text|", "und||text|")
        assertEquals(listOf("en|BTM|text|", "en|BTM SDH|text|sdh", "eng|Other|text|"), AutoSync.wordKeys(keys, "en"))
        assertEquals(listOf("es|BTM LA|text|"), AutoSync.wordKeys(keys, "spa"))
        assertEquals(emptyList<String>(), AutoSync.wordKeys(keys, "ar"))
        // The file's language not known: all of them, as before.
        assertEquals(keys, AutoSync.wordKeys(keys, null))
    }
}
