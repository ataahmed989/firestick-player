package app.fireplayer.sports.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.fireplayer.live.LiveSearch
import app.fireplayer.sports.Game
import app.fireplayer.sports.HomeSports
import app.fireplayer.sports.SportsChoice
import app.fireplayer.sports.SportsHub
import app.fireplayer.sports.SportsRows
import app.fireplayer.vod.data.PageRows
import java.util.TimeZone
import java.util.concurrent.Executor

/**
 * Home's "Live & Upcoming": the games of the sports the profile chose, those on now first ([SportsRows.home]).
 *
 * Home comes first. The games that were to come the last time are there with the page's other rows, from the TV's
 * storage. The feed is asked a moment after the page is in front ([start]), once, and goes on being asked only while the
 * row is in sight ([near]); else again as the viewer moves on the page after a while ([moved]). Out of front ([stop])
 * nothing is read or waited for, and while nothing is chosen in Sports nothing is even made ([sports]).
 *
 * Under a viewer who is on the row its games keep their places ([RowModel.held]) until they leave it ([left]); but what
 * is heard first after the row was asked for takes its own, for a viewer still where the row begins. Main thread, but
 * for what [work] does.
 */
class HomeGames(
    private val host: Host,
    /** What the profile in use has in Sports; null when that's nothing for this row. */
    private val sports: () -> HomeSports?,
    private val waits: Waits,
    private val work: Executor,
    private val main: Executor,
    private val clock: () -> Long,
    private val zone: () -> TimeZone,
) {

    interface Host {
        /** The live picture waits for its stream. */
        fun busy(): Boolean
        /** The viewer is on a card of the row. [first]: not one who is on its first card and has done nothing there. */
        fun inside(first: Boolean): Boolean
        /** The row as it is at [now]; not shown without games. */
        fun show(row: RowModel, now: Long)
    }

    interface Waits {
        fun start(ms: Long, run: Runnable)
        fun stop(run: Runnable)
    }

    private var row = NONE
    /** The row as it would be without the viewer on it. */
    private var next = NONE

    /** When the row was made last, and for what. */
    private var madeAt = 0L
    private var madeFor: SportsChoice? = null
    /** Counts the times it's made: only the last one shows. */
    @Volatile private var made = 0
    /** The kept games are on their way. */
    private var opening = false

    private var running = false
    private var near = false
    private var beside = false
    /** The first question since [start] is still to come. */
    private var waiting = false
    /** The feed is this row's just now. */
    private var reading: HomeSports? = null
    /** What was asked for has come, or was waited for long enough: from then on it shows as it comes. */
    private var heard = false
    private var heardAt = 0L
    /** All of it has come, or can't be had. */
    private var done = false
    private var due = false
    private var keep = false
    /** Nothing has shown yet that was heard since the row was made or asked for. */
    private var anew = true

    // ---- The row --------------------------------------------------------------------------------------------------------

    /** The row from what's known by now, or as it was kept. Nothing is asked of the feed. */
    fun load() {
        anew = true
        val from = sports() ?: return none()
        val known = known(from)
        if (known.isNotEmpty()) return make(from, known)
        val mine = ++made
        opening = true
        from.kept {
            opening = false
            if (mine == made) make(from, still(it))
        }
    }

    private fun good(at: Long): Boolean = clock() - at in 0 until GOOD

    /**
     * The games the row needs, as far as they're known. Of a competition nothing is known of just now (what was read has
     * been let go of while a film played, or it can't be had) those the row still has.
     */
    private fun known(from: HomeSports): List<Game> {
        val had = next.items.mapNotNull { (it as? Item.OfGame)?.game }
        return from.choice.homeNeeds.flatMap { l ->
            val at = from.feed.heardAt(l)
            if (good(at)) from.feed.games(l) else still(if (at > 0) from.feed.games(l) else had.filter { it.league == l })
        }
    }

    /** Of games not heard of for a while those still to come: what became of the others isn't known. */
    private fun still(games: List<Game>): List<Game> = clock().let { t -> games.filter { !it.live && !it.over && it.start > t } }

    private fun make(from: HomeSports, games: List<Game>) {
        val mine = ++made
        val choice = from.choice
        madeFor = choice
        madeAt = clock()
        work.execute {
            if (mine != made) return@execute
            val got = SportsRows.home(games, choice, clock(), zone())
            main.execute { if (mine == made) show(from, choice, got) }
        }
    }

    private fun show(from: HomeSports, choice: SportsChoice, games: List<Game>) {
        if (keep) {
            keep = false
            from.keep(games.filter { !it.live })
        }
        put(RowModel(PageRows.GAMES, if (choice.homeLive) SportsRows.name(SportsRows.LIVE) else TITLE, games.map { Item.OfGame(it, mixed = true) })) { g ->
            from.feed.games(g.league).firstOrNull { it.id == g.id } ?: g
        }
        if (heard) anew = false
    }

    private fun none() {
        made++
        madeFor = null
        put(NONE) { it }
    }

    private fun put(model: RowModel, latest: (Game) -> Game) {
        next = model
        row = if (host.inside(anew)) row.held(model, latest) else model
        host.show(row, madeAt)
    }

    /** The viewer left the row. */
    fun left() {
        if (row == next) return
        row = next
        host.show(row, madeAt)
    }

    // ---- When the feed is asked -----------------------------------------------------------------------------------------

    /** The page is in front of the viewer, a live picture [beside] it or not. */
    fun start(beside: Boolean) {
        if (running) return beside(beside)
        running = true
        this.beside = beside
        val from = sports()
        if (from == null) {
            if (madeFor != null) none()
            return
        }
        // Chosen otherwise meanwhile, or back after a while: what was on then isn't shown as if it still were.
        if (!opening && (madeFor != from.choice || !good(madeAt))) load()
        waiting = true
        waits.start(if (heardAt == 0L) LATER else SOON, ask)
    }

    fun stop() {
        if (!running) return
        running = false
        near = false
        waiting = false
        waits.stop(ask)
        rest()
    }

    fun release() {
        stop()
        made++
    }

    fun beside(on: Boolean) {
        if (beside == on) return
        beside = on
        reading?.calm(on)
    }

    /** The row is in sight or next to it ([on]): only then are its games kept as they are now. */
    fun near(on: Boolean) {
        if (near == on) return
        near = on
        if (!running || waiting) return
        // What's still on its way is waited for either way.
        if (on) { if (reading == null) ask.run() } else if (done) rest()
    }

    /** The viewer moves on the page: what hasn't been heard of for a while is asked for before they come to the row. */
    fun moved() {
        if (running && !waiting && reading == null && !good(heardAt)) ask.run()
    }

    private val ask: Runnable = Runnable {
        waiting = false
        val from = sports() ?: return@Runnable none()
        reading = from
        heard = false
        done = false
        anew = true
        from.feed.listener = { if (heard) soon() }
        from.feed.settled = { settled() }
        from.feed.hold = host::busy
        from.calm(beside)
        waits.start(MOST_WAIT, enough)
        val needs = from.choice.homeNeeds
        from.feed.want(needs, from.choice.wide.filterTo(HashSet()) { it in needs })
    }

    /** Some answer slowly: what has come is shown without them. */
    private val enough: Runnable = Runnable {
        heard = true
        heardAt = clock()
        soon()
    }

    /** The competitions answer one after another: shown together. */
    private fun soon() {
        if (due) return
        due = true
        waits.start(TOGETHER, again)
    }

    private val again: Runnable = Runnable {
        due = false
        sports()?.let { make(it, known(it)) }
    }

    private fun settled() {
        waits.stop(enough)
        // As the viewer finds the row the next time: once for each time the feed is asked, not with every score.
        if (!done) keep = true
        done = true
        heard = true
        heardAt = clock()
        waits.stop(again)
        again.run()
        if (!near) rest()
    }

    /** Nothing more is read; what the row has stays. */
    private fun rest() {
        waits.stop(enough)
        waits.stop(again)
        due = false
        val from = reading ?: return
        reading = null
        from.feed.listener = null
        from.feed.settled = null
        from.feed.rest()
        from.feed.hold = { false }
        from.calm(false)
    }

    companion object {
        const val TITLE = "Live & Upcoming"
        /** Its choices, in Settings › Sports and under Home's rows: whose games, and whether those to come too. */
        const val FROM = "Games from"
        const val SHOW = "Show"
        val FROMS = listOf("All my sports", "My teams only")
        val SHOWS = listOf("Live and upcoming", "Live only")
        private val NONE = RowModel(PageRows.GAMES, "", emptyList())

        /** After the page came in front, for the first time or again: its own rows and pictures come first. */
        private const val LATER = 2_500L
        private const val SOON = 1_000L
        private const val MOST_WAIT = 4_000L
        private const val TOGETHER = 400L
        /** What was heard this long ago isn't taken for now. */
        private const val GOOD = 3 * 60_000L

        /** Home's row on [context]'s screen. */
        fun of(context: Context, host: Host): HomeGames {
            val main = Handler(Looper.getMainLooper())
            val waits = object : Waits {
                override fun start(ms: Long, run: Runnable) {
                    main.removeCallbacks(run)
                    main.postDelayed(run, ms)
                }

                override fun stop(run: Runnable) = main.removeCallbacks(run)
            }
            return HomeGames(
                host, { SportsHub.forHome(context) }, waits, { LiveSearch.worker.execute(it) }, { main.post(it) },
                System::currentTimeMillis, { TimeZone.getDefault() },
            )
        }
    }
}
