package app.fireplayer.vod.ui

import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.content.ContextCompat
import app.fireplayer.R
import app.fireplayer.shell.Tokens
import app.fireplayer.ui.Glass
import app.fireplayer.ui.GlassStyle
import kotlin.math.roundToInt

/**
 * The clock's pill: in the glass look the rail's glass over the picture behind it, as the banner's pods and buttons
 * (Rail, cards & header's settings), and in the classic look the rail's solid fill with a light hairline.
 */
internal object ClockLook {
    fun apply(pill: View, t: Tokens) {
        val ctx = pill.context
        if (Glass.on) {
            val l = pill.paddingLeft
            val tp = pill.paddingTop
            val r = pill.paddingRight
            val b = pill.paddingBottom
            pill.background = Glass.drawable(ctx, Glass.Kind.CHIP)
            pill.setPadding(l, tp, r, b)
        } else {
            // The classic look's solid matte with its hairline, as the banner's pods and buttons at rest.
            pill.background = GradientDrawable().apply {
                cornerRadius = t.dpf(VodSizes.CLOCK_PILL_H / 2f)
                setColor(ContextCompat.getColor(ctx, R.color.matte_solid))
                setStroke(GlassStyle.hairlinePx(t.density).roundToInt(), ContextCompat.getColor(ctx, R.color.matte_rim))
            }
        }
    }
}
