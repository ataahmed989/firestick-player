package app.fireplayer.player

import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/**
 * When the TV was last asked to change refresh rate (elapsedRealtime), set on the main thread, read on the playback
 * thread; and which sound it took when it was last looked at outside a switch ([took]).
 */
class DisplaySwitch(private val clock: () -> Long = { SystemClock.elapsedRealtime() }) {
    @Volatile var atMs = 0L

    /** Whether the TV takes a sound as it is, by the last look at it ([PlayerFactory.lookAtSound]); null before one. */
    @Volatile var took: ((Format) -> Boolean)? = null

    fun now(): Long = clock()

    fun recent(windowMs: Long): Boolean = atMs > 0 && now() - atMs < windowMs

    /** Whether a look at the TV's sound says something now: not while it may be away for a switch (the last one stays). */
    fun mayLook(): Boolean = !recent(SwitchTolerantAudioSink.WINDOW_MS)
}

/**
 * Surround sound passed through to the TV (Dolby, DTS), waiting out a refresh-rate switch instead of failing.
 *
 * While the TV switches refresh rate, its sound output is gone for a second or two (Fire OS reports HDMI audio
 * disconnected, then connected again). A film starting then couldn't set up passthrough, failed, and was started over a
 * few seconds later, downloading again: some 3 to 5 seconds before the picture came, on every film that switches the
 * TV (measured on a Fire TV Stick 4K Plus). Here the setting up is tried again as sound comes in, every so often, until
 * the TV's sound is back; the film waits on its first picture meanwhile. Outside a switch, or if the sound isn't back
 * after [WINDOW_MS], it fails as before.
 *
 * A film's sound can be chosen in that same gap: the TV is asked for the rate of a film played before as the film opens,
 * and the first film after the app's start takes a second longer to read. The TV then seems to take no surround sound,
 * so TrueHD was passed over for the film's E-AC-3, to its end (measured on a Fire TV Stick 4K Max). What the TV took
 * just before the switch counts there ([DisplaySwitch.took]).
 */
@OptIn(UnstableApi::class)
class SwitchTolerantAudioSink(sink: AudioSink, private val displaySwitch: DisplaySwitch) : ForwardingAudioSink(sink) {

    private class Pending(val format: Format, val bufferSize: Int, val channels: IntArray?, val error: AudioSink.ConfigurationException)

    // On the playback thread.
    private var pending: Pending? = null
    private var triedAtMs = 0L
    private var told = false

    override fun supportsFormat(format: Format): Boolean = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        val now = super.getFormatSupport(format)
        if (now != AudioSink.SINK_FORMAT_UNSUPPORTED || displaySwitch.mayLook()) return now
        if (displaySwitch.took?.invoke(format) != true) return now
        if (!told) Log.i("FirePlayer", "The TV's sound is away while it changes its rate: ${format.sampleMimeType} goes by what it took before")
        told = true
        return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        try {
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
            pending = null
        } catch (e: AudioSink.ConfigurationException) {
            if (!displaySwitch.recent(WINDOW_MS)) throw e
            pending = Pending(inputFormat, specifiedBufferSize, outputChannels, e)
            triedAtMs = displaySwitch.now()
        }
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val p = pending
        if (p != null) {
            val now = displaySwitch.now()
            if (now - triedAtMs < RETRY_MS) return false
            triedAtMs = now
            try {
                super.configure(p.format, p.bufferSize, p.channels)
                pending = null
            } catch (e: AudioSink.ConfigurationException) {
                if (displaySwitch.recent(WINDOW_MS)) return false
                pending = null
                // The same failure as before, now that the TV has had its time.
                throw AudioSink.InitializationException(
                    AudioTrack.STATE_UNINITIALIZED, p.format.sampleRate, 0, 0, 0, p.format, /* isRecoverable= */ false, e,
                )
            }
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun hasPendingData(): Boolean = pending == null && super.hasPendingData()

    override fun reset() {
        pending = null
        super.reset()
    }

    companion object {
        /** The TV's sound came back 1 to 2.1 s after a switch began (measured); room to spare. */
        const val WINDOW_MS = 6_000L
        private const val RETRY_MS = 100L
    }
}
