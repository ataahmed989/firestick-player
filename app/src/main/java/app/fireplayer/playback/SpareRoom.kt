package app.fireplayer.playback

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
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
 * rest, the title page's glass baked). The moment anything is to play they stop and let go of all of it: what costs
 * nothing to drop at once, before the film or channel is even asked for; the views of pages made ahead just after it
 * has been, before Android collects what went. What's left is what FirePlayer held before there were any.
 */
object SpareRules {
    /** Nothing playing this long (and room to spare) before the extras start. */
    const val SETTLE_MS = 3_000L
    /** Memory and sound read again this often while spare, or while waiting for memory (another app's sound has edges). */
    const val RECHECK_MS = 10_000L
    /** After Fire OS says memory is getting short, no spare time for this long. */
    const val TIGHT_MS = 120_000L
    /** A film asked for counts as starting this long at most (a start that never came ends by itself). */
    const val FILM_START_MAX_MS = 10_000L
    /** Work done in quiet moments waits this long after the last key press. */
    const val QUIET_MS = 2_000L
    /**
     * Spare work that may run soon after a move but never during one ([SpareRoom.whenStill]: the next pictures decoded
     * ahead, a title's backdrop decoded and sent to the graphics chip): this long after the last key press...
     */
    const val STILL_KEY_MS = 300L
    /** ... and once no frame has been drawn for this long (a row gliding, the page scrolling, the banner crossfading). */
    const val STILL_FRAME_MS = 100L
    /** A screen that keeps drawing (something moving at rest) holds such work off no longer than this, once it's due. */
    const val STILL_MAX_MS = 1_500L
    /** Such tasks run at least this far apart (about three frames), however they were asked for. */
    const val STILL_GAP_MS = 50L
    /** Free memory over Fire OS's low mark needed to stay spare. */
    const val MIN_ROOM = 128L shl 20
    /**
     * ... and to begin: this much more, so the extras' own memory (the pages made ahead, the pictures' cache grown by a
     * quarter of the room over [MIN_ROOM]) and the few MB free memory jitters by can't end the spare time they began.
     */
    const val START_ROOM = MIN_ROOM + (32L shl 20)
    /** Spare time ended for want of memory a second time within this long: it waits [TIGHT_MS] before trying again. */
    const val FLAP_MS = 5 * 60_000L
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

    /**
     * Room to spare: Fire OS doesn't call memory low, and at least [START_ROOM] is free over the mark where it would; once
     * spare ([staying]), [MIN_ROOM] is enough.
     */
    fun roomFor(availMem: Long, threshold: Long, low: Boolean, staying: Boolean = false): Boolean =
        !low && availMem - threshold >= if (staying) MIN_ROOM else START_ROOM

    /**
     * How long to wait before trying again after spare time ended for want of memory at [now], the time before at
     * [lastAt] (0: none): [RECHECK_MS], or [TIGHT_MS] when it's the second time within [FLAP_MS].
     */
    fun memoryWait(lastAt: Long, now: Long): Long = if (lastAt > 0L && now - lastAt in 0 until FLAP_MS) TIGHT_MS else RECHECK_MS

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

    /**
     * How long work for a still screen waits at [now], ms (0: now): until [STILL_KEY_MS] after the last key ([keyAt]),
     * then until no frame has been drawn for [STILL_FRAME_MS] ([drawnAt], the last), but no longer than [STILL_MAX_MS]
     * after it came due: asked for ([since]) and the key's wait over. A key held down a long while still has its row's
     * glide waited for once it's let go. Never sooner than [STILL_GAP_MS] after the last such task ran ([ranAt]; 0:
     * none). Times are uptime ms.
     */
    fun stillWait(now: Long, keyAt: Long, drawnAt: Long, since: Long, ranAt: Long = 0L): Long {
        val keyDone = keyAt + STILL_KEY_MS
        val afterFrame = drawnAt + STILL_FRAME_MS - now
        val wait = when {
            keyDone > now -> keyDone - now
            afterFrame <= 0 -> 0L
            else -> max(0L, min(afterFrame, max(since, keyDone) + STILL_MAX_MS - now))
        }
        return if (ranAt > 0L) max(wait, ranAt + STILL_GAP_MS - now) else wait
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
 * stopped, a channel opened and its status, Multiview, the Live TV tab, Home's screen shown and stopped, Fire OS
 * short of memory, and another app's sound starting or stopping. A busy edge lets go of every [Extra] at once, on the
 * spot ([busy]; the slow part just after: [Extra.afterOff]); nothing playing for [SpareRules.SETTLE_MS], with room,
 * starts them again. Main thread; [state] alone may be read on any thread.
 */
object SpareRoom {
    private const val TAG = "FirePlayer"

    /** Something kept or made only while spare. Main thread. */
    interface Extra {
        /** What [spareOff] counts, for the log: "pages", "titles", "glass". */
        val what: String
        /** Spare time began: it may start (in a quiet moment: [whenQuiet]). */
        fun spareOn()
        /**
         * Spare time ended: what it started stops and what it holds is let go of now, the quick part only (nothing the
         * film's or the channel's start would wait on). How many things it let go of.
         */
        fun spareOff(): Int

        /**
         * The rest of letting go, the part that takes a while (views taken out of the screen's tree): just after the
         * busy edge, once the film or channel has been asked for, and before Android collects what went. Main thread.
         */
        fun afterOff() {}
    }

    @Volatile
    var state = SpareRules.State.BUSY
        private set

    /** A Live TV channel plays or is opening (set by PlayerHost). */
    var live: () -> Boolean = { false }
    /** The last key press, uptime ms ([keyPressed]): quiet work waits [SpareRules.QUIET_MS] after it. */
    var keyAt = 0L
        private set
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
    /**
     * Waiting while another app's sound plays: no timer, the next sound change ([soundChanged]) or key ([keyPressed])
     * asks again.
     */
    private var waitingSound = false
    /** When memory and sound were last read ([noRoom]), and when spare time last ended for want of memory. */
    private var probedAt = 0L
    private var memoryOffAt = 0L
    /** [soundProbe] is posted. */
    private var soundPosted = false
    private val extras = ArrayList<Extra>()
    private val quiet = ArrayDeque<Runnable>()
    private var lastQuiet = 0L
    private var idleArmed = false
    /** Work waiting for a still screen ([whenStill]), since when, and when Home last drew a frame ([frameDrawn]). */
    private val still = ArrayDeque<Runnable>()
    private var stillSince = 0L
    private var drawnAt = 0L
    /** When the last of that work ran: the next waits [SpareRules.STILL_GAP_MS] after it, however it was asked for. */
    private var stillRanAt = 0L
    private val main by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }

    private val settle = Runnable { onSettle() }
    private val recheck = Runnable { onRecheck() }
    private val probe = Runnable { check() }
    private val soundProbe = Runnable { onSound() }
    private val quietPoke = Runnable { armQuiet() }
    private val stillPoke = Runnable { onStill() }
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

    /** Once per process (later calls do nothing): memory warnings come here too, and sound starting or stopping. */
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
        // Another app's sound starting or stopping is an edge too (Android 8 and later): nothing is polled for it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                (a.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.registerAudioPlaybackCallback(object : AudioManager.AudioPlaybackCallback() {
                    override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = soundChanged()
                }, main)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Spare room: sound changes not followed (${e.javaClass.simpleName})")
            }
        }
    }

    /** A key was pressed (Home's dispatchKeyEvent). Waiting while another app's sound played, sound is read again soon. */
    fun keyPressed() {
        val now = now()
        keyAt = now
        // Without sound changes heard (before Android 8, or a TV that doesn't send them), at most every RECHECK_MS.
        if (waitingSound && !soundPosted && state == SpareRules.State.SETTLING && now - probedAt >= SpareRules.RECHECK_MS) {
            soundPosted = true
            main.postAtTime(soundProbe, now + SOUND_WAIT_MS)
        }
    }

    /** Some app's sound started, stopped or changed (ours too): read again once it has settled, unless busy anyway. */
    private fun soundChanged() {
        if (state == SpareRules.State.BUSY) return
        soundPosted = true
        main.removeCallbacks(soundProbe)
        main.postAtTime(soundProbe, now() + SOUND_WAIT_MS)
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

    /**
     * [task] once, while spare, as soon as the screen is still: [SpareRules.STILL_KEY_MS] after the last key and no frame
     * drawn for [SpareRules.STILL_FRAME_MS] ([SpareRules.stillWait]). For spare work that should follow a move closely but
     * never land in one: decoding ahead (a picture thread's work beside the frames), a picture sent to the graphics chip.
     * One at a time, a little apart ([SpareRules.STILL_GAP_MS], kept in [onStill], so asking now never cuts it short).
     * Forgotten at a busy edge. Main thread.
     */
    fun whenStill(task: Runnable) {
        if (state != SpareRules.State.SPARE) return
        if (still.isEmpty()) stillSince = now()
        if (task !in still) still.addLast(task)
        main.removeCallbacks(stillPoke)
        main.post(stillPoke)
    }

    /**
     * Home drew a frame (its draw listener; every frame, so only the time is noted): work for a still screen waits for a
     * pause in them ([whenStill]). Main thread.
     */
    fun frameDrawn() {
        drawnAt = SystemClock.uptimeMillis()
    }

    private fun onStill() {
        if (still.isEmpty()) return
        if (!spare) {
            still.clear()
            return
        }
        val now = now()
        val wait = SpareRules.stillWait(now, keyAt, drawnAt, stillSince, stillRanAt)
        if (wait > 0) {
            main.removeCallbacks(stillPoke)
            main.postAtTime(stillPoke, now + wait)
            return
        }
        val task = still.removeFirst()
        Perf.trace("spare still") { task.run() }
        stillRanAt = now()
        if (still.isNotEmpty()) {
            stillSince = stillRanAt
            main.removeCallbacks(stillPoke)
            main.postAtTime(stillPoke, stillRanAt + SpareRules.STILL_GAP_MS)
        }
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

    /**
     * Room to spare: memory over Fire OS's low mark ([SpareRules.roomFor]: [staying] spare needs less than beginning)
     * and no other app's sound; null with room, else why not.
     */
    private fun noRoom(staying: Boolean): String? {
        val a = app ?: return "memory"
        probedAt = now()
        val m = FilmMemory.now(a)
        if (!SpareRules.roomFor(m.freeBytes, m.lowMarkBytes, m.low, staying)) return "memory"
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
        val lack = noRoom(staying = false)
        val to = SpareRules.next(state, null, now, settleSince, lack == null)
        waitingSound = false
        if (to == SpareRules.State.SPARE) {
            toSpare()
            main.postAtTime(recheck, now + SpareRules.RECHECK_MS)
        } else {
            if (lack != null && waitingSaid != lack) {
                waitingSaid = lack
                Log.i(TAG, "Spare room: waiting ($lack)")
            }
            // Another app's sound: its stopping is an edge ([soundChanged], [keyPressed]), nothing to poll. Memory has none.
            if (lack == "sound") waitingSound = true
            else main.postAtTime(settle, now + if (lack != null) SpareRules.RECHECK_MS else settleSince + SpareRules.SETTLE_MS - now)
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
        val lack = noRoom(staying = true)
        if (lack != null) {
            noLongerRoom(lack, now)
            return
        }
        // Less memory free than when it began: the pictures' cache shrinks with it (it grows only in the next spare time).
        val budget = imageBudget()
        if (budget < ImageLoader.budgetBytes()) ImageLoader.budget(budget)
        main.postAtTime(recheck, now + SpareRules.RECHECK_MS)
    }

    /** Sound started or stopped somewhere: spare time ends at once for another app's sound, or begins once it stopped. */
    private fun onSound() {
        soundPosted = false
        when (state) {
            SpareRules.State.SPARE -> {
                val now = now()
                if (SpareRules.busyReason(inputs(), now) != null) return
                noRoom(staying = true)?.let { noLongerRoom(it, now) }
            }
            // Waiting only for it: asked again now (the settling time is long over).
            SpareRules.State.SETTLING -> if (waitingSound) {
                waitingSound = false
                main.removeCallbacks(settle)
                onSettle()
            }
            SpareRules.State.BUSY -> Unit
        }
    }

    /**
     * Spare, but no longer room ([lack]): the extras let go, and it waits for room again; after memory ran short twice
     * within [SpareRules.FLAP_MS], a while longer ([SpareRules.memoryWait]).
     */
    private fun noLongerRoom(lack: String, now: Long) {
        toBusy(lack)
        state = SpareRules.State.SETTLING
        settleSince = now
        waitingSaid = lack
        if (lack == "sound") {
            waitingSound = true
            return
        }
        val wait = SpareRules.memoryWait(memoryOffAt, now)
        memoryOffAt = now
        main.postAtTime(settle, now + wait)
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
        waitingSound = false
        main.removeCallbacks(settle)
        main.removeCallbacks(recheck)
        main.removeCallbacks(quietPoke)
        main.removeCallbacks(soundProbe)
        main.removeCallbacks(stillPoke)
        soundPosted = false
        quiet.clear()
        still.clear()
        if (!SpareRules.releases(was, SpareRules.State.BUSY)) return@trace
        val before = ImageLoader.usedBytes()
        // In this order: the extras stop and let go (newest first), then the pictures held only for spare time go and
        // the cache is back to its usual size, so what's left is what it would hold had there been no spare time.
        val leaving = extras.asReversed().toList()
        val parts = ArrayList<Pair<Int, String>>(leaving.size)
        for (e in leaving) parts += e.spareOff() to e.what
        ImageLoader.cancelSpare()
        ImageLoader.dropSpareKept()
        ImageLoader.budget(SpareRules.BASE_IMAGES)
        val pictures = (before - ImageLoader.usedBytes()).toLong().coerceAtLeast(0L)
        val collect = pictures > 0L || parts.any { it.first > 0 }
        val forFilm = why == "film" || why == "film starting"
        // The slower part (the pages made ahead taken out of the screen's tree) once the film or channel has been asked
        // for: this runs before it, in the same turn of the main thread. Then the memory is given back to the TV,
        // collected well before the film's player is made and sizes its buffer by the memory free.
        main.post {
            Perf.trace("spare release after") { for (e in leaving) e.afterOff() }
            if (collect) app?.let { FilmRoom.made(it, forFilm) }
        }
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
    /** Sound is read again this long after it changed (one read for a burst of changes) or after a key. */
    private const val SOUND_WAIT_MS = 1_000L
}
