package app.fireplayer.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import androidx.core.content.ContextCompat
import app.fireplayer.R
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Icy Mist + Sky Rim, as the owner's reference photo of a selected control: from the outside in, a sky-blue rim, a
 * thin navy band, then the pale frosted mist with a bright frosted edge just inside it, dark words and icons on it.
 * The shape keeps its resting size: the mist starts [RING_DP] + [BAND_DP] inside its edge. Colours are colors.xml's
 * focus_*; the drawables (res/drawable/focus_*.xml) and [GlassDrawable]'s selected glass draw the same.
 *
 * For what draws its own selected look: [drawable] for a view's background, [Painter] straight onto a canvas (the
 * guide's programme, Live TV's lists, the widened rail's tab). Made once per view; nothing here runs per frame but the
 * drawing itself.
 */
object FocusLook {

    /** The sky rim's width, the navy band's inside it, and the mist's bright edge, dp (dimens.xml focus_*). */
    const val RING_DP = 2f
    const val BAND_DP = 1.5f
    const val SHINE_DP = 1f

    /** From the shape's edge to the mist, px. */
    fun mistInset(density: Float): Float = (RING_DP + BAND_DP) * density

    /** The mist's corners inside a shape whose corners are [radius] px: the same curve, the inset nearer. */
    fun mistRadius(radius: Float, density: Float): Float = max(radius - mistInset(density), 0f)

    /** The mist's box inside [outer] (px), in [out]; false when the shape is too small to hold any mist. */
    fun mistBox(outer: RectF, density: Float, out: RectF): Boolean {
        val inset = mistInset(density)
        out.set(outer.left + inset, outer.top + inset, outer.right - inset, outer.bottom - inset)
        return out.width() > 0f && out.height() > 0f
    }

    /** As [mistBox], with plain numbers (unit tests): left, top, right, bottom, or null when nothing fits. */
    fun mistBox(left: Float, top: Float, right: Float, bottom: Float, density: Float): FloatArray? {
        val inset = mistInset(density)
        val l = left + inset
        val t = top + inset
        val r = right - inset
        val b = bottom - inset
        return if (r > l && b > t) floatArrayOf(l, t, r, b) else null
    }

    /**
     * The selected look as a drawable, for a view whose selected background is made in code: a rectangle with
     * [radius] px corners (a pill when that's half its height or more), or a circle with [oval].
     */
    fun drawable(context: Context, radius: Float, oval: Boolean = false): Drawable = drawable(
        context.resources.displayMetrics.density, radius, oval,
        ContextCompat.getColor(context, R.color.focus_fill), ContextCompat.getColor(context, R.color.focus_rim),
        ContextCompat.getColor(context, R.color.focus_band), ContextCompat.getColor(context, R.color.focus_shine),
    )

    /** [drawable], with the colours [t] has read already. */
    fun drawable(t: app.fireplayer.shell.Tokens, radius: Float, oval: Boolean = false): Drawable =
        drawable(t.density, radius, oval, t.focusFill, t.focusRim, t.focusBand, t.focusShine)

    private fun drawable(density: Float, radius: Float, oval: Boolean, mistColor: Int, rim: Int, band: Int, shine: Int): Drawable {
        val outer = GradientDrawable().apply {
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = radius
            setColor(band)
            setStroke((RING_DP * density).roundToInt().coerceAtLeast(1), rim)
        }
        val mist = GradientDrawable().apply {
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = mistRadius(radius, density)
            setColor(mistColor)
            setStroke((SHINE_DP * density).roundToInt().coerceAtLeast(1), shine)
        }
        val inset = mistInset(density).roundToInt()
        return LayerDrawable(arrayOf(outer, mist)).apply { setLayerInset(1, inset, inset, inset, inset) }
    }

    /**
     * Draws the selected look straight onto a canvas, at a strength (0 to 1) for a highlight fading in or out. Its
     * paints are its own: one per view that draws.
     */
    class Painter(context: Context) {
        private val density = context.resources.displayMetrics.density
        private val mist = ContextCompat.getColor(context, R.color.focus_fill)
        private val rim = ContextCompat.getColor(context, R.color.focus_rim)
        private val band = ContextCompat.getColor(context, R.color.focus_band)
        private val shine = ContextCompat.getColor(context, R.color.focus_shine)
        private val ring = RING_DP * density
        private val shineW = SHINE_DP * density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val box = RectF()

        /**
         * The rim, the band and the mist in [rect], its corners [radius] px, at [strength]. The band is laid under the
         * whole shape and the mist over it, so their edges meet with no seam.
         */
        fun draw(canvas: Canvas, rect: RectF, radius: Float, strength: Float = 1f) {
            if (strength <= 0f || rect.width() <= 0f || rect.height() <= 0f) return
            val r = minOf(radius, rect.width() / 2f, rect.height() / 2f)
            fill.color = faded(band, strength)
            canvas.drawRoundRect(rect, r, r, fill)
            val half = ring / 2f
            line.strokeWidth = ring
            line.color = faded(rim, strength)
            box.set(rect.left + half, rect.top + half, rect.right - half, rect.bottom - half)
            canvas.drawRoundRect(box, max(r - half, 0f), max(r - half, 0f), line)
            if (!mistBox(rect, density, box)) return
            val mr = minOf(mistRadius(r, density), box.width() / 2f, box.height() / 2f)
            fill.color = faded(mist, strength)
            canvas.drawRoundRect(box, mr, mr, fill)
            val sh = shineW / 2f
            box.inset(sh, sh)
            line.strokeWidth = shineW
            line.color = faded(shine, strength)
            canvas.drawRoundRect(box, max(mr - sh, 0f), max(mr - sh, 0f), line)
        }

        /** The mist's own box inside [rect] (where words drawn over it go), in [out]: false when nothing fits. */
        fun mistOf(rect: RectF, out: RectF): Boolean = mistBox(rect, density, out)

        private fun faded(color: Int, strength: Float): Int =
            if (strength >= 1f) color else (color and 0x00FFFFFF) or ((Color.alpha(color) * strength).roundToInt() shl 24)
    }
}
