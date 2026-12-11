package app.fireplayer.vod.ui

import app.fireplayer.shell.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * My List's, a service's and a studio's banner under the live picture (the user's request of 2026-12-11): its whole
 * width kept, the picture's window over its right part in the place it has on every page, the hero's middle at the
 * screen's centre and the hero darkened towards the window. Page-local dp (screen dp less the rail's strip) unless
 * said otherwise.
 */
class PipOverBannerTest {

    private val s = VodSizes
    private val card = s.tabHeaderW()
    private val windowAt = s.pipOverAt(s.PAGE_X)

    @Test fun theBannerKeepsItsWidthAndTheWindowLiesOverItsRightPart() {
        assertEquals(842f, card, 0f)
        // The window where it is on every page, 405 x 228 dp, its right edge the banner's.
        assertEquals(s.windowX(pip = true), s.PAGE_X + windowAt, 0.001f)
        assertEquals(437f, windowAt, 0.001f)
        assertEquals(card, windowAt + s.PIP_WINDOW_W, 0.001f)
    }

    @Test fun theWordsLogoAndPodsEndClearOfTheWindow() {
        // The words' column is the one the banner has without the picture: nothing is laid out again or cut.
        val story = s.storyW(card)
        assertEquals(400f, story, 0.001f)
        val wordsEnd = s.HEADER_INSET + story
        assertTrue("$wordsEnd", windowAt - wordsEnd >= 12f)
        // The logo (its box at the wide banners' size) inside them; the pods are fitted to the same column.
        assertTrue(s.HEADER_INSET + s.headerLogoW(card) <= wordsEnd)
    }

    @Test fun theDotsMoveLeftOfTheWindowClearOfTheButtons() {
        val dotsX = s.pipOverDotsX(windowAt)
        assertEquals(283f, dotsX, 0.001f)
        // A margin's width left of the window, inside the banner's margin.
        assertEquals(windowAt - s.HEADER_INSET, dotsX + s.DOTS_W, 0.001f)
        assertTrue(dotsX >= s.HEADER_INSET)
        // Right of Watch now and Details (13 sp, at most 0.62 em a letter), the focused one grown, and its glow.
        val glow = 12.5f
        val grow = Tokens.GROW_PILL - 1f
        fun pill(text: String, icon: Boolean) = 2 * s.HEADER_BUTTON_PAD + text.length * 0.62f * s.HEADER_BUTTON.sp +
            if (icon) s.HEADER_BUTTON_ICON + s.HEADER_BUTTON_ICON_GAP else 0f
        val details = pill("Details", icon = false)
        val buttonsRight = s.HEADER_INSET + pill("Watch now", icon = true) + s.HEADER_BUTTON_GAP + details + details * grow / 2f
        assertTrue("$buttonsRight", buttonsRight + glow <= dotsX)
        // Without the picture they're centred, as on every wide banner.
        assertEquals((card - s.DOTS_W) / 2f, s.headerDotsX(card), 0.001f)
    }

    @Test fun theHerosMiddleIsLeftOfTheWindowAndClearOfItsDarkening() {
        // Its middle at the screen's centre with the picture (none of the 140 dp shift it has without it).
        val shift = s.heroShift(window = false, pip = 1f)
        assertEquals(0f, shift, 0f)
        val middle = shift + s.HERO_FRAME_W / 2 - s.RAIL
        assertTrue("$middle", middle < s.windowX(pip = true))
        assertEquals(1f, s.heroAlphaAcross(middle + s.RAIL, shift), 0.001f)
        assertEquals(0f, s.pipOverShade(middle - s.windowX(pip = true)), 0f)
    }

    @Test fun theDarkeningStartsBeforeTheWindowAndCoversWhatShowsRoundIt() {
        // None well left of it; it starts before the window's edge (not at it), half way there; whole inside it.
        assertEquals(0f, s.pipOverShade(-s.PIP_SHADE_BEFORE), 0f)
        assertEquals(0f, s.pipOverShade(-200f), 0f)
        assertTrue(s.pipOverShade(-1f) > 0f)
        assertEquals(0.5f, s.pipOverShade(0f), 0.001f)
        assertEquals(1f, s.pipOverShade(s.PIP_SHADE_INTO), 0f)
        // Whole beside the window's right edge and above it (the hero round it), on to the screen's edge.
        val screenRight = s.SCREEN_W - s.RAIL - s.windowX(pip = true)
        for (x in listOf(s.PIP_SHADE_INTO, s.PIP_WINDOW_W, screenRight)) assertEquals("$x", 1f, s.pipOverShade(x), 0f)
        // Eased both ways: it rises steadily, with no corner at either end.
        var last = 0f
        var x = -s.PIP_SHADE_BEFORE
        while (x <= s.PIP_SHADE_INTO) {
            val v = s.pipOverShade(x)
            assertTrue("$x", v >= last)
            last = v
            x += 1f
        }
        assertTrue(s.pipOverShade(-s.PIP_SHADE_BEFORE + 4f) < 0.02f)
        assertTrue(1f - s.pipOverShade(s.PIP_SHADE_INTO - 4f) < 0.02f)
        // As drawn: from nothing to the shade's own strength, in even steps.
        assertEquals(0, s.PIP_SHADE_ALPHAS.first())
        assertEquals(s.HEADER_SHADE_MAX, s.PIP_SHADE_ALPHAS.last())
        assertEquals(s.PIP_SHADE_STEPS + 1, s.PIP_SHADE_ALPHAS.size)
        for (i in 1 until s.PIP_SHADE_ALPHAS.size) assertTrue(s.PIP_SHADE_ALPHAS[i] >= s.PIP_SHADE_ALPHAS[i - 1])
    }

    @Test fun myListsRowsStayPutWhenTheWindowComes() {
        // Its banner is shorter than the window: its rows keep their place and are cut round the window, so the chosen
        // row stays whole on screen with its poster's title.
        assertTrue(s.VIEWPORT_TOP + s.MY_LIST_HEADER_H < s.VIEWPORT_TOP + s.HEADER_H)
        assertTrue(s.rowsCutRoundPip(myList = true, scrolled = false))
        assertTrue(s.SCREEN_H - s.fixedRowsTop() >= s.rowShownH(app.fireplayer.vod.RowStyle.POSTER, header = true, large = true))
    }
}
