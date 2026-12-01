package app.fireplayer.playback

/**
 * The live picture out of sight (covered on Home or Search, or hidden) for [AFTER_MS]: its video decoder can be let
 * go of while the sound plays on, and the picture comes back as soon as it's about to be seen again. Only from a
 * healthy player: open, playing (not paused or parked), the decoder answering and the picture moving within the last
 * [HEALTHY_MS]; a player in trouble is left to its own recovery. Pure: times are elapsedRealtime ms, passed in.
 */
class LiveOffScreen {
    enum class Action { NONE, ARM, BACK }

    /** The video is off now (let go of while out of sight). */
    var off = false
        private set

    /** When the picture went out of sight ([NONE]: it's in sight). */
    private var unseenSince = NONE

    /** Out of sight now. */
    val unseen: Boolean get() = unseenSince != NONE

    /** Whether the picture can be seen ([v]) at [now]: ARM the wait as it goes out of sight; BACK when it returns with the video off. */
    fun seen(v: Boolean, now: Long): Action {
        if (!v) {
            if (unseenSince != NONE) return Action.NONE
            unseenSince = now
            return Action.ARM
        }
        unseenSince = NONE
        if (!off) return Action.NONE
        off = false
        return Action.BACK
    }

    /**
     * The wait is over at [now]: true (and the video counts as off from then) when the picture has been out of sight
     * [AFTER_MS] and the player is healthy. [outputMovedAt]: when the picture last moved (Long.MIN_VALUE: never).
     */
    fun due(now: Long, open: Boolean, paused: Boolean, parked: Boolean, decoderOk: Boolean, outputMovedAt: Long): Boolean {
        if (off || unseenSince == NONE || now - unseenSince < AFTER_MS) return false
        if (!open || paused || parked || !decoderOk) return false
        // Never subtracted from "never" (Long.MIN_VALUE would wrap round to a recent time).
        if (outputMovedAt == NONE || now - outputMovedAt !in 0..HEALTHY_MS) return false
        off = true
        return true
    }

    /** The picture is about to be seen again: true once while the video is off (it comes back now). */
    fun coming(): Boolean {
        if (!off) return false
        off = false
        return true
    }

    /** A new stream, or none: the video on and the wait forgotten. */
    fun reset() {
        off = false
        unseenSince = NONE
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        const val AFTER_MS = 60_000L
        const val HEALTHY_MS = 10_000L
    }
}
