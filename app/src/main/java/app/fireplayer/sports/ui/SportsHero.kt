package app.fireplayer.sports.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import app.fireplayer.sports.Game
import app.fireplayer.sports.GameWords
import app.fireplayer.sports.Side
import app.fireplayer.vod.ui.VodSizes

/**
 * The scoreboard over the rows: the game chosen in them, larger, or what a team's, player's or competition's page is
 * of; at the right, faint, its sport's line drawing. It stays where it is while the rows move under it. With the live
 * picture in the corner its words end beside the picture and the drawing gives way ([room]).
 *
 * One view that draws itself: a new choice or a new score is a redraw, nothing is fetched or laid out for it but the
 * crests, which the cards have already.
 */
@SuppressLint("ViewConstructor")
class SportsHero(context: Context, private val look: SportsLook) : View(context) {

    private val p = look.paints
    private val t = p.t
    private val name = p.text(SportsSizes.HERO_NAME)
    private val long = p.text(SportsSizes.HERO_LONG)
    private val score = p.text(SportsSizes.HERO_SCORE).apply { textAlign = Paint.Align.RIGHT }
    private val state = p.text(SportsSizes.HERO_STATE)
    private val facts = p.text(VodSizes.FACTS)
    private val tile = SportsIcon(context)
    private val ground = SportsIcon(context)
    private val one = Crest(this)
    private val two = Crest(this)

    private var item: Item? = null
    private var live = false
    /** Its name is written smaller, to be whole. */
    private var small = false
    private val lines = arrayOfNulls<CharSequence>(5)
    private var scoreX = 0f

    /** Where its words end, dp from its left edge; narrower with the picture in the corner, which hides the drawing. */
    var room = SportsSizes.HERO_W
        set(v) {
            if (field == v) return
            field = v
            fit()
            invalidate()
        }
    var art = true
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    /** Room its buttons take at the bottom, on a page that has some. */
    var buttons = false

    /** Shows [item] (null: nothing). */
    fun show(item: Item?) {
        this.item = item
        live = item is Item.OfGame && look.live(item.game)
        when (item) {
            is Item.OfGame -> {
                one.bind(item.game.first.logo, item.game.first.short)
                two.bind(item.game.second.logo, item.game.second.short)
            }
            is Item.OfEntry -> {
                one.bind(item.entry.team?.logo, item.entry.name)
                two.release()
            }
            else -> {
                one.release()
                two.release()
            }
        }
        fit()
        pictures(true)
        contentDescription = lines.filterNotNull().joinToString(", ")
        invalidate()
    }

    fun pictures(on: Boolean) {
        if (!on) {
            one.release()
            two.release()
        } else when (item) {
            is Item.OfGame -> { one.load(); two.load() }
            is Item.OfEntry -> one.load()
            else -> Unit
        }
    }

    private fun cut(text: String, paint: TextPaint, room: Float): CharSequence = TextUtils.ellipsize(text, paint, room.coerceAtLeast(1f), TextUtils.TruncateAt.END)

    private fun fit() {
        lines.fill(null)
        val w = t.dpf(room)
        when (val it = item) {
            is Item.OfGame -> {
                val g = it.game
                val from = t.dpf(SportsSizes.HERO_CREST + GAP)
                val need = maxOf(scoreW(g, g.first), scoreW(g, g.second))
                val names = w - from - if (need > 0) need + t.dpf(SCORE_GAP) else 0f
                lines[0] = cut(GameWords.side(g.first), name, names)
                lines[1] = cut(GameWords.side(g.second), name, names)
                // The scores stand one under the other, just after the longer name.
                scoreX = from + maxOf(widthOf(name, lines[0]), widthOf(name, lines[1])) + t.dpf(SCORE_GAP) + need
                val before = if (live) t.dpf(DOT + DOT_GAP) + state.measureText(SportsCard.LIVE) + t.dpf(DOT_GAP) else 0f
                lines[2] = cut(look.state(g), state, w - before)
                lines[3] = cut(GameWords.of(g), facts, w - before - widthOf(state, lines[2]) - t.dpf(STATE_GAP))
                lines[4] = cut(GameWords.join(g.venue, g.networks.take(NETWORKS).joinToString(", ")), facts, w)
            }
            is Item.OfEntry -> {
                val beside = w - t.dpf(SportsSizes.HERO_TILE + GAP * 2)
                val said = it.entry.team?.name ?: it.entry.name
                small = name.measureText(said) > beside
                lines[0] = cut(said, if (small) long else name, beside)
                lines[2] = cut(if (it.entry.team == null) it.entry.league.sport.label else it.entry.league.label, facts, beside)
            }
            is Item.OfChannel -> {
                val beside = w - t.dpf(PLATE_W + GAP * 2)
                small = name.measureText(it.name) > beside
                if (small) SportsCard.inTwo(it.name, long, beside, TextUtils.TruncateAt.MIDDLE, lines) else lines[0] = it.name
                lines[2] = cut(it.on, facts, beside)
            }
            else -> Unit
        }
    }

    private fun widthOf(paint: TextPaint, s: CharSequence?): Float = if (s == null) 0f else paint.measureText(s, 0, s.length)

    private fun scoreW(g: Game, s: Side): Float = when {
        g.league.tennis && s.sets.isNotEmpty() -> t.dpf(SET_W) * s.sets.size + t.dpf(BALL)
        else -> s.score?.let(score::measureText) ?: 0f
    }

    private fun middle(paint: TextPaint, y: Float) = y - (paint.ascent() + paint.descent()) / 2f

    override fun onDraw(canvas: Canvas) {
        when (val it = item) {
            is Item.OfGame -> drawGame(canvas, it.game)
            is Item.OfEntry -> {
                val size = t.dpf(SportsSizes.HERO_TILE)
                val y = t.dpf(TILE_TOP)
                if (it.entry.team != null) one.draw(canvas, 0f, y, size, p)
                else tile.draw(canvas, it.entry.league.sport.icon(), 0f, y, size, t.accentInk)
                subject(canvas, t.dpf(SUBJECT_X), y + if (buttons) t.dpf(SUBJECT_UP) else size / 2f)
                ground(canvas, it.entry.league.sport.icon())
            }
            is Item.OfChannel -> {
                val h = t.dpf(PLATE_H)
                val y = t.dpf(TILE_TOP)
                val logo = it.logo?.takeIf { url -> url.isNotEmpty() && !look.logos.missing(url) }?.let(look.logos::get)
                p.plates.draw(canvas, logo, 0f, y, t.dpf(PLATE_W), y + h)
                subject(canvas, t.dpf(PLATE_W + GAP * 2), y + h / 2f)
            }
            else -> Unit
        }
    }

    /** A name, on one line or two, and a line under it. */
    private fun subject(canvas: Canvas, x: Float, y: Float) {
        val paint = if (small) long else name
        val under = lines[2]?.takeIf { it.isNotEmpty() }
        val more = lines[1]
        val half = if (more == null) 0f else t.dpf(LONG_LINE) / 2f
        val nameY = if (under == null) y else y - t.dpf(NAME_UP)
        lines[0]?.let { canvas.drawText(it, 0, it.length, x, middle(paint, nameY - half), paint) }
        more?.let { canvas.drawText(it, 0, it.length, x, middle(paint, nameY + half), paint) }
        under?.let { canvas.drawText(it, 0, it.length, x, middle(facts, nameY + half + t.dpf(UNDER)), facts) }
    }

    private fun drawGame(canvas: Canvas, g: Game) {
        ground(canvas, g.league.sport.icon())
        var x = 0f
        val top = t.dpf(LINE_STATE)
        if (live) {
            val r = t.dpf(DOT) / 2f
            canvas.drawCircle(r, top, r, p.dot)
            x = 2 * r + t.dpf(DOT_GAP)
            canvas.drawText(SportsCard.LIVE, x, middle(state, top), state)
            x += state.measureText(SportsCard.LIVE) + t.dpf(DOT_GAP)
        }
        lines[2]?.let {
            canvas.drawText(it, 0, it.length, x, middle(state, top), state)
            if (it.isNotEmpty()) x += widthOf(state, it) + t.dpf(STATE_GAP)
        }
        lines[3]?.let { canvas.drawText(it, 0, it.length, x, middle(facts, top), facts) }
        val crest = t.dpf(SportsSizes.HERO_CREST)
        side(canvas, g, g.first, one, lines[0], t.dpf(LINE_ONE), crest)
        side(canvas, g, g.second, two, lines[1], t.dpf(LINE_TWO), crest)
        lines[4]?.let { canvas.drawText(it, 0, it.length, 0f, middle(facts, t.dpf(LINE_FACTS)), facts) }
    }

    private fun side(canvas: Canvas, g: Game, s: Side, crest: Crest, words: CharSequence?, y: Float, size: Float) {
        crest.draw(canvas, 0f, y - size / 2f, size, p)
        val a = if (g.over && !s.winner && (g.first.winner || g.second.winner)) SportsPaints.LOST else 255
        name.alpha = a
        score.alpha = a
        words?.let { canvas.drawText(it, 0, it.length, size + t.dpf(GAP), middle(name, y), name) }
        if (g.league.tennis && s.sets.isNotEmpty()) p.sets(canvas, s, scoreX, y, t.dpf(SET_W), g.live, SportsSizes.HERO_NAME.sp)
        else s.score?.let { canvas.drawText(it, scoreX, middle(score, y), score) }
        name.alpha = 255
        score.alpha = 255
    }

    /** The sport's drawing, large and faint at the right. */
    private fun ground(canvas: Canvas, id: Int) {
        if (!art) return
        val size = minOf(t.dpf(SportsSizes.HERO_ART), height.toFloat())
        ground.draw(canvas, id, width - t.dpf(VodSizes.RIGHT_MARGIN + ART_IN) - size, (height - size) / 2f, size, t.text, ART_ALPHA)
    }

    companion object {
        private const val GAP = 12f
        private const val LINE_STATE = 16f
        private const val LINE_ONE = 58f
        private const val LINE_TWO = 102f
        private const val LINE_FACTS = 142f
        private const val DOT = 9f
        private const val DOT_GAP = 7f
        private const val STATE_GAP = 12f
        private const val SCORE_GAP = 26f
        private const val SET_W = 26f
        private const val BALL = 14f
        private const val NETWORKS = 3
        private const val TILE_TOP = 14f
        private const val SUBJECT_UP = 20f
        private const val NAME_UP = 13f
        private const val UNDER = 24f
        private const val LONG_LINE = 23f
        /** A channel's logo. */
        const val PLATE_W = 116f
        private const val PLATE_H = 68f
        private const val ART_IN = 24f
        private const val ART_ALPHA = 0x14

        /** Where a team's or competition's words, and the button under them, begin; the button ends level with its crest. */
        const val SUBJECT_X = SportsSizes.HERO_TILE + GAP * 2
        const val BUTTON_TOP = TILE_TOP + SportsSizes.HERO_TILE - VodSizes.HEADER_BUTTON_H
    }
}
