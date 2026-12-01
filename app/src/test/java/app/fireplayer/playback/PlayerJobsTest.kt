package app.fireplayer.playback

import app.fireplayer.player.LiveBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Delayed work queued for a live player never acts on the player that replaced it (CORRECTIONS 2). */
class PlayerJobsTest {

    /** The main thread's queue on a clock moved by hand; [cancelAll] matches the token by identity, as Handler does. */
    private class FakeQueue : PlayerJobs.Queue {
        private class Item(val job: Runnable, val owner: Any, val at: Long)
        private val items = ArrayList<Item>()
        var now = 0L

        override fun post(job: Runnable, owner: Any, delayMs: Long) { items += Item(job, owner, now + delayMs) }
        override fun cancel(job: Runnable) { items.removeAll { it.job === job } }
        override fun cancelAll(owner: Any) { items.removeAll { it.owner === owner } }

        val pending: Int get() = items.size

        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = items.filter { it.at <= end }.minByOrNull { it.at } ?: break
                items.remove(next)
                now = next.at
                next.job.run()
            }
            now = end
        }
    }

    /** A player: what was asked of it. Equal by name, so two of the same name are equal but not the same. */
    private data class FakePlayer(val name: String) {
        val did = ArrayList<String>()
        fun stop() { did += "stop" }
        fun seek() { did += "seek" }
        fun prepare() { did += "prepare" }
    }

    private val queue = FakeQueue()
    private val jobs = PlayerJobs<FakePlayer>(queue)
    private val log = ArrayList<String>()
    private var builds = 0
    private var retires = 0
    private val h1 = mapOf("User-Agent" to "one")
    private val h2 = mapOf("User-Agent" to "two")

    private fun open(key: Any, name: String): FakePlayer =
        jobs.open(key, { old -> retires++; log += "retire ${old.name}" }) { builds++; log += "build $name"; FakePlayer(name) }

    /** The retry as the wrappers' read the player in use. */
    private var retryRuns = 0
    private val retry = Runnable {
        retryRuns++
        val p = jobs.owner ?: return@Runnable
        p.stop(); p.seek(); p.prepare()
    }

    @Test fun aQueuedRetryNeverActsAfterAChannelChangeOnTheSamePlayer() {
        val a = open(h1 to LiveBuffer.MEDIUM, "A")
        assertTrue(jobs.post(retry, 1_000))
        val again = open(h1 to LiveBuffer.MEDIUM, "A2")
        queue.advance(60_000)
        assertEquals(1, builds)
        assertEquals(0, retires)
        assertSame(a, again)
        assertSame(a, jobs.owner)
        assertEquals(0, retryRuns)
        assertTrue(a.did.isEmpty())
        assertEquals(0, queue.pending)
    }

    @Test fun aQueuedRetryNeverActsOnThePlayerBuiltForOtherHeaders() {
        open(h1, "A")
        jobs.post(retry, 1_000)
        val b = open(h2, "B")
        queue.advance(60_000)
        assertEquals(listOf("build A", "retire A", "build B"), log)
        assertEquals(1, retires)
        assertSame(b, jobs.owner)
        assertEquals(0, retryRuns)
        assertTrue(b.did.isEmpty())
    }

    @Test fun aQueuedRetryNeverActsOnThePlayerBuiltForANewBufferSetting() {
        val a = open(h1 to LiveBuffer.MEDIUM, "A")
        jobs.post(retry, 1_000)
        val b = open(h1 to LiveBuffer.LARGE, "B")
        queue.advance(60_000)
        assertEquals(1, retires)
        assertFalse(jobs.owns(a))
        assertTrue(jobs.owns(b))
        assertEquals(0, retryRuns)
    }

    @Test fun nothingIsInUseWhileTheOldPlayerIsLetGo() {
        var posted = true
        var owned = true
        val a = open(h1, "A")
        jobs.post(retry, 1_000)
        val b = jobs.open(h2, { old -> posted = jobs.post(retry, 0); owned = jobs.owns(old) }) { FakePlayer("B") }
        assertFalse(posted)
        assertFalse(owned)
        assertFalse(jobs.owns(a))
        assertSame(b, jobs.owner)
        assertEquals(0, queue.pending)
    }

    @Test fun lateEventsFromAnOldPlayerAreRefusedAfterEachKindOfChange() {
        var state = 0
        fun event(from: FakePlayer) { if (jobs.owns(from)) { state++; jobs.post(retry, 0) } }

        // The same key: the player is reused, its news still counts.
        val a = open(h1 to LiveBuffer.MEDIUM, "A")
        open(h1 to LiveBuffer.MEDIUM, "A")
        event(a)
        assertEquals(1, state)

        // Other headers.
        val b = open(h2 to LiveBuffer.MEDIUM, "B")
        event(a)
        assertEquals(1, state)

        // Another buffer.
        val c = open(h2 to LiveBuffer.LARGE, "C")
        event(b)
        assertEquals(1, state)

        // An equal player that isn't the one in use.
        val twin = FakePlayer("C")
        assertEquals(c, twin)
        event(twin)
        assertEquals(1, state)

        event(c)
        assertEquals(2, state)
        // Only the work posted for the player in use runs; the earlier players' was dropped with them.
        queue.advance(10)
        assertEquals(1, retryRuns)
    }

    @Test fun closeDropsAllWorkAndLetsGoOnce() {
        val stall = Runnable { log += "stall" }
        val park = Runnable { log += "park" }
        open(h1, "A")
        jobs.post(retry, 1_000)
        jobs.post(stall, 4_000)
        jobs.post(park, 600_000)
        jobs.close { retires++ }
        jobs.close { retires++ }
        assertEquals(1, retires)
        assertEquals(0, queue.pending)
        assertNull(jobs.owner)
        assertFalse(jobs.holds(h1))
        val fresh = open(h1, "A")
        assertEquals(2, builds)
        assertSame(fresh, jobs.owner)
        queue.advance(700_000)
        assertEquals(0, retryRuns)
        assertFalse(log.contains("stall") || log.contains("park"))
    }

    @Test fun aRepostedJobReplacesItsPendingCopy() {
        open(h1, "A")
        val runs = ArrayList<Long>()
        val job = Runnable { runs += queue.now }
        jobs.post(job, 1_000)
        jobs.post(job, 2_000)
        queue.advance(1_500)
        assertTrue(runs.isEmpty())
        queue.advance(1_000)
        assertEquals(listOf(2_000L), runs)
    }

    @Test fun aSelfRepostingStallCheckStopsWithItsPlayer() {
        open(h1, "A")
        var runs = 0
        val stallCheck = object : Runnable {
            override fun run() {
                runs++
                jobs.post(this, 4_000)
            }
        }
        jobs.post(stallCheck, 4_000)
        queue.advance(8_000)
        assertEquals(2, runs)
        open(h2, "B")
        queue.advance(20_000)
        assertEquals(2, runs)
        assertEquals(0, queue.pending)
    }

    @Test fun aFailedBuildLeavesNothingInUse() {
        open(h1, "A")
        try {
            jobs.open(h2, { retires++ }) { throw IllegalStateException("no player") }
        } catch (_: IllegalStateException) {
        }
        assertEquals(1, retires)
        assertNull(jobs.owner)
        assertFalse(jobs.post(retry, 0))
        assertEquals(0, queue.pending)
        open(h2, "B")
        assertEquals(2, builds)
    }

    @Test fun onePlayersWorkIsNeverCancelledByAnothers() {
        val other = PlayerJobs<FakePlayer>(queue)
        open(h1, "A")
        other.open(h1, {}) { FakePlayer("A") }
        var otherRuns = 0
        jobs.post(retry, 1_000)
        other.post(Runnable { otherRuns++ }, 1_000)
        jobs.close { retires++ }
        queue.advance(2_000)
        assertEquals(0, retryRuns)
        assertEquals(1, otherRuns)
    }
}
