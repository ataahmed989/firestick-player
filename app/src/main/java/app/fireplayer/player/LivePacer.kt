package app.fireplayer.player

import kotlin.math.abs

/**
 * Live TV's frame timing ([LivePacedRenderer]), apart from Media3 so it can be tested. Channels play on a TV left at the
 * screen's own rate (59.94 Hz), where Media3's lining up of frames lost 28% of a 29.97 fps channel's (two frames on
 * one refresh, measured on a Fire TV Stick 4K Max), and its times wobble 10 to 15 ms, most of a refresh at that rate.
 *
 * A channel's frame lasts a whole number of refreshes (29.97 and 59.94 fps at 59.94 Hz: [TvRefresh.whole]) or not (25
 * and 50 fps):
 *  - a whole number: as films on a TV at their rate ([FramePacer]), each frame that many refreshes after the one before,
 *    moved a refresh only when the frames' times have drifted that far on average;
 *  - not: each frame on the refresh nearest its time as the latest frames' times have it (Media3's wobble averaged out),
 *    so a 25 fps channel shows its frames 2 and 3 refreshes in turn, a 50 fps one 1 and 2, as the rates make, and
 *    never two frames on one refresh. A frame [JUMP] refreshes or more from where the frames have been (the sound's
 *    delay changed, the channel paused) starts the average afresh.
 *
 * Either way a frame goes out half a refresh before its refresh, the refreshes timed from when frames reached the
 * screen, and while the screen disagrees with the refresh measured, frames go out on Media3's times ([FramePacer.rendered]).
 * All on the playback thread, a few sums a frame and nothing made.
 */
class LivePacer {

    // A refresh at 59.94 Hz is 16.7 ms, so Media3's wobble is most of one: frames are moved by the average, or followed
    // at once, only further off than a film's are (at 23.976 Hz the same wobble is a third of a refresh).
    private val whole = FramePacer(slack = SLACK, follow = FOLLOW)
    private var refreshNs = 0L
    // A frame of a rate between two cadences: the latest frame's time as the frames' times have it lately (0: none yet),
    // and the refresh it went to.
    private var smoothNs = 0L
    private var lastTargetNs = 0L

    /** What [paced] did with the latest frame ([FramePacer.MEDIA3], [FramePacer.START], [FramePacer.SAME]...). */
    var move = FramePacer.MEDIA3
        private set

    /** A new decoder: nothing known of the screen yet. */
    fun reset() {
        whole.reset()
        refreshNs = 0L
        smoothNs = 0L
        lastTargetNs = 0L
        move = FramePacer.MEDIA3
    }

    /**
     * A frame reached the screen at [nanoTime]: true when, from now on, the screen disagrees with [periodNs], the refresh
     * measured while frames are lined up here ([unaligned]: Media3's own lining up is off).
     */
    fun rendered(nanoTime: Long, unaligned: Boolean, periodNs: Long, mode: Int): Boolean {
        refreshNs = nanoTime
        return whole.rendered(nanoTime, unaligned, periodNs, mode)
    }

    /**
     * When to send out a frame Media3 would send at [releaseTimeNs], on a TV whose refreshes are [periodNs] long (Media3's
     * time itself while it lines frames up, not [unaligned]); [frameNs]
     * is the channel's frame length (0 when not known yet), [missing] how many frames are missing before this one. When
     * [move] is then [FramePacer.SAME] the frame would only take the place of the one before on the screen: it isn't sent.
     */
    fun paced(releaseTimeNs: Long, unaligned: Boolean, periodNs: Long, mode: Int, frameNs: Long, missing: Int = 0): Long {
        if (frameNs <= 0L || periodNs <= 0L || TvRefresh.whole(frameNs, periodNs)) {
            smoothNs = 0L
            lastTargetNs = 0L
            val at = whole.paced(releaseTimeNs, unaligned, periodNs, mode, frameNs, missing)
            move = whole.move
            return at
        }
        val refresh = refreshNs
        if (!unaligned || refresh == 0L || whole.offGrid(periodNs, mode)) {
            smoothNs = 0L
            lastTargetNs = 0L
            move = FramePacer.MEDIA3
            return releaseTimeNs
        }
        val expected = smoothNs + frameNs * (1 + missing.coerceIn(0, FramePacer.MAX_MISSING))
        val off = releaseTimeNs - expected
        if (smoothNs == 0L || abs(off) >= JUMP * periodNs) {
            // Starting, or after a jump: from this frame's own time (a refresh already a frame's isn't taken again).
            smoothNs = releaseTimeNs
            move = FramePacer.START
        } else {
            smoothNs = expected + off / SMOOTHING
            move = FramePacer.NEXT
        }
        val target = refresh + Math.floorDiv(smoothNs - refresh + periodNs / 2, periodNs) * periodNs
        if (lastTargetNs != 0L && target <= lastTargetNs) {
            // The refresh of the frame before: it would only take that one's place (frames faster than refreshes).
            move = FramePacer.SAME
            return target - periodNs / 2
        }
        lastTargetNs = target
        // Half a refresh early: the TV shows it at that refresh, whichever way the timing wobbles.
        return target - periodNs / 2
    }

    companion object {
        /** [FramePacer]'s slack for a channel: how far the frames' average strays, in refreshes, before they're moved. */
        const val SLACK = 0.8
        /** [FramePacer]'s follow for a channel: a single frame this far off, in refreshes, is followed at once. */
        const val FOLLOW = 1.4
        /** Each frame's own time counts for 1/SMOOTHING of where the frames are. */
        const val SMOOTHING = 16
        /** A frame this many refreshes from where the frames have been starts afresh: more than Media3's wobble. */
        const val JUMP = 1.5
    }
}
