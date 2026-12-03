package app.fireplayer.playback

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.MessageQueue
import android.os.SystemClock
import android.util.Log
import app.fireplayer.player.FilmMemory
import app.fireplayer.player.FilmRoom
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.Perf
import kotlin.math.max
import kotlin.math.min

/**
 * When nothing plays, and nothing is about to: the one place that says so ([SpareRoom]), and its rules ([SpareRules],
 * pure). FirePlayer's memory is the film's and Live TV's first; only while neither plays, nor starts, nor Multiview
 * shows, nor the Live TV tab is in front, and the TV has room to spare, do the extras that make browsing quicker hold
 * memory (pictures kept and decoded ahead, the next tabs' pages made, a title's details and pictures fetched on a
 * rest, the title page's glass baked). The moment anything is to play they let go of all of it, synchronously, before
 * the film or channel is even asked for: what's left is what FirePlayer held before there were any.
 */
object SpareRules {
    /** Nothing playing this long (and room to spare) before the extras start. */
    const val SETTLE_MS = 3_000L
    /** Memory and sound read again this often while spare, or while waiting for room. */
    const val RECHECK_MS = 10_000L
    /** After Fire OS says memory is getting short, no spare time for this long. */
    const val TIGHT_MS = 120_000L
    /** A film asked for counts as starting this long at most (a start that never came ends by itself). */
    const val FILM_START_MAX_MS = 10_000L
    /** Work done in quiet moments waits this long after the last key press. */
    const val QUIET_MS = 2_000L
    /** Free memory over Fire OS's low mark needed for spare time. */
    const val MIN_ROOM = 128L shl 20
    /** The pictures' memory cache as it always was, and the most it grows to while spare. */
    const val BASE_IMAGES = 12 shl 20
    const val MAX_IMAGES = 40 shl 20

    enum class State { BUSY, SETTLING, SPARE }

    /** What the app is doing now ([busyReason]). Times are uptime ms. */
    data class Inputs(
        /** Home's screens started (shown or about to be). */
        val shellScreens: Int,
        /** The film player's screens started. */
        val filmScreens: Int,
        /** When a film was last asked for (0: none waiting to start). */
        val filmAskedAt: Long,
        /** A Live TV channel plays or is opening: full screen, the Home picture, radio and sound-only included. */
        val live: Boolean,
        val multiview: Boolean,
        /** The Live TV tab is in front. */
        val liveTab: Boolean,
        /** Fire OS said memory is short: busy until then. */
        val tightUntil: Long,
        /** The bench build's "nospare" flag: never spare. */
        val benchOff: Boolean = false,
    )

    /** Why there is no spare time now (the first reason that holds, in this order); null: there may be. */
    fun busyReason(i: Inputs, now: Long): String? = when {
        i.benchOff -> "bench"
        i.filmScreens > 0 -> "film"
        i.filmAskedAt > 0 && now - i.filmAskedAt < FILM_START_MAX_MS -> "film starting"
        i.live -> "live"
        i.multiview -> "multiview"
        i.liveTab -> "live tab"
        i.shellScreens <= 0 -> "away"
        now < i.tightUntil -> "low memory"
        else -> null
    }

    /** Room to spare: Fire OS doesn't call memory low, and at least [MIN_ROOM] is free over the mark where it would. */
    fun roomFor(availMem: Long, threshold: Long, low: Boolean): Boolean = !low && availMem - threshold >= MIN_ROOM

    /** The pictures' cache while spare: [BASE_IMAGES] and a quarter of the room over [MIN_ROOM], up to [MAX_IMAGES]. */
    fun imageBudget(availMem: Long, threshold: Long): Int {
        val extra = (availMem - threshold - MIN_ROOM) / 4
        return if (extra <= 0) BASE_IMAGES else min(MAX_IMAGES.toLong(), BASE_IMAGES + extra).toInt()
    }

    /**
     * The state after a probe at [now]: [reason] from [busyReason]; [settleSince] when it last left BUSY; [room]
     * whether there's room ([roomFor] and no other app's sound), null when memory and sound weren't read this time.
     */
    fun next(state: State, reason: String?, now: Long, settleSince: Long, room: Boolean?): State = when {
        reason != null -> State.BUSY
        state == State.BUSY -> State.SETTLING
        state == State.SETTLING -> if (room == true && now - settleSince >= SETTLE_MS) State.SPARE else State.SETTLING
        else -> if (room == false) State.SETTLING else State.SPARE
    }

    /** Going from [from] to [to] lets go of the extras. */
    fun releases(from: State, to: State): Boolean = from == State.SPARE && to != State.SPARE

    /** The log's words for what was let go of: "2 pages, 1 titles, 9 MiB pictures" (none: empty). */
    fun letGoOf(parts: List<Pair<Int, String>>, pictureBytes: Long): String {
        val words = ArrayList<String>()
        for ((n, what) in parts) if (n > 0) words += "$n $what"
        if (pictureBytes >= (1L shl 20)) words += "${pictureBytes shr 20} MiB pictures"
        return words.joinToString(", ")
    }
}

/**
 * Whether there is spare time now ([spare], [state]), from the edges the app reports: a film asked for, started and
 * stopped, a channel opened and its status, Multiview, the Live TV tab, Home's screen shown and stopped, and Fire OS
 * short of memory. A busy edge lets go of every [Extra] at once, on the spot ([busy]); nothing playing for
 * [SpareRules.SETTLE_MS], with room, starts them again. Main thread; [state] alone may be read on any thread.
 */
object SpareRoom {
    private const val TAG = "FirePlayer"

    /** Something kept or made only while spare. Main thread. */
    interface Extra {
        /** What [spareOff] counts, for the log: "pages", "titles", "glass". */
        val what: String
        /** Spare time began: it may start (in a quiet moment: [whenQuiet]). */
        fun spareOn()
        /** Spare time ended: everything it holds goes now, and what it started stops. How many things it let go of. */
        fun spareOff(): Int
    }

    @Volatile
    var state = SpareRules.State.BUSY
        private set

    /** A Live TV channel plays or is opening (set by PlayerHost). */
    var live: () -> Boolean = { false }
    /** The last key press, uptime ms (Home's dispatchKeyEvent): quiet work waits [SpareRules.QUIET_MS] after it. */
    var keyAt = 0L
    /** The film player's screens started now. */
    var filmScreens = 0
        private set

    private var app: Context? = null
    private var shellScreens = 0
    private var filmAskedAt = 0L
    private var multiviewOn = false
    private var liveTabOn = false
    private var tightUntil = 0L
    private var settleSince = 0L
    /** "memory" or "sound" said once while waiting for room. */
    private var waitingSaid: String? = null
    private val extras = ArrayList<Extra>()
    private val quiet = ArrayDeque<Runnable>()
    private var lastQuiet = 0L
    private var idleArmed = false
    private val main by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }

    private val settle = Runnable { onSettle() }
    private val recheck = Runnable { onRecheck() }
    private val probe = Runnable { check() }
    private val quietPoke = Runnable { armQuiet() }
    private val idler = MessageQueue.IdleHandler {
        idleArmed = false
        onIdle()
        false
    }

    /**
     * Spare now. On the main thread it asks again, so an edge missed can't keep extras going: a reason found makes
     * it busy at once (and false). Other threads see [state].
     */
    val spare: Boolean
        get() {
            if (state != SpareRules.State.SPARE) return false
            if (Looper.myLooper() !== Looper.getMainLooper()) return true
            val why = SpareRules.busyReason(inputs(), now()) ?: return true
            toBusy(why)
            return false
        }

    /** Once per process (later calls do nothing): memory warnings come here too. */
    fun init(context: Context) {
        if (app != null) return
        val a = context.applicationContext
        app = a
        a.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) = trimmed(level)
            override fun onConfigurationChanged(newConfig: Configuration) {}
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = trimmed(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        })
    }

    fun add(e: Extra) {
        if (e !in extras) extras += e
        if (state == SpareRules.State.SPARE) e.spareOn()
    }

    fun remove(e: Extra) {
        extras.remove(e)
    }

    /** Home's screen started (true) or stopped (false). */
    fun shellShown(on: Boolean) {
        shellScreens = if (on) shellScreens + 1 else (shellScreens - 1).coerceAtLeast(0)
        if (on) filmAskedAt = 0L
        check()
    }

    /** A film is asked for (before anything else is done for it): busy at once. */
    fun filmAsked() {
        filmAskedAt = now()
        busy("film starting")
        // A start that never came ends by itself.
        main.postAtTime(probe, filmAskedAt + SpareRules.FILM_START_MAX_MS + 1)
    }

    /** The film player's screen started (from wherever it was asked for). */
    fun filmStarted() {
        filmScreens++
        filmAskedAt = 0L
        check()
    }

    /** The film player's screen stopped. */
    fun filmStopped() {
        filmScreens = (filmScreens - 1).coerceAtLeast(0)
        check()
    }

    fun multiview(on: Boolean) {
        multiviewOn = on
        check()
    }

    fun liveTab(on: Boolean) {
        liveTabOn = on
        check()
    }

    /** Fire OS asks for memory: busy, and for a while after a warning while in front ([SpareRules.TIGHT_MS]). */
    fun trimmed(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) return
        busy("low memory")
        @Suppress("DEPRECATION")
        val inFront = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        // The warnings sent while in front hold spare time off for a while; any other level only until the next probe.
        if (inFront) tightUntil = max(tightUntil, now() + SpareRules.TIGHT_MS)
        main.postAtTime(probe, if (inFront) tightUntil + 1 else now() + 1)
    }

    /** A busy edge (a channel opening, the pages released): the extras let go of everything now. */
    fun busy(why: String) {
        if (state != SpareRules.State.BUSY) toBusy(why)
    }

    /** Something the rules read may have changed: busy at once if a reason holds; otherwise settling from busy. */
    fun check() {
        val now = now()
        val why = SpareRules.busyReason(inputs(), now)
        if (why != null) {
            if (state != SpareRules.State.BUSY) toBusy(why)
            return
        }
        if (state == SpareRules.State.BUSY) {
            state = SpareRules.State.SETTLING
            settleSince = now
            waitingSaid = null
            main.removeCallbacks(settle)
            main.postAtTime(settle, now + SpareRules.SETTLE_MS)
        }
    }

    /**
     * [task] once, in a quiet moment while spare: the main thread idle, [SpareRules.QUIET_MS] after the last key and
     * a second after the last such task. Forgotten at a busy edge (the extras ask again when spare comes back).
     */
    fun whenQuiet(task: Runnable) {
        if (state != SpareRules.State.SPARE) return
        if (task !in quiet) quiet.addLast(task)
        armQuiet()
    }

    private fun inputs() = SpareRules.Inputs(
        shellScreens = shellScreens,
        filmScreens = filmScreens,
        filmAskedAt = filmAskedAt,
        live = live(),
        multiview = multiviewOn,
        liveTab = liveTabOn,
        tightUntil = tightUntil,
        benchOff = Perf.noSpare,
    )

    private fun now() = SystemClock.uptimeMillis()

    /** Room to spare: memory over Fire OS's low mark and no other app's sound; null with room, else why not. */
    private fun noRoom(): String? {
        val a = app ?: return "memory"
        val m = FilmMemory.now(a)
        if (!SpareRules.roomFor(m.freeBytes, m.lowMarkBytes, m.low)) return "memory"
        val audio = a.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audio?.isMusicActive == true) return "sound"
        return null
    }

    private fun onSettle() {
        val now = now()
        val why = SpareRules.busyReason(inputs(), now)
        if (why != null) {
            toBusy(why)
            return
        }
        val lack = noRoom()
        val to = SpareRules.next(state, null, now, settleSince, lack == null)
        if (to == SpareRules.State.SPARE) {
            toSpare()
            main.postAtTime(recheck, now + SpareRules.RECHECK_MS)
        } else {
            if (lack != null && waitingSaid != lack) {
                waitingSaid = lack
                Log.i(TAG, "Spare room: waiting ($lack)")
            }
            main.postAtTime(settle, now + if (lack != null) SpareRules.RECHECK_MS else settleSince + SpareRules.SETTLE_MS - now)
        }
    }

    private fun onRecheck() {
        if (state != SpareRules.State.SPARE) return
        val now = now()
        val why = SpareRules.busyReason(inputs(), now)
        if (why != null) {
            toBusy(why)
            return
        }
        val lack = noRoom()
        if (lack != null) {
            toBusy(lack)
            state = SpareRules.State.SETTLING
            settleSince = now
            waitingSaid = null
            main.postAtTime(settle, now + SpareRules.RECHECK_MS)
            return
        }
        // Less memory free than when it began: the pictures' cache shrinks with it (it grows only in the next spare time).
        val budget = imageBudget()
        if (budget < ImageLoader.budgetBytes()) ImageLoader.budget(budget)
        main.postAtTime(recheck, now + SpareRules.RECHECK_MS)
    }

    /** What the pictures' cache may hold while spare, from the memory free now. */
    private fun imageBudget(): Int {
        val a = app ?: return SpareRules.BASE_IMAGES
        val m = FilmMemory.now(a)
        return SpareRules.imageBudget(m.freeBytes, m.lowMarkBytes)
    }

    private fun toSpare() = Perf.trace("spare on") {
        state = SpareRules.State.SPARE
        waitingSaid = null
        val budget = imageBudget()
        ImageLoader.budget(budget)
        for (e in extras.toList()) e.spareOn()
        Log.i(TAG, "Spare room: on, pictures up to ${budget shr 20} MiB")
    }

    private fun toBusy(why: String) = Perf.trace("spare release") {
        val was = state
        state = SpareRules.State.BUSY
        main.removeCallbacks(settle)
        main.removeCallbacks(recheck)
        main.removeCallbacks(quietPoke)
        quiet.clear()
        if (!SpareRules.releases(was, SpareRules.State.BUSY)) return@trace
        val before = ImageLoader.usedBytes()
        // In this order: the extras stop and let go (newest first), then the pictures held only for spare time go and
        // the cache is back to its usual size, so what's left is what it would hold had there been no spare time.
        val parts = ArrayList<Pair<Int, String>>(extras.size)
        for (e in extras.asReversed().toList()) parts += e.spareOff() to e.what
        ImageLoader.cancelSpare()
        ImageLoader.dropSpareKept()
        ImageLoader.budget(SpareRules.BASE_IMAGES)
        val pictures = (before - ImageLoader.usedBytes()).toLong().coerceAtLeast(0L)
        // Given back to the TV now (a film's buffer is sized by the memory free as its player is made).
        if (pictures > 0L || parts.any { it.first > 0 }) app?.let { FilmRoom.made(it, forFilm = why == "film" || why == "film starting") }
        val what = SpareRules.letGoOf(parts, pictures)
        Log.i(TAG, "Spare room: off ($why)" + if (what.isEmpty()) "" else "; let go of $what")
    }

    private fun armQuiet() {
        if (idleArmed || quiet.isEmpty() || state != SpareRules.State.SPARE) return
        idleArmed = true
        Looper.myQueue().addIdleHandler(idler)
    }

    private fun onIdle() {
        if (quiet.isEmpty() || !spare) return
        val now = now()
        val wait = max(keyAt + SpareRules.QUIET_MS, lastQuiet + QUIET_GAP_MS) - now
        if (wait > 0) {
            main.removeCallbacks(quietPoke)
            main.postAtTime(quietPoke, now + wait)
            return
        }
        val task = quiet.removeFirst()
        lastQuiet = now
        task.run()
        if (quiet.isNotEmpty()) {
            main.removeCallbacks(quietPoke)
            main.postAtTime(quietPoke, now + QUIET_GAP_MS)
        }
    }

    /** Quiet tasks run at least this far apart, so none of them makes a frame late after another. */
    private const val QUIET_GAP_MS = 1_000L
}
