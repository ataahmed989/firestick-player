package app.fireplayer.vod.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import app.fireplayer.ui.Glass
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.ImageTarget
import app.fireplayer.ui.Perf

/**
 * A title's backdrop, as Films & Shows' headers show it: the title's background picture decoded small (half the size
 * it's shown at), its left and bottom fading to clear baked in once on the image thread ([ArtSpec.bake]), so whatever
 * is under it shows through and nothing is blurred or masked per frame. A new title's picture crossfades in over the
 * old one ([ArtSpec.fadeMs]): one view redrawn, nothing laid out.
 *
 * Three uses, one part: the page banner's picture ([ArtSpec.BANNER]: sharp and whole, decoded at the size it's shown,
 * crossfading in 650 ms, Glass Home's hero fade; where its box is narrower than the card its left edge is covered
 * ([leftFade]) so it has no edge, and the banner's dark shading is drawn over it separately, by [VodHeader]); Home's,
 * Movies' and TV Shows' full-bleed hero ([ArtSpec.HERO]: the title page's size and its own fade, across the page from
 * the screen's top ([frame], [moveFrame]), round the live picture's place on Home ([setHole])); and the title page's
 * full-screen backdrop ([ArtSpec.TITLE]: decoded at 960 x 540 px, drawn over the whole screen ([frame]) and shown first
 * from a copy already in memory or a small one ([hold], [preview]) that the real one crossfades over in 140 ms).
 */
@SuppressLint("ViewConstructor")
class HeaderArt(context: Context, private val spec: ArtSpec = ArtSpec.HEADER) : View(context), ImageTarget {

    /**
     * How a backdrop is decoded and shown: [decodeW] x [decodeH] px (0: the view's size, or half of it with [half]),
     * the fade baked into it, the memory key's suffix for that bake, where the crop sits ([cropY]) and the crossfade's
     * length. With [keep] false a picture leaves the decoded pictures' memory once another has faded in over it (a
     * banner's, 2 MB each: the rotation decodes the next one ahead anyway). [opaque]: nothing is baked clear in its
     * pictures, so the one before stays whole under the next while that fades in (the banner never dims between two).
     */
    class ArtSpec(
        val decodeW: Int,
        val decodeH: Int,
        val bake: (Bitmap) -> Bitmap,
        val keySuffix: String,
        val cropY: Float,
        val fadeMs: Long,
        val half: Boolean = true,
        val keep: Boolean = true,
        val opaque: Boolean = false,
    ) {
        /**
         * Decodes [url]'s picture as this spec with its own size (the title page's backdrop) would show it, ahead and
         * kept only while nothing plays ([ImageLoader.warm] spare): its memory key, or null when nothing was asked (no
         * size of its own, no address, or in memory already). [ready] is told once it's decoded. Main thread.
         */
        fun warmSpare(url: String?, ready: ((key: String, bitmap: Bitmap) -> Unit)? = null): String? {
            if (url.isNullOrEmpty() || decodeW <= 0 || decodeH <= 0) return null
            val asked = ImageLoader.warm(url, decodeW, decodeH, Bitmap.Config.ARGB_8888, bake, keySuffix, cropY, spare = true, ready = ready)
            return if (asked) ImageLoader.keyOf(url, decodeW, decodeH, keySuffix) else null
        }

        companion object {
            /** A page banner's picture: sharp (decoded at the size it's shown) and whole. */
            val BANNER = ArtSpec(
                0, 0, { it }, "|banner", VodSizes.ART_CROP_Y, VodSizes.HERO_FADE_MS, half = false, keep = false, opaque = true,
            )

            /**
             * Home's, Movies' and TV Shows' full-bleed hero ([VodSizes.heroH]): the title page's decode size, its own
             * lighter fade (seen dimly behind the words, whole past them), let go once the next has faded in.
             */
            val HERO = ArtSpec(
                VodSizes.TITLE_ART_W, VodSizes.TITLE_ART_H,
                fade(VodSizes.HERO_FADE_LEFT_FROM, VodSizes.HERO_FADE_LEFT_TO, VodSizes.HERO_FADE_BOTTOM_FROM, VodSizes.HERO_FADE_BOTTOM_TO),
                "|hero", VodSizes.ART_CROP_Y, VodSizes.HERO_FADE_MS, keep = false,
            )

            /** Step 1's page headers: clear at the left edge to solid over 45% (eased), solid to clear over the bottom 35%. */
            val HEADER = ArtSpec(
                0, 0,
                fade(0f, VodSizes.HEADER_FADE_LEFT_TO, VodSizes.HEADER_FADE_BOTTOM_FROM, 1f),
                "|fade", VodSizes.ART_CROP_Y, VodSizes.HERO_FADE_MS,
            )

            /** The title page's backdrop (design-brief.md §6.4): half the screen's pixels, the title page's fade. */
            val TITLE = ArtSpec(
                VodSizes.TITLE_ART_W, VodSizes.TITLE_ART_H,
                fade(VodSizes.TITLE_FADE_LEFT_FROM, VodSizes.TITLE_FADE_LEFT_TO, VodSizes.TITLE_FADE_BOTTOM_FROM, VodSizes.TITLE_FADE_BOTTOM_TO),
                "|title", VodSizes.ART_CROP_Y, VodSizes.TITLE_ART_FADE_MS,
            )

            /** The title page's small copy, shown until its backdrop comes: the same fade. */
            val TITLE_PREVIEW = ArtSpec(
                VodSizes.TITLE_PREVIEW_W, VodSizes.TITLE_PREVIEW_H, TITLE.bake, "|title", VodSizes.ART_CROP_Y, 0L,
            )

            /**
             * The fade baked into a backdrop (image thread): clear at [leftFrom] of its width to solid at [leftTo]
             * (eased: [VodSizes.FADE_ALPHAS] at [VodSizes.FADE_STOPS]), and solid at [bottomFrom] of its height to clear
             * at [bottomTo].
             */
            fun fade(leftFrom: Float, leftTo: Float, bottomFrom: Float, bottomTo: Float): (Bitmap) -> Bitmap = { src ->
                val out = if (src.isMutable && src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
                val w = out.width.toFloat()
                val h = out.height.toFloat()
                val c = Canvas(out)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
                p.shader = LinearGradient(
                    w * leftFrom, 0f, w * leftTo, 0f,
                    IntArray(VodSizes.FADE_ALPHAS.size) { VodSizes.FADE_ALPHAS[it] shl 24 },
                    VodSizes.FADE_STOPS,
                    Shader.TileMode.CLAMP,
                )
                c.drawRect(0f, 0f, w, h, p)
                p.shader = LinearGradient(0f, h * bottomFrom, 0f, h * bottomTo, 0xFF000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, p)
                out
            }
        }
    }

    override var imageKey: String? = null

    /**
     * The borderless banner's edges: the shares of the picture's width eased to clear at its left and right, and of
     * its height at its bottom ([setClearFades]), so it melts into the page with nothing behind it. A mask over the
     * picture as it is, drawn in the same pass (no copy, no offscreen layer, the same decode size).
     */
    private var clearLeft = 0f
    private var clearRight = 0f
    private var clearBottom = 0f
    private var edgeAcross: Shader? = null
    private var edgeDown: Shader? = null
    /** The pictures' shaders with the mask, for the picture shown and the one it fades in over (made once each). */
    private var maskedFor: BitmapShader? = null
    private var masked: Shader? = null
    private var maskedFor2: BitmapShader? = null
    private var masked2: Shader? = null

    fun setClearFades(left: Float, right: Float, bottom: Float) {
        if (clearLeft == left && clearRight == right && clearBottom == bottom) return
        clearLeft = left
        clearRight = right
        clearBottom = bottom
        makeEdges()
        invalidate()
    }

    private fun makeEdges() {
        maskedFor = null; masked = null; maskedFor2 = null; masked2 = null
        val f = frame ?: box
        if (f.width() <= 0f || f.height() <= 0f) {
            edgeAcross = null
            edgeDown = null
            return
        }
        edgeAcross = ArtEdges.across(clearLeft, clearRight)?.let { (alphas, stops) ->
            LinearGradient(f.left, 0f, f.right, 0f, IntArray(alphas.size) { alphas[it] shl 24 }, stops, Shader.TileMode.CLAMP)
        }
        edgeDown = ArtEdges.down(clearBottom)?.let { (alphas, stops) ->
            LinearGradient(0f, f.top, 0f, f.bottom, IntArray(alphas.size) { alphas[it] shl 24 }, stops, Shader.TileMode.CLAMP)
        }
    }

    /** [s] with the clear edges, if there are any: kept for the two pictures that can show at once. */
    private fun withEdges(s: BitmapShader): Shader {
        val across = edgeAcross
        val down = edgeDown
        if (across == null && down == null) return s
        if (maskedFor === s) return masked ?: s
        if (maskedFor2 === s) return masked2 ?: s
        var c: Shader = s
        if (across != null) c = ComposeShader(c, across, PorterDuff.Mode.DST_IN)
        if (down != null) c = ComposeShader(c, down, PorterDuff.Mode.DST_IN)
        maskedFor2 = maskedFor
        masked2 = masked
        maskedFor = s
        masked = c
        return c
    }

    /** The card's corner radius, so the picture follows the card's rounded right edge. */
    var radius = 0f
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    /**
     * Where the picture is drawn, in this view's coordinates; null: the view itself. The title page draws its
     * backdrop over the whole screen, so the part under the rail's strip lies left of the view.
     */
    var frame: RectF? = null
        set(v) {
            field = v
            makeEdges()
            invalidate()
        }

    /**
     * Where nothing is drawn: the live picture's place (a SurfaceView behind the window, [app.fireplayer.shell.WallpaperView.setHole]),
     * in this view's coordinates, its corners [holeRadius] round, only below [holeCut] (y). Empty: none.
     */
    private val hole = RectF()
    private var holeRadius = 0f
    private var holeCut = 0f
    /** The hole's corners: a thick rounded outline of the picture whose inner edge is the hole's, as the wallpaper's. */
    private val ring = RectF()
    private var ringRadius = 0f
    private var ringWidth = 0f
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE }

    /**
     * The live picture's place, as the wallpaper's hole ([rect] null: none): called every frame while it moves, so it
     * makes nothing, and the same hole again draws nothing again.
     */
    fun setHole(rect: RectF?, radius: Float, cutAbove: Float) {
        val same = radius == holeRadius && cutAbove == holeCut && (if (rect == null || rect.isEmpty) hole.isEmpty else rect == hole)
        if (same) return
        if (rect == null) hole.setEmpty() else hole.set(rect)
        holeRadius = radius
        holeCut = cutAbove
        val k = if (hole.isEmpty) 0f else minOf(radius, hole.width() / 2, hole.height() / 2)
        ringWidth = if (k > 0f) maxOf(k, 2f) else 0f
        if (ringWidth > 0f) {
            val half = ringWidth / 2
            ring.set(hole.left - half, hole.top - half, hole.right + half, hole.bottom + half)
            ringRadius = k + half
        }
        invalidate()
    }

    /** [frame] moved to [left], [top], [right], [bottom] (px), nothing made for it: a motion's frames (the hero's). */
    fun moveFrame(left: Float, top: Float, right: Float, bottom: Float) {
        val f = frame
        if (f == null) {
            frame = RectF(left, top, right, bottom)
            return
        }
        if (f.left == left && f.top == top && f.right == right && f.bottom == bottom) return
        f.set(left, top, right, bottom)
        makeEdges()
        invalidate()
    }

    /**
     * The share of the picture's width, from its left edge, over which it's covered by the card's own dark colour
     * (solid at the edge, easing to nothing): a banner's picture box that starts inside its card has no edge there.
     * Drawn over the picture, which stays whole; 0 for none.
     */
    var leftFade = 0f
        set(v) {
            if (field == v) return
            field = v
            makeCover()
            invalidate()
        }
    private val coverPaint = Paint()
    /** The colour the cover was made in ([Glass.windowSolid]): made again, once, when that changes (Settings › Look). */
    private var coverColor = 0

    private var shown: Bitmap? = null
    private var shownShader: BitmapShader? = null
    /** The picture shown is a stand-in of another shape (drawn to cover, not stretched). */
    private var shownCover = false
    private var before: Bitmap? = null
    private var beforeShader: BitmapShader? = null
    private var beforeCover = false
    /** The memory keys of the picture shown and the one it's fading in over. */
    private var shownKey: String? = null
    private var beforeKey: String? = null
    private var fade = 1f
    private var fader: ValueAnimator? = null
    private val box = RectF()
    private val m = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var wantedUrl: String? = null

    /** The small copy's own target: what it brings shows only until the real picture is there. */
    private val previewTarget = object : ImageTarget {
        override var imageKey: String? = null
        override fun setImage(bitmap: Bitmap?, fromMemory: Boolean) {
            if (bitmap != null && shown == null) hold(bitmap, cover = false)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The decode size: the spec's, or the shown size (half of it for a spec that says so). */
    private val decodeW: Int get() = if (spec.decodeW > 0) spec.decodeW else (if (spec.half) width / 2 else width).coerceAtLeast(1)
    private val decodeH: Int get() = if (spec.decodeH > 0) spec.decodeH else (if (spec.half) height / 2 else height).coerceAtLeast(1)

    /** The picture asked for last ([show]), shown or on its way. */
    val wanted: String? get() = wantedUrl

    /** The memory key [url]'s picture has here (to find it decoded already, or drop it). */
    fun keyFor(url: String): String = ImageLoader.keyOf(url, decodeW, decodeH, spec.keySuffix)

    /** Shows [url]'s picture (crossfading from what shows now), or nothing for null. */
    fun show(url: String?) {
        wantedUrl = url
        if (width <= 0 || height <= 0) return
        if (url == null) {
            ImageLoader.release(this)
            return
        }
        ImageLoader.load(url, this, decodeW, decodeH, Bitmap.Config.ARGB_8888, spec.bake, spec.keySuffix, spec.cropY)
    }

    /** Decodes [url]'s picture ahead (the next title), so its switch never waits. */
    fun warm(url: String?) {
        if (width <= 0 || height <= 0) return
        ImageLoader.warm(url, decodeW, decodeH, Bitmap.Config.ARGB_8888, spec.bake, spec.keySuffix, spec.cropY)
    }

    /**
     * Shows [bitmap] at once, until the real picture comes and crossfades over it: a smaller copy already in memory.
     * [cover]: it has another shape (a page header's crop), so it fills the frame, cut to fit, rather than stretched.
     */
    fun hold(bitmap: Bitmap, cover: Boolean) {
        if (shown != null) return
        shown = bitmap
        shownShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shownCover = cover
        fade = 1f
        invalidate()
    }

    /** A small copy of the picture ([ArtSpec.titlePreview]) from disk only, shown until the real one comes. */
    fun preview(url: String?, preview: ArtSpec) {
        if (url == null || shown != null) return
        ImageLoader.load(
            url, previewTarget, preview.decodeW, preview.decodeH, Bitmap.Config.ARGB_8888, preview.bake,
            preview.keySuffix, preview.cropY, diskOnly = true,
        )
    }

    /** Lets both pictures go (the page is hidden); with [cancel] (a title page leaving) their queued downloads go too. */
    fun release(cancel: Boolean = false) {
        fader?.cancel()
        if (cancel) {
            ImageLoader.cancel(this)
            ImageLoader.cancel(previewTarget)
        } else {
            ImageLoader.release(this)
            ImageLoader.release(previewTarget)
        }
        shown = null; shownShader = null
        before = null; beforeShader = null
        shownKey = null; beforeKey = null
        invalidate()
    }

    private fun makeCover() {
        coverColor = Glass.windowSolid
        val w = (frame ?: box).width() * leftFade
        if (w <= 0f) {
            coverPaint.shader = null
            return
        }
        val rgb = coverColor and 0x00FFFFFF
        val n = VodSizes.FADE_ALPHAS.size
        val left = (frame ?: box).left
        // The baked fades' easing, the other way round: solid at the edge, clear at the end.
        coverPaint.shader = LinearGradient(
            left, 0f, left + w, 0f,
            IntArray(n) { ((0xFF - VodSizes.FADE_ALPHAS[it]) shl 24) or rgb }, VodSizes.FADE_STOPS, Shader.TileMode.CLAMP,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        box.set(0f, 0f, w.toFloat(), h.toFloat())
        makeCover()
        makeEdges()
        if (w > 0 && h > 0 && wantedUrl != null && (imageKey == null || (spec.decodeW <= 0 && oldw > 0 && (w != oldw || h != oldh)))) show(wantedUrl)
    }

    override fun setImage(bitmap: Bitmap?, fromMemory: Boolean) = Perf.trace("backdrop set") { setImageNow(bitmap, fromMemory) }

    private fun setImageNow(bitmap: Bitmap?, fromMemory: Boolean) {
        // Cleared while the next one is fetched: the old picture stays until the new one crossfades over it.
        if (bitmap == null) {
            if (imageKey == null) {
                fader?.cancel()
                shown = null; shownShader = null
                before = null; beforeShader = null
                shownKey = null; beforeKey = null
                invalidate()
            }
            return
        }
        if (bitmap === shown) return
        if (spec === ArtSpec.TITLE) Perf.mark(Perf.TITLE_PAGE, if (fromMemory) "backdrop (in memory)" else "backdrop")
        // The small copy has done its part.
        ImageLoader.release(previewTarget)
        fader?.cancel()
        // A fade cut short: the picture it was fading from is replaced already.
        forget(beforeKey)
        before = shown
        beforeShader = shownShader
        beforeCover = shownCover
        beforeKey = shownKey
        shown = bitmap
        shownKey = imageKey
        shownShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shownCover = false
        if (before == null) {
            beforeKey = null
            fade = 1f
            invalidate()
            return
        }
        fade = 0f
        fader = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = spec.fadeMs
            addUpdateListener {
                fade = it.animatedValue as Float
                if (fade >= 1f) {
                    before = null
                    beforeShader = null
                    forget(beforeKey)
                    beforeKey = null
                }
                invalidate()
            }
            start()
        }
    }

    /** A picture replaced leaves the decoded pictures' memory ([ArtSpec.keep] false), unless it's the one shown again. */
    private fun forget(key: String?) {
        if (spec.keep || key == null || key == shownKey || key == imageKey) return
        ImageLoader.drop(key)
    }

    override fun onDraw(canvas: Canvas) {
        val b = before
        // Opaque pictures: the one before stays whole under the next (an exact crossfade); others go over the last part
        // of it ([VodSizes.artBeforeAlpha]), so the page never shows through much between the two.
        // (Not drawn with the bench build's "nobannerold" flag, to measure what it costs.)
        if (b != null && fade < 1f && !Perf.noBannerOld) {
            draw(canvas, b, beforeShader, if (spec.opaque) 1f else VodSizes.artBeforeAlpha(fade), beforeCover)
        }
        shown?.let { draw(canvas, it, shownShader, fade, shownCover) }
        // With or without a picture: the card's dark side (the banner's backing) always eases out the same way.
        if (leftFade > 0f && coverColor != Glass.windowSolid) makeCover()
        if (leftFade > 0f && coverPaint.shader != null) {
            val f = frame ?: box
            canvas.drawRect(f.left, f.top, f.left + f.width() * leftFade, f.bottom, coverPaint)
        }
    }

    private fun draw(canvas: Canvas, bmp: Bitmap, shader: BitmapShader?, alpha: Float, cover: Boolean) {
        shader ?: return
        val f = frame ?: box
        val sx = f.width() / bmp.width.toFloat()
        val sy = f.height() / bmp.height.toFloat()
        if (cover) {
            // Cut to fill the frame, its crop placed as the real picture's is.
            val s = maxOf(sx, sy)
            m.setScale(s, s)
            m.postTranslate(f.left + (f.width() - bmp.width * s) / 2f, f.top + (f.height() - bmp.height * s) * spec.cropY)
        } else {
            m.setScale(sx, sy)
            m.postTranslate(f.left, f.top)
        }
        shader.setLocalMatrix(m)
        paint.shader = withEdges(shader)
        paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        if (hole.isEmpty) canvas.drawRoundRect(f, radius, radius, paint) else drawRound(canvas, f)
    }

    /**
     * The picture round the live picture's place ([setHole]), in four plain strips (above, below, left and right of
     * it) and its rounded corners, as the wallpaper is drawn round it: square frames only (the hero's).
     */
    private fun drawRound(canvas: Canvas, f: RectF) {
        val l = maxOf(f.left, 0f)
        val t = maxOf(f.top, 0f)
        val r = minOf(f.right, width.toFloat())
        val b = minOf(f.bottom, height.toFloat())
        if (r <= l || b <= t) return
        val hl = hole.left.coerceIn(l, r)
        val hr = hole.right.coerceIn(hl, r)
        val ht = maxOf(hole.top, holeCut).coerceIn(t, b)
        val hb = hole.bottom.coerceIn(ht, b)
        if (ht > t) canvas.drawRect(l, t, r, ht, paint)
        if (b > hb) canvas.drawRect(l, hb, r, b, paint)
        if (hl > l && hb > ht) canvas.drawRect(l, ht, hl, hb, paint)
        if (r > hr && hb > ht) canvas.drawRect(hr, ht, r, hb, paint)
        if (ringWidth <= 0f || hr <= hl || hb <= ht) return
        // Only inside the hole's box (the strips are drawn already): its corners, square where it's cut.
        ringPaint.shader = paint.shader
        ringPaint.alpha = paint.alpha
        ringPaint.strokeWidth = ringWidth
        canvas.save()
        canvas.clipRect(hl, ht, hr, hb)
        canvas.drawRoundRect(ring, ringRadius, ringRadius, ringPaint)
        canvas.restore()
    }
}
