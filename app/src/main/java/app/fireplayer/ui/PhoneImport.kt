package app.fireplayer.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.fireplayer.R
import app.fireplayer.ui.PhoneStream.Event
import kotlin.concurrent.thread

/**
 * [PhoneUpload]'s window for a file too large for it ([PhoneStream]): the code carries this window's key, and beside
 * it are the address to type and the number that goes with that. [before] makes ready for a file, behind the screen.
 * When one is here the address is closed and [came] goes on in the same window. However the window closes, the address
 * closes with it, and [closed] follows.
 */
class PhoneImport(
    private val activity: Activity,
    private val title: String,
    private val intro: String,
    private val note: String,
    private val before: () -> Unit,
    private val stream: (on: (Event) -> Unit) -> PhoneStream,
    private val came: (PhoneWindow) -> Unit,
    private val closed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val window = PhoneWindow(activity)
    private var running: PhoneStream? = null
    private lateinit var code: ImageView
    private lateinit var address: TextView
    private lateinit var number: TextView
    private lateinit var status: TextView
    private lateinit var bar: ProgressBar

    fun show() {
        if (activity.isFinishing || activity.isDestroyed) return
        start()
        window.show(WIDTH_DP) {
            stop()
            closed()
        }
        window.focus()
    }

    private fun start() {
        val at = PhoneUpload.localAddress() ?: return trouble(PhoneUpload.NO_WIFI + ".")
        window.clear()
        window.title(title)
        window.words(intro, below = 14)
        val typed = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        address = window.label("", 22f, window.accent, R.font.figtree_700).also(typed::addView)
        window.label(OR_TYPE, 12f, window.muted, R.font.figtree_500).also { typed.addView(it, window.rows.listParams(4, 4)) }
        number = window.label("", 22f, window.text, R.font.figtree_700).also(typed::addView)
        code = window.code(typed)
        window.words(note)
        status = window.words("Waiting for your phone…", below = 8)
        bar = window.bar().apply { visibility = View.INVISIBLE }
        window.buttons("Done" to window::close)
        // A long transfer isn't cut short by the TV going to sleep; a window that's only left open is, by its link running out.
        window.box.keepScreenOn = true

        var mine: PhoneStream? = null
        val s = stream { e -> main.post { if (running != null && running === mine) on(e, at) } }
        mine = s
        running = s
        PhoneUpload.follow(s)
        thread(name = "phones") {
            try {
                before()
                s.run()
            } catch (e: Refused) {
                main.post { if (running === s) trouble(e.words) }
            }
        }
    }

    private fun on(e: Event, at: String) {
        when (e) {
            is Event.Open -> running?.let { s ->
                val link = "http://$at:${e.port}"
                window.draw(code, "$link/?k=${s.key}")
                address.text = link
                number.text = s.code.chunked(3).joinToString(" ")
            }
            is Event.Coming -> {
                status.text = "Receiving ${e.name}… ${mb(e.done)} of ${mb(e.size)} MB"
                bar.visibility = View.VISIBLE
                bar.progress = (e.done * PhoneWindow.BAR / e.size).toInt()
            }
            is Event.Failed -> {
                status.text = e.words
                bar.visibility = View.INVISIBLE
            }
            is Event.Here -> {
                stop()
                came(window)
            }
            is Event.Shut -> trouble(e.words)
        }
    }

    /** No address, or none any more: [words] say why, and one press tries again. */
    private fun trouble(words: String) {
        stop()
        window.box.keepScreenOn = false
        window.clear()
        window.title(title)
        window.words(words, below = 18)
        window.buttons("Try again" to ::start, "Done" to window::close)
    }

    fun close() = window.close()

    private fun stop() {
        val s = running ?: return
        running = null
        PhoneUpload.ended(s)
        s.close()
    }

    companion object {
        const val WIDTH_DP = 560
        private const val OR_TYPE = "or open this address and type the number"

        /** [bytes] in MB, to a tenth while there are few. */
        fun mb(bytes: Long): String {
            val tenths = (bytes * 10 + (1 shl 19)) shr 20
            return if (tenths >= 100) ((tenths + 5) / 10).toString() else "${tenths / 10}.${tenths % 10}"
        }
    }
}
