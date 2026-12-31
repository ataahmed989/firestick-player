package app.fireplayer.sports.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import app.fireplayer.R
import app.fireplayer.live.ChannelKey
import app.fireplayer.live.GuideScope
import app.fireplayer.live.ui.LaunchList
import app.fireplayer.live.ui.LogoCache
import app.fireplayer.live.ui.PipRules
import app.fireplayer.shell.HeaderClock
import app.fireplayer.shell.Tokens
import app.fireplayer.sports.ChannelFinder
import app.fireplayer.sports.Entry
import app.fireplayer.sports.Game
import app.fireplayer.sports.GameWords
import app.fireplayer.sports.League
import app.fireplayer.sports.SportsChoice
import app.fireplayer.sports.SportsFeed
import app.fireplayer.sports.SportsHub
import app.fireplayer.sports.Team
import app.fireplayer.sports.TeamColors
import app.fireplayer.sports.ui.SportsTrail.OfEntry
import app.fireplayer.sports.ui.SportsTrail.OfGame
import app.fireplayer.sports.ui.SportsTrail.OfTab
import app.fireplayer.sports.ui.SportsTrail.Screen
import app.fireplayer.sports.ui.SportsTrail.Tab
import app.fireplayer.ui.Buttons
import app.fireplayer.ui.Glass
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.Perf
import app.fireplayer.ui.Spring
import app.fireplayer.vod.ui.CardLogos
import app.fireplayer.vod.ui.ClockLook
import app.fireplayer.vod.ui.HeaderArt
import app.fireplayer.vod.ui.PipBox
import app.fireplayer.vod.ui.PipHolder
import app.fireplayer.vod.ui.RowMath
import app.fireplayer.vod.ui.VodSizes
import java.util.TimeZone

/**
 * The Sports page, in the film pages' frame: at the top Sports' name, its tabs (All Teams, My Teams, Results) and
 * settings; the scoreboard ([SportsHero]) of the game chosen; its rows ([SportsRow]) under it. A game, a team, a player
 * or a competition opens in the same frame over the tab, Back going back page by page to the card it came from
 * ([SportsTrail]). A game's page has the channels that may show it; only choosing one of those starts anything.
 *
 * The scoreboard holds still and the rows glide under it, so the live picture in the corner is never covered: with it
 * there the scoreboard's words end beside it and the rows begin under it ([lay]).
 *
 * Games are read only while the page is in front and the app on screen ([run]); a new score changes the cards it's on,
 * in place. While the viewer is on a row, its games stay where they are: what's new comes after them, and all find
 * their order again once they leave it.
 */
class SportsPage(private val ctx: Context, private val host: Host, private val trail: SportsTrail) : PipHolder, SportsRow.Listener {

    /** What the shell gives the page (the same calls as the film pages', where they're the same). */
    interface Host {
        val tokens: Tokens
        fun focusRail()
        /** Plays [key] on Live TV; [launch]: the channels it was chosen among; [from]: the guide's list it's of, if one. */
        fun openLiveResult(key: ChannelKey, at: Long?, launch: LaunchList?, from: GuideScope?)
        /** Live TV search with [words] in it. */
        fun searchChannels(words: String)
        /** One of the Sports windows over the page. */
        fun openSports(ask: SportsWindows.Ask)
        /** Back from a game opened from search. */
        fun leaveSports()
        fun pipButton(button: PipRules.Button)
        fun pipMoved()
        fun pipStripShown()
        /** The live picture is waiting for its stream: what can wait does. */
        fun liveBusy(): Boolean
    }

    private val t = host.tokens
    private val hub = SportsHub.get(ctx)
    private val main = Handler(Looper.getMainLooper())
    val root = FrameLayout(ctx)

    private val logos = LogoCache(t.dp(SportsHero.PLATE_W)) { _, loaded -> if (loaded) main.post(redraw) }
    private val look = SportsLook(ctx, SportsPaints(t, ctx.resources.displayMetrics.scaledDensity), logos)
    /** The banner's art, behind everything on the page; what it shows (null: nothing), and the wait for it ([paint]). */
    private val art = HeaderArt(ctx, HeaderArt.ArtSpec.HERO)
    private var painted: TeamArt.Of? = null
    private val artNow: Runnable = Runnable { paint(now = true) }
    private val spot = RectF()
    private val hero = SportsHero(ctx, look)
    /** The rows' room: what scrolls up past its top is cut there, for the scoreboard and the picture in the corner are above it. */
    private val viewport = object : FrameLayout(ctx) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            clipBounds = Rect(0, 0, w, h)
        }
    }
    private val list = SportsList(ctx)
    private val spareRows = ArrayList<SportsRow>()
    private val scroll = Spring(VodSizes.PAGE_OMEGA, VodSizes.PAGE_SETTLE, "sports scroll") { list.translationY = -it }

    private val top = LinearLayout(ctx)
    private val pills = Tab.entries.map { Buttons.textPill(ctx, t, it.label, SportsSizes.TAB, SportsSizes.TAB_PAD, 0f) }
    private val gear = Buttons.RoundButton(ctx, t, SportsSizes.TAB_H, SportsSizes.TAB_ICON, matte = true).apply { set(R.drawable.ic_settings, "Sports settings") }
    /** The top line's buttons, left to right. */
    private val tops: List<View> = pills + gear.button
    /** A team's, player's or competition's page. */
    private val follow = Buttons.ActionPill(
        ctx, t,
        Buttons.PillSpec(
            height = VodSizes.HEADER_BUTTON_H, pad = VodSizes.HEADER_BUTTON_PAD, text = VodSizes.HEADER_BUTTON,
            icon = VodSizes.HEADER_BUTTON_ICON, iconGap = VodSizes.HEADER_BUTTON_ICON_GAP,
        ),
    )
    private val empty = LinearLayout(ctx)
    private val emptyText = t.label(ctx, VodSizes.EMPTY).apply { maxLines = 3; gravity = Gravity.CENTER }
    private val emptyButton = Buttons.textPill(ctx, t, "", VodSizes.TRY_AGAIN, VodSizes.TRY_PAD_X, VodSizes.TRY_PAD_Y)
    private var onEmpty: () -> Unit = {}
    private val clock = t.label(ctx, VodSizes.CLOCK)
    private val clockPill = FrameLayout(ctx)
    private val notice = t.label(ctx, VodSizes.NOTICE).apply { maxLines = 2 }
    private val box = PipBox(ctx, t)
    /** Holds focus for a moment while the page changes under it, so it can't fall anywhere else. */
    private val between = View(ctx).apply { isFocusable = true; if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false }

    private var shown = false
    private var started = false
    private var running = false
    private var released = false
    /** The viewer has pressed something on the page they're on: from then on nothing moves under them. */
    private var moved = false
    /** Focus was asked for before there was a card to take it. */
    private var pending = false
    private var okDown: View? = null
    private var backDown = false

    // What's read for the page the viewer is on.
    private val asks = ArrayList<SportsFeed.Ask?>()
    private var search: CancellationSignal? = null
    private var recentRead: CancellationSignal? = null
    private var recent: List<Item> = emptyList()
    /** Teams' whole seasons, by [Team.key]: those followed, and the one looked at. */
    private val seasons = HashMap<String, List<Game>>()
    private var past: List<Game> = emptyList()
    private var pastAsked = false
    private var teams: List<Team> = emptyList()
    private var channels: List<Item> = emptyList()
    private var looking = false
    private var tick = 0

    private val rows: List<SportsRow> get() = list.rows
    override val across: Int get() = (root.width.takeIf { it > 0 } ?: t.dp(VodSizes.SCREEN_W - VodSizes.RAIL)) - t.dp(VodSizes.PAGE_X)

    init {
        ImageLoader.init(ctx)
        for (g in listOf(root, top, list, empty)) {
            g.clipChildren = false
            g.clipToPadding = false
        }
        val pageX = t.dp(VodSizes.PAGE_X)
        val wide = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        root.addView(art, FrameLayout.LayoutParams(wide, t.dp(VodSizes.heroH())))
        root.addView(between, FrameLayout.LayoutParams(1, 1))
        root.addView(hero, FrameLayout.LayoutParams(wide, t.dp(SportsSizes.HERO_H)).apply { leftMargin = pageX; topMargin = t.dp(VodSizes.VIEWPORT_TOP) })
        viewport.clipChildren = false
        viewport.addView(list, FrameLayout.LayoutParams(wide, wrap))
        root.addView(viewport, FrameLayout.LayoutParams(wide, wide))

        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        CardLogos.sports(ctx, t.dp(VodSizes.NAME_LOGO_W), t.dp(VodSizes.NAME_LOGO_H))?.let { b ->
            top.addView(ImageView(ctx).apply { setImageBitmap(b); contentDescription = "Sports" }, LinearLayout.LayoutParams(b.width, b.height).apply { rightMargin = t.dp(SportsSizes.TAB_FIRST) })
        }
        pills.forEachIndexed { i, pill ->
            top.addView(pill, LinearLayout.LayoutParams(wrap, t.dp(SportsSizes.TAB_H)).apply { rightMargin = t.dp(SportsSizes.TAB_SPACE) })
            Tokens.focusEffect(pill, Tokens.GROW_PILL, null)
            pill.setOnKeyListener { v, code, event -> onTop(i, v, code, event) }
        }
        // Its name hangs under it, drawn over the gap.
        top.addView(gear, LinearLayout.LayoutParams(wrap, t.dp(SportsSizes.TAB_H)))
        gear.button.setOnKeyListener { v, code, event -> onTop(pills.size, v, code, event) }
        root.addView(top, FrameLayout.LayoutParams(wrap, t.dp(SportsSizes.TAB_H)).apply { leftMargin = pageX; topMargin = t.dp(SportsSizes.TAB_TOP) })

        Tokens.focusEffect(follow, Tokens.GROW_PILL, null)
        follow.setOnKeyListener { v, code, event -> onFollow(v, code, event) }
        root.addView(follow, FrameLayout.LayoutParams(wrap, t.dp(VodSizes.HEADER_BUTTON_H)).apply {
            leftMargin = pageX + t.dp(SportsHero.SUBJECT_X)
            topMargin = t.dp(VodSizes.VIEWPORT_TOP + SportsHero.BUTTON_TOP)
        })

        empty.orientation = LinearLayout.VERTICAL
        empty.gravity = Gravity.CENTER
        empty.addView(emptyText, LinearLayout.LayoutParams(wrap, wrap))
        empty.addView(emptyButton, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = t.dp(VodSizes.TRY_GAP); gravity = Gravity.CENTER_HORIZONTAL })
        empty.visibility = View.GONE
        Tokens.focusEffect(emptyButton, Tokens.GROW_PILL, null)
        emptyButton.setOnKeyListener { v, code, event -> onEmptyKey(v, code, event) }
        root.addView(empty, FrameLayout.LayoutParams(wide, wide))

        box.visibility = View.INVISIBLE
        box.attachTo(root, FrameLayout.LayoutParams(t.dp(VodSizes.windowW(pip = true)), t.dp(VodSizes.HEADER_H)).apply {
            leftMargin = t.dp(VodSizes.windowX(pip = true))
            topMargin = t.dp(VodSizes.VIEWPORT_TOP)
        })
        box.onButton = { host.pipButton(it) }
        box.onOut = { step -> if (step == PipRules.Step.OutDown) focusRows() || focusBack() else focusBack() }
        box.onStripShown = { host.pipStripShown() }

        clock.gravity = Gravity.CENTER
        clock.setTextColor(t.text)
        clockPill.addView(clock, FrameLayout.LayoutParams(wide, wrap, Gravity.CENTER))
        val clockW = clock.paint.measureText(VodSizes.CLOCK_WIDEST).toInt() + 2 * t.dp(VodSizes.CLOCK_PILL_PAD_X)
        root.addView(clockPill, FrameLayout.LayoutParams(clockW, t.dp(VodSizes.CLOCK_PILL_H), Gravity.TOP or Gravity.END).apply {
            topMargin = t.dp(VodSizes.CLOCK_PILL_TOP)
            rightMargin = t.dp(VodSizes.RIGHT_MARGIN)
        })
        notice.setPadding(t.dp(VodSizes.NOTICE_PAD_X), t.dp(VodSizes.NOTICE_PAD_Y), t.dp(VodSizes.NOTICE_PAD_X), t.dp(VodSizes.NOTICE_PAD_Y))
        notice.visibility = View.GONE
        root.addView(notice, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = t.dp(VodSizes.NOTICE_BOTTOM) })
        root.visibility = View.INVISIBLE
        applyLook()
        lay()
    }

    // ---- The page's life ------------------------------------------------------------------------------------------------

    fun show() {
        if (released || shown) return
        shown = true
        root.visibility = View.VISIBLE
        enter()
        run()
        syncPip()
    }

    fun hide() {
        if (!shown) return
        shown = false
        pending = false
        backDown = false
        okDown = null
        run()
        syncPip()
        root.visibility = View.INVISIBLE
    }

    fun start() {
        started = true
        run()
    }

    fun stop() {
        started = false
        run()
    }

    fun release() {
        hide()
        released = true
        logos.onChange = null
        logos.clear()
        main.removeCallbacksAndMessages(null)
    }

    /** Whether the page is in front of the viewer now: only then is anything read, refreshed or decoded. */
    private fun run() {
        val now = shown && started && !released
        if (now == running) return
        running = now
        if (now) {
            hub.feed.listener = { later() }
            hub.feed.settled = null
            hub.feed.hold = host::liveBusy
            hub.calm(pipOn)
            want()
            read()
            rebuild()
            minute()
        } else {
            main.removeCallbacks(rebuild)
            main.removeCallbacks(minute)
            drop()
            hub.feed.listener = null
            hub.feed.rest()
            hub.calm(false)
            scroll.snap(scroll.target)
            for (r in rows) {
                r.settle()
                r.wake(on = false, pictures = false)
            }
            hero.pictures(false)
            main.removeCallbacks(artNow)
            art.release()
            painted = null
            logos.clear()
        }
    }

    /** Whatever was asked for this page only isn't waited for any more. */
    private fun drop() {
        asks.forEach { it?.cancel() }
        asks.clear()
        search?.cancel()
        search = null
        recentRead?.cancel()
        recentRead = null
        pastAsked = false
    }

    /** The games this page is of are kept good while it shows. */
    private fun want() {
        val c = hub.choice
        val on = when (val s = trail.here) {
            is OfTab -> return hub.feed.want(c.needed, c.wide)
            is OfEntry -> s.entry.league
            is OfGame -> s.game.league
        }
        hub.feed.want(setOf(on), c.wide.filterTo(HashSet()) { it == on })
    }

    /** What the page shows beside the boards. */
    private fun read() {
        when (val s = trail.here) {
            is OfTab -> {
                if (s.tab == Tab.ALL) readRecent() else readSeasons(hub.choice.follows.filter { !it.league.tennis }.take(MOST_SEASONS))
            }
            is OfEntry -> if (s.entry.team != null && !s.entry.league.tennis) readSeason(s.entry) else {
                if (s.entry.team == null && s.entry.league.everyone == 0) asks += hub.feed.teams(s.entry.league) { got, _ -> if (got != null) { teams = got; later() } }
                readPast(s.entry.league)
            }
            is OfGame -> {
                if (s.game.cup.isNotEmpty()) readSeason(ofFirst(s.game))
                findChannels(latest(s.game))
            }
        }
    }

    private fun ofFirst(g: Game) = g.first.takeIf { it.known }.let { it ?: g.second }.let { Entry(g.league, Team.of(g.league, it)) }

    private fun readSeason(e: Entry, then: () -> Unit = {}) {
        val team = e.team ?: return then()
        var first = true
        asks += hub.feed.schedule(e.league, team) { games, _ ->
            if (games != null) {
                seasons[team.key] = games
                later()
            }
            if (first) then()
            first = false
        }
    }

    /** One after another: a page of someone who follows many teams doesn't ask for all at once. */
    private fun readSeasons(of: List<Entry>) {
        if (of.isNotEmpty()) readSeason(of[0]) { readSeasons(of.drop(1)) }
    }

    /** Known where to look once the competition's first page is in: tried again as its games come. */
    private fun readPast(league: League) {
        if (pastAsked) return
        val ask = hub.feed.past(league) { games, _ -> if (games != null) { past = games; later() } } ?: return
        pastAsked = true
        asks += ask
    }

    private fun readRecent() {
        recentRead?.cancel()
        recentRead = hub.recent { got ->
            recent = got.map { r -> Item.OfChannel(r.channel.key, r.channel.name, r.channel.logo, r.on ?: "No guide for now") }
            later()
        }
    }

    /** Channels that may show [g], from what's on the TV: none is tuned, or asked anything. */
    private fun findChannels(g: Game) {
        if (g.over) return
        search?.cancel()
        looking = true
        search = hub.find(g) { found, done ->
            // Found by name already, all of them come once the guide has been looked through.
            channels = found.map(::card)
            looking = !done
            later()
        }
    }

    private fun card(f: ChannelFinder.Found) = Item.OfChannel(f.key, f.name, f.logo, f.evidence.programme.orEmpty(), f.evidence.why.words, f.where)

    /** Every minute on the minute: the clock, and what's said by it. */
    private val minute: Runnable = Runnable { minute() }

    private fun minute() {
        val now = System.currentTimeMillis()
        clock.text = HeaderClock.text(ctx, now)
        main.removeCallbacks(minute)
        main.postDelayed(minute, MINUTE - now % MINUTE + 50)
        // A cup's game is on no competition's board: its club's own list says how it stands.
        val s = trail.here
        if (tick++ > 0) when {
            s is OfGame && s.game.cup.isNotEmpty() && latest(s.game).live -> readSeason(ofFirst(s.game))
            s is OfEntry && s.entry.team != null && seasons[s.entry.team.key].orEmpty().any { it.live } -> readSeason(s.entry)
        }
        later()
    }

    // ---- What it shows --------------------------------------------------------------------------------------------------

    private val rebuild: Runnable = Runnable { rebuildWhenStill() }
    private var asked = 0L

    /** The page is filled again shortly: news that comes together changes it once, and never in the middle of a move. */
    private fun later() {
        if (!running || asked != 0L) return
        asked = SystemClock.uptimeMillis()
        main.postDelayed(rebuild, TOGETHER)
    }

    private fun rebuildWhenStill() {
        val waited = SystemClock.uptimeMillis() - asked
        if ((scroll.moving || rows.any { it.moving }) && waited < LONGEST_WAIT) {
            main.postDelayed(rebuild, TOGETHER)
            return
        }
        rebuild()
    }

    private val redraw: Runnable = Runnable {
        hero.invalidate()
        for (r in rows) r.redraw()
    }

    private fun latest(g: Game): Game = hub.feed.games(g.league).firstOrNull { it.id == g.id }
        ?: seasons.values.firstNotNullOfOrNull { s -> s.firstOrNull { it.id == g.id } } ?: past.firstOrNull { it.id == g.id } ?: g

    private fun rebuild() = Perf.trace("sports rebuild") {
        main.removeCallbacks(rebuild)
        asked = 0
        if (running) fill()
    }

    private fun fill() {
        val now = System.currentTimeMillis()
        val choice = hub.choice
        val here = trail.here
        look.at(now, stale(choice, here))
        val screens = SportsScreens(choice, hub.feed::games, now, TimeZone.getDefault())
        val own = { choice.follows.mapNotNull { seasons[it.key] }.flatten() }
        val models = when (here) {
            is OfTab -> when (here.tab) {
                Tab.ALL -> screens.all(recent)
                Tab.MINE -> screens.mine(own())
                Tab.RESULTS -> screens.results(own())
            }
            is OfEntry -> {
                readPastOf(here.entry)
                when {
                    here.entry.team == null -> screens.league(here.entry.league, past, teams)
                    here.entry.league.tennis -> screens.entry(here.entry, past)
                    else -> screens.entry(here.entry, seasons[here.entry.team.key].orEmpty())
                }
            }
            is OfGame -> screens.game(latest(here.game), channels, looking)
        }
        arrange(models)
        showEmpty(here, choice)
        showHero()
        if (here is OfEntry) follow.set(if (choice.follows(here.entry)) "Following" else "Follow", if (choice.follows(here.entry)) R.drawable.ic_star_filled else R.drawable.ic_star)
    }

    private fun readPastOf(e: Entry) {
        if (e.team == null || e.league.tennis) readPast(e.league)
    }

    private fun stale(choice: SportsChoice, here: Screen): Map<League, Long> {
        val of = when (here) {
            is OfTab -> choice.needed
            is OfEntry -> choice.needed + here.entry.league
            is OfGame -> setOf(here.game.league)
        }
        val out = HashMap<League, Long>()
        for (l in of) hub.feed.status(l).asOf?.let { out[l] = it }
        return out
    }

    /** The rows are now [models]: each keeps its view, the one the viewer is on its place on screen. */
    private fun arrange(models: List<RowModel>) {
        val on = rows.indexOfFirst { it.hasFocus() }
        val next = if (on >= 0 && moved) held(models, on) else models
        val had = HashMap<String, SportsRow>()
        for (r in rows) had[r.model.id] = r
        val gone = ArrayList<SportsRow>()
        val ids = next.mapTo(HashSet()) { it.id }
        for (r in rows) if (r.model.id !in ids) gone += r
        // Focus on a card that goes waits here, never falls anywhere.
        if (on >= 0 && rows[on] in gone) between.requestFocus()
        var changed = false
        val out = next.map { m ->
            val r = had[m.id] ?: gone.pop() ?: spareRows.pop() ?: SportsRow(ctx, look, this)
            if (r.show(m)) changed = true
            r
        }
        for (r in gone) {
            r.wake(on = false, pictures = false)
            spareRows += r
        }
        if (changed || out != rows) list.arrange(out)
        settle(on)
    }

    /**
     * The row the viewer is on ([on]) as they have it: its games in their places, each as it stands now, what's new
     * after them. One that has nothing any more stays until they leave it.
     */
    private fun held(models: List<RowModel>, on: Int): List<RowModel> {
        val row = rows[on].model
        if (row.items.none { it is Item.OfGame }) return models
        val at = models.indexOfFirst { it.id == row.id }
        val kept = row.held(models.getOrNull(at), ::latest)
        return models.toMutableList().also { if (at >= 0) it[at] = kept else it.add(on.coerceAtMost(it.size), kept) }
    }

    /** After the rows changed: the page at the row chosen, and focus where it belongs. */
    private fun settle(on: Int) {
        val here = trail.here
        if (rows.isEmpty()) {
            scroll.snap(0f)
            return
        }
        // Until something's pressed the page stands where it was left, or at its first row's first card, whatever comes in when.
        val at = if (moved) current() else rows.indexOfFirst { it.model.id == here.row }.coerceAtLeast(0)
        if (!moved) rows[at].let { r -> r.choose(here.card?.takeIf { r.model.id == here.row } ?: r.model.items[0].key) }
        val wanted = pending || on >= 0 || between.isFocused
        val to = target(at)
        if (scroll.target != to || scroll.moving) scroll.snap(to)
        wake(at)
        if (wanted && root.findFocus().let { it == null || it === between || !moved || pending }) {
            quietly { rows[at].focusChosen() }
            pending = false
        }
    }

    /** The row the viewer is on, or was on last. */
    private fun current(): Int = rows.indexOfFirst { it.hasFocus() }.takeIf { it >= 0 }
        ?: rows.indexOfFirst { it.model.id == trail.here.row }.coerceAtLeast(0)

    private fun viewH(): Float = root.height.takeIf { it > 0 }.let { it?.toFloat() ?: t.dpf(VodSizes.SCREEN_H) } - rowsTop()

    private fun target(i: Int): Float =
        RowMath.pageTarget(i, 0, rows[i].shownHeight, viewH(), list.total.toFloat()) { list.top(it).toFloat() }

    /** The rows in sight with row [at] chosen, those passed on the way there and the next one have their cards. */
    private fun wake(at: Int) {
        val to = target(at)
        val from = minOf(to, scroll.value)
        val end = maxOf(to, scroll.value) + viewH()
        for ((i, r) in rows.withIndex()) {
            val top = list.top(i).toFloat()
            val bottom = top + r.bandHeight
            val seen = bottom > from && top < end
            r.wake(on = seen || i in at - 1..at + 2, pictures = seen || i == at - 1 || i == at + 1)
        }
    }

    /** Focus put somewhere by the page itself: not a move of the viewer's, whose place stays as it was. */
    private var quiet = false

    private inline fun quietly(run: () -> Unit) {
        quiet = true
        run()
        quiet = false
    }

    private fun showHero() {
        val here = trail.here
        hero.show(
            when (here) {
                is OfTab -> rows.getOrNull(current())?.item
                is OfEntry -> Item.OfEntry(here.entry)
                is OfGame -> Item.OfGame(latest(here.game), mixed = true)
            },
        )
        paint(now = painted == null || trail.here !is OfTab)
    }

    // ---- The banner's art -----------------------------------------------------------------------------------------------

    /**
     * The art and the two large crests of what the banner shows: at once, or once the viewer has stayed on it a moment,
     * so nothing is made or read for what a held key passes.
     */
    private fun paint(now: Boolean) {
        main.removeCallbacks(artNow)
        if (!running) return
        if (!now) {
            main.postDelayed(artNow, ART_WAIT)
            return
        }
        hero.settle()
        val next = when (val item = hero.item) {
            is Item.OfGame -> TeamArt.Of(TeamColors.of(item.game), pipOn, crests = !pipOn && !item.game.league.tennis)
            is Item.OfEntry -> colorsOf(item.entry)?.let { TeamArt.Of(it, pipOn, crests = false, up = if (trail.here is OfEntry) SportsSizes.rowsUp(pipOn) else 0f) }
            else -> null
        }
        if (next == painted) return
        painted = next
        art.setImage(if (next == null) CLEAR else TeamArt.bitmap(next), fromMemory = false)
    }

    /** A team's two colours: its own, or as a game of its has them; null when none are known. */
    private fun colorsOf(e: Entry): TeamColors.Pair? {
        val team = e.team?.takeIf { !e.league.tennis } ?: return null
        if (team.color != 0) return TeamColors.of(team.color, team.other)
        val side = (seasons[team.key].orEmpty().asSequence() + hub.feed.games(e.league)).mapNotNull { it.sideOf(team.key) }.firstOrNull { it.color != 0 }
        return side?.let { TeamColors.of(it.color, it.other) }
    }

    /** The art leaves the live picture's place clear: the picture is behind the window. */
    private fun holeArt() = art.setHole(if (pipSpotNow(spot)) spot else null, if (pipOn) pipRadius() else 0f, 0f)

    /** Nothing to list: why, and what to do about it. */
    private fun showEmpty(here: Screen, choice: SportsChoice) {
        if (rows.isNotEmpty()) {
            if (empty.visibility != View.GONE) {
                if (emptyButton.isFocused) pending = !rows[current()].focusChosen()
                empty.visibility = View.GONE
            }
            return
        }
        val tab = (here as? OfTab)?.tab
        val waiting = choice.needed.any { hub.feed.status(it).loading }
        val failed = choice.needed.isNotEmpty() && choice.needed.all { hub.feed.status(it).asOf != null }
        val (text, label, act) = when {
            choice.needed.isEmpty() -> Triple("Choose your sports, and the teams and players to follow", "Choose sports") { host.openSports(SportsWindows.Ask.START) }
            tab == Tab.MINE && choice.follows.isEmpty() && choice.whole.isEmpty() -> Triple("Games of the teams and players you follow show here", "Choose teams") { host.openSports(SportsWindows.Ask.TEAMS) }
            waiting -> Triple("Loading games…", "", {})
            failed -> Triple("Couldn't load games", "Try again") { hub.feed.again() }
            tab == Tab.RESULTS -> Triple("No results in the last days", "", {})
            else -> Triple("No games in the next days", "Choose sports") { host.openSports(SportsWindows.Ask.SETTINGS) }
        }
        emptyText.text = text
        onEmpty = act
        if (label.isNotEmpty()) emptyButton.text = label
        val was = emptyButton.isFocused
        if (label.isEmpty() && was) tops[trail.tab.ordinal].requestFocus()
        emptyButton.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
        empty.visibility = View.VISIBLE
        if (label.isNotEmpty() && (pending || between.isFocused)) {
            pending = false
            emptyButton.requestFocus()
        } else if (between.isFocused) {
            pending = true
            tops[trail.tab.ordinal].requestFocus()
        }
    }

    // ---- From page to page ----------------------------------------------------------------------------------------------

    /** The page the viewer is on now takes the frame: its own buttons and room, and what it's of is asked for. */
    private fun enter() {
        val here = trail.here
        moved = false
        channels = emptyList()
        looking = false
        past = emptyList()
        teams = emptyList()
        top.visibility = if (here is OfTab) View.VISIBLE else View.INVISIBLE
        for ((i, p) in pills.withIndex()) p.isSelected = i == trail.tab.ordinal
        follow.visibility = if (here is OfEntry) View.VISIBLE else View.GONE
        hero.buttons = here is OfEntry
        lay()
    }

    /** To the page the trail says, from another: focus comes along when the page has it. */
    private fun go(focus: Boolean) {
        val had = root.hasFocus()
        if (focus && had) between.requestFocus()
        drop()
        // Another page's rows: none of its cards stay for this one.
        for (r in rows) r.wake(on = false, pictures = false)
        enter()
        want()
        read()
        rebuild()
        // Nothing to go to yet: the page's own button, till its rows come.
        if (between.isFocused) {
            pending = true
            if (!focusTop()) focusBack()
        }
    }

    private fun open(item: Item) {
        when (item) {
            is Item.OfGame -> trail.open(OfGame(item.game))
            is Item.OfEntry -> {
                hub.change { it.saw(item.entry) }
                trail.open(OfEntry(item.entry))
            }
            is Item.OfChannel -> return play(item)
            is Item.Act -> return when (item.what) {
                Item.What.CHOOSE -> host.openSports(SportsWindows.Ask.TEAMS)
                Item.What.SEARCH -> host.searchChannels((trail.here as? OfGame)?.game?.let(::wordsFor).orEmpty())
            }
        }
        go(focus = true)
    }

    /** What to look for by hand: the side at home, the name most channels have. */
    private fun wordsFor(g: Game): String = listOf(g.home, g.away).firstOrNull { it.known }?.short ?: g.competition

    /** A channel chosen: a game's channels are the ones to switch among; a recent one is of the viewer's own group. */
    private fun play(c: Item.OfChannel) {
        val g = (trail.here as? OfGame)?.game
        if (g == null) return host.openLiveResult(c.channel, null, null, GuideScope.Saved(hub.choice.group))
        val keys = channels.mapNotNull { (it as? Item.OfChannel)?.channel }
        host.openLiveResult(c.channel, null, LaunchList.of(look.list(latest(g)), keys, c.channel, LaunchList.Source.GAME), null)
    }

    /** The viewer changed what they follow or see, in the settings. */
    fun chosen() {
        if (!running) return
        want()
        drop()
        read()
        rebuild()
    }

    // ---- Focus and keys -------------------------------------------------------------------------------------------------

    fun takeFocus() {
        if (!shown) return
        if (focusRows() || (empty.visibility == View.VISIBLE && emptyButton.visibility == View.VISIBLE && emptyButton.requestFocus())) return
        pending = true
        focusTop()
    }

    /** To the row the viewer was on. */
    private fun focusRows(): Boolean {
        val at = rows.indices.firstOrNull { it == current() } ?: return false
        var done = false
        quietly { done = rows[at].focusChosen() }
        return done
    }

    /** To the page's own button: the tab's, or Follow. */
    private fun focusTop(): Boolean = when {
        top.visibility == View.VISIBLE -> tops[trail.tab.ordinal].requestFocus()
        follow.visibility == View.VISIBLE -> follow.requestFocus()
        else -> false
    }

    private var pipFrom: View? = null

    private fun focusPip(): Boolean {
        if (!pipOn || box.visibility != View.VISIBLE) return false
        val from = root.findFocus()
        if (!box.takeFocus()) return false
        if (from != null && !box.owns(from)) pipFrom = from
        return true
    }

    /** From the picture's strip to where focus was, else into the page. */
    private fun focusBack(): Boolean {
        val from = pipFrom?.takeIf { it.isShown && it.isFocusable }
        pipFrom = null
        return from?.requestFocus() == true || focusRows() || focusTop() || (emptyButton.isShown && emptyButton.requestFocus())
    }

    override fun onChosen(row: SportsRow, item: Item) {
        pending = false
        val here = trail.here
        if (!quiet || moved) stand(row, item)
        val at = rows.indexOf(row)
        if (at < 0) return
        wake(at)
        val to = target(at)
        if (quiet) scroll.snap(to) else scroll.glideTo(to)
        if (here is OfTab) {
            hero.show(item)
            paint(now = false)
        }
    }

    /** The viewer's place on the page they're on, for Back and for what comes in meanwhile: theirs once they've pressed something. */
    private fun stand(row: SportsRow, item: Item) {
        trail.here.row = row.model.id
        trail.here.card = item.key
    }

    override fun onKey(row: SportsRow, item: Item, keyCode: Int, event: KeyEvent): Boolean {
        if (isOk(keyCode)) return onOk(row, event) {
            val on = row.item ?: item
            stand(row, on)
            open(on)
        }
        if (!isArrow(keyCode)) return false
        okDown = null
        if (event.action != KeyEvent.ACTION_DOWN) return true
        moved = true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> row.step(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!row.step(-1)) host.focusRail()
            KeyEvent.KEYCODE_DPAD_DOWN -> rows.getOrNull(rows.indexOf(row) + 1)?.focusChosen()
            KeyEvent.KEYCODE_DPAD_UP -> rows.indexOf(row).let { i -> if (i > 0) rows[i - 1].focusChosen() else if (!focusTop()) focusPip() }
        }
        return true
    }

    private fun onTop(i: Int, v: View, keyCode: Int, event: KeyEvent): Boolean {
        if (isOk(keyCode)) return onOk(v, event) {
            val tab = Tab.entries.getOrNull(i)
            if (tab == null) host.openSports(SportsWindows.Ask.SETTINGS) else if (tab != trail.tab) {
                trail.pick(tab)
                go(focus = false)
            }
        }
        if (!isArrow(keyCode)) return false
        okDown = null
        if (event.action != KeyEvent.ACTION_DOWN) return true
        pending = false
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (i == 0) host.focusRail() else tops[i - 1].requestFocus()
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (i < tops.size - 1) tops[i + 1].requestFocus() else focusPip()
            KeyEvent.KEYCODE_DPAD_DOWN -> down()
        }
        return true
    }

    /** Down from the page's own buttons. */
    private fun down() {
        if (rows.isNotEmpty()) rows[0].focusChosen() else if (emptyButton.isShown) emptyButton.requestFocus()
    }

    private fun onFollow(v: View, keyCode: Int, event: KeyEvent): Boolean {
        if (isOk(keyCode)) return onOk(v, event) {
            val e = (trail.here as? OfEntry)?.entry ?: return@onOk
            val on = !hub.choice.follows(e)
            hub.change { it.follow(e, on) }
            if (on && !hub.choice.follows(e)) showNotice("You can follow up to ${SportsChoice.MOST_FOLLOWED} teams and players")
            rebuild()
        }
        if (!isArrow(keyCode)) return false
        okDown = null
        if (event.action != KeyEvent.ACTION_DOWN) return true
        pending = false
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> host.focusRail()
            KeyEvent.KEYCODE_DPAD_RIGHT -> focusPip()
            KeyEvent.KEYCODE_DPAD_DOWN -> down()
        }
        return true
    }

    private fun onEmptyKey(v: View, keyCode: Int, event: KeyEvent): Boolean {
        if (isOk(keyCode)) return onOk(v, event) { onEmpty() }
        if (!isArrow(keyCode)) return false
        okDown = null
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> host.focusRail()
            KeyEvent.KEYCODE_DPAD_UP -> focusTop()
            KeyEvent.KEYCODE_DPAD_RIGHT -> focusPip()
        }
        return true
    }

    /** OK acts on its release, and only one that was pressed here. */
    private inline fun onOk(v: View, event: KeyEvent, act: () -> Unit): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) okDown = v
        if (event.action == KeyEvent.ACTION_UP) {
            val mine = okDown === v && !event.isCanceled
            okDown = null
            if (mine) act()
        }
        return true
    }

    private fun isOk(keyCode: Int) = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun isArrow(keyCode: Int) = keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
        keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN

    /** Back: off the picture's strip, then page by page back to the tab; there it's the shell's. On its release. */
    fun dispatchKey(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return false
        val here = trail.here
        if (!backDown && !(pipOn && box.hasFocus()) && here is OfTab) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            backDown = true
        } else if (event.action == KeyEvent.ACTION_UP && backDown) {
            backDown = false
            if (!event.isCanceled) when {
                box.hasFocus() -> focusBack()
                else -> when (trail.back()) {
                    SportsTrail.Back.PAGE -> go(focus = true)
                    SportsTrail.Back.LEAVE -> host.leaveSports()
                    SportsTrail.Back.RAIL -> Unit
                }
            }
        }
        return true
    }

    // ---- The look -------------------------------------------------------------------------------------------------------

    fun applyLook() {
        for (p in pills) {
            Glass.matte(p, Glass.Kind.PILL, R.drawable.bg_pill_matte_solid)
            p.setTextColor(Buttons.toggleColors(ctx))
        }
        gear.applyLook()
        follow.applyLook()
        Glass.background(emptyButton, Glass.Kind.PILL)
        Glass.overlay(notice, Glass.Kind.POPUP)
        ClockLook.apply(clockPill, t)
        box.applyLook()
        for (r in rows) r.redraw()
        hero.applyLook()
    }

    /** Memory is short: only what's on screen keeps its pictures. */
    fun trimImages() {
        if (!running || rows.isEmpty()) return
        val from = scroll.target
        val end = from + viewH()
        for ((i, r) in rows.withIndex()) {
            val seen = list.top(i) + r.bandHeight > from && list.top(i) < end
            if (!seen) r.wake(on = false, pictures = false)
        }
    }

    override fun showNotice(text: String) {
        notice.text = text
        notice.visibility = View.VISIBLE
        main.removeCallbacks(hideNotice)
        main.postDelayed(hideNotice, VodSizes.NOTICE_MS)
    }

    private val hideNotice: Runnable = Runnable { notice.visibility = View.GONE }

    // ---- The live picture in the corner ---------------------------------------------------------------------------------

    private var pipOn = false

    private fun rowsTop(): Int = t.dp(SportsSizes.rowsTop(pipOn, small = trail.here is OfEntry))

    /** The page's room for the page it's on, with the picture beside it or without: at once, nothing fades or slides. */
    private fun lay() {
        val top = rowsTop()
        val heroH = t.dp(SportsSizes.heroH(small = trail.here is OfEntry))
        hero.layoutParams.let { if (it.height != heroH) { it.height = heroH; hero.layoutParams = it } }
        (viewport.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != top) { it.topMargin = top; viewport.layoutParams = it } }
        (empty.layoutParams as FrameLayout.LayoutParams).let {
            // Beside the picture its words would run under it: under it then.
            val from = if (pipOn) top else t.dp(VodSizes.VIEWPORT_TOP)
            if (it.topMargin != from) { it.topMargin = from; empty.layoutParams = it }
        }
        hero.wide = !pipOn
        hero.room = if (pipOn) VodSizes.windowX(pip = true) - VodSizes.WINDOW_GAP - VodSizes.PAGE_X else SportsSizes.HERO_W
        holeArt()
        if (rows.isNotEmpty() && shown) {
            val at = current()
            scroll.snap(target(at))
            wake(at)
        }
    }

    override fun setPip(on: Boolean, muted: Boolean) {
        box.setMuted(muted)
        if (!on) return pipOff(closed = false)
        if (!pipOn) {
            pipOn = true
            if (running) hub.calm(true)
            lay()
            paint(now = true)
        }
        syncPip()
    }

    override fun pipOff(closed: Boolean) {
        if (!pipOn) return
        pipOn = false
        if (running) hub.calm(false)
        lay()
        paint(now = true)
        if (box.hasFocus()) focusBack()
        pipFrom = null
        box.hideStrip()
        box.visibility = View.INVISIBLE
    }

    override fun pipMuted(muted: Boolean) = box.setMuted(muted)

    override fun pipInfo(name: String, programme: String?) = box.setInfo(name, programme)

    override fun pipSpot(): RectF? = RectF().takeIf { pipSpotNow(it) }

    override fun pipSpotNow(out: RectF): Boolean {
        if (!pipOn) return false
        val lp = box.layoutParams as FrameLayout.LayoutParams
        out.set(lp.leftMargin.toFloat(), lp.topMargin.toFloat(), (lp.leftMargin + lp.width).toFloat(), (lp.topMargin + lp.height).toFloat())
        return true
    }

    override fun pipRadius(): Float = box.layoutParams.let { PipBox.radius(ctx, it.width, it.height) }

    override fun pipCovered(): Boolean = !shown

    override fun pipInFront(): Boolean = pipOn && shown

    private fun syncPip() {
        if (!pipOn) return
        val show = !pipCovered()
        if (!show && box.hasFocus()) focusBack()
        if (!show) box.hideStrip()
        box.visibility = if (show) View.VISIBLE else View.INVISIBLE
        host.pipMoved()
    }

    private companion object {
        /** The last one, taken out (Java 21's own removeLast isn't on these devices). */
        fun <T> ArrayList<T>.pop(): T? = if (isEmpty()) null else removeAt(size - 1)

        const val MINUTE = 60_000L
        /** News that comes within this is shown together; a move under way is waited for, but not longer than this. */
        const val TOGETHER = 120L
        const val LONGEST_WAIT = 700L
        /** How long the viewer stays on a card before the banner's art follows. */
        const val ART_WAIT = 200L
        /** No art: what it fades to. */
        val CLEAR: Bitmap by lazy(LazyThreadSafetyMode.NONE) { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }
        /** The followed teams whose whole seasons are read for My Teams and Results. */
        const val MOST_SEASONS = 20
    }
}
