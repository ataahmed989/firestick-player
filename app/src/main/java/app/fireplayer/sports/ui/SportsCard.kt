package app.fireplayer.sports.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import app.fireplayer.R
import app.fireplayer.live.ui.LogoCache
import app.fireplayer.sports.Boards
import app.fireplayer.sports.Game
import app.fireplayer.sports.GameWords
import app.fireplayer.sports.League
import app.fireplayer.sports.Side
import app.fireplayer.sports.Sport
import app.fireplayer.sports.TeamColors
import app.fireplayer.ui.Perf
import java.util.TimeZone

/** The line drawing that stands for a sport: a competition's tile, the scoreboard's ground. */
fun Sport.icon(): Int = when (this) {
    Sport.BASKETBALL -> R.drawable.ic_sport_basketball
    Sport.SOCCER -> R.drawable.ic_sport_soccer
    Sport.FOOTBALL -> R.drawable.ic_sport_football
    Sport.HOCKEY -> R.drawable.ic_sport_hockey
    Sport.BASEBALL -> R.drawable.ic_sport_baseball
    Sport.TENNIS -> R.drawable.ic_sport_tennis
}

/**
 * A line drawing in one place, one at a time. Its size and strength hold for all of a frame, wherever in it it's drawn
 * (Android draws a vector from one picture of it), so each place with a size of its own has its own of these.
 */
class SportsIcon(private val context: Context) {
    private var of = 0
    private var d: Drawable? = null

    fun draw(canvas: Canvas, id: Int, x: Float, y: Float, size: Float, color: Int, alpha: Int = 255) {
        if (id != of) {
            of = id
            d = AppCompatResources.getDrawable(context, id)?.mutate()
        }
        val d = d ?: return
        d.setTint(color)
        d.alpha = alpha
        d.setBounds(x.toInt(), y.toInt(), (x + size).toInt(), (y + size).toInt())
        d.draw(canvas)
    }
}

/** What the pages' cards share: the [paints], the channels' logos, and how a game's facts are said at the moment ([at]). */
class SportsLook(val context: Context, val paints: SportsPaints, val logos: LogoCache) {
    private val icons = HashMap<Int, SportsIcon>()
    private var words = GameWords(false, TimeZone.getDefault())
    private var now = 0L
    private var saidFor = emptyList<Any>()
    private var old: Map<League, Long> = emptyMap()

    /** Goes up when the same game is said another way: another day, another clock, or its news stopped coming. */
    var stamp = 0
        private set

    /** It's [now]; the games of the competitions in [old] are only known as of then. */
    fun at(now: Long, old: Map<League, Long>) {
        this.now = now
        val zone = TimeZone.getDefault()
        val hour24 = DateFormat.is24HourFormat(context)
        val said = listOf(Boards.dayStart(now, zone, 0), zone, hour24, old)
        if (said == saidFor) return
        saidFor = said
        this.old = old
        words = GameWords(hour24, zone)
        stamp++
    }

    fun list(g: Game): String = words.list(g)

    /** A card's icon [id], one for all of them: the same on every card. */
    fun draw(canvas: Canvas, id: Int, x: Float, y: Float, size: Float, color: Int) =
        icons.getOrPut(id) { SportsIcon(context) }.draw(canvas, id, x, y, size, color)

    /** The game's line of state, and whether it's shown as on now (the red dot and LIVE). */
    fun live(g: Game): Boolean = g.live && g.league !in old

    fun state(g: Game): String = words.state(g, now, old[g.league])

    /** How wide [item]'s card is, dp. */
    fun width(item: Item): Float = when (item) {
        is Item.OfGame -> paints.game.w
        is Item.OfEntry -> SportsSizes.TILE_W
        is Item.OfChannel -> SportsSizes.CHANNEL_W
        is Item.Act -> SportsSizes.ACT_W
    }

    /** How high a row of [items] is, dp: its games', channels' or tiles' height, the others in it as high. */
    fun height(items: List<Item>): Float = when {
        items.any { it is Item.OfGame } -> paints.game.h
        items.any { it is Item.OfEntry } -> SportsSizes.TILE_H
        items.any { it is Item.OfChannel && it.reason.isNotEmpty() } -> SportsSizes.CHANNEL_TALL_H
        else -> SportsSizes.CHANNEL_H
    }
}

/**
 * One card of the Sports pages: a game, a team or competition, a channel, or something to do ([Item]). A game's is in
 * its two sides' colours ([TeamColors]), a crest on each and the score between them; a tennis match's has its players
 * and their sets on two lines. One view that draws itself, filled again in place as its row moves ([bind]); its words
 * are fitted and its ground is made when they change, never while drawing. As wide and high as its row makes it.
 */
@SuppressLint("ViewConstructor")
class SportsCard(context: Context, private val look: SportsLook) : View(context) {

    var item: Item? = null
        private set

    /** How chosen it is (0..1): its ring. */
    var focus = 0f
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    /** Out of sight in a film page's row ([app.fireplayer.vod.ui.CardStrip]): the screen's drawing of it is empty. */
    var offWindow = false
        set(v) {
            if (field == v) return
            field = v
            if (!v) invalidate()
        }

    private val p = look.paints
    private val t = p.t
    private val pad = t.dpf(SportsSizes.PAD)
    private val one = Crest(this)
    private val two = Crest(this)
    /** A game's: its sides, how it stands, what it's part of, where it's on. */
    private val lines = arrayOfNulls<CharSequence>(5)
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG)
    private var colors: TeamColors.Pair? = null
    /** Whether its game is shown as on now, worked out as it's filled. */
    private var live = false
    /** Its channel's name fits one line at a game's size. */
    private var short = false
    private var stamp = -1
    private var picturesOn = false

    /** How wide the card is drawn, px: the view itself is as wide as its row's widest. */
    var cardW = 0f
        private set

    init {
        isFocusable = true
        // OK is read by the row's key listener, on its release: never View's own click.
        isClickable = false
        isLongClickable = false
        // Its own ring and growth say it's chosen.
        if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
    }

    /** Shows [item]; the same one as it is now changes only what's different. */
    fun bind(item: Item) {
        if (item == this.item && stamp == look.stamp) return
        this.item = item
        stamp = look.stamp
        cardW = t.dpf(look.width(item))
        live = item is Item.OfGame && look.live(item.game)
        when (item) {
            is Item.OfGame -> {
                one.bind(item.game.first.logo, item.game.first.short, colored = true)
                two.bind(item.game.second.logo, item.game.second.short, colored = true)
                val c = TeamColors.of(item.game)
                if (c != colors) {
                    colors = c
                    ground.shader = p.ground(c)
                }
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
        contentDescription = describe(item)
        if (picturesOn) pictures(true)
        invalidate()
    }

    /** Its pictures are wanted (it's in sight or next to it), or let go. */
    fun pictures(on: Boolean) {
        picturesOn = on
        if (!on) {
            one.release()
            two.release()
            return
        }
        when (item) {
            is Item.OfGame -> { one.load(); two.load() }
            is Item.OfEntry -> one.load()
            else -> Unit
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        pivotX = 0f
        pivotY = h / 2f
    }

    private fun cut(text: String, paint: TextPaint, room: Float): CharSequence = TextUtils.ellipsize(text, paint, room.coerceAtLeast(1f), TextUtils.TruncateAt.END)

    /** The words as wide as they may be. */
    private fun fit() {
        val w = cardW
        lines.fill(null)
        when (val it = item) {
            is Item.OfGame -> {
                val g = it.game
                val sides = listOf(g.first, g.second)
                for ((i, s) in sides.withIndex()) lines[i] =
                    if (g.league.tennis) cut(GameWords.side(s), p.line, w - 2 * p.at(GAME_PAD) - p.at(FLAG + GAP) - setsRoom(s))
                    else cut(GameWords.side(s), p.side, 2 * p.at(CREST_X - NAME_IN))
                val room = w - 2 * p.at(GAME_PAD) - if (live) p.liveW(p.at(PILL_PAD)) + p.at(LIVE_GAP) else 0f
                val state = look.state(g)
                // The state is said whole; where it's on has what's left.
                lines[2] = cut(state, p.state, room)
                lines[3] = cut(GameWords.join(if (it.mixed) g.competition else "", g.note, g.round), p.about, w - 2 * p.at(GAME_PAD))
                val left = room - p.state.measureText(state) - t.dpf(TAG_GAP)
                lines[4] = if (g.over || g.networks.isEmpty() || left < t.dpf(TAG_LEAST)) null else cut(g.networks[0], p.about, left)
            }
            is Item.OfEntry -> inTwo(if (it.all) SEE_ALL else it.entry.name, p.tile, w - 2 * t.dpf(TILE_PAD), TextUtils.TruncateAt.END, lines)
            is Item.OfChannel -> {
                val room = w - 2 * pad
                val beside = room - t.dpf(SportsSizes.PLATE_W + PLATE_GAP)
                // Two feeds of one game often differ only at their names' end (HD, 4K): it's never what's cut.
                short = p.name.measureText(it.name) <= beside
                if (short) lines[0] = it.name else inTwo(it.name, p.tile, beside, TextUtils.TruncateAt.MIDDLE, lines)
                lines[2] = cut(it.on, p.tag, if (it.reason.isEmpty()) room else room - p.reason.measureText(it.reason) - t.dpf(TAG_GAP))
                lines[3] = cut(it.where, p.tag, room)
            }
            is Item.Act -> lines[0] = cut(it.what.label, p.tile, w - 2 * t.dpf(TILE_PAD))
            null -> Unit
        }
    }

    private fun setsRoom(s: Side): Float = if (s.sets.isEmpty()) 0f else p.at(SET_W * s.sets.size + SCORE_GAP + BALL_ROOM)

    override fun onDraw(canvas: Canvas) {
        if (!offWindow || !canvas.isHardwareAccelerated) Perf.trace("sports card") { drawCard(canvas) }
    }

    private fun drawCard(canvas: Canvas) {
        p.card(canvas, cardW, height.toFloat(), focus, if (scaleX > 0f) scaleX else 1f, ground.takeIf { item is Item.OfGame })
        when (val it = item) {
            is Item.OfGame -> drawGame(canvas, it.game)
            is Item.OfEntry -> drawTile(canvas, it)
            is Item.OfChannel -> drawChannel(canvas, it)
            is Item.Act -> drawAct(canvas, it.what)
            null -> Unit
        }
    }

    private fun middle(paint: TextPaint, y: Float) = y - (paint.ascent() + paint.descent()) / 2f

    private fun drawGame(canvas: Canvas, g: Game) {
        val pad = p.at(GAME_PAD)
        if (g.league.tennis) {
            player(canvas, g, g.first, one, lines[0], p.at(PLAYER_ONE))
            player(canvas, g, g.second, two, lines[1], p.at(PLAYER_TWO))
        } else {
            val y = p.at(CREST_Y)
            side(canvas, g, g.first, one, lines[0], p.at(CREST_X), y)
            side(canvas, g, g.second, two, lines[1], cardW - p.at(CREST_X), y)
            p.middle(canvas, g, GameWords.between(g), cardW / 2f, y, p.at(SCORE_GAP))
        }
        lines[3]?.let { canvas.drawText(it, 0, it.length, pad, middle(p.about, p.at(LINE_ABOUT)), p.about) }
        val y = p.at(LINE_STATE)
        val x = if (live) p.live(canvas, pad, y, p.at(PILL_H), p.at(PILL_PAD)) + p.at(LIVE_GAP) else pad
        lines[2]?.let { canvas.drawText(it, 0, it.length, x, middle(p.state, y), p.state) }
        lines[4]?.let { canvas.drawText(it, 0, it.length, cardW - pad - p.about.measureText(it, 0, it.length), middle(p.about, y), p.about) }
    }

    /** One side about [x]: its crest, and its name under it, quieter for the side that lost. */
    private fun side(canvas: Canvas, g: Game, s: Side, crest: Crest, name: CharSequence?, x: Float, y: Float) {
        p.crest(canvas, crest, x, y, p.at(CREST))
        p.side.alpha = if (SportsPaints.lost(g, s)) SportsPaints.LOST else 255
        name?.let { canvas.drawText(it, 0, it.length, x, middle(p.side, p.at(LINE_NAME)), p.side) }
    }

    /** One player's line on a tennis match's card: flag, name and sets. */
    private fun player(canvas: Canvas, g: Game, s: Side, flag: Crest, name: CharSequence?, y: Float) {
        val pad = p.at(GAME_PAD)
        val size = p.at(FLAG)
        flag.draw(canvas, pad, y - size / 2f, size, p)
        p.line.alpha = if (SportsPaints.lost(g, s)) SportsPaints.LOST else 255
        name?.let { canvas.drawText(it, 0, it.length, pad + size + p.at(GAP), middle(p.line, y), p.line) }
        if (s.sets.isNotEmpty()) p.sets(canvas, s, cardW - pad, y, p.at(SET_W), g.live)
    }

    private fun drawTile(canvas: Canvas, it: Item.OfEntry) {
        val crest = t.dpf(SportsSizes.TILE_CREST)
        val two = lines[1] != null
        val all = crest + t.dpf(TILE_GAP) + p.tile.textSize * LINE * (if (two) 2 else 1)
        var y = (height - all) / 2f
        val x = (cardW - crest) / 2f
        if (it.entry.team != null) one.draw(canvas, x, y, crest, p)
        else look.draw(canvas, it.entry.league.sport.icon(), x + crest * ICON_IN, y + crest * ICON_IN, crest * (1 - 2 * ICON_IN), t.accentInk)
        y += crest + t.dpf(TILE_GAP) + p.tile.textSize * LINE / 2f
        for (i in 0..1) lines[i]?.let { l ->
            canvas.drawText(l, 0, l.length, (cardW - p.tile.measureText(l, 0, l.length)) / 2f, middle(p.tile, y), p.tile)
            y += p.tile.textSize * LINE
        }
        if (it.followed) {
            val s = t.dpf(STAR)
            look.draw(canvas, R.drawable.ic_star_filled, cardW - s - t.dpf(STAR_IN), t.dpf(STAR_IN), s, t.accentInk)
        }
    }

    private fun drawChannel(canvas: Canvas, it: Item.OfChannel) {
        val top = t.dpf(PLATE_TOP)
        val w = t.dpf(SportsSizes.PLATE_W)
        val h = t.dpf(SportsSizes.PLATE_H)
        val logo = it.logo?.takeIf { url -> url.isNotEmpty() && !look.logos.missing(url) }?.let { url -> look.logos.get(url) }
        p.plates.draw(canvas, logo, pad, top, pad + w, top + h)
        val x = pad + w + t.dpf(PLATE_GAP)
        val y = top + h / 2f
        val more = lines[1]
        val name = if (short) p.name else p.tile
        val half = if (more == null) 0f else p.tile.textSize * LINE / 2f
        lines[0]?.let { l -> canvas.drawText(l, 0, l.length, x, middle(name, y - half), name) }
        more?.let { l -> canvas.drawText(l, 0, l.length, x, middle(name, y + half), name) }
        // What's on it; under the reason it's there, that and where it is.
        val last = height - t.dpf(LINE_ON)
        val on = if (it.reason.isEmpty()) last else last - t.dpf(LINE_REASON)
        var from = pad
        if (it.reason.isNotEmpty()) {
            p.reason.color = t.accentInk
            canvas.drawText(it.reason, from, middle(p.reason, on), p.reason)
            from += p.reason.measureText(it.reason) + t.dpf(TAG_GAP)
            lines[3]?.let { l -> canvas.drawText(l, 0, l.length, pad, middle(p.tag, last), p.tag) }
        }
        lines[2]?.let { l -> canvas.drawText(l, 0, l.length, from, middle(p.tag, on), p.tag) }
    }

    private fun drawAct(canvas: Canvas, what: Item.What) {
        val s = t.dpf(ACT_ICON)
        val words = lines[0] ?: return
        val all = s + t.dpf(TILE_GAP) + p.tile.textSize * LINE
        val y = (height - all) / 2f
        look.draw(canvas, if (what == Item.What.SEARCH) R.drawable.ic_search_rail else R.drawable.ic_add, (cardW - s) / 2f, y, s, t.text)
        val x = (cardW - p.tile.measureText(words, 0, words.length)) / 2f
        canvas.drawText(words, 0, words.length, x, middle(p.tile, y + s + t.dpf(TILE_GAP) + p.tile.textSize * LINE / 2f), p.tile)
    }

    /** What a screen reader says of it. */
    private fun describe(item: Item): String = when (item) {
        is Item.OfGame -> item.game.let { g ->
            val sides = if (g.first.score != null) "${g.first.name} ${g.first.score}, ${g.second.name} ${g.second.score}" else GameWords.versus(g)
            "$sides, ${if (live) "Live, " else ""}${look.state(g)}"
        }
        is Item.OfEntry -> if (item.all) "$SEE_ALL, ${item.entry.name}" else item.entry.team?.name ?: item.entry.name
        is Item.OfChannel -> GameWords.join(item.name, item.reason, item.on, item.where)
        is Item.Act -> item.what.label
    }

    companion object {
        /** [name] on one line, or two, as the first of [lines]; the second is cut [at] its middle or end when it's still too long. */
        fun inTwo(name: String, paint: TextPaint, room: Float, at: TextUtils.TruncateAt, lines: Array<CharSequence?>) {
            val n = paint.breakText(name, true, room, null)
            val space = if (n < name.length) name.lastIndexOf(' ', n) else -1
            lines[0] = if (n >= name.length) name else if (space > 0) name.substring(0, space) else TextUtils.ellipsize(name, paint, room, at)
            lines[1] = if (space > 0) TextUtils.ellipsize(name.substring(space + 1), paint, room, at) else null
        }

        const val LIVE = "LIVE"
        private const val SEE_ALL = app.fireplayer.vod.ui.VodSizes.SEE_ALL
        private const val GAP = 9f
        private const val TAG_GAP = 10f
        private const val TAG_LEAST = 26f

        // A game's card, as the large one has it ([SportsPaints.at]).
        private const val GAME_PAD = 13f
        private const val CREST = 52f
        private const val CREST_X = 57f
        private const val CREST_Y = 55f
        /** A name under its crest stays this far from the card's edge. */
        private const val NAME_IN = 8f
        private const val LINE_ABOUT = 14f
        private const val LINE_NAME = 95f
        private const val LINE_STATE = 124f
        private const val SCORE_GAP = 8f
        private const val PILL_H = 16f
        private const val PILL_PAD = 6f
        private const val LIVE_GAP = 7f
        private const val PLAYER_ONE = 44f
        private const val PLAYER_TWO = 77f
        private const val FLAG = 22f
        /** One set's column: its games, and a tiebreak's points. */
        private const val SET_W = 18f
        /** Room for the ball by the name of who serves. */
        private const val BALL_ROOM = 10f

        private const val TILE_PAD = 8f
        private const val TILE_GAP = 9f
        private const val LINE = 1.2f
        private const val ICON_IN = 0.1f
        private const val STAR = 14f
        private const val STAR_IN = 8f
        private const val PLATE_TOP = 13f
        private const val PLATE_GAP = 11f
        private const val LINE_ON = 16f
        private const val LINE_REASON = 19f
        private const val ACT_ICON = 22f
    }
}
