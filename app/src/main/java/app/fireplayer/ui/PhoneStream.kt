package app.fireplayer.ui

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Why something a phone sent isn't taken: [words] for the viewer. */
class Refused(val words: String) : IOException(words)

/** Told to stop: what was being done is let go of. */
class Stopped : Exception()

/**
 * Work that gives way: between two pieces of it, [next] waits while playback struggles ([busy]), up to [LONGEST_MS]
 * in a row and then a little each time, and ends it ([Stopped]) once [stop] was called.
 */
class Turns(private val busy: () -> Boolean, private val sleep: (Long) -> Unit = { Thread.sleep(it) }) {
    @Volatile private var stopped = false
    private var waited = 0L

    fun stop() {
        stopped = true
    }

    fun next() {
        if (stopped) throw Stopped()
        if (!busy()) {
            waited = 0
            return
        }
        do {
            sleep(STEP_MS)
            waited += STEP_MS
            if (stopped) throw Stopped()
        } while (waited < LONGEST_MS && busy())
    }

    private companion object {
        const val STEP_MS = 100L
        const val LONGEST_MS = 20_000L
    }
}

/**
 * [PhoneUpload]'s way for a file too large to hold in memory: it's written to [into] as it comes, giving way to
 * playback ([busy]), and only from a phone that has this window's [key]. The QR code's link carries it; a phone that
 * typed the address gets it for the [code] the TV shows, with [TRIES] tries. Both are new for each window and good only
 * while it's open: [close] ends all of it, a transfer too, and so does [expires] ms without a phone. They, and what is
 * sent, are never logged, and nothing but [page] is ever sent out.
 *
 * [refuses] says why a file of that many bytes can't be taken now (null: it can); [received] looks into what came
 * before the phone hears how it went, and throws [Refused] for what isn't wanted, after which another may be sent.
 * [on] is told what happens. All of them, and [run], on this one's own threads.
 */
class PhoneStream(
    private val page: String,
    private val into: File,
    private val refuses: (size: Long) -> String?,
    private val received: (name: String) -> Unit,
    busy: () -> Boolean,
    private val ports: IntRange = PhoneUpload.PORT..PhoneUpload.PORT + 4,
    private val expires: Long = TimeUnit.MINUTES.toMillis(10),
    private val on: (Event) -> Unit,
) : Closeable {

    sealed class Event {
        /** The address works, at [port]. */
        class Open(val port: Int) : Event()
        /** [done] of [size] bytes of the file called [name] are here. */
        class Coming(val name: String, val done: Long, val size: Long) : Event()
        /** A file wasn't taken, or broke off: [words]. Another can be sent. */
        class Failed(val words: String) : Event()
        /** The file is here, and the address is closed. */
        object Here : Event()
        /** The address is closed, or never opened: [words]. */
        class Shut(val words: String) : Event()
    }

    val key: String = ByteArray(16).also(RANDOM::nextBytes).joinToString("") { "%02x".format(it) }
    val code: String = "%06d".format(RANDOM.nextInt(1_000_000))

    private val turns = Turns(busy)
    private val clients: MutableSet<Socket> = Collections.synchronizedSet(HashSet())
    private val taking = AtomicBoolean()
    private var wrong = 0
    private var socket: ServerSocket? = null
    @Volatile private var closed = false
    @Volatile private var used = now()

    /** Listens until it's closed. */
    fun run() {
        val server = open()
        if (server == null) {
            if (!closed) on(Event.Shut(NO_PORT))
            return
        }
        on(Event.Open(server.localPort))
        val room = Semaphore(CLIENTS)
        while (!closed) {
            val left = used + expires - now()
            if (left <= 0 && !taking.get()) {
                close()
                on(Event.Shut(EXPIRED))
                break
            }
            val client = try {
                server.soTimeout = left.coerceIn(20, 60_000).toInt()
                server.accept()
            } catch (e: SocketTimeoutException) {
                continue
            } catch (e: IOException) {
                break
            }
            clients += client
            // A phone's browser opens a connection or two that it never uses: each has a thread of its own, a few at most.
            if (closed || !room.tryAcquire()) {
                drop(client)
                continue
            }
            // Behind everything else, as a picture's reading is: one under the normal priority is Android's background.
            thread(name = "phone", priority = Thread.NORM_PRIORITY - 1) {
                try {
                    client.soTimeout = QUIET_MS
                    serve(client.getInputStream().buffered(), client.getOutputStream())
                } catch (e: IOException) {
                    // The phone went away.
                } finally {
                    drop(client)
                    room.release()
                }
            }
        }
        close()
    }

    /** The first of [ports] that's free. */
    @Synchronized
    private fun open(): ServerSocket? {
        for (port in ports) {
            if (closed) return null
            val s = ServerSocket()
            try {
                s.reuseAddress = true
                s.bind(InetSocketAddress(port))
                socket = s
                return s
            } catch (e: IOException) {
                s.close()
            }
        }
        return null
    }

    @Synchronized
    override fun close() {
        closed = true
        turns.stop()
        runCatching { socket?.close() }
        synchronized(clients) { clients.toList() }.forEach(::drop)
    }

    private fun drop(client: Socket) {
        clients -= client
        runCatching { client.close() }
    }

    private fun serve(input: InputStream, output: OutputStream) {
        val head = PhoneUpload.head(input) ?: return
        fun answer(code: Int, words: String) = PhoneUpload.respond(output, code, words)
        if (head.method != "POST") return PhoneUpload.respond(output, 200, page, "text/html; charset=utf-8")
        val size = head.fields["content-length"]?.toLongOrNull() ?: 0
        val at = head.path.substringBefore('?')
        if (at == "/code") {
            val typed = (1..size.coerceIn(0, 16)).map { input.read().toChar() }.joinToString("")
            return if (matches(typed)) answer(200, key) else answer(403, if (wrong < TRIES) WRONG_CODE else TOO_MANY)
        }
        if (!same(head.fields["x-key"].orEmpty(), key)) return answer(403, OLD_LINK)
        used = now()
        when (at) {
            // Asked before a file is sent: an answer while it's on its way would never be read.
            "/ready" -> {
                val no = param(head.path, "size").toLongOrNull()?.let(refuses) ?: return answer(200, "ok")
                // Said on the TV too: it's there that room is made.
                if (!closed && !taking.get()) on(Event.Failed(no))
                answer(400, no)
            }
            "/upload" ->
                if (taking.compareAndSet(false, true)) take(input, param(head.path, "name"), size, ::answer) else answer(409, TAKEN)
            else -> answer(404, "")
        }
    }

    private fun take(input: InputStream, name: String, size: Long, answer: (Int, String) -> Unit) {
        // As a line shows it, whatever the phone calls it.
        val called = name.filter { it >= ' ' }.let { if (it.length > 40) it.take(18) + "…" + it.takeLast(18) else it }
        var here = false
        try {
            if (size <= 0) throw Refused("That file is empty.")
            refuses(size)?.let { throw Refused(it) }
            write(input, called, size)
            received(name)
            here = true
            answer(200, "ok")
        } catch (e: Refused) {
            if (!closed) on(Event.Failed(e.words))
            answer(400, e.words)
        } catch (e: Stopped) {
            // Closed on the TV.
        } catch (e: IOException) {
            if (!closed && !here) on(Event.Failed(LOST))
        } catch (e: RuntimeException) {
            // A file made in a way nobody thought of.
            if (!closed) on(Event.Failed(UNREADABLE))
            answer(400, UNREADABLE)
        } finally {
            if (!here || closed) into.delete()
            used = now()
            // Once the file is here nobody may begin another: it'd be written over this one.
            if (!here) taking.set(false)
        }
        if (here && !closed) {
            close()
            on(Event.Here)
        }
    }

    private fun write(input: InputStream, name: String, size: Long) {
        val piece = ByteArray(64 * 1024)
        var done = 0L
        var told = 0L
        var synced = 0L
        on(Event.Coming(name, 0, size))
        FileOutputStream(into).use { out ->
            while (done < size) {
                turns.next()
                val n = input.read(piece, 0, minOf(piece.size.toLong(), size - done).toInt())
                if (n < 0) throw EOFException()
                try {
                    out.write(piece, 0, n)
                    // To the storage little by little, not all of it at once while something plays.
                    if (done + n - synced >= SYNC_BYTES) {
                        out.fd.sync()
                        synced = done + n
                    }
                } catch (e: IOException) {
                    throw Refused(NO_ROOM)
                }
                done += n
                if (now() - told >= TELL_MS || done == size) {
                    told = now()
                    on(Event.Coming(name, done, size))
                }
            }
        }
    }

    @Synchronized
    private fun matches(typed: String): Boolean {
        if (wrong >= TRIES) return false
        if (same(typed, code)) {
            used = now()
            return true
        }
        wrong++
        return false
    }

    companion object {
        const val TRIES = 5
        const val NO_ROOM = "There isn't enough free space on this TV."
        private const val CLIENTS = 6
        private const val QUIET_MS = 30_000
        private const val TELL_MS = 250L
        private const val SYNC_BYTES = 8L shl 20
        private const val NO_PORT = "Couldn't open the address. Close other apps and try again."
        private const val EXPIRED = "The link has run out. Try again for a new one."
        private const val LOST = "The phone stopped sending. Choose the file again on the phone."
        private const val UNREADABLE = "That file couldn't be read."
        private const val OLD_LINK = "This link is no longer good. Scan the code on your TV again, or type the number under it."
        private const val WRONG_CODE = "That isn't the number on your TV."
        private const val TOO_MANY = "Too many wrong numbers. Close the window on your TV and open it again."
        private const val TAKEN = "Another file is being sent to the TV. Wait until it's done."

        private val RANDOM = SecureRandom()

        private fun now(): Long = System.nanoTime() / 1_000_000

        /** Compared whole, however early they differ. */
        private fun same(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

        private fun param(path: String, name: String): String =
            path.substringAfter('?', "").split('&').firstOrNull { it.startsWith("$name=") }
                ?.let { runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrNull() }.orEmpty()
    }
}
