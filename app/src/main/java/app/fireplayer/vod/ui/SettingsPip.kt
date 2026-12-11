package app.fireplayer.vod.ui

import android.content.Context
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import app.fireplayer.live.ui.PipRules
import app.fireplayer.shell.Tokens
import app.fireplayer.ui.Glass

/**
 * The live picture on the Settings tab ([PipRules.spot]: where Search has it, at the top right, clear of the tab's
 * two columns): the picture's box ([PipBox]) over the tab, laid out by the shell in the pages' frame ([layoutParams]).
 * Focus comes to its strip with Right from the rows of the last column ([focusStrip]); Left, Down and Back on the strip
 * go back to where focus came from, else to the tab's first row ([focusBack]). Close leaves focus there too
 * ([PipRules.focusAfterClose]). The tab has no place for notices: the picture's own state shows in it.
 */
class SettingsPip(private val context: Context, private val t: Tokens) : PipHolder {

    val box = PipBox(context, t)
    /** Focus back on the tab when nothing focus came from is there to take it (its first row). */
    var focusBack: () -> Unit = {}
    /** The Settings tab is in front (nothing over it but what [covered] says). */
    var shown = false
    /** The settings window is open over the tab: the picture plays on unseen. */
    var covered: () -> Boolean = { false }

    private var on = false
    private var from: View? = null
    private var backDown = false

    init {
        box.visibility = View.INVISIBLE
        box.onOut = { goBack() }
    }

    /** Where the box is laid out in the pages' frame: Search's spot. */
    fun layoutParams(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(t.dp(VodSizes.SEARCH_PIP_W), t.dp(VodSizes.SEARCH_PIP_H)).apply {
            leftMargin = t.dp(VodSizes.searchPipX())
            topMargin = t.dp(VodSizes.SEARCH_PIP_TOP)
        }

    override fun setPip(on: Boolean, muted: Boolean) {
        box.setMuted(muted)
        if (!on) return pipOff(closed = false)
        this.on = true
        sync()
    }

    override fun pipOff(closed: Boolean) {
        if (!on) return
        on = false
        backDown = false
        if (box.hasFocus()) goBack()
        from = null
        box.hideStrip()
        box.visibility = View.INVISIBLE
    }

    override fun pipMuted(muted: Boolean) = box.setMuted(muted)

    override fun pipInfo(name: String, programme: String?) = box.setInfo(name, programme)

    override fun pipSpot(): RectF? = RectF().takeIf { pipSpotNow(it) }

    override fun pipSpotNow(out: RectF): Boolean {
        if (!on) return false
        val lp = box.layoutParams as? FrameLayout.LayoutParams ?: layoutParams()
        out.set(lp.leftMargin.toFloat(), lp.topMargin.toFloat(), (lp.leftMargin + lp.width).toFloat(), (lp.topMargin + lp.height).toFloat())
        return true
    }

    override fun pipRadius(): Float = Glass.cornerRadius(context, Glass.Kind.PANEL, t.dp(VodSizes.SEARCH_PIP_W), t.dp(VodSizes.SEARCH_PIP_H))

    override fun pipCovered(): Boolean = !shown || covered()

    override fun pipInFront(): Boolean = on && shown && !covered()

    override fun showNotice(text: String) = Unit

    /** The box shows while the picture is here and nothing covers it (the tab shown or hidden, a window opened). */
    fun sync() {
        if (!on) return
        val show = !pipCovered()
        if (!show && box.hasFocus()) goBack()
        if (!show) box.hideStrip()
        box.visibility = if (show) View.VISIBLE else View.INVISIBLE
    }

    /** Focus to the strip, on Volume, from [v] (a row of the tab's last column); false where the picture isn't shown. */
    fun focusStrip(v: View): Boolean {
        if (!on || box.visibility != View.VISIBLE) return false
        if (!box.takeFocus()) return false
        from = v
        return true
    }

    /** Back on the strip: focus goes back where it came from (on its release; held, the shell opens full screen). */
    fun dispatchKey(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return false
        if (!backDown && !(on && box.hasFocus())) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            backDown = true
        } else if (event.action == KeyEvent.ACTION_UP && backDown) {
            backDown = false
            if (!event.isCanceled) goBack()
        }
        return true
    }

    private fun goBack() {
        val v = from?.takeIf { it.isShown && it.isFocusable }
        from = null
        if (v == null || !v.requestFocus()) focusBack()
    }
}
