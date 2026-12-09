package app.fireplayer.vod.ui

/**
 * A page's opening frame holds only what's on screen: until it's drawn, rows away from where the page opens keep their
 * cards waiting here, and they go in right after it, a row a frame ([VodPage]). Rows that already have answers waiting
 * queue the later ones behind them, so a fresh answer never goes in before the cached one that came first. Nothing
 * waits longer than those few frames, and nothing more is kept. Main thread.
 */
internal class FirstFrame<K : Any> {
    private val waiting = LinkedHashMap<K, MutableList<Runnable>>()

    /** The page's first frame was drawn: from now on only rows already waiting queue their answers. */
    var drawn = false
        private set

    val isEmpty: Boolean get() = waiting.isEmpty()

    /**
     * Whether row [key] (at [index] in the page) keeps its answer waiting: it has some waiting already, or the page is
     * [shown] (a page made ahead out of sight binds its rows as it gets them), not drawn yet, and the row isn't on
     * screen when the page opens at row [opensAt].
     */
    fun waits(key: K, index: Int, opensAt: Int, shown: Boolean): Boolean =
        key in waiting || (!drawn && shown && !onScreen(index, opensAt))

    fun add(key: K, job: Runnable) {
        waiting.getOrPut(key) { ArrayList(2) }.add(job)
    }

    fun markDrawn() {
        drawn = true
    }

    /** The next row's answers, in the order they came; null when none wait. */
    fun next(): List<Runnable>? {
        val it = waiting.entries.iterator()
        if (!it.hasNext()) return null
        val jobs = it.next().value
        it.remove()
        return jobs
    }

    fun clear() = waiting.clear()

    companion object {
        /** Rows on screen with the page's first frame: the one it opens at, the one above and the two below. */
        fun onScreen(index: Int, opensAt: Int): Boolean = index in (opensAt - 1)..(opensAt + 2)
    }
}
