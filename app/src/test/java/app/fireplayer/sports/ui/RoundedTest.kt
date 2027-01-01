package app.fireplayer.sports.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The leaning shapes on a game's card are convex to Android on every screen, so it draws them directly. */
class RoundedTest {

    /** The outline's points as Android's drawing code goes through them: every turn to the same side, none left to a rounding error. */
    private class Turns : Rounded.To {
        val points = ArrayList<Pair<Float, Float>>()
        override fun move(x: Float, y: Float) { points += x to y }
        override fun line(x: Float, y: Float) { points += x to y }
        override fun round(x: Float, y: Float, toX: Float, toY: Float) { points += x to y; points += toX to toY }

        /** The smallest turn of all: how far to the right, as the cross product of the two ways. */
        fun least(): Float {
            val n = points.size
            return points.indices.minOf { i ->
                val (ax, ay) = points[i]
                val (bx, by) = points[(i + 1) % n]
                val (cx, cy) = points[(i + 2) % n]
                (bx - ax) * (cy - by) - (by - ay) * (cx - bx)
            }
        }
    }

    private fun turns(r: Float, sharp: Int, vararg at: Float) = Turns().apply { Rounded.outline(this, r, sharp, *at) }

    /** A card's measures on a screen of [density]: the large one's, and the small one's. */
    private fun sizes(density: Float) = listOf(density, density * 183f / 253f)

    private val densities = listOf(1f, 1.33125f, 1.5f, 2f, 2.625f, 3f, 4f)

    @Test
    fun aPlateAndATabOfEveryWidthAreConvex() {
        for (d in densities) for (k in sizes(d)) {
            val x = 253f * k / 2f
            var half = 18f
            while (half < 100f) {
                val lean = 15.5f * k * 0.36f
                val y = 60f * k
                val h = 15.5f * k
                val w = half * k
                val plate = turns(4f * k, 0, x - w + lean, y - h, x + w + lean, y - h, x + w - lean, y + h, x - w - lean, y + h).least()
                assertTrue("plate $half at $k: $plate", plate > SURE)
                val in2 = 23.5f * k * 0.36f / 2f
                val tab = turns(3f * k, 2, x - w - in2, 0f, x + w + in2, 0f, x + w - in2, 23.5f * k, x - w + in2, 23.5f * k).least()
                assertTrue("tab $half at $k: $tab", tab > SURE)
                half += 0.13f
            }
        }
    }

    @Test
    fun itsCornersAreWhereTheyAreAskedFor() {
        val p = turns(2f, 0, 0f, 0f, 10f, 0f, 10f, 20f, 0f, 20f).points
        // A beginning, the corner and an end for each of four.
        assertEquals(12, p.size)
        assertEquals(0f to 0f, p[1])
        assertEquals(10f to 0f, p[4])
        assertEquals(10f to 20f, p[7])
        assertEquals(0f to 20f, p[10])
        // They lie on the edges, 2 from the corner, to a fraction of a pixel nobody sees.
        for ((at, x, y) in listOf(Triple(p[0], 0f, 2f), Triple(p[2], 2f, 0f), Triple(p[3], 8f, 0f), Triple(p[5], 10f, 2f))) {
            assertTrue("$at", abs(at.first - x) < 0.05f && abs(at.second - y) < 0.05f)
        }
        // Two sharp ones first.
        val t = turns(2f, 2, 0f, 0f, 10f, 0f, 10f, 20f, 0f, 20f).points
        assertEquals(listOf(0f to 0f, 10f to 0f), t.take(2))
        assertEquals(8, t.size)
    }

    private companion object {
        /** Far more than sums of numbers this size are ever off by. */
        const val SURE = 0.03f
    }
}
