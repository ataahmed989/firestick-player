package app.fireplayer.subs

import android.content.ContextWrapper
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureTextTest {

    private fun readingThreads() = Thread.getAllStackTraces().keys.filter { it.isAlive && it.name.startsWith("FirePlayerOcr") }

    /** Stands in for text recognition: what was asked of it, in order. */
    private class FakeReader(private val log: MutableList<String>, private val gate: CountDownLatch?) : PictureText.Reader {
        override fun warm() {
            log += "warm"
        }

        override fun read(job: PictureText.Job): String {
            gate?.await(5, TimeUnit.SECONDS)
            log += "read ${job.key}"
            return "line ${job.key}"
        }

        override fun close() {
            log += "close"
        }
    }

    private val log: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val readersMade = AtomicInteger()

    private fun reader(gate: CountDownLatch? = null) = PictureText(ContextWrapper(null), {}) {
        readersMade.incrementAndGet()
        FakeReader(log, gate)
    }

    private fun job(key: Long, track: String? = "3") = PictureText.Job(key, WordPicture.EMPTY, track)

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for $what; log $log")
            Thread.sleep(5)
        }
    }

    private fun noReadingThread() = waitFor("the reading thread to end") { readingThreads().isEmpty() }

    @Test fun `no reading thread runs before a picture comes to be read`() {
        val before = readingThreads().size
        // A player opens, a film starts and plays, its tracks are chosen, it's left: no picture subtitle came.
        val text = PictureText(ContextWrapper(null)) {}
        text.holdFor(5_000)
        text.go()
        text.showTrack(null)
        text.discardAhead()
        text.stop()
        assertEquals(before, readingThreads().size)
        text.release()
        assertEquals(before, readingThreads().size)
    }

    @Test fun `subtitles off - the reader and its thread end, nothing kept warm`() {
        val text = reader()
        text.showTrack("3")
        text.enqueue(job(1), soon = false)
        waitFor("the first line read") { text.resultOf(1) == "line 1" }
        assertEquals(1, readingThreads().size)
        text.showTrack(null)
        noReadingThread()
        assertEquals("close", log.last())
        text.release()
    }

    @Test fun `subtitles on - the reader loads at once, before the first line is due`() {
        val text = reader()
        text.showTrack("3")
        waitFor("the reader loaded") { "warm" in log }
        assertEquals(listOf("warm"), log.toList())
        text.showTrack(null)
        noReadingThread()
        text.release()
    }

    @Test fun `lines waiting when subtitles go off aren't read, even the one due`() {
        val gate = CountDownLatch(1)
        val text = reader(gate)
        text.showTrack("3")
        text.enqueue(job(1), soon = false)
        waitFor("the first read under way") { readersMade.get() == 1 && "warm" in log }
        text.enqueue(job(2), soon = false)
        text.enqueue(job(3, track = null), soon = true)
        text.stop()
        gate.countDown()
        noReadingThread()
        assertTrue("read: $log", log.none { it == "read 2" || it == "read 3" })
        assertEquals("close", log.last())
        text.release()
    }

    @Test fun `subtitles on again - a new reader and thread, from scratch`() {
        val text = reader()
        text.showTrack("3")
        text.enqueue(job(1), soon = true)
        waitFor("the first line read") { text.resultOf(1) != null }
        text.showTrack(null)
        noReadingThread()
        text.showTrack("3")
        text.enqueue(job(2), soon = true)
        waitFor("the line read after turning on again") { text.resultOf(2) == "line 2" }
        assertEquals(2, readersMade.get())
        text.showTrack(null)
        noReadingThread()
        text.release()
    }

    @Test fun `a line that comes as the reader ends is still read`() {
        val text = reader()
        for (key in 1L..200L) {
            text.showTrack("3")
            text.enqueue(job(key), soon = true)
            if (key % 2 == 0L) text.stop()
            text.enqueue(job(key + 1_000), soon = true)
            waitFor("line ${key + 1_000}") { text.resultOf(key + 1_000) == "line ${key + 1_000}" }
        }
        text.showTrack(null)
        noReadingThread()
        text.release()
    }

    @Test fun `released - nothing more starts`() {
        val text = reader()
        text.showTrack("3")
        waitFor("the reader loaded") { "warm" in log }
        text.release()
        noReadingThread()
        text.showTrack("3")
        text.enqueue(job(1), soon = true)
        Thread.sleep(50)
        assertTrue(readingThreads().isEmpty())
        assertEquals(null, text.resultOf(1))
    }

    /** Letters are looked at by their shape in the languages whose letters are known; in others all is as before. */
    @Test
    fun `the language letters are read as`() {
        assertEquals("en", PictureText.lettersOf("en-GB", guessed = false))
        assertEquals("pt", PictureText.lettersOf("pt-BR", guessed = false))
        assertEquals("no", PictureText.lettersOf("no-nob", guessed = false))
        assertEquals("ms", PictureText.lettersOf("ms-ind", guessed = false))
        assertEquals(null, PictureText.lettersOf("pl", guessed = false))
        assertEquals(null, PictureText.lettersOf("tr", guessed = false))
        // A track that names none: what the viewer wants, else English.
        assertEquals("fr", PictureText.lettersOf("fr", guessed = true))
        assertEquals("en", PictureText.lettersOf("ar", guessed = true))
        assertEquals("en", PictureText.lettersOf("", guessed = true))
    }
}
