package app.fireplayer.sports

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The two grounds of a game's art, one in each side's colour ([Side.color], or its second, [Side.other]). Made even:
 * none so light that white words are lost on it, none so dark that it's lost on the page, none glaring. The two can
 * always be told apart; a side without a colour of its own (black, white, silver, or none given) has a neutral one.
 *
 * Reckoned in OKLab, where equal steps look equal. Pure.
 */
object TeamColors {

    /** The ground of the side shown first and of the other, opaque. */
    data class Pair(val first: Int, val second: Int)

    /** How far apart two grounds are at least. */
    const val FAR = 0.13

    /** Less colourful than this is black, gray or white. */
    private const val COLORFUL = 0.045
    private const val MOST_COLOR = 0.18
    private const val DARKEST = 0.33
    private const val LIGHTEST = 0.50
    private val CHARCOAL = Lab.of(0xFF343B45.toInt())
    private val STEEL = Lab.of(0xFF5B6470.toInt())

    /** A hard court and what's round it: players have no colours. */
    private val COURT = Pair(0xFF1F5A94.toInt(), 0xFF2C6E4E.toInt())

    /** The feed's "860038", opaque; 0 when it isn't one. */
    fun read(hex: String): Int = if (hex.length == 6 && hex.all { it.digitToIntOrNull(16) != null }) hex.toInt(16) or (0xFF shl 24) else 0

    fun of(g: Game): Pair = if (g.league.tennis) COURT else of(g.first, g.second)

    fun of(first: Side, second: Side): Pair = pick(grounds(first.color, first.other), grounds(second.color, second.other))

    /** One team's own art: its colour and its second, or its one colour all over; of a team without any, two neutrals. */
    fun of(color: Int, other: Int): Pair {
        val all = grounds(color, other)
        val own = all.dropLast(NEUTRALS)
        val first = own.firstOrNull() ?: return pick(all.take(1), all.drop(1))
        val second = own.getOrNull(1)?.takeIf { it.to(first) >= FAR } ?: first
        return Pair(first.argb(), second.argb())
    }

    fun apart(a: Int, b: Int): Double = Lab.of(a).to(Lab.of(b))

    /** What a side can have, what it has first of all first, the [NEUTRALS] last. */
    private fun grounds(color: Int, other: Int): List<Lab> {
        val out = ArrayList<Lab>(4)
        for (c in intArrayOf(color, other)) if (c != 0) ground(Lab.of(c))?.let { out += it }
        // Dark for a black side, lighter for a white or silver one.
        val light = color != 0 && Lab.of(color).l >= LIGHT
        out += if (light) STEEL else CHARCOAL
        out += if (light) CHARCOAL else STEEL
        return out
    }

    /** The two nearest the front of their lists that are [FAR] apart, the farthest of several as near. */
    private fun pick(a: List<Lab>, b: List<Lab>): Pair {
        for (sum in 0..a.size + b.size - 2) {
            var best: Pair? = null
            var most = FAR
            for (i in a.indices) {
                val j = sum - i
                if (j !in b.indices) continue
                val d = a[i].to(b[j])
                if (d >= most) {
                    most = d
                    best = Pair(a[i].argb(), b[j].argb())
                }
            }
            if (best != null) return best
        }
        return Pair(a[0].argb(), b.last().argb())
    }

    /** [c] as a ground; null when there's no colour in it. */
    private fun ground(c: Lab): Lab? {
        val chroma = hypot(c.a, c.b)
        if (chroma < COLORFUL) return null
        val l = c.l.coerceIn(DARKEST, LIGHTEST)
        // Made darker it keeps no more colour than its share.
        val to = minOf(chroma * minOf(1.0, l / c.l * 1.08), MOST_COLOR)
        var hue = (atan2(c.b, c.a) * 180 / PI + 360) % 360
        // Dark yellow is olive: it goes to gold instead.
        if (hue > GOLD && hue < GREEN) hue = GOLD - (if (hue > LEMON) 6 else 3) * minOf(1.0, (c.l - l).coerceAtLeast(0.0) / 0.3)
        val r = hue * PI / 180
        return Lab(l, to * cos(r), to * sin(r))
    }

    private const val NEUTRALS = 2
    private const val LIGHT = 0.6
    private const val GOLD = 84.0
    private const val LEMON = 100.0
    private const val GREEN = 125.0

    private class Lab(val l: Double, val a: Double, val b: Double) {

        fun to(o: Lab): Double = sqrt((l - o.l).pow(2) + (a - o.a).pow(2) + (b - o.b).pow(2))

        fun argb(): Int {
            val x = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
            val y = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
            val z = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
            return (0xFF shl 24) or
                (channel(4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z) shl 16) or
                (channel(-1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z) shl 8) or
                channel(-0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z)
        }

        companion object {
            fun of(argb: Int): Lab {
                val r = linear(argb ushr 16 and 0xFF)
                val g = linear(argb ushr 8 and 0xFF)
                val b = linear(argb and 0xFF)
                val x = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
                val y = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
                val z = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
                return Lab(
                    0.2104542553 * x + 0.7936177850 * y - 0.0040720468 * z,
                    1.9779984951 * x - 2.4285922050 * y + 0.4505937099 * z,
                    0.0259040371 * x + 0.7827717662 * y - 0.8086757660 * z,
                )
            }

            private fun linear(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }

            private fun channel(v: Double): Int =
                ((if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055) * 255 + 0.5).toInt().coerceIn(0, 255)
        }
    }
}
