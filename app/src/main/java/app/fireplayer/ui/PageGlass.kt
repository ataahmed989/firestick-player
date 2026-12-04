package app.fireplayer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Process
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import app.fireplayer.vod.ui.VisibleSpan
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * What a window over the page shows through its glass ([Glass.overlay]): one small blurred picture of what is really
 * behind it, shared by every such window. The page's own layers ([layers]: the wallpaper and the pages, never the
 * windows or the rail above them) are drawn into a picture a tenth of the screen's size, which is blurred once and
 * kept; each window then draws its part of it ([GlassDrawable]) under the style's tint ([GlassStyle]).
 *
 * It works only for glass on screen, and only when there is something new to show:
 *  - a window appearing ([onGlassAppeared]) is copied for just before it's first drawn, so it opens as true glass; one
 *    that may show its new copy late ([GlassDrawable.backdropMayLag]: the tab rail, whose first frame of widening
 *    barely shows it) has it made just after that frame instead, so no frame waits for the copy, and is told it's
 *    still on its way ([copyOwed]) until it has come;
 *  - while one shows, a change under it ([contentChanged], told by the [GlassLayer]s) is copied once it has settled,
 *    a couple of times a second at most ([GlassStyle.nextCaptureAt]) and only once the page holds still
 *    ([GlassStyle.stillAt]), just after a frame, and fades in;
 *  - with no window showing, or nothing changing under one, nothing is drawn, copied or blurred, and no timer runs.
 *
 * A window that lies inside the page (a hold window) leaves itself out of the picture ([capturing]), so glass never
 * blurs itself. The drawing runs on the main thread, as a small software drawing: inside the frame for a window that
 * can't wait, otherwise just after one. The blur of a copy made after a frame runs on a thread of its own
 * ([blurThread]); the picture it makes is new and never written to again, and only the main thread swaps it in
 * ([apply]). A copy made for a page that has since stopped or let its pictures go ([generation]) is dropped.
 *
 * When every window showing it says what part of the page it shows ([GlassDrawable.backdropNeed]: the tab rail, its strip
 * along the left edge), a copy draws only that part and the blur's reach round it, into a picture that size; the rows and
 * cards further off aren't drawn at all ([SoftCull]). Every pixel inside the part said is the same as a whole copy's
 * (the blur reaches three radii, and the part drawn reaches further). A window that then wants more than the copy
 * covers has it copied afresh before it's drawn ([coversAll]).
 */
class PageGlass(
    private val root: View,
    private val layers: List<View>,
    /** The Glass refresh setting, copies a second. */
    private val refreshPerSec: () -> Int,
) : GlassSource {

    private val handler = Handler(Looper.getMainLooper())
    private val density = root.resources.displayMetrics.density
    private val drawables = WeakHashMap<GlassDrawable, Boolean>()
    private val location = IntArray(2)

    /** The blurred picture windows show, and the one it fades in over. */
    private var shown: Bitmap? = null
    private var before: Bitmap? = null
    /** What the layers are drawn into, before the blur: as large as the part a copy draws. */
    private var scratch: Bitmap? = null
    private var scratchCanvas: Canvas? = null
    /**
     * The next copy's pixels and its blur's working room. Handed to each copy ([Copy]) and given back once its blur is
     * done; empty while a copy blurring on [blurThread] has them (a copy made meanwhile has its own).
     */
    private var pixels = IntArray(0)
    private var work = IntArray(0)

    private var fadeStart = 0L
    private var capturedAt = 0L
    /** A window may be on screen: changes under it count. */
    private var active = false
    /** A copy is owed before the next drawing (a window appeared). */
    private var wanted = false
    /** The page changed while no window showed: the picture kept is out of date. */
    private var stale = false
    private var armed = false
    private var pending = false
    private var running = true
    /** The page couldn't be drawn into a picture: windows keep their dark fill. */
    private var failed = false
    /** No change under the windows is copied before this uptime ([holdUntil]). */
    private var heldUntil = 0L
    /** The part of the page [shown] is true for, in [root]'s px; null: all of it. */
    private var shownCovers: Rect? = null
    private val need = Rect()
    private val tmp = Rect()

    // ---- A copy made just after a frame ([postDraw]), its blur on [blurThread] -------------------------------------

    private enum class Step { IDLE, DRAW_POSTED, BLURRING }
    private var step = Step.IDLE
    /** The copy posted fades in over the picture shown (a refresh), and may show a frame late (the rail's first). */
    private var stepFade = false
    private var stepLag = false
    /** Asked for while a copy was blurring: copied again once that one has landed. */
    private var again = false
    private var inFlight: Copy? = null
    /** Each copy's number; [applied] is the newest shown, so an older one landing late never replaces it. */
    private var serial = 0
    private var applied = 0
    /** Moves on when the page stops or lets its pictures go ([stop], [trim]): a copy made before is dropped. */
    @Volatile private var generation = 0
    /** When the page under the windows last changed, and when the refresh pending for it was due (uptime ms). */
    private var lastChangeAt = 0L
    private var dueAt = 0L
    /** Times the copy posted waited for a layout to come (it draws anyway after a few). */
    private var layoutWaits = 0

    /** One copy: its pixels and where its picture lies; [picture] is set by its blur. */
    private class Copy(
        val gen: Int,
        val serial: Int,
        val px: IntArray,
        val work: IntArray,
        val w: Int,
        val h: Int,
        val radius: Int,
        val fade: Boolean,
        val lag: Boolean,
        val covers: Rect?,
        val scaleX: Float,
        val scaleY: Float,
        val originX: Int,
        val originY: Int,
    ) {
        @Volatile var picture: Bitmap? = null
        val done = CountDownLatch(1)
        /** Main thread: its pixels were given back and its picture offered ([land]). */
        var landed = false
    }

    override val navigating = false
    override var screenScale = GlassStyle.BACKDROP_SCALE.toFloat()
        private set
    override var screenScaleY = GlassStyle.BACKDROP_SCALE.toFloat()
        private set
    override var originX = 0
        private set
    override var originY = 0
        private set

    override fun frame(kind: GlassBackdrop.Kind): Bitmap? = shown

    /** The rail's copy ([Copy.lag]) is posted, waiting for a layout or blurring, or one is to follow the copy blurring. */
    override val copyOwed: Boolean
        get() = running && !failed && (again || when (step) {
            Step.IDLE -> false
            Step.DRAW_POSTED -> stepLag
            Step.BLURRING -> inFlight?.lag == true
        })

    override fun previous(kind: GlassBackdrop.Kind): Bitmap? = if (fadeFraction() < 1f) before else null

    override fun fadeFraction(): Float {
        if (fadeStart == 0L || before == null) return 1f
        val f = (SystemClock.uptimeMillis() - fadeStart) / GlassStyle.BACKDROP_FADE_MS.toFloat()
        if (f < 1f) return f.coerceAtLeast(0f)
        // The fade is over: the older picture goes.
        fadeStart = 0L
        before = null
        return 1f
    }

    override fun register(drawable: GlassDrawable) {
        drawables[drawable] = true
    }

    /** A window over the page appeared (or shows its backdrop again): copied before it's next drawn. */
    override fun onGlassAppeared() {
        if (!running) return
        active = true
        wanted = true
        arm()
    }

    override fun onGlassDrawn() {
        active = true
        // Drawn with nothing new to show (its copy was dropped, or it wasn't on screen when one was due), or shown more
        // of the page than the copy holds: owed now. A copy on its way already answers it.
        if ((wanted || stale || shown == null || !coversAll()) && !failed && !armed && running && step == Step.IDLE) {
            wanted = true
            arm()
            redraw()
        }
    }

    /**
     * What's under the windows changed: [target], something in a [GlassLayer], is to be drawn again (null: something
     * there). One check while no window shows. A window that lies inside the page (a hold window) redrawing itself, or
     * something it holds, isn't a change under it: it's left out of the picture anyway.
     */
    fun contentChanged(target: View? = null) {
        if (!active) {
            stale = true
            return
        }
        if (capturing || !running) return
        if (target != null && inWindow(target)) return
        val now = SystemClock.uptimeMillis()
        // Kept while a refresh is pending too: it waits for the page to have held still ([GlassStyle.stillAt]).
        lastChangeAt = now
        if (pending) return
        pending = true
        dueAt = GlassStyle.nextCaptureAt(now, capturedAt, refreshPerSec())
        handler.postAtTime(refresh, dueAt)
    }

    /** The screen is shown again ([stop] undone). */
    fun start() {
        running = true
    }

    /** The screen is covered or gone: nothing more is copied, and nothing is left waiting. */
    fun stop() {
        running = false
        handler.removeCallbacks(refresh)
        pending = false
        active = false
        stale = true
        disarm()
        dropCopies()
    }

    /** [trim], unless a window may be on screen (its picture stays): true when the pictures went. */
    fun trimIfIdle(): Boolean {
        if (active) return false
        trim()
        return true
    }

    /** Lets the pictures go (film mode, low memory); the next window is copied afresh. */
    fun trim() {
        dropCopies()
        shown = null
        shownCovers = null
        before = null
        scratch = null
        scratchCanvas = null
        pixels = IntArray(0)
        work = IntArray(0)
        fadeStart = 0L
        for (d in drawables.keys) d.forgetFilm()
    }

    /**
     * Glass showing this picture is in motion until [uptimeMs] (the tab rail widening): a change under it isn't copied
     * before then, so no copy lands in the middle of the motion; it is copied once that time has come. A window
     * appearing is still copied for at once ([onGlassAppeared]).
     */
    fun holdUntil(uptimeMs: Long) {
        if (uptimeMs > heldUntil) heldUntil = uptimeMs
    }

    /** A copy posted or blurring is forgotten: one that lands later is dropped ([generation]). */
    private fun dropCopies() {
        generation++
        handler.removeCallbacks(drawStep)
        Choreographer.getInstance().removeFrameCallback(afterFrame)
        step = Step.IDLE
        inFlight = null
        again = false
        layoutWaits = 0
    }

    private val refresh: Runnable = Runnable {
        pending = false
        if (!running) return@Runnable
        val now = SystemClock.uptimeMillis()
        if (now < heldUntil) {
            // Glass over the page is in motion: looked at again once that has ended.
            pending = true
            dueAt = max(dueAt, heldUntil)
            handler.postAtTime(refresh, heldUntil)
            return@Runnable
        }
        // Still changing (a card shrinking back under the rail, say): copied once it holds still, not part-way.
        GlassStyle.stillAt(now, dueAt, lastChangeAt)?.let {
            pending = true
            handler.postAtTime(refresh, it)
            return@Runnable
        }
        if (!anySeen()) {
            // The last window went: what changes under nothing isn't copied, only remembered as changed.
            active = false
            stale = true
            return@Runnable
        }
        if (step != Step.IDLE) {
            // A copy is on its way: this one follows it.
            pending = true
            handler.postAtTime(refresh, now + FRAME_MS)
            return@Runnable
        }
        // Drawn just after the next frame, so it never makes one late; it fades in over the picture shown.
        stepFade = true
        stepLag = false
        step = Step.DRAW_POSTED
        Choreographer.getInstance().postFrameCallback(afterFrame)
    }

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        disarm()
        // The rail's copy made after the frame before, still blurring: this frame waits for it a moment at most.
        inFlight?.let { if (step == Step.BLURRING && it.lag) join(it) }
        // A window shows more of the page than the copy it has holds (one that opened over the rail's): copied afresh.
        if (!wanted && running && step == Step.IDLE && shown != null && shownCovers != null && !coversAll()) wanted = true
        if (wanted && running && anyShown()) {
            wanted = false
            when {
                // A window just opened: it starts on what's behind it now, not fading from what the last one showed.
                !allMayLag() -> copyNow()
                // Only the rail's: its picture is made just after this frame, which shows the one it has (or the dark
                // fill) at the little strength the widening's first frame gives it; the rail keeps it that weak until
                // the new one has come ([copyOwed]), however many frames that takes.
                step == Step.IDLE -> {
                    stepLag = true
                    stepFade = false
                    postDraw()
                }
                // One posted already (a refresh) is drawn just after this frame anyway: it shows at once, unfaded.
                step == Step.DRAW_POSTED -> {
                    stepLag = true
                    stepFade = false
                }
                else -> again = true
            }
        }
        true
    }

    /** Posts the copy's drawing to run just after the frame being made now (ahead of any frame's barrier). */
    private fun postDraw() {
        step = Step.DRAW_POSTED
        handler.sendMessage(Message.obtain(handler, drawStep).apply { isAsynchronous = true })
    }

    /** At a frame (before its drawing): the copy is drawn just after it. */
    private val afterFrame = Choreographer.FrameCallback {
        handler.sendMessage(Message.obtain(handler, drawStep).apply { isAsynchronous = true })
    }

    /** Draws the copy posted (main thread, outside any frame) and hands its blur to [blurThread]. */
    private val drawStep: Runnable = Runnable {
        if (step != Step.DRAW_POSTED) return@Runnable
        if (!running || failed || !anyShown()) {
            noCopy()
            return@Runnable
        }
        if (root.isLayoutRequested && layoutWaits < MAX_LAYOUT_WAITS) {
            // Things are about to move: drawn once they have, just after the next frame.
            layoutWaits++
            Choreographer.getInstance().postFrameCallback(afterFrame)
            return@Runnable
        }
        layoutWaits = 0
        val c = Perf.trace("page glass copy") { drawCopy(stepFade, stepLag) }
        if (c == null) {
            noCopy()
            return@Runnable
        }
        step = Step.BLURRING
        inFlight = c
        blurThread.execute { blurOff(c) }
        // The rail's: the next frame may wait for it a moment ([join]).
        if (c.lag) arm()
    }

    /** The copy posted won't be made: the rail, holding its film weak for it ([copyOwed]), is drawn again as it is. */
    private fun noCopy() {
        step = Step.IDLE
        if (stepLag) redraw()
    }

    /** On [blurThread]: the copy's blur, then back to the main thread with its picture. */
    private fun blurOff(c: Copy) {
        try {
            if (c.gen == generation) c.picture = Perf.trace("page glass blur (worker)") { blur(c) }
        } catch (t: Throwable) {
            // Out of memory, say: no picture this time; the windows keep the one they have.
        }
        c.done.countDown()
        handler.sendMessage(Message.obtain(handler) { land(c) }.apply { isAsynchronous = true })
    }

    /** A frame waits for the rail's copy, [GlassStyle.COPY_JOIN_MS] at most; it shows from the next frame otherwise. */
    private fun join(c: Copy) = Perf.trace("page glass wait") {
        val ready = try {
            c.done.await(GlassStyle.COPY_JOIN_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            false
        }
        if (ready) land(c)
    }

    /** A copy's blur is done (main thread): its pixels are given back and its picture shown, unless outdated. */
    private fun land(c: Copy) {
        if (c.landed) return
        c.landed = true
        if (inFlight === c) {
            inFlight = null
            step = Step.IDLE
        }
        // Its arrays are free again: kept for the next copy, unless one made meanwhile has its own.
        if (c.gen == generation && pixels.isEmpty()) {
            pixels = c.px
            work = c.work
        }
        // The rail's that brought no picture (out of memory, or outdated): it no longer waits for one ([copyOwed]).
        if (!apply(c, redraw = true) && c.lag) redraw()
        if (step == Step.IDLE && again && running) {
            again = false
            wanted = true
            arm()
            redraw()
        }
    }

    /**
     * Shows [c]'s picture (main thread, the only place one is swapped in): faded in over the one shown for a refresh, at
     * once otherwise. A copy outdated meanwhile (a newer one shown, or the page stopped since) is dropped: false.
     */
    private fun apply(c: Copy, redraw: Boolean): Boolean {
        val next = c.picture ?: return false
        if (c.gen != generation || c.serial <= applied) return false
        applied = c.serial
        val old = shown
        // A fade needs both pictures lined up the same (a part copied and a whole one both start at the page's corner).
        val lined = originX == c.originX && originY == c.originY && screenScale == c.scaleX && screenScaleY == c.scaleY
        if (c.fade && old != null && lined) {
            before = old
            fadeStart = SystemClock.uptimeMillis()
        } else {
            before = null
            fadeStart = 0L
        }
        shown = next
        shownCovers = c.covers
        screenScale = c.scaleX
        screenScaleY = c.scaleY
        originX = c.originX
        originY = c.originY
        if (redraw) redraw()
        return true
    }

    /**
     * The copy a window that can't wait needs, now (inside the frame about to draw it, as every copy once was): drawn,
     * blurred and shown at once. One already posted is dropped (this one is newer); one blurring lands after it and is
     * dropped then.
     */
    private fun copyNow(): Boolean = Perf.trace("page glass copy") {
        if (step == Step.DRAW_POSTED) {
            handler.removeCallbacks(drawStep)
            Choreographer.getInstance().removeFrameCallback(afterFrame)
            step = Step.IDLE
        }
        val c = drawCopy(fade = false, lag = false) ?: return@trace false
        c.picture = Perf.trace("page glass blur") { blur(c) }
        c.landed = true
        if (pixels.isEmpty()) {
            pixels = c.px
            work = c.work
        }
        // Inside the frame that draws the windows: nothing more to ask for.
        apply(c, redraw = false)
        true
    }

    private fun arm() {
        if (armed) return
        val observer = root.viewTreeObserver
        if (!observer.isAlive) return
        armed = true
        observer.addOnPreDrawListener(preDraw)
    }

    private fun disarm() {
        if (!armed) return
        armed = false
        val observer = root.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(preDraw)
    }

    /**
     * The part of the page the windows showing the backdrop show, in [root]'s px, into [need]: false when one of them
     * can't say (or none shows): the page is copied whole.
     */
    private fun partNeeded(): Boolean {
        val r = root as? ViewGroup ?: return false
        var any = false
        need.setEmpty()
        for (d in drawables.keys) {
            if (!d.wantsBackdrop()) continue
            val n = d.backdropNeed ?: return false
            if (!n(r, tmp) || tmp.isEmpty) return false
            if (any) need.union(tmp) else need.set(tmp)
            any = true
        }
        return any
    }

    /** Whether the picture shown holds all that every window showing it shows ([shownCovers]). */
    private fun coversAll(): Boolean {
        val c = shownCovers ?: return true
        val r = root as? ViewGroup ?: return false
        for (d in drawables.keys) {
            if (!d.wantsBackdrop()) continue
            val n = d.backdropNeed ?: return false
            if (!n(r, tmp) || !c.contains(tmp)) return false
        }
        return true
    }

    /** Whether a window showing the backdrop is shown (it may still be fading in). */
    private fun anyShown(): Boolean {
        for (d in drawables.keys) if (d.wantsBackdrop()) return true
        return false
    }

    /** Whether every window showing the backdrop may show its new copy a frame late (and there is one). */
    private fun allMayLag(): Boolean {
        var any = false
        for (d in drawables.keys) {
            if (!d.wantsBackdrop()) continue
            if (!d.backdropMayLag) return false
            any = true
        }
        return any
    }

    /** Whether one can be seen just now. */
    private fun anySeen(): Boolean {
        for (d in drawables.keys) if (d.wantsBackdrop() && d.isOnScreen()) return true
        return false
    }

    /** Whether [view] is a window showing the backdrop, or inside one. */
    private fun inWindow(view: View): Boolean {
        for (d in drawables.keys) {
            if (!d.wantsBackdrop()) continue
            val window = d.hostView() ?: continue
            var v: View? = view
            while (v != null) {
                if (v === window) return true
                v = v.parent as? View
            }
        }
        return false
    }

    private fun redraw() {
        for (d in drawables.keys) if (d.wantsBackdrop()) d.invalidateSelf()
    }

    /**
     * Draws the layers small (main thread): the part the windows show, or all of the page, into a picture that size,
     * and reads its pixels for the blur. Null when it couldn't.
     */
    private fun drawCopy(fade: Boolean, lag: Boolean): Copy? {
        val rw = root.width
        val rh = root.height
        if (rw <= 0 || rh <= 0 || failed) return null
        val w = GlassStyle.backdropSize(rw)
        val h = GlassStyle.backdropSize(rh)
        val sx = w / rw.toFloat()
        val sy = h / rh.toFloat()
        val radius = GlassStyle.blurRadius(density, 1f / sx)
        // Only the part the windows show, when they all say: that and the blur's reach round it are drawn.
        val part = partNeeded()
        var c0 = 0
        var c1 = w
        var r0 = 0
        var r1 = h
        if (part) {
            // Three box passes reach 3 radii of small px; one more for rounding.
            val outset = 3 * radius + 1
            val c = VisibleSpan.captureClip(need.left, need.right, sx, outset, w)
            val r = VisibleSpan.captureClip(need.top, need.bottom, sy, outset, h)
            c0 = c[0]; c1 = c[1]; r0 = r[0]; r1 = r[1]
        }
        val bw = c1 - c0
        val bh = r1 - r0
        if (bw <= 0 || bh <= 0) return null
        var target = scratch
        var canvas = scratchCanvas
        if (target == null || canvas == null || target.width != bw || target.height != bh) {
            // Another size (the rail's strip, or a whole copy): a new one, the pictures shown kept.
            target = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            canvas = Canvas(target)
            scratch = target
            scratchCanvas = canvas
        }
        target.eraseColor(Color.BLACK)
        val count = canvas.save()
        capturing = true
        try {
            // The picture's own edges clip the drawing to the part (what lies outside is left out, [SoftCull]).
            canvas.translate(-c0.toFloat(), -r0.toFloat())
            canvas.scale(sx, sy)
            Perf.trace("page glass draw") {
                for (layer in layers) {
                    if (layer.visibility != View.VISIBLE || layer.width <= 0 || layer.height <= 0) continue
                    val inner = canvas.save()
                    canvas.translate(offsetX(layer), offsetY(layer))
                    layer.draw(canvas)
                    canvas.restoreToCount(inner)
                }
            }
        } catch (e: RuntimeException) {
            // Something in the page can't be drawn into a picture (one kept on the graphics chip, say): the windows
            // keep their dark fill from here on, as they had before the first copy.
            failed = true
            shown = null
            shownCovers = null
            before = null
            return null
        } finally {
            capturing = false
            canvas.restoreToCount(count)
        }
        val n = bw * bh
        var px = pixels
        var wk = work
        if (px.size != n || wk.size != n) {
            // None free (a copy blurring has them), or another size.
            px = IntArray(n)
            wk = IntArray(n)
        }
        // Handed to the copy until its blur is done.
        pixels = IntArray(0)
        work = IntArray(0)
        target.getPixels(px, 0, bw, 0, 0, bw, bh)
        stale = false
        capturedAt = SystemClock.uptimeMillis()
        root.getLocationOnScreen(location)
        Perf.log { "page glass copy partial=${if (part) 1 else 0} cols=$bw/$w lag=${if (lag) 1 else 0}" }
        return Copy(
            gen = generation,
            serial = ++serial,
            px = px,
            work = wk,
            w = bw,
            h = bh,
            radius = radius,
            fade = fade,
            lag = lag,
            covers = if (part) Rect(need) else null,
            scaleX = 1f / sx,
            scaleY = 1f / sy,
            originX = location[0] + (c0 / sx).roundToInt(),
            originY = location[1] + (r0 / sy).roundToInt(),
        )
    }

    /**
     * [c]'s blur, any thread: its own pixels only, into a new small picture (some 80 KB whole, 27 KB for the rail's
     * strip). One a window has drawn is never written to again.
     */
    private fun blur(c: Copy): Bitmap {
        StillGlass.boxBlur3InPlace(c.px, c.work, c.w, c.h, c.radius)
        return Bitmap.createBitmap(c.px, c.w, c.h, Bitmap.Config.ARGB_8888)
    }

    /** Where [layer] is inside [root], px (it, or a parent on the way, may be moved by an animation). */
    private fun offsetX(layer: View): Float {
        var x = 0f
        var v: View? = layer
        while (v != null && v !== root) {
            x += v.left + v.translationX
            v = v.parent as? View
        }
        return x
    }

    private fun offsetY(layer: View): Float {
        var y = 0f
        var v: View? = layer
        while (v != null && v !== root) {
            y += v.top + v.translationY
            v = v.parent as? View
        }
        return y
    }

    companion object {
        /**
         * True while the page is being drawn into the backdrop's picture (main thread): a window over the page draws
         * nothing of itself then ([GlassDrawable]), and changes made by that drawing don't count as the page changing.
         */
        @JvmField var capturing = false

        /** About a frame, ms: how soon a refresh looks again while a copy is on its way. */
        private const val FRAME_MS = 17L
        /** A copy posted waits for this many layouts at most before it's drawn anyway. */
        private const val MAX_LAYOUT_WAITS = 3

        /**
         * The blurs of copies made after a frame: one thread, there only within half a minute of the last (Glass look
         * only; the Classic look never starts it). Just under the display's own threads, above the background's: not
         * in the background group, where Fire OS's busy audio could starve it, and below the screen's main and render
         * threads and every player and audio thread.
         */
        private val blurThread by lazy {
            ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
                Thread({
                    Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                    r.run()
                }, "FirePlayerPageGlass").apply { isDaemon = true }
            }
        }
    }
}

/**
 * A layer of the screen that lies under the glass windows (the wallpaper's, the pages'): it tells [onContentChanged]
 * whenever something in it is to be drawn again, which is how the windows' backdrop knows the page changed
 * ([PageGlass.contentChanged]). The call is one check while no window shows.
 */
class GlassLayer @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    /** Called with what is to be drawn again, when that's known. */
    var onContentChanged: ((target: View?) -> Unit)? = null

    /** Android 8 and later: every redrawing and every move, fade or resize of something inside comes through here. */
    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        onContentChanged?.invoke(target)
    }

    /** Before Android 8. */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun invalidateChildInParent(location: IntArray?, dirty: Rect?): ViewParent? {
        onContentChanged?.invoke(null)
        return super.invalidateChildInParent(location, dirty)
    }
}
