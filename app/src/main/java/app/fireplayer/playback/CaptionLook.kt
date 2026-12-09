package app.fireplayer.playback

import androidx.media3.common.text.Cue

/**
 * Whether the live channel playing sends caption text. Nearly every channel has a CC1 track (the picture may carry TV
 * captions, so the extractor offers one), most with nothing in it: the Captions window lists a channel's captions only
 * once text has come on it. Nothing is read to find out until the window asks ([look]); then, for [LOOK_MS] at most, the
 * captions are read without being shown, unless the viewer's own are on and read already. The window is full screen's
 * only, so this never runs in Multiview or the small picture, and there's no work per frame: the player says when its
 * captions change. Main thread.
 */
class CaptionLook(private val lookMs: Long = LOOK_MS) {

    enum class Found {
        /** Not looked for on this channel yet. */
        UNKNOWN,
        /** Being looked for, until text comes or the look runs out. */
        LOOKING,
        /** Text came on this channel. */
        YES,
        /** Looked for with none coming. */
        NO,
    }

    /** What the player does after a call: nothing, read the captions unseen (one track), or stop reading them. */
    enum class Step { NOTHING, READ, STOP }

    private var seen = false
    private var none = false
    /** When the look runs out (uptime ms); 0 while none runs. */
    private var endsAt = 0L
    /** The look reads captions the viewer hasn't turned on: it stops reading them when it ends. */
    private var unseen = false

    val found: Found
        get() = when {
            seen -> Found.YES
            endsAt != 0L -> Found.LOOKING
            none -> Found.NO
            else -> Found.UNKNOWN
        }

    val looking: Boolean get() = endsAt != 0L

    /** Another channel (or player): nothing is known of its captions. */
    fun tuned(): Step {
        seen = false
        none = false
        return end()
    }

    /**
     * The Captions window opened at [now] (uptime ms); [shown]: the viewer's captions are on, so read already. Looks
     * again after a look found none: a channel's captions can start with its next programme.
     */
    fun look(now: Long, shown: Boolean): Step {
        if (seen || endsAt != 0L) return Step.NOTHING
        none = false
        endsAt = now + lookMs
        unseen = !shown
        return if (unseen) Step.READ else Step.NOTHING
    }

    /** Captions changed; [text]: something to show ([hasText]). Text ends a look at once. */
    fun cues(text: Boolean): Step {
        if (!text || seen) return Step.NOTHING
        seen = true
        none = false
        return end()
    }

    /** The time is [now]: a look past its end found none. */
    fun due(now: Long): Step {
        if (endsAt == 0L || now < endsAt) return Step.NOTHING
        none = true
        return end()
    }

    /** The window closed: a look stops where it is, with no answer. */
    fun closed(): Step = end()

    /** The viewer turned captions off during a look reading theirs: it carries on unseen, to its end. */
    fun shownOff() {
        if (endsAt != 0L) unseen = true
    }

    private fun end(): Step {
        if (endsAt == 0L) return Step.NOTHING
        val stop = unseen
        endsAt = 0L
        unseen = false
        return if (stop) Step.STOP else Step.NOTHING
    }

    companion object {
        /** How long captions are looked for: long enough for a captioned channel's next line. */
        const val LOOK_MS = 8_000L

        /** Whether [cues] show anything: words, or a picture (DVB subtitles). */
        fun hasText(cues: List<Cue>): Boolean = cues.any { !it.text.isNullOrBlank() || it.bitmap != null }
    }
}
