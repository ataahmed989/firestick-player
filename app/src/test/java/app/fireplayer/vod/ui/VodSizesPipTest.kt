package app.fireplayer.vod.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The live picture's sizes on Home and Search (DECISIONS.md of 2026-11-19). */
class VodSizesPipTest {

    @Test fun searchsPictureIs352By198InTheTopRight() {
        assertEquals(352f, VodSizes.SEARCH_PIP_W)
        assertEquals(198f, VodSizes.SEARCH_PIP_H, 0.001f)
        assertEquals(VodSizes.SEARCH_PIP_W * 9f / 16f, VodSizes.SEARCH_PIP_H, 0.001f)
        // Right-aligned at the page's right margin, beside the page's name.
        assertEquals(VodSizes.SCREEN_W - VodSizes.RIGHT_MARGIN, VodSizes.RAIL + VodSizes.searchPipX() + VodSizes.SEARCH_PIP_W, 0.001f)
        assertEquals(VodSizes.NAME_TOP, VodSizes.SEARCH_PIP_TOP)
    }

    /** A rectangle on the 960 x 540 dp screen. */
    private data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
        fun meets(o: Box) = l < o.r && o.l < r && t < o.b && o.t < b
    }

    @Test fun searchsRectanglesAt960By540NeverOverlapAndEveryPartStaysReadable() {
        val x = VodSizes.CONTENT_SCREEN_X
        val pip = Box(VodSizes.RAIL + VodSizes.searchPipX(), VodSizes.SEARCH_PIP_TOP,
            VodSizes.SCREEN_W - VodSizes.RIGHT_MARGIN, VodSizes.SEARCH_PIP_TOP + VodSizes.SEARCH_PIP_H)
        assertEquals(Box(584f, 12f, 936f, 210f), pip)
        // The pills, as wide as their words could ever be (0.7 em a letter).
        val letters = "Movies & TV Shows".length + "Live TV".length
        val pillsW = 4 * VodSizes.SEARCH_KIND_PAD_X + VodSizes.SEARCH_KIND_SPACE + letters * VodSizes.SEARCH_KIND.sp * 0.7f
        val pills = Box(x, VodSizes.VIEWPORT_TOP, x + pillsW, VodSizes.VIEWPORT_TOP + VodSizes.SEARCH_KIND_H)
        val barTop = VodSizes.VIEWPORT_TOP + VodSizes.SEARCH_KIND_H + VodSizes.SEARCH_KIND_GAP
        val bar = Box(x, barTop, x + VodSizes.searchBarW(pip = true), barTop + VodSizes.SEARCH_BAR_H)
        val trash = Box(bar.r + VodSizes.SEARCH_TRASH_GAP, barTop, bar.r + VodSizes.SEARCH_TRASH_GAP + VodSizes.SEARCH_TRASH,
            barTop + VodSizes.SEARCH_TRASH + VodSizes.SEARCH_TRASH_LABEL)
        val history = Box(x, VodSizes.searchListTop(), x + VodSizes.searchBarW(pip = true), VodSizes.SCREEN_H - VodSizes.SEARCH_LIST_BOTTOM)
        val resultsTop = VodSizes.searchResultsTop(pip = true)
        val results = Box(x, resultsTop, VodSizes.SCREEN_W, VodSizes.SCREEN_H)
        assertEquals(Box(94f, 92f, 504f, 136f), bar)
        assertEquals(226f, resultsTop, 0.001f)
        for ((name, box) in listOf("pills" to pills, "bar" to bar, "trash" to trash, "history" to history, "results" to results)) {
            assertFalse("$name meets the picture", box.meets(pip))
        }
        // The bin's name keeps its room before the picture; the history beside it; the results under it, full width.
        assertEquals(VodSizes.SEARCH_PIP_GAP, pip.l - trash.r, 0.001f)
        assertTrue(history.r < pip.l)
        assertEquals(pip.b + VodSizes.SEARCH_GAP, results.t, 0.001f)
        // Readable: the bar keeps 400 dp; a first row of posters shows whole under the picture, its chosen card grown.
        assertTrue(VodSizes.searchBarW(pip = true) >= 400f)
        val row = VodSizes.rowShownH(app.fireplayer.vod.RowStyle.POSTER, header = true, large = true, labelled = false)
        assertTrue("first row ends at ${results.t + row}", results.t + row <= VodSizes.SCREEN_H)
        // With its chosen poster's title it needs more: the bar and pills can't give way in part, so chosen, the row
        // goes to its top (as the rows after it do) and its title shows whole.
        val titled = VodSizes.rowShownH(app.fireplayer.vod.RowStyle.POSTER, header = true, large = true)
        val top = results.t - VodSizes.VIEWPORT_TOP
        assertTrue(results.t + titled > VodSizes.SCREEN_H)
        assertEquals(top, RowMath.pageTarget(0, 0, titled, VodSizes.VIEWPORT_H, give = 0f) { top }, 0.001f)
        assertTrue(VodSizes.VIEWPORT_TOP + titled <= VodSizes.SCREEN_H)
        // Without the picture it fits under them: nothing moves.
        val plain = VodSizes.searchResultsTop(pip = false) - VodSizes.VIEWPORT_TOP
        assertEquals(0f, RowMath.pageTarget(0, 0, titled, VodSizes.VIEWPORT_H, give = 0f) { plain }, 0f)
    }

    @Test fun searchWithoutThePictureIsUnchanged() {
        assertEquals(VodSizes.searchListTop(), VodSizes.searchResultsTop(pip = false), 0.001f)
        assertEquals(152f, VodSizes.searchListTop(), 0.001f)
        assertEquals(VodSizes.searchBarW(), VodSizes.searchBarW(pip = false), 0.001f)
    }

    @Test fun theBarIsShortenedSoTheBinClearsThePicture() {
        val barEnd = VodSizes.PAGE_X + VodSizes.searchBarW(pip = true) + VodSizes.SEARCH_TRASH_GAP + VodSizes.SEARCH_TRASH
        assertEquals(VodSizes.searchPipX() - VodSizes.SEARCH_PIP_GAP, barEnd, 0.001f)
        // Without the picture, the bar is as it was.
        assertEquals(VodSizes.searchBarW(), VodSizes.searchBarW(pip = false), 0.001f)
        assertTrue(VodSizes.searchBarW(pip = true) in 400f..VodSizes.searchBarW())
    }

    @Test fun onHomeTheStripSitsOverThePicturesBottomEdge() {
        // The window is the picture's shape, so there's no band: the strip lies over the picture, inside the window.
        val stripTop = VodSizes.HEADER_H - VodSizes.PIP_STRIP_INSET - VodSizes.PIP_STRIP_H
        assertTrue(stripTop > VodSizes.HEADER_H * 3f / 4f)
        val buttons = 3 * VodSizes.PIP_BUTTON + 2 * VodSizes.PIP_BUTTON_GAP
        val words = VodSizes.PIP_WINDOW_W - 2 * VodSizes.PIP_STRIP_INSET - VodSizes.PIP_STRIP_PAD_L - VodSizes.PIP_STRIP_PAD_R -
            VodSizes.PIP_WORDS_GAP - buttons
        assertTrue("room for the channel and programme on Home: $words dp", words >= 250f)
    }

    @Test fun theStripsButtonsFitItAndItsWordsHaveRoom() {
        assertTrue(VodSizes.PIP_BUTTON <= VodSizes.PIP_STRIP_H)
        assertTrue(VodSizes.PIP_ICON < VodSizes.PIP_BUTTON)
        val buttons = 3 * VodSizes.PIP_BUTTON + 2 * VodSizes.PIP_BUTTON_GAP
        val words = VodSizes.SEARCH_PIP_W - 2 * VodSizes.PIP_STRIP_INSET - VodSizes.PIP_STRIP_PAD_L - VodSizes.PIP_STRIP_PAD_R -
            VodSizes.PIP_WORDS_GAP - buttons
        assertTrue("room for the channel's name on Search: $words dp", words >= 100f)
    }

    @Test fun theSettingsTabsColumnsEndClearOfThePictureAtSearchsSpot() {
        // The live picture is at Search's spot on the Settings tab too (2026-12-11): its two columns end 6 dp short.
        val end = VodSizes.SETTINGS_X + 2 * VodSizes.SETTINGS_COLUMN_W + VodSizes.SETTINGS_COLUMN_GAP
        assertTrue("$end", end + 6f <= VodSizes.searchPipX())
        // A row still has room for the longest category's words ("Accounts & services", 19 letters at 15 sp, at most
        // about 0.56 em a letter in Figtree SemiBold) beside its icon.
        val room = VodSizes.SETTINGS_COLUMN_W - 2 * app.fireplayer.ui.PageRow.PAD_DP - app.fireplayer.ui.PageRow.ICON_DP -
            app.fireplayer.ui.PageRow.ICON_GAP_DP
        assertTrue("$room", room >= 19 * 0.56f * app.fireplayer.ui.PageRow.TEXT_SP)
    }

    @Test fun nothingOfThePagesReachesThePictureAtRest() {
        // The picture stays in its place however far a page scrolls; at rest the rows start under it.
        val pipBottom = VodSizes.VIEWPORT_TOP + VodSizes.HEADER_H
        assertTrue(VodSizes.VIEWPORT_TOP + VodSizes.firstRowTop() >= pipBottom)
        // My List's rows reach beside it (the same place with or without it), so they're cut round it while it shows.
        assertTrue(VodSizes.fixedRowsTop() < pipBottom)
        assertTrue(VodSizes.rowsCutRoundPip(myList = true, scrolled = false))
        assertFalse(VodSizes.rowsCutRoundPip(myList = false, scrolled = false))
        assertTrue(VodSizes.rowsCutRoundPip(myList = false, scrolled = true))
    }

    /** Whether the spot (x, y) is inside [b] with its corners rounded by [rad]. */
    private fun inRoundBox(b: Box, rad: Float, x: Float, y: Float): Boolean {
        if (x < b.l || x >= b.r || y < b.t || y >= b.b) return false
        val dx = x - x.coerceIn(b.l + rad, b.r - rad)
        val dy = y - y.coerceIn(b.t + rad, b.b - rad)
        return dx * dx + dy * dy <= rad * rad
    }

    /**
     * The rows cut round the picture ([VodSizes.rowsCutRoundPip]) drawn in plain rectangles but for two thin bands
     * across its corners. Every pixel outside the picture, including the strip from its right edge to the edge of
     * the screen, must be drawn exactly once. Keep the rounded bands no taller
     * than its corners (the shape costs the graphics chip at every spot it covers).
     */
    @Test fun theRowsMeetThePicturesRoundedCornersThroughTwoThinBandsOnly() {
        val w = 1920
        val h = 1080
        val rad = 24f
        // The picture's place in the viewport (px): at its top (Home's), above it, lower, half gone, gone.
        val boxes = listOf(Box(1100f, 0f, 1880f, 440f), Box(1100f, -100f, 1880f, 340f), Box(1100f, 30f, 1880f, 470f),
            Box(1100f, -430f, 1880f, 10f), Box(1100f, -500f, 1880f, -60f),
            Box(1212.25f, 0f, 1880f, 440f), Box(1100f, 0f, 1920f, 440f))
        for (box in boxes) {
            val lowTop = VodSizes.pipLowBandTop(box.b, rad)
            val highBottom = VodSizes.pipHighBandBottom(box.t, rad, lowTop)
            assertTrue("$box", highBottom <= lowTop)
            assertTrue("$box", box.b - lowTop <= rad + 1f && highBottom <= maxOf(box.t, 0f) + rad + 1f)
            val rects = ArrayList<Box>()
            VodSizes.pipRowRects(w.toFloat(), h.toFloat(), box.l, box.r, box.b) { l, t, r, b -> rects += Box(l, t, r, b) }
            for (y in 0 until h) for (x in 0 until w) {
                val px = x + 0.5f
                val py = y + 0.5f
                val shape = inRoundBox(box, rad, px, py)
                val want = !shape
                var times = 0
                for (i in rects.indices) {
                    val rect = rects[i]
                    if (px >= rect.l && px < rect.r && py >= rect.t && py < rect.b) times++
                }
                if (px >= box.l && px < box.r && py >= lowTop && py < box.b && !shape) times++
                if (px >= box.l && px < box.r && py < highBottom && !shape) times++
                if (times > 1 || want != (times == 1)) fail("$box at $x,$y: drawn $times times, want drawn: $want")
            }
        }
    }

    @Test fun pipShadowIsFaintAndFadesToClear() {
        for (reach in listOf(8, 12, 16, 24)) {
            val samples = (0..reach).map { VodSizes.pipShadowAlpha(it.toFloat(), reach.toFloat()) }
            assertTrue(samples.first() in 1..50)
            assertTrue(samples.zipWithNext().all { (a, b) -> a >= b })
            assertEquals(0, samples.last())
        }
    }
}
