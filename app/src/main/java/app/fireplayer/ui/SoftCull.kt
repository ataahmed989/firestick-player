package app.fireplayer.ui

import android.graphics.Canvas
import android.graphics.RectF
import android.os.Build
import android.view.View

/**
 * Skips what a software drawing can't show. The page's column, its rows and their strips don't clip their children
 * (a chosen card's ring and glow reach past it), and View only leaves out children it clips; so a software drawing of the
 * page (the page glass copy, [PageGlass]) drew every row and every card, the ones far off screen too. A child none of
 * whose drawing, [spill] px round it, lies in the canvas's clip is left out instead: it would have drawn nothing there.
 * Hardware drawing (the screen) isn't touched here.
 */
object SoftCull {
    private val box = RectF()

    /**
     * A software draw (the page glass copy) skips [child] when nothing of it, [spill] px around it (shadows, glows),
     * is in the clip. Main thread.
     */
    fun skip(canvas: Canvas, child: View, spill: Float): Boolean {
        if (canvas.isHardwareAccelerated) return false
        box.set(0f, 0f, child.width.toFloat(), child.height.toFloat())
        // Grown cards and moved ones: where it's drawn, not where it's laid out.
        val m = child.matrix
        if (!m.isIdentity) m.mapRect(box)
        box.offset(child.left.toFloat(), child.top.toFloat())
        box.inset(-spill, -spill)
        return reject(canvas, box)
    }

    @Suppress("DEPRECATION")
    private fun reject(canvas: Canvas, r: RectF): Boolean =
        if (Build.VERSION.SDK_INT >= 30) canvas.quickReject(r) else canvas.quickReject(r, Canvas.EdgeType.AA)
}
