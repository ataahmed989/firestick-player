package app.fireplayer.vod.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import app.fireplayer.shell.Tokens
import app.fireplayer.ui.SoftCull

/**
 * A page's header and rows, one under the other: the header band ([headerH], 216 dp on the tab pages, the title page's
 * 302 dp header block), [headerGap] (16 dp; none on the title page), then each row shown (rows that are GONE take no
 * room). Laid out once, and again only when a row appears, goes or changes; the page's Spring then moves it with
 * translationY alone, so the header slides up out of view with the rows. [onRowsMoved] runs after a layout that moved
 * rows, before it's drawn, so the page can keep the chosen row where it was on screen.
 *
 * Only the rows near what its viewport shows are drawn ([VisibleSpan]): the screen's drawing leaves out the rows well
 * above and below it (they're marked [TitleRow.offWindow], so nothing of them is recorded either), and is made again
 * only when the scroll has moved a quarter of the viewport. A software drawing (the page glass copy) leaves out the
 * rows outside its clip ([SoftCull]).
 */
@SuppressLint("ViewConstructor")
class PageColumn(
    context: Context,
    private val t: Tokens,
    headerHDp: Float = VodSizes.HEADER_H,
    headerGapDp: Float = VodSizes.HEADER_GAP,
) : ViewGroup(context) {

    /** The header band: Home's header card and window, or the other pages' header card. */
    var header: View? = null
        set(v) {
            field?.let { removeView(it) }
            field = v
            if (v != null) addView(v, 0)
        }

    /** Called after a layout that moved rows (main thread, before drawing). */
    var onRowsMoved: (() -> Unit)? = null

    /**
     * Room the column keeps under its header even with no rows, px: what hangs under the header there (the Search
     * bar's trash button's name) is drawn inside the column's bounds, so the viewport doesn't cut it.
     */
    var roomUnderHeader = 0
        set(v) {
            if (field == v) return
            field = v
            requestLayout()
        }

    /** More room between the header and the first row, px: Search's results start under the live picture. */
    var headerExtra = 0
        set(v) {
            if (field == v) return
            field = v
            requestLayout()
        }

    private val headerH = t.dp(headerHDp)
    private val headerGap = t.dp(headerGapDp)
    private var tops = IntArray(0)
    /** How far a row's drawing may reach past its bounds (a grown card's ring and glow), px. */
    private val spillPx = t.dp(VodSizes.CULL_SPILL)

    // What the screen's drawing holds: rows in [winStart, winEnd) of the column, for any scroll in bucket [cullBucket]
    // of [cullStep] px (0: not worked out yet, everything is drawn).
    private var cullStep = 0
    private var cullBucket = Int.MIN_VALUE
    private var winStart = Int.MIN_VALUE
    private var winEnd = Int.MAX_VALUE

    init {
        clipChildren = false
        clipToPadding = false
    }

    /** Top of child [row] (a [TitleRow] in this column) in the column, px; -1 when it's not shown. */
    fun topOf(row: View): Int {
        val i = indexOfChild(row)
        return if (i < 0 || row.visibility == GONE || i >= tops.size) -1 else tops[i]
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        var h = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            val ch = if (c === header) headerH else (c as? TitleRow)?.bandHeight ?: c.layoutParams.height.coerceAtLeast(0)
            c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
            h += ch + if (c === header) headerGap + headerExtra else 0
        }
        // Taller than the viewport it sits in: the parent's limit doesn't apply.
        setMeasuredDimension(w, maxOf(h, headerH + roomUnderHeader))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val now = IntArray(childCount) { -1 }
        var y = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.layout(0, y, c.measuredWidth, y + c.measuredHeight)
            now[i] = y
            y += c.measuredHeight + if (c === header) headerGap + headerExtra else 0
        }
        val moved = !now.contentEquals(tops)
        tops = now
        if (moved) onRowsMoved?.invoke()
    }

    /** The page's scroll: drawn again only as it enters another bucket of the window ([VisibleSpan]). */
    override fun setTranslationY(translationY: Float) {
        super.setTranslationY(translationY)
        if (cullStep > 0) {
            val b = VisibleSpan.bucket(-translationY, cullStep)
            if (b != cullBucket) {
                cullBucket = b
                invalidate()
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (canvas.isHardwareAccelerated) placeWindow()
        super.dispatchDraw(canvas)
    }

    /** Works out what the screen's drawing holds now, and marks each row in it or out of it. */
    private fun placeWindow() {
        val clipper = CullPlace.clipper(this)
        val size = clipper?.height ?: 0
        if (clipper == null || size <= 0) {
            cullStep = 0
            winStart = Int.MIN_VALUE
            winEnd = Int.MAX_VALUE
        } else {
            val step = (size / 4).coerceAtLeast(1)
            val margin = size / 2
            val off = CullPlace.offsetIn(this, clipper, vertical = true)
            cullStep = step
            cullBucket = VisibleSpan.bucket(-translationY, step)
            winStart = VisibleSpan.windowStart(cullBucket, step, off, margin)
            winEnd = VisibleSpan.windowEnd(cullBucket, step, off, size, margin)
        }
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c is TitleRow && c.visibility == VISIBLE) c.offWindow = outside(c)
        }
    }

    private fun outside(c: View): Boolean {
        val s = (c.top + c.translationY).toInt() - spillPx
        val e = (c.bottom + c.translationY).toInt() + spillPx
        return VisibleSpan.outside(s, e, winStart, winEnd)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (canvas.isHardwareAccelerated) {
            // The screen: the rows near what the viewport shows.
            if (outside(child)) return false
        } else if (SoftCull.skip(canvas, child, spillPx.toFloat())) {
            // A software drawing (the page glass copy) leaves out the rows it can't show.
            return false
        }
        return super.drawChild(canvas, child, drawingTime)
    }
}
