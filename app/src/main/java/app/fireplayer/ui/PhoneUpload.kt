package app.fireplayer.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import app.fireplayer.R
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import kotlin.math.min

/**
 * A file sent from a phone over the Wi-Fi (a subtitle font, a profile's picture): the TV shows a small window with an
 * address and its QR code, serves [page] there while the window is open, and keeps what the phone sends with [save].
 * One page at a time, for every kind of upload (one lock, one port). Nothing is logged: what the window says shows on
 * screen only.
 *
 * [intro] is the line over the address ([introNoLink] while the TV has no Wi-Fi address; null shows none), [note] a
 * line under it. [save] runs on the server's thread with the file's name and its bytes: it returns the words to show
 * once the file is kept, or throws with the words to show when it couldn't be ([failed] when it has none). [onSaved]
 * follows on the main thread.
 */
class PhoneUpload(
    private val activity: Activity,
    private val title: String,
    private val intro: String?,
    private val introNoLink: String?,
    private val note: String?,
    private val page: String,
    private val maxBytes: Int,
    private val receiving: (name: String) -> String,
    private val failed: String,
    private val save: (name: String, body: ByteArray) -> String,
    private val onSaved: () -> Unit,
) {

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var stopped = false

    fun show() {
        if (activity.isFinishing || activity.isDestroyed) return
        val rows = Rows(activity)
        // Set once the window is shown; Done closes it.
        var dialog: FireDialog.Popup? = null
        val text = ContextCompat.getColor(activity, R.color.text)
        val muted = ContextCompat.getColor(activity, R.color.text_muted)
        val accent = ContextCompat.getColor(activity, R.color.accent)
        fun label(value: String, size: Float, color: Int, font: Int) = TextView(activity).apply {
            this.text = value
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            typeface = ResourcesCompat.getFont(activity, font)
            gravity = Gravity.CENTER_HORIZONTAL
            setLineSpacing(3f * rows.density, 1f)
        }

        val address = localAddress()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_popup)
            setPadding(rows.dp(26), rows.dp(22), rows.dp(26), rows.dp(20))
        }
        val status = label("Waiting for your phone…", 12f, muted, R.font.figtree_500)
        box.addView(label(title, 16f, text, R.font.figtree_700), rows.listParams(0, 6))
        val link = address?.let { "http://$it:$PORT" }
        (if (link != null) intro else introNoLink)?.let { box.addView(label(it, 12f, muted, R.font.figtree_500), rows.listParams(0, 14)) }
        // Beside the address, so the window gets wider instead of taller than a TV screen.
        val linkRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        if (link != null) {
            val qr = runCatching { QrCode.bitmap(link, rows.dp(150)) }.getOrNull()
            if (qr != null) linkRow.addView(
                ImageView(activity).apply { setImageBitmap(qr) },
                LinearLayout.LayoutParams(qr.width, qr.height).apply { rightMargin = rows.dp(20) },
            )
        }
        linkRow.addView(label(link ?: "Connect the Fire TV to Wi-Fi first", 22f, accent, R.font.figtree_700))
        box.addView(linkRow, rows.listParams(0, 14))
        note?.let { box.addView(label(it, 12f, muted, R.font.figtree_500), rows.listParams(0, 12)) }
        box.addView(status, rows.listParams(0, 12))
        val done = rows.base().apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pill)
            addView(rows.text("Done"))
            setOnClickListener { dialog?.dismiss() }
        }
        box.addView(done, LinearLayout.LayoutParams(rows.dp(140), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        // Opened from Settings: the menu button closes it and the settings window.
        dialog = FireDialog.custom(activity, box, rows.dp(if (address != null) 560 else 420), menuPassesOn = true)
            ?.also { it.onDismiss = { stop() } }
        done.requestFocus()

        if (address != null) start { message, ok ->
            status.text = message
            status.setTextColor(if (ok) accent else muted)
            if (ok) onSaved()
        }
    }

    private fun start(report: (String, Boolean) -> Unit) {
        Thread {
            // Only one upload page at a time; close any left over from a window that didn't close cleanly.
            synchronized(PhoneUpload) {
                runCatching { running?.close() }
                running = null
            }
            val socket = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(PORT))
                }
            }.getOrElse {
                handler.post { report("Couldn't open the address. Close other apps and try again.", false) }
                return@Thread
            }
            synchronized(PhoneUpload) {
                if (stopped) {
                    runCatching { socket.close() }
                    return@Thread
                }
                running = socket
            }
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching {
                    client.soTimeout = 30_000
                    val output = client.getOutputStream()
                    val upload = exchange(client.getInputStream().buffered(), output, page, maxBytes) ?: return@runCatching
                    handler.post { report(receiving(upload.name), false) }
                    runCatching { save(upload.name, upload.body) }
                        .onSuccess { done ->
                            handler.post { report(done, true) }
                            runCatching { respond(output, 200, "ok") }
                        }.onFailure {
                            val words = it.message ?: failed
                            respond(output, 400, words)
                            handler.post { report(words, false) }
                        }
                }
                runCatching { client.close() }
            }
        }.start()
    }

    private fun stop() {
        synchronized(PhoneUpload) {
            stopped = true
            runCatching { running?.close() }
            running = null
        }
    }

    /** A file the phone sent: its name as the phone gave it, and its bytes. */
    class Upload(val name: String, val body: ByteArray)

    companion object {
        const val PORT = 8765

        /** The upload page currently listening, if any. */
        private var running: ServerSocket? = null

        /** Closes the upload page, e.g. when the player closes while its window is still up. */
        fun stopAll() {
            synchronized(PhoneUpload) {
                runCatching { running?.close() }
                running = null
            }
        }

        /**
         * One request from the phone: a POST to /upload of at most [maxBytes] is read and returned for the caller to keep
         * and answer; one larger is answered 413 (Too big); anything else gets [page]. Null when it was answered here.
         */
        fun exchange(input: InputStream, output: OutputStream, page: String, maxBytes: Int): Upload? {
            val requestLine = readLine(input) ?: return null
            var length = 0
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
            val (method, path) = requestLine.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
            if (method != "POST" || !path.startsWith("/upload")) {
                respond(output, 200, page, "text/html; charset=utf-8")
                return null
            }
            if (length <= 0 || length > maxBytes) {
                respond(output, 413, "Too big")
                return null
            }
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            val name = runCatching { java.net.URLDecoder.decode(path.substringAfter("name=", ""), "UTF-8") }.getOrDefault("")
            return Upload(name, if (read == length) body else body.copyOf(read))
        }

        fun respond(output: OutputStream, code: Int, body: String, type: String = "text/plain; charset=utf-8") {
            val bytes = body.toByteArray()
            val status = when (code) { 200 -> "OK"; 413 -> "Payload Too Large"; else -> "Bad Request" }
            val head = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            output.write(head.toByteArray())
            output.write(bytes)
            output.flush()
        }

        private fun readLine(input: InputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (sb.isEmpty()) null else sb.toString()
                if (c == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(c.toChar())
                if (sb.length > 8192) return sb.toString()
            }
        }

        private fun localAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}

/** How a picture from the phone becomes a profile's small square one (pure, unit-tested). */
object PhotoFit {
    /** The saved picture's side, px. */
    const val SIDE = 320
    /** Decoded no smaller than this before the crop (the largest power-of-two shrink that keeps it). */
    const val DECODE = 384

    /** The middle square of a [w] x [h] picture: its left, top and side. */
    fun square(w: Int, h: Int): IntArray {
        val side = min(w, h).coerceAtLeast(0)
        return intArrayOf((w - side) / 2, (h - side) / 2, side)
    }

    /**
     * How far a photo's EXIF orientation turns it clockwise, degrees: 6 (and its mirrored 5) 90, 3 (and 4) 180, 8 (and 7)
     * 270, anything else none. Mirroring is left as it is: a phone's camera never writes it.
     */
    fun rotation(orientation: Int): Int = when (orientation) {
        3, 4 -> 180
        5, 6 -> 90
        7, 8 -> 270
        else -> 0
    }
}
