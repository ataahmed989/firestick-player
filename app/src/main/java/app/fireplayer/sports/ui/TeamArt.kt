package app.fireplayer.sports.ui

import android.graphics.Bitmap
import app.fireplayer.sports.TeamColors
import app.fireplayer.vod.ui.VodSizes
import kotlin.math.hypot

/**
 * The banner's art: one side's colour flowing into the other's, over the same part of the page and with the same fades
 * as the film pages' hero ([VodSizes.heroAlphaAcross], [VodSizes.heroAlphaDown], [VodSizes.heroH]), so the two look
 * alike. Every part of it is a slow change, so it's made very small, once for a choice ([STEP] dp a pixel, 18 KB), and
 * drawn large by the films' own view ([app.fireplayer.vod.ui.HeaderArt]), which crossfades from one to the next and
 * leaves the live picture's place clear. Pure but for [bitmap].
 */
internal object TeamArt {

    /** Dp a pixel is drawn as. */
    private const val STEP = 8f
    private const val WIDE = VodSizes.SCREEN_W - VodSizes.RAIL
    const val W = (WIDE / STEP).toInt() + 1
    val H = (VodSizes.heroH() / STEP).toInt() + 1

    /**
     * What it's made for: the [colors]; beside the live picture ([pip]), where the two meet left of it; with the two
     * crests at its right ([crests]), a light about each; the page's rows [up] dp higher than a tab's.
     */
    data class Of(val colors: TeamColors.Pair, val pip: Boolean, val crests: Boolean, val up: Float = 0f)

    fun bitmap(of: Of): Bitmap = Bitmap.createBitmap(pixels(of), W, H, Bitmap.Config.ARGB_8888)

    fun pixels(of: Of): IntArray {
        val out = IntArray(W * H)
        val shift = VodSizes.heroShift(window = false, pip = if (of.pip) 1f else 0f)
        val across = FloatArray(W) { VodSizes.heroAlphaAcross(x(it), shift) }
        val one = VodSizes.CONTENT_SCREEN_X + SportsSizes.PAIR_ONE
        val two = VodSizes.CONTENT_SCREEN_X + SportsSizes.PAIR_TWO
        val level = VodSizes.VIEWPORT_TOP + SportsSizes.PAIR_Y
        val meet = if (of.pip) MEET_PIP else (one + two) / 2f
        val blend = if (of.pip) BLEND_PIP else BLEND
        for (row in 0 until H) {
            val y = (row + 0.5f) * VodSizes.heroH() / H
            val down = VodSizes.heroAlphaDown(y + of.up)
            for (col in 0 until W) {
                val x = x(col)
                val share = smooth((x - meet + (y - level) * LEAN) / blend + 0.5f)
                val near = if (of.crests) 1f - minOf(hypot((x - one) / GLOW_W, (y - level) / GLOW_H), hypot((x - two) / GLOW_W, (y - level) / GLOW_H)) else 0f
                val strength = if (of.crests) FAINT + (1f - FAINT) * smooth(near * 1.6f) else EVEN
                val light = LIGHT * smooth(near)
                val a = across[col] * down * strength
                out[row * W + col] = ((a * 255 + 0.5f).toInt() shl 24) or
                    (mix(of.colors, 16, share, light) shl 16) or (mix(of.colors, 8, share, light) shl 8) or mix(of.colors, 0, share, light)
            }
        }
        return out
    }

    /** The middle of column [col], dp from the screen's left. */
    private fun x(col: Int): Float = VodSizes.RAIL + (col + 0.5f) * WIDE / W

    private fun mix(c: TeamColors.Pair, bits: Int, share: Float, light: Float): Int {
        val a = c.first ushr bits and 0xFF
        val b = c.second ushr bits and 0xFF
        val v = a + (b - a) * share
        return (v + (255 - v) * light + 0.5f).toInt().coerceIn(0, 255)
    }

    private fun smooth(s: Float): Float = s.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** Where the two meet beside the live picture, dp from the screen's left. */
    private const val MEET_PIP = 392f
    /** How wide they meet, and how far the line leans as the cards' slant does. */
    private const val BLEND = 150f
    private const val BLEND_PIP = 230f
    private const val LEAN = 0.42f
    private const val GLOW_W = 270f
    private const val GLOW_H = 190f
    /** Its strength away from the crests, and where there are none. */
    private const val FAINT = 0.7f
    private const val EVEN = 0.86f
    private const val LIGHT = 0.13f
}
