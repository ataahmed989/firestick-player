package app.fireplayer.sports.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextPaint
import android.text.TextUtils
import app.fireplayer.sports.Game
import app.fireplayer.sports.GameWords
import app.fireplayer.sports.Side
import app.fireplayer.sports.TeamColors
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * A game as its card shows it: made when it changes ([fit]), and only drawn then ([draw]). Where things are is said for
 * the large card, in dp ([SportsPaints.at]); a name too long for its place is written smaller before it's cut.
 */
abstract class GameFace(protected val look: SportsLook) {

    protected val p = look.paints
    /** The card's width, px. */
    protected val w = p.t.dpf(p.game.w)
    protected val pad = p.at(PAD)
    /** It's shown as on now. */
    protected var live = false
    private val names = arrayOfNulls<CharSequence>(2)
    private val sizes = FloatArray(2)

    abstract fun fit(item: Item.OfGame, live: Boolean)

    /** Onto a card [h] px high; [one] and [two]: its sides' crests. */
    abstract fun draw(canvas: Canvas, g: Game, h: Float, one: Crest, two: Crest)

    protected fun cut(text: String, paint: TextPaint, room: Float): CharSequence = TextUtils.ellipsize(text, paint, room.coerceAtLeast(1f), TextUtils.TruncateAt.END)

    protected fun width(s: CharSequence, paint: TextPaint): Float = paint.measureText(s, 0, s.length)

    protected fun middle(paint: TextPaint, y: Float): Float = y - (paint.ascent() + paint.descent()) / 2f

    protected fun text(canvas: Canvas, s: CharSequence, x: Float, y: Float, paint: TextPaint) {
        if (s.isNotEmpty()) canvas.drawText(s, 0, s.length, x, middle(paint, y), paint)
    }

    /** The [i]th side's name, [full] large where it fits [room]. */
    protected fun name(i: Int, name: String, paint: TextPaint, full: Float, room: Float) {
        paint.textSize = full
        val wide = paint.measureText(name)
        // A hair less than fits: rounding never cuts a name that was made to fit.
        sizes[i] = if (wide <= room) full else full * (room / wide * 0.99f).coerceAtLeast(SMALLEST)
        paint.textSize = sizes[i]
        names[i] = cut(name, paint, room)
    }

    /** That name, quieter for the side that lost: where it ends, drawn from [x]. */
    protected fun name(canvas: Canvas, g: Game, i: Int, x: Float, y: Float, paint: TextPaint): Float {
        val s = names[i] ?: return x
        paint.textSize = sizes[i]
        paint.alpha = strength(g, if (i == 0) g.first else g.second)
        text(canvas, s, x, y, paint)
        return x + width(s, paint)
    }

    protected fun strength(g: Game, s: Side): Int = if (SportsPaints.lost(g, s)) SportsPaints.LOST else 255

    /** LIVE, for a game on now, then [words], from [x]. */
    protected fun state(canvas: Canvas, words: CharSequence, x: Float, y: Float) =
        text(canvas, words, if (live) p.live(canvas, x, y, p.at(PILL_H), p.at(PILL_PAD)) + p.at(LIVE_GAP) else x, y, p.state)

    /** How much of a line LIVE takes. */
    protected val before: Float get() = if (live) p.liveW(p.at(PILL_PAD)) + p.at(LIVE_GAP) else 0f

    companion object {
        /** A name is never written smaller than this much of its size. */
        private const val SMALLEST = 0.74f
        private const val PAD = 13f
        private const val PILL_H = 16f
        private const val PILL_PAD = 6f
        private const val LIVE_GAP = 7f

        /** From ([ax], [ay]) on to the corner ([bx], [by]) and round it, [r] from it each way, towards ([cx], [cy]). */
        fun Path.round(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, r: Float) {
            val a = r / hypot(bx - ax, by - ay)
            val c = r / hypot(cx - bx, cy - by)
            lineTo(bx + (ax - bx) * a, by + (ay - by) * a)
            quadTo(bx, by, bx + (cx - bx) * c, by + (cy - by) * c)
        }
    }
}

/**
 * Two teams': each on its own colour, with its crest, its score and its name; a dark line leans between them. How it
 * stands hangs from the top in a tab; one to come has its start on a plate in the middle, where the scores will be; what
 * it's part of and where it's on are in a strip at the foot. Nothing is written across the colours but on those.
 */
class TeamFace(look: SportsLook) : GameFace(look) {

    private val tab = Path()
    private val plate = Path()
    private val stripTop = p.at(STRIP).roundToInt().toFloat()
    private val nameSize = p.px(p.game.name)
    private val scoreSize = p.px(p.game.score)
    private var scoreNow = scoreSize
    private var top: CharSequence = ""
    private var topX = 0f
    /** When it starts; blank where its scores or "@" are. */
    private var time = ""
    /** In the strip: at its two ends, or the one there is in its middle. */
    private var left: CharSequence = ""
    private var right: CharSequence = ""
    private var leftX = 0f
    private var rightX = 0f

    override fun fit(item: Item.OfGame, live: Boolean) {
        this.live = live
        val g = item.game
        val said = look.said(g)
        name(0, GameWords.side(g.first), p.side, nameSize, p.at(NAME_ROOM))
        name(1, GameWords.side(g.second), p.side, nameSize, p.at(NAME_ROOM))

        top = cut(said.top, p.state, w - 2 * p.at(TAB_PAD + TAB_IN) - before)
        val inside = before + width(top, p.state)
        topX = (w - inside) / 2f
        hang(inside / 2f + p.at(TAB_PAD))

        val a = g.first.score
        val b = g.second.score
        val scored = a != null && b != null
        time = if (scored) "" else said.time
        if (time.isNotEmpty()) plate(p.start.measureText(time) / 2f + p.at(PLATE_PAD))
        p.score.textSize = scoreSize
        // Both as large as the longer one may be.
        if (scored) scoreNow = scoreSize * minOf(1f, p.at(SCORE_ROOM) / maxOf(p.score.measureText(a), p.score.measureText(b)))

        val all = w - 2 * pad
        val on = said.foot.ifEmpty { g.networks.firstOrNull().orEmpty() }
        // Never an empty strip: a game with nothing else to say has its competition there.
        val about = GameWords.about(g, item.mixed).ifEmpty { if (on.isEmpty()) listOf(g.competition) else emptyList() }
        right = cut(on, p.about, if (about.isEmpty()) all else all * ON_MOST)
        val rightW = width(right, p.about)
        val room = all - if (on.isEmpty()) 0f else rightW + p.at(FOOT_GAP)
        left = about.firstOrNull { p.about.measureText(it) <= room } ?: about.firstOrNull()?.let { cut(it, p.about, room) } ?: ""
        val both = left.isNotEmpty() && right.isNotEmpty()
        leftX = if (both) pad else (w - width(left, p.about)) / 2f
        rightX = if (both) w - pad - rightW else (w - rightW) / 2f
    }

    /** The tab at the top edge, [half] its width each way at half its height: its sides lean in, its lower corners are round. */
    private fun hang(half: Float) {
        val x = w / 2f
        val h = p.at(TAB_H)
        val lean = h * SportsPaints.SLANT / 2f
        val r = p.at(TAB_ROUND)
        tab.rewind()
        tab.moveTo(x - half - lean, 0f)
        tab.lineTo(x + half + lean, 0f)
        tab.round(x + half + lean, 0f, x + half - lean, h, x - half + lean, h, r)
        tab.round(x + half - lean, h, x - half + lean, h, x - half - lean, 0f, r)
        tab.close()
    }

    /** The plate in the middle, [half] its width each way, leaning as the line under it does. */
    private fun plate(half: Float) {
        val x = w / 2f
        val y = p.at(CREST_Y)
        val h = p.at(PLATE_H) / 2f
        val lean = h * SportsPaints.SLANT
        val r = p.at(PLATE_ROUND)
        plate.rewind()
        plate.moveTo(x, y - h)
        plate.round(x, y - h, x + half + lean, y - h, x + half - lean, y + h, r)
        plate.round(x + half + lean, y - h, x + half - lean, y + h, x - half - lean, y + h, r)
        plate.round(x + half - lean, y + h, x - half - lean, y + h, x - half + lean, y - h, r)
        plate.round(x - half - lean, y + h, x - half + lean, y - h, x, y - h, r)
        plate.close()
    }

    override fun draw(canvas: Canvas, g: Game, h: Float, one: Crest, two: Crest) {
        val y = p.at(CREST_Y)
        p.strip(canvas, stripTop, w, h)
        p.crest(canvas, one, p.at(CREST_X), y, p.at(CREST))
        p.crest(canvas, two, w - p.at(CREST_X), y, p.at(CREST))
        val a = g.first.score
        val b = g.second.score
        when {
            a != null && b != null -> {
                score(canvas, g, g.first, a, p.at(SCORE_X), y)
                score(canvas, g, g.second, b, w - p.at(SCORE_X), y)
            }
            time.isNotEmpty() -> {
                canvas.drawPath(plate, p.plateInk)
                text(canvas, time, w / 2f, y, p.start)
            }
            else -> text(canvas, GameWords.between(g), w / 2f, y, p.between)
        }
        name(canvas, g, 0, p.at(NAME_X), p.at(NAME_Y), p.side)
        name(canvas, g, 1, w - p.at(NAME_X), p.at(NAME_Y), p.side)
        canvas.drawPath(tab, p.tabInk)
        state(canvas, top, topX, p.at(TAB_H) / 2f)
        val foot = (stripTop + h) / 2f
        text(canvas, left, leftX, foot, p.about)
        text(canvas, right, rightX, foot, p.about)
    }

    private fun score(canvas: Canvas, g: Game, s: Side, score: String, x: Float, y: Float) {
        p.score.textSize = scoreNow
        p.score.alpha = strength(g, s)
        text(canvas, score, x, y, p.score)
    }

    companion object {
        private const val TAB_H = 23.5f
        private const val TAB_PAD = 13f
        /** The tab stays this far from the card's corners. */
        private const val TAB_IN = 16f
        private const val TAB_ROUND = 3f
        private const val CREST = 54f
        private const val CREST_X = 42f
        private const val CREST_Y = 60f
        private const val SCORE_X = 97f
        private const val SCORE_ROOM = 52f
        private const val PLATE_H = 31f
        private const val PLATE_PAD = 10f
        private const val PLATE_ROUND = 4f
        private const val NAME_X = 60.5f
        private const val NAME_Y = 100.5f
        private const val NAME_ROOM = 108f
        private const val STRIP = 117f
        private const val FOOT_GAP = 12f
        /** Where it's on has this much of the strip at most, beside what it's part of. */
        private const val ON_MOST = 0.6f
    }
}

/**
 * A tennis match's: a scoreboard. The tournament and its round over it; the two players each on their half of the court,
 * the net between them; past its leaning end their sets, or when it starts; at the foot how it stands and where it's on,
 * or its court while no channel is known.
 */
class MatchFace(look: SportsLook) : GameFace(look) {

    private val halves = arrayOf(Path(), Path())
    private val courtTop = p.at(COURT).roundToInt().toFloat()
    private val halfH = p.at(HALF_H).roundToInt().toFloat()
    private val netH = p.at(NET_H).roundToInt().coerceAtLeast(1).toFloat()
    private val lineSize = p.px(p.game.line)
    private var title: CharSequence = ""
    private var round: CharSequence = ""
    private val seeds = arrayOf("", "")
    private var seedW = 0f
    private var nameX = 0f
    /** Where the court ends at its top: it leans in from there. */
    private var end = 0f
    private var columns = 0
    private var each = 0f
    private var day = ""
    /** When it starts; blank once it's under way, and when that isn't set. */
    private var time = ""
    /** At the foot's two ends: how it stands, or something of one to come. */
    private var left: CharSequence = ""
    private var right: CharSequence = ""

    private fun top(i: Int): Float = courtTop + i * (halfH + netH)

    /** The court's end at [y]. */
    private fun endAt(y: Float): Float = end - (y - courtTop) * SportsPaints.SLANT

    override fun fit(item: Item.OfGame, live: Boolean) {
        this.live = live
        val g = item.game
        val all = w - 2 * pad
        round = cut(g.round, p.about, all / 2f)
        title = cut(g.note.ifEmpty { g.competition }, p.state, all - if (round.isEmpty()) 0f else width(round, p.about) + p.at(GAP))

        columns = maxOf(g.first.sets.size, g.second.sets.size)
        each = p.at(if (columns > WIDE_SETS) SET_SMALL_W else SET_W)
        val said = look.said(g)
        time = if (columns == 0) said.time else ""
        day = if (time.isEmpty()) "" else said.top
        end = w - pad - when {
            columns > 0 -> each * columns + p.at(SETS_GAP)
            time.isNotEmpty() -> maxOf(p.start.measureText(time), p.state.measureText(day)) + p.at(TIME_GAP)
            else -> 0f
        }
        for (i in 0..1) half(halves[i], top(i))

        // Seeds have a column of their own, when there are any.
        seedW = 0f
        for ((i, s) in listOf(g.first, g.second).withIndex()) {
            seeds[i] = if (s.rank > 0) s.rank.toString() else ""
            seedW = maxOf(seedW, p.about.measureText(seeds[i]))
        }
        nameX = pad + if (seedW > 0f) seedW + p.at(SEED_GAP) else 0f
        for ((i, s) in listOf(g.first, g.second).withIndex()) {
            val room = endAt(top(i) + halfH / 2f) - nameX - p.at(if (serves(g, s)) BALL_ROOM else NAME_GAP)
            name(i, s.short, p.line, lineSize, room)
        }

        val facts = if (g.over) emptyList() else listOf(g.networks.firstOrNull().orEmpty(), g.court).filter { it.isNotEmpty() }
        val soon = time.isNotEmpty()
        val more = if (soon && facts.size < 2) "" else facts.firstOrNull().orEmpty()
        left = if (soon) cut(facts.lastOrNull().orEmpty(), p.about, if (more.isEmpty()) all else all / 2f) else cut(look.state(g), p.state, all - before)
        val room = all - before - width(left, if (soon) p.about else p.state) - p.at(GAP)
        right = if (room < p.at(ON_LEAST)) "" else cut(more, p.about, room)
    }

    private fun serves(g: Game, s: Side) = s.serving && g.live

    private fun half(path: Path, y: Float) {
        path.rewind()
        path.moveTo(0f, y)
        path.lineTo(endAt(y), y)
        path.lineTo(endAt(y + halfH), y + halfH)
        path.lineTo(0f, y + halfH)
        path.close()
    }

    override fun draw(canvas: Canvas, g: Game, h: Float, one: Crest, two: Crest) {
        text(canvas, title, pad, courtTop / 2f, p.state)
        text(canvas, round, w - pad - width(round, p.about), courtTop / 2f, p.about)

        val sets = w - pad - each * columns
        val wide = columns <= WIDE_SETS
        if (columns > 0 && g.live) {
            val beside = p.at(if (wide) PLAYING_BESIDE else PLAYING_IN)
            val x = w - pad - each + beside
            val y = p.at(PLAYING_IN)
            canvas.drawRoundRect(x, courtTop + y, w - pad - beside, top(1) + halfH - y, p.at(PLAYING_ROUND), p.at(PLAYING_ROUND), p.playing)
        }
        val court = TeamColors.of(g)
        for (i in 0..1) {
            val s = if (i == 0) g.first else g.second
            val y = top(i) + halfH / 2f
            p.court.color = if (i == 0) court.first else court.second
            canvas.drawPath(halves[i], p.court)
            text(canvas, seeds[i], pad + seedW - width(seeds[i], p.about), y, p.about)
            val to = name(canvas, g, i, nameX, y, p.line)
            if (serves(g, s)) p.ball(canvas, to + p.at(BALL_GAP), y, p.game.line.sp)
            // Narrow columns have no room for a tiebreak's points too: the banner has them.
            p.sets(canvas, s, sets, y, each, g.live, (if (wide) p.game.sets else p.game.setsSmall).sp, points = wide)
        }
        canvas.drawRect(0f, top(1) - netH, endAt(top(1)), top(1), p.net)

        if (time.isNotEmpty()) {
            val net = top(1) - netH / 2f
            text(canvas, day, w - pad - width(day, p.state), net - p.at(DAY_UP), p.state)
            text(canvas, time, w - pad - p.start.measureText(time) / 2f, net + p.at(TIME_DOWN), p.start)
        }
        val foot = (top(1) + halfH + h) / 2f
        if (time.isNotEmpty()) text(canvas, left, pad, foot, p.about) else state(canvas, left, pad, foot)
        text(canvas, right, w - pad - width(right, p.about), foot, p.about)
    }

    companion object {
        private const val COURT = 29f
        private const val HALF_H = 41f
        private const val NET_H = 2f
        /** A set's column, with room for a tiebreak's points, and when there are more than [WIDE_SETS]. */
        private const val SET_W = 22.5f
        private const val SET_SMALL_W = 15.5f
        private const val WIDE_SETS = 3
        private const val SETS_GAP = 3f
        private const val TIME_GAP = 5f
        /** The set being played stands out on a lighter column, this much in from the court's height and from its own sides. */
        private const val PLAYING_IN = 1.5f
        private const val PLAYING_BESIDE = 2.5f
        private const val PLAYING_ROUND = 5f
        private const val SEED_GAP = 8f
        private const val NAME_GAP = 9f
        private const val BALL_GAP = 9f
        private const val BALL_ROOM = 20f
        private const val DAY_UP = 10f
        private const val TIME_DOWN = 10f
        private const val GAP = 10f
        private const val ON_LEAST = 26f
    }
}
