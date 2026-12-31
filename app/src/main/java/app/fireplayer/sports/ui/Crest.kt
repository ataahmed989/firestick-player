package app.fireplayer.sports.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import app.fireplayer.live.ui.LogoPlate
import app.fireplayer.sports.SportsText
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.ImageTarget

/** Where a crest is read from and what stands in for one (pure, unit-tested). */
object Crests {
    private const val HOST = "https://a.espncdn.com"
    /** One size for all the pages, px: read and kept once however large it's shown. */
    const val PX = 96
    /** What the keys of the pictures kept in memory say, for all of them to go at once ([ImageLoader.dropAll]). */
    const val KEY = "|crest"

    /**
     * [logo], one of the feed's pictures, at the size it's shown at and, where there is one, the version made for dark
     * grounds ([dark]). Any other address as it is.
     */
    fun address(logo: String, dark: Boolean = true): String {
        val path = logo.substringAfter("://").substringAfter('/', "").substringBefore('?')
        if (!logo.substringAfter("://").startsWith("a.espncdn.com/i/")) return logo
        val shown = if (dark && hasDark(logo)) path.replace("/500/", "/500-dark/") else path
        return "$HOST/combiner/i?img=/$shown&w=$PX&h=$PX"
    }

    /** Flags are the same on any ground. */
    fun hasDark(logo: String): Boolean = "/500/" in logo && "/countries/" !in logo

    /** Two letters for a team or player with no picture: "Real Madrid" RM, "Arsenal" AR. */
    fun initials(name: String): String {
        val words = SportsText.words(name)
        val out = if (words.size > 1) words.take(2).joinToString("") { it.take(1) } else words.firstOrNull().orEmpty().take(2)
        return out.uppercase()
    }
}

/**
 * A crest, a flag or a competition's sign in one of the pages' drawn views ([owner]): the feed's picture, its initials
 * until it has come or when there is none. A picture too dark for the pages comes on a light plate of its own, made
 * once as it's read. Main thread.
 */
class Crest(private val owner: View) : ImageTarget {

    private var logo: String? = null
    private var plain = false
    private var name = ""
    private var letters = ""
    private var bitmap: Bitmap? = null
    private val at = RectF()

    override var imageKey: String? = null
        set(v) {
            val had = field
            field = v
            // Let go without a picture: there's none at that address. The plain version may be there.
            if (had != null && v == null && bitmap == null && !plain && logo?.let(Crests::hasDark) == true) {
                plain = true
                ask()
            }
        }

    /** Shows [logo]'s picture, or [name]'s initials. The picture is asked for by [load]. */
    fun bind(logo: String?, name: String) {
        if (name != this.name) {
            this.name = name
            letters = Crests.initials(name)
            owner.invalidate()
        }
        if (logo == this.logo) return
        release()
        this.logo = logo
        owner.invalidate()
    }

    fun load() {
        if (bitmap != null || imageKey != null) return
        plain = false
        ask()
    }

    private fun ask() {
        val from = logo ?: return
        ImageLoader.load(
            Crests.address(from, dark = !plain), this, Crests.PX, Crests.PX, Bitmap.Config.ARGB_8888, ::readable, Crests.KEY, fit = ImageLoader.Fit.INSIDE,
        )
    }

    fun release() {
        // Not a picture that couldn't be had: nothing takes its place.
        val was = logo
        logo = null
        ImageLoader.release(this)
        bitmap = null
        logo = was
    }

    override fun setImage(bitmap: Bitmap?, fromMemory: Boolean) {
        this.bitmap = bitmap
        owner.invalidate()
    }

    /** Draws it in the middle of the square of [size] px at [left], [top], with [paints]. */
    fun draw(canvas: Canvas, left: Float, top: Float, size: Float, paints: SportsPaints) {
        val b = bitmap
        if (b == null) {
            at.set(left, top, left + size, top + size)
            canvas.drawRoundRect(at, size / 2f, size / 2f, paints.disc)
            val p = paints.letters
            p.textSize = size * LETTERS
            canvas.drawText(letters, at.centerX(), at.centerY() - (p.ascent() + p.descent()) / 2f, p)
            return
        }
        val s = size / maxOf(b.width, b.height)
        val w = b.width * s
        val h = b.height * s
        at.set(left + (size - w) / 2f, top + (size - h) / 2f, left + (size + w) / 2f, top + (size + h) / 2f)
        canvas.drawBitmap(b, null, at, paints.picture)
    }

    private companion object {
        const val LETTERS = 0.42f
        /** A dark picture's plate reaches the square's corners by this share of its side. */
        const val ROUND = 0.24f
        const val INSET = 0.12f

        /** [b] as the pages can show it: small copies of it stay smooth, and one of dark ink has a light plate. Image threads. */
        fun readable(b: Bitmap): Bitmap {
            val n = b.width * b.height
            val px = IntArray(n)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            var out = b
            if (LogoPlate.light(px, n)) {
                val side = maxOf(b.width, b.height)
                out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                p.color = LogoPlate.LIGHT
                c.drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), side * ROUND, side * ROUND, p)
                p.alpha = 255
                val s = side * (1f - 2 * INSET) / side
                val w = b.width * s
                val h = b.height * s
                c.drawBitmap(b, null, RectF((side - w) / 2f, (side - h) / 2f, (side + w) / 2f, (side + h) / 2f), p)
            }
            out.setHasMipMap(true)
            return out
        }
    }
}
