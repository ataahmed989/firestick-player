package app.fireplayer.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import app.fireplayer.R
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.Locale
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
 * follows on the main thread. A file too large for that comes by way of [PhoneImport].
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
        val window = PhoneWindow(activity)
        val address = localAddress()
        val link = address?.let { "http://$it:$PORT" }
        window.title(title)
        (if (link != null) intro else introNoLink)?.let { window.words(it, below = 14) }
        val code = window.code(window.label(link ?: NO_WIFI, 22f, window.accent, R.font.figtree_700))
        link?.let { window.draw(code, it) }
        note?.let { window.words(it) }
        val status = window.words("Waiting for your phone…")
        window.buttons("Done" to window::close)
        window.show(if (address != null) 560 else 420, closed = ::stop)
        window.focus()

        if (address != null) start { message, ok ->
            status.text = message
            status.setTextColor(if (ok) window.accent else window.muted)
            if (ok) onSaved()
        }
    }

    private fun start(report: (String, Boolean) -> Unit) {
        Thread {
            // Only one upload page at a time; close any left over from a window that didn't close cleanly.
            stopAll()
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
            stopAll()
        }
    }

    /** A file the phone sent: its name as the phone gave it, and its bytes. */
    class Upload(val name: String, val body: ByteArray)

    companion object {
        const val PORT = 8765
        private const val MOST_FIELDS = 100

        /** The upload page currently listening, if any. */
        private var running: Closeable? = null

        /** Closes the upload page, e.g. when the player closes while its window is still up. */
        fun stopAll() = follow(null)

        /** [next] listens from here on, and nothing else does. */
        internal fun follow(next: Closeable?) {
            synchronized(PhoneUpload) {
                if (next !== running) runCatching { running?.close() }
                running = next
            }
        }

        /** [done] listens no more; one that came after it stays. */
        internal fun ended(done: Closeable) {
            synchronized(PhoneUpload) { if (running === done) running = null }
        }

        /**
         * One request from the phone: a POST to /upload of at most [maxBytes] is read and returned for the caller to keep
         * and answer; one larger is answered 413 (Too big); anything else gets [page]. Null when it was answered here.
         */
        fun exchange(input: InputStream, output: OutputStream, page: String, maxBytes: Int): Upload? {
            val head = head(input) ?: return null
            if (head.method != "POST" || !head.path.startsWith("/upload")) {
                respond(output, 200, page, "text/html; charset=utf-8")
                return null
            }
            val length = head.fields["content-length"]?.toIntOrNull() ?: 0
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
            val name = runCatching { java.net.URLDecoder.decode(head.path.substringAfter("name=", ""), "UTF-8") }.getOrDefault("")
            return Upload(name, if (read == length) body else body.copyOf(read))
        }

        /** What a request asks for: its first line, and its fields by their names in small letters. */
        internal class Head(val method: String, val path: String, val fields: Map<String, String>)

        /** The next request's; null when there's none, or no end to its fields. */
        internal fun head(input: InputStream): Head? {
            val first = (readLine(input) ?: return null).split(' ')
            val fields = HashMap<String, String>()
            repeat(MOST_FIELDS) {
                val line = readLine(input).orEmpty()
                if (line.isEmpty()) return Head(first[0], first.getOrNull(1) ?: "/", fields)
                fields[line.substringBefore(':').trim().lowercase(Locale.ROOT)] = line.substringAfter(':').trim()
            }
            return null
        }

        fun respond(output: OutputStream, code: Int, body: String, type: String = "text/plain; charset=utf-8") {
            val bytes = body.toByteArray()
            val status = when (code) {
                200 -> "OK"
                403 -> "Forbidden"
                404 -> "Not Found"
                409 -> "Conflict"
                413 -> "Payload Too Large"
                else -> "Bad Request"
            }
            val head = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\n" +
                "Referrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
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

        /** What a window says in the address's place while the TV has none on a network a phone can be on. */
        internal const val NO_WIFI = "Connect the Fire TV to Wi-Fi first"

        internal fun localAddress(): String? = runCatching {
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
