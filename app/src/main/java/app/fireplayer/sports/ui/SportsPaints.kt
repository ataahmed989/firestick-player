package app.fireplayer.sports.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import app.fireplayer.live.ui.PlateDrawer
import app.fireplayer.shell.TextStyle
import app.fireplayer.shell.TextStyle.Ink
import app.fireplayer.shell.TextStyle.Weight
import app.fireplayer.shell.Tokens
import app.fireplayer.sports.Side
import app.fireplayer.ui.Glass
import app.fireplayer.vod.ui.VodSizes

/** The Sports pages' own sizes (dp) and text styles; the rest are the film pages' ([VodSizes]). */
object SportsSizes {
    /** The scoreboard at the top of the page, over the rows as My List's banner is. */
    const val HERO_H = VodSizes.MY_LIST_HEADER_H
    /** The rows start this far under the scoreboard, or under the picture in the corner. */
    const val ROWS_GAP = VodSizes.HEADER_GAP
    /** A team's, player's or competition's page: its crest, its name and Follow, no taller than those. */
    const val HERO_SMALL_H = 104f
    fun heroH(small: Boolean): Float = if (small) HERO_SMALL_H else HERO_H
    fun rowsTop(pip: Boolean, small: Boolean): Float = VodSizes.VIEWPORT_TOP + (if (pip) VodSizes.HEADER_H else heroH(small)) + ROWS_GAP

    /** The page's top line: its tabs and the settings' button, on the clock's line. */
    const val TAB_H = 28f
    const val TAB_TOP = 9f
    const val TAB_PAD = 14f
    const val TAB_SPACE = 8f
    const val TAB_FIRST = 18f
    const val TAB_ICON = 15f

    const val GAP = VodSizes.GAP
    /** A chosen card grows by this much: these are cards of words, wider than a poster. */
    const val GROW = 0.08f
    const val PAD = 14f

    const val GAME_W = 244f
    const val GAME_H = 104f
    const val CREST = 22f
    const val TILE_W = 112f
    const val TILE_H = 112f
    const val TILE_CREST = 48f
    const val CHANNEL_W = 264f
    const val CHANNEL_H = 84f
    /** With why it's there and where it is, on a game's page. */
    const val CHANNEL_TALL_H = GAME_H
    const val PLATE_W = 58f
    const val PLATE_H = 34f
    const val ACT_W = 150f
    /** One set's column on a tennis card: its games, and a tiebreak's points. */
    const val SET_W = 18f

    const val HERO_CREST = 34f
    const val HERO_TILE = 84f
    /** The scoreboard's words end here at the latest without the picture in the corner. */
    const val HERO_W = 560f
    const val HERO_ART = 168f

    /** The dot of a game that's on. */
    const val LIVE_RED = 0xFFFF4D4F.toInt()
    /** The ball beside whoever serves. */
    const val BALL = 0xFFD9F05B.toInt()
    const val DOT = 7f

    val NAME = TextStyle(15f, Weight.SEMIBOLD)
    val SCORE = TextStyle(16f, Weight.BOLD)
    val STATE = TextStyle(12f, Weight.SEMIBOLD, Ink.OWN, 0xFFC3CFDC.toInt())
    val LIVE = TextStyle(12f, Weight.BOLD)
    val TAG = TextStyle(11.5f, Weight.REGULAR, Ink.MUTED)
    val TILE = TextStyle(13f, Weight.SEMIBOLD)
    val TIEBREAK = TextStyle(9f, Weight.SEMIBOLD)
    val HERO_NAME = TextStyle(24f, Weight.BOLD)
    /** A team's or channel's name too long for that beside the live picture. */
    val HERO_LONG = TextStyle(18f, Weight.BOLD)
    val HERO_SCORE = TextStyle(26f, Weight.BOLD)
    val HERO_STATE = TextStyle(15f, Weight.SEMIBOLD)
    val TAB = TextStyle(13f, Weight.SEMIBOLD)
}

/** The paints the pages' cards and scoreboard share: one set for a page, however many cards it has. Main thread. */
class SportsPaints(val t: Tokens, private val scaledDensity: Float) {

    fun text(style: TextStyle) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = t.faceOf(style.weight)
        color = t.colorOf(style)
        textSize = style.sp * scaledDensity
    }

    val name = text(SportsSizes.NAME)
    val score = text(SportsSizes.SCORE).apply { textAlign = Paint.Align.RIGHT }
    val state = text(SportsSizes.STATE)
    val live = text(SportsSizes.LIVE)
    val tag = text(SportsSizes.TAG)
    val tile = text(SportsSizes.TILE)
    private val set = text(SportsSizes.SCORE).apply { textAlign = Paint.Align.CENTER }
    private val tiebreak = text(SportsSizes.TIEBREAK)
    /** Why a channel is there: its colour is the accent, set as it's drawn. */
    val reason = text(SportsSizes.LIVE)
    val letters = text(SportsSizes.TILE).apply { textAlign = Paint.Align.CENTER; color = 0xFFC3CFDC.toInt() }
    val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF }
    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SportsSizes.LIVE_RED }
    private val ball = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SportsSizes.BALL }
    val plates = PlateDrawer(t.density)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = t.dpf(VodSizes.FLAT_RIM) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = VodSizes.RING_COLOR }
    private val radius = t.dpf(VodSizes.CARD_RADIUS)
    private val box = RectF()

    /** What's drawn next of a side: quieter when it [lost]. */
    fun strength(lost: Boolean) {
        val a = if (lost) LOST else 255
        name.alpha = a
        score.alpha = a
    }

    /**
     * A tennis player's sets, [each] px wide, ending at [right] on the line [y]: the games won in each, brighter in
     * those they won, a tiebreak's points small beside them; before them the ball while they're known to serve.
     */
    fun sets(canvas: Canvas, side: Side, right: Float, y: Float, each: Float, live: Boolean, size: Float = SportsSizes.SCORE.sp) {
        val k = size / SportsSizes.SCORE.sp
        set.textSize = score.textSize * k
        tiebreak.textSize = set.textSize * TIEBREAK
        val base = y - (set.ascent() + set.descent()) / 2f
        var x = right - each * side.sets.size
        if (side.serving && live) canvas.drawCircle(x - t.dpf(BALL_GAP) * k, y, t.dpf(BALL_R) * k, ball)
        for (s in side.sets) {
            // The set being played is as bright as one won.
            set.alpha = if (s.won || (live && s === side.sets.last())) 255 else LOST
            val games = number(s.games)
            canvas.drawText(games, x + each / 2f, base, set)
            s.tiebreak?.let {
                tiebreak.alpha = set.alpha
                canvas.drawText(number(it), x + each / 2f + set.measureText(games) / 2f, base + set.ascent() * TIEBREAK_UP, tiebreak)
            }
            x += each
        }
    }

    /** A card's flat surface, [w] x [h] px, and as it's chosen ([focus]) the pages' white ring just outside it, drawn at [scale]. */
    fun card(canvas: Canvas, w: Float, h: Float, focus: Float, scale: Float) {
        fill.color = if (Glass.on) t.groupFillGlass else t.rowFill
        box.set(0f, 0f, w, h)
        canvas.drawRoundRect(box, radius, radius, fill)
        if (Glass.on && focus < 1f) {
            val half = rim.strokeWidth / 2f
            box.inset(half, half)
            rim.color = t.groupRimGlass
            canvas.drawRoundRect(box, radius, radius, rim)
        }
        if (focus <= 0f) return
        val stroke = t.dpf(VodSizes.RING) / scale
        ring.strokeWidth = stroke
        ring.alpha = (255 * focus).toInt()
        box.set(-stroke / 2f, -stroke / 2f, w + stroke / 2f, h + stroke / 2f)
        canvas.drawRoundRect(box, radius + stroke / 2f, radius + stroke / 2f, ring)
    }

    companion object {
        /** How strong the side that lost, and a set lost, is drawn. */
        const val LOST = 0x99
        private const val TIEBREAK = 0.56f
        private const val TIEBREAK_UP = 0.42f
        private const val BALL_R = 3f
        private const val BALL_GAP = 5f

        /** Written out once: nothing is made while drawing. */
        private val NUMBERS = Array(40) { it.toString() }
        private fun number(n: Int): String = NUMBERS.getOrNull(n) ?: n.toString()
    }
}
