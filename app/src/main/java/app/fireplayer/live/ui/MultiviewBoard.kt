package app.fireplayer.live.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import app.fireplayer.R
import app.fireplayer.player.GraphicsTrim
import app.fireplayer.shell.Tokens
import app.fireplayer.ui.BusyOverlay
import app.fireplayer.ui.BusySigns
import app.fireplayer.ui.Glass
import app.fireplayer.ui.GlassLoad
import app.fireplayer.vod.ui.VodSizes

/**
 * Multiview's pictures on the screen: a black board under the pages (the controls, the small window, the channel
 * picker and notices draw over it), each picture its own [SurfaceView] with no channel name on it, only the
 * buffering symbol ([BusyOverlay], when [BusySigns] says) and a plain message when it can't play; with three, the
 * half-size Add button beside the bottom picture says "Add a channel". Every picture's corners are round
 * ([LiveWidths.MV_RADIUS], the Add button's too): the board's black is drawn over them, anti-aliased, as the
 * wallpaper's rounded hole does round the guide's miniature (a shape made once per size, no clip per frame). The
 * selected picture (or the Add button) has the app's white focus ring outside it, round with them.
 *
 * Laid out once per change of layout, never per frame: a picture moving to its new place goes there by translation
 * and scale only (its surface follows its view's transforms from Android 7 on), and is laid out there once at the end,
 * untransformed, as the one live picture does (HomeActivity's move). A new picture shows only once the others have
 * moved out of its way. Nothing here takes focus; Multiview hands it the keys' results.
 */
@SuppressLint("ViewConstructor")
class MultiviewBoard(context: Context, private val t: Tokens) : FrameLayout(context) {

    /**
     * One picture. Made the first time it's needed and reused: at most four in use, plus any released ones still held
     * until their players have been let go of ([hold], usually a message later).
     */
    inner class Picture : FrameLayout(context) {
        /** The picture's own area: everything in it is cut at its edges (the ring is drawn outside, by [Picture]). */
        private val content = FrameLayout(context)
        val surface = SurfaceView(context)
        private val message = t.label(context, LiveWidths.MV_MESSAGE_SP, t.semibold).apply {
            maxLines = 3
            gravity = Gravity.CENTER
            setPadding(t.dp(LiveWidths.MV_MESSAGE_PAD_X), 0, t.dp(LiveWidths.MV_MESSAGE_PAD_X), 0)
            setShadowLayer(t.dpf(LiveWidths.MV_MESSAGE_SHADOW), 0f, 0f, LiveWidths.MV_MESSAGE_SHADOW_COLOR)
            visibility = GONE
        }
        private val busy = BusyOverlay(context, t)
        private val signs = BusySigns()
        private val signsCheck = Runnable { signsDue?.invoke() }
        /** Asks the picture's player again when its signs are next due (set by [showWaiting]'s caller). */
        private var signsDue: (() -> Unit)? = null

        /** Where it's laid out (px, the board's coordinates); empty until first placed. */
        internal val laid = RectF()
        /** Where a move started and where it ends. */
        internal val from = RectF()
        internal val to = RectF()
        internal var moving = false
        /** Showing a channel (else free for the next picture added). */
        internal var inUse = false
        /** Removed, but kept from the next picture added until its player has been let go of ([hold], [give]). */
        internal var held = false
        /** The video's shape (0: not known yet): the surface fits it inside the picture, black bars round it. */
        private var aspect = 0f
        /**
         * The four corners outside the picture's rounded shape, in the board's black: from Android 10, the picture's
         * square [box] less its rounded one ([square] and [round] corners), drawn exactly; before that a shape
         * ([corners], made again only for a new size).
         */
        private val box = RectF()
        private val square = FloatArray(8)
        private val round = FloatArray(8) { radius }
        private val corners = Path().apply { fillType = Path.FillType.EVEN_ODD }

        var ringed = false
            set(v) {
                if (field == v) return
                field = v
                invalidate()
            }

        init {
            setWillNotDraw(false)
            isFocusable = false
            content.addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
            content.addView(message, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            content.addView(busy, busy.params())
            addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }

        /** A plain message in place of the picture (null: none). */
        fun setMessage(text: String?) {
            if (text == null) {
                if (message.visibility != GONE) message.visibility = GONE
                return
            }
            if (message.text.toString() != text) message.text = text
            message.visibility = VISIBLE
        }

        /**
         * The buffering symbol as the picture's player says ([waiting], [reconnecting], [refused], the line under it);
         * [again] is called when the signs are next due to change by themselves.
         */
        fun showWaiting(waiting: Boolean, reconnecting: Boolean, refused: Boolean, text: String, again: () -> Unit) {
            signsDue = again
            val next = signs.update(waiting, reconnecting, SystemClock.uptimeMillis(), refused)
            removeCallbacks(signsCheck)
            if (next != BusySigns.NONE) postDelayed(signsCheck, next)
            busy.show(signs.spinner, if (signs.text) text else null)
        }

        /** The video's size is known (or changed): the surface takes its shape inside the picture. */
        fun setVideoShape(width: Int, height: Int, pixelRatio: Float) {
            val a = if (width > 0 && height > 0) width * pixelRatio / height else 0f
            if (a == aspect) return
            aspect = a
            fit()
        }

        /** The surface inside the picture: the video's shape, as large as fits, in the middle; the whole picture before that's known. */
        internal fun fit() {
            val w = laid.width()
            val h = laid.height()
            val lp = surface.layoutParams as LayoutParams
            var sw = LayoutParams.MATCH_PARENT
            var sh = LayoutParams.MATCH_PARENT
            if (aspect > 0f && w > 0f && h > 0f) {
                if (w / h > aspect) { sh = h.toInt(); sw = (h * aspect).toInt() } else { sw = w.toInt(); sh = (w / aspect).toInt() }
            }
            if (lp.width != sw || lp.height != sh) {
                lp.width = sw
                lp.height = sh
                surface.layoutParams = lp
            }
            busy.place(w / 2f, h / 2f, 0f)
        }

        /** Nothing left over from the last channel: no message, shape or buffering symbol. */
        fun clear() {
            removeCallbacks(signsCheck)
            signsDue = null
            signs.update(false, false, 0L)
            busy.show(false, null)
            setMessage(null)
            aspect = 0f
            ringed = false
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            box.set(0f, 0f, w.toFloat(), h.toFloat())
            corners.reset()
            if (w <= 0 || h <= 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
            corners.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
            corners.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, Path.Direction.CW)
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            // Round corners: the board's black over the picture's (and its surface's) square ones.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                canvas.drawDoubleRoundRect(box, square, box, round, cornerPaint)
            } else {
                canvas.drawPath(corners, cornerPaint)
            }
            // The ring's inside edge follows them.
            if (ringed) ring(canvas, width.toFloat(), height.toFloat(), radius)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(signsCheck)
        }
    }

    /**
     * The Add button beside the bottom picture: + and "Add a channel" on the guide cells' glass, whose corners are the
     * pictures' ([LiveWidths.MV_RADIUS]; a panel's are rounder, and cutting can't make them less round).
     */
    private inner class AddCell : LinearLayout(context) {
        var ringed = false
            set(v) {
                if (field == v) return
                field = v
                invalidate()
            }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setWillNotDraw(false)
            isFocusable = false
            val icon = ImageView(context).apply {
                setImageResource(R.drawable.ic_add)
                imageTintList = android.content.res.ColorStateList.valueOf(t.text)
            }
            addView(icon, LayoutParams(t.dp(LiveWidths.MV_ADD_ICON), t.dp(LiveWidths.MV_ADD_ICON)))
            addView(t.label(context, LiveWidths.MV_ADD_SP, t.semibold).apply { text = ADD_TEXT }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = t.dp(LiveWidths.MV_ADD_GAP)
            })
            applyLook()
        }

        /** The classic look's own background has the pictures' corners too (the rows' are rounder). */
        fun applyLook() = Glass.background(this, Glass.Kind.CELL_BAR, classic = R.drawable.bg_mv_add)

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (ringed) ring(canvas, width.toFloat(), height.toFloat(), radius)
        }
    }

    /** The pictures' corners and the Add button's, and the black drawn over the pictures' (the board's own). */
    private val radius = t.dpf(LiveWidths.MV_RADIUS)
    private val pictures = ArrayList<Picture>()
    private val addCell = AddCell()
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = VodSizes.RING_COLOR }
    private val ringPx = t.dpf(VodSizes.RING)
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val ringRect = RectF()
    private var mover: ValueAnimator? = null
    /** The pictures of the move under way (read every frame by index: nothing made per frame). */
    private val movingNow = ArrayList<Picture>()
    /** New pictures waiting, unseen, for that move to end (3 to 4 would otherwise show the new one under a moving one). */
    private val appearing = ArrayList<Picture>()
    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)

    init {
        setBackgroundColor(Color.BLACK)
        // The selected picture's ring is drawn just outside it.
        clipChildren = false
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        visibility = GONE
        addView(addCell, LayoutParams(1, 1, Gravity.TOP or Gravity.START))
        addCell.visibility = GONE
    }

    /** The app's white focus ring hugging the outside of a [w] x [h] area whose corners are [radius] (the cards' ring). */
    private fun ring(canvas: Canvas, w: Float, h: Float, radius: Float) {
        ringPaint.strokeWidth = ringPx
        val half = ringPx / 2f
        ringRect.set(-half, -half, w + half, h + half)
        canvas.drawRoundRect(ringRect, radius + half, radius + half, ringPaint)
    }

    /** A picture to show a channel on: one made before and free (never a held one), or a new one. */
    fun take(): Picture {
        val free = pictures.firstOrNull { it.visibility == GONE && !it.inUse }
        val p = free ?: Picture().also {
            pictures += it
            addView(it, indexOfChild(addCell), LayoutParams(1, 1, Gravity.TOP or Gravity.START))
        }
        p.inUse = true
        p.clear()
        p.laid.setEmpty()
        p.visibility = INVISIBLE
        return p
    }

    /**
     * [p]'s picture is removed but its player not yet let go of: it stays taken (never handed to a new picture), out of
     * any move or appearance, and hidden, unless its surface must stay until then ([hide] false: the player's thread
     * may be blocked, so the surface isn't touched). [give] frees it.
     */
    fun hold(p: Picture, hide: Boolean) {
        p.held = true
        p.moving = false
        p.clear()
        resetTransform(p)
        if (hide) p.visibility = GONE
        movingNow.remove(p)
        appearing.remove(p)
    }

    /** A held picture still shows: the board stays up until it's given back. */
    val holdsVisible: Boolean get() = pictures.any { it.held && it.visibility == VISIBLE }

    /** [p] is free again (its picture removed, its player let go of): hidden, its surface let go of by Android. */
    fun give(p: Picture) {
        appearing.remove(p)
        p.held = false
        p.inUse = false
        p.moving = false
        p.clear()
        p.visibility = GONE
        resetTransform(p)
    }

    /** The ring on picture [index] of [order], or on the "Add" cell when [index] is past them. */
    fun select(order: List<Picture>, index: Int) {
        for ((i, p) in order.withIndex()) p.ringed = i == index
        addCell.ringed = index >= order.size && addCell.visibility == VISIBLE
    }

    /**
     * The pictures in [order] go to [layout] (dp), the Add button too when it has one. [animate]: pictures already on
     * screen move there (translation and scale), new ones appear in place once they've finished.
     */
    fun place(order: List<Picture>, layout: MultiviewLayout.Layout, animate: Boolean) {
        removeCallbacks(trimStale)
        val d = t.density
        val running = mover
        mover = null
        running?.cancel()
        // Pictures still waiting from a move cut short are new here too: they wait for this move, or show now.
        appearing.clear()
        var anyMoving = false
        val canMove = animate && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
        for ((i, p) in order.withIndex()) {
            val b = layout.tiles.getOrNull(i) ?: continue
            p.to.set(b.left * d, b.top * d, b.right * d, b.bottom * d)
            // Where it shows now (mid-move too): laid out there, moved by its transform.
            p.from.set(p.laid.left + p.translationX, p.laid.top + p.translationY,
                p.laid.left + p.translationX + p.laid.width() * p.scaleX, p.laid.top + p.translationY + p.laid.height() * p.scaleY)
            p.moving = canMove && !p.laid.isEmpty && p.visibility == VISIBLE && !near(p.from, p.to)
            if (p.moving) anyMoving = true
        }
        for (i in 0 until minOf(order.size, layout.tiles.size)) {
            val p = order[i]
            if (p.moving) continue
            // A new picture stays unseen until the others have moved out of its way.
            if (anyMoving && (p.laid.isEmpty || p.visibility != VISIBLE)) appearing += p else settle(p)
        }
        val add = layout.add
        if (add == null) {
            addCell.visibility = GONE
            addCell.ringed = false
        } else {
            val lp = addCell.layoutParams as LayoutParams
            lp.leftMargin = Math.round(add.left * d)
            lp.topMargin = Math.round(add.top * d)
            lp.width = Math.round(add.width * d)
            lp.height = Math.round(add.height * d)
            addCell.layoutParams = lp
            if (addCell.visibility != VISIBLE) {
                addCell.visibility = VISIBLE
                // It fades in once the pictures have made room (alpha only).
                addCell.alpha = 0f
                addCell.animate().alpha(1f).setStartDelay(if (anyMoving) LiveWidths.MV_MOVE_MS / 2 else 0L)
                    .setDuration(Tokens.FADE_MS).start()
            }
        }
        movingNow.clear()
        if (!anyMoving) return
        for (p in order) {
            if (!p.moving) continue
            p.pivotX = 0f
            p.pivotY = 0f
            movingNow += p
        }
        val move = ValueAnimator.ofFloat(0f, 1f)
        move.duration = LiveWidths.MV_MOVE_MS
        move.interpolator = ease
        move.addUpdateListener(moveFrame)
        move.addListener(moveEnd)
        mover = move
        moveFrames(0f)
        move.start()
    }

    private val moveFrame = ValueAnimator.AnimatorUpdateListener { moveFrames(it.animatedFraction) }
    private val moveEnd = object : AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: Animator) {
            // Cancelled for another move: that one carries on from where this one stood.
            if (mover !== animation) return
            mover = null
            for (i in 0 until movingNow.size) settle(movingNow[i])
            movingNow.clear()
            settleAppearing()
            trimSoon()
        }
    }

    /** Has Android let go of the graphics memory the last layout no longer uses. */
    private val trimStale = Runnable { GraphicsTrim.trim() }

    /**
     * On a TV short of memory, after a move: the graphics the old layout drew with go now (10 s apart at least), or,
     * where Android only lets go of what went unused for [GraphicsTrim.STALE_MS], once that long has passed (the next
     * layout puts it off again).
     */
    fun trimSoon() {
        if (!GlassLoad.smallRam(context)) return
        removeCallbacks(trimStale)
        if (GraphicsTrim.staleOnly) postDelayed(trimStale, GraphicsTrim.STALE_MS + 1_000L) else GraphicsTrim.trim(10_000L)
    }

    /** The new pictures that waited for the move show, in their places. */
    private fun settleAppearing() {
        for (i in 0 until appearing.size) settle(appearing[i])
        appearing.clear()
    }

    private fun moveFrames(f: Float) {
        for (i in 0 until movingNow.size) {
            val p = movingNow[i]
            if (p.moving) frame(p, f)
        }
    }

    private fun near(a: RectF, b: RectF): Boolean =
        Math.abs(a.left - b.left) < 0.5f && Math.abs(a.top - b.top) < 0.5f && Math.abs(a.width() - b.width()) < 0.5f && Math.abs(a.height() - b.height()) < 0.5f

    /** One frame of [p]'s move, [f] of the way: its transform from where it's laid out. Nothing made, nothing laid out. */
    private fun frame(p: Picture, f: Float) {
        val l = p.from.left + (p.to.left - p.from.left) * f
        val tp = p.from.top + (p.to.top - p.from.top) * f
        val w = p.from.width() + (p.to.width() - p.from.width()) * f
        val h = p.from.height() + (p.to.height() - p.from.height()) * f
        p.translationX = l - p.laid.left
        p.translationY = tp - p.laid.top
        p.scaleX = if (p.laid.width() > 0f) w / p.laid.width() else 1f
        p.scaleY = if (p.laid.height() > 0f) h / p.laid.height() else 1f
    }

    /** [p] laid out where its move ends, untransformed: its one resize. */
    private fun settle(p: Picture) {
        p.moving = false
        resetTransform(p)
        val lp = p.layoutParams as LayoutParams
        val l = Math.round(p.to.left)
        val tp = Math.round(p.to.top)
        val w = Math.round(p.to.width())
        val h = Math.round(p.to.height())
        if (lp.leftMargin != l || lp.topMargin != tp || lp.width != w || lp.height != h) {
            lp.leftMargin = l
            lp.topMargin = tp
            lp.width = w
            lp.height = h
            p.layoutParams = lp
        }
        p.laid.set(l.toFloat(), tp.toFloat(), (l + w).toFloat(), (tp + h).toFloat())
        p.fit()
        if (p.visibility != VISIBLE) p.visibility = VISIBLE
    }

    private fun resetTransform(p: Picture) {
        p.translationX = 0f
        p.translationY = 0f
        p.scaleX = 1f
        p.scaleY = 1f
    }

    /** Where picture [p] is (px, the board's coordinates; the end of a move under way). */
    fun rectOf(p: Picture, out: RectF) = out.set(p.to)

    /** Any move under way ends where it was heading (the board is hiding). */
    fun finishMotion() {
        val running = mover
        mover = null
        running?.cancel()
        for (p in movingNow) if (p.moving) settle(p)
        movingNow.clear()
        settleAppearing()
    }

    fun applyLook() = addCell.applyLook()

    companion object {
        const val ADD_TEXT = "Add a channel"
    }
}
