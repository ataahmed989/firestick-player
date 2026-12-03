package app.fireplayer.vod.ui

import app.fireplayer.ui.GlassStyle
import app.fireplayer.ui.StillGlass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random

class VisibleSpanTest {

    // ---- The window drawn of a moving column or strip ----

    @Test fun bucketFloorsNegatives() {
        assertEquals(0, VisibleSpan.bucket(0f, 270))
        assertEquals(0, VisibleSpan.bucket(269.9f, 270))
        assertEquals(1, VisibleSpan.bucket(270f, 270))
        assertEquals(-1, VisibleSpan.bucket(-0.5f, 270))
        assertEquals(-1, VisibleSpan.bucket(-270f, 270))
        assertEquals(-2, VisibleSpan.bucket(-270.5f, 270))
    }

    /** For every scroll in a bucket, all the clipper shows of the content lies in the window drawn for that bucket. */
    @Test fun theWindowHoldsWhatTheClipperShowsForAnyScrollInItsBucket() {
        val cases = listOf(
            // step, offset in the clipper, clipper size, margin: a page's column, a row's strip, odd numbers.
            intArrayOf(216, 0, 864, 432),
            intArrayOf(338, 72, 1862, 676),
            intArrayOf(7, -13, 100, 3),
            intArrayOf(1, 5, 50, 0),
        )
        for (c in cases) {
            val (step, off, size, margin) = c.toList()
            for (scrollPx in -3 * step..12 * step) {
                for (frac in floatArrayOf(0f, 0.25f, 0.5f, 0.99f)) {
                    val scroll = scrollPx + frac
                    val b = VisibleSpan.bucket(scroll, step)
                    val start = VisibleSpan.windowStart(b, step, off, margin)
                    val end = VisibleSpan.windowEnd(b, step, off, size, margin)
                    // The content px shown: clipper 0..size is content (scroll - off)..(scroll - off + size).
                    val shownStart = floor(scroll - off).toInt()
                    val shownEnd = ceil(scroll - off + size).toInt()
                    assertTrue("$c at $scroll: $shownStart >= $start", shownStart >= start + margin)
                    assertTrue("$c at $scroll: $shownEnd <= $end", shownEnd <= end - margin)
                }
            }
        }
    }

    @Test fun touchingEdgesCountAsOutside() {
        assertTrue(VisibleSpan.outside(0, 100, 100, 200))
        assertTrue(VisibleSpan.outside(200, 300, 100, 200))
        assertTrue(!VisibleSpan.outside(0, 101, 100, 200))
        assertTrue(!VisibleSpan.outside(199, 300, 100, 200))
        assertTrue(!VisibleSpan.outside(50, 250, 100, 200))
        assertTrue(VisibleSpan.outside(-50, -10, 100, 200))
    }

    // ---- The page glass's part copied ([VisibleSpan.captureClip]) ----

    @Test fun captureClipWidensByTheOutsetWithinTheSize() {
        // The rail's strip at density 2: 0..470 screen px of 1920, a tenth size, 13 small px more.
        assertArrayEquals(intArrayOf(0, 60), VisibleSpan.captureClip(0, 470, 0.1f, 13, 192))
        // Clamped at both ends.
        assertArrayEquals(intArrayOf(0, 192), VisibleSpan.captureClip(-50, 5000, 0.1f, 13, 192))
        // In the middle: floored start, rounded-up end.
        assertArrayEquals(intArrayOf(50 - 13, 101 + 13), VisibleSpan.captureClip(505, 1001, 0.1f, 13, 192))
    }

    @Test fun theOutsetAtDensityTwoIsThirteen() {
        val density = 2f
        val screen = 1920
        val small = GlassStyle.backdropSize(screen)
        val sx = small / screen.toFloat()
        val radius = GlassStyle.blurRadius(density, 1f / sx)
        assertEquals(4, radius)
        assertEquals(13, 3 * radius + 1)
    }

    /**
     * What a window shows of a copy drawn only round its part (the rest left black) is exactly what it shows of a whole
     * copy: the blur reaches 3 radii, and the part drawn reaches further.
     */
    @Test fun aPartCopyIsTheSameAsAWholeOneInsideItsPart() {
        val w = 192
        val h = 108
        val radius = 4
        val outset = 3 * radius + 1
        val scale = 0.1f
        val random = Random(20261203)
        val source = IntArray(w * h) { (0xFF shl 24) or random.nextInt(0x1000000) }
        // Screen-px parts: the rail's strip, one in the middle, one at the right and bottom edges.
        val parts = listOf(
            intArrayOf(0, 0, 470, 1080),
            intArrayOf(505, 233, 1001, 717),
            intArrayOf(1500, 700, 1920, 1080),
        )
        val whole = source.copyOf()
        StillGlass.boxBlur3InPlace(whole, IntArray(w * h), w, h, radius)
        for (p in parts) {
            val cols = VisibleSpan.captureClip(p[0], p[2], scale, outset, w)
            val rows = VisibleSpan.captureClip(p[1], p[3], scale, outset, h)
            val cut = IntArray(w * h) { i ->
                val x = i % w
                val y = i / w
                if (x in cols[0] until cols[1] && y in rows[0] until rows[1]) source[i] else (0xFF shl 24)
            }
            StillGlass.boxBlur3InPlace(cut, IntArray(w * h), w, h, radius)
            val x0 = floor(p[0] * scale).toInt().coerceAtLeast(0)
            val x1 = ceil(p[2] * scale).toInt().coerceAtMost(w)
            val y0 = floor(p[1] * scale).toInt().coerceAtLeast(0)
            val y1 = ceil(p[3] * scale).toInt().coerceAtMost(h)
            for (y in y0 until y1) for (x in x0 until x1) {
                assertEquals("part ${p.toList()} at $x,$y", whole[y * w + x], cut[y * w + x])
            }
        }
    }

    @Test fun aPartCopyWithTooLittleOutsetDiffers() {
        // The check above is a real one: one small px short of the blur's reach, the edge of the part changes.
        val w = 192
        val h = 108
        val radius = 4
        val random = Random(7)
        val source = IntArray(w * h) { (0xFF shl 24) or random.nextInt(0x1000000) }
        val whole = source.copyOf()
        StillGlass.boxBlur3InPlace(whole, IntArray(w * h), w, h, radius)
        val cols = VisibleSpan.captureClip(0, 470, 0.1f, 3 * radius - 1, w)
        val cut = IntArray(w * h) { i -> if (i % w < cols[1]) source[i] else (0xFF shl 24) }
        StillGlass.boxBlur3InPlace(cut, IntArray(w * h), w, h, radius)
        var differs = false
        for (y in 0 until h) if (whole[y * w + 46] != cut[y * w + 46]) differs = true
        assertTrue(differs)
    }
}
