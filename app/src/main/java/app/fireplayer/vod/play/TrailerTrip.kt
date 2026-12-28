package app.fireplayer.vod.play

import app.fireplayer.vod.Cancel

/**
 * A trailer watched in SmartTube, from the title page and back: when SmartTube is closed after it (the owner's wish:
 * Back closes it rather than leaving it running behind FirePlayer). Main thread.
 *
 * Android only closes an app that's out of sight, which SmartTube is a moment after this screen is back, or up to 10 s
 * later on a busy TV: so [close] is asked for a few times ([CLOSE_AT_MS]; once it's closed there's nothing left to
 * close). Never while a trailer plays or starts, and never without one opened here: the owner's own SmartTube, left
 * running, is theirs.
 */
class TrailerTrip(private val ticker: Ticker, private val close: () -> Unit) {

    /** A trailer was opened, and this screen hasn't shown since. */
    var out = false
        private set
    private var next: Cancel? = null

    /** A trailer opens: SmartTube isn't closed any more after the one before, which would close this one as it starts. */
    fun opened() {
        next?.cancel()
        next = null
        out = true
    }

    /** It didn't open after all. */
    fun failed() {
        out = false
    }

    /** This screen shows again. */
    fun back() {
        if (!out) return
        out = false
        closeAt(0)
    }

    /** This screen goes out of sight (a film, Home) with SmartTube perhaps not closed yet: closed now, and no later. */
    fun away() {
        val waiting = next ?: return
        waiting.cancel()
        next = null
        close()
    }

    private fun closeAt(i: Int) {
        next = if (i > CLOSE_AT_MS.lastIndex) null else ticker.after(CLOSE_AT_MS[i] - if (i > 0) CLOSE_AT_MS[i - 1] else 0L) {
            close()
            closeAt(i + 1)
        }
    }

    companion object {
        /** After this screen is back, ms: the last after Android's own limit for an app to be done stopping (10 s). */
        val CLOSE_AT_MS = listOf(600L, 1_500L, 3_000L, 6_000L, 11_000L)
    }
}
