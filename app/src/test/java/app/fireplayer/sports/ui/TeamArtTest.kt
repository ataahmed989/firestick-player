package app.fireplayer.sports.ui

import app.fireplayer.sports.TeamColors
import app.fireplayer.vod.ui.VodSizes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The banner's art: where each side's colour is, and the film pages' fades. */
class TeamArtTest {

    private val colors = TeamColors.Pair(0xFF20307A.toInt(), 0xFF86103C.toInt())

    /** The pixel at [x], [y] dp of the screen. */
    private fun IntArray.at(x: Float, y: Float): Int {
        val col = ((x - VodSizes.RAIL) / (VodSizes.SCREEN_W - VodSizes.RAIL) * TeamArt.W).toInt()
        val row = (y / VodSizes.heroH() * TeamArt.H).toInt()
        return this[row * TeamArt.W + col]
    }

    private fun alpha(c: Int) = c ushr 24
    private fun red(c: Int) = c ushr 16 and 0xFF
    private fun blue(c: Int) = c and 0xFF

    @Test
    fun eachSidesColorIsBehindItsCrest() {
        val art = TeamArt.pixels(TeamArt.Of(colors, pip = false, crests = true))
        assertEquals(TeamArt.W * TeamArt.H, art.size)
        val one = art.at(VodSizes.CONTENT_SCREEN_X + SportsSizes.PAIR_ONE, VodSizes.VIEWPORT_TOP + SportsSizes.PAIR_Y)
        val two = art.at(VodSizes.CONTENT_SCREEN_X + SportsSizes.PAIR_TWO, VodSizes.VIEWPORT_TOP + SportsSizes.PAIR_Y)
        assertTrue(blue(one) > 2 * red(one) - 40 && alpha(one) > 230)
        assertTrue(red(two) > 1.5 * blue(two) && alpha(two) > 240)
    }

    @Test
    fun itFadesAsTheFilmPagesHeroDoes() {
        val art = TeamArt.pixels(TeamArt.Of(colors, pip = false, crests = false))
        // Clear at the rail and behind the words' beginning, and at its foot; whole above that at the right.
        assertEquals(0, alpha(art.at(VodSizes.RAIL + 1, 100f)))
        assertTrue(alpha(art.at(VodSizes.CONTENT_SCREEN_X + 60, 100f)) < 20)
        assertTrue(alpha(art.at(900f, VodSizes.heroH() - 2)) < 12)
        val whole = alpha(art.at(900f, 10f))
        assertEquals(whole, alpha(art.at(900f, 200f)))
        assertTrue(whole in 200..235)
        for (x in listOf(300f, 420f, 540f)) {
            val want = VodSizes.heroAlphaAcross(x, VodSizes.TITLE_ART_SHIFT) * whole
            assertEquals(want, alpha(art.at(x, 100f)).toFloat(), 9f)
        }
        // The rows begin higher on a team's page: so does the fade.
        val team = TeamArt.pixels(TeamArt.Of(colors, pip = false, crests = false, up = SportsSizes.rowsUp(pip = false)))
        assertEquals(0, alpha(team.at(900f, 250f)))
        assertEquals(whole, alpha(team.at(900f, 100f)))
    }

    @Test
    fun besideTheLivePictureBothColorsShowLeftOfIt() {
        val art = TeamArt.pixels(TeamArt.Of(colors, pip = true, crests = false))
        val left = art.at(280f, 110f)
        val right = art.at(520f, 110f)
        assertTrue(blue(left) > 2 * red(left) - 40 && alpha(left) > 90)
        assertTrue(red(right) > 1.5 * blue(right) && alpha(right) > 200)
        // Round the picture too: above it and at the screen's edge.
        assertTrue(alpha(art.at(700f, 20f)) > 200 && alpha(art.at(950f, 150f)) > 200)
        assertEquals(0f, SportsSizes.rowsUp(pip = true), 0f)
    }
}
