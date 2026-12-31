package app.fireplayer.player

import android.app.Activity
import android.app.Application
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilitiesReceiver
import java.util.concurrent.Executor

/**
 * The app's one watch on this Stick's TV ([of]): its display through one DisplayManager listener (HDR turned on or off
 * at the TV, another TV, a new mode list; a refresh-rate switch for a film too), its sound route through Media3's
 * AudioCapabilitiesReceiver, the one the film's own sound already goes by (HDMI sound coming and going, a receiver,
 * Fire TV's surround setting), and the app coming back to the front. Display changes reach [Hdr10PlusGate] at once, so
 * its mask follows from the next frame; all of them reach Settings › This TV's reader
 * ([app.fireplayer.vod.sources.ThisTvReader]), which reads the TV once a burst has settled. Nothing is polled: only
 * what Fire OS says is answered. Main thread.
 */
class TvWatch private constructor(private val app: Context) {

    /** Who follows the TV. Each is told on the main thread. */
    interface Follower {
        /** The default display changed (main thread). */
        fun displayChanged() {}

        /** The sound the TV route takes changed, by Media3's reading. */
        fun soundChanged() {}

        /** The app came back to the front (its first screen started again). */
        fun cameToFront() {}
    }

    private val handler = Handler(Looper.getMainLooper())
    private val followers = ArrayList<Follower>()
    private val fronts = Fronts()
    private var soundWatched = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            for (f in followers.toTypedArray()) f.displayChanged()
        }

        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    init {
        (app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.registerDisplayListener(displayListener, handler)
        (app as? Application)?.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (fronts.started(System.identityHashCode(activity))) for (f in followers.toTypedArray()) f.cameToFront()
            }

            override fun onActivityStopped(activity: Activity) {
                fronts.stopped(System.identityHashCode(activity))
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /** Main thread. */
    fun follow(f: Follower) {
        if (f !in followers) followers += f
    }

    /** Main thread. */
    fun unfollow(f: Follower) {
        followers -= f
    }

    /**
     * Follows the sound route from now on. Media3 reads the sound once as it starts watching (several calls into Fire
     * OS), so that's done on [background], never on the main thread; what changes after is told on the main thread.
     */
    @OptIn(UnstableApi::class)
    fun watchSound(background: Executor) {
        if (soundWatched) return
        soundWatched = true
        background.execute {
            // Made here, a thread without a looper of its own: Media3 then tells of changes on the main thread.
            val receiver = AudioCapabilitiesReceiver(app, {
                for (f in followers.toTypedArray()) f.soundChanged()
            }, AudioAttributes.DEFAULT, null)
            runCatching { receiver.register() }
        }
    }

    companion object {
        @Volatile private var one: TvWatch? = null

        /** The app's watch, made (and its display listener registered) the first time it's asked for. */
        fun of(context: Context): TvWatch = one ?: synchronized(this) {
            one ?: TvWatch(context.applicationContext ?: context).also { one = it }
        }

        /** The default display, or null. */
        fun display(context: Context): Display? =
            (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)

        /**
         * Whether Fire OS has an HDMI sound output just now: none while the TV is off, asleep, unplugged or changing its
         * refresh rate, when what's read of its sound says nothing of the TV. True where it can't be told (before
         * Android 6).
         */
        fun soundThere(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return true
            val outputs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return true
            return outputs.any { it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == HDMI_EARC }
        }

        /** AudioDeviceInfo.TYPE_HDMI_EARC (Android 12), by number. */
        private const val HDMI_EARC = 29

        /**
         * The HDR types the TV reports now (Display.HdrCapabilities; Android 7 and later), or null when they can't be
         * read: what [Hdr10PlusGate] masks by and Settings › This TV shows.
         */
        fun hdrTypes(display: Display?): IntArray? {
            if (display == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
            return try {
                @Suppress("DEPRECATION")
                display.hdrCapabilities?.supportedHdrTypes
            } catch (e: RuntimeException) {
                null
            }
        }
    }
}

/**
 * The app's screens started now ([TvWatch]), to tell the app coming back to the front from one screen opening over
 * another. The watch is made on the first use, often from a screen already started, so a start counts as coming back
 * only once the app has been seen to leave the front (no screen of its own started): never a screen change, and never
 * the first screen.
 */
internal class Fronts {
    private val shown = HashSet<Int>(4)
    private var seenLeaving = false

    /** A screen started: true if the app came back to the front with it. */
    fun started(screen: Int): Boolean {
        val back = seenLeaving && shown.isEmpty()
        shown += screen
        return back
    }

    fun stopped(screen: Int) {
        shown -= screen
        if (shown.isEmpty()) seenLeaving = true
    }
}
