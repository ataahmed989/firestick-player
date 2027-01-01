package app.fireplayer.sports.ui

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import app.fireplayer.sports.Entry
import app.fireplayer.sports.logos.LogoDraft
import app.fireplayer.sports.logos.LogoIntake
import app.fireplayer.sports.logos.LogoPack
import app.fireplayer.sports.logos.LogoStore
import app.fireplayer.titles.TitleStatus.count
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.PhoneImport
import app.fireplayer.ui.PhoneImport.Companion.mb
import app.fireplayer.ui.PhoneStream
import app.fireplayer.ui.PhoneWindow
import app.fireplayer.ui.Refused
import app.fireplayer.ui.Stopped
import app.fireplayer.ui.Turns
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Logos from the viewer's phone, in one small window over the settings: the code to scan, then what came and what it
 * would change, then how it went. Nothing is kept until the viewer says so. [whose]: the window is for that one logo.
 * Without it a pack may come, or one logo that's given to [one], for the viewer to say whose it is ([confirm]).
 *
 * However the window closes, its address closes with it, work under way ends, giving way to playback ([busy]) until
 * then, and what was sent is deleted. One at a time; [stop] ends it from outside. [kept] is told the logos as they are
 * after a change, and [closed] follows the window. Main thread.
 */
class LogoImport(
    private val activity: Activity,
    private val whose: Entry?,
    private val busy: () -> Boolean,
    private val kept: (LogoStore.Index) -> Unit,
    private val one: (picture: ByteArray) -> Unit = {},
    private val closed: () -> Unit = {},
) {
    private val store = LogoPictures.store(activity)
    private val turns = Turns(busy)
    /** [whose] name, in full. */
    private val name = whose?.let { it.team?.name ?: it.name }.orEmpty()
    private lateinit var window: PhoneWindow
    @Volatile private var staged: File? = null

    /** What came: a pack, or one picture. Written on the phone's thread. */
    private var pack: LogoPack? = null
    private var picture: ByteArray? = null
    private var ended = false

    fun open() {
        stop()
        val phone = PhoneImport(
            activity,
            title = if (whose == null) "Import logos from your phone" else "Logo for $name",
            intro = if (whose == null) "Scan with your phone on the same Wi-Fi. Choose a logo pack or a single logo. Files stay on this TV."
            else "Scan with your phone on the same Wi-Fi, then choose the picture. It stays on this TV.",
            note = LogoPage.RIGHTS,
            // After whatever the last window left to do.
            before = { inTurn { staged = store.staging() } },
            stream = { on -> PhoneStream(LogoPage.html(name.ifEmpty { null }), store.sent, ::refuses, { received() }, busy, on = on) },
            came = ::came,
            closed = ::end,
        )
        open = phone::close
        phone.show()
    }

    /** Shows [picture], which came before its [whose] was known, and keeps it once the viewer says so. */
    fun confirm(picture: ByteArray) {
        stop()
        window = PhoneWindow(activity)
        open = window::close
        ask(picture)
        window.show(WIDTH_DP, closed = ::end)
        window.focus()
    }

    private fun end() {
        open = null
        turns.stop()
        val pack = synchronized(this) {
            ended = true
            pack
        }
        work.execute {
            pack?.close()
            if (staged != null) store.drop()
        }
        closed()
    }

    // ---- On the phone's thread ----

    private fun refuses(size: Long): String? {
        val most = if (whose == null) LogoPack.MOST else LogoIntake.MOST_PICTURE.toLong()
        if (size > most) return "That file is too large. ${if (whose == null) "A logo pack" else "A logo"} can be ${most shr 20} MB at most."
        // Itself, and its pictures beside it until they're kept.
        val short = 2 * size + LogoStore.RESERVE - store.room
        return if (short > 0) "There isn't enough free space on this TV. Free up ${mb(short + (1 shl 20))} MB and try again." else null
    }

    private fun received() {
        val file = store.sent
        if (!LogoPack.isZip(file)) {
            picture = LogoIntake(store, staged!!, turns, ::smaller).use { it.one(file) }
            return
        }
        if (whose != null) throw Refused("That's a logo pack. For a pack, choose $IMPORT on your TV. Here, choose one picture.")
        val got = LogoPack.open(file)
        val late = synchronized(this) {
            if (!ended) pack = got
            ended
        }
        if (late) got.close()
    }

    // ---- What came ----

    private fun came(window: PhoneWindow) {
        this.window = window
        val pack = pack
        val picture = picture
        if (pack != null) return look(pack)
        if (picture == null) return window.close()
        if (whose != null) return ask(picture)
        window.close()
        one(picture)
    }

    /** Every picture of [pack] is looked at, however long that takes on this TV. */
    private fun look(pack: LogoPack) {
        window.clear()
        window.title("Checking the logos")
        val line = window.words("This can take a minute. What you're watching goes first.")
        val bar = window.bar()
        window.buttons("Cancel" to window::close)
        var told = 0L
        behind({
            val draft = LogoIntake(store, staged!!, turns, ::smaller).use { intake ->
                intake.take(pack) { done, of ->
                    val now = System.nanoTime() / 1_000_000
                    if (now - told < TELL_MS && done < of) return@take
                    told = now
                    main.post {
                        line.text = "${count(done)} of ${count(of)} pictures"
                        bar.progress = (done.toLong() * PhoneWindow.BAR / of).toInt()
                    }
                }
            }
            // Its pictures are beside it now: the pack itself isn't needed.
            pack.close()
            store.sent.delete()
            draft
        }, ::review)
    }

    private fun review(draft: LogoDraft) {
        window.box.keepScreenOn = false
        window.clear()
        window.title(if (draft.changes) "Import these logos?" else "These logos are on this TV already")
        window.facts(
            listOfNotNull(
                "New" to count(draft.added),
                "Replaced" to count(draft.replaced),
                if (draft.same > 0) "Same as now" to count(draft.same) else null,
                "Not in the pack" to count(draft.missing),
                "Couldn't be used" to count(draft.rejected),
                "Space needed" to if (draft.bytes < 1 shl 20) "${(draft.bytes + 1023) shr 10} KB" else "${mb(draft.bytes)} MB",
            ),
        )
        if (!draft.changes) return window.buttons("Done" to window::close)
        window.words(if (draft.index.own.isEmpty()) LogoPage.RIGHTS else "Logos you sent one at a time stay as they are. ${LogoPage.RIGHTS}")
        window.buttons("Import" to { keep(draft) }, "Cancel" to window::close)
    }

    private fun keep(draft: LogoDraft) {
        window.clear()
        window.title("Saving the logos…")
        behind({
            store.commit(draft.index, staged)
            draft.index
        }) { now ->
            changed(now)
            window.clear()
            window.title("Your logos are ready")
            window.words("${count(draft.added)} new, ${count(draft.replaced)} replaced.", below = 18)
            window.buttons("Done" to window::close)
        }
    }

    /** One logo: as it will look, and for whom. */
    private fun ask(picture: ByteArray) {
        val whose = whose ?: return
        val key = Crests.of(whose) ?: return
        window.box.keepScreenOn = false
        window.clear()
        window.title("Use this logo for $name?")
        if (whose.team != null) window.words(whose.league.label)
        val view = window.picture(PREVIEW_DP)
        window.buttons(
            "Use logo" to {
                behind({ store.keep(key, picture) }) { now ->
                    changed(now)
                    window.close()
                }
            },
            "Cancel" to window::close,
        )
        behind({ LogoPictures.read(picture, window.rows.dp(PREVIEW_DP)) }) { p ->
            if (p != null) view.show(p.bitmap, p.light)
        }
    }

    private fun changed(now: LogoStore.Index) {
        LogoPictures.changed(now)
        kept(now)
    }

    /** [job] off the main thread, after those before it, then [then] with what it gave; what stands in its way is said. */
    private fun <T> behind(job: () -> T, then: (T) -> Unit) = work.execute {
        val next: () -> Unit = try {
            val got = job();
            { then(got) }
        } catch (e: Stopped) {
            {}
        } catch (e: Refused) {
            { failed(e.words) }
        } catch (e: Exception) {
            // The TV's storage, or a file made in a way nobody thought of.
            { failed("That file couldn't be read.") }
        }
        main.post(next)
    }

    private fun failed(words: String) {
        if (!window.isOpen) return
        window.box.keepScreenOn = false
        window.clear()
        window.title("Nothing was imported")
        window.words(words, below = 18)
        val again = LogoImport(activity, whose, busy, kept, one, closed)
        window.buttons(
            "Try again" to {
                window.close()
                again.open()
            },
            "Done" to window::close,
        )
    }

    companion object {
        const val IMPORT = "Import from phone"
        private const val WIDTH_DP = 420
        private const val PREVIEW_DP = 96
        private const val TELL_MS = 100L
        /** A very large picture is kept this large, px: more than it's ever shown. */
        private const val SMALLER_PX = 512

        private val main = Handler(Looper.getMainLooper())

        /** The logos' files are changed one job after another. */
        private val work = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "FirePlayerLogoFiles").apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }

        /** Closes the window that's open. */
        private var open: (() -> Unit)? = null

        /** The app is out of sight, or another profile's: the window closes, and all that goes with it. */
        fun stop() {
            open?.invoke()
            open = null
        }

        private fun inTurn(job: () -> Unit) = try {
            work.submit(job).get()
            Unit
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }

        /** The logos there are, read behind the screen. */
        fun read(activity: Activity, then: (LogoStore.Index) -> Unit) {
            val store = LogoPictures.store(activity)
            work.execute {
                val now = store.read()
                main.post { then(now) }
            }
        }

        /** The logos there are, [change]d and kept so; [then] with how they are after that, or why they couldn't be. */
        fun change(activity: Activity, change: (LogoStore.Index) -> LogoStore.Index, then: (LogoStore.Index?, String) -> Unit) {
            val store = LogoPictures.store(activity)
            work.execute {
                val now = change(store.read())
                val why = try {
                    store.commit(now)
                    null
                } catch (e: Refused) {
                    e.words
                }
                main.post {
                    if (why == null) LogoPictures.changed(now)
                    then(now.takeIf { why == null }, why.orEmpty())
                }
            }
        }

        private fun smaller(data: ByteArray): ByteArray? = try {
            ImageLoader.decodeInside(data, SMALLER_PX, SMALLER_PX, Bitmap.Config.ARGB_8888)?.let { b ->
                ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().also { b.recycle() }
            }
        } catch (e: OutOfMemoryError) {
            null
        }
    }
}
