package app.fireplayer.subs

/**
 * Where a background thread waits with nothing to do: until [wake] is called (or a while passes), never looking again
 * and again meanwhile. A wake that comes before the wait isn't lost.
 */
class IdleWait {
    private val lock = Object()
    private var woken = false

    fun wake() = synchronized(lock) {
        woken = true
        lock.notifyAll()
    }

    /**
     * Waits until woken, or [maxMs] (0: no limit), unless [busy] says there's something to do already. True when it was
     * woken. Interrupting the thread ends the wait ([InterruptedException]).
     */
    fun await(maxMs: Long, busy: () -> Boolean): Boolean = synchronized(lock) {
        if (!woken && !busy()) {
            if (maxMs > 0) lock.wait(maxMs) else lock.wait()
        }
        val was = woken
        woken = false
        was
    }
}
