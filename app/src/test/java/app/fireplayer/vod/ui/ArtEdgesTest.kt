package app.fireplayer.vod.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtEdgesTest {

    private fun rising(stops: FloatArray) {
        for (i in 1 until stops.size) assertTrue("stops rise: ${stops.toList()}", stops[i] >= stops[i - 1])
        assertTrue(stops.first() >= 0f && stops.last() <= 1f)
    }

    @Test
    fun noFadeDrawsThePictureAsItIs() {
        assertNull(ArtEdges.across(0f, 0f))
        assertNull(ArtEdges.down(0f))
        assertNull(ArtEdges.across(-1f, -0.5f))
    }

    @Test
    fun leftOnlyEasesInThenStaysWholeToTheRightEdge() {
        val (alphas, stops) = ArtEdges.across(VodSizes.BANNER_FADE_LEFT_TO, 0f)!!
        assertEquals(alphas.size, stops.size)
        assertEquals(0x00, alphas.first())
        assertEquals(0xFF, alphas.last())
        assertEquals(1f, stops.last(), 0f)
        assertEquals(VodSizes.BANNER_FADE_LEFT_TO, stops[VodSizes.FADE_STOPS.size - 1], 1e-6f)
        rising(stops)
    }

    @Test
    fun bothEdgesClearWithAWholeMiddleAndNoDoubledStop() {
        val (alphas, stops) = ArtEdges.across(VodSizes.BANNER_FADE_LEFT_TO, VodSizes.BANNER_FADE_RIGHT)!!
        assertEquals(alphas.size, stops.size)
        assertEquals(0x00, alphas.first())
        assertEquals(0x00, alphas.last())
        assertEquals(0f, stops.first(), 0f)
        assertEquals(1f, stops.last(), 1e-6f)
        assertTrue(alphas.any { it == 0xFF })
        rising(stops)
    }

    @Test
    fun rightOnlyStartsWholeAtTheLeftEdge() {
        val (alphas, stops) = ArtEdges.across(0f, VodSizes.BANNER_FADE_RIGHT)!!
        assertEquals(0xFF, alphas.first())
        assertEquals(0f, stops.first(), 0f)
        assertEquals(0x00, alphas.last())
        assertEquals(1f, stops.last(), 1e-6f)
        assertEquals(1f - VodSizes.BANNER_FADE_RIGHT, stops[1], 1e-6f)
        rising(stops)
    }

    @Test
    fun edgesThatWouldOverlapMeetInsteadOfCrossing() {
        val (alphas, stops) = ArtEdges.across(0.7f, 0.7f)!!
        assertEquals(alphas.size, stops.size)
        rising(stops)
    }

    @Test
    fun downIsWholeThenClearsOverTheBottomShare() {
        val (alphas, stops) = ArtEdges.down(VodSizes.BANNER_FADE_BOTTOM)!!
        assertEquals(0xFF, alphas.first())
        assertEquals(0x00, alphas.last())
        assertEquals(1f, stops.last(), 1e-6f)
        assertEquals(1f - VodSizes.BANNER_FADE_BOTTOM, stops[1], 1e-6f)
        assertArrayEquals(intArrayOf(0xFF, 0xFF, 0xDB, 0x80, 0x24, 0x00), alphas)
        rising(stops)
    }
}
