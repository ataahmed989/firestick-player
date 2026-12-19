package app.fireplayer.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import androidx.annotation.RequiresApi

/** One display change. Android also announces already-connected devices at registration. */
internal class HdmiReturn {
    private var lost = false
    private var backAt: Long? = null

    fun removed() {
        lost = true
        backAt = null
    }

    fun added(now: Long) {
        if (lost && backAt == null) backAt = now
    }

    fun waitMs(shown: Long, now: Long, fallbackMs: Long): Long {
        val deadline = shown + fallbackMs
        val until = if (!lost) deadline else {
            // Give a late reconnect up to one extra second. Bound even a flapping route.
            val cap = deadline + 1000
            minOf(cap, backAt?.plus(250) ?: cap)
        }
        return (until - now).coerceAtLeast(0)
    }
}

/** Main thread, only during a real mode switch. Use the existing timed fallback on unsupported devices. */
internal class HdmiWatch(private val context: Context, private val handler: Handler) {
    private var route = HdmiReturn()
    private var unregister: (() -> Unit)? = null

    fun begin() {
        stop()
        route = HdmiReturn()
        if (Build.VERSION.SDK_INT >= 23) listen(route)
    }

    fun stop() {
        unregister?.invoke()
        unregister = null
    }

    fun waitMs(shown: Long, now: Long, fallbackMs: Long) = route.waitMs(shown, now, fallbackMs)

    @RequiresApi(23)
    private fun listen(session: HdmiReturn) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val callback = object : AudioDeviceCallback() {
            private fun hdmi(d: AudioDeviceInfo) = d.isSink &&
                (d.type == AudioDeviceInfo.TYPE_HDMI || d.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                    d.type == 29) // HDMI eARC

            override fun onAudioDevicesRemoved(devices: Array<out AudioDeviceInfo>) {
                if (devices.any(::hdmi)) session.removed()
            }

            override fun onAudioDevicesAdded(devices: Array<out AudioDeviceInfo>) {
                if (devices.any(::hdmi)) session.added(SystemClock.elapsedRealtime())
            }
        }
        try {
            audio.registerAudioDeviceCallback(callback, handler)
            unregister = { audio.unregisterAudioDeviceCallback(callback) }
        } catch (_: SecurityException) {
            // No route observation available.
        }
    }
}
