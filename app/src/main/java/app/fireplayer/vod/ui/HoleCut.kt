package app.fireplayer.vod.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/**
 * The live picture's place left clear in what a view draws (a SurfaceView behind the window shows there, as through
 * the wallpaper's hole, [app.fireplayer.shell.WallpaperView.setHole]): a rounded rectangle, only below a cut. What's
 * drawn round it is four plain strips (above, below, left and right of it) and its corners, a thick rounded outline
 * whose inner edge is the hole's, so nothing is clipped to a path and nothing is made as it moves. The hero's picture
 * ([HeaderArt]) and its shading ([VodHeader]) both leave it.
 */
internal class HoleCut {
    private val hole = RectF()
    private var radius = 0f
    private var cut = 0f
    private val ring = RectF()
    private var ringRadius = 0f
    private var ringWidth = 0f
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE }

    val isEmpty: Boolean get() = hole.isEmpty

    /**
     * The hole at [rect] (null or empty: none), its corners [radius] round, only below [cutAbove]: false when that's
     * what it was (nothing to draw again). Nothing is made: it's called every frame while the place moves.
     */
    fun set(rect: RectF?, radius: Float, cutAbove: Float): Boolean {
        val same = radius == this.radius && cutAbove == cut && (if (rect == null || rect.isEmpty) hole.isEmpty else rect == hole)
        if (same) return false
        if (rect == null) hole.setEmpty() else hole.set(rect)
        this.radius = radius
        cut = cutAbove
        val k = if (hole.isEmpty) 0f else minOf(radius, hole.width() / 2, hole.height() / 2)
        ringWidth = if (k > 0f) maxOf(k, 2f) else 0f
        if (ringWidth > 0f) {
            val half = ringWidth / 2
            ring.set(hole.left - half, hole.top - half, hole.right + half, hole.bottom + half)
            ringRadius = k + half
        }
        return true
    }

    /** Whether the hole reaches into [box] (otherwise the box is drawn whole). */
    fun meets(box: RectF): Boolean =
        !hole.isEmpty && hole.left < box.right && box.left < hole.right && maxOf(hole.top, cut) < box.bottom && box.top < hole.bottom

    /** [paint] over [l], [t], [r], [b] round the hole: the strips, then its corners inside the hole's box. */
    fun drawRound(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, paint: Paint) {
        if (r <= l || b <= t) return
        val hl = hole.left.coerceIn(l, r)
        val hr = hole.right.coerceIn(hl, r)
        val ht = maxOf(hole.top, cut).coerceIn(t, b)
        val hb = hole.bottom.coerceIn(ht, b)
        if (ht > t) canvas.drawRect(l, t, r, ht, paint)
        if (b > hb) canvas.drawRect(l, hb, r, b, paint)
        if (hl > l && hb > ht) canvas.drawRect(l, ht, hl, hb, paint)
        if (r > hr && hb > ht) canvas.drawRect(hr, ht, r, hb, paint)
        if (ringWidth <= 0f || hr <= hl || hb <= ht) return
        // Only inside the hole's box (the strips are drawn already): its corners, square where it's cut.
        ringPaint.shader = paint.shader
        ringPaint.alpha = paint.alpha
        ringPaint.isDither = paint.isDither
        ringPaint.strokeWidth = ringWidth
        canvas.save()
        canvas.clipRect(hl, ht, hr, hb)
        canvas.drawRoundRect(ring, ringRadius, ringRadius, ringPaint)
        canvas.restore()
    }
}
