package app.fireplayer.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StillGlassTest {

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun aFlatPictureStaysFlat() {
        val px = IntArray(12 * 8) { rgb(40, 80, 160) }
        val out = StillGlass.boxBlur3(px, 12, 8, 3, 1f)
        assertTrue(out.all { it == rgb(40, 80, 160) })
    }

    @Test fun lightDimsEveryChannel() {
        val px = IntArray(4 * 4) { rgb(200, 100, 50) }
        val out = StillGlass.boxBlur3(px, 4, 4, 1, 0.5f)
        assertEquals(rgb(100, 50, 25), out[5])
    }

    @Test fun anEdgeIsSoftened() {
        val w = 20
        val px = IntArray(w * 2) { i -> if (i % w < w / 2) rgb(0, 0, 0) else rgb(255, 255, 255) }
        val out = StillGlass.boxBlur3(px, w, 2, 2, 1f)
        val mid = (out[w / 2] shr 16) and 0xFF
        assertTrue("edge should be grey, was $mid", mid in 60..200)
        // The input isn't changed.
        assertEquals(rgb(0, 0, 0), px[0])
    }

    // ---- The quicker box pass gives exactly the older one's pixels ----------------------------------------------------

    @Test fun theQuickerPassGivesTheOlderPassesPixels() {
        val rnd = Random(20261204)
        val sizes = listOf(1 to 1, 1 to 9, 9 to 1, 7 to 5, 62 to 108, 192 to 108)
        for ((w, h) in sizes) {
            for (r in 1..6) {
                val src = IntArray(w * h) { rnd.nextInt() }
                val quick = src.copyOf()
                StillGlass.boxBlur3InPlace(quick, IntArray(w * h), w, h, r)
                assertArrayEquals("${w}x$h r=$r", olderBlur3(src, w, h, r), quick)
            }
        }
    }

    @Test fun aRadiusLongerThanASideIsTheSameToo() {
        val rnd = Random(7)
        for ((w, h, r) in listOf(Triple(3, 2, 5), Triple(2, 7, 9), Triple(5, 5, 12), Triple(1, 4, 3))) {
            val src = IntArray(w * h) { rnd.nextInt() }
            val quick = src.copyOf()
            StillGlass.boxBlur3InPlace(quick, IntArray(w * h), w, h, r)
            assertArrayEquals("${w}x$h r=$r", olderBlur3(src, w, h, r), quick)
        }
    }

    // ---- The rail's band: blurred alone, the same where the rail shows it ----------------------------------------------

    @Test fun aBandBlurredAloneIsTheWholeCopysWhereTheRailShowsIt() {
        // The page glass's copy for the rail (PageGlass): the 192 x 108 picture drawn only in its first 62 columns (the
        // rail's strip and the blur's reach), black beyond. Blurred whole, or the 62 columns alone: every column the
        // blur's three passes can't carry the band's end into (all but its last 3 radii) is the same, every row.
        val rnd = Random(42)
        val w = 192
        val h = 108
        val bw = 62
        val r = 4
        val whole = IntArray(w * h) { i -> if (i % w < bw) rnd.nextInt() or (0xFF shl 24) else rgb(0, 0, 0) }
        val band = IntArray(bw * h) { i -> whole[(i / bw) * w + i % bw] }
        StillGlass.boxBlur3InPlace(whole, IntArray(w * h), w, h, r)
        StillGlass.boxBlur3InPlace(band, IntArray(bw * h), bw, h, r)
        val same = bw - 3 * r
        assertEquals(50, same)
        for (y in 0 until h) {
            for (x in 0 until same) {
                assertEquals("x=$x y=$y", whole[y * w + x], band[y * bw + x])
            }
        }
        // The rail's own box ends near column 41 and its drawing's edge at 49: well inside what is the same.
        assertTrue(49 < same)
    }

    /** The box passes as they were before the quicker ones: each pixel read through a helper that clamps. */
    private fun olderBlur3(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val a = src.copyOf()
        val b = IntArray(a.size)
        repeat(3) {
            olderPass(a, b, w, h, radius, horizontal = true)
            olderPass(b, a, w, h, radius, horizontal = false)
        }
        return a
    }

    private fun olderPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val window = 2 * r + 1
        val recip = ((1L shl 24) + window - 1) / window
        for (line in 0 until lines) {
            var sr = 0; var sg = 0; var sb = 0
            fun at(i: Int): Int {
                val k = i.coerceIn(0, len - 1)
                return if (horizontal) src[line * w + k] else src[k * w + line]
            }
            for (i in -r..r) {
                val c = at(i)
                sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF
            }
            for (i in 0 until len) {
                val idx = if (horizontal) line * w + i else i * w + line
                dst[idx] = (0xFF shl 24) or (((sr * recip) ushr 24).toInt() shl 16) or
                    (((sg * recip) ushr 24).toInt() shl 8) or ((sb * recip) ushr 24).toInt()
                val add = at(i + r + 1)
                val drop = at(i - r)
                sr += ((add shr 16) and 0xFF) - ((drop shr 16) and 0xFF)
                sg += ((add shr 8) and 0xFF) - ((drop shr 8) and 0xFF)
                sb += (add and 0xFF) - (drop and 0xFF)
            }
        }
    }
}
