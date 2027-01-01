package app.fireplayer.sports.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import app.fireplayer.live.ui.LogoPlate
import app.fireplayer.live.ui.PlateDrawer
import app.fireplayer.shell.TextStyle
import app.fireplayer.shell.TextStyle.Ink
import app.fireplayer.shell.TextStyle.Weight
import app.fireplayer.shell.Tokens
import app.fireplayer.sports.Game
import app.fireplayer.sports.Side
import app.fireplayer.sports.TeamColors
import app.fireplayer.ui.Glass
import app.fireplayer.ui.InfoPods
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
    /** How much higher the rows begin on a team's page than on a tab. */
    fun rowsUp(pip: Boolean): Float = rowsTop(pip, small = false) - rowsTop(pip, small = true)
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

    const val TILE_W = 112f
    const val TILE_H = 112f
    const val TILE_CREST = 48f
    const val CHANNEL_W = 264f
    const val CHANNEL_H = 84f
    /** With why it's there and where it is, on a game's page. */
    const val CHANNEL_TALL_H = 104f
    const val PLATE_W = 58f
    const val PLATE_H = 34f
    const val ACT_W = 150f
    const val HERO_CREST = 34f
    const val HERO_TILE = 84f
    /** The scoreboard's words end here at the latest without the picture in the corner. */
    const val HERO_W = 560f
    const val HERO_ART = 168f
    /** Where the banner has a game's two crests at its right, from its own left edge: their middles, and their size. */
    const val PAIR_ONE = 526f
    const val PAIR_TWO = 776f
    const val PAIR_Y = 68f
    const val PAIR_CREST = 104f
    /** Its words end before them. */
    const val PAIR_ROOM = 458f

    /** The ball beside whoever serves. */
    const val BALL = 0xFFD9F05B.toInt()

    val NAME = TextStyle(15f, Weight.SEMIBOLD)
    val REASON = TextStyle(12f, Weight.BOLD)
    val TAG = TextStyle(11.5f, Weight.REGULAR, Ink.MUTED)
    val TILE = TextStyle(13f, Weight.SEMIBOLD)
    val HERO_NAME = TextStyle(24f, Weight.BOLD)
    /** A team's or channel's name too long for that beside the live picture. */
    val HERO_LONG = TextStyle(18f, Weight.BOLD)
    val HERO_SCORE = TextStyle(26f, Weight.BOLD)
    val HERO_STATE = TextStyle(15f, Weight.SEMIBOLD)
    /** On the teams' colours: lighter than the pages' facts on dark. */
    val HERO_FACTS = TextStyle(VodSizes.HEADER_FACTS_SP, Weight.REGULAR, Ink.OWN, 0xFFDCE3EB.toInt())
    val HERO_LIVE = TextStyle(12f, Weight.BOLD)
    val PAIR_NAME = TextStyle(15f, Weight.SEMIBOLD)
    val PAIR_SCORE = TextStyle(32f, Weight.BOLD)
    val PAIR_BETWEEN = TextStyle(22f, Weight.BOLD)
    val TAB = TextStyle(13f, Weight.SEMIBOLD)
}

/**
 * A game's card, in one of two sizes: the film pages' wide card's ([LARGE], the Sports pages'), or Home's ([SMALL], in
 * its rows and in search). Where things are on it is said for the large one ([SportsPaints.at]); the words' sizes are
 * its own, for the small one's would be too small to read.
 */
class GameCard private constructor(
    val w: Float, val h: Float,
    name: Float, score: Float, start: Float, between: Float, state: Float, tag: Float, live: Float,
    line: Float, sets: Float, setsSmall: Float,
) {
    val name = TextStyle(name, Weight.SEMIBOLD)
    val score = TextStyle(score, Weight.BOLD)
    /** When one to come starts, where the scores will be. */
    val start = TextStyle(start, Weight.BOLD)
    val between = TextStyle(between, Weight.SEMIBOLD, Ink.OWN, 0xD8FFFFFF.toInt())
    val state = TextStyle(state, Weight.SEMIBOLD)
    val tag = TextStyle(tag, Weight.REGULAR, Ink.OWN, 0xD2FFFFFF.toInt())
    val live = TextStyle(live, Weight.BOLD)
    /** A tennis match's: the players' names, and their sets, smaller when there are more than three. */
    val line = TextStyle(line, Weight.SEMIBOLD)
    val sets = TextStyle(sets, Weight.BOLD)
    val setsSmall = TextStyle(setsSmall, Weight.BOLD)

    companion object {
        val LARGE = GameCard(
            VodSizes.BROWSE_WIDE_W, VodSizes.BROWSE_WIDE_H,
            name = 14f, score = 26f, start = 16.5f, between = 16f, state = 12f, tag = 11.5f, live = 10.5f,
            line = 16f, sets = 18f, setsSmall = 16f,
        )
        val SMALL = GameCard(
            VodSizes.WIDE_W, VodSizes.WIDE_H,
            name = 12f, score = 20f, start = 12.5f, between = 13f, state = 10.5f, tag = 10f, live = 9.5f,
            line = 13f, sets = 14.5f, setsSmall = 12f,
        )
    }
}

/** The paints the pages' cards and scoreboard share: one set for a page, however many cards it has. Main thread. */
class SportsPaints(val t: Tokens, private val scaledDensity: Float, val game: GameCard = GameCard.LARGE) {

    fun text(style: TextStyle) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = t.faceOf(style.weight)
        color = t.colorOf(style)
        textSize = px(style)
    }

    /** [style]'s own size, px: the paints are shared, and a name or a score may have been written smaller with one. */
    fun px(style: TextStyle): Float = style.sp * scaledDensity

    val name = text(SportsSizes.NAME)
    val tag = text(SportsSizes.TAG)
    val tile = text(SportsSizes.TILE)
    /** On a game's card. */
    val side = text(game.name).apply { textAlign = Paint.Align.CENTER }
    val line = text(game.line)
    val score = text(game.score).apply { textAlign = Paint.Align.CENTER }
    val start = text(game.start).apply { textAlign = Paint.Align.CENTER }
    val between = text(game.between).apply { textAlign = Paint.Align.CENTER }
    val state = text(game.state)
    val about = text(game.tag)
    val live = text(game.live)
    private val set = text(game.sets).apply { textAlign = Paint.Align.CENTER }
    private val tiebreak = text(game.sets).apply { typeface = t.semibold }
    /** Why a channel is there: its colour is the accent, set as it's drawn. */
    val reason = text(SportsSizes.REASON)
    val letters = text(SportsSizes.TILE).apply { textAlign = Paint.Align.CENTER; color = 0xFFC3CFDC.toInt() }
    val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF }
    /** Under a logo in a settings window's list. */
    val listTile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C2229.toInt() }
    /** Under a logo of dark ink. */
    val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LogoPlate.LIGHT }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = InfoPods.LIVE_RED }
    private val ball = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SportsSizes.BALL }
    val plates = PlateDrawer(t.density)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = t.dpf(VodSizes.FLAT_RIM) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = VodSizes.RING_COLOR }
    private val radius = t.dpf(VodSizes.CARD_RADIUS)
    private val box = RectF()

    // ---- A game's card --------------------------------------------------------------------------------------------------

    private val k = game.w / GameCard.LARGE.w

    /** [dp] of the large card, px on this one. */
    fun at(dp: Float): Float = t.dpf(dp * k)

    /**
     * The ground of two teams' game: a colour each, parted by a dark line that leans through the card's middle, and a
     * darker fold of each colour along it. All of it one gradient square to the line, in eight steps: a TV draws no more
     * than that without a picture made for it.
     */
    fun ground(c: TeamColors.Pair): Shader {
        val w = t.dpf(game.w)
        val h = t.dpf(game.h)
        // From side to side, square to the line.
        val x = w / 2f / (1f + SLANT * SLANT)
        val y = x * SLANT
        // Across the card, of its width: half an edge (so it's smooth), to where the fold ends, and the line.
        val edge = 0.8f / w
        val fold = at(FOLD_W) / w
        val line = at(LINE_W) / w
        return LinearGradient(
            w / 2f - x, h / 2f - y, w / 2f + x, h / 2f + y,
            intArrayOf(
                lit(c.first, SIDE), lit(c.first, BY_FOLD), lit(c.first, FOLD), lit(c.first, BY_LINE), INK,
                lit(c.second, BY_LINE), lit(c.second, FOLD), lit(c.second, BY_FOLD), lit(c.second, SIDE),
            ),
            floatArrayOf(0f, 0.5f - fold - edge, 0.5f - fold + edge, 0.5f - line, 0.5f, 0.5f + line, 0.5f + fold - edge, 0.5f + fold + edge, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun lit(c: Int, by: Float): Int {
        fun of(v: Int) = (v * by).toInt().coerceAtMost(255)
        return Color.rgb(of(Color.red(c)), of(Color.green(c)), of(Color.blue(c)))
    }

    private fun ink(alpha: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; this.alpha = alpha }

    /** What a game's words stand on over its colours: the tab at the top, the plate in the middle, the strip at the foot. */
    val tabInk = ink(0xDB)
    val plateInk = ink(0xBD)
    private val stripInk = ink(0x80)
    /** One half of a tennis court, in the colour it's given as it's drawn; the net; the set being played. */
    val court = Paint(Paint.ANTI_ALIAS_FLAG)
    val net = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() }
    val playing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1CFFFFFF }

    /** The strip at the foot of a card of [w] x [h] px, from [top] down: its corners are the card's. */
    fun strip(canvas: Canvas, top: Float, w: Float, h: Float) {
        box.set(0f, 0f, w, h)
        canvas.save()
        canvas.clipRect(0f, top, w, h)
        canvas.drawRoundRect(box, radius, radius, stripInk)
        canvas.restore()
    }

    /** Behind a crest: one in its ground's own colour stands out from it. */
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, at(GLOW), intArrayOf(0x33FFFFFF, 0x12FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    /** [crest] about [x], [y], on its light. */
    fun crest(canvas: Canvas, crest: Crest, x: Float, y: Float, size: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.drawCircle(0f, 0f, at(GLOW), glow)
        canvas.restore()
        crest.draw(canvas, x - size / 2f, y - size / 2f, size, this)
    }

    /** "LIVE" on red from [x], its middle at [y], [h] high with [pad] beside the word: where it ends. */
    fun live(canvas: Canvas, x: Float, y: Float, h: Float, pad: Float, words: TextPaint = live): Float {
        val w = liveW(pad, words)
        box.set(x, y - h / 2f, x + w, y + h / 2f)
        canvas.drawRoundRect(box, h * PILL_ROUND, h * PILL_ROUND, pill)
        canvas.drawText(SportsCard.LIVE, x + pad, y - (words.ascent() + words.descent()) / 2f, words)
        return x + w
    }

    fun liveW(pad: Float, words: TextPaint = live): Float = words.measureText(SportsCard.LIVE) + 2 * pad

    /**
     * A tennis player's sets in columns [each] px wide from [x] on, on the line [y]: the games won in each, [sp] large,
     * brighter in those they won; with [points], beside those of one lost in a tiebreak its points, small, as a score is
     * written.
     */
    fun sets(canvas: Canvas, side: Side, x: Float, y: Float, each: Float, live: Boolean, sp: Float, points: Boolean = true) {
        set.textSize = sp * scaledDensity
        tiebreak.textSize = set.textSize * TIEBREAK
        val base = y - (set.ascent() + set.descent()) / 2f
        var middle = x + each / 2f
        for (s in side.sets) {
            // The set being played is as bright as one won.
            set.alpha = if (s.won || (live && s === side.sets.last())) 255 else LOST
            val games = number(s.games)
            canvas.drawText(games, middle, base, set)
            if (points && !s.won) s.tiebreak?.let {
                tiebreak.alpha = set.alpha
                canvas.drawText(number(it), middle + set.measureText(games) / 2f + t.density * TIEBREAK_GAP, base + set.ascent() * TIEBREAK_UP, tiebreak)
            }
            middle += each
        }
    }

    /** The ball by whoever serves, about [x], [y], for words [sp] large. */
    fun ball(canvas: Canvas, x: Float, y: Float, sp: Float) = canvas.drawCircle(x, y, t.dpf(BALL_R * sp / GameCard.LARGE.line.sp), ball)

    /** A card's surface, [w] x [h] px: flat, or a game's colours ([ground]). */
    fun surface(canvas: Canvas, w: Float, h: Float, ground: Paint? = null) {
        if (ground == null) fill.color = if (Glass.on) t.groupFillGlass else t.rowFill
        box.set(0f, 0f, w, h)
        canvas.drawRoundRect(box, radius, radius, ground ?: fill)
    }

    /** Round it, over what's on it: Glass's rim, or as it's chosen ([focus]) the pages' white ring just outside it, drawn at [scale]. */
    fun edge(canvas: Canvas, w: Float, h: Float, focus: Float, scale: Float) {
        if (Glass.on && focus < 1f) {
            val half = rim.strokeWidth / 2f
            box.set(half, half, w - half, h - half)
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

        fun lost(g: Game, s: Side): Boolean = g.over && !s.winner && (g.first.winner || g.second.winner)

        /** How far the line between two teams leans, and whatever stands along it: across for each step down. */
        const val SLANT = 0.36f
        /** The page's dark, over and between the colours. */
        private const val INK = 0xFF080B0F.toInt()
        /** How light a side's colour is: at the card's edge, before its fold, in it, and by the line. */
        private const val SIDE = 1.05f
        private const val BY_FOLD = 0.97f
        private const val FOLD = 0.78f
        private const val BY_LINE = 0.75f
        private const val FOLD_W = 30f
        private const val LINE_W = 1.9f
        private const val GLOW = 42f
        private const val PILL_ROUND = 0.27f
        private const val TIEBREAK = 0.56f
        private const val TIEBREAK_UP = 0.42f
        private const val TIEBREAK_GAP = 0.8f
        private const val BALL_R = 3.4f

        /** Written out once: nothing is made while drawing. */
        private val NUMBERS = Array(40) { it.toString() }
        private fun number(n: Int): String = NUMBERS.getOrNull(n) ?: n.toString()
    }
}
