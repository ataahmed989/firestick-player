package app.fireplayer.vod.data

/**
 * Ids asked about once while the app runs: never again once answered or while the answer is on its way. One whose
 * asking failed (offline at boot, a timeout) may be asked again [retryMs] later, so a failure isn't kept till the app
 * restarts. Times are any clock's ms; a clock gone back lets it be asked again. Thread-safe.
 */
class AskedOnce(private val retryMs: Long) {

    // Id -> when its asking failed; ASKED while it's on its way or answered.
    private val asked = HashMap<String, Long>()

    /** Whether [id] is to be asked about now; true marks it asked. */
    @Synchronized
    fun ask(id: String, now: Long): Boolean {
        val failedAt = asked[id]
        if (failedAt == ASKED) return false
        if (failedAt != null && now - failedAt in 0 until retryMs) return false
        asked[id] = ASKED
        return true
    }

    /** Asking about [id] failed at [now]: it may be asked again [retryMs] later. */
    @Synchronized
    fun failed(id: String, now: Long) {
        asked[id] = now
    }

    private companion object {
        const val ASKED = Long.MIN_VALUE
    }
}
