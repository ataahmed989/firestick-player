package app.fireplayer.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Layout
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import app.fireplayer.R
import app.fireplayer.live.ui.LogoPlate

/**
 * The small window for what a phone sends ([PhoneUpload], [PhoneImport]): lines centred one under another, the code
 * and address beside each other, buttons at its foot. What's in it can change while it's open ([clear]).
 */
class PhoneWindow(private val activity: Activity) {

    val rows = Rows(activity)
    val text = ContextCompat.getColor(activity, R.color.text)
    val muted = ContextCompat.getColor(activity, R.color.text_muted)
    val accent = Accent.shades.ink
    private var popup: FireDialog.Popup? = null

    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_popup)
        setPadding(rows.dp(26), rows.dp(22), rows.dp(26), rows.dp(20))
    }

    val isOpen: Boolean get() = popup?.isShowing == true

    fun label(value: String, size: Float, color: Int, font: Int) = TextView(activity).apply {
        text = value
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = ResourcesCompat.getFont(activity, font)
        gravity = Gravity.CENTER_HORIZONTAL
        setLineSpacing(3f * rows.density, 1f)
    }

    /** The window's name. */
    fun title(value: String) = label(value, 16f, text, R.font.figtree_700).also { box.addView(it, rows.listParams(0, 6)) }

    /** Small words, [below] dp over what's next; where they take two lines, lines about as long as each other. */
    fun words(value: String, below: Int = 12) = label(value, 12f, muted, R.font.figtree_500).also {
        if (Build.VERSION.SDK_INT >= 23) it.breakStrategy = Layout.BREAK_STRATEGY_BALANCED
        box.addView(it, rows.listParams(0, below))
    }

    /** A code's picture beside [other], so the window gets wider instead of taller than a TV screen; [draw] fills it. */
    fun code(other: View): ImageView {
        val code = ImageView(activity).apply { visibility = View.GONE }
        val line = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(code, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = rows.dp(20) })
            addView(other)
        }
        box.addView(line, rows.listParams(0, 14))
        return code
    }

    /** [link] as a code a phone's camera reads. */
    fun draw(code: ImageView, link: String) {
        val qr = runCatching { QrCode.bitmap(link, rows.dp(CODE_DP)) }.getOrNull() ?: return
        code.setImageBitmap(qr)
        code.visibility = View.VISIBLE
    }

    /** A thin line that fills as something gets done. */
    fun bar(): ProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = BAR
        progressTintList = ColorStateList.valueOf(accent)
        box.addView(this, LinearLayout.LayoutParams(rows.dp(260), rows.dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = rows.dp(14)
        })
    }

    /** What something comes to: each of [of] a name and a number, one under another. */
    fun facts(of: List<Pair<String, String>>) {
        for ((name, value) in of) {
            val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(label(name, 13f, muted, R.font.figtree_500).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(label(value, 13f, text, R.font.figtree_700))
            box.addView(line, LinearLayout.LayoutParams(rows.dp(FACTS_DP), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = rows.dp(3)
                bottomMargin = rows.dp(3)
            })
        }
        (box.getChildAt(box.childCount - 1).layoutParams as LinearLayout.LayoutParams).bottomMargin = rows.dp(14)
    }

    /** A place [side] dp square for a picture that's on its way. */
    fun picture(side: Int) = Picture().also {
        box.addView(it.view, LinearLayout.LayoutParams(rows.dp(side), rows.dp(side)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = rows.dp(8)
            bottomMargin = rows.dp(18)
        })
    }

    inner class Picture {
        internal val view = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }

        /** [light]: its ink is too dark for this window's ground. */
        fun show(picture: Bitmap, light: Boolean) {
            if (light) {
                view.background = GradientDrawable().apply {
                    cornerRadius = rows.dp(PLATE_DP).toFloat()
                    setColor(LogoPlate.LIGHT)
                }
                view.setPadding(rows.dp(PLATE_DP), rows.dp(PLATE_DP), rows.dp(PLATE_DP), rows.dp(PLATE_DP))
            }
            view.setImageBitmap(picture)
        }
    }

    /** [of] side by side at the window's foot, the first selected. */
    fun buttons(vararg of: Pair<String, () -> Unit>) {
        val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        of.forEachIndexed { i, (name, act) ->
            line.addView(
                rows.base().apply {
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.bg_pill)
                    addView(rows.text(name))
                    setOnClickListener { act() }
                },
                LinearLayout.LayoutParams(rows.dp(140), LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (i > 0) leftMargin = rows.dp(12) },
            )
        }
        box.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        line.getChildAt(0)?.requestFocus()
    }

    fun clear() = box.removeAllViews()

    /** Opens it [width] dp wide; [closed] follows however it's closed. Opened from Settings: the menu button closes both. */
    fun show(width: Int, closed: () -> Unit) {
        popup = FireDialog.custom(activity, box, rows.dp(width), menuPassesOn = true)?.also { it.onDismiss = closed }
    }

    /** The last of its buttons' lines takes the selection. */
    fun focus() {
        (box.getChildAt(box.childCount - 1) as? LinearLayout)?.getChildAt(0)?.requestFocus()
    }

    fun close() {
        popup?.dismiss()
    }

    companion object {
        /** A code is this large at most. */
        const val CODE_DP = 150
        /** A [bar]'s whole length. */
        const val BAR = 1000
        private const val FACTS_DP = 220
        private const val PLATE_DP = 10
    }
}
