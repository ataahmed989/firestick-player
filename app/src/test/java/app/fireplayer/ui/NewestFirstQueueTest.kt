package app.fireplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The pictures' queue: the newest first, spare time's behind every other. */
class NewestFirstQueueTest {

    private class Job(val name: String, var spare: Boolean = false) : Runnable {
        override fun run() = Unit
    }

    private val queue = NewestFirstQueue { (it as Job).spare }

    private fun order(): List<String> = generateSequence { queue.poll() }.map { (it as Job).name }.toList()

    @Test
    fun theNewestGoesFirstAndSpareTimesGoLast() {
        queue.offer(Job("poster 1"))
        queue.offer(Job("backdrop ahead", spare = true))
        queue.offer(Job("poster 2"))
        queue.offer(Job("next row ahead", spare = true))
        queue.offer(Job("poster 3"))
        assertEquals(listOf("poster 3", "poster 2", "poster 1", "backdrop ahead", "next row ahead"), order())
    }

    @Test
    fun aSpareJobAskedForByARealUseMovesToTheHead() {
        val ahead = Job("decoded ahead", spare = true)
        queue.offer(ahead)
        queue.offer(Job("poster"))
        // As ImageLoader.promote does: no longer spare, out of the queue and in again.
        ahead.spare = false
        queue.remove(ahead)
        queue.offer(ahead)
        assertEquals(listOf("decoded ahead", "poster"), order())
    }
}
