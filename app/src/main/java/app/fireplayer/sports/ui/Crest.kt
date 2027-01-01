package app.fireplayer.sports.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import app.fireplayer.sports.Entry
import app.fireplayer.sports.Game
import app.fireplayer.sports.League
import app.fireplayer.sports.Side
import app.fireplayer.sports.SportsText
import app.fireplayer.sports.logos.LogoKey

/** Whose logo a crest is and the letters that stand in for one (pure, unit-tested). */
object Crests {
    /** One size for all the cards, px: read and kept once however large it's shown. */
    const val PX = 112
    /** The banner's two. */
    const val BIG_PX = 208

    /** [s]'s, playing in [league]; null when it isn't known yet who it will be. A player has none. */
    fun of(league: League, s: Side): LogoKey? = if (s.known && !league.tennis) LogoKey.of(league, s.id) else null

    /** A team's or a competition's; null for a player. */
    fun of(e: Entry): LogoKey? = when {
        e.team == null -> LogoKey(e.league)
        e.league.tennis -> null
        else -> LogoKey.of(e.league, e.team.id)
    }

    /** As a scoreboard writes [name], if the feed says how ([abbr]: "LAC"), else its [initials]. */
    fun letters(abbr: String, name: String): String = abbr.takeIf { it.length in 1..MOST_LETTERS } ?: initials(name)

    /** Two letters for a name: "Real Madrid" RM, "Arsenal" AR. */
    fun initials(name: String): String {
        val words = SportsText.words(name)
        val out = if (words.size > 1) words.take(2).joinToString("") { it.take(1) } else words.firstOrNull().orEmpty().take(2)
        return out.uppercase()
    }

    /** How large [n] letters are in a disc, as a share of its side. */
    fun letterSize(n: Int): Float = when {
        n <= 2 -> 0.42f
        n == 3 -> 0.34f
        else -> 0.28f
    }

    private const val MOST_LETTERS = 4
}

/**
 * A team's or a competition's logo in one of the pages' drawn views ([owner]): the one the viewer sent to this TV
 * ([LogoPictures]), else its letters on a disc. A logo too dark for the pages has a light plate under it; on its
 * side's own colour ([bind]) none does: it stands out from that. Read no larger than [px]. Main thread.
 */
class Crest(internal val owner: View, internal val px: Int = Crests.PX) {

    internal var whose: LogoKey? = null
        private set
    /** The picture it shows, or asked for. */
    internal var name: String? = null
    internal var picture: LogoPicture? = null
        private set
    private var asked = false
    private var known = false
    private var letters = ""
    /** It stands on its side's own colour. */
    internal var colored = false
        private set
    private val at = RectF()

    /** Its logo has come. */
    val here: Boolean get() = picture != null

    /** Its logo may still come. Its place is empty until then: letters would only flash there. */
    val waits: Boolean get() = whose != null && !known

    /** One side of [g]; [colored]: on that side's own colour. */
    fun show(g: Game, s: Side, colored: Boolean) = bind(Crests.of(g.league, s), Crests.letters(s.abbr, s.short), colored)

    /** A team, a player or a competition. */
    fun show(e: Entry) = bind(Crests.of(e), Crests.letters(e.team?.abbr.orEmpty(), e.name))

    /** Shows [whose] logo, or [letters]. The logo is asked for by [load]. [colored]: on its side's colour. */
    fun bind(whose: LogoKey?, letters: String, colored: Boolean = false) {
        val moved = colored != this.colored
        if (letters != this.letters || moved) {
            this.letters = letters
            this.colored = colored
            owner.invalidate()
        }
        if (whose == this.whose) {
            // Off its colour it may need a plate.
            if (moved && asked) LogoPictures.show(this)
            return
        }
        release()
        this.whose = whose
        owner.invalidate()
    }

    fun load() {
        if (asked || whose == null) return
        asked = true
        LogoPictures.show(this)
    }

    fun release() {
        if (!asked) return
        asked = false
        LogoPictures.leave(this)
        name = null
        picture = null
        known = false
    }

    /** What it shows from here on. [known]: that's its logo, or there's none for it. */
    internal fun set(picture: LogoPicture?, known: Boolean) {
        if (picture === this.picture && known == this.known) return
        this.picture = picture
        this.known = known
        owner.invalidate()
    }

    /** Draws it in the middle of the square of [size] px at [left], [top], with [paints]. */
    fun draw(canvas: Canvas, left: Float, top: Float, size: Float, paints: SportsPaints) {
        if (waits) return
        at.set(left, top, left + size, top + size)
        val p = picture
        if (p == null) {
            canvas.drawRoundRect(at, size / 2f, size / 2f, paints.disc)
            val ink = paints.letters
            ink.textSize = size * Crests.letterSize(letters.length)
            canvas.drawText(letters, at.centerX(), at.centerY() - (ink.ascent() + ink.descent()) / 2f, ink)
            return
        }
        val plate = p.light == true && !colored
        if (plate) canvas.drawRoundRect(at, size * ROUND, size * ROUND, paints.plate)
        val s = (if (plate) size * (1f - 2 * INSET) else size) / maxOf(p.bitmap.width, p.bitmap.height)
        val w = p.bitmap.width * s
        val h = p.bitmap.height * s
        at.set(left + (size - w) / 2f, top + (size - h) / 2f, left + (size + w) / 2f, top + (size + h) / 2f)
        canvas.drawBitmap(p.bitmap, null, at, paints.picture)
    }

    private companion object {
        /** A dark logo's plate reaches the square's corners by this share of its side, and the logo stays this far inside it. */
        const val ROUND = 0.24f
        const val INSET = 0.12f
    }
}

/**
 * A crest before a name in the settings windows' lists: on a dark tile of its own, for the row under it turns white as
 * it's selected. Read while it's on screen.
 */
@SuppressLint("ViewConstructor")
class CrestView(context: Context, of: Entry, private val paints: SportsPaints) : View(context) {
    private val crest = Crest(this).apply { show(of) }
    private val at = RectF()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        crest.load()
    }

    override fun onDetachedFromWindow() {
        crest.release()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val side = width.toFloat()
        at.set(0f, 0f, side, side)
        canvas.drawRoundRect(at, side * ROUND, side * ROUND, paints.listTile)
        crest.draw(canvas, side * INSET, side * INSET, side * (1f - 2 * INSET), paints)
    }

    private companion object {
        const val ROUND = 0.25f
        const val INSET = 0.1f
    }
}
