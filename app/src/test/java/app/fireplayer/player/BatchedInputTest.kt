package app.fireplayer.player

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.extractor.DefaultExtractorInput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.EOFException
import kotlin.random.Random

class BatchedInputTest {

    private val bytes = Random(7).nextBytes(100_000)

    /** A connection to the bytes opened at [from]. */
    private fun input(from: Int = 0): DefaultExtractorInput {
        var at = from
        // Hands out at most a few bytes at a time, as a network read may.
        val source = DataReader { buffer, offset, length ->
            if (at >= bytes.size) return@DataReader C.RESULT_END_OF_INPUT
            val n = minOf(length, bytes.size - at, 3000)
            System.arraycopy(bytes, at, buffer, offset, n)
            at += n
            n
        }
        return DefaultExtractorInput(source, from.toLong(), bytes.size.toLong())
    }

    @Test fun tinyReadsAndSkipsGiveTheSameBytesAndPositions() {
        val base = input()
        val batched = BatchedInput(base)
        val random = Random(1)
        var at = 0
        while (at < 90_000) {
            when (random.nextInt(4)) {
                0 -> {
                    val n = random.nextInt(1, 9)
                    val out = ByteArray(n)
                    batched.readFully(out, 0, n)
                    assertArrayEquals(bytes.copyOfRange(at, at + n), out)
                    at += n
                }
                1 -> {
                    val n = random.nextInt(1, 40)
                    batched.skipFully(n)
                    at += n
                }
                2 -> {
                    val out = ByteArray(3)
                    val n = batched.read(out, 0, 3)
                    assertArrayEquals(bytes.copyOfRange(at, at + n), out.copyOf(n))
                    at += n
                }
                else -> {
                    // A long skip, past more than one piece.
                    if (random.nextInt(50) == 0) {
                        batched.skipFully(40_000.coerceAtMost(90_000 - at))
                        at += 40_000.coerceAtMost(90_000 - at)
                    }
                }
            }
            assertEquals(at.toLong(), batched.position)
        }
        batched.finish()
        // Base is left exactly where the reads got to, and reads on from there.
        assertEquals(at.toLong(), base.position)
        val next = ByteArray(10)
        base.readFully(next, 0, 10)
        assertArrayEquals(bytes.copyOfRange(at, at + 10), next)
    }

    @Test fun aPeekHandsEverythingToBase() {
        val base = input()
        val batched = BatchedInput(base)
        val out = ByteArray(5)
        batched.readFully(out, 0, 5)
        val peeked = ByteArray(4)
        batched.peekFully(peeked, 0, 4)
        assertArrayEquals(bytes.copyOfRange(5, 9), peeked)
        assertEquals(5L, base.position)
        batched.readFully(out, 0, 5)
        assertArrayEquals(bytes.copyOfRange(5, 10), out)
        assertEquals(10L, base.position)
    }

    @Test fun theEndIsTheEnd() {
        val base = input()
        val batched = BatchedInput(base)
        batched.skipFully(bytes.size - 2)
        val out = ByteArray(2)
        batched.readFully(out, 0, 2)
        assertFalse(batched.readFully(out, 0, 2, true))
        assertEquals(C.RESULT_END_OF_INPUT, batched.read(out, 0, 2))
        val threw = try { BatchedInput(input()).apply { skipFully(bytes.size - 1) }.readFully(out, 0, 2); false } catch (e: EOFException) { true }
        assertEquals(true, threw)
    }

    @Test fun oneRestartedForEachReadHandsOutWhatANewOneWould() {
        // As the MKV reader uses it near the end of a file: started again for each read and finished after it, on the
        // same connection or a new one; one read went straight to the connection (a peek), one to the end of the file.
        val first = input()
        val batched = BatchedInput(first)
        val out = ByteArray(50)
        batched.readFully(out, 0, 10)
        batched.finish()
        assertEquals(10L, first.position)
        batched.restart(first)
        batched.readFully(out, 0, 20)
        assertArrayEquals(bytes.copyOfRange(10, 30), out.copyOf(20))
        batched.peekFully(out, 0, 4)
        assertArrayEquals(bytes.copyOfRange(30, 34), out.copyOf(4))
        batched.finish()
        assertEquals(30L, first.position)
        // Handed out of a piece again, not straight from the connection: taken from it only when finished.
        batched.restart(first)
        batched.readFully(out, 0, 3)
        assertArrayEquals(bytes.copyOfRange(30, 33), out.copyOf(3))
        assertEquals(30L, first.position)
        batched.finish()
        assertEquals(33L, first.position)
        // To the end of the file, on a new connection...
        val end = input(bytes.size - 5)
        batched.restart(end)
        batched.readFully(out, 0, 5)
        assertArrayEquals(bytes.copyOfRange(bytes.size - 5, bytes.size), out.copyOf(5))
        assertFalse(batched.readFully(out, 0, 1, true))
        batched.finish()
        // ...then back on another, after a jump: read on from there, across pieces.
        val back = input(1_000)
        batched.restart(back)
        batched.readFully(out, 0, 50)
        assertArrayEquals(bytes.copyOfRange(1_000, 1_050), out)
        batched.skipFully(40_000)
        batched.readFully(out, 0, 10)
        assertArrayEquals(bytes.copyOfRange(41_050, 41_060), out.copyOf(10))
        batched.finish()
        assertEquals(41_060L, back.position)
    }

    @Test fun aReadThatFailsLeavesBaseWhereItWas() {
        var at = 0
        var failAt = Int.MAX_VALUE
        // A connection that drops at byte failAt
        val source = DataReader { buffer, offset, length ->
            if (at >= bytes.size) return@DataReader C.RESULT_END_OF_INPUT
            if (at >= failAt) throw java.io.IOException("dropped")
            val n = minOf(length, bytes.size - at, 3000, failAt - at)
            System.arraycopy(bytes, at, buffer, offset, n)
            at += n
            n
        }
        val base = DefaultExtractorInput(source, 0, bytes.size.toLong())
        val batched = BatchedInput(base)
        val small = ByteArray(10)
        batched.readFully(small, 0, 10)
        failAt = 10 + BatchedInput.CHUNK / 2   // inside the next read
        val big = ByteArray(BatchedInput.CHUNK)
        val threw = try { batched.readFully(big, 0, big.size); false } catch (e: java.io.IOException) { true }
        assertEquals(true, threw)
        batched.finish()
        // Only what was really handed out is taken: the failed read is tried again from its start
        assertEquals(10L, base.position)
        // The player tries again on a new connection from there, and reads what was meant
        var at2 = base.position.toInt()
        val again = DefaultExtractorInput(DataReader { buffer, offset, length ->
            val n = minOf(length, bytes.size - at2, 3000)
            if (n <= 0) return@DataReader C.RESULT_END_OF_INPUT
            System.arraycopy(bytes, at2, buffer, offset, n)
            at2 += n
            n
        }, base.position, bytes.size.toLong())
        BatchedInput(again).readFully(big, 0, big.size)
        assertArrayEquals(bytes.copyOfRange(10, 10 + big.size), big)
    }
}
