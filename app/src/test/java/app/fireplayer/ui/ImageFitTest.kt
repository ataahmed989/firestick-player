package app.fireplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageFitTest {

    @Test
    fun aPosterSmallerThanTwiceTheCardIsNotShrunkWhileDecoding() {
        // metahub poster/small 300 x 450 for a 281 x 376 card.
        assertEquals(1, ImageFit.sampleSize(300, 450, 281, 376))
    }

    @Test
    fun aBigBackdropIsHalvedForTheHeader() {
        // 1920 x 1080 for the header's half-size box (496 x 195): the crop uses 1920 x 755, halved still covers it.
        assertEquals(2, ImageFit.sampleSize(1920, 1080, 496, 195))
        // 3840 wide: a quarter.
        assertEquals(4, ImageFit.sampleSize(3840, 2160, 496, 195))
    }

    @Test
    fun bothSidesStayAtLeastTheTarget() {
        // A tall poster for a wide card: the height decides.
        val s = ImageFit.sampleSize(1000, 1500, 423, 237)
        val scale = maxOf(423f / 1000f, 237f / 1500f)
        val cropW = 423f / scale
        assertEquals(true, cropW / s >= 423f)
        assertEquals(2, s)
    }

    /**
     * The exact rows and columns of a [sw] x [sh] picture that the top [h] rows of its [w] x [frameH] crop show (the
     * crop centred across, [cropY] of the way down), to check [ImageFit.band] against: left, top, right, bottom.
     */
    private fun shown(sw: Int, sh: Int, w: Int, h: Int, frameH: Int, cropY: Float): FloatArray {
        val s = maxOf(w / sw.toFloat(), frameH / sh.toFloat())
        val left = (sw - w / s) / 2f
        val top = (sh - frameH / s) * cropY
        return floatArrayOf(left, top, left + w / s, top + h / s)
    }

    /** [part] holds all of what's shown, at most [spare] pixels more on each side, and lies inside the picture. */
    private fun assertCovers(sw: Int, sh: Int, w: Int, h: Int, frameH: Int, cropY: Float, spare: Int = 2) {
        val part = ImageFit.band(sw, sh, w, h, frameH, cropY)
        val (l, t, r, b) = shown(sw, sh, w, h, frameH, cropY).toList()
        val what = "$part for ${sw}x$sh"
        assertTrue(what, part.left >= 0 && part.top >= 0 && part.right <= sw && part.bottom <= sh)
        assertTrue(what, part.left <= l && part.left >= l - spare)
        assertTrue(what, part.top <= t && part.top >= t - spare)
        assertTrue(what, part.right >= r && part.right <= r + spare || part.right == sw)
        assertTrue(what, part.bottom >= b && part.bottom <= b + spare || part.bottom == sh)
    }

    @Test
    fun aBackdropsBandIsOnlyTheRowsThatShow() {
        // metahub's 1920 x 1080 for the 1280 px band (the top 60% of its 1280 x 720 frame): its top 648 rows, all
        // across, read at full size (halved, 960 wide, would be too few).
        assertEquals(ImageFit.Part(0, 0, 1920, 649), ImageFit.band(1920, 1080, 1280, 432, 720, 0.4f))
        assertEquals(1, ImageFit.sampleSize(1920, 1080, 1280, 720))
        // TMDB's w1280 (1280 x 720): its top 432 rows, as they are.
        assertEquals(ImageFit.Part(0, 0, 1280, 433), ImageFit.band(1280, 720, 1280, 432, 720, 0.4f))
        assertEquals(1, ImageFit.sampleSize(1280, 720, 1280, 720))
        // A 4K picture is still halved while it's read.
        assertCovers(3840, 2160, 1280, 432, 720, 0.4f)
        assertEquals(2, ImageFit.sampleSize(3840, 2160, 1280, 720))
    }

    @Test
    fun aBandOfAnotherShapeIsCutAsTheWholeFrameWouldBe() {
        // Wider than 16:9: the frame's middle across, from the top.
        assertCovers(1920, 803, 1280, 432, 720, 0.4f)
        // Taller: the frame 40% of the way down (faces sit high), its top 60%.
        assertCovers(1440, 1080, 1280, 432, 720, 0.4f)
        assertCovers(1000, 1500, 1280, 432, 720, 0.4f)
        // The preview's band of the small picture.
        assertCovers(480, 270, 320, 108, 180, 0.4f)
        // A band the frame's whole height is the crop itself.
        assertEquals(ImageFit.Part(0, 0, 1920, 1080), ImageFit.band(1920, 1080, 1280, 720, 720, 0.4f))
    }

    @Test
    fun nonsenseSizesDecodeAsTheyAre() {
        assertEquals(1, ImageFit.sampleSize(0, 0, 100, 100))
        assertEquals(1, ImageFit.sampleSize(100, 100, 0, 100))
    }
}
