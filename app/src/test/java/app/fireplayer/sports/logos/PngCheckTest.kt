package app.fireplayer.sports.logos

import app.fireplayer.sports.logos.Packs.deflated
import app.fireplayer.sports.logos.Packs.head
import app.fireplayer.sports.logos.Packs.part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PngCheckTest {

    private val check = PngCheck()
    private fun size(data: ByteArray) = check.size(data, data.size)
    private fun picture(head: ByteArray, raw: ByteArray, vararg before: ByteArray) =
        before.fold(Packs.SIGN + head) { a, b -> a + b } + part("IDAT", deflated(raw)) + part("IEND", ByteArray(0))

    @Test fun soundPictures() {
        assertEquals(PngSize(10, 4), size(Packs.png(10, 4)))
        assertEquals(PngSize(500, 500), size(Packs.png(500, 500)))
        // One after another with the same checker, whatever the last one was.
        assertNull(size(Packs.png(10, 4).copyOf(80)))
        assertEquals(PngSize(10, 4), size(Packs.png(10, 4)))
        // Its rows in many parts, a part with nothing in it, and something of a tool's own among them.
        val rows = deflated(ByteArray(4 * 41))
        val parts = rows.toList().chunked(3).fold(ByteArray(0)) { a, b -> a + part("IDAT", b.toByteArray()) }
        assertEquals(PngSize(10, 4), size(Packs.SIGN + head(10, 4) + part("tEXt", "Title\u0000x".toByteArray()) + part("IDAT", ByteArray(0)) + parts + part("IEND", ByteArray(0))))
    }

    @Test fun everyKindOfPixel() {
        // Gray, a palette, colors, with and without see-through: each row's bytes as its depth has them, and one more.
        assertEquals(PngSize(9, 3), size(picture(head(9, 3, depth = 1, color = 0), ByteArray(3 * 3))))
        assertEquals(PngSize(9, 3), size(picture(head(9, 3, depth = 16, color = 6), ByteArray(3 * 73))))
        assertEquals(PngSize(9, 3), size(picture(head(9, 3, depth = 8, color = 2), ByteArray(3 * 28))))
        assertEquals(PngSize(9, 3), size(picture(head(9, 3, depth = 4, color = 3), ByteArray(3 * 6), part("PLTE", ByteArray(48)))))
        // A palette's picture without the palette; kinds there are none of.
        assertNull(size(picture(head(9, 3, depth = 4, color = 3), ByteArray(3 * 6))))
        assertNull(size(picture(head(9, 3, depth = 3, color = 0), ByteArray(3 * 5))))
        assertNull(size(picture(head(9, 3, depth = 8, color = 5), ByteArray(3 * 28))))
        assertNull(size(picture(head(9, 3, depth = 4, color = 6), ByteArray(3 * 19))))
    }

    @Test fun interlacedPictures() {
        // 5 x 5 in seven passes: 1, 1, 2 x 1, 1 x 2, 3 x 1, 2 x 3 and 5 x 2 pixels.
        val rows = listOf(1 to 1, 1 to 1, 2 to 1, 1 to 2, 3 to 1, 2 to 3, 5 to 2).filter { it.first > 0 }.sumOf { (w, h) -> (w * 4 + 1) * h }
        assertEquals(PngSize(5, 5), size(picture(head(5, 5, laced = 1), ByteArray(rows))))
        assertNull(size(picture(head(5, 5, laced = 1), ByteArray(rows - 1))))
        // A single pixel has only the first.
        assertEquals(PngSize(1, 1), size(picture(head(1, 1, laced = 1), ByteArray(5))))
        assertNull(size(picture(head(5, 5, laced = 2), ByteArray(rows))))
    }

    @Test fun brokenOnes() {
        val good = Packs.png(20, 20)
        // Anywhere cut off, or with any one of its bytes changed.
        for (n in 0 until good.size) assertNull("cut at $n", size(good.copyOf(n)))
        for (i in good.indices) assertNull("byte $i", size(good.copyOf().also { it[i] = (it[i] + 1).toByte() }))
        // Too few rows, a row of no known kind, no rows, no end; rows that aren't packed at all.
        assertNull(size(Packs.png(20, 20, rows = 19)))
        assertNull(size(picture(head(2, 2), ByteArray(18) { 9 })))
        assertNull(size(Packs.SIGN + head(20, 20) + part("IEND", ByteArray(0))))
        assertNull(size(Packs.SIGN + head(20, 20) + part("IDAT", deflated(ByteArray(20 * 81)))))
        assertNull(size(Packs.SIGN + head(20, 20) + part("IDAT", ByteArray(400)) + part("IEND", ByteArray(0))))
        // Something else than its own head comes first, or it has two.
        assertNull(size(Packs.SIGN + part("tEXt", ByteArray(3)) + head(2, 2) + part("IDAT", deflated(ByteArray(18))) + part("IEND", ByteArray(0))))
        assertNull(size(picture(head(2, 2), ByteArray(18), head(2, 2))))
    }

    @Test fun otherFilesAndHugeOnes() {
        assertNull(size(ByteArray(0)))
        assertNull(size("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()))
        assertNull(size(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(100)))
        assertNull(size("<!doctype html><script>alert(1)</script>".toByteArray()))
        assertNull(size(picture(head(PngCheck.MOST_SIDE + 1, 1), ByteArray(4 * (PngCheck.MOST_SIDE + 1) + 1))))
        assertNull(size(picture(head(0, 5), ByteArray(5))))
        assertNull(size(picture(head(-1, 5), ByteArray(5))))
        // Said to be small but unpacking to far more: only what a picture that size has is ever looked at.
        assertEquals(PngSize(2, 2), size(picture(head(2, 2), ByteArray(40 shl 20))))
    }
}
