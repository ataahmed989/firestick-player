package app.fireplayer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.WeakHashMap

/**
 * One piece of glass (Glass look): the blurred film behind it ([GlassBackdrop]), a milky glaze, a soft inner
 * bevel, a bright rim and a shadow. Selected controls and rows turn Icy Mist + Sky Rim ([FocusLook]): a sky rim, a navy band, then the mist.
 * A window (the settings window, a hold window, a small dialog) is a pane instead ([GlassStyle.paneTint]): the blurred
 * picture behind it with no glaze, under only the Playback glass layer over playback (the players' dimness preset on:
 * its glass tint, then its glass dimness; none by default), a reflective rim and a soft shadow. The player's other glass
 * is darkened by that glass dimness as it's drawn ([Glass.dim]), never its selected look.
 *
 * Everything but the film is drawn once, in software, into a cached bitmap ([GlassBakes]): the hardware canvas
 * of older Fire OS can't blur or cut shapes. Each frame is then one rounded rectangle of film and one bitmap
 * (two of each while fading), so moving focus and scrolling cost no more than the classic look.
 *
 * That is the film style (the player, full-screen Live TV). On the app's own screens the same shapes are drawn in the
 * calm style ([GlassStyle]): one dark tint, a hairline, a top highlight and a soft shadow, baked the same way; under
 * it a window over the page shows the page's blurred picture ([PageGlass]), and a surface in the page shows nothing of
 * its own (whatever is behind it shows through the tint), so it costs one bitmap a frame.
 */
class GlassDrawable(
    context: Context,
    val style: Glass.Kind,
    private val backdrop: GlassSource?,
    /**
     * The app's own screens' style ([GlassStyle]): a restrained dark tint, a hairline, a top highlight and a soft
     * shadow, in place of the film style's bright film, milky glaze, bevel and rim. The selected look is the same.
     */
    private val calm: Boolean = false,
    /**
     * In the calm style: a window over the page, which shows [backdrop]'s blurred picture of what's behind it under
     * the tint ([Glass.overlay]). Otherwise a surface in the page: the tint over whatever is behind it, as it is.
     */
    private val overlay: Boolean = false,
    /** In the calm style: the outline alone (hairline and top highlight), nothing inside or outside ([Glass.edge]). */
    private val edgeOnly: Boolean = false,
    /**
     * In the calm style: a matte surface in the page ([Glass.matte]), as the collapsed rail is: under the tint, the
     * wallpaper's blurred picture ([backdrop], a [StillGlass]) where the glass is on screen, so nothing of a picture
     * behind it shows through; until that picture is made, the wallpaper's own colour ([GlassStyle.WINDOW_SOLID]). One
     * more rounded rectangle when drawn, of a picture already in memory: nothing is copied, blurred or kept for it.
     */
    private val matte: Boolean = false,
) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val focusable = !edgeOnly && (style == Glass.Kind.CIRCLE || style == Glass.Kind.PILL ||
        style == Glass.Kind.BUTTON || style == Glass.Kind.MORE_ICON || Glass.isRow(style))
    /** Which of [GlassBakes]' drawings the plain look is: a window over the page is a pane ([GlassBakes.PANE]). */
    private val variant = when {
        edgeOnly -> GlassBakes.EDGE
        calm && overlay && GlassBakes.isWindow(style) -> GlassBakes.PANE
        calm -> GlassBakes.CALM
        else -> GlassBakes.FILM
    }

    /** Which film this shape shows. Rows have none: they sit on the glass of their window. */
    private val source: GlassBackdrop.Kind? = when (style) {
        Glass.Kind.PANEL, Glass.Kind.POPUP, Glass.Kind.DIALOG_POPUP -> GlassBackdrop.Kind.PANEL
        Glass.Kind.CIRCLE, Glass.Kind.PILL, Glass.Kind.BUTTON, Glass.Kind.CHIP, Glass.Kind.MORE_ICON -> GlassBackdrop.Kind.CONTROL
        Glass.Kind.ROW, Glass.Kind.CELL, Glass.Kind.CELL_BAR -> null
    }
    private val windowLike = source == GlassBackdrop.Kind.PANEL
    private val filmAlpha = if (windowLike || calm) 1f else CONTROL_FILM_ALPHA
    /** How strong the dark fill is, for crossfades into or out of it. */
    private val fallbackAlpha = if (windowLike) PANEL_FALLBACK_ALPHA else Color.alpha(CONTROL_FALLBACK) / 255f
    private val padPlain = if (edgeOnly) 0 else GlassBakes.pad(style, false, density, calm)
    private val padFocused = GlassBakes.pad(style, true, density)
    private val fade = FocusFade()
    private var alphaValue = 255

    /**
     * A window over the page ([overlay]) shows the blurred page behind it. Off while there is nothing but the still
     * wallpaper behind it (the rail while it's narrow): the wallpaper then shows through the tint as it is, and nothing
     * is copied or blurred for this glass. Turned on, the page is copied before it's next drawn.
     */
    var backdropOn = true
        set(v) {
            if (field == v) return
            field = v
            if (v && overlay) backdrop?.onGlassAppeared()
            invalidateSelf()
        }

    /** Whether this is glass over the page that shows the page's blurred picture now ([PageGlass] copies for it). */
    internal fun wantsBackdrop(): Boolean = overlay && backdropOn && isShown()

    /**
     * What this glass shows of the page behind it, in [root]'s coordinates: set in [out], true; false when that can't
     * be said (the page is copied whole). Null, the default: copied whole. The tab rail's says its strip along the
     * screen's left edge, so a copy for it draws that part of the page only ([PageGlass]).
     */
    var backdropNeed: ((root: android.view.ViewGroup, out: Rect) -> Boolean)? = null

    /**
     * It may show the picture it has (or the dark fill) until the new copy has come: so [PageGlass] makes that copy
     * just after the window's first frame rather than inside it, and blurs it on its own thread. The tab rail's, whose
     * widening's first frame barely shows it; as the copy may come a frame or more after the next, the rail holds its
     * film that weak until it has ([GlassSource.copyOwed]). False, the default: copied before the window's first frame.
     */
    var backdropMayLag = false

    /**
     * Draws only the selected look, nothing while plain: a row inside a card of rows ([RowGroups]), where the card
     * draws the plain glass.
     */
    var focusOnly = false

    /**
     * A flat strip of this glass (the tab rail along the screen's edge): square, its film under an even glaze, with no
     * rim, bevel or shadow (nothing baked: only the film and one rectangle are drawn).
     */
    var flat = false
        set(v) {
            if (field == v) return
            field = v
            laidOut.setEmpty()
            invalidateSelf()
        }
    private val flatGlaze = Paint()

    private val laidOut = Rect()
    private val shape = RectF()
    private var radius = 0f
    private var bakePlain: Bitmap? = null
    private var bakeFocused: Bitmap? = null
    /** The user's glass and accent ([Glass.shadeChanges]) its drawings were made with: those made before a change go. */
    private var shadesFor = Glass.shadeChanges
    private val bakePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bakeFocusedPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val filmPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** A matte's ground before the wallpaper's picture is made ([drawMatte]). */
    private val matteGround = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GlassStyle.WINDOW_SOLID }

    // The newest film and the one before (for crossfades), each with its own shader: a shader's matrix is
    // this shape's position, so it can't be shared between shapes.
    private var film0: Bitmap? = null
    private var shader0: BitmapShader? = null
    private var film1: Bitmap? = null
    private var shader1: BitmapShader? = null
    private val filmMatrix = Matrix()
    private var hostX = Int.MIN_VALUE
    private var hostY = Int.MIN_VALUE
    private var matrixScaleX = 0f
    private var matrixScaleY = 0f
    private var matrixOriginX = 0
    private var matrixOriginY = 0
    private val location = IntArray(2)
    private var registered = false

    /**
     * How dark what lies over the film is just here, so the film in this glass matches what's around it: the
     * Episodes sheet's shade, say (0 none, 1 black). Only the film darkens; the rim and glaze stay, so the glass
     * still shows.
     */
    var backdropDim = 0f
        set(v) {
            val c = v.coerceIn(0f, 1f)
            if (field == c) return
            field = c
            invalidateSelf()
        }

    // The dimming the filters were made for, so they're made again only when it changes. A window over playback isn't
    // darkened by them: its Playback glass layer, baked in, darkens it ([GlassBakes.tintOf]).
    private val dimmable = Glass.inPlayer(context) && !GlassBakes.playbackPane(style, variant)
    private var filtersFor = Float.NaN
    private var filtersForBackdrop = Float.NaN

    private fun updateFilters() {
        val glass = if (dimmable) Glass.dim else 0f
        if (glass == filtersFor && backdropDim == filtersForBackdrop) return
        filtersFor = glass
        filtersForBackdrop = backdropDim
        // A FireDialog dims what's behind it by a quarter, so its glass shows the film dimmed the same.
        val dialog = if (style == Glass.Kind.DIALOG_POPUP) DIALOG_LIGHT else 1f
        filmPaint.colorFilter = light((1f - glass) * (1f - backdropDim) * dialog)
        // The selected look is never darkened: only the glass under it.
        bakePaint.colorFilter = light(1f - glass)
    }

    /** A filter keeping [share] of the light (colour only; see-through parts stay as see-through). */
    private fun light(share: Float): ColorFilter? {
        if (share >= 0.999f) return null
        val c = (255 * share.coerceIn(0f, 1f)).roundToInt()
        return LightingColorFilter(Color.rgb(c, c, c), 0)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        if (overlay && PageGlass.capturing) {
            // The page is being drawn into the picture this glass shows (a hold window lies inside the page): it
            // leaves itself out, and what its view holds with it. A view's background is drawn first and its canvas
            // isn't restored until the whole view is drawn, so cutting the canvas to nothing here does both.
            canvas.clipRect(0f, 0f, 0f, 0f)
            return
        }
        if (b != laidOut) layOut(b)
        if (shadesFor != Glass.shadeChanges) {
            shadesFor = Glass.shadeChanges
            if (GlassBakes.shaded(style, variant)) bakePlain = null
            bakeFocused = null
        }
        updateFilters()
        val now = SystemClock.uptimeMillis()
        val a = alphaValue / 255f
        val t = fade.value(now)
        // The film style always shows its film; the calm style only as a window over the page, or matte: its ground
        // goes as the selected look comes, which stays as every selected button's.
        if (matte && !edgeOnly) drawMatte(canvas, a * (1f - t))
        else if (source != null && !edgeOnly && (!calm || (overlay && backdropOn))) drawFilm(canvas, source, a)
        if (flat) {
            // The strip along the screen's edge is the rail's glass (Rail, cards & header).
            val flatColor = if (calm) Glass.railShade.color else FLAT_GLAZE
            flatGlaze.color = flatColor
            flatGlaze.alpha = (Color.alpha(flatColor) * a).roundToInt()
            canvas.drawRect(shape, flatGlaze)
            return
        }
        if (t < 1f && !focusOnly) drawBake(canvas, focusedLook = false, strength = a * (1f - t))
        if (t > 0f) drawBake(canvas, focusedLook = true, strength = a * t)
        if (fade.running) invalidateSelf()
    }

    private fun layOut(b: Rect) {
        if (b.width() != laidOut.width() || b.height() != laidOut.height()) {
            bakePlain = null
            bakeFocused = null
        }
        laidOut.set(b)
        shape.set(b)
        radius = if (flat) 0f else GlassBakes.radius(style, b.width(), b.height(), density)
        if (windowLike) {
            fallbackPaint.shader = LinearGradient(
                0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                PANEL_FALLBACK_TOP, PANEL_FALLBACK_BOTTOM, Shader.TileMode.CLAMP,
            )
        } else {
            fallbackPaint.color = CONTROL_FALLBACK
        }
    }

    private fun drawFilm(canvas: Canvas, kind: GlassBackdrop.Kind, a: Float) {
        val bd = backdrop
        if (bd == null) {
            // Home has no film: the dark fill only.
            drawSource(canvas, null, a)
            return
        }
        if (!registered) {
            registered = true
            bd.register(this)
        }
        // Glass that can't be seen (faded out, or drawn once before it fades in) asks for nothing: no copies of the film
        // and no redrawing through a fade. A view left drawing at no opacity once kept the copies and 20 redraws a
        // second going all film long, with nothing on screen.
        val seen = isOnScreen()
        drewHidden = !seen
        val top = bd.frame(kind)
        val f = bd.fadeFraction()
        val under = if (f < 1f) bd.previous(kind) else null
        if (top != null || under != null) placeFilm(bd)
        if (f >= 1f || (top == null && under == null)) {
            drawSource(canvas, top, a)
        } else {
            // A crossfade without an offscreen layer: the lower one is drawn weaker, so the sum is a true mix.
            val topAlpha = a * f * (if (top != null) filmAlpha else fallbackAlpha)
            val lower = if (topAlpha >= 1f) 0f else (a * (1f - f) / (1f - topAlpha)).coerceIn(0f, 1f)
            drawSource(canvas, under, lower)
            drawSource(canvas, top, a * f)
            // Held still while the D-pad moves round (see GlassBackdrop.navigating): drawn again when it carries on.
            // Otherwise drawn again as the fade goes on, at the pace the source sets (the TV's own refreshes for the film's
            // glass: Fire OS draws 60 times a second on a TV showing 24, which redrew every glass 2.5 times a refresh).
            if (seen && !bd.navigating) bd.onFadeDrawn(this)
        }
        if (seen) bd.onGlassDrawn() else bd.onGlassHidden()
    }

    /**
     * The matte's ground ([matte]), at [a] of its strength: the wallpaper's blurred picture for buttons lined up with the
     * screen, as the rail at rest has it under its tint, or its colour before that picture is made.
     */
    private fun drawMatte(canvas: Canvas, a: Float) {
        if (a <= 0f) return
        val still = backdrop as? StillGlass
        if (still == null) {
            matteGround.alpha = (255 * a).roundToInt()
            canvas.drawRoundRect(shape, radius, radius, matteGround)
            return
        }
        placeFilm(still)
        filmPaint.shader = shaderFor(still.frame(GlassBackdrop.Kind.CONTROL))
        filmPaint.alpha = (255 * a).roundToInt()
        canvas.drawRoundRect(shape, radius, radius, filmPaint)
    }

    /** Its last drawing was where it couldn't be seen: what it shows may be out of date once it comes into view. */
    internal var drewHidden = false
        private set

    /** Whether its view is shown at all (every parent too), whatever its opacity. */
    internal fun isShown(): Boolean = hostView()?.isShown == true

    /** Film, or the dark fill when [film] is null, at [strength] of its usual opacity. */
    private fun drawSource(canvas: Canvas, film: Bitmap?, strength: Float) {
        if (strength <= 0f) return
        if (film == null) {
            // The window fill's colours are in its gradient; the control fill is one colour.
            val base = if (windowLike) 255 else Color.alpha(CONTROL_FALLBACK)
            fallbackPaint.alpha = (base * strength).roundToInt()
            canvas.drawRoundRect(shape, radius, radius, fallbackPaint)
        } else {
            filmPaint.shader = shaderFor(film)
            filmPaint.alpha = (255 * filmAlpha * strength).roundToInt()
            canvas.drawRoundRect(shape, radius, radius, filmPaint)
        }
    }

    /**
     * Lines the film up with the screen. The view's layout position is used, not where an animation has moved
     * it: the side panel slides in with translationX, and its drawing isn't redone when the slide ends.
     */
    private fun placeFilm(bd: GlassSource) {
        val host = hostView() ?: return
        var x = 0
        var y = 0
        var v: View = host
        var p = v.parent
        while (p is View) {
            x += v.left - p.scrollX
            y += v.top - p.scrollY
            v = p
            p = v.parent
        }
        // The window's place on screen, which matters for popups.
        v.getLocationOnScreen(location)
        x += location[0]
        y += location[1]
        val sx = bd.screenScale
        val sy = bd.screenScaleY
        val ox = bd.originX
        val oy = bd.originY
        if (x == hostX && y == hostY && sx == matrixScaleX && sy == matrixScaleY && ox == matrixOriginX && oy == matrixOriginY) return
        hostX = x
        hostY = y
        matrixScaleX = sx
        matrixScaleY = sy
        matrixOriginX = ox
        matrixOriginY = oy
        filmMatrix.setScale(sx, sy)
        filmMatrix.postTranslate((ox - x).toFloat(), (oy - y).toFloat())
        shader0?.setLocalMatrix(filmMatrix)
        shader1?.setLocalMatrix(filmMatrix)
    }

    /**
     * Off screen a while ([GlassBackdrop]'s idle release): lets go of the pictures of the film it drew last, so they and
     * their copies in the TV's drawing cache can go. Drawn again, it takes the newest film.
     */
    internal fun forgetFilm() {
        filmPaint.shader = null
        film0 = null
        shader0 = null
        film1 = null
        shader1 = null
    }

    /**
     * Out of sight while a film plays, or while the TV is short of memory ([GlassBakes.forgetOffScreen]): lets go of
     * its baked drawings, so they can leave memory with [GlassBakes]' own. Drawn again, they're taken from there or
     * made again (a few milliseconds), the same as before.
     */
    internal fun forgetBakes() {
        bakePlain = null
        bakeFocused = null
    }

    init {
        GlassBakes.made(this)
    }

    private fun shaderFor(film: Bitmap): BitmapShader {
        val s0 = shader0
        if (film === film0 && s0 != null) return s0
        val s1 = shader1
        if (film === film1 && s1 != null) return s1
        // A new copy of the film (once a second at most): the newest becomes the one it fades from.
        film1 = film0
        shader1 = s0
        val s = BitmapShader(film, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        s.setLocalMatrix(filmMatrix)
        film0 = film
        shader0 = s
        return s
    }

    private fun drawBake(canvas: Canvas, focusedLook: Boolean, strength: Float) {
        if (strength <= 0f) return
        val bake = (if (focusedLook) bakeFocused else bakePlain)
            ?: GlassBakes.glass(style, focusedLook, laidOut.width(), laidOut.height(), density, if (focusedLook) GlassBakes.FILM else variant).also {
                if (focusedLook) bakeFocused = it else bakePlain = it
            }
        val pad = if (focusedLook) padFocused else padPlain
        val paint = if (focusedLook) bakeFocusedPaint else bakePaint
        paint.alpha = (255 * strength).roundToInt()
        canvas.drawBitmap(bake, (laidOut.left - pad).toFloat(), (laidOut.top - pad).toFloat(), paint)
    }

    /** The view this is drawn in, through any drawables that hold it. */
    internal fun hostView(): View? {
        var cb: Any? = callback
        while (cb is Drawable) cb = cb.callback
        return cb as? View
    }

    /** Whether this glass can be seen: its view is shown and neither it nor a parent is faded out. */
    internal fun isOnScreen(): Boolean {
        if (alphaValue == 0) return false
        val host = hostView() ?: return false
        if (!host.isShown) return false
        var a = alphaValue / 255f
        var v: View? = host
        while (v != null) {
            a *= v.alpha
            if (a <= 0.01f) return false
            v = v.parent as? View
        }
        return true
    }

    override fun isStateful(): Boolean = focusable

    override fun onStateChange(state: IntArray): Boolean {
        if (!focusable || !fade.set(state.contains(android.R.attr.state_focused))) return false
        invalidateSelf()
        return true
    }

    /** No fade when the selected row is rebuilt (SidePanel.rebuild) or a window closes. */
    override fun jumpToCurrentState() {
        if (fade.jump()) invalidateSelf()
    }

    override fun setAlpha(alpha: Int) {
        if (alphaValue == alpha) return
        alphaValue = alpha
        invalidateSelf()
    }

    override fun getAlpha(): Int = alphaValue

    /** A window over the page whose view is made visible again (a hold window) has what's behind it copied afresh. */
    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (changed && visible && overlay && backdropOn) backdrop?.onGlassAppeared()
        return changed
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    /** Views keep their own padding. */
    override fun getPadding(padding: Rect): Boolean {
        padding.setEmpty()
        return false
    }
}

/** The 140 ms fade between the plain and selected looks, like the classic selectors' enter and exit fade. */
internal class FocusFade {
    var focused = false
        private set
    private var from = 0f
    private var start = 0L

    val running: Boolean get() = start != 0L

    /** Returns true when the look changes. */
    fun set(focused: Boolean): Boolean {
        if (focused == this.focused) return false
        val now = SystemClock.uptimeMillis()
        from = value(now)
        this.focused = focused
        start = now
        return true
    }

    /** 0 is plain, 1 is selected. */
    fun value(now: Long): Float {
        val target = if (focused) 1f else 0f
        if (start == 0L) return target
        val p = (now - start).toFloat() / FOCUS_FADE_MS
        if (p >= 1f) {
            start = 0L
            return target
        }
        return from + (target - from) * p
    }

    /** Ends a fade at once; true if one was running. */
    fun jump(): Boolean {
        if (start == 0L) return false
        start = 0L
        return true
    }
}

/**
 * Bitmaps of the parts of glass that never change, shared by every shape of the same look and size. Settings
 * rows are rebuilt on every key press, so their glass has to come from here rather than be drawn again.
 */
internal object GlassBakes {

    const val TOGGLE = -1

    /** [tint]: the colour in the drawing that a setting can change ([tintOf]). */
    internal data class Key(
        val style: Int, val focused: Boolean, val width: Int, val height: Int, val variant: Int, val density: Float, val tint: Int,
    )

    private val cache = object : LruCache<Key, Bitmap>(cacheBytes()) {
        override fun sizeOf(key: Key, value: Bitmap): Int = value.byteCount
    }

    /** About 12 MB, less on a small heap: the film's buffer takes most of it on older TVs. */
    private fun cacheBytes(): Int = min(12L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 16).toInt()

    /**
     * With no glass on screen for a while ([GlassBackdrop]'s idle release), every bitmap kept here goes; glass that
     * still exists keeps the ones it drew, and the rest are made again (a few milliseconds each) when next needed.
     */
    fun trim() {
        cache.evictAll()
        prebaked.clear()
    }

    /** Every piece of glass made and still in use (held weakly: it goes with its view). */
    private val made = WeakHashMap<GlassDrawable, Boolean>()

    /** A piece of glass was made ([GlassDrawable]'s start). */
    fun made(drawable: GlassDrawable) {
        synchronized(made) { made[drawable] = true }
    }

    /**
     * The shell is covered by a film, or out of sight with the TV short of memory: glass that can't be seen (hidden
     * pages, closed windows; all of it while the shell is in the background) lets go of its own drawings, and every
     * bitmap kept here goes ([trim]), so the memory is really free. Glass on screen keeps its own, so coming back draws
     * at once. How many let theirs go. Main thread.
     */
    fun forgetOffScreen(): Int {
        val all = synchronized(made) { made.keys.toList() }
        var count = 0
        for (glass in all) {
            if (glass.isOnScreen()) continue
            glass.forgetBakes()
            count++
        }
        trim()
        return count
    }

    /**
     * The user's glass was changed (Settings › Look, the players' dimness presets: [Glass.useShades]), or the accent
     * ([Glass.accentChanged]): the drawings made with a colour no longer theirs go at once, and only those ([stale]); each
     * is made again once, when next needed. The rest (the rows, the windows whose glass didn't change) are kept.
     */
    fun dropStale() {
        val all = cache.snapshot() ?: return
        for (key in all.keys) if (stale(key)) cache.remove(key)
    }

    /** Whether [key]'s drawing has a colour in it that is no longer the one a new drawing would have. */
    fun stale(key: Key): Boolean = key.tint != 0 && key.tint != when {
        key.style == TOGGLE || key.focused -> Accent.now.main
        else -> tintOf(Glass.Kind.entries[key.style], key.variant)
    }

    /**
     * The plain look's drawings: the film style's (a window there: its pane over playback), the calm style's
     * ([GlassStyle]), the calm outline alone, and a window's pane over the page ([GlassStyle.Over]).
     */
    const val FILM = 0
    const val CALM = 1
    const val EDGE = 2
    const val PANE = 3

    /** A window: the settings window, a hold window, a small dialog (and the page's own windows, the banner's card). */
    fun isWindow(kind: Glass.Kind): Boolean =
        kind == Glass.Kind.PANEL || kind == Glass.Kind.POPUP || kind == Glass.Kind.DIALOG_POPUP

    /** A window over playback (the film style's): its pane has the Playback glass layer, tint and dimness both. */
    fun playbackPane(kind: Glass.Kind, variant: Int): Boolean = variant == FILM && isWindow(kind)

    /** What a window's pane drawn in [variant] is over: the film style's is over playback, every other over the page. */
    fun over(variant: Int): GlassStyle.Over = if (variant == FILM) GlassStyle.Over.PLAYBACK else GlassStyle.Over.PAGE

    /** The glass of [kind] at this size: selected ([focused], the same in every style) or plain, as [variant]. */
    fun glass(kind: Glass.Kind, focused: Boolean, w: Int, h: Int, density: Float, variant: Int = FILM): Bitmap {
        val look = if (focused) FILM else variant
        val accent = Accent.now
        val tint = if (focused) accent.main else tintOf(kind, look)
        val key = Key(kind.ordinal, focused, w, h, look, density, tint)
        cache.get(key)?.let {
            // Baked ahead ([GlassPrebake]) and used now: a real one, kept as any.
            if (prebaked.isNotEmpty()) prebaked.remove(key)
            return it
        }
        val pad = if (look == EDGE) 0 else pad(kind, focused, density, look == CALM)
        val started = SystemClock.elapsedRealtime()
        val bitmap = Perf.trace("glass bake") { Baker(density, accent.shades).glass(kind, focused, w, h, pad, look, tint) }
        Perf.log { "glass bake ${kind.name.lowercase()}${if (focused) " focused" else ""} ${lookName(look)} ${w}x$h ${SystemClock.elapsedRealtime() - started} ms" }
        cache.put(key, bitmap)
        return bitmap
    }

    private fun lookName(look: Int) = when (look) {
        FILM -> "film"
        CALM -> "calm"
        EDGE -> "edge"
        else -> "pane"
    }

    // ---- Baked ahead while nothing plays ([GlassPrebake]) ------------------------------------------------------------

    /** Drawings put here ahead of need that nothing has drawn yet: they go when spare time ends ([dropPrebaked]). */
    private val prebaked = HashSet<Key>()

    /** A drawing to bake ahead: the very key and drawing [glass] would make for it. */
    internal class Ahead(
        val key: Key, val kind: Glass.Kind, val focused: Boolean, val w: Int, val h: Int, val density: Float,
        val look: Int, val tint: Int, val pad: Int, val shades: Shades,
    )

    /** What [glass] would bake for [kind] at this size, focused or plain in [variant]. Main thread (it reads the tint and the accent). */
    fun ahead(kind: Glass.Kind, focused: Boolean, w: Int, h: Int, density: Float, variant: Int): Ahead {
        val look = if (focused) FILM else variant
        val accent = Accent.now
        val tint = if (focused) accent.main else tintOf(kind, look)
        val pad = if (look == EDGE) 0 else pad(kind, focused, density, look == CALM)
        return Ahead(Key(kind.ordinal, focused, w, h, look, density, tint), kind, focused, w, h, density, look, tint, pad, accent.shades)
    }

    /** Whether [a]'s drawing is here already (without counting as a use). Main thread. */
    fun has(a: Ahead): Boolean = cache.snapshot().containsKey(a.key)

    /** Bakes [a]'s drawing: any thread (its own [Baker], nothing shared). */
    fun bakeAhead(a: Ahead): Bitmap = Baker(a.density, a.shades).glass(a.kind, a.focused, a.w, a.h, a.pad, a.look, a.tint)

    /**
     * Puts [bitmap], baked ahead for [a]: only while its key is still absent, and only if it fits ([aheadFits]). Whether
     * it was put. Main thread.
     */
    fun putAhead(a: Ahead, bitmap: Bitmap): Boolean {
        if (has(a)) return false
        if (!aheadFits(cache.size(), cache.maxSize(), bitmap.byteCount)) {
            Perf.log { "glass prebake ${a.kind.name.lowercase()}${if (a.focused) " focused" else ""} ${a.w}x${a.h} left out: no room" }
            return false
        }
        cache.put(a.key, bitmap)
        prebaked += a.key
        return true
    }

    /**
     * Whether a drawing of [bytes] baked ahead may go into the cache holding [used] of [max]: when it fits without
     * pushing a real drawing out; or when it's small (a title page button's, some 50-150 KB: at most [max] /
     * [AHEAD_SHARE]), pushing out the drawings least recently drawn, as baking it on the spot would anyway. A full cache
     * (the windows' large panes) then doesn't leave the first title page opened to bake its focused button on the main
     * thread as it opens (6-7 ms on a Fire TV Stick 4K Max).
     */
    fun aheadFits(used: Int, max: Int, bytes: Int): Boolean = used + bytes <= max || bytes <= max / AHEAD_SHARE

    /** A drawing baked ahead this small a share of the cache, or smaller, may push out older ones ([aheadFits]). */
    const val AHEAD_SHARE = 32

    /** Spare time ended: the drawings baked ahead that nothing drew go. How many. Main thread. */
    fun dropPrebaked(): Int {
        var n = 0
        for (key in prebaked) if (cache.remove(key) != null) n++
        prebaked.clear()
        return n
    }

    /**
     * Whether [kind]'s plain glass in [variant] has one of the user's layers in it (Settings › Look, [GlassStyle.Shade]):
     * a window's, over the page or over playback, a window-shaped surface in the page, or a page's own button, circle or
     * pod ([isControl], calm).
     */
    fun shaded(kind: Glass.Kind, variant: Int): Boolean =
        (isWindow(kind) && variant != EDGE) || (variant == CALM && isControl(kind))

    /** A button (a pill or a main one), a circle, a "more" button or a pod (chip): what a page has besides its windows and rows. */
    fun isControl(kind: Glass.Kind): Boolean =
        kind == Glass.Kind.PILL || kind == Glass.Kind.BUTTON || kind == Glass.Kind.CIRCLE || kind == Glass.Kind.MORE_ICON ||
            kind == Glass.Kind.CHIP

    /**
     * The colour layer [kind]'s plain glass in [variant] lays over what shows through it ([GlassStyle.Shade.color]), by
     * which of the three glasses it is: a window over the page App glass's ([PANE]), a window over playback Playback
     * glass's ([FILM]; both [GlassStyle.paneTint]), and a window-shaped surface in the page itself (Recent channels:
     * [CALM]) and the page's own buttons, circles and pods Rail, cards & header's, as the rail has it. 0 for the rest,
     * whose drawing has none.
     */
    fun tintOf(kind: Glass.Kind, variant: Int): Int = when {
        !shaded(kind, variant) -> 0
        variant == CALM -> Glass.railShade.color
        else -> GlassStyle.paneTint(over(variant), Glass.appShade, Glass.playbackShade)
    }

    fun toggle(on: Boolean, rowFocused: Boolean, w: Int, h: Int, density: Float): Bitmap {
        // An on switch looks the same on the selected row.
        val variant = if (on) 1 else if (rowFocused) 2 else 0
        val accent = Accent.now
        val key = Key(TOGGLE, false, w, h, variant, density, accent.main)
        cache.get(key)?.let { return it }
        val bitmap = Baker(density, accent.shades).toggle(on, rowFocused && !on, w, h, togglePad(density))
        cache.put(key, bitmap)
        return bitmap
    }

    /** How far shadows and glows reach past the shape: the bitmap is that much bigger on every side. */
    fun pad(kind: Glass.Kind, focused: Boolean, density: Float, calm: Boolean = false): Int {
        val dp = when (kind) {
            // A window's pane has the one window shadow, over the page or over playback.
            Glass.Kind.PANEL, Glass.Kind.POPUP, Glass.Kind.DIALOG_POPUP -> WINDOW_SHADOW_LAYER.reach
            Glass.Kind.CHIP -> if (calm) CALM_CHIP_SHADOW.reach else CHIP_SHADOW.reach
            // The selected row's glow stays inside the row: no room may be added around it.
            Glass.Kind.ROW, Glass.Kind.CELL, Glass.Kind.CELL_BAR -> 0f
            Glass.Kind.CIRCLE, Glass.Kind.PILL, Glass.Kind.BUTTON, Glass.Kind.MORE_ICON -> when {
                focused -> max(FOCUS_GLOW.reach, FOCUS_SHADOW.reach)
                calm -> CALM_CONTROL_SHADOW.reach
                else -> CONTROL_SHADOW.reach
            }
        }
        return ceil(dp * density).toInt()
    }

    fun togglePad(density: Float): Int = ceil(Shadow(0, 0f, TOGGLE_GLOW_BLUR).reach * density).toInt()

    /** The corner radius of [kind] at this size, px: the shared radii of [GlassStyle], in both styles. */
    fun radius(kind: Glass.Kind, w: Int, h: Int, density: Float): Float {
        val half = min(w, h) / 2f
        return when (kind) {
            Glass.Kind.PANEL -> min(GlassStyle.RADIUS_WINDOW * density, half)
            Glass.Kind.POPUP, Glass.Kind.DIALOG_POPUP -> min(GlassStyle.RADIUS_POPUP * density, half)
            Glass.Kind.CIRCLE, Glass.Kind.MORE_ICON, Glass.Kind.PILL, Glass.Kind.CHIP -> half
            Glass.Kind.BUTTON -> min(GlassStyle.RADIUS_BUTTON * density, half)
            // A pill while one line high; taller rows (search results) keep soft corners instead of round ends.
            Glass.Kind.ROW -> min(GlassStyle.RADIUS_ROW * density, half)
            // The Search tab's history pods: fully round ends, a pill whatever their height.
            Glass.Kind.CELL -> half
            // The Search tab's bar: the programme cells' own softer corners.
            Glass.Kind.CELL_BAR -> min(GlassStyle.RADIUS_CELL * density, half)
        }
    }

    /**
     * Draws a flat surface of the page ([GlassStyle.Surface]) in [rect], its corners [r] px: its coats of fill, the
     * faint light from above, the hairline all round and the highlight along the top edge, following the corners.
     * Software drawing into a bitmap that is kept: the guide's stamped patches and [Glass.Kind.CELL] / [Glass.Kind.CELL_BAR] are all made here,
     * so what is one material in [GlassStyle] is one drawing too.
     */
    fun surface(c: Canvas, rect: RectF, r: Float, look: GlassStyle.Surface, density: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = look.fill
        for (i in 0 until look.coats) c.drawRoundRect(rect, r, r, p)
        if (look.sheen) {
            p.shader = LinearGradient(
                0f, rect.top, 0f, rect.top + rect.height() * GlassStyle.SHEEN_SHARE,
                GlassStyle.SHEEN, 0x00FFFFFF, Shader.TileMode.CLAMP,
            )
            c.drawRoundRect(rect, r, r, p)
            p.shader = null
        }
        if (look.edge) {
            val hair = GlassStyle.hairlinePx(density)
            val half = hair / 2f
            p.style = Paint.Style.STROKE
            p.strokeWidth = hair
            p.color = GlassStyle.HAIRLINE
            val inner = RectF(rect).apply { inset(half, half) }
            val ir = (r - half).coerceAtLeast(0f)
            c.drawRoundRect(inner, ir, ir, p)
            // The highlight follows the top edge round the corners: the shape less itself moved down a little.
            val line = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
            val lower = Path().apply {
                addRoundRect(RectF(rect).apply { offset(0f, GlassStyle.HIGHLIGHT_DP * density) }, r, r, Path.Direction.CW)
            }
            if (line.op(lower, Path.Op.DIFFERENCE)) {
                p.style = Paint.Style.FILL
                p.color = look.highlight
                c.drawPath(line, p)
            }
        }
    }
}

/** A soft shadow or glow: its colour, how far down it falls and its blur, in dp. */
private class Shadow(val color: Int, val dy: Float, val sigma: Float) {
    /** Past 2.5 sigma what's left is under 1% and can't be seen. */
    val reach: Float get() = abs(dy) + 2.5f * sigma
}

/**
 * Draws the glass in software, the selected look and the switches in the accent's [shades]. Blurred layers are drawn at up
 * to a quarter size and enlarged smoothly, so even the full-height settings window takes a few milliseconds.
 */
private class Baker(private val density: Float, private val shades: Shades) {

    private fun px(dp: Float) = dp * density

    /** [tint]: what a window lays over what shows through it ([GlassBakes.tintOf]). */
    fun glass(kind: Glass.Kind, focused: Boolean, w: Int, h: Int, pad: Int, variant: Int, tint: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w + 2 * pad, h + 2 * pad, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.translate(pad.toFloat(), pad.toFloat())
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val r = GlassBakes.radius(kind, w, h, density)
        when {
            !focused && variant == GlassBakes.EDGE -> edge(c, rect, r)
            Glass.isRow(kind) && focused -> {
                // As the released selected row: a white body 3dp inside the row, its glow in that margin.
                val margin = px(3f)
                val body = RectF(rect).apply { inset(margin, margin) }
                if (body.width() > 0f && body.height() > 0f) {
                    // Round ends on a one-line row; a taller one (a search result with its cover) keeps the row's
                    // soft corners, so what's inside never pokes out of the white.
                    val br = min(min(body.width(), body.height()) / 2f, r - margin)
                    // A crisp rim, as the reference photo: no glow round it.
                    focusedBody(c, pad, w, h, body, br)
                }
            }
            // The cell glass: the very drawing the guide's programme cells are stamped from.
            kind == Glass.Kind.CELL || kind == Glass.Kind.CELL_BAR -> GlassBakes.surface(c, rect, r, GlassStyle.CELL, density)
            kind == Glass.Kind.ROW -> {
                fill(c, rect, r, GlassStyle.ROW_FILL)
                crescent(c, rect, r, px(0.75f), GlassStyle.ROW_HIGHLIGHT)
            }
            focused -> {
                // Its soft shadow below; the rim stays crisp, with no glow round it (the reference photo).
                outside(c, pad, w, h, rect, r, FOCUS_SHADOW)
                focusedBody(c, pad, w, h, rect, r)
            }
            // A window over the page, or over playback (the film style's): its pane.
            variant == GlassBakes.PANE || GlassBakes.playbackPane(kind, variant) ->
                pane(c, pad, w, h, rect, r, tint, GlassStyle.paneSheen(GlassBakes.over(variant)))
            variant == GlassBakes.CALM -> calm(c, kind, pad, w, h, rect, r, tint)
            else -> clear(c, kind, pad, w, h, rect, r)
        }
        return bitmap
    }

    /**
     * Unselected glass in the calm style ([GlassStyle]): a soft shadow outside, then one dark tint (Rail, cards & header's
     * colour layer, [tint], for a window-shaped surface and the page's buttons and pods alike, as the rail has it), a
     * faint light from above, the hairline and the top highlight. What shows through the tint (the blurred page, or
     * whatever is behind) is drawn under this by [GlassDrawable], or is simply there.
     */
    private fun calm(c: Canvas, kind: Glass.Kind, pad: Int, w: Int, h: Int, rect: RectF, r: Float, tint: Int) {
        val window = GlassBakes.isWindow(kind)
        val chip = kind == Glass.Kind.CHIP
        outside(c, pad, w, h, rect, r, if (window) WINDOW_SHADOW_LAYER else if (chip) CALM_CHIP_SHADOW else CALM_CONTROL_SHADOW)
        if (Color.alpha(tint) > 0) fill(c, rect, r, tint)
        val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
        sheen.shader = LinearGradient(
            0f, rect.top, 0f, rect.top + rect.height() * GlassStyle.SHEEN_SHARE,
            GlassStyle.SHEEN, 0x00FFFFFF, Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(rect, r, r, sheen)
        edge(c, rect, r)
    }

    /** The calm style's outline: the hairline all round and the highlight along the top edge. */
    private fun edge(c: Canvas, rect: RectF, r: Float) {
        stroke(c, rect, r, GlassStyle.hairlinePx(density), GlassStyle.HAIRLINE)
        crescent(c, rect, r, px(GlassStyle.HIGHLIGHT_DP), GlassStyle.HIGHLIGHT)
    }

    /**
     * A window's pane, drawn over what shows through it (the blurred page or film, by [GlassDrawable]): a soft shadow
     * outside, then what it lays over that by what it's over ([tint], [GlassStyle.paneTint]: App glass's colour layer on
     * pages, Playback glass's over playback, none by default; [sheen], [GlassStyle.paneSheen]: a faint light from above
     * on pages only), the glow under its top edge and its reflective rim ([reflectiveRim]).
     */
    private fun pane(c: Canvas, pad: Int, w: Int, h: Int, rect: RectF, r: Float, tint: Int, sheen: Int) {
        outside(c, pad, w, h, rect, r, WINDOW_SHADOW_LAYER)
        if (Color.alpha(tint) > 0) fill(c, rect, r, tint)
        if (Color.alpha(sheen) > 0) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f, rect.top, 0f, rect.top + rect.height() * GlassStyle.SHEEN_SHARE,
                sheen, sheen and 0x00FFFFFF, Shader.TileMode.CLAMP,
            )
            c.drawRoundRect(rect, r, r, paint)
        }
        crescent(c, rect, r, px(GlassStyle.RIM_GLOW_DP), GlassStyle.RIM_GLOW)
        reflectiveRim(c, rect, r)
    }

    /**
     * A pane's reflective rim ([GlassStyle] RIM_*): bright along the top and round the top corners, fading down the
     * sides to a faint line, and a softer catch of light round the foot.
     */
    private fun reflectiveRim(c: Canvas, rect: RectF, r: Float) {
        val h = rect.height()
        if (h <= 0f) return
        val width = px(GlassStyle.RIM_DP)
        val half = width / 2f
        val corner = (r / h).coerceIn(0f, 0.5f)
        val fade = ((r + px(GlassStyle.RIM_FADE_DP)) / h).coerceIn(corner, 0.5f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            intArrayOf(
                GlassStyle.RIM_TOP, GlassStyle.RIM_TOP, GlassStyle.RIM_SIDE,
                GlassStyle.RIM_SIDE, GlassStyle.RIM_FOOT, GlassStyle.RIM_FOOT,
            ),
            floatArrayOf(0f, corner, fade, 1f - fade, 1f - corner, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(RectF(rect).apply { inset(half, half) }, max(r - half, 0f), max(r - half, 0f), paint)
    }

    /** Unselected glass of a control (a button, pill or chip): shadow, glaze, bevel and rim over the film. */
    private fun clear(c: Canvas, kind: Glass.Kind, pad: Int, w: Int, h: Int, rect: RectF, r: Float) {
        val chip = kind == Glass.Kind.CHIP
        outside(c, pad, w, h, rect, r, if (chip) CHIP_SHADOW else CONTROL_SHADOW)
        // Milky white over the film: plain white at an alpha is the same as Screen with white.
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = css(160f, rect, CONTROL_GLAZE, CONTROL_GLAZE_STOPS)
        c.drawRoundRect(rect, r, r, paint)
        val band = if (chip) px(3f) else (0.15f * min(w, h)).coerceIn(px(4f), px(7f))
        bevel(c, pad, w, h, rect, r, band)
        rim(c, rect, r, if (chip) px(0.75f) else px(1f))
        crescent(c, rect, r, px(0.75f), RIM_CRESCENT)
    }

    /**
     * A selected control or row (Icy Mist + Sky Rim, [FocusLook]): the sky rim at the body's edge and the navy band
     * inside it, then the mist, a gentle frost from top to bottom with its inner shade, its top highlight and its
     * bright frosted edge.
     */
    private fun focusedBody(c: Canvas, pad: Int, w: Int, h: Int, body: RectF, r: Float) {
        fill(c, body, r, shades.focusBand)
        stroke(c, body, r, px(FocusLook.RING_DP), shades.focusRim)
        val mist = RectF()
        if (!FocusLook.mistBox(body, density, mist)) return
        val mr = min(FocusLook.mistRadius(r, density), min(mist.width(), mist.height()) / 2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Near-white ice at the top to a deeper frost at the bottom. Opaque, as the reference photo's: the band under it
        // never shows through.
        paint.shader = css(160f, mist, intArrayOf(shades.mistTop, shades.focusFill, shades.mistFoot), FOCUS_BODY_STOPS)
        c.drawRoundRect(mist, mr, mr, paint)
        val lifted = RectF(mist).apply { offset(0f, -px(1.5f)) }
        innerLayer(c, pad, w, h, mist, mr, intArrayOf(shades.mistShade), lifted, mr, px(2f), reach = 0f)
        crescent(c, mist, mr, px(1f), FOCUS_HIGHLIGHT)
        stroke(c, mist, mr, px(FocusLook.SHINE_DP), shades.focusShine)
    }

    /**
     * Shadows and glows outside the shape only: cut out of it, so a see-through body never shows its own shadow.
     */
    private fun outside(c: Canvas, pad: Int, w: Int, h: Int, rect: RectF, r: Float, vararg layers: Shadow) {
        c.save()
        clipOut(c, inside(rect, r, 0f))
        for (layer in layers) blurred(c, pad, w, h, rect, r, px(layer.dy), px(layer.sigma), layer.color)
        val cut = Paint(Paint.ANTI_ALIAS_FLAG)
        cut.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        c.drawRoundRect(rect, r, r, cut)
        c.restore()
    }

    /** A blurred copy of the shape, moved down by [dy], drawn small and enlarged. */
    private fun blurred(c: Canvas, pad: Int, w: Int, h: Int, rect: RectF, r: Float, dy: Float, sigma: Float, color: Int) {
        val q = scaleFor(sigma)
        val small = smallBitmap(w, h, pad, q)
        val shape = scaled(rect, pad, q).apply { offset(0f, dy / q) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        paint.maskFilter = blurFilter(sigma / q)
        Canvas(small).drawRoundRect(shape, r / q, r / q, paint)
        val p = -pad.toFloat()
        c.drawBitmap(small, null, RectF(p, p, p + small.width * q, p + small.height * q), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    /** A glow along the inside edge, brightest at the top and right, fading in over [band]. */
    private fun bevel(c: Canvas, pad: Int, w: Int, h: Int, rect: RectF, r: Float, band: Float) {
        val e = band * 0.3f
        val cut = RectF(rect).apply { inset(e, e) }
        innerLayer(c, pad, w, h, rect, r, BEVEL, cut, max(r - e, 0f), band * 0.3f, reach = band)
    }

    /**
     * Something soft inside the shape: [colors] (one, or a gradient towards the top right) less a blurred [cut]
     * shape. Made small when the blur is wide, then drawn back through the sharp shape so the outline stays crisp.
     * Nothing is drawn deeper than [reach] in from the edge (0: everywhere).
     */
    private fun innerLayer(
        c: Canvas, pad: Int, w: Int, h: Int, rect: RectF, r: Float,
        colors: IntArray, cut: RectF, cutRadius: Float, sigma: Float, reach: Float,
    ) {
        val q = scaleFor(sigma)
        val small = smallBitmap(w, h, pad, q)
        val sc = Canvas(small)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        if (colors.size > 1) fill.shader = css(45f, scaled(rect, pad, q), colors, null) else fill.color = colors[0]
        sc.drawPaint(fill)
        if (cut.width() > 0f && cut.height() > 0f) {
            val erase = Paint(Paint.ANTI_ALIAS_FLAG)
            erase.maskFilter = blurFilter(sigma / q)
            erase.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            sc.drawRoundRect(scaled(cut, pad, q), cutRadius / q, cutRadius / q, erase)
        }
        val m = Matrix()
        m.setScale(q, q)
        m.postTranslate(-pad.toFloat(), -pad.toFloat())
        val shader = BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(m)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.shader = shader
        c.save()
        if (reach > 0f) clipOut(c, inside(rect, r, reach))
        c.drawRoundRect(rect, r, r, paint)
        c.restore()
    }

    /** The bright edge: light at the top left, faint down the sides, a small catch at the bottom right. */
    private fun rim(c: Canvas, rect: RectF, r: Float, width: Float) {
        val half = width / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.shader = css(140f, rect, RIM, RIM_STOPS)
        c.drawRoundRect(RectF(rect).apply { inset(half, half) }, max(r - half, 0f), max(r - half, 0f), paint)
    }

    private fun stroke(c: Canvas, rect: RectF, r: Float, width: Float, color: Int) {
        val half = width / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.color = color
        c.drawRoundRect(RectF(rect).apply { inset(half, half) }, max(r - half, 0f), max(r - half, 0f), paint)
    }

    private fun fill(c: Canvas, rect: RectF, r: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        c.drawRoundRect(rect, r, r, paint)
    }

    /** A thin line along the top inside edge that follows the curve: the shape less itself moved down by [d]. */
    private fun crescent(c: Canvas, rect: RectF, r: Float, d: Float, color: Int) {
        val line = Path()
        line.addRoundRect(rect, r, r, Path.Direction.CW)
        val lower = Path()
        lower.addRoundRect(RectF(rect).apply { offset(0f, d) }, r, r, Path.Direction.CW)
        // If the shapes can't be subtracted, no line rather than the whole shape filled.
        if (!line.op(lower, Path.Op.DIFFERENCE)) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        c.drawPath(line, paint)
    }

    /** The settings switch: a track in the accent with a glow when on, a faint one when off; the knob on that side. */
    fun toggle(on: Boolean, rowFocused: Boolean, w: Int, h: Int, pad: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w + 2 * pad, h + 2 * pad, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.translate(pad.toFloat(), pad.toFloat())
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val r = min(w, h) / 2f
        if (on) {
            outside(c, pad, w, h, rect, r, Shadow(shades.glow, 0f, TOGGLE_GLOW_BLUR))
            val track = Paint(Paint.ANTI_ALIAS_FLAG)
            val colors = intArrayOf(shades.trackTop, shades.accent, shades.trackFoot)
            track.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors, TOGGLE_ON_STOPS, Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, r, r, track)
            crescent(c, rect, r, px(1f), TOGGLE_ON_SHADE)
        } else {
            // On the white selected row a white track would vanish: it turns dark navy there (another accent's own dark).
            fill(c, rect, r, if (rowFocused) shades.offOnMist else TOGGLE_OFF)
            if (!rowFocused) crescent(c, rect, r, px(0.5f), TOGGLE_OFF_CRESCENT)
            stroke(c, rect, r, px(0.5f), if (rowFocused) shades.offOnMist else TOGGLE_OFF_RIM)
        }
        val inset = px(2f)
        val d = max(h - 2 * inset, 1f)
        val left = if (on) w - inset - d else inset
        val knob = RectF(left, (h - d) / 2f, left + d, (h + d) / 2f)
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        shadow.color = KNOB_SHADOW
        shadow.maskFilter = blurFilter(px(1f))
        c.drawOval(RectF(knob).apply { offset(0f, px(1f)) }, shadow)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(knob.left + 0.35f * d, knob.top + 0.3f * d, 0.7f * d, KNOB_LIGHT, shades.knobEdge, Shader.TileMode.CLAMP)
        c.drawOval(knob, paint)
        return bitmap
    }

    /** How much smaller a blur of [sigma] px can be drawn and still enlarge smoothly. */
    private fun scaleFor(sigma: Float): Float = (sigma / 2.5f).toInt().coerceIn(1, 4).toFloat()

    private fun smallBitmap(w: Int, h: Int, pad: Int, q: Float): Bitmap = Bitmap.createBitmap(
        max(ceil((w + 2 * pad) / q).toInt(), 1),
        max(ceil((h + 2 * pad) / q).toInt(), 1),
        Bitmap.Config.ARGB_8888,
    )

    private fun scaled(rect: RectF, pad: Int, q: Float) =
        RectF((rect.left + pad) / q, (rect.top + pad) / q, (rect.right + pad) / q, (rect.bottom + pad) / q)

    /** BlurMaskFilter takes a radius, not a sigma; and a radius of 0 is refused. */
    private fun blurFilter(sigma: Float) = BlurMaskFilter(max((sigma - 0.5f) / 0.57735f, 0.1f), BlurMaskFilter.Blur.NORMAL)

    /**
     * A plain rectangle inside the shape where everything is at least [reach] in from the edge: drawing there can
     * be skipped, which keeps the tall settings window quick.
     */
    private fun inside(rect: RectF, r: Float, reach: Float): RectF {
        val k = (if (reach >= r) reach else r - (r - reach) / SQRT2) + 1f
        return RectF(rect).apply { inset(k, k) }
    }

    private fun clipOut(c: Canvas, rect: RectF) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            c.clipOutRect(rect)
        } else {
            @Suppress("DEPRECATION") c.clipRect(rect, Region.Op.DIFFERENCE)
        }
    }

    /**
     * A gradient at a CSS angle (0 = towards the top, 90 = towards the right) that spans the rectangle the way
     * CSS does, so the colours match the design.
     */
    private fun css(angle: Float, rect: RectF, colors: IntArray, stops: FloatArray?): LinearGradient {
        val rad = Math.toRadians(angle.toDouble())
        val dx = sin(rad).toFloat()
        val dy = (-cos(rad)).toFloat()
        val half = (rect.width() * abs(dx) + rect.height() * abs(dy)) / 2f
        val cx = rect.centerX()
        val cy = rect.centerY()
        return LinearGradient(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half, colors, stops, Shader.TileMode.CLAMP)
    }
}

// ---- The material (dp; colours ARGB) -------------------------------------

private const val FOCUS_FADE_MS = 140f
private const val CONTROL_FILM_ALPHA = 0.92f
private val SQRT2 = sqrt(2f)

/** Where there's no film (copy failed, older TV, Home): dark enough that nothing behind can be read. */
private val PANEL_FALLBACK_TOP = 0xE01A1D24.toInt()
private val PANEL_FALLBACK_BOTTOM = 0xE80C0E12.toInt()
private const val PANEL_FALLBACK_ALPHA = 0.89f
private val CONTROL_FALLBACK = 0x40000000
private const val DIALOG_LIGHT = 0xBF / 255f

private val CONTROL_SHADOW = Shadow(0x4D000000, 4f, 6f)
private val CHIP_SHADOW = Shadow(0x33000000, 2f, 3f)
/** A window's, its pane's over the page or over playback, and the page's own windows' (the rail, the banner's card). */
private val WINDOW_SHADOW_LAYER = Shadow(GlassStyle.WINDOW_SHADOW, GlassStyle.WINDOW_SHADOW_DY, GlassStyle.WINDOW_SHADOW_BLUR)
// The calm style's (the app's own screens'), from the shared style.
private val CALM_CONTROL_SHADOW = Shadow(GlassStyle.CONTROL_SHADOW, GlassStyle.CONTROL_SHADOW_DY, GlassStyle.CONTROL_SHADOW_BLUR)
private val CALM_CHIP_SHADOW = Shadow(GlassStyle.CHIP_SHADOW, GlassStyle.CHIP_SHADOW_DY, GlassStyle.CHIP_SHADOW_BLUR)
// Small and faint: the controls sit just under the time, which a big blue haze would cover. The glow's reach still sets
// the room a selected control's drawing has round it ([GlassBakes.pad]), so nothing laid out moves; the rim is crisp
// now (Icy Mist + Sky Rim's reference photo), so only the shadow is drawn there.
private val FOCUS_GLOW = Shadow(0, 0f, 5f)
private val FOCUS_SHADOW = Shadow(0x59000000, 5f, 7f)
/** An on switch's glow, in the accent ([Shades.glow]): its blur, dp. */
private const val TOGGLE_GLOW_BLUR = 3f

/** A flat strip's glaze, evenly. */
private const val FLAT_GLAZE = 0x17FFFFFF
private val CONTROL_GLAZE = intArrayOf(0x33FFFFFF, 0x0FFFFFFF, 0x1AFFFFFF)
private val CONTROL_GLAZE_STOPS = floatArrayOf(0f, 0.45f, 1f)
/** Bottom left to top right. */
private val BEVEL = intArrayOf(0x12FFFFFF, 0x26FFFFFF)
private val RIM = intArrayOf(0xA6FFFFFF.toInt(), 0x40FFFFFF, 0x1AFFFFFF, 0x1AFFFFFF, 0x66FFFFFF)
private val RIM_STOPS = floatArrayOf(0f, 0.3f, 0.5f, 0.85f, 1f)
private val RIM_CRESCENT = 0x73FFFFFF

// The selected look and an on switch: their colours are the accent's ([Shades]).
private val FOCUS_BODY_STOPS = floatArrayOf(0f, 0.55f, 1f)
private val FOCUS_HIGHLIGHT = 0xFFFFFFFF.toInt()
private val TOGGLE_ON_STOPS = floatArrayOf(0f, 0.5f, 1f)
private val TOGGLE_ON_SHADE = 0x40000000
private val TOGGLE_OFF = 0x29FFFFFF
private val TOGGLE_OFF_CRESCENT = 0x33FFFFFF
private val TOGGLE_OFF_RIM = 0x1FFFFFFF
private val KNOB_SHADOW = 0x4D000000
private val KNOB_LIGHT = 0xFFFFFFFF.toInt()
