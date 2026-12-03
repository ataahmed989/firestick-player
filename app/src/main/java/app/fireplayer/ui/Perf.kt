package app.fireplayer.ui

import android.os.Build
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import android.view.Choreographer
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import app.fireplayer.BuildConfig

/**
 * Marks for measuring smoothness on a TV, made in the bench build only (`-Pbench=true`: the test app, not debuggable
 * and profileable from the shell, [BuildConfig.BENCH]). Trace sections a Perfetto capture shows on the app's threads
 * (Android passes an app's sections on only when it's debuggable or profileable), and a few timing lines under [TAG]:
 * how long from the OK press to a page drawn ([untilDrawn], [mark]), and how a motion's frames came ([Frames]). In
 * every other build BENCH is a constant false: each call does nothing, so the releases behave exactly as before. Main
 * thread, except [trace] (any thread).
 */
object Perf {
    const val TAG = "FirePlayerPerf"
    /** What [untilDrawn] and [mark] time: a title page opening, a tab's page coming up. */
    const val TITLE_PAGE = "title page"
    const val TAB_PAGE = "tab page"

    /** A frame this much after the one before it came late (a vsync missed, at 50 or 60 Hz). */
    private const val LATE_NANOS = 25_000_000L
    /** An OK press longer ago than this didn't ask for what is timed now. */
    private const val PRESS_MS = 2_000L

    /** When OK (or Enter) was last released, uptime ms; 0 once something has been timed from it. */
    private var releasedAt = 0L
    /** When each thing timed ([untilDrawn]) started, and its steps already logged ([mark]). */
    private val started = HashMap<String, Long>()
    private val marked = HashSet<String>()
    private var cookie = 0

    /** [block] as a trace section called [name] (shown by Perfetto in the bench build). */
    inline fun <T> trace(name: String, block: () -> T): T {
        if (!BuildConfig.BENCH) return block()
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }

    /** A line under [TAG] (bench build only; made only there): counts and words, never addresses, titles or ids. */
    inline fun log(line: () -> String) {
        if (!BuildConfig.BENCH) return
        Log.i(TAG, line())
    }

    // ---- Isolation flags (bench build only) ----------------------------------------------------------------------
    // Each leaves out one thing, to measure what it costs: `adb shell settings put global fireplayer_perf noshade,nowall`
    // (a comma list; `settings delete global fireplayer_perf` for none). Read as the shell starts ([readFlags]); every
    // other build never reads them, and each is a constant false there.

    private var flags: Set<String> = emptySet()

    /** The banner's shade ([app.fireplayer.vod.ui.VodHeader]) isn't drawn. */
    val noShade: Boolean get() = BuildConfig.BENCH && "noshade" in flags
    /** The banner's facts and story text have no shadow. */
    val noShadow: Boolean get() = BuildConfig.BENCH && "noshadow" in flags
    /** The banner's picture going out isn't drawn under the one coming in while they cross. */
    val noBannerOld: Boolean get() = BuildConfig.BENCH && "nobannerold" in flags
    /** The wallpaper draws nothing. */
    val noWall: Boolean get() = BuildConfig.BENCH && "nowall" in flags
    /** A card's picture shows at once, with no fade. */
    val noCardFade: Boolean get() = BuildConfig.BENCH && "nocardfade" in flags
    /** No spare time ([app.fireplayer.playback.SpareRoom] stays busy, "bench"). */
    val noSpare: Boolean get() = BuildConfig.BENCH && "nospare" in flags

    /** Reads the flags (Settings.Global "fireplayer_perf"); true when they changed. Main thread. */
    fun readFlags(context: android.content.Context): Boolean {
        if (!BuildConfig.BENCH) return false
        val raw = runCatching { android.provider.Settings.Global.getString(context.contentResolver, "fireplayer_perf") }.getOrNull()
        val now = raw.orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (now == flags) return false
        flags = now
        Log.i(TAG, "flags: " + if (now.isEmpty()) "none" else now.sorted().joinToString(","))
        return true
    }

    /** Every key the screen gets, first: OK's release is what a page opened next is timed from. */
    fun key(event: KeyEvent) {
        if (!BuildConfig.BENCH || event.action != KeyEvent.ACTION_UP) return
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> releasedAt = event.eventTime
        }
    }

    /**
     * [what] (a title page, a tab's page) was just put up in [view]: logs how long from the OK that asked for it (or
     * from now, with no OK just before) to the first frame drawn with it, and to the frame after that one (about when
     * the TV shows it). Perfetto shows the same span as an async section called [what].
     */
    fun untilDrawn(what: String, view: View) {
        if (!BuildConfig.BENCH) return
        val now = SystemClock.uptimeMillis()
        val fromKey = releasedAt > 0L && now - releasedAt in 0..PRESS_MS
        val start = if (fromKey) releasedAt else now
        releasedAt = 0L
        started[what] = start
        marked.removeAll { it.startsWith("$what|") }
        val id = ++cookie
        if (Build.VERSION.SDK_INT >= 29) Trace.beginAsyncSection(what, id)
        view.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            private var done = false
            override fun onDraw() {
                if (done) return
                done = true
                val drawn = SystemClock.uptimeMillis()
                // Not from inside the draw (Android refuses that).
                view.post { runCatching { view.viewTreeObserver.removeOnDrawListener(this) } }
                Choreographer.getInstance().postFrameCallback {
                    val next = SystemClock.uptimeMillis()
                    if (Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection(what, id)
                    val from = if (fromKey) "the OK press" else "the call"
                    Log.i(TAG, "$what: drawn +${drawn - start} ms, next frame +${next - start} ms (from $from)")
                }
            }
        })
    }

    /** A later step of [what] ([untilDrawn]) done, its details shown say: logged once each time it's put up. */
    fun mark(what: String, step: String) {
        if (!BuildConfig.BENCH) return
        val start = started[what] ?: return
        if (!marked.add("$what|$step")) return
        Log.i(TAG, "$what: $step +${SystemClock.uptimeMillis() - start} ms")
    }

    /**
     * A motion's frames ([frame] with each frame's time, [end] once it rests), logged as one line: how many frames,
     * how many came late and the longest gap. [name] can change between motions (the rail's opening, its closing).
     */
    class Frames(var name: String) {
        private var first = 0L
        private var last = 0L
        private var count = 0
        private var late = 0
        private var longest = 0L

        fun frame(nanos: Long) {
            if (!BuildConfig.BENCH) return
            if (count == 0) {
                first = nanos
            } else {
                val gap = nanos - last
                if (gap > LATE_NANOS) late++
                if (gap > longest) longest = gap
            }
            last = nanos
            count++
        }

        fun end() {
            if (!BuildConfig.BENCH || count == 0) return
            Log.i(TAG, "$name: $count frames in ${(last - first) / 1_000_000} ms, $late late (longest ${longest / 1_000_000} ms)")
            count = 0
            late = 0
            longest = 0L
        }
    }
}
