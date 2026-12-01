package app.fireplayer.playback

import androidx.media3.common.Player

/**
 * Whether a live picture really moves, judged every [CHECK_MS] from the video decoder's own counters (read after
 * ensureUpdated), never from READY or isPlaying alone: a picture that stopped while the player still said it was
 * playing went unnoticed before (27 Nov).
 *
 * - A shown picture counts rendered frames; a hidden one (no surface) also counts output the decoder skipped, as
 *   nothing is rendered then. Buffers dropped, or skipped while a seek flushes, never count as a picture.
 * - Counters belong to one decoder: a new counters object starts from 0 and is never compared with the one before, so
 *   a decoder reused across channels and one made afresh are judged alike. Its start count is only for the log.
 * - Only a shown picture, meant to play and not held back, is judged ([Mode.VISIBLE]). Paused, silenced for a moment
 *   (Alexa answering: [Mode.SUPPRESSED]), video turned off, hidden, or a channel with no picture (radio) are never
 *   judged; coming back from any of them, or a gap between checks, starts the watch afresh.
 * - Before the first frame: after [FIRST_MS] with no tracks, or tracks but nothing fed to the decoder, it only says
 *   it's waiting (Media3 keeps asking by itself); fed for [FIRST_MS] with nothing out is [Verdict.NO_PICTURE].
 * - After it: no new frame for [FROZEN_MS] while playing is [Verdict.FROZEN], never within [HOLD_MS] of a jump in the
 *   stream's position or a change of the video's format.
 * - Across jumps of the same channel (a reconnect, the next connection taking over), which start those windows again,
 *   the time the picture was meant to move and didn't still adds up: [LONG_MS] of it is a verdict all the same, so a
 *   channel that drops every few seconds can't hide a picture that stopped. Only frames, another channel or a change
 *   of mode (hidden, held back, a gap between looks) start that count again.
 * - The player's thread falling silent gives no verdict before a window ends; answering again doesn't restart it, so a
 *   thread that keeps falling silent still gets one.
 * - One quick reopen per channel ([takeQuick]); it comes back only once frames have moved on every look for
 *   [QUICK_BACK_MS], or with another channel. Rebuilding the player keeps it used, so a channel that keeps stopping
 *   soon after each reopen is down to the slow tries, never a new player every half minute.
 *
 * Pure: times are passed in (elapsedRealtime ms, never compared with [LiveTiming]'s uptime). Main thread only.
 */
class LivePictureWatch {

    enum class Mode { OFF, SUPPRESSED, VIDEO_OFF, HIDDEN, VISIBLE }

    enum class Verdict { NONE, SHOWN, WAITING_SERVER, WAITING_PICTURE, NO_PICTURE, FROZEN, BLOCKED }

    /**
     * One look at the player. [counters]: the video decoder's counters object (identity only; null while there is
     * none); [rendered], [skipped] (output), [queued] (input buffers) and [inits] read from it. [format]: the video
     * format (identity only). [recovering]: a reconnect of ours is pending, a refusal is shown, or Media3 is retrying a
     * load by itself. [silentMs]: how long the player's own thread hasn't answered.
     */
    class Look(
        val counters: Any?, val rendered: Int, val skipped: Int, val queued: Int, val inits: Int,
        val format: Any?, val mode: Mode, val playing: Boolean, val tracksKnown: Boolean,
        val hasVideo: Boolean, val recovering: Boolean, val silentMs: Long,
    )

    // The channel episode.
    private var channelKey: String? = null
    private var quickUsed = false

    /** The quick reopen was taken and the picture hasn't moved since. */
    var owed = false
        private set

    /** When the picture last moved (elapsedRealtime); [NONE] before any. */
    var lastProgressAt = NONE
        private set

    /** How long the last opened stream took to its first frame. */
    var shownAfterMs = 0L
        private set

    /** When the counters object in use was first seen; [NONE] before any. */
    var countersSeenAt = NONE
        private set

    // The open: its windows and baselines.
    private var openedAt = 0L
    private var winAt = 0L
    private var fedAt = NONE
    private var shown = false
    private var counters: Any? = null
    private var base = 0
    private var baseKnown = false
    private var queuedBase = 0
    private var framesSinceOpen = 0L
    private var moved = false
    private var movedNews = false
    private var holdUntil = NONE
    private var stillSince = 0L
    private var format: Any? = UNSEEN
    private var steadySince = NONE
    private var lastLook = NONE
    private var lastMode = UNSET
    private var rebaseAsked = false
    // The channel's long count, kept across opens: time meant to move without a frame, and the last look's time.
    private var failingMs = 0L
    private var failingLook = NONE
    private var everShown = false

    /** The channel playing is [key]: another one starts a new episode (its quick reopen allowed again). */
    fun channel(key: String) {
        if (key == channelKey) return
        channelKey = key
        quickUsed = false
        owed = false
        steadySince = NONE
        failingMs = 0L
        everShown = false
    }

    /**
     * A stream was opened, or jumped (a reconnect, Go live), at [now]: the first-picture window starts again.
     * [counters] and [queued]: the decoder's counters at that moment, if any (their frames so far don't count).
     */
    fun opened(now: Long, counters: Any?, queued: Int) {
        openedAt = now
        winAt = now
        lastLook = now
        lastMode = UNSET
        shown = false
        fedAt = NONE
        if (counters != null && counters !== this.counters) countersSeenAt = now
        this.counters = counters
        baseKnown = false
        queuedBase = queued
        framesSinceOpen = 0L
        moved = false
        movedNews = false
        holdUntil = NONE
        stillSince = now
        format = UNSEEN
        steadySince = NONE
        rebaseAsked = false
    }

    /** The stream's position jumped at [now] (a seek, a timestamp jump): no freeze is judged for [HOLD_MS]. */
    fun discontinuity(now: Long) {
        holdUntil = now + HOLD_MS
        stillSince = now
    }

    /** The next look starts afresh (a moment's loss of the sound is over): baselines taken again, windows restarted. */
    fun rebase() {
        rebaseAsked = true
    }

    fun check(now: Long, look: Look): Verdict {
        // 1. A shown picture whose stream has no video (radio) is never judged.
        val mode = if (look.mode == Mode.VISIBLE && look.tracksKnown && !look.hasVideo) NO_VIDEO else look.mode.ordinal
        val isSilent = look.silentMs >= SILENT_MS
        // 2. Start afresh after a change of mode, a gap or a rebase asked for. Not when the thread answers again: one
        // that keeps falling silent would otherwise restart the window for good (its silent time counts).
        val rebase = (lastMode != UNSET && mode != lastMode) || now - lastLook > GAP_MS || rebaseAsked
        lastMode = mode
        lastLook = now
        rebaseAsked = false
        if (rebase) {
            if (shown) stillSince = now else winAt = now
        }

        // 3-4. Progress: frames out of this decoder since the last look (a new decoder's counters start from 0).
        var progress = 0
        val c = look.counters
        if (c != null) {
            if (c !== counters) {
                counters = c
                countersSeenAt = now
                base = 0
                baseKnown = true
                queuedBase = 0
            }
            val metric = when (mode) {
                Mode.VISIBLE.ordinal -> look.rendered
                Mode.HIDDEN.ordinal -> look.rendered + look.skipped
                else -> 0
            }
            if (rebase || !baseKnown) {
                baseKnown = true
            } else if (metric > base) {
                progress = metric - base
            }
            base = metric
            // 8. Fed: input reached this decoder since the open.
            if (fedAt == NONE && look.queued > queuedBase) fedAt = now
        }
        if (progress > 0) {
            lastProgressAt = now
            framesSinceOpen += progress
        }
        // 5. Moving: enough frames since the open to call it recovered (not READY, not a first frame).
        if (!moved && framesSinceOpen >= MEANINGFUL_FRAMES) {
            moved = true
            movedNews = true
            owed = false
        }
        // 6. Steady: frames on every look for QUICK_BACK_MS give the quick reopen back.
        if (progress > 0) {
            if (steadySince == NONE) steadySince = now
            if (now - steadySince >= QUICK_BACK_MS) quickUsed = false
        } else {
            steadySince = NONE
        }
        // Bookkeeping that holds whatever the verdict: a new video format, and when the picture last moved.
        if (look.format !== format) {
            if (format !== UNSEEN && format != null && look.format != null) discontinuity(now)
            format = look.format
        }
        if (!look.playing || progress > 0) stillSince = now

        // The long count: time a picture was meant to move (playing, or fed before its first frame) and didn't,
        // across this channel's jumps. A frame, a change of mode or a gap starts it again; a recovery under way pauses it.
        val prevLook = failingLook
        failingLook = now
        if (rebase || progress > 0 || mode != Mode.VISIBLE.ordinal || c == null || !look.tracksKnown ||
            prevLook == NONE || now - prevLook > GAP_MS) {
            failingMs = 0L
        } else if (!look.recovering && (look.playing || (!shown && fedAt != NONE))) {
            failingMs += now - prevLook
        }

        // 7. Our own retry, a refusal or Media3's load retry under way: no verdict.
        if (look.recovering) return Verdict.NONE

        // The long count ran out: the picture hasn't moved for that long, whatever the jumps in between.
        if (failingMs >= LONG_MS) return failed(now, if (everShown) Verdict.FROZEN else Verdict.NO_PICTURE)

        // 9. The player's thread is silent: nothing more until the window ends.
        val ended = if (shown) now - stillSince >= FROZEN_MS else now - winAt >= FIRST_MS
        if (isSilent && !ended) return Verdict.BLOCKED

        // 10. Not judged: only the first progress shows.
        if (mode != Mode.VISIBLE.ordinal) return if (!shown && progress > 0) shownNow(now) else Verdict.NONE

        // 11. Before the first frame.
        if (!shown) {
            if (progress > 0) return shownNow(now)
            if (now - winAt < FIRST_MS) return Verdict.NONE
            val verdict = when {
                isSilent -> Verdict.NO_PICTURE
                !look.tracksKnown -> Verdict.WAITING_SERVER
                fedAt == NONE -> Verdict.WAITING_PICTURE
                now - maxOf(winAt, fedAt) >= FIRST_MS -> Verdict.NO_PICTURE
                else -> Verdict.WAITING_PICTURE
            }
            return if (verdict == Verdict.NO_PICTURE) failed(now, verdict) else verdict
        }

        // 12. After it: frozen while playing.
        if (now - stillSince >= FROZEN_MS && now >= holdUntil) return failed(now, Verdict.FROZEN)
        return Verdict.NONE
    }

    /** [v] (no picture, or frozen) is said at [now]: the windows and the long count start again from here. */
    private fun failed(now: Long, v: Verdict): Verdict {
        failingMs = 0L
        if (shown) {
            stillSince = now
        } else {
            winAt = now
            fedAt = now
        }
        return v
    }

    private fun shownNow(now: Long): Verdict {
        shown = true
        everShown = true
        shownAfterMs = now - openedAt
        stillSince = now
        return Verdict.SHOWN
    }

    /** True exactly once per open, when the picture has moved [MEANINGFUL_FRAMES] frames since. */
    fun takeMoved(): Boolean {
        val m = movedNews
        movedNews = false
        return m
    }

    /** The channel's one quick reopen: true when it may be taken now (it then is, until frames move steadily again). */
    fun takeQuick(): Boolean {
        if (quickUsed) return false
        quickUsed = true
        owed = true
        return true
    }

    companion object {
        /** No time yet. Compare against it before subtracting. */
        const val NONE = Long.MIN_VALUE

        /**
         * A wait ([v]) said while the channel is already down to its slow tries ([slow]: "Trying again every 30
         * seconds") is the next try due: nothing else would make it (no error comes from a channel that sends nothing).
         */
        fun triesAgain(v: Verdict, slow: Boolean): Boolean =
            slow && (v == Verdict.WAITING_SERVER || v == Verdict.WAITING_PICTURE)

        /**
         * A try on the same player (the slow lane's, a reconnect, another stream) would go to a thread silent
         * [silentMs]: true when that thread counts as blocked, so the player is let go of instead (timed, through the
         * decoder gate) and never prepared again. A thread that answers keeps the channel's slow lane on its player.
         */
        fun threadBlocked(silentMs: Long): Boolean = silentMs >= SILENT_MS

        /** The mode a player is in: meant to play, not held back, video on, on a surface with a size. */
        fun modeOf(playWhenReady: Boolean, suppression: Int, videoOff: Boolean, surfaceWidth: Int): Mode = when {
            !playWhenReady -> Mode.OFF
            suppression != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> Mode.SUPPRESSED
            videoOff -> Mode.VIDEO_OFF
            surfaceWidth <= 0 -> Mode.HIDDEN
            else -> Mode.VISIBLE
        }

        const val CHECK_MS = 4_000L
        const val FIRST_MS = 15_000L
        const val FROZEN_MS = 20_000L
        const val HOLD_MS = 30_000L
        const val GAP_MS = 8_000L
        const val SILENT_MS = 3_000L
        const val MEANINGFUL_FRAMES = 25
        /**
         * Frames on every look this long give a channel's quick reopen back. Long (not [LiveReconnect.STEADY_MS]): a
         * channel that plays a little after each reopen and stops again isn't given a new player every half minute.
         */
        const val QUICK_BACK_MS = 120_000L
        /** Meant to move without a frame this long in all, across the channel's jumps: a verdict ([FIRST_MS] + [FROZEN_MS]). */
        const val LONG_MS = FIRST_MS + FROZEN_MS
        /**
         * How long after Media3 reported a failed load it may still be retrying by itself: its longest wait between
         * tries (5 s) plus a try that hangs until the connection's connect or read timeout (10 s, PlayerFactory), and
         * some margin. No reconnect of ours meanwhile.
         */
        const val LOAD_RETRY_MS = 18_000L

        const val WAITING_SERVER = "Waiting for the channel's server"
        const val WAITING_PICTURE = "Waiting for the channel's picture"
        const val NO_PICTURE_LINE = "This channel isn't sending a picture right now"

        private const val UNSET = -1
        private const val NO_VIDEO = 99
        private val UNSEEN = Any()
    }
}
