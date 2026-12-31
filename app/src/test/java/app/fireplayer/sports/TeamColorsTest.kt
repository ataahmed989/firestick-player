package app.fireplayer.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class TeamColorsTest {

    /** What eight bits a channel leave of it. */
    private val FAR = TeamColors.FAR - 0.005

    private fun side(color: String, other: String = "") = Side("1", "A", color = TeamColors.read(color), other = TeamColors.read(other))

    private fun channel(c: Int, shift: Int) = ((c ushr shift) and 0xFF) / 255.0

    /** How light a ground is, as contrast with white words is reckoned. */
    private fun light(c: Int): Double {
        fun lin(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(channel(c, 16)) + 0.7152 * lin(channel(c, 8)) + 0.0722 * lin(channel(c, 0))
    }

    private fun contrast(c: Int) = 1.05 / (light(c) + 0.05)

    /** Real ones: the American leagues' and some clubs', as the feed gives them. */
    private val real = listOf(
        "860038" to "bc945c", "1d428a" to "c8102e", "552583" to "fdb927", "0a2240" to "b4975a", "000000" to "c4ced4", "008ca8" to "1d1060", "00471b" to "eee1c6",
        "c8102e" to "fdb927", "0150b5" to "9ca0a3", "ffb612" to "000000", "203731" to "ffb612", "fb4f14" to "002244", "a5acaf" to "000000", "ffffff" to "00529f",
        "ffcd00" to "1d428a", "ef0107" to "ffffff", "6cabdd" to "1c2c5b", "fde100" to "000000", "d71920" to "ffffff", "003399" to "ffffff", "" to "",
    )

    @Test
    fun readsTheFeedsColors() {
        assertEquals(0xFF860038.toInt(), TeamColors.read("860038"))
        // Black is a colour, none given isn't.
        assertEquals(0xFF000000.toInt(), TeamColors.read("000000"))
        for (none in listOf("", "null", "12345", "1234567", "-12345", "gggggg", "#86003")) assertEquals(none, 0, TeamColors.read(none))
    }

    @Test
    fun whiteWordsReadOnEveryGround() {
        for ((a, b) in real) for ((c, d) in real) {
            val p = TeamColors.of(side(a, b), side(c, d))
            for (ground in listOf(p.first, p.second)) {
                assertEquals(0xFF, ground ushr 24)
                assertTrue("$a/$b $c/$d ${Integer.toHexString(ground)} ${contrast(ground)}", contrast(ground) >= 4.0)
            }
        }
    }

    @Test
    fun theTwoSidesAreAlwaysToldApart() {
        for ((a, b) in real) for ((c, d) in real) {
            val p = TeamColors.of(side(a, b), side(c, d))
            assertTrue("$a/$b $c/$d", TeamColors.apart(p.first, p.second) >= FAR)
        }
    }

    @Test
    fun aTeamKeepsItsOwnColor() {
        // Wine stays wine, blue stays blue, whoever they play.
        val cavaliers = side("860038", "bc945c")
        val wine = TeamColors.of(cavaliers, side("1d428a", "c8102e")).first
        assertEquals(wine, TeamColors.of(cavaliers, side("00471b", "eee1c6")).first)
        assertTrue(channel(wine, 16) > 2 * channel(wine, 8) && channel(wine, 16) > 1.5 * channel(wine, 0))
        // Two reds: the one with another colour of its own takes that.
        val two = TeamColors.of(side("c8102e", "fdb927"), side("ce1141", "ffffff"))
        assertNotEquals(two.first, two.second)
    }

    @Test
    fun yellowTurnsToGoldNotOlive() {
        for (yellow in listOf("fde100", "ffcd00", "ffb612", "fdb927")) {
            val c = TeamColors.of(side(yellow), side("1d428a")).first
            assertTrue(Integer.toHexString(c), channel(c, 16) > 1.2 * channel(c, 8))
        }
    }

    @Test
    fun blackWhiteAndSilverAreNeutral() {
        for (plain in listOf("000000", "ffffff", "a5acaf", "")) {
            val c = TeamColors.of(side(plain), side("1d428a")).first
            val most = maxOf(channel(c, 16), channel(c, 8), channel(c, 0))
            val least = minOf(channel(c, 16), channel(c, 8), channel(c, 0))
            assertTrue(plain, most - least < 0.1)
        }
        // A white club with a second colour wears that.
        val real = TeamColors.of(side("ffffff", "00529f"), side("a50044")).first
        assertTrue(channel(real, 0) > channel(real, 16) + 0.2)
    }

    @Test
    fun aTeamsOwnPageHasItsTwoColors() {
        val p = TeamColors.of(TeamColors.read("552583"), TeamColors.read("fdb927"))
        assertEquals(TeamColors.of(side("552583", "fdb927"), side("000000")).first, p.first)
        assertTrue(channel(p.second, 16) > channel(p.second, 0))
        // One with a single colour has it all over, whether its second is cream or not given; one with none, two neutrals.
        for (second in listOf("eee1c6", "")) TeamColors.of(TeamColors.read("00471b"), TeamColors.read(second)).let {
            assertEquals(it.first, it.second)
            assertTrue(channel(it.first, 8) > channel(it.first, 16) + 0.1)
        }
        val black = TeamColors.of(TeamColors.read("000000"), TeamColors.read("ffffff"))
        assertTrue(TeamColors.apart(black.first, black.second) >= FAR)
    }

    @Test
    fun aTennisMatchIsOnACourt() {
        val g = Game("t", League.MENS_TENNIS, 0, Game.State.SOON, Side("1", "A"), Side("2", "B"))
        val p = TeamColors.of(g)
        assertTrue(contrast(p.first) >= 4.0 && contrast(p.second) >= 4.0 && TeamColors.apart(p.first, p.second) >= FAR)
    }
}
