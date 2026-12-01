package app.fireplayer.playback

import androidx.media3.exoplayer.ExoTimeoutException

/**
 * Whether the TV's video decoder still answers, judged only from players this app let go of. A release that Media3
 * reports as timed out (or that took its whole timeout) while the player's own thread is still alive makes that
 * thread a suspect: new players wait ([Gate.Wait]) until it ends. Still alive [CONFIRM_MS] later, the decoder is
 * taken to be stuck ([Gate.Stuck], the message [TEXT]): no player is built by itself, and the viewer gets exactly one
 * try per such episode, never refilled with time. The episode ends when every suspect thread has ended, or when a
 * player built after it started shows a picture that moves ([progressed]); a channel that merely shows no picture
 * never starts one, and nothing from an older player or episode clears a newer one.
 *
 * Kept in memory for the process, checked only when asked (no timer). Main thread only; no Android here.
 */
class DecoderHealth(private val say: (String) -> Unit = {}) {

    sealed class Gate {
        object Open : Gate()
        /** Ask again in [ms] (a suspect thread may still end). */
        class Wait(val ms: Long) : Gate()
        object Stuck : Gate()
    }

    private class Entry(val player: Long, val since: Long, val alive: () -> Boolean, val state: () -> String)

    private val retiring = ArrayList<Entry>()
    private var serial = 0L
    /** The current (or last) episode, counted from 1; 0 before any. */
    var episode = 0L
        private set
    /** The last player built before the episode started: only a later one can end it by playing. */
    private var mark = 0L
    private var viewerTried = false
    private var stuck = false
    private var saidStuck = 0L

    /** A new player is being built: its number. */
    fun newPlayer(): Long = ++serial

    /** Player [player] was let go of at [now]; [timedOut] by Media3's own report or its full wait; [alive]: its thread. */
    fun retired(player: Long, timedOut: Boolean, now: Long, alive: () -> Boolean) =
        retired(player, timedOut, now, alive) { "unknown" }

    /** As above, with the thread's state for the log ([state]). */
    fun retired(player: Long, timedOut: Boolean, now: Long, alive: () -> Boolean, state: () -> String) {
        if (!timedOut || !alive()) return
        settle(now)
        if (retiring.isEmpty()) {
            episode++
            mark = serial
            viewerTried = false
            stuck = false
        }
        retiring += Entry(player, now, alive, state)
    }

    /** May a player be built at [now]? [byViewer]: the viewer asked (OK, a channel picked), not the app by itself. */
    fun mayOpen(now: Long, byViewer: Boolean): Gate {
        settle(now)
        if (retiring.isEmpty()) return Gate.Open
        if (!stuck) {
            val deadline = retiring.minOf { it.since } + CONFIRM_MS
            return Gate.Wait(minOf(POLL_MS, deadline - now).coerceAtLeast(1L))
        }
        if (byViewer && !viewerTried) {
            viewerTried = true
            return Gate.Open
        }
        return Gate.Stuck
    }

    /**
     * The viewer's one try would be granted now ([mayOpen] with byViewer): it must go to a newly built player, whose
     * picture moving can end the episode ([progressed]); one built before the episode never can.
     */
    fun viewerTryDue(now: Long, byViewer: Boolean): Boolean = byViewer && isStuck(now) && !viewerTried

    /** Player [player]'s picture moved: true when that ends the episode (it was built after the episode began). */
    fun progressed(player: Long): Boolean {
        if (retiring.isEmpty() || player <= mark) return false
        retiring.clear()
        stuck = false
        say("Live: a new player's picture is moving; the decoder answers again")
        return true
    }

    /** A let-go player's thread is still blocked: don't touch the decoder's surface (or anything else) needlessly. */
    fun suspect(now: Long): Boolean {
        settle(now)
        return retiring.isNotEmpty()
    }

    fun isStuck(now: Long): Boolean {
        settle(now)
        return stuck
    }

    private fun settle(now: Long) {
        if (retiring.isEmpty()) return
        retiring.removeAll { !it.alive() }
        if (retiring.isEmpty()) {
            stuck = false
            say("Live: the blocked player threads ended; new players allowed again")
            return
        }
        if (stuck) return
        val old = retiring.firstOrNull { now - it.since >= CONFIRM_MS } ?: return
        stuck = true
        if (saidStuck != episode) {
            saidStuck = episode
            say("Live: a let-go player's thread is still blocked after ${CONFIRM_MS / 1000} s (thread state ${old.state()}); the TV's video decoder isn't responding")
        }
    }

    companion object {
        const val CONFIRM_MS = 5_000L
        const val POLL_MS = 500L
        const val TEXT = "The TV's video decoder isn't responding.\nRestart the Fire TV: hold Select and Play/Pause for 5 seconds."

        /** Which operation Media3 says timed out ([ExoTimeoutException.timeoutOperation]); -1 when it's not a timeout. */
        fun timeoutOperation(cause: Throwable?): Int = (cause as? ExoTimeoutException)?.timeoutOperation ?: -1
    }
}
