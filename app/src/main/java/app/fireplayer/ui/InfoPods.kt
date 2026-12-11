package app.fireplayer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import app.fireplayer.R
import app.fireplayer.shell.TextStyle
import app.fireplayer.shell.Tokens
import kotlin.math.ceil
import kotlin.math.max

/**
 * A row of info pods: a title's facts, each in a small rounded pod of its own ("2025", "3h 18m", a star and "7.2",
 * "PG-13", "Action, Adventure, Drama"), on one line from the left: the title page's facts and its callout, and the
 * banner's facts can be the same ([set] with [Fact]s; [app.fireplayer.vod.ui.RowRules.factList]). Only whole pods
 * show: the last ones go when the row hasn't room for them ([InfoPodsFit.shown]), never one cut short.
 *
 * Every pod is a rounded box, as the owner's concept art has them ([Spec.corner]: the details window's rating badge's
 * corners): in the glass look Rail, cards & header's glass (the rail's colour layer, [Glass.railShade]) with the glass
 * hairline round it, in the classic look the dark translucent matte with its light hairline, the classic buttons'
 * resting surface (colors.xml's matte_fill and matte_rim). The parental rating ([Fact.badge]) is the details window's
 * badge ([DetailsLook]): no fill, its outline, its words bold. A rating's star is a small drawing in the words' own
 * colour: the star character isn't in the app's font, and the one the TV draws in its place comes in colour. Not
 * focusable.
 *
 * [matte] pods (the banner's; the user's request of 2026-12-11) are the collapsed rail's matte, nothing of the picture
 * behind them through them: in the glass look the rail's colour layer over the wallpaper's blurred picture where they
 * are ([StillGlass], already made for the glass: one shader on it, nothing copied or blurred), in the classic look the
 * rail's own fill, solid (matte_solid).
 *
 * One view draws them all at its own fixed size, straight onto its canvas (nothing baked or kept per pod): new facts
 * are measured and drawn, never laid out, and the same facts again change nothing. Give it a fixed width (or its
 * row's): the pods that fit it are worked out again only when that width changes. A look change redraws it
 * ([applyLook]).
 */
@SuppressLint("ViewConstructor")
class InfoPods(context: Context, private val t: Tokens, private val spec: Spec, private val matte: Boolean = false) : View(context) {

    /**
     * The pods' sizes, dp, and their words' style (the star takes the words' colour): each pod [height] tall (the view
     * is as tall, the pods centred in it), what's in it [pad] from its ends, [gap] between two pods; a rating's [star]
     * across and [starGap] from its number; the pods' [corner]s (the details window's badge's).
     */
    class Spec(
        val text: TextStyle,
        val height: Float,
        val pad: Float,
        val gap: Float,
        val star: Float,
        val starGap: Float,
        val corner: Float = DetailsLook.BADGE_CORNER_DP,
    )

    /**
     * One pod's words; [star]: a rating, its number after a small star ("★ 7.2" in a plain facts line); [badge]: the
     * parental rating ("TV-14"), drawn as the details window's badge. A plain line reads a badge as any fact.
     */
    data class Fact(val text: String, val star: Boolean = false, val badge: Boolean = false) {
        /** As a plain facts line writes it. */
        val line: String get() = if (star) "$STAR $text" else text

        companion object {
            /** What a plain facts line writes before a rating. */
            const val STAR = "★"
            /** Between two facts of a plain line. */
            const val BETWEEN = " · "

            /**
             * The facts of a plain facts line ("2025 · 3h 18m · ★ 7.2 · PG-13 · Action, Adventure, Drama"), in its order:
             * each part one, a part that starts with the star a rating. Empty parts are left out.
             */
            fun of(line: String): List<Fact> = line.split(BETWEEN).mapNotNull { part ->
                val words = part.trim()
                when {
                    words.isEmpty() -> null
                    words.startsWith(STAR) -> words.removePrefix(STAR).trim().takeIf { it.isNotEmpty() }?.let { Fact(it, star = true) }
                    else -> Fact(words)
                }
            }

            /** [facts] as one plain line, as it's read out. */
            fun line(facts: List<Fact>): String = facts.joinToString(BETWEEN) { it.line }
        }
    }

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = t.faceOf(spec.text.weight)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, spec.text.sp, resources.displayMetrics)
        color = t.colorOf(spec.text)
    }
    /** The badge's words: the same size, bold and in the text colour, as the details window's. */
    private val badgePaint = TextPaint(paint).apply {
        typeface = t.bold
        color = ContextCompat.getColor(context, R.color.text)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = GlassStyle.hairlinePx(t.density)
    }
    private val badgeRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, t.dpf(BADGE_RIM_DP))
        color = BADGE_RIM
    }
    private val matteFill = ContextCompat.getColor(context, if (matte) R.color.matte_solid else R.color.matte_fill)
    private val matteRim = ContextCompat.getColor(context, R.color.matte_rim)
    /** A [matte] row's ground under the glass's colour layer ([ground]); the picture its shader was made for. */
    private val groundPaint = if (matte) Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) else null
    private var groundFor: Bitmap? = null
    private val groundMatrix = Matrix()
    private val onScreen = IntArray(2)
    private val cornerPx = t.dpf(spec.corner)
    private val box = RectF()
    private val metrics = Paint.FontMetrics()
    private val podH = t.dp(spec.height)
    private val padPx = t.dpf(spec.pad)
    private val gapPx = t.dp(spec.gap).toFloat()
    private val starPx = t.dp(spec.star)
    private val starGapPx = t.dpf(spec.starGap)

    /** A rating's star in the words' colour, drawn where its pod has it (the canvas moved there). */
    private val star: Drawable = requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_star_filled)).mutate().apply {
        setTint(paint.color)
        setBounds(0, 0, starPx, starPx)
    }

    private var facts: List<Fact> = emptyList()
    /** Each fact's pod, px: its width (whole pixels, so its edges are sharp) and what's in it (the star, the words). */
    private var podW = FloatArray(0)
    private var contentW = FloatArray(0)
    /** Each shown pod's left edge, px from the view's. */
    private var podX = FloatArray(0)
    /** How many pods show: those that fit whole, from the first. */
    private var shown = 0
    private var podTop = 0
    private var baseline = 0f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /**
     * Shows [facts], one pod each, in their order: as many as fit whole. The same facts again change nothing; new ones
     * are measured here and drawn, nothing laid out.
     */
    fun set(facts: List<Fact>) {
        if (facts == this.facts) return
        this.facts = facts.toList()
        val n = facts.size
        podW = FloatArray(n)
        contentW = FloatArray(n)
        podX = FloatArray(n)
        for (i in 0 until n) {
            val f = facts[i]
            val words = (if (f.badge) badgePaint else paint).measureText(f.text)
            val star = if (f.star) starPx.toFloat() else 0f
            contentW[i] = words + if (f.star) star + starGapPx else 0f
            podW[i] = ceil(InfoPodsFit.podWidth(words, padPx, star, starGapPx))
        }
        place()
        invalidate()
    }

    /** The facts showing now: those that fit. */
    val shownFacts: List<Fact> get() = facts.subList(0, shown)

    /** Drawn again in the look now on (glass or classic). */
    fun applyLook() {
        place()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(podH + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        place()
    }

    /** Which pods fit the view's width now, where each is, and what's read out. */
    private fun place() {
        val room = (width - paddingLeft - paddingRight).toFloat()
        shown = if (room > 0f) InfoPodsFit.shown(podW, gapPx, room) else 0
        podTop = paddingTop + (height - paddingTop - paddingBottom - podH) / 2
        // The words' line centred in the pod: Figtree's capitals then sit in its middle too.
        paint.getFontMetrics(metrics)
        baseline = podTop + (podH - (metrics.descent - metrics.ascent)) / 2f - metrics.ascent
        var x = paddingLeft.toFloat()
        for (i in 0 until shown) {
            podX[i] = x
            x += podW[i] + gapPx
        }
        val said = Fact.line(shownFacts)
        if (contentDescription?.toString() != said) contentDescription = said
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val starTop = podTop + (podH - starPx) / 2f
        // The look's surface: the rail's glass (read as drawn: Settings › Look redraws every view), or the matte.
        val glass = Glass.on
        fill.color = if (glass) Glass.railShade.color else matteFill
        rim.color = if (glass) GlassStyle.HAIRLINE else matteRim
        val under = if (glass && shown > 0) ground() else null
        for (i in 0 until shown) {
            val f = facts[i]
            drawPod(canvas, podX[i], podW[i], if (f.badge) null else fill, if (f.badge) badgeRim else rim, if (f.badge) null else under)
            // What's in the pod is centred in it: the star, then the words.
            var x = podX[i] + (podW[i] - contentW[i]) / 2f
            if (f.star) {
                canvas.save()
                canvas.translate(x, starTop)
                star.draw(canvas)
                canvas.restore()
                x += starPx + starGapPx
            }
            canvas.drawText(f.text, x, baseline, if (f.badge) badgePaint else paint)
        }
    }

    /**
     * A [matte] row's ground in the glass look, as the rail at rest has under its colour layer: the wallpaper's blurred
     * picture for buttons, lined up with the screen where this view is now, or its colour until that picture is made.
     * Null for a row that isn't matte.
     */
    private fun ground(): Paint? {
        val p = groundPaint ?: return null
        val still = Glass.stillFor(context)
        if (still == null) {
            p.shader = null
            groundFor = null
            p.color = GlassStyle.WINDOW_SOLID
            return p
        }
        val picture = still.frame(GlassBackdrop.Kind.CONTROL)
        if (picture !== groundFor || p.shader == null) {
            groundFor = picture
            p.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        getLocationOnScreen(onScreen)
        groundMatrix.setScale(still.screenScale, still.screenScaleY)
        groundMatrix.postTranslate((still.originX - onScreen[0]).toFloat(), (still.originY - onScreen[1]).toFloat())
        p.shader.setLocalMatrix(groundMatrix)
        p.color = 0xFF000000.toInt()
        return p
    }

    /**
     * One pod's box at [x], [w] wide: its [ground] (a matte row's), [surface] (none for a badge) and its [outline], the
     * outline inside its edge.
     */
    private fun drawPod(canvas: Canvas, x: Float, w: Float, surface: Paint?, outline: Paint, ground: Paint? = null) {
        box.set(x, podTop.toFloat(), x + w, (podTop + podH).toFloat())
        if (ground != null) canvas.drawRoundRect(box, cornerPx, cornerPx, ground)
        if (surface != null && surface.alpha > 0) canvas.drawRoundRect(box, cornerPx, cornerPx, surface)
        val half = outline.strokeWidth / 2f
        box.inset(half, half)
        val r = (cornerPx - half).coerceAtLeast(0f)
        canvas.drawRoundRect(box, r, r, outline)
    }

    companion object {
        /** The parental rating's outline: the details window's badge's colour and width ([DetailsLook]). */
        const val BADGE_RIM = DetailsLook.BADGE_STROKE
        const val BADGE_RIM_DP = DetailsLook.BADGE_STROKE_DP
    }
}

/**
 * Which of a row's info pods show ([InfoPods]; pure, unit-tested): as many as fit whole in the row, from the first, so
 * the last ones go when there isn't room for them, as the banner's facts line drops its last facts
 * ([app.fireplayer.vod.ui.VodSizes.headerFacts]). None is ever cut short.
 */
object InfoPodsFit {

    /** A pod's width: its [pad] at both ends, a rating's [star] and the [starGap] after it (0: none), and its words. */
    fun podWidth(words: Float, pad: Float, star: Float = 0f, starGap: Float = 0f): Float =
        pad + (if (star > 0f) star + starGap else 0f) + words + pad

    /**
     * How many of the pods [widths] wide fit, from the first, in a row [room] wide with [gap] between two (none before
     * the first or after the last): only whole pods, so the first that would cross the row's end goes, and every one
     * after it. 0 when even the first doesn't fit.
     */
    fun shown(widths: FloatArray, gap: Float, room: Float): Int {
        var end = 0f
        for (i in widths.indices) {
            val next = (if (i == 0) 0f else end + gap) + widths[i]
            if (next > room) return i
            end = next
        }
        return widths.size
    }
}
