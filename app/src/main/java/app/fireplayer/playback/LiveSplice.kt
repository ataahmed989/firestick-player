package app.fireplayer.playback

import java.io.IOException
import java.io.InterruptedIOException

/**
 * Where a live stream's new connection takes up from the old one, for [LiveRejoin]. The last bytes handed on are kept
 * ([remember]); a new connection is read ([find]) until they turn up in it, and the bytes after them are the new ones
 * ([takePending]). Pure: no Android, no I/O of its own; used on the player's loading thread only.
 */
internal class LiveSplice(private val tailBytes: Int = TAIL_BYTES, private val windowBytes: Int = WINDOW_BYTES) {

    enum class Outcome { FOUND, ENDED, TOO_MUCH, TOO_SLOW }

    // A ring of the last bytes handed on (made on the first: a source that never reads a live stream has none).
    private var tail: ByteArray? = null
    private var tailEnd = 0
    private var tailHeld = 0

    /** Bytes handed on since [reset], or since [find] last found its place: what the connection being read carried. */
    var run = 0L
        private set

    /** What the last [find] read of the new connection, and of that, what had been handed on already. */
    var looked = 0L
        private set
    var again = 0L
        private set

    // What [find] read past the place it found, handed on before the connection is read again; only held meanwhile.
    private var scan: ByteArray? = null
    private var pendingFrom = 0
    private var pendingTo = 0

    fun reset() {
        tailEnd = 0
        tailHeld = 0
        run = 0L
        looked = 0L
        again = 0L
        scan = null
        pendingFrom = 0
        pendingTo = 0
    }

    /** Notes [len] bytes of [src] from [off] as handed on (only the last of them are kept). */
    fun remember(src: ByteArray, off: Int, len: Int) {
        run += len
        val tail = tail ?: ByteArray(tailBytes).also { tail = it }
        val size = tail.size
        if (len >= size) {
            System.arraycopy(src, off + len - size, tail, 0, size)
            tailEnd = 0
            tailHeld = size
            return
        }
        val first = minOf(len, size - tailEnd)
        System.arraycopy(src, off, tail, tailEnd, first)
        if (first < len) System.arraycopy(src, off + first, tail, 0, len - first)
        tailEnd = (tailEnd + len) % size
        tailHeld = minOf(size, tailHeld + len)
    }

    /** The last bytes handed on, oldest first. */
    fun needle(): ByteArray {
        val tail = tail ?: return ByteArray(0)
        // Until the ring is full it was written from its start, in order.
        if (tailHeld < tail.size) return tail.copyOf(tailHeld)
        val out = ByteArray(tail.size)
        val head = tail.size - tailEnd
        System.arraycopy(tail, tailEnd, out, 0, head)
        System.arraycopy(tail, 0, out, head, tailEnd)
        return out
    }

    /**
     * Whether the last bytes handed on can be found again unmistakably: a whole tail of them, as varied as a channel's
     * pictures and sound are (tables and filler, which repeat, are not).
     */
    fun findable(): Boolean {
        val tail = tail ?: return false
        if (tailHeld < tail.size) return false
        val seen = BooleanArray(256)
        var kinds = 0
        for (b in tail) {
            val v = b.toInt() and 0xFF
            if (seen[v]) continue
            seen[v] = true
            if (++kinds >= MIN_KINDS) return true
        }
        return false
    }

    /**
     * Reads a new connection with [read] (-1 at its end) until the last bytes handed on turn up: [Outcome.FOUND] then,
     * and what came after them is handed on first ([takePending]). Gives up at the connection's end, after [maxBytes],
     * or once [timeUp] says so (asked before each read; it may throw to cancel).
     */
    fun find(read: (ByteArray, Int, Int) -> Int, maxBytes: Long, timeUp: () -> Boolean): Outcome {
        val needle = needle()
        val m = needle.size
        val skip = skips(needle)
        val buf = ByteArray(windowBytes + m)
        scan = null
        pendingFrom = 0
        pendingTo = 0
        looked = 0L
        again = 0L
        var filled = 0
        while (true) {
            if (looked >= maxBytes) return Outcome.TOO_MUCH
            if (timeUp()) return Outcome.TOO_SLOW
            if (buf.size - filled < MIN_READ) {
                // Keep the last bytes, which a match may still begin in.
                val keep = minOf(filled, m - 1)
                System.arraycopy(buf, filled - keep, buf, 0, keep)
                filled = keep
            }
            val n = read(buf, filled, buf.size - filled)
            if (n < 0) return Outcome.ENDED
            val before = filled
            filled += n
            looked += n
            val at = indexOf(buf, maxOf(0, before - (m - 1)), filled, needle, skip)
            if (at >= 0) {
                pendingFrom = at + m
                pendingTo = filled
                again = looked - (filled - pendingFrom)
                run = 0L
                if (pendingFrom < pendingTo) scan = buf
                return Outcome.FOUND
            }
        }
    }

    /** Hands on up to [len] bytes [find] read past its place (0 when none are left). */
    fun takePending(dst: ByteArray, off: Int, len: Int): Int {
        val buf = scan ?: return 0
        val n = minOf(len, pendingTo - pendingFrom)
        System.arraycopy(buf, pendingFrom, dst, off, n)
        pendingFrom += n
        if (pendingFrom >= pendingTo) scan = null
        return n
    }

    /**
     * How far a look at [needle] may move on when the byte under its last one is a given value (Horspool's search):
     * to where that value last occurs in the needle, or past it if it doesn't. Over a channel's varied bytes a look
     * moves on some hundreds of bytes at a time, rather than byte by byte through the provider's burst.
     */
    private fun skips(needle: ByteArray): IntArray {
        val m = needle.size
        val skip = IntArray(256) { m }
        for (j in 0 until m - 1) skip[needle[j].toInt() and 0xFF] = m - 1 - j
        return skip
    }

    /** Where [needle] first lies whole in [hay] at or after [from], before [to]; -1 if it doesn't. */
    private fun indexOf(hay: ByteArray, from: Int, to: Int, needle: ByteArray, skip: IntArray): Int {
        val m = needle.size
        val last = needle[m - 1]
        var i = from
        val lastStart = to - m
        while (i <= lastStart) {
            val b = hay[i + m - 1]
            if (b == last) {
                var k = 0
                while (k < m - 1 && hay[i + k] == needle[k]) k++
                if (k == m - 1) return i
            }
            i += skip[b.toInt() and 0xFF]
        }
        return -1
    }

    companion object {
        /** 16 KiB: some 87 transport stream packets, a few milliseconds of a channel. */
        const val TAIL_BYTES = 16 * 1024
        const val WINDOW_BYTES = 128 * 1024
        private const val MIN_READ = 16 * 1024
        /** Byte values a tail needs to be a channel's own pictures and sound (tables and filler have far fewer). */
        private const val MIN_KINDS = 64
    }
}

/**
 * Picks a plain live stream (MPEG-TS over HTTP) up where its provider dropped it. Some providers end a channel's
 * connection every few seconds to a minute; the player then played out what it had loaded (20-30 s) and reconnected,
 * the picture stopped for 1-2 s each time. Here the same request is made again at once, while that cushion plays
 * (also when a connection that was flowing goes quiet or is reset):
 * the new connection starts with the provider's burst of its last ~25 s, which holds the bytes the old one ended on
 * ([LiveSplice]); only what follows them is handed on, so the player reads one unbroken stream, nothing twice and
 * nothing missed, and the cushion stays full. When the old end isn't found (or the provider refuses, or it takes too
 * long), the stream ends just as it did before and the player reconnects as it always has. Pure: [Feed] is the
 * connection.
 */
internal class LiveRejoin(
    private val feed: Feed,
    private val say: (String) -> Unit,
    private val now: () -> Long,
    private val canceled: () -> Boolean = { Thread.currentThread().isInterrupted },
    private val splice: LiveSplice = LiveSplice(),
    private val minRunBytes: Long = MIN_RUN_BYTES,
    private val maxQuick: Int = MAX_QUICK,
    private val maxScanBytes: Long = MAX_SCAN_BYTES,
    private val maxFindMs: Long = MAX_FIND_MS,
    private val littleBytes: Long = LITTLE_BYTES,
    private val aheadSpareMs: Long = AHEAD_SPARE_MS,
    private val minTryMs: Long = MIN_TRY_MS,
    /** How much of the channel the player has loaded ahead now, in ms (0 when it isn't known). */
    private val ahead: () -> Long = { 0L },
) {
    interface Feed {
        /** Reads the open connection: the bytes read, or -1 at its end. */
        fun read(buffer: ByteArray, offset: Int, length: Int): Int

        /** Closes the connection and makes the same request again. */
        fun reopen()
    }

    /** A new connection refused with an HTTP status: the only detail of a failure that is logged (never an address). */
    class Refused(val code: Int) : IOException("HTTP $code")

    private var live = false
    /** When the connection being read opened, or took over. */
    private var since = 0L
    /** Pick-ups in a row whose connection had carried little before it ended. */
    private var quick = 0

    var pickUps = 0
        private set

    /** A connection opened; [live]: a whole live stream, which may be picked up again ([mayPickUp]). */
    fun opened(live: Boolean) {
        this.live = live
        splice.reset()
        since = now()
        quick = 0
        pickUps = 0
    }

    fun closed() {
        live = false
        splice.reset()
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            var n = splice.takePending(buffer, offset, length)
            if (n == 0) {
                n = try {
                    feed.read(buffer, offset, length)
                } catch (e: IOException) {
                    // A connection that went quiet (the read timed out) or was reset once the stream had flowed: picked
                    // up the same way; if it can't be, the failure is the player's to handle, as before.
                    if (!live || canceled() || !splice.findable() || !pickUp(failure(e))) throw e
                    continue
                }
            }
            if (n > 0) {
                if (live) splice.remember(buffer, offset, n)
                return n
            }
            if (n != END || !live || !pickUp(null)) return n
        }
    }

    /** Takes the stream up on a new connection after the old one ended, or failed with [failed] (what it threw). */
    private fun pickUp(failed: String?): Boolean {
        val start = now()
        val ran = (start - since) / 1_000
        val ended = if (failed == null) "the provider ended the stream after $ran s" else "the stream failed after $ran s ($failed)"
        // What the player had to play on with meanwhile (for the log; a second try is timed by it).
        val event = "$ended, ${secs(ahead())} s loaded ahead"
        quick = if (splice.run < minRunBytes) quick + 1 else 0
        if (quick > maxQuick) return gaveUp(event, "it ended again soon after each new connection")
        if (!splice.findable()) return gaveUp(event, "its last bytes can't be told apart")
        // A new connection that sends almost nothing before it fails (it ends at once, times out or trickles) is tried
        // once more, while the cushion plays on; one that sent plenty without the old end in it isn't (a second would
        // start no nearer that end). The second try only takes time the cushion has to spare, and is over before what's
        // loaded ahead runs out: left to end then, the player plays that out and reconnects just when it would have.
        var dead: String? = null
        var window = maxFindMs
        while (true) {
            val miss = attempt(window)
            if (miss == null) {
                pickUps++
                since = now()
                say("Live: $event; picked up on a new connection in ${since - start} ms " +
                    "(${mb(splice.again)} MB sent again; pick-up $pickUps)" + after(dead))
                return true
            }
            if (dead == null && miss.little) {
                val loaded = ahead()
                val room = loaded - aheadSpareMs
                if (room < minTryMs) return gaveUp(event, "${miss.why}; not tried again with ${secs(loaded)} s loaded ahead")
                dead = "${miss.why} (${secs(loaded)} s loaded ahead)"
                window = minOf(maxFindMs, room)
                continue
            }
            return gaveUp(event, miss.why + after(dead))
        }
    }

    /** Why a new connection didn't take the stream up, and whether it had sent almost nothing. */
    private class Miss(val why: String, val little: Boolean)

    /** One new connection, searched for the old end for up to [window] ms: null once it's found. */
    private fun attempt(window: Long): Miss? {
        val start = now()
        // A cancel (Media3 interrupts the loading thread) stays a cancel; a timeout, though an InterruptedIOException
        // too, is a failure like any other.
        try {
            feed.reopen()
        } catch (e: IOException) {
            if (canceled()) throw e
            return Miss("a new connection failed (${what(e)})", little = false)
        }
        val outcome = try {
            splice.find(feed::read, maxScanBytes) {
                if (canceled()) throw InterruptedIOException("canceled")
                now() - start >= window
            }
        } catch (e: IOException) {
            if (canceled()) throw e
            return Miss("the new connection failed (${what(e)})", splice.looked < littleBytes)
        }
        val read = mb(splice.looked)
        val little = splice.looked < littleBytes
        return when (outcome) {
            LiveSplice.Outcome.FOUND -> null
            LiveSplice.Outcome.ENDED -> Miss("the new connection ended after $read MB, before its end", little)
            LiveSplice.Outcome.TOO_MUCH -> Miss("its end wasn't in the new connection's first $read MB", little)
            LiveSplice.Outcome.TOO_SLOW -> Miss("its end wasn't found within ${secs(window)} s ($read MB read)", little)
        }
    }

    private fun after(dead: String?) = dead?.let { ", after one that sent almost nothing: $it" } ?: ""

    /** Leaves the stream to end (or fail) as before; it isn't picked up again. */
    private fun gaveUp(event: String, why: String): Boolean {
        live = false
        say("Live: $event; not picked up: $why")
        return false
    }

    private fun what(e: IOException) = if (e is Refused) "HTTP ${e.code}" else e.javaClass.simpleName

    /** A failure by its kind alone, as Media3 wraps it (a timeout, a reset): never its message, which may hold an address. */
    private fun failure(e: IOException): String = (e.cause as? IOException ?: e).javaClass.simpleName

    private fun mb(bytes: Long) = "%.1f".format(java.util.Locale.ROOT, bytes / 1_048_576.0)

    /** Whole seconds, rounded down: never more than there was. */
    private fun secs(ms: Long) = (ms / 1_000).toString()

    companion object {
        /** Media3's C.RESULT_END_OF_INPUT and C.LENGTH_UNSET. */
        const val END = -1
        private const val UNSET = -1L
        /** Less than this carried before an end (some 0.5 s of a channel) makes a pick-up a quick one. */
        const val MIN_RUN_BYTES = 256L * 1024
        /** Quick pick-ups in a row before the stream is left to end. */
        const val MAX_QUICK = 2
        /** The most of a new connection read for the old end: a 25 s burst of a 20 Mb/s channel is some 60 MB. */
        const val MAX_SCAN_BYTES = 64L * 1024 * 1024
        /** The longest a new connection is searched, well inside the cushion it plays from (15-45 s; Multiview's 5-10 s). */
        const val MAX_FIND_MS = 8_000L
        /**
         * Less than this from a new connection before it fails is almost nothing (in 8 s, under 0.5 Mb/s: no channel's
         * pace), and it's tried once more. Working ones sent 0.6 MB or more within 4.5 s; a dead one 0.1 MB in 8 s.
         */
        const val LITTLE_BYTES = 512L * 1024
        /**
         * Kept in hand when a second try is timed by what's loaded ahead: a channel playing a little fast to catch up
         * runs it down a little sooner, and the player takes a moment to find the stream ended.
         */
        const val AHEAD_SPARE_MS = 1_000L
        /** The least time worth a second try: a third of pick-ups took under 2 s (0.6 s at the quickest, 2.3 s typically). */
        const val MIN_TRY_MS = 2_000L

        /**
         * Whether a load may be picked up again: a whole live stream (from its start, of unknown length) read by the
         * player's own progressive loader; an HLS or DASH piece, a file of known length or a range never is.
         */
        fun mayPickUp(position: Long, requestedLength: Long, openedLength: Long, progressive: Boolean): Boolean =
            progressive && position == 0L && requestedLength == UNSET && openedLength == UNSET
    }
}
