package app.fireplayer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.core.content.res.ResourcesCompat
import app.fireplayer.R
import app.fireplayer.profiles.Profile
import app.fireplayer.profiles.ProfileData
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.vod.ui.VodSizes
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * A profile's round picture: its own picture or its colour, with its initials on top (unless hidden), as the cast's
 * portraits are drawn round in Details. Everything is drawn with paints made once; nothing moves by itself.
 *
 * [ringRoom] (px) is kept clear round the circle for the white ring ([ring]) that marks focus in the picker and the
 * chosen colour in Edit profile. [asAdd] draws the "Add profile" circle instead: a dashed outline and a "+".
 */
class ProfileCircle(context: Context, private val ringRoom: Float = 0f, private val asAdd: Boolean = false) : View(context) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val photo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (asAdd) ADD_INK else Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = ResourcesCompat.getFont(context, R.font.figtree_700)
    }
    private val dash: Paint? = if (asAdd) Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ADD_LINE
    } else null
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = VodSizes.RING_COLOR
    }
    private val ringPx = VodSizes.RING * resources.displayMetrics.density
    private val shaderMatrix = Matrix()

    private var bitmap: Bitmap? = null
    private var initials = if (asAdd) "+" else ""

    /** How much of the white ring shows (0 none, 1 all). */
    var ring = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        // The name beside or under it says whose it is.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (asAdd) fill.color = ADD_FILL
    }

    /** [p]'s colour and initials, and [picture] (null: none, or not decoded yet). Drawn again only when something changed. */
    fun set(p: Profile, picture: Bitmap?) = set(ProfileRules.colorValue(p.color), if (p.initials) ProfileRules.initialsOf(p.name) else "", picture)

    fun set(color: Int, initials: String, picture: Bitmap?) {
        if (asAdd || (color == fill.color && initials == this.initials && picture === bitmap)) return
        fill.color = color
        this.initials = initials
        if (picture !== bitmap) {
            bitmap = picture
            photo.shader = picture?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            placePicture()
        }
        invalidate()
    }

    private fun diameter(): Float = min(width, height) - 2 * ringRoom

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val d = diameter()
        letters.textSize = d * if (asAdd) ADD_TEXT else TEXT
        dash?.let {
            it.strokeWidth = d * DASH_WIDTH
            it.pathEffect = DashPathEffect(floatArrayOf(d * DASH_ON, d * DASH_OFF), 0f)
        }
        placePicture()
    }

    /** The picture scaled to cover the circle, its middle in the middle. */
    private fun placePicture() {
        val b = bitmap ?: return
        val d = diameter()
        if (d <= 0f) return
        val scale = d / min(b.width, b.height).toFloat()
        shaderMatrix.setScale(scale, scale)
        shaderMatrix.postTranslate((width - b.width * scale) / 2f, (height - b.height * scale) / 2f)
        photo.shader?.setLocalMatrix(shaderMatrix)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = diameter() / 2f
        if (r <= 0f) return
        canvas.drawCircle(cx, cy, r, if (bitmap != null && !asAdd) photo else fill)
        dash?.let { canvas.drawCircle(cx, cy, r - it.strokeWidth / 2f, it) }
        if (initials.isNotEmpty()) {
            if (bitmap != null) letters.setShadowLayer(r * 0.08f, 0f, r * 0.03f, SHADOW) else letters.clearShadowLayer()
            canvas.drawText(initials, cx, cy - (letters.ascent() + letters.descent()) / 2f, letters)
        }
        if (ring > 0f && ringRoom > 0f) {
            // As thick on screen whatever the circle's growth: the view's scale applies to what it draws.
            val scale = if (scaleX > 0f) scaleX else 1f
            val stroke = ringPx / scale
            ringPaint.strokeWidth = stroke
            ringPaint.alpha = (255 * ring.coerceIn(0f, 1f)).toInt()
            canvas.drawCircle(cx, cy, r + stroke / 2f, ringPaint)
        }
    }

    companion object {
        /** The initials' size, of the circle's width ("AL" on a 96 dp circle: about 35 dp). */
        private const val TEXT = 0.36f
        private const val ADD_TEXT = 0.42f
        private const val DASH_WIDTH = 0.018f
        private const val DASH_ON = 0.05f
        private const val DASH_OFF = 0.035f
        private const val ADD_FILL = 0x14FFFFFF
        private const val ADD_LINE = 0x8CFFFFFF.toInt()
        private const val ADD_INK = 0xCCFFFFFF.toInt()
        private const val SHADOW = 0x66000000

        private val main = Handler(Looper.getMainLooper())

        /** One thread, made the first time a picture is shown, and only then (a profile with no picture needs none). */
        private val decoder: ExecutorService by lazy {
            Executors.newSingleThreadExecutor { r ->
                Thread({
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    r.run()
                }, "FirePlayerProfiles").apply { isDaemon = true }
            }
        }

        /**
         * [p]'s picture, decoded off the main thread at 1/[sample] of its size (the saved 320 px square: 4 for the rail's
         * small circle), then [done] on the main thread. Null when it has none or its file is gone (a restore brings the
         * settings back but never the pictures): its colour and initials show then.
         */
        fun load(context: Context, p: Profile, sample: Int, done: (Bitmap?) -> Unit) {
            if (p.pic == 0L) return done(null)
            val file = ProfileData.picture(context.applicationContext, p.id)
            decoder.execute {
                val bmp = runCatching {
                    if (file.exists()) BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) else null
                }.getOrNull()
                main.post { done(bmp) }
            }
        }
    }
}
