package app.fireplayer.vod.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import app.fireplayer.shell.Tokens
import app.fireplayer.sports.ui.SportsCard
import app.fireplayer.ui.SoftCull
import app.fireplayer.vod.RowStyle
import kotlin.math.roundToInt

/**
 * A row's items at fixed places, laid out once (and again only when the row's length changes): item i at i x the
 * row's pitch, or, for chips (genres, a show's seasons), one after another at their own widths. It's wider than the
 * screen and never scrolls itself (no scrolling view moves it when an item takes focus): the row's
 * [app.fireplayer.ui.RowMotion] moves it with translationX alone. It doesn't clip, so the white ring round the chosen
 * card shows. Each item grows from its left edge about the middle of its picture ([VodSizes.pivotY]).
 *
 * Only the cards near what the page shows are drawn ([VisibleSpan]): the screen's drawing leaves out the cards well
 * off either side (marked [CardView.offWindow], so nothing of them is recorded either), and all of them while its row is
 * out of sight ([TitleRow.offWindow]); it's made again only when the row's motion has moved a card's width or so. A
 * software drawing (the page glass copy) leaves out the cards outside its clip ([SoftCull]).
 */
@SuppressLint("ViewConstructor")
class CardStrip(
    context: Context,
    private val t: Tokens,
    private val style: RowStyle,
    /** The browse pages' larger cards ([VodSizes]). */
    private val large: Boolean = false,
) : ViewGroup(context) {

    private val pitch = t.dpf(VodSizes.pitch(style, large))
    private val itemW = t.dp(VodSizes.itemW(style, large))
    private val cardH = t.dp(VodSizes.cardH(style, large))
    private val cardTop = t.dp(VodSizes.cardTop(style, large))
    private val pivotY = t.dpf(VodSizes.pivotY(style, large))
    /** A row whose cards stay in place grows its chosen card about its middle; the others from the left edge. */
    private val pivotX = if (VodSizes.still(style)) itemW / 2f else 0f
    private val chipGap = t.dp(VodSizes.CHIP_GAP)
    private val chips = VodSizes.isChips(style)
    /** How far a card's drawing may reach past its bounds (its ring and glow), px. */
    private val spillPx = t.dp(VodSizes.CULL_SPILL)

    // What the screen's drawing holds: cards in [winStart, winEnd) of the strip, for any motion in bucket [cullBucket]
    // of [cullStep] px (0: not worked out yet, everything is drawn); none while [allOff] (the row is out of sight).
    private var cullStep = 0
    private var cullBucket = Int.MIN_VALUE
    private var winStart = Int.MIN_VALUE
    private var winEnd = Int.MAX_VALUE
    private var allOff = false

    init {
        clipChildren = false
        clipToPadding = false
    }

    /** Item [i]'s left edge, px: known without a layout pass (chips: once laid out). */
    fun itemLeft(i: Int): Float {
        if (chips) return getChildAt(i)?.left?.toFloat() ?: 0f
        return (i * pitch).roundToInt().toFloat()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = t.dp(VodSizes.stripH(style, large))
        var w = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (chips) {
                c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(cardH, MeasureSpec.EXACTLY))
                w += c.measuredWidth + if (i > 0) chipGap else 0
            } else {
                c.measure(MeasureSpec.makeMeasureSpec(itemW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cardH, MeasureSpec.EXACTLY))
                w = itemLeft(i).toInt() + itemW
            }
        }
        // Wider than the screen: the parent's limit doesn't apply.
        setMeasuredDimension(w + t.dp(VodSizes.extra(style, large)), h)
    }

    override fun onLayout(changed: Boolean, l: Int, top: Int, r: Int, b: Int) {
        var x = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val left = if (chips) x else itemLeft(i).toInt()
            c.layout(left, cardTop, left + c.measuredWidth, cardTop + c.measuredHeight)
            x = left + c.measuredWidth + chipGap
            // Grows from its left edge, about the middle of its picture (the Episodes sheet's pivot).
            if (c !is RankedItem) {
                c.pivotX = pivotX
                c.pivotY = pivotY
            }
        }
    }

    /**
     * Item [from] to place [to] (a card being moved): the items between move along one place, each put at its new
     * place at once; nothing is measured or laid out again. A focused item keeps focus.
     */
    fun moveItem(from: Int, to: Int) {
        val v = getChildAt(from) ?: return
        if (to !in 0 until childCount || chips) return
        detachViewFromParent(from)
        attachViewToParent(v, to, v.layoutParams)
        for (i in minOf(from, to)..maxOf(from, to)) {
            val c = getChildAt(i)
            c.offsetLeftAndRight(itemLeft(i).toInt() - c.left)
        }
        invalidate()
    }

    /** The strip's width once laid out, px: how far its chips reach (a row of season pills moves only past its view). */
    val contentWidth: Int get() = if (childCount == 0) 0 else getChildAt(childCount - 1).right

    // Nothing above this strip scrolls to show a focused item: the row's motion places it.
    override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean = true

    override fun shouldDelayChildPressedState(): Boolean = false

    /** The row's motion: drawn again only as it enters another bucket of the window ([VisibleSpan]). */
    override fun setTranslationX(translationX: Float) {
        super.setTranslationX(translationX)
        if (cullStep > 0) {
            val b = VisibleSpan.bucket(-translationX, cullStep)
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

    /** Works out what the screen's drawing holds now, and marks each card in it or out of it. */
    private fun placeWindow() {
        allOff = (parent as? TitleRow)?.offWindow == true
        val clipper = CullPlace.clipper(this)
        val size = clipper?.width ?: 0
        if (allOff || clipper == null || size <= 0) {
            cullStep = 0
            winStart = Int.MIN_VALUE
            winEnd = Int.MAX_VALUE
        } else {
            val first = getChildAt(0)?.width ?: 0
            val step = (if (first > 0) first else size / 8).coerceAtLeast(1)
            val margin = maxOf(2 * step, size / 4)
            val off = CullPlace.offsetIn(this, clipper, vertical = false)
            cullStep = step
            cullBucket = VisibleSpan.bucket(-translationX, step)
            winStart = VisibleSpan.windowStart(cullBucket, step, off, margin)
            winEnd = VisibleSpan.windowEnd(cullBucket, step, off, size, margin)
        }
        for (i in 0 until childCount) {
            when (val c = getChildAt(i)) {
                is CardView -> c.offWindow = outside(c)
                is RankedItem -> c.offWindow = outside(c)
                is SportsCard -> c.offWindow = outside(c)
            }
        }
    }

    private fun outside(c: View): Boolean {
        if (allOff) return true
        val s = (c.left + c.translationX).toInt() - spillPx
        val e = (c.right + c.translationX).toInt() + spillPx
        return VisibleSpan.outside(s, e, winStart, winEnd)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (canvas.isHardwareAccelerated) {
            // The screen: the cards near what the page shows.
            if (outside(child)) return false
        } else if (SoftCull.skip(canvas, child, spillPx.toFloat())) {
            // A software drawing (the page glass copy) leaves out the cards it can't show.
            return false
        }
        return super.drawChild(canvas, child, drawingTime)
    }
}
