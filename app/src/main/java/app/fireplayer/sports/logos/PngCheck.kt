package app.fireplayer.sports.logos

import java.io.Closeable
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** How large a picture is, px. */
data class PngSize(val w: Int, val h: Int)

/**
 * Whether some bytes are a whole, sound PNG picture of a size a logo may have: the sum of each of its parts is checked
 * and its rows are unpacked once, a piece at a time, so that nothing broken, cut off or made to be huge is kept.
 */
class PngCheck : Closeable {
    private val inflater = Inflater()
    private val rows = ByteArray(32 * 1024)

    /** The size of the picture in the first [n] bytes of [data]; null when it isn't one. */
    fun size(data: ByteArray, n: Int): PngSize? = try {
        look(data, n)
    } catch (e: DataFormatException) {
        null
    }

    private fun look(d: ByteArray, n: Int): PngSize? {
        if (n < SIGN.size || SIGN.indices.any { d[it] != SIGN[it] }) return null
        inflater.reset()
        var at = SIGN.size
        var size: PngSize? = null
        var picture: Rows? = null
        var palette = false
        var wantsPalette = false
        while (at + 12 <= n) {
            val length = int(d, at)
            if (length < 0 || length > n - at - 12) return null
            val type = int(d, at + 4)
            val body = at + 8
            if (CRC32().apply { update(d, at + 4, length + 4) }.value.toInt() != int(d, body + length)) return null
            if (size == null && type != IHDR) return null
            when (type) {
                IHDR -> {
                    if (size != null || length != 13) return null
                    val w = int(d, body)
                    val h = int(d, body + 4)
                    val depth = d[body + 8].toInt()
                    val color = d[body + 9].toInt()
                    if (w !in 1..MOST_SIDE || h !in 1..MOST_SIDE || d[body + 10].toInt() != 0 || d[body + 11].toInt() != 0 || d[body + 12] !in 0..1) return null
                    val bits = (DEPTHS[color]?.takeIf { depth in it } ?: return null).let { depth * CHANNELS.getValue(color) }
                    size = PngSize(w, h)
                    wantsPalette = color == PALETTE
                    picture = Rows(w, h, bits, laced = d[body + 12].toInt() == 1)
                }
                PLTE -> palette = true
                IDAT -> if ((wantsPalette && !palette) || !unpack(d, body, length, picture!!)) return null
                IEND -> return size.takeIf { picture!!.left == 0 }
            }
            at = body + length + 4
        }
        return null
    }

    /** One part of the picture's rows; false when they can't be a picture's. */
    private fun unpack(d: ByteArray, at: Int, n: Int, into: Rows): Boolean {
        inflater.setInput(d, at, n)
        while (into.left > 0) {
            val got = inflater.inflate(rows)
            if (got == 0) return !inflater.finished() && !inflater.needsDictionary()
            if (!into.take(rows, got)) return false
        }
        return true
    }

    /** What the rows unpack to: each begins with one byte, how it was filtered; an interlaced picture is seven smaller ones. */
    private class Rows(w: Int, h: Int, bits: Int, laced: Boolean) {
        private val parts: List<IntArray> = (if (!laced) listOf(intArrayOf(w, h)) else LACED.map { (x, y, dx, dy) -> intArrayOf((w - x + dx - 1) / dx, (h - y + dy - 1) / dy) })
            .filter { it[0] > 0 && it[1] > 0 }.map { (pw, ph) -> intArrayOf((pw * bits + 7) / 8 + 1, ph) }
        private var part = 0
        /** Rows to come, in all; and before the row being read ends, its bytes. */
        var left = parts.sumOf { it[1] }
            private set
        private var inPart = parts[0][1]
        private var toEnd = 0

        fun take(data: ByteArray, n: Int): Boolean {
            var at = 0
            while (at < n && left > 0) {
                if (toEnd == 0) {
                    if (data[at] !in 0..4) return false
                    toEnd = parts[part][0]
                }
                val k = minOf(toEnd, n - at)
                at += k
                toEnd -= k
                if (toEnd == 0) {
                    left--
                    if (--inPart == 0 && left > 0) inPart = parts[++part][1]
                }
            }
            return true
        }
    }

    override fun close() = inflater.end()

    companion object {
        /** A logo's most, px each way. */
        const val MOST_SIDE = 4096

        private val SIGN = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private const val IHDR = 0x49484452
        private const val PLTE = 0x504C5445
        private const val IDAT = 0x49444154
        private const val IEND = 0x49454E44
        private const val PALETTE = 3
        private val DEPTHS = mapOf(0 to setOf(1, 2, 4, 8, 16), 2 to setOf(8, 16), PALETTE to setOf(1, 2, 4, 8), 4 to setOf(8, 16), 6 to setOf(8, 16))
        private val CHANNELS = mapOf(0 to 1, 2 to 3, PALETTE to 1, 4 to 2, 6 to 4)
        /** An interlaced picture's seven: where each begins, across and down, and its steps. */
        private val LACED = listOf(
            intArrayOf(0, 0, 8, 8), intArrayOf(4, 0, 8, 8), intArrayOf(0, 4, 4, 8), intArrayOf(2, 0, 4, 4),
            intArrayOf(0, 2, 2, 4), intArrayOf(1, 0, 2, 2), intArrayOf(0, 1, 1, 2),
        )

        private fun int(d: ByteArray, at: Int): Int =
            (d[at].toInt() and 0xFF shl 24) or (d[at + 1].toInt() and 0xFF shl 16) or (d[at + 2].toInt() and 0xFF shl 8) or (d[at + 3].toInt() and 0xFF)
    }
}
