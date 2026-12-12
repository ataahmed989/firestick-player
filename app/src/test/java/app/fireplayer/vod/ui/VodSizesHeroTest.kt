package app.fireplayer.vod.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Home's, Movies' and TV Shows' banner picture as the page's full-bleed hero (the owner's concept art, 2026-12-11):
 * across the whole page from the screen's top, behind the words (dimly) and Home's window, gone by the first row; its
 * middle moved towards the screen's centre while the live picture plays in its window, which keeps its size. Screen dp
 * on the 960 x 540 dp screen.
 */
class VodSizesHeroTest {

    private val s = VodSizes

    /**
     * Every layout the hero has: no window, Recent channels, the live picture (Home's, and every other page's since
     * 2026-12-11), and part way between those two.
     */
    private val layouts = listOf(
        "no window" to s.heroShift(window = false),
        "no window, live picture" to s.heroShift(window = false, pip = 1f),
        "Recent channels" to s.heroShift(window = true, pip = 0f),
        "half way" to s.heroShift(window = true, pip = 0.5f),
        "live picture" to s.heroShift(window = true, pip = 1f),
    )

    /** Where the banner's words end on the screen beside Recent channels ([pip] false) or the live picture. */
    private fun homeWordsEnd(pip: Boolean) = s.HOME_HEADER_SCREEN_X + s.HEADER_INSET + s.storyW(s.homeHeaderW(pip))

    @Test fun theHeroIsTheTitlePagesPictureSizeAcrossTheScreen() {
        // The title page's decode: two thirds of the screen's pixels across (drawn 1.5 times its size, not twice), of
        // a 16:9 frame drawn at the screen's width, only its top 60% (the band that's ever seen).
        assertEquals(1280, s.TITLE_ART_W)
        assertEquals(720, s.TITLE_ART_FRAME_H)
        assertEquals(432, s.TITLE_ART_H)
        assertEquals(s.TITLE_ART_FRAME_H * s.ART_BAND, s.TITLE_ART_H.toFloat(), 0.001f)
        assertEquals(s.SCREEN_W, s.HERO_FRAME_W)
        assertEquals(s.HERO_FRAME_W * s.TITLE_ART_FRAME_H / s.TITLE_ART_W, s.HERO_FRAME_H, 0.001f)
        // 324 dp tall: where its baked fade has cleared, the band's bottom.
        assertEquals(324f, s.heroH(), 0.001f)
        assertEquals(s.HERO_FRAME_H * s.ART_BAND, s.heroH(), 0.001f)
        assertEquals(0f, s.heroAlphaDown(s.heroH()), 0.001f)
    }

    @Test fun nothingBelowTheBandIsEverSeen() {
        // Both backdrops' bottom fades have cleared by the band's bottom: what's below it was decoded only to be clear.
        assertEquals(s.ART_BAND, s.HERO_FADE_BOTTOM_TO, 0f)
        assertEquals(s.ART_BAND, s.TITLE_FADE_BOTTOM_TO, 0f)
        for (y in 0..20) assertEquals(0f, s.heroAlphaDown(s.HERO_FRAME_H * (s.ART_BAND + (1f - s.ART_BAND) * y / 20f)), 0.001f)
        // The fades baked into the band are the same ones, as shares of the band's height.
        assertEquals(2f / 3f, s.inBand(s.HERO_FADE_BOTTOM_FROM), 0.0001f)
        assertEquals(1f, s.inBand(s.HERO_FADE_BOTTOM_TO), 0.0001f)
        assertEquals(0.6f, s.inBand(s.TITLE_FADE_BOTTOM_FROM), 0.0001f)
        assertEquals(1f, s.inBand(s.TITLE_FADE_BOTTOM_TO), 0.0001f)
        // The preview is the same band, smaller.
        assertEquals(s.TITLE_PREVIEW_FRAME_H * s.ART_BAND, s.TITLE_PREVIEW_H.toFloat(), 0.001f)
        assertEquals(s.TITLE_ART_W * s.TITLE_PREVIEW_FRAME_H, s.TITLE_PREVIEW_W * s.TITLE_ART_FRAME_H)
    }

    @Test fun theHeroIsWholeBehindTheWordsAndButtonsAndGoneByTheFirstRow() {
        val top = s.VIEWPORT_TOP
        // Whole to the story's last line, nearly whole behind the buttons (as the concept's art behind its pills).
        assertEquals(1f, s.heroAlphaDown(top + s.headerWordsEnd()), 0.001f)
        assertTrue(s.heroAlphaDown(top + s.headerButtonsTop() + s.HEADER_BUTTON_H / 2) >= 0.8f)
        // At most a tenth left where the first row's cards begin (they're drawn over it), none past its last dp.
        val cards = top + s.firstRowTop() + s.stripTop()
        assertTrue("${s.heroAlphaDown(cards)}", s.heroAlphaDown(cards) <= 0.1f)
        assertTrue(s.heroH() <= cards + s.ROW_TITLE)
    }

    @Test fun theHeroNeverEndsInALine() {
        for ((name, shift) in layouts) {
            // Its frame reaches the screen's right edge (no picture's edge beside or above the window)...
            assertTrue(name, shift >= 0f)
            assertTrue(name, shift + s.HERO_FRAME_W >= s.SCREEN_W)
            // ...and starts clear at the page's left edge (it's drawn only right of the rail's strip).
            assertEquals(name, 0f, s.heroAlphaAcross(s.RAIL, shift), 0.001f)
            // Its strength rises smoothly from there: never a step of more than the easing's steepest per dp.
            var last = 0f
            var x = s.RAIL
            while (x <= s.SCREEN_W) {
                val a = s.heroAlphaAcross(x, shift)
                assertTrue("$name at $x", a >= last - 0.0001f && a - last <= 0.02f)
                last = a
                x += 2f
            }
        }
    }

    @Test fun withoutAWindowItsWhereTheTitlePageHasItAndCentredBesideTheLivePicture() {
        // A title opened from Movies or TV Shows has its picture where it was.
        assertEquals(s.TITLE_ART_SHIFT, s.heroShift(window = false), 0f)
        // With the live picture in the top right (every page has it now), its middle at the screen's centre, as Home's.
        assertEquals(0f, s.heroShift(window = false, pip = 1f), 0f)
        assertEquals(s.heroShift(window = true, pip = 1f), s.heroShift(window = false, pip = 1f), 0f)
        // Part way, steadily between the two.
        assertEquals(s.TITLE_ART_SHIFT / 2f, s.heroShift(window = false, pip = 0.5f), 0.001f)
    }

    @Test fun itsMiddleIsBetweenTheWordsAndHomesWindow() {
        val centre = s.SCREEN_W / 2
        // Beside Recent channels: between the words' end and the window.
        val recent = s.heroShift(window = true, pip = 0f) + s.HERO_FRAME_W / 2
        assertTrue("$recent", recent > homeWordsEnd(pip = false) && recent < s.RAIL + s.windowX(pip = false))
        // Beside the live picture: at the screen's centre, still between the words' end and the picture's window.
        val live = s.heroShift(window = true, pip = 1f) + s.HERO_FRAME_W / 2
        assertEquals(centre, live, 0.001f)
        assertTrue("$live", live > homeWordsEnd(pip = true) && live < s.RAIL + s.windowX(pip = true))
        // The picture's window keeps its size (405 x 228 dp, 16:9 at the banner's height).
        assertEquals(405f, s.PIP_WINDOW_W)
        assertEquals(405f, s.windowW(pip = true))
        // As the live picture comes the picture's middle moves steadily towards the centre, never past it.
        var last = Float.MAX_VALUE
        for (i in 0..20) {
            val middle = s.heroShift(window = true, pip = i / 20f) + s.HERO_FRAME_W / 2
            assertTrue(abs(middle - centre) <= last + 0.0001f && middle >= centre - 0.0001f)
            last = abs(middle - centre)
        }
    }

    @Test fun theWordsStandOnItsDimSideAndItsMiddleIsWhole() {
        val wordsLeft = mapOf(
            "no window" to s.CONTENT_SCREEN_X + s.HEADER_INSET,
            "no window, live picture" to s.CONTENT_SCREEN_X + s.HEADER_INSET,
            "Recent channels" to s.HOME_HEADER_SCREEN_X + s.HEADER_INSET,
            "half way" to s.HOME_HEADER_SCREEN_X + s.HEADER_INSET,
            "live picture" to s.HOME_HEADER_SCREEN_X + s.HEADER_INSET,
        )
        for ((name, shift) in layouts) {
            // Faint where the words begin (at most the easing's first step)...
            assertTrue(name, s.heroAlphaAcross(wordsLeft.getValue(name), shift) <= s.FADE_ALPHAS[1] / 255f)
            // ...and whole at its middle, the subject's place in most backdrops.
            assertEquals(name, 1f, s.heroAlphaAcross(shift + s.HERO_FRAME_W / 2, shift), 0.001f)
        }
        // Beside the live picture, the picture's middle shows whole between the words and the window.
        val live = s.heroShift(window = true, pip = 1f)
        assertEquals(1f, s.heroAlphaAcross(s.RAIL + s.windowX(pip = true), live), 0.001f)
    }

    @Test fun theShadeFadesInFromTheLineSoTheBackgroundMeetsItWithoutAnEdge() {
        // None at the line where the page's background meets the banner (its card's left), all of it where the
        // words, the facts and the story start (HEADER_INSET in), on every page.
        assertEquals(0f, s.headerShadeRamp(-10f), 0f)
        assertEquals(0f, s.headerShadeRamp(0f), 0f)
        assertEquals(1f, s.headerShadeRamp(s.HEADER_INSET), 0f)
        assertEquals(1f, s.headerShadeRamp(s.HEADER_INSET + 100f), 0f)
        // Eased both ways (no corner where it starts or ends), rising steadily between.
        assertTrue(s.headerShadeRamp(2f) < 2f / s.HEADER_INSET)
        assertTrue(1f - s.headerShadeRamp(s.HEADER_INSET - 2f) < 2f / s.HEADER_INSET)
        var last = 0f
        for (i in 1..s.HEADER_INSET.toInt()) {
            val v = s.headerShadeRamp(i.toFloat())
            assertTrue(v > last)
            last = v
        }
        // As the gradient draws it: from clear to whole in even steps across the inset.
        val a = s.HEADER_SHADE_RAMP_ALPHAS
        assertEquals(0, a.first())
        assertEquals(255, a.last())
        for (i in a.indices) assertEquals((255 * s.headerShadeRamp(s.HEADER_INSET * i / (a.size - 1))).roundToInt(), a[i])
        // The background's band by the rail stays: the line is right of the rail on Home and on the wide banners.
        assertTrue(s.HOME_HEADER_SCREEN_X > s.RAIL)
        assertTrue(s.CONTENT_SCREEN_X > s.HOME_HEADER_SCREEN_X)
    }

    @Test fun theBakedEasingIsTheFadesStops() {
        assertEquals(0f, s.fadeEased(-1f), 0f)
        for (i in s.FADE_STOPS.indices) assertEquals(s.FADE_ALPHAS[i] / 255f, s.fadeEased(s.FADE_STOPS[i]), 0.0001f)
        assertEquals((0x24 + 0x80) / 2f / 255f, s.fadeEased(0.375f), 0.0001f)
        assertEquals(1f, s.fadeEased(2f), 0f)
    }

    @Test fun aCrossfadeNeverShowsThePageThroughMuch() {
        assertEquals(1f, s.artBeforeAlpha(0f), 0f)
        assertEquals(0f, s.artBeforeAlpha(1f), 0f)
        var last = 1f
        var worstDip = 0f
        var worstBump = 0f
        for (i in 0..100) {
            val f = i / 100f
            val before = s.artBeforeAlpha(f)
            assertTrue(before <= last + 0.0001f)
            last = before
            // A whole part: the next one drawn over the one before (which never stops covering).
            worstDip = maxOf(worstDip, 1f - (f + before * (1f - f)))
            // A part half faded in both pictures: no more than a little brighter on the way, as it was at the end.
            val half = 0.5f
            worstBump = maxOf(worstBump, half * f + half * before * (1f - half * f) - half)
        }
        // A plain crossfade (the one before fading out as the next fades in) shows the page through by a quarter.
        assertTrue("$worstDip", worstDip <= 0.09f)
        assertTrue("$worstBump", worstBump <= 0.12f)
    }
}
