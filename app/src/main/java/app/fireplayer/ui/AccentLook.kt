package app.fireplayer.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import androidx.core.content.ContextCompat
import app.fireplayer.R

/** Puts the accent in use ([Accent.now]) on a screen: its theme, and the words and icons that take it. */
object AccentLook {

    /** Before [activity] makes its first view: [saved] is the accent in use, in its theme too (which has the blue's). */
    fun start(activity: Activity, saved: Accent) {
        use(saved)
        if (saved != Accent.BLUE) follow(activity)
    }

    /** [accent] is in use from now on: whether that changed it (what's on screen then follows by [change]). */
    fun use(accent: Accent): Boolean {
        if (!Accent.use(accent)) return false
        Glass.accentChanged()
        return true
    }

    /**
     * Another accent is in use while [activity] is up: its theme takes it, [screen] gives what it shows its colours and
     * drawings again (the classic ones made afresh, [Glass.madeAgain]), and everything on it is drawn again.
     */
    fun change(activity: Activity, screen: () -> Unit) {
        follow(activity)
        Glass.madeAgain(screen)
        Glass.redraw(activity.window.decorView)
    }

    /** What [activity] makes from a layout or a drawable file from now on has the accent in use. */
    private fun follow(activity: Activity) = activity.theme.applyStyle(Accent.now.theme, true)

    // ---- Words and icons ([android.R.attr.state_focused]: on the mist) ----------------------------------------------
    // Made in code, once for each accent used: a colour list in a file can't take a theme's colours before Android 6.

    private class Lists(val accent: Accent, context: Context) {
        val chosen = list(
            android.R.attr.state_focused to ContextCompat.getColor(context, R.color.text_dark),
            android.R.attr.state_selected to accent.shades.ink,
            otherwise = ContextCompat.getColor(context, R.color.text),
        )
        val on = list(android.R.attr.state_focused to accent.shades.onMist, otherwise = accent.shades.on)
        val step = list(android.R.attr.state_focused to accent.shades.onMist, otherwise = accent.shades.step)

        private fun list(vararg states: Pair<Int, Int>, otherwise: Int) = ColorStateList(
            Array(states.size + 1) { if (it < states.size) intArrayOf(states[it].first) else intArrayOf() },
            IntArray(states.size + 1) { if (it < states.size) states[it].second else otherwise },
        )
    }

    @Volatile private var lists: Lists? = null

    private fun lists(context: Context): Lists {
        val now = Accent.now
        return lists?.takeIf { it.accent == now } ?: Lists(now, context).also { lists = it }
    }

    /** A row's or an on/off button's: dark on the mist, the accent for the current choice or while it's on, else light. */
    fun chosen(context: Context): ColorStateList = lists(context).chosen

    /** An "On" setting's word (without the glass look) and an episode card's "S2 E10": deeper on the mist. */
    fun on(context: Context): ColorStateList = lists(context).on

    /** A stepper's value and arrows: deeper on the mist. */
    fun step(context: Context): ColorStateList = lists(context).step
}
