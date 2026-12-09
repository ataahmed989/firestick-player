package app.fireplayer.player

import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer

/**
 * The live player's video renderer: Media3's, with each frame sent for its own refresh of the TV ([LivePacer]), the
 * refreshes timed from when frames reached the screen. [vsync] (made with paceAlways) turns Media3's own lining up off
 * once it has the TV's refresh, which on a TV left at the screen's rate lost 28% of a 29.97 fps channel's frames.
 * Nothing of a film's renderer ([PacedVideoRenderer]) beside that: no HDR10+ or Dolby Vision handling, no counts. Only
 * the main live player's: Multiview's pictures keep Media3's.
 *
 * A frame the pacer puts on the refresh of the frame before isn't sent (the screen would only show it in its place),
 * unless no frame has been sent since Media3 began waiting for one: until one is shown Media3 isn't ready.
 */
@OptIn(UnstableApi::class)
class LivePacedRenderer(builder: Builder, private val vsync: VsyncFix) : MediaCodecVideoRenderer(builder) {

    // On the playback thread.
    private val pacer = LivePacer()
    private val gaps = FrameGaps()
    private var firstSent = false

    private val rendered = MediaCodecAdapter.OnFrameRenderedListener { _, _, nanoTime ->
        val periodNs = vsync.tvPeriodNs
        if (pacer.rendered(nanoTime, vsync.unaligned, periodNs, vsync.modes)) {
            Log.i(TAG, "Live: frames reached the screen between the TV's refreshes as measured (every ${periodNs / 1000} us): " +
                "Media3 times them until it's measured again")
            vsync.screenDisagrees()
        }
    }

    override fun onCodecInitialized(
        name: String,
        configuration: MediaCodecAdapter.Configuration,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        super.onCodecInitialized(name, configuration, initializedTimestampMs, initializationDurationMs)
        pacer.reset()
        gaps.reset()
        firstSent = false
        // Tunnelled playback has Media3's own listener, and its own timing.
        if (getConfiguration().tunneling) return
        val looper = Looper.myLooper() ?: return
        try {
            codec?.setOnFrameRenderedListener(rendered, Handler(looper))
        } catch (e: RuntimeException) {
            // A decoder that doesn't say when frames are shown: frames go out on Media3's times.
        }
    }

    /** Each output format the decoder reports (some report one a frame for a while): a single compare. */
    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
        super.onOutputFormatChanged(format, mediaFormat)
        gaps.stated(if (format.frameRate > 0f) (1_000_000.0 / format.frameRate).toLong() else 0L)
    }

    override fun onEnabled(joining: Boolean, mayRenderStartOfStream: Boolean) {
        super.onEnabled(joining, mayRenderStartOfStream)
        firstSent = false
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean) {
        super.onPositionReset(positionUs, joining)
        gaps.reset()
        firstSent = false
    }

    override fun onProcessedStreamChange() {
        super.onProcessedStreamChange()
        firstSent = false
    }

    override fun handleMessage(messageType: Int, message: Any?) {
        super.handleMessage(messageType, message)
        if (messageType == Renderer.MSG_SET_VIDEO_OUTPUT) firstSent = false
    }

    override fun renderOutputBufferV21(codec: MediaCodecAdapter, index: Int, presentationTimeUs: Long, releaseTimeNs: Long) {
        val decoded = decoderCounters
        gaps.frame(presentationTimeUs, decoded.droppedBufferCount, decoded.skippedOutputBufferCount)
        val at = pacer.paced(releaseTimeNs, vsync.unaligned, vsync.tvPeriodNs, vsync.modes, gaps.frameUs * 1000, gaps.between)
        if (pacer.move == FramePacer.SAME && firstSent) {
            skipOutputBuffer(codec, index, presentationTimeUs)
            gaps.skippedHere()
            return
        }
        firstSent = true
        super.renderOutputBufferV21(codec, index, presentationTimeUs, at)
    }

    private companion object {
        const val TAG = "FirePlayerLive"
    }
}
