package app.fireplayer.playback

import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ExoTimeoutException

/** Hears Media3 say the release timed out (when it's still able to say so: see [letGo]). */
private class ReleaseWitness : Player.Listener {
    var timedOut = false
    override fun onPlayerError(error: PlaybackException) {
        if (DecoderHealth.timeoutOperation(error.cause) == ExoTimeoutException.TIMEOUT_OPERATION_RELEASE) timedOut = true
    }
}

/**
 * Every live player is let go of here (the one live player's and Multiview's pictures'): released, timed, and told to
 * [PlayerHost.health]. Its listener and surface were dealt with before. [serial] is its number from
 * [DecoderHealth.newPlayer]; [who] starts the log line ("Live: a" or "Multiview: a picture's").
 *
 * Media3 reports a release that timed out as an error to the player's listeners and then drops them at once, so when
 * this runs inside one of that player's own callbacks the report never arrives; a release that took the whole timeout
 * ([ExoPlayer.DEFAULT_RELEASE_TIMEOUT_MS], unchanged) counts the same. Either counts only while the player's own
 * thread is still alive (Media3 ends it once the release has really finished).
 *
 * True when that thread is still alive after a timed-out release: its decoder may still hold the surface it drew on,
 * so that surface must be made anew ([freshSurface]) before another player draws there.
 */
@OptIn(UnstableApi::class)
internal fun letGo(p: ExoPlayer, serial: Long, who: String): Boolean {
    val thread = p.playbackLooper.thread
    val witness = ReleaseWitness()
    p.addListener(witness)
    val t0 = SystemClock.elapsedRealtime()
    p.release()
    val now = SystemClock.elapsedRealtime()
    val took = now - t0
    val timedOut = witness.timedOut || took >= ExoPlayer.DEFAULT_RELEASE_TIMEOUT_MS
    val held = timedOut && thread.isAlive
    PlayerHost.health.retired(serial, timedOut, now, thread::isAlive) { thread.state.name }
    if (held) {
        val how = if (witness.timedOut) "Media3's release timed out" else "was slow"
        Log.i(TAG, "$who player took $took ms to let go ($how); new players wait for its thread")
    } else if (took >= SLOW_MS) {
        Log.i(TAG, "$who player took $took ms to let go")
    }
    return held
}

/**
 * [v]'s surface is made anew: a decoder still blocked in a let-go player's thread may hold the old one, and a new
 * decoder can't draw on a surface another still holds (it would fail to start). Hiding the view lets its surface go;
 * showing it again makes a new one at once. Nothing to do for a view not shown (its surface is made when it is).
 */
internal fun freshSurface(v: SurfaceView) {
    if (v.visibility != View.VISIBLE) return
    v.visibility = View.GONE
    v.visibility = View.VISIBLE
    Log.i(TAG, "Live: the picture's surface was made anew for the next player")
}

private const val TAG = "FirePlayerLive"
/** A release this slow is worth a log line, nothing more. */
private const val SLOW_MS = 250L
