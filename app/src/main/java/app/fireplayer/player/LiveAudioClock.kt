package app.fireplayer.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The live player's clock for a stream whose timestamps don't keep the pace of its sound.
 *
 * Media3 plays the sound as it comes and checks each piece's timestamp against the sound played so far: over 0.2 s
 * apart, it moves its clock to the timestamp at once. One provider's beIN stream carried timestamps running at 91.9% of
 * its sound's pace (44.1 kHz sums on 48 kHz sound, the picture's timestamps alike), so the clock went back 0.2 s every
 * 2.5 s: the sound played on and the picture stopped for 0.2 s each time.
 *
 * Here Media3's sink is handed the sound with times of the sound's own ([input]: never a gap, so it never moves its
 * clock), and its clock is turned back into the stream's time on the way out ([position]), along the pace the stream's
 * timestamps keep to the sound, learnt as it plays. On average the clock goes where it went before (Media3 followed the
 * timestamps too, in 0.2 s steps), so the picture keeps its place against the sound, without the jolts. A stream that
 * keeps time is left as it is, and a jump in its timestamps (over [MAX_OFF_US]) is followed at once, as Media3 does.
 */
internal class LiveAudioClock(private val say: (String) -> Unit) {

    // The sound's own time: where the next piece starts, counted in samples from baseUs so it adds up as Media3's does.
    private var nextUs = UNSET
    private var baseUs = 0L
    private var samples = 0L
    private var hz = 0

    // The stream time of sound time s, from segment i on: segP[i] + (s - segS[i]) * segRate[i]. Newest last.
    private val segS = LongArray(SEGMENTS)
    private val segP = LongArray(SEGMENTS)
    private val segRate = DoubleArray(SEGMENTS)
    private var segments = 0
    private var settleUs = UNSET

    // The pace: the stream's time against the sound's from (fromS, fromP), jumps taken out, 30 to 60 s back once known.
    // Read at the pieces the stream timed itself (not those timed by the length of the one before).
    private var fromS = 0L
    private var fromP = 0L
    private var midS = UNSET
    private var midP = 0L
    private var lastP = 0L
    private var lastUs = 0L
    private var lastGap = 0L
    private var lookUs = 0L
    private var pace = 1.0
    private var told = false
    private var resync = false

    /** The time to hand Media3's sink for a new piece of [frames] samples at [sampleRate] the stream timed [ptsUs]. */
    fun input(ptsUs: Long, frames: Long, sampleRate: Int): Long {
        if (nextUs == UNSET) start(ptsUs, sampleRate) else if (sampleRate != hz) {
            baseUs = nextUs
            samples = 0
            hz = sampleRate
        }
        val s = nextUs
        val timed = abs(ptsUs - lastP - lastUs) > 1 || s == baseUs && samples == 0L
        track(s, ptsUs, timed)
        if (settleUs != UNSET && s >= settleUs) {
            settleUs = UNSET
            add(s, streamTime(s), pace)
        }
        val expected = streamTime(s)
        val off = ptsUs - expected
        if (abs(off) > MAX_OFF_US || resync) {
            // A jump in the stream (or a break Media3 was told of): followed at once, as Media3 does.
            resync = false
            settleUs = UNSET
            add(s, ptsUs, pace)
        } else if (timed && s >= lookUs && (pace != 1.0 || abs(off) > LOOK_OFF_US)) {
            look(s, ptsUs, off)
        }
        lastP = ptsUs
        lastUs = frames * 1_000_000L / hz
        samples += frames
        nextUs = baseUs + samples * 1_000_000L / hz
        return s
    }

    /** The stream time of the sound Media3's sink is playing at [sinkUs] (its positions only go forward till [reset]). */
    fun position(sinkUs: Long): Long {
        if (segments == 0) return sinkUs
        var i = segments - 1
        while (i > 0 && sinkUs < segS[i]) i--
        if (i > 0) drop(i)
        return segP[0] + ((sinkUs - segS[0]) * segRate[0]).roundToLong()
    }

    /** A break in the stream: the next piece's timestamp is taken as it is (Media3's sink does the same). */
    fun resync() {
        resync = nextUs != UNSET
    }

    /** A new stream (or the same one again from elsewhere): nothing of this one is kept. */
    fun reset() {
        nextUs = UNSET
        segments = 0
        told = false
        resync = false
    }

    private fun start(ptsUs: Long, sampleRate: Int) {
        nextUs = ptsUs
        baseUs = ptsUs
        samples = 0
        hz = sampleRate
        segments = 0
        settleUs = UNSET
        pace = 1.0
        add(ptsUs, ptsUs, pace)
        fromS = ptsUs
        fromP = ptsUs
        midS = UNSET
        lastGap = 0
        lookUs = ptsUs + FIRST_LOOK_US
    }

    private fun track(s: Long, ptsUs: Long, timed: Boolean) {
        val gap = ptsUs - s
        val step = gap - lastGap
        lastGap = gap
        if (abs(step) > JUMP_US) {
            // A jump, not the pace: left out of it.
            fromP += step
            midP += step
        }
        if (!timed) return
        if (midS == UNSET) {
            if (s - fromS >= HORIZON_US) { midS = s; midP = ptsUs }
        } else if (s - midS >= HORIZON_US) {
            fromS = midS
            fromP = midP
            midS = s
            midP = ptsUs
        }
    }

    private fun look(s: Long, ptsUs: Long, off: Long) {
        lookUs = s + LOOK_US
        val k = (ptsUs - fromP).toDouble() / (s - fromS)
        val learnt = if (abs(k - 1) < MIN_SKEW || k < MIN_PACE || k > MAX_PACE) 1.0 else k
        if (learnt == 1.0 && pace == 1.0 && segRate[segments - 1] == 1.0) return
        pace = learnt
        // On at the stream's pace from here, a little faster or slower until what's left of the gap is closed.
        val nudge = (off.toDouble() / SETTLE_US).coerceIn(-MAX_NUDGE, MAX_NUDGE)
        add(s, ptsUs - off, learnt + nudge)
        settleUs = if (nudge == 0.0) UNSET else s + (off / nudge).toLong()
        if (learnt != 1.0 && !told) {
            told = true
            say(
                "Live clock: this stream's timestamps run at " + String.format(Locale.ROOT, "%.1f%%", learnt * 100) +
                    " of its sound's pace; the picture follows them smoothly",
            )
        }
    }

    private fun streamTime(s: Long): Long {
        val i = segments - 1
        return segP[i] + ((s - segS[i]) * segRate[i]).roundToLong()
    }

    private fun add(s: Long, p: Long, rate: Double) {
        if (segments == SEGMENTS) drop(1)
        segS[segments] = s
        segP[segments] = p
        segRate[segments] = rate
        segments++
    }

    private fun drop(n: Int) {
        System.arraycopy(segS, n, segS, 0, segments - n)
        System.arraycopy(segP, n, segP, 0, segments - n)
        System.arraycopy(segRate, n, segRate, 0, segments - n)
        segments -= n
    }

    private companion object {
        const val UNSET = Long.MIN_VALUE
        const val SEGMENTS = 4

        /** Media3's own leeway: a timestamp further than this from the clock is a jump, followed at once. */
        const val MAX_OFF_US = 200_000L

        /** A change this big from one piece of sound to the next is a jump in the stream, not its pace. */
        const val JUMP_US = 100_000L

        /** A stream that keeps time is looked at once its timestamps stray this far (more than jitter does). */
        const val LOOK_OFF_US = 60_000L

        /** The first look at a stream's pace, then a look every [LOOK_US] once it has one of its own. */
        const val FIRST_LOOK_US = 1_000_000L
        const val LOOK_US = 2_000_000L

        /** A gap between the clock and the timestamps is closed over this much sound (or longer, at [MAX_NUDGE]). */
        const val SETTLE_US = 2_000_000L

        /** The pace is read over the last 30 to 60 s, so it follows a stream whose pace changes. */
        const val HORIZON_US = 30_000_000L

        /** Within 0.2% the pace is the sound's: Media3 would move its clock for it once in 100 s at most. */
        const val MIN_SKEW = 0.002

        /** Paces no stream keeps: timestamps that far off are left to Media3. */
        const val MIN_PACE = 0.8
        const val MAX_PACE = 1.25

        /** How much faster or slower than the stream's pace the clock may go to close a gap: not to be seen at 5%. */
        const val MAX_NUDGE = 0.05
    }
}

/**
 * The live player's sound sink: Media3's own, with the clock of [LiveAudioClock] around it for decoded sound. Sound
 * handed on undecoded (passthrough) is left as it was.
 */
@OptIn(UnstableApi::class)
internal class LiveClockSink(sink: AudioSink, say: (String) -> Unit) : ForwardingAudioSink(sink) {

    private val clock = LiveAudioClock(say)
    private var frameBytes = 0
    private var sampleRate = 0

    // A piece Media3 hasn't taken all of yet: handed again with the same time.
    private var held: ByteBuffer? = null
    private var heldUs = 0L

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
        val bytes = if (inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW) {
            Util.getPcmFrameSize(inputFormat.pcmEncoding, inputFormat.channelCount)
        } else {
            0
        }
        if ((bytes > 0) != (frameBytes > 0)) start()
        frameBytes = bytes
        sampleRate = inputFormat.sampleRate
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (frameBytes <= 0 || sampleRate <= 0) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val us = if (buffer === held) heldUs else clock.input(presentationTimeUs, (buffer.remaining() / frameBytes).toLong(), sampleRate)
        val taken = super.handleBuffer(buffer, us, encodedAccessUnitCount)
        held = if (taken) null else buffer
        heldUs = us
        return taken
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val us = super.getCurrentPositionUs(sourceEnded)
        return if (us == AudioSink.CURRENT_POSITION_NOT_SET || frameBytes <= 0) us else clock.position(us)
    }

    override fun handleDiscontinuity() {
        super.handleDiscontinuity()
        clock.resync()
    }

    override fun flush() {
        super.flush()
        start()
    }

    override fun reset() {
        super.reset()
        start()
    }

    private fun start() {
        held = null
        clock.reset()
    }
}
