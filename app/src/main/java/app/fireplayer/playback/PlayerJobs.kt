package app.fireplayer.playback

import android.os.Handler
import android.os.SystemClock

/**
 * The one player a live wrapper uses now ([owner]) and every piece of delayed work posted for it (a retry, the stall
 * check, the paused channel's clock). Work is posted with the player itself as its token, so changing or letting go of
 * the player drops all of it at once: a retry queued for an old player can never act on its replacement, whatever the
 * change (another channel, other headers, a new buffer setting). While a player is being let go of nothing is in use,
 * so nothing can be posted for it, and a late event from it is refused ([owns] compares the instance, not equality).
 *
 * Main thread only; no Android here but [on], so the rules are unit-tested.
 */
class PlayerJobs<P : Any>(private val queue: Queue) {

    /** Where the work waits: the main thread's queue in the app, a fake clock in tests. */
    interface Queue {
        fun post(job: Runnable, owner: Any, delayMs: Long)
        fun cancel(job: Runnable)
        fun cancelAll(owner: Any)
    }

    /** The player in use (null: none, or being let go of). */
    var owner: P? = null
        private set

    /** What [owner] was built for (headers, and the buffer setting for the one live player). */
    private var key: Any? = null

    /** A player built for [key] is in use. */
    fun holds(key: Any): Boolean = owner != null && this.key == key

    /**
     * The player for [key]: the one in use when it was built for the same, else a new one from [build], the old one
     * handed to [retire] first. Either way the old player's pending work is dropped before anything else happens.
     */
    fun open(key: Any, retire: (P) -> Unit, build: () -> P): P {
        val old = owner
        drop()
        if (old != null && key == this.key) {
            owner = old
            return old
        }
        if (old != null) {
            this.key = null
            retire(old)
        }
        val p = build()
        this.key = key
        owner = p
        return p
    }

    /** The player in use is let go of ([retire]) with all its work; nothing in use after. No player: nothing done. */
    fun close(retire: (P) -> Unit) {
        val old = owner ?: return
        drop()
        key = null
        retire(old)
    }

    /** Runs [job] after [delayMs] for the player in use, replacing its pending copy. False (nothing posted) with none. */
    fun post(job: Runnable, delayMs: Long): Boolean {
        val o = owner ?: return false
        queue.cancel(job)
        queue.post(job, o, delayMs)
        return true
    }

    fun cancel(job: Runnable) = queue.cancel(job)

    /** [p] is the player in use (the same instance): its news still counts. */
    fun owns(p: Any?): Boolean = p != null && p === owner

    private fun drop() {
        owner?.let { queue.cancelAll(it) }
        owner = null
    }

    companion object {
        /** The queue of [h]'s thread, each job tagged with its player. */
        fun on(h: Handler): Queue = object : Queue {
            override fun post(job: Runnable, owner: Any, delayMs: Long) {
                h.postAtTime(job, owner, SystemClock.uptimeMillis() + delayMs)
            }
            override fun cancel(job: Runnable) = h.removeCallbacks(job)
            override fun cancelAll(owner: Any) = h.removeCallbacksAndMessages(owner)
        }
    }
}
