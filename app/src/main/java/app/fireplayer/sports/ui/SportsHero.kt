package app.fireplayer.sports.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.widget.FrameLayout
import app.fireplayer.shell.TextStyle
import app.fireplayer.sports.Game
import app.fireplayer.sports.GameWords
import app.fireplayer.sports.Side
import app.fireplayer.ui.InfoPods
import app.fireplayer.vod.ui.HeaderName
import app.fireplayer.vod.ui.VodSizes

/**
 * The banner over the rows: the game chosen in them, or what a team's, player's or competition's page is of. It stays
 * where it is while the rows move under it, over the page's art in the two sides' colours ([TeamArt]).
 *
 * A game has it as a title has the film pages': who plays, in the title's box, its facts in pods and a line under them;
 * at the right its two crests with the score between ([pair]). Beside the live picture in the corner there's no room
 * for those: a scoreboard of two lines then, its words ending beside the picture ([room]), as a tennis match's always
 * is. A team or competition has its crest and name.
 *
 * It draws itself: a new choice or a new score is a redraw, and nothing is fetched for it but the crests, which the
 * cards have already; once the choice has stood a moment the two are read larger ([settle]).
 */
@SuppressLint("ViewConstructor")
class SportsHero(context: Context, private val look: SportsLook) : FrameLayout(context) {

    private val p = look.paints
    private val t = p.t
    private val name = p.text(SportsSizes.HERO_NAME)
    private val long = p.text(SportsSizes.HERO_LONG)
    private val score = p.text(SportsSizes.HERO_SCORE).apply { textAlign = Paint.Align.RIGHT }
    private val state = p.text(SportsSizes.HERO_STATE)
    private val facts = p.text(SportsSizes.HERO_FACTS)
    private val liveWord = p.text(SportsSizes.HERO_LIVE)
    private val heading = p.text(VodSizes.HEADER_TITLE)
    private val headingLong = p.text(VodSizes.HEADER_TITLE_LONG)
    private val who = p.text(SportsSizes.PAIR_NAME).apply { textAlign = Paint.Align.CENTER }
    private val record = p.text(SportsSizes.HERO_FACTS).apply { textAlign = Paint.Align.CENTER }
    private val result = p.text(SportsSizes.PAIR_SCORE)
    private val between = p.text(SportsSizes.PAIR_BETWEEN).apply { textAlign = Paint.Align.CENTER }
    private val tile = SportsIcon(context)
    private val ground = SportsIcon(context)
    private val one = Crest(this)
    private val two = Crest(this)
    private val bigOne = Crest(this, Crests.BIG_PX)
    private val bigTwo = Crest(this, Crests.BIG_PX)
    private val pods = InfoPods(context, t, VodSizes.HEADER_PODS, solid = true)

    var item: Item? = null
        private set
    private var live = false
    /** The game is shown as the film pages show a title, its crests at the right. */
    private var pair = false
    private var title: List<String> = emptyList()
    /** Its name is written smaller, to be whole. */
    private var small = false
    private val lines = arrayOfNulls<CharSequence>(5)
    private var scoreX = 0f

    /** Where its words end, dp from its left edge; narrower with the picture in the corner. */
    var room = SportsSizes.HERO_W
        set(v) {
            if (field == v) return
            field = v
            fit()
            invalidate()
        }

    /** No live picture stands at its right. */
    var wide = true
        set(v) {
            if (field == v) return
            field = v
            show(item)
        }

    /** Room its buttons take at the bottom, on a page that has some. */
    var buttons = false

    init {
        setWillNotDraw(false)
        pods.visibility = INVISIBLE
        addView(pods, LayoutParams(t.dp(SportsSizes.PAIR_ROOM), t.dp(VodSizes.HEADER_PODS_H)).apply { topMargin = t.dp(PODS_TOP) })
    }

    /** Shows [item] (null: nothing). */
    fun show(item: Item?) {
        this.item = item
        live = item is Item.OfGame && look.live(item.game)
        pair = wide && item is Item.OfGame && !item.game.league.tennis
        when (item) {
            is Item.OfGame -> {
                val g = item.game
                one.show(g, g.first, colored = pair)
                two.show(g, g.second, colored = pair)
                bigOne.show(g, g.first, colored = true)
                bigTwo.show(g, g.second, colored = true)
            }
            is Item.OfEntry -> {
                one.show(item.entry)
                bigOne.show(item.entry)
                two.release()
            }
            else -> {
                one.release()
                two.release()
            }
        }
        if (!pair) {
            if (item !is Item.OfEntry) bigOne.release()
            bigTwo.release()
        }
        fit()
        pods.visibility = if (pair) VISIBLE else INVISIBLE
        pictures(true)
        contentDescription = (title + lines.filterNotNull()).joinToString(", ")
        invalidate()
    }

    /** The viewer has stayed on what it shows: its large crests come sharp. */
    fun settle() {
        if (pair || item is Item.OfEntry) bigOne.load()
        if (pair) bigTwo.load()
    }

    fun pictures(on: Boolean) {
        if (!on) {
            for (c in listOf(one, two, bigOne, bigTwo)) c.release()
        } else when (item) {
            is Item.OfGame -> { one.load(); two.load() }
            is Item.OfEntry -> one.load()
            else -> Unit
        }
    }

    fun applyLook() {
        pods.applyLook()
        invalidate()
    }

    private fun cut(text: String, paint: TextPaint, room: Float): CharSequence = TextUtils.ellipsize(text, paint, room.coerceAtLeast(1f), TextUtils.TruncateAt.END)

    private fun fit() {
        lines.fill(null)
        title = emptyList()
        val w = t.dpf(room)
        when (val it = item) {
            is Item.OfGame -> if (pair) fitPair(it.game) else fitLines(it.game, w)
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

    private fun fitPair(g: Game) {
        val w = t.dpf(SportsSizes.PAIR_ROOM)
        val said = GameWords.title(g)
        small = heading.measureText(said) > w
        val paint = if (small) headingLong else heading
        title = HeaderName.lines(said, w, if (small) VodSizes.HEADER_TITLE_LINES else 1) { paint.measureText(it) }
        val week = if (g.week > 0 && g.note.isEmpty()) "Week ${g.week}" else ""
        val said2 = listOf(look.state(g), g.competition, g.note, week).filter { it.isNotEmpty() }.map { InfoPods.Fact(it) }
        pods.set((if (live) listOf(InfoPods.Fact(SportsCard.LIVE, live = true)) else emptyList()) + said2)
        val each = t.dpf(SportsSizes.PAIR_TWO - SportsSizes.PAIR_ONE - PAIR_NAME_GAP)
        lines[0] = cut(GameWords.side(g.first), who, each)
        lines[1] = cut(GameWords.side(g.second), who, each)
        lines[4] = cut(GameWords.join(g.venue, on(g)), facts, w)
    }

    private fun on(g: Game) = if (g.over) "" else g.networks.take(NETWORKS).joinToString(", ")

    private fun fitLines(g: Game, w: Float) {
        val from = t.dpf(SportsSizes.HERO_CREST + GAP)
        val need = maxOf(scoreW(g, g.first), scoreW(g, g.second))
        val names = w - from - if (need > 0) need + t.dpf(SCORE_GAP) else 0f
        lines[0] = cut(GameWords.side(g.first), name, names)
        lines[1] = cut(GameWords.side(g.second), name, names)
        // The scores stand one under the other, just after the longer name.
        scoreX = from + maxOf(widthOf(name, lines[0]), widthOf(name, lines[1])) + t.dpf(SCORE_GAP) + need
        val before = if (live) p.liveW(t.dpf(PILL_PAD), liveWord) + t.dpf(LIVE_GAP) else 0f
        lines[2] = cut(look.state(g), state, w - before)
        lines[3] = cut(GameWords.of(g), facts, w - before - widthOf(state, lines[2]) - t.dpf(STATE_GAP))
        lines[4] = cut(GameWords.join(g.venue, on(g)), facts, w)
    }

    private fun widthOf(paint: TextPaint, s: CharSequence?): Float = if (s == null) 0f else paint.measureText(s, 0, s.length)

    private fun scoreW(g: Game, s: Side): Float = when {
        g.league.tennis && s.sets.isNotEmpty() -> t.dpf(SET_W) * s.sets.size + t.dpf(BALL)
        else -> s.score?.let(score::measureText) ?: 0f
    }

    private fun middle(paint: TextPaint, y: Float) = y - (paint.ascent() + paint.descent()) / 2f

    override fun onDraw(canvas: Canvas) {
        when (val it = item) {
            is Item.OfGame -> if (pair) drawPair(canvas, it.game) else drawLines(canvas, it.game)
            is Item.OfEntry -> {
                val size = t.dpf(SportsSizes.HERO_TILE)
                val y = t.dpf(TILE_TOP)
                if (it.entry.team != null || one.here || one.waits) (if (bigOne.here) bigOne else one).draw(canvas, 0f, y, size, p)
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

    /** Who plays, where the film pages' banner has a title; the two crests at the right. */
    private fun drawPair(canvas: Canvas, g: Game) {
        val paint = if (small) headingLong else heading
        val line = paint.textSize * TextStyle.LINE
        var y = t.dpf(VodSizes.HEADER_TOP + VodSizes.HEADER_TITLE_H) - paint.descent() - (title.size - 1) * line
        for (s in title) {
            canvas.drawText(s, 0f, y, paint)
            y += line
        }
        lines[4]?.let { canvas.drawText(it, 0, it.length, 0f, middle(facts, t.dpf(PAIR_FACTS)), facts) }
        crest(canvas, g, g.first, if (bigOne.here) bigOne else one, lines[0], t.dpf(SportsSizes.PAIR_ONE))
        crest(canvas, g, g.second, if (bigTwo.here) bigTwo else two, lines[1], t.dpf(SportsSizes.PAIR_TWO))
        scores(canvas, g, t.dpf((SportsSizes.PAIR_ONE + SportsSizes.PAIR_TWO) / 2f), t.dpf(SportsSizes.PAIR_Y))
    }

    /**
     * What stands between the two crests, about [x], [y]: both scores, the loser's quieter, or "@" while there are none.
     * The scores together are in the middle, not the dash: each crest has the same room beside it.
     */
    private fun scores(canvas: Canvas, g: Game, x: Float, y: Float) {
        val one = g.first.score
        val two = g.second.score
        if (one == null || two == null) {
            canvas.drawText(GameWords.between(g), x, middle(between, y), between)
            return
        }
        val base = middle(result, y)
        val dash = x + (result.measureText(one) - result.measureText(two)) / 2f
        result.textAlign = Paint.Align.CENTER
        result.alpha = SportsPaints.LOST
        canvas.drawText(DASH, dash, base, result)
        result.textAlign = Paint.Align.RIGHT
        result.alpha = if (SportsPaints.lost(g, g.first)) SportsPaints.LOST else 255
        canvas.drawText(one, dash - t.dpf(PAIR_GAP), base, result)
        result.textAlign = Paint.Align.LEFT
        result.alpha = if (SportsPaints.lost(g, g.second)) SportsPaints.LOST else 255
        canvas.drawText(two, dash + t.dpf(PAIR_GAP), base, result)
    }

    private fun crest(canvas: Canvas, g: Game, s: Side, crest: Crest, words: CharSequence?, x: Float) {
        val size = t.dpf(SportsSizes.PAIR_CREST)
        crest.draw(canvas, x - size / 2f, t.dpf(SportsSizes.PAIR_Y) - size / 2f, size, p)
        who.alpha = if (SportsPaints.lost(g, s)) SportsPaints.LOST else 255
        words?.let { canvas.drawText(it, 0, it.length, x, middle(who, t.dpf(PAIR_NAME)), who) }
        if (s.record.isNotEmpty()) canvas.drawText(s.record, x, middle(record, t.dpf(PAIR_RECORD)), record)
    }

    private fun drawLines(canvas: Canvas, g: Game) {
        ground(canvas, g.league.sport.icon())
        val top = t.dpf(LINE_STATE)
        var x = if (live) p.live(canvas, 0f, top, t.dpf(VodSizes.HEADER_PODS_H), t.dpf(PILL_PAD), liveWord) + t.dpf(LIVE_GAP) else 0f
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
        val a = if (SportsPaints.lost(g, s)) SportsPaints.LOST else 255
        name.alpha = a
        score.alpha = a
        words?.let { canvas.drawText(it, 0, it.length, size + t.dpf(GAP), middle(name, y), name) }
        if (g.league.tennis && s.sets.isNotEmpty()) {
            val from = scoreX - t.dpf(SET_W) * s.sets.size
            p.sets(canvas, s, from, y, t.dpf(SET_W), g.live, SportsSizes.HERO_NAME.sp)
            if (s.serving && g.live) p.ball(canvas, from - t.dpf(BALL / 2f), y, SportsSizes.HERO_NAME.sp)
        } else s.score?.let { canvas.drawText(it, scoreX, middle(score, y), score) }
        name.alpha = 255
        score.alpha = 255
    }

    /** The sport's drawing, large and faint at the right. */
    private fun ground(canvas: Canvas, id: Int) {
        if (!wide) return
        val size = minOf(t.dpf(SportsSizes.HERO_ART), height.toFloat())
        ground.draw(canvas, id, width - t.dpf(VodSizes.RIGHT_MARGIN + ART_IN) - size, (height - size) / 2f, size, t.text, ART_ALPHA)
    }

    companion object {
        private const val GAP = 12f
        private const val LINE_STATE = 16f
        private const val LINE_ONE = 58f
        private const val LINE_TWO = 102f
        private const val LINE_FACTS = 142f
        private const val PILL_PAD = 9f
        private const val LIVE_GAP = 8f
        private const val STATE_GAP = 12f
        private const val SCORE_GAP = 26f
        private const val SET_W = 26f
        private const val BALL = 14f
        private const val NETWORKS = 3
        private const val PODS_TOP = VodSizes.HEADER_TOP + VodSizes.HEADER_TITLE_H + VodSizes.HEADER_FACTS_GAP
        private const val PAIR_FACTS = PODS_TOP + VodSizes.HEADER_PODS_H + VodSizes.HEADER_STORY_GAP + 10f
        /** Under a crest. */
        private const val PAIR_NAME = SportsSizes.PAIR_Y + SportsSizes.PAIR_CREST / 2 + 17f
        private const val PAIR_RECORD = PAIR_NAME + 18f
        private const val PAIR_NAME_GAP = 20f
        /** From the middle to a score. */
        private const val PAIR_GAP = 14f
        private const val DASH = "\u2013"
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
