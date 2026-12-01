package app.fireplayer.playback

/**
 * Chain-on-close: when the provider closes a plain live stream (MPEG-TS over HTTP, its one load complete), a second
 * copy of the same channel is queued behind it, so the next connection opens while what was loaded plays out, rather
 * than after the channel ends. Single view only. Pure: times are elapsedRealtime ms, passed in.
 *
 * Bounded every way: at most two items (the one playing and the one queued), only after the item played
 * [MIN_PLAYED_MS], at most [MAX_PER_MINUTE] a minute on a channel; an item that ends sooner, or more often, reaches the
 * end as before and today's reconnect (with its back-off) applies. The wait at the take-over isn't counted as a stall
 * for at most [GRACE_AFTER_MS] past the transition and never past [GRACE_MAX_MS] after queueing ([inGrace]), and a
 * failed next connection ends as an ended stream ([afterError]).
 */
class LiveChain {
    enum class After { ENDED_PATH, NORMAL }

    /** When the items queued on this channel in the last minute were queued (at most [MAX_PER_MINUTE]). */
    private val recent = ArrayDeque<Long>()
    private var queuedAt = NONE
    private var transitionAt = NONE
    private var stallAt = NONE

    /** A next item is queued and hasn't taken over yet (its first READY after the transition). */
    var isQueued = false
        private set

    /** The queued item became the one playing and hasn't reached READY since. */
    val awaitingReady: Boolean get() = isQueued && transitionAt != NONE

    /**
     * Whether the load that just completed should queue the next connection: the stream's one media load
     * ([progressive], [mediaLoad]) of the item playing ([currentPeriod]), the only item ([items] == 1, nothing queued),
     * played [MIN_PLAYED_MS] since its first READY, fewer than [MAX_PER_MINUTE] queued in the last minute, not paused,
     * and the decoder answering ([decoderOk]).
     */
    fun shouldChain(
        progressive: Boolean,
        mediaLoad: Boolean,
        currentPeriod: Boolean,
        items: Int,
        playedMs: Long,
        paused: Boolean,
        decoderOk: Boolean,
        now: Long,
    ): Boolean {
        if (!progressive || !mediaLoad || !currentPeriod || items != 1 || isQueued) return false
        if (playedMs < MIN_PLAYED_MS || paused || !decoderOk) return false
        while (recent.isNotEmpty() && now - recent.first() >= WINDOW_MS) recent.removeFirst()
        return recent.size < MAX_PER_MINUTE
    }

    /** The next item was queued at [now]. */
    fun queued(now: Long) {
        queuedAt = now
        transitionAt = NONE
        stallAt = NONE
        isQueued = true
        recent.addLast(now)
    }

    /** The queued item became the one playing at [now]. */
    fun transitioned(now: Long) {
        if (isQueued && transitionAt == NONE) transitionAt = now
    }

    /** Playback waited (buffering) at [now] during the take-over; the first wait counts for [tookOver]. */
    fun stalled(now: Long) {
        if (isQueued && stallAt == NONE) stallAt = now
    }

    /** The next item reached READY at [now]: how long playback waited for it (0 when it didn't). */
    fun tookOver(now: Long): Long {
        val waited = if (stallAt == NONE) 0L else now - stallAt
        isQueued = false
        stallAt = NONE
        return waited
    }

    /** A wait now is the take-over's, not a stall: from queueing to [GRACE_AFTER_MS] past the transition, never past [GRACE_MAX_MS]. */
    fun inGrace(now: Long): Boolean {
        if (queuedAt == NONE || now - queuedAt > GRACE_MAX_MS) return false
        return transitionAt == NONE || now - transitionAt <= GRACE_AFTER_MS
    }

    /** A playback error: a source error while the next item is queued (or taking over) is its connection failing. */
    fun afterError(queued: Boolean, sourceError: Boolean): After = if (queued && sourceError) After.ENDED_PATH else After.NORMAL

    /** The queue is gone (a new stream, a reconnect, the player let go of): [sameChannel] keeps the minute's count. */
    fun reset(sameChannel: Boolean) {
        queuedAt = NONE
        transitionAt = NONE
        stallAt = NONE
        isQueued = false
        if (!sameChannel) recent.clear()
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        const val MIN_PLAYED_MS = 5_000L
        const val MAX_PER_MINUTE = 6
        const val WINDOW_MS = 60_000L
        const val GRACE_AFTER_MS = 2_000L
        const val GRACE_MAX_MS = 20_000L
        /** How long after the take-over the decoders' record is read (for the log). */
        const val RECORD_MS = 2_000L
    }
}
