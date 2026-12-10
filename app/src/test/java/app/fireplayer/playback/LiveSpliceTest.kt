package app.fireplayer.playback

import androidx.media3.common.C
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import kotlin.random.Random

class LiveSpliceTest {

    private fun bytes(n: Int, seed: Int) = Random(seed).nextBytes(n)

    /** Serves [data] from [from] in reads of random sizes (as a socket does), -1 at its end. */
    private class Chunks(val data: ByteArray, var at: Int = 0, val random: Random = Random(7), val most: Int = 9_000) {
        var reads = 0
        fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at >= data.size) return -1
            reads++
            val n = minOf(len, data.size - at, 1 + random.nextInt(most))
            System.arraycopy(data, at, b, off, n)
            at += n
            return n
        }
    }

    private fun LiveSplice.feed(data: ByteArray, from: Int, to: Int, random: Random = Random(3)) {
        var i = from
        while (i < to) {
            val n = minOf(to - i, 1 + random.nextInt(20_000))
            remember(data, i, n)
            i += n
        }
    }

    /** What follows a found place: the bytes waiting, then the rest of the connection. */
    private fun LiveSplice.rest(c: Chunks): ByteArray {
        val out = ByteArrayOutputStream()
        val b = ByteArray(4_096)
        while (true) {
            var n = takePending(b, 0, b.size)
            if (n == 0) n = c.read(b, 0, b.size)
            if (n < 0) return out.toByteArray()
            out.write(b, 0, n)
        }
    }

    // --- The old connection's end ---

    @Test fun remembersTheLastBytesInOrder() {
        val data = bytes(100_000, 1)
        val s = LiveSplice(tailBytes = 4_096)
        s.feed(data, 0, data.size)
        assertArrayEquals(data.copyOfRange(data.size - 4_096, data.size), s.needle())
        assertEquals(100_000L, s.run)
    }

    @Test fun remembersReadsSmallerAndLargerThanTheTail() {
        val data = bytes(10_000, 2)
        val s = LiveSplice(tailBytes = 1_000)
        s.remember(data, 0, 300)
        assertArrayEquals(data.copyOfRange(0, 300), s.needle())
        s.remember(data, 300, 2_500)
        s.remember(data, 2_800, 999)
        s.remember(data, 3_799, 1)
        assertArrayEquals(data.copyOfRange(2_800, 3_800), s.needle())
    }

    @Test fun findableNeedsAWholeTailOfVariedBytes() {
        val s = LiveSplice(tailBytes = 4_096)
        s.remember(bytes(4_000, 3), 0, 4_000)
        assertFalse("not a whole tail yet", s.findable())
        s.remember(bytes(4_096, 4), 0, 4_096)
        assertTrue(s.findable())
        s.remember(ByteArray(4_096) { 0xFF.toByte() }, 0, 4_096)
        assertFalse("filler", s.findable())
        val tables = Ts.packets(listOf(Ts.PAT, Ts.PMT, Ts.NULL), 30, Random(5))
        s.remember(tables, 0, tables.size)
        assertFalse("tables and filler repeat", s.findable())
    }

    // --- Finding it in the new connection ---

    @Test fun findsTheOldEndInTheNewConnectionsBurst() {
        val stream = bytes(600_000, 10)
        val s = LiveSplice(tailBytes = 8_192, windowBytes = 32_768)
        s.feed(stream, 0, 400_000)
        // The new connection starts 250 kB back: far more than the search window holds.
        val c = Chunks(stream, at = 150_000)
        assertEquals(LiveSplice.Outcome.FOUND, s.find(c::read, 10_000_000) { false })
        assertEquals(250_000L, s.again)
        assertEquals(0L, s.run)
        assertArrayEquals(stream.copyOfRange(400_000, stream.size), s.rest(c))
    }

    @Test fun findsItWhenItSpansTwoReads() {
        val stream = bytes(200_000, 11)
        for (most in listOf(1, 7, 100, 4_095, 4_096, 4_097, 50_000)) {
            val s = LiveSplice(tailBytes = 4_096, windowBytes = 16_384)
            s.feed(stream, 0, 150_000)
            val c = Chunks(stream, at = 120_000, random = Random(most), most = most)
            assertEquals("reads up to $most", LiveSplice.Outcome.FOUND, s.find(c::read, 1_000_000) { false })
            assertArrayEquals("reads up to $most", stream.copyOfRange(150_000, stream.size), s.rest(c))
        }
    }

    @Test fun anEndFoundAtTheLastByteReadLeavesNothingWaiting() {
        val stream = bytes(100_000, 12)
        val s = LiveSplice(tailBytes = 4_096)
        s.feed(stream, 0, 60_000)
        val burst = stream.copyOfRange(50_000, 60_000)
        var served = false
        val outcome = s.find({ b, off, _ ->
            if (served) -1 else { System.arraycopy(burst, 0, b, off, burst.size); served = true; burst.size }
        }, 1_000_000) { false }
        assertEquals(LiveSplice.Outcome.FOUND, outcome)
        assertEquals(0, s.takePending(ByteArray(10), 0, 10))
    }

    @Test fun aNewConnectionWithoutTheOldEndIsNotSpliced() {
        val s = LiveSplice(tailBytes = 4_096, windowBytes = 16_384)
        s.feed(bytes(50_000, 13), 0, 50_000)
        val other = Chunks(bytes(300_000, 14))
        assertEquals(LiveSplice.Outcome.TOO_MUCH, s.find(other::read, 200_000) { false })
        assertTrue(s.looked >= 200_000)
        assertEquals(0, s.takePending(ByteArray(10), 0, 10))
        val short = Chunks(bytes(30_000, 15))
        assertEquals(LiveSplice.Outcome.ENDED, s.find(short::read, 200_000) { false })
        var calls = 0
        assertEquals(LiveSplice.Outcome.TOO_SLOW, s.find(Chunks(bytes(300_000, 16))::read, 1_000_000) { ++calls > 3 })
    }

    /**
     * Held out: on bytes of two to four values (near matches everywhere), across reads of any size and a window
     * that slides at every read, the place found is always the first whole occurrence of the old end, as a plain
     * byte-by-byte search finds it.
     */
    @Test fun findsTheFirstOccurrenceAsAPlainSearchDoes() {
        for (seed in 0 until 300) {
            val r = Random(1_000 + seed)
            val kinds = 2 + r.nextInt(3)
            val stream = ByteArray(3_000 + r.nextInt(3_000)) { r.nextInt(kinds).toByte() }
            val tail = 8 + r.nextInt(40)
            val end = tail + r.nextInt(stream.size - tail)
            val from = r.nextInt(end - tail + 1)
            val s = LiveSplice(tailBytes = tail, windowBytes = 1 + r.nextInt(300))
            s.feed(stream, 0, end, r)
            val needle = stream.copyOfRange(end - tail, end)
            var first = -1
            for (i in from..stream.size - tail) {
                if ((0 until tail).all { stream[i + it] == needle[it] }) { first = i; break }
            }
            val c = Chunks(stream, at = from, random = r, most = 1 + r.nextInt(500))
            assertEquals("seed $seed", LiveSplice.Outcome.FOUND, s.find(c::read, Long.MAX_VALUE) { false })
            assertEquals("seed $seed", (first + tail - from).toLong(), s.again)
            assertArrayEquals("seed $seed", stream.copyOfRange(first + tail, stream.size), s.rest(c))
        }
    }

    /**
     * Held out: an MPEG-TS-like stream whose tables and filler repeat, ending just after a run of them. The old end is
     * found where it really is, not at an earlier run that looks the same.
     */
    @Test fun aTransportStreamIsSplicedAtItsRealPlace() {
        val random = Random(20)
        val kinds = (0 until 6_000).map { i ->
            when {
                i % 40 == 0 -> Ts.PAT
                i % 40 == 1 -> Ts.PMT
                i % 9 == 0 -> Ts.NULL
                i % 5 == 0 -> Ts.AUDIO
                else -> Ts.VIDEO
            }
        }
        val stream = Ts.packets(kinds, kinds.size, random)
        // The old connection ends 77 bytes into the packet after a PAT/PMT pair.
        val end = 4_000 * 188 + 2 * 188 + 77
        val s = LiveSplice()
        s.feed(stream, 0, end)
        assertTrue(s.findable())
        val c = Chunks(stream, at = 1_000 * 188)
        assertEquals(LiveSplice.Outcome.FOUND, s.find(c::read, 64L shl 20) { false })
        assertEquals((end - 1_000 * 188).toLong(), s.again)
        assertArrayEquals(stream.copyOfRange(end, stream.size), s.rest(c))
    }

    // --- Picking the stream up ---

    /**
     * A provider's live channel: a connection starts [burst] bytes behind the newest byte any connection was sent and
     * is ended by the provider after [perConnection] more (the last one at the end of [content]).
     */
    private class Provider(val content: ByteArray, val burst: Int, val perConnection: Int) : LiveRejoin.Feed {
        var opens = 0
        var newest = 0
        private var at = 0
        private var end = 0
        var refuse: Int? = null
        /** Whether a reopened connection fails as it is read. */
        var failNew = false
        /** What a reopened connection serves in place of the channel's (the provider restarted it). */
        var restartWith: ByteArray? = null
        /** Where in the channel the connection being read fails once (it times out or is reset), if anywhere. */
        var failAt: Int? = null
        /** Connections, by number (the first is 1), that send almost nothing, and how. */
        var dead: Map<Int, Dead> = emptyMap()
        /** The test's clock, moved on by a connection that trickles. */
        var clock: Clock? = null
        var onConnect: (() -> Unit)? = null
        var failure: IOException = java.net.SocketTimeoutException("timeout")
        private var src = content
        val random = Random(9)

        fun connect() {
            opens++
            onConnect?.invoke()
            if (opens > 1) restartWith?.let { src = it }
            at = maxOf(0, newest - burst)
            end = minOf(content.size, newest + perConnection)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (failNew && opens > 1) throw IOException("reset")
            when (dead[opens]) {
                Dead.ENDS -> return -1
                Dead.TIMES_OUT -> throw java.net.SocketTimeoutException("timeout")
                Dead.TRICKLES -> {
                    // A byte a second of the burst it should have sent at once.
                    clock!!.ms += 1_000
                    if (at >= end) return -1
                    buffer[offset] = src[at++]
                    return 1
                }
                null -> {}
            }
            if (at >= end || at >= src.size) return -1
            failAt?.let { if (at >= it) { failAt = null; throw failure } }
            val n = minOf(length, end - at, src.size - at, 1 + random.nextInt(9_000), (failAt ?: Int.MAX_VALUE) - at)
            System.arraycopy(src, at, buffer, offset, n)
            at += n
            if (at > newest) newest = at
            return n
        }

        override fun reopen() {
            refuse?.let { throw LiveRejoin.Refused(it) }
            if (newest >= content.size) throw LiveRejoin.Refused(404)
            connect()
        }
    }

    private class Clock(var ms: Long = 0L) {
        fun now(): Long = ms
    }

    private enum class Dead { ENDS, TIMES_OUT, TRICKLES }

    private fun rejoin(
        p: Provider,
        log: MutableList<String>,
        clock: Clock = Clock(),
        canceled: () -> Boolean = { false },
        // As on the TV's live player: far more loaded ahead than any pick-up takes.
        ahead: () -> Long = { 60_000L },
    ) =
        LiveRejoin(
            p, say = { log += it }, now = clock::now, canceled = canceled, ahead = ahead,
            splice = LiveSplice(tailBytes = 8_192, windowBytes = 65_536), minRunBytes = 50_000, littleBytes = 50_000,
        ).also { p.clock = clock }

    /** Reads [r] to its end (or [limit] bytes), the way the player's extractor does. */
    private fun readAll(r: LiveRejoin, limit: Int = Int.MAX_VALUE): ByteArray {
        val out = ByteArrayOutputStream()
        val b = ByteArray(9_400)
        while (out.size() < limit) {
            val n = r.read(b, 0, b.size)
            if (n < 0) break
            out.write(b, 0, n)
        }
        return out.toByteArray()
    }

    @Test fun theStreamGoesOnUnbrokenWhenTheProviderEndsIt() {
        val content = bytes(3_000_000, 30)
        val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        val got = readAll(r)
        assertArrayEquals("nothing twice, nothing missed", content, got)
        // Eight connections carried it; the ninth was refused at the channel's end, which then ended as before.
        assertEquals(8, p.opens)
        assertEquals(7, r.pickUps)
        assertEquals(7, log.count { "picked up on a new connection" in it })
        assertTrue(log.last(), log.last().contains("not picked up") && log.last().contains("HTTP 404"))
    }

    @Test fun aConnectionThatFailsMidwayIsPickedUpToo() {
        val content = bytes(2_000_000, 41)
        val p = Provider(content, burst = 300_000, perConnection = 3_000_000).apply { connect() }
        p.failAt = 700_000
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        val got = readAll(r)
        assertArrayEquals("nothing twice, nothing missed", content, got)
        assertEquals(1, r.pickUps)
        assertTrue(log[0], log[0].contains("failed after") && log[0].contains("SocketTimeoutException") &&
            log[0].contains("picked up on a new connection"))
    }

    @Test fun aFailureThatIsNotPickedUpIsThrownAsBefore() {
        val content = bytes(1_000_000, 42)
        val p = Provider(content, burst = 300_000, perConnection = 3_000_000).apply { connect() }
        val failure = IOException("reset")
        p.failAt = 400_000
        p.failure = failure
        p.refuse = 509
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        val b = ByteArray(9_400)
        var total = 0
        try {
            while (true) total += r.read(b, 0, b.size).also { check(it > 0) }
        } catch (e: IOException) {
            assertTrue("the provider's own failure", e === failure)
        }
        assertEquals(400_000, total)
        assertTrue(log.single(), log.single().contains("not picked up") && log.single().contains("HTTP 509"))
    }

    @Test fun aFailureBeforeTheStreamFlowedIsThrownAtOnce() {
        val content = bytes(1_000_000, 43)
        val p = Provider(content, burst = 300_000, perConnection = 3_000_000).apply { connect() }
        p.failAt = 1_000
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        try {
            readAll(r)
            fail("expected the failure")
        } catch (e: java.net.SocketTimeoutException) {
            // Too little had come to be found again: the failure is the player's to handle, as before.
        }
        assertEquals(1, p.opens)
        assertTrue(log.isEmpty())
    }

    @Test fun aFailedReadWhileCancelledIsNotPickedUp() {
        val content = bytes(1_000_000, 44)
        val p = Provider(content, burst = 300_000, perConnection = 3_000_000).apply { connect() }
        p.failAt = 500_000
        var cancel = false
        val r = rejoin(p, mutableListOf(), canceled = { cancel })
        r.opened(live = true)
        val b = ByteArray(9_400)
        var total = 0
        while (total < 500_000) total += r.read(b, 0, b.size)
        cancel = true
        try {
            r.read(b, 0, b.size)
            fail("expected the failure")
        } catch (e: java.net.SocketTimeoutException) {
            // Thrown as it was.
        }
        assertEquals(1, p.opens)
    }

    @Test fun aStreamThatIsNotLiveEndsAsBefore() {
        val content = bytes(500_000, 31)
        val p = Provider(content, burst = 100_000, perConnection = 200_000).apply { connect() }
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = false)
        assertEquals(200_000, readAll(r).size)
        assertEquals(1, p.opens)
        assertTrue(log.isEmpty())
    }

    @Test fun aRefusedNewConnectionEndsTheStreamAsBefore() {
        val content = bytes(500_000, 32)
        val p = Provider(content, burst = 100_000, perConnection = 200_000).apply { connect() }
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        p.refuse = 403
        assertEquals(200_000, readAll(r).size)
        assertEquals(1, log.size)
        assertTrue(log[0], log[0].contains("not picked up") && log[0].contains("HTTP 403"))
        // Ended means ended: reading on doesn't try again.
        assertEquals(-1, r.read(ByteArray(10), 0, 10))
        assertEquals(1, log.size)
    }

    @Test fun aRestartedChannelEndsAsBefore() {
        val content = bytes(500_000, 33)
        val p = Provider(content, burst = 100_000, perConnection = 200_000).apply { connect() }
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        p.restartWith = bytes(500_000, 34)
        val got = readAll(r)
        assertArrayEquals(content.copyOfRange(0, 200_000), got)
        assertTrue(log.single(), log.single().contains("not picked up"))
    }

    @Test fun aNewConnectionThatFailsEndsAsBefore() {
        val content = bytes(500_000, 35)
        val p = Provider(content, burst = 100_000, perConnection = 200_000).apply { connect() }
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        p.failNew = true
        assertArrayEquals(content.copyOfRange(0, 200_000), readAll(r))
        assertTrue(log.single(), log.single().contains("not picked up") && log.single().contains("IOException"))
    }

    @Test fun aProviderThatEndsEveryConnectionAtOnceIsLeftToEnd() {
        val content = bytes(500_000, 36)
        // Each new connection sends only its burst: nothing new, so picking up gains nothing.
        val p = Provider(content, burst = 100_000, perConnection = 0).apply { connect() }
        p.newest = 200_000
        p.connect()
        p.opens = 1
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        val got = readAll(r)
        assertArrayEquals(content.copyOfRange(100_000, 200_000), got)
        // The first end was picked up (the connection had carried enough), then two quick ones, then no more.
        assertEquals(4, p.opens)
        assertTrue(log.last(), log.last().contains("soon after each new connection"))
    }

    @Test fun aSlowSearchEndsAsBefore() {
        val content = bytes(2_000_000, 37)
        val p = Provider(content, burst = 900_000, perConnection = 1_000_000).apply { connect() }
        val log = mutableListOf<String>()
        val clock = Clock()
        val r = LiveRejoin(
            p, say = { log += it }, now = { clock.ms += 500; clock.ms }, canceled = { false },
            splice = LiveSplice(tailBytes = 8_192, windowBytes = 16_384), minRunBytes = 50_000, maxFindMs = 3_000,
        )
        r.opened(live = true)
        val got = readAll(r)
        assertArrayEquals(content.copyOfRange(0, 1_000_000), got)
        assertTrue(log.single(), log.single().contains("within 3 s"))
    }

    @Test fun aCancelWhileSearchingIsACancel() {
        val content = bytes(1_000_000, 38)
        val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
        var cancel = false
        val r = rejoin(p, mutableListOf(), canceled = { cancel })
        r.opened(live = true)
        val b = ByteArray(9_400)
        var total = 0
        while (total < 400_000) total += r.read(b, 0, b.size)
        cancel = true
        try {
            r.read(b, 0, b.size)
            fail("expected a cancel")
        } catch (e: InterruptedIOException) {
            // A cancel stays a cancel.
        }
    }

    @Test fun closingForgetsTheStream() {
        val content = bytes(500_000, 39)
        val p = Provider(content, burst = 100_000, perConnection = 200_000).apply { connect() }
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        readAll(r, limit = 100_000)
        r.closed()
        readAll(r)
        assertTrue(log.isEmpty())
        assertEquals(1, p.opens)
    }

    /** The channel handed on whole when its 2nd connection [how] sends almost nothing and the 3rd works. */
    private fun aDeadNewConnectionIsTriedOnceMore(how: Dead, seed: Int) {
        val content = bytes(3_000_000, seed)
        val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
        p.dead = mapOf(2 to how)
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        val got = readAll(r)
        assertArrayEquals("nothing twice, nothing missed", content, got)
        // One connection more than with none dead (theStreamGoesOnUnbrokenWhenTheProviderEndsIt): the dead one.
        assertEquals(9, p.opens)
        assertEquals(7, r.pickUps)
        val first = log.first()
        assertTrue(first, first.contains("picked up on a new connection") && first.contains("sent almost nothing"))
        assertEquals(1, log.count { "almost nothing" in it })
    }

    @Test fun aNewConnectionThatEndsAtOnceIsTriedOnceMore() = aDeadNewConnectionIsTriedOnceMore(Dead.ENDS, 50)

    @Test fun aNewConnectionThatTimesOutIsTriedOnceMore() = aDeadNewConnectionIsTriedOnceMore(Dead.TIMES_OUT, 51)

    @Test fun aNewConnectionThatTricklesIsTriedOnceMore() = aDeadNewConnectionIsTriedOnceMore(Dead.TRICKLES, 52)

    @Test fun aSecondDeadConnectionEndsTheStreamAsBefore() {
        val content = bytes(1_000_000, 53)
        val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
        p.dead = mapOf(2 to Dead.TRICKLES, 3 to Dead.ENDS)
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        assertArrayEquals(content.copyOfRange(0, 400_000), readAll(r))
        // Tried once more, not again.
        assertEquals(3, p.opens)
        val line = log.single()
        assertTrue(line, line.contains("not picked up") && line.contains("sent almost nothing") && line.contains("before its end"))
        assertEquals(-1, r.read(ByteArray(10), 0, 10))
        assertEquals(3, p.opens)
    }

    @Test fun aNewConnectionThatSentPlentyWithoutTheEndIsNotTriedAgain() {
        // The provider restarted the channel: the new connection sends plenty, none of it the old end.
        val content = bytes(1_000_000, 54)
        val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
        p.restartWith = bytes(1_000_000, 55)
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        assertArrayEquals(content.copyOfRange(0, 400_000), readAll(r))
        assertEquals(2, p.opens)
        val line = log.single()
        assertTrue(line, line.contains("not picked up") && !line.contains("almost nothing"))
    }

    @Test fun aCancelWhileTryingOnceMoreIsACancel() {
        val content = bytes(1_000_000, 56)
        val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
        p.dead = mapOf(2 to Dead.TIMES_OUT)
        var cancel = false
        p.onConnect = { if (p.opens == 3) cancel = true }
        val r = rejoin(p, mutableListOf(), canceled = { cancel })
        r.opened(live = true)
        try {
            readAll(r)
            fail("expected a cancel")
        } catch (e: InterruptedIOException) {
            // A cancel stays a cancel, and nothing more is opened.
        }
        assertEquals(3, p.opens)
    }

    @Test fun aSecondTryIsMadeOnlyWithRoomInWhatsLoadedAhead() {
        // 1 s is kept in hand and a try needs 2 s at least: with 2.999 s loaded ahead there's no second try.
        for ((ahead, opens) in listOf(2_999L to 2, 3_000L to 4)) {
            val content = bytes(1_000_000, 57)
            val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
            p.dead = mapOf(2 to Dead.ENDS)
            val log = mutableListOf<String>()
            val r = rejoin(p, log, ahead = { ahead })
            r.opened(live = true)
            val got = readAll(r)
            assertEquals("$ahead ms loaded ahead: $log", opens, p.opens)
            if (opens == 2) {
                assertArrayEquals(content.copyOfRange(0, 400_000), got)
                val line = log.single()
                assertTrue(line, line.contains("not picked up") && line.contains("before its end") && line.contains("not tried again"))
            } else {
                assertArrayEquals(content, got)
                assertTrue(log.first(), log.first().contains("sent almost nothing"))
            }
        }
    }

    @Test fun aSecondTryGivesUpBeforeWhatsLoadedAheadRunsOut() {
        val content = bytes(1_000_000, 58)
        val p = Provider(content, burst = 300_000, perConnection = 400_000).apply { connect() }
        p.dead = mapOf(2 to Dead.TRICKLES, 3 to Dead.TRICKLES)
        val clock = Clock()
        val log = mutableListOf<String>()
        val at = mutableListOf<Long>()
        // The provider ends the stream at 0 with 13 s loaded ahead. The first new connection trickles for its 8 s,
        // leaving 5 s: the second may take 4 s of them, not 8.
        val r = LiveRejoin(
            p, say = { log += it; at += clock.ms }, now = clock::now, canceled = { false }, ahead = { 13_000L - clock.ms },
            splice = LiveSplice(tailBytes = 8_192, windowBytes = 65_536), minRunBytes = 50_000, littleBytes = 50_000,
        ).also { p.clock = clock }
        r.opened(live = true)
        assertArrayEquals(content.copyOfRange(0, 400_000), readAll(r))
        assertEquals(3, p.opens)
        val line = log.single()
        assertTrue(line, line.contains("not picked up") && line.contains("sent almost nothing"))
        // Left to end 1 s before what's loaded ahead runs out: the player plays that out and reconnects when it
        // would have anyway.
        assertEquals(12_000L, at.single())
    }

    /**
     * Held out: providers that end each connection, with anything from nothing to 20 s loaded ahead each time, some of
     * whose new connections send almost nothing (they end at once, time out or trickle). Whatever comes, the channel is
     * handed on unbroken; a second try is made only with room for it in what's loaded ahead, and it's over (found or
     * left to end) before that runs out, so the player never reconnects later than it would have without it.
     */
    @Test fun aSecondTryNeverOutlastsWhatsLoadedAhead() {
        var tried = 0
        var noRoom = 0
        repeat(150) { seed ->
            val random = Random(5_000 + seed)
            val size = 600_000 + random.nextInt(1_400_000)
            val content = bytes(size, 6_000 + seed)
            val p = Provider(content, burst = 60_000 + random.nextInt(240_000), perConnection = 80_000 + random.nextInt(320_000))
            p.connect()
            val dead = mutableMapOf<Int, Dead>()
            for (n in 2..80) if (random.nextInt(4) == 0) dead[n] = Dead.values()[random.nextInt(3)]
            p.dead = dead
            val clock = Clock()
            // Time moves only while a new connection trickles, so each pick-up starts when the last one was over:
            // what's loaded ahead is set afresh then, and runs down as the clock moves.
            var aheadUntil = random.nextLong(20_000)
            val said = mutableListOf<Triple<String, Long, Long>>()
            val r = LiveRejoin(
                p, say = { said += Triple(it, clock.ms, aheadUntil); aheadUntil = clock.ms + random.nextLong(20_000) },
                now = clock::now, canceled = { false }, ahead = { maxOf(0L, aheadUntil - clock.ms) },
                splice = LiveSplice(tailBytes = 8_192, windowBytes = 65_536), minRunBytes = 50_000, littleBytes = 50_000,
            ).also { p.clock = clock }
            r.opened(live = true)
            val got = readAll(r)
            val what = "seed $seed: ${got.size} of $size bytes, ${p.opens} connections, $said"
            assertArrayEquals(what, content.copyOfRange(0, got.size), got)
            for ((line, t, until) in said) {
                if ("after one that sent almost nothing" in line) {
                    tried++
                    // Over before what's loaded ahead runs out: the 1 s kept in hand covers a read under way when the
                    // try's time is up (here a trickle's byte a second).
                    assertTrue("$what: $line at $t", t <= until)
                }
                if ("not tried again" in line) {
                    noRoom++
                    assertTrue("$what: $line at $t", until - t - LiveRejoin.AHEAD_SPARE_MS < LiveRejoin.MIN_TRY_MS)
                }
            }
            val twoInARow = (2 until p.opens).any { it in dead && it + 1 in dead }
            if (!twoInARow && said.none { "not tried again" in it.first }) assertEquals(what, size, got.size)
        }
        assertTrue("second tries made: $tried", tried > 20)
        assertTrue("second tries left out for want of room: $noRoom", noRoom > 20)
    }

    /**
     * Held out: providers that end each connection, some of whose new connections send almost nothing (they end at
     * once, time out or trickle). Whatever comes, what is handed on is the channel from its start, nothing twice and
     * nothing missed; it ends early only when two new connections in a row were dead, and a dead one is tried once
     * more at most.
     */
    @Test fun anyProviderWithDeadNewConnectionsStillHandsOnTheChannelUnbroken() {
        repeat(150) { seed ->
            val random = Random(1_000 + seed)
            val size = 600_000 + random.nextInt(1_400_000)
            val content = bytes(size, 2_000 + seed)
            val burst = 60_000 + random.nextInt(240_000)
            val per = 80_000 + random.nextInt(320_000)
            val p = Provider(content, burst = burst, perConnection = per).apply { connect() }
            val dead = mutableMapOf<Int, Dead>()
            for (n in 2..80) if (random.nextInt(5) == 0) dead[n] = Dead.values()[random.nextInt(3)]
            p.dead = dead
            val log = mutableListOf<String>()
            val r = rejoin(p, log)
            r.opened(live = true)
            val got = readAll(r)
            val what = "seed $seed: ${got.size} of $size bytes, ${p.opens} connections, $log"
            assertArrayEquals(what, content.copyOfRange(0, got.size), got)
            // Where two new connections in a row were dead the stream may end there; otherwise it reached the end.
            val twoInARow = (2 until p.opens).any { it in dead && it + 1 in dead }
            if (!twoInARow) assertEquals(what, size, got.size)
            // Every dead connection was followed by one more try at most: never three opens for one pick-up.
            assertTrue(what, log.none { "almost nothing" in it && "not picked up" in it } || twoInARow)
        }
    }

    @Test fun speaksMedia3sValues() {
        assertEquals(C.RESULT_END_OF_INPUT, LiveRejoin.END)
        assertEquals(-1, C.LENGTH_UNSET)
    }

    @Test fun onlyAWholeLiveStreamOfThePlayersOwnLoaderIsPickedUp() {
        assertTrue(LiveRejoin.mayPickUp(position = 0, requestedLength = -1, openedLength = -1, progressive = true))
        assertFalse("a file of known length", LiveRejoin.mayPickUp(0, -1, 5_000_000, true))
        assertFalse("from a position", LiveRejoin.mayPickUp(1_000, -1, -1, true))
        assertFalse("a bounded request", LiveRejoin.mayPickUp(0, 1_000, -1, true))
        assertFalse("an HLS or DASH piece", LiveRejoin.mayPickUp(0, -1, -1, false))
    }

    @Test fun theLogNamesNoAddress() {
        val content = bytes(1_000_000, 40)
        val p = Provider(content, burst = 200_000, perConnection = 300_000).apply { connect() }
        val log = mutableListOf<String>()
        val r = rejoin(p, log)
        r.opened(live = true)
        readAll(r)
        assertTrue(log.isNotEmpty())
        for (line in log) assertFalse(line, Regex("://|\\d+\\.\\d+\\.\\d+\\.\\d+").containsMatchIn(line))
    }

    /** MPEG-TS-like packets: tables and filler repeat byte for byte (but for the counter), pictures and sound don't. */
    private object Ts {
        const val PAT = 0
        const val PMT = 1
        const val NULL = 2
        const val VIDEO = 3
        const val AUDIO = 4

        fun packets(kinds: List<Int>, count: Int, random: Random): ByteArray {
            val out = ByteArray(count * 188)
            val counters = IntArray(5)
            for (i in 0 until count) {
                val kind = kinds[i % kinds.size]
                val p = i * 188
                val pid = when (kind) { PAT -> 0; PMT -> 0x1000; NULL -> 0x1FFF; VIDEO -> 0x100; else -> 0x101 }
                out[p] = 0x47
                out[p + 1] = (pid shr 8).toByte()
                out[p + 2] = pid.toByte()
                out[p + 3] = (0x10 or (if (kind == NULL) 0 else counters[kind])).toByte()
                counters[kind] = (counters[kind] + 1) and 0xF
                when (kind) {
                    PAT, PMT -> {
                        val table = if (kind == PAT) byteArrayOf(0, 0, -80, 13, 0, 1, -63, 0, 0, 0, 1, -16, 0, 42, 17, 99, 7)
                        else byteArrayOf(0, 2, -80, 23, 0, 1, -63, 0, 0, -31, 0, -16, 0, 36, -31, 0, -16, 0, 15, -31, 1, -16, 0, 5, 6, 7, 8)
                        System.arraycopy(table, 0, out, p + 4, table.size)
                        for (j in p + 4 + table.size until p + 188) out[j] = 0xFF.toByte()
                    }
                    NULL -> for (j in p + 4 until p + 188) out[j] = 0xFF.toByte()
                    else -> random.nextBytes(out, p + 4, p + 188)
                }
            }
            return out
        }
    }
}
