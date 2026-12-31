package app.fireplayer.subs

import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A picture subtitle while it waits: only what is drawn of it is kept, and what is read is the same. */
class WordPictureTest {

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    /** What text recognition was given before only the drawn part was kept. */
    private fun whole(pixels: IntArray, w: Int, h: Int): Triple<ByteArray, Int, Int> {
        val grey = IntArray(w * h) {
            val p = pixels[it]
            255 - ((((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8) * (p ushr 24) / 255
        }
        val halve = h > 120
        val double = h < 50
        val sw = if (halve) w / 2 else if (double) w * 2 else w
        val sh = if (halve) h / 2 else if (double) h * 2 else h
        val outW = (sw + 33) and 1.inv()
        val outH = (sh + 33) and 1.inv()
        val nv21 = ByteArray(outW * outH * 3 / 2) { if (it < outW * outH) -1 else 0x80.toByte() }
        for (y in 0 until sh) for (x in 0 until sw) {
            val i = 2 * y * w + 2 * x
            nv21[(16 + y) * outW + 16 + x] = when {
                halve -> (grey[i] + grey[i + 1] + grey[i + w] + grey[i + w + 1]) / 4
                double -> grey[(y / 2) * w + x / 2]
                else -> grey[y * w + x]
            }.toByte()
        }
        return Triple(nv21, outW, outH)
    }

    @Test
    fun `text recognition is given the same picture as ever`() {
        val random = java.util.Random(7)
        for (h in listOf(31, 48, 49, 50, 77, 120, 121, 122, 143)) for (w in listOf(60, 91)) {
            // Something in the middle, more or less see-through, and nothing around it.
            val left = random.nextInt(9)
            val top = random.nextInt(9)
            val pixels = IntArray(w * h) { if (it % w < left || it / w < top || it % w > w - 4 || it / w > h - 6) 0 else random.nextInt() }
            val (nv21, width, height) = whole(pixels, w, h)
            val picture = WordPicture.of(pixels, w, h, 1080)
            val page = picture.page()
            assertEquals(width, page.width)
            assertEquals(height, page.height)
            assertArrayEquals("$w x $h", nv21, page.nv21)
            assertEquals(if (h > 120) 2.0 else if (h < 50) .5 else 1.0, page.scale, 0.0)
        }
    }

    /** White letters with a black edge in the middle of a much larger picture. */
    private fun drawn(letters: Int, edge: Int, w: Int = 100, h: Int = 60): IntArray = IntArray(w * h) {
        val x = it % w
        val y = it / w
        when {
            x in 20..39 && y in 15..34 -> letters
            x in 18..41 && y in 13..36 -> edge
            else -> 0
        }
    }

    @Test
    fun `only what is drawn is kept`() {
        val picture = WordPicture.of(drawn(white, black), 100, 60, 1080)
        assertEquals(18, picture.left)
        assertEquals(13, picture.top)
        val ink = picture.ink()!!
        assertEquals(24, ink.width)
        assertEquals(24, ink.height)
        for (y in 0 until 24) for (x in 0 until 24) {
            assertEquals("$x,$y", if (x in 2..21 && y in 2..21) 255 else 0, ink.dots[y * 24 + x].toInt() and 0xFF)
        }
        // A byte for each dot of it, and a bit.
        assertEquals(24 * 24 + 24 * 24 / 8, picture.bytes)
    }

    @Test
    fun `one that is only coming on is as easy to read`() {
        val full = WordPicture.of(drawn(white, black), 100, 60, 1080).ink()!!
        for (cover in listOf(0x28, 0x60, 0xC0)) {
            val faint = WordPicture.of(drawn((cover shl 24) or 0xFFFFFF, cover shl 24), 100, 60, 1080)
            // Its edge can't be told from nothing, so it's a little smaller.
            val ink = faint.ink()!!
            for (y in 15..34) for (x in 20..39) {
                val at = ink.dots[(y - faint.top) * ink.width + x - faint.left].toInt() and 0xFF
                assertTrue("$cover: $at", abs(at - (full.dots[(y - 13) * 24 + x - 18].toInt() and 0xFF)) < 8)
            }
        }
        // Hardly there yet: it's read when there's more of it.
        val gone = WordPicture.of(drawn(0x14FFFFFF, 0x14000000), 100, 60, 1080)
        assertNull(gone.ink())
        assertNull(gone.ink(dark = true))
    }

    @Test
    fun `yellow, grey and blue letters are letters`() {
        for (colour in listOf(0xFFFFFF00, 0xFF808080, 0xFF0000FF, 0xFFFF0000)) {
            val ink = WordPicture.of(drawn(colour.toInt(), black), 100, 60, 1080).ink()
            assertNotNull(ink)
            assertTrue((ink!!.dots[5 * 24 + 5].toInt() and 0xFF) >= 245)
            assertEquals(0, ink.dots[0].toInt())
        }
    }

    @Test
    fun `dark letters on white show the other way round`() {
        val ink = WordPicture.of(drawn(black, white), 100, 60, 1080).ink(dark = true)!!
        assertEquals(255, ink.dots[5 * 24 + 5].toInt() and 0xFF)
        assertEquals(0, ink.dots[0].toInt())
        val page = WordPicture.of(drawn(black, white), 100, 60, 1080).page(dark = true)
        assertEquals(0, page.nv21[(16 + 20) * page.width + 16 + 25].toInt() and 0xFF)
        assertEquals(255, page.nv21[(16 + 13) * page.width + 16 + 18].toInt() and 0xFF)
    }

    @Test
    fun `nothing drawn is nothing`() {
        for (picture in listOf(WordPicture.EMPTY, WordPicture.of(IntArray(40 * 30), 40, 30, 480))) {
            assertNull(picture.ink())
            assertNull(picture.ink(dark = true))
            assertEquals(0, picture.bytes)
            assertTrue(picture.page().nv21.isNotEmpty())
        }
    }
}
