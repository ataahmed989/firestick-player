package app.fireplayer.ui

import app.fireplayer.ui.InfoPods.Fact
import org.junit.Assert.assertEquals
import org.junit.Test

class InfoPodsFitTest {
    // Pods 40, 50, 30 and 100 px wide, 12 px apart: they end 40, 102, 144 and 256 px from the row's start.
    private val widths = floatArrayOf(40f, 50f, 30f, 100f)
    private val gap = 12f

    @Test
    fun allShowWhenTheyFit() {
        assertEquals(4, InfoPodsFit.shown(widths, gap, 256f))
        assertEquals(4, InfoPodsFit.shown(widths, gap, 900f))
    }

    @Test
    fun theLastOnesGoWholeNeverOneCutShort() {
        assertEquals(3, InfoPodsFit.shown(widths, gap, 255f))
        assertEquals(3, InfoPodsFit.shown(widths, gap, 144f))
        assertEquals(2, InfoPodsFit.shown(widths, gap, 143.5f))
        assertEquals(1, InfoPodsFit.shown(widths, gap, 101f))
        assertEquals(1, InfoPodsFit.shown(widths, gap, 40f))
    }

    @Test
    fun aPodThatDoesntFitTakesTheOnesAfterItWithIt() {
        // The wide third pod doesn't fit: the small fourth, which would, goes too, so the order is kept.
        assertEquals(2, InfoPodsFit.shown(floatArrayOf(40f, 50f, 300f, 20f), gap, 200f))
    }

    @Test
    fun theGapIsOnlyBetweenTwoPods() {
        // One pod as wide as the row fits: no gap before or after it.
        assertEquals(1, InfoPodsFit.shown(floatArrayOf(80f), gap, 80f))
        // Two: their widths and one gap.
        assertEquals(2, InfoPodsFit.shown(floatArrayOf(30f, 30f), gap, 72f))
        assertEquals(1, InfoPodsFit.shown(floatArrayOf(30f, 30f), gap, 71.9f))
    }

    @Test
    fun noneWhenNotEvenTheFirstFits() {
        assertEquals(0, InfoPodsFit.shown(widths, gap, 39f))
        assertEquals(0, InfoPodsFit.shown(widths, gap, 0f))
        assertEquals(0, InfoPodsFit.shown(FloatArray(0), gap, 500f))
    }

    @Test
    fun aPodIsItsPaddingAtBothEndsItsStarAndItsWords() {
        assertEquals(20f + 31f + 20f, InfoPodsFit.podWidth(31f, 20f), 0.001f)
        // A rating: its star and the gap after it, then its number.
        assertEquals(20f + 24f + 7f + 22f + 20f, InfoPodsFit.podWidth(22f, 20f, 24f, 7f), 0.001f)
        // No star: no gap for one.
        assertEquals(20f + 22f + 20f, InfoPodsFit.podWidth(22f, 20f, 0f, 7f), 0.001f)
    }

    @Test
    fun aPlainFactsLineIsOnePodAFactTheRatingAStar() {
        assertEquals(
            listOf(Fact("2025"), Fact("3h 18m"), Fact("7.2", star = true), Fact("PG-13"), Fact("Action, Adventure, Drama")),
            Fact.of("2025 · 3h 18m · ★ 7.2 · PG-13 · Action, Adventure, Drama"),
        )
        assertEquals(listOf(Fact("S2 E5"), Fact("12m left")), Fact.of("S2 E5 · 12m left"))
    }

    @Test
    fun podsReadOutAsTheLine() {
        val pods = listOf(Fact("2012–2014"), Fact("4 seasons"), Fact("Ended"), Fact("8.3", star = true), Fact("TV-Y7"))
        assertEquals("2012–2014 · 4 seasons · Ended · ★ 8.3 · TV-Y7", Fact.line(pods))
        assertEquals(pods, Fact.of(Fact.line(pods)))
        assertEquals("★ 8.3", Fact("8.3", star = true).line)
        assertEquals("8.3", Fact("8.3").line)
    }

    @Test
    fun emptyPartsAndALoneStarAreLeftOut() {
        assertEquals(emptyList<Fact>(), Fact.of(""))
        assertEquals(emptyList<Fact>(), Fact.of("   "))
        assertEquals(listOf(Fact("2024")), Fact.of("2024 ·  · ★ "))
    }
}
