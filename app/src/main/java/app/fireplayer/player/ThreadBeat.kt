package app.fireplayer.player

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Whether the player's own thread still answers. One note at a time is sent to it; while one is unanswered, how long
 * it has waited is how long the thread has been silent. A thread blocked in a call into Fire OS's stuck sound system
 * takes every pause and jump sent to it with it, so only a new player can help (see [FreezeWatch]). One per player, so
 * an answer from an old player's thread can't vouch for a new one. [post] puts a job on that thread (false: it's gone).
 */
class ThreadBeat(private val post: (Runnable) -> Boolean) {

    constructor(looper: Looper) : this(postsOn(looper))

    @Volatile private var answered = 0L
    private var sent = 0L
    private var sentAt = 0L
    private val answer = Runnable { answered++ }

    /** How long the note sent last has gone unanswered at [now] (any steady clock); 0 if answered. Main thread. */
    fun silentMs(now: Long): Long {
        if (answered >= sent) {
            sent = answered + 1
            sentAt = now
            if (!post(answer)) sent = answered
            return 0L
        }
        return now - sentAt
    }

    /**
     * Whether the thread answers a note of its own within [withinMs], waited for here (main thread). Its last answer
     * can be seconds old, and a thread may have blocked since; asked right before its player is let go of, so a blocked
     * one costs this short wait, not the 2 s a surface cleared through it would. A healthy thread answers in a few ms.
     */
    fun answers(withinMs: Long): Boolean {
        val latch = CountDownLatch(1)
        if (!post(Runnable { latch.countDown() })) return false
        return try {
            latch.await(withinMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private companion object {
        fun postsOn(looper: Looper): (Runnable) -> Boolean {
            val h = Handler(looper)
            return { r -> h.post(r) }
        }
    }
}
