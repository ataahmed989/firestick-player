package app.fireplayer.playback

/**
 * Multiview's pictures let go of one per main-thread message, so closing or leaving never holds the screen for all of
 * them at once. Each release is captured before it's queued ([add]) and runs exactly once, in order. A new stream that
 * asks while any is pending ([deferred]) waits until the last has run, so the provider's connections and the TV's
 * decoders are free again first; one the viewer has given up on meanwhile is dropped ([cancel], or its `wanted` no
 * longer true), while the releases still finish. [flush] runs them all now (a film needs the decoders at once).
 *
 * Main thread only; [post] puts a job on its queue. No Android here, so the rules are unit-tested.
 */
class Retiring(private val post: (Runnable) -> Unit) {

    private inner class Job(val work: () -> Unit) : Runnable {
        var done = false
        override fun run() {
            if (done) return
            done = true
            queue.remove(this)
            pending--
            try {
                work()
            } finally {
                if (pending == 0) drained()
            }
        }
    }

    private val queue = ArrayDeque<Job>()
    private var pending = 0
    /** The opens waiting for the queue to empty, one per owner (the latest wins), in the order they first asked. */
    private val waiting = LinkedHashMap<Any, () -> Unit>()

    /** Some release hasn't run yet. */
    val busy: Boolean get() = pending > 0

    /** [work] runs in a message of its own, after every earlier one. */
    fun add(work: () -> Unit) {
        val j = Job(work)
        queue.addLast(j)
        pending++
        post(j)
    }

    /**
     * Nothing pending: false, and the caller opens now. Else [owner]'s open waits: once the last release has run,
     * [again] runs if [wanted] is still true then. True.
     */
    fun deferred(owner: Any, wanted: () -> Boolean, again: () -> Unit): Boolean {
        if (!busy) return false
        waiting[owner] = { if (wanted()) again() }
        return true
    }

    /** [owner]'s waiting open is dropped. */
    fun cancel(owner: Any) {
        waiting.remove(owner)
    }

    /** Every release not yet run runs now, in order (then the waiting opens). */
    fun flush() {
        while (queue.isNotEmpty()) queue.first().run()
    }

    private fun drained() {
        if (waiting.isEmpty()) return
        val opens = ArrayList(waiting.values)
        waiting.clear()
        for (open in opens) open()
    }
}
