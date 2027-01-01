package app.fireplayer.sports.ui

import android.graphics.Path
import kotlin.math.hypot

/**
 * A convex shape with round corners, such as the leaning plates on a game's card. Android draws one it knows to be convex
 * directly, and any other by way of a picture of it, made again for every size while a card grows. Worked out to the
 * letter, a leaning edge comes out bent inwards by a rounding error, and the shape is none: so where a corner begins and
 * ends is [OUT] of a pixel outside the edge.
 */
object Rounded {

    /** Takes the outline, a piece at a time ([Path], and its test's). */
    interface To {
        fun move(x: Float, y: Float)
        fun line(x: Float, y: Float)
        /** Round the corner at ([x], [y]) to ([toX], [toY]). */
        fun round(x: Float, y: Float, toX: Float, toY: Float)
    }

    /** The outline with its corners at [at] (x and y in turn, clockwise), each but the first [sharp] round, [r] from it each way. */
    fun outline(to: To, r: Float, sharp: Int, vararg at: Float) {
        val n = at.size / 2
        for (i in 0 until n) {
            val x = at[2 * i]
            val y = at[2 * i + 1]
            if (i < sharp) {
                if (i == 0) to.move(x, y) else to.line(x, y)
                continue
            }
            // The ways of the edge that comes to the corner, and of the one that leaves it; outside is to their left.
            val a = (i + n - 1) % n
            val b = (i + 1) % n
            val come = hypot(x - at[2 * a], y - at[2 * a + 1])
            val cx = (x - at[2 * a]) / come
            val cy = (y - at[2 * a + 1]) / come
            val go = hypot(at[2 * b] - x, at[2 * b + 1] - y)
            val gx = (at[2 * b] - x) / go
            val gy = (at[2 * b + 1] - y) / go
            val fromX = x - cx * r + cy * OUT
            val fromY = y - cy * r - cx * OUT
            if (i == 0) to.move(fromX, fromY) else to.line(fromX, fromY)
            to.round(x, y, x + gx * r + gy * OUT, y + gy * r - gx * OUT)
        }
    }

    /** This path becomes that shape ([outline]). */
    fun Path.rounded(r: Float, sharp: Int, vararg at: Float) {
        rewind()
        val path = this
        outline(object : To {
            override fun move(x: Float, y: Float) = path.moveTo(x, y)
            override fun line(x: Float, y: Float) = path.lineTo(x, y)
            override fun round(x: Float, y: Float, toX: Float, toY: Float) = path.quadTo(x, y, toX, toY)
        }, r, sharp, *at)
        close()
    }

    private const val OUT = 0.02f
}
