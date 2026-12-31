package app.fireplayer.sports.ui

import android.content.Context
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import app.fireplayer.live.LiveSearch
import app.fireplayer.live.ui.LogoCache
import app.fireplayer.shell.Tokens
import app.fireplayer.sports.Game
import app.fireplayer.sports.League
import app.fireplayer.sports.SportsHub
import app.fireplayer.sports.SportsRows
import app.fireplayer.vod.ui.VodSizes
import java.util.TimeZone

/**
 * "Sports Events" under Live TV search's channels and programmes: a row of the games the words name, by a side or the
 * competition, whatever the profile chose in Sports. The games known come at once; then every competition's are read,
 * those that aren't good any more, once for the words, and nothing after that. It never takes focus: a row the viewer is
 * on keeps its cards where they are.
 */
class SearchEvents(private val context: Context, t: Tokens, private val host: Host) : SportsRow.Listener {

    interface Host {
        /** The room the row has across. */
        val across: Int
        /** The live picture waits for its stream. */
        fun busy(): Boolean
        /** Games came or went ([found]), or no more are waited for ([looking]). */
        fun changed()
        /** Focus came to a card of [row]. */
        fun focused(row: View)
        fun open(game: Game)
        /** Up, and Left from the first card. */
        fun up()
        fun left()
    }

    private val main = Handler(Looper.getMainLooper())
    private val logos = LogoCache(t.dp(SportsHero.PLATE_W)) { _, loaded -> if (loaded) main.post(redraw) }
    private val look = SportsLook(context, SportsPaints(t, context.resources.displayMetrics.scaledDensity, GameCard.SMALL), logos)
    val row = SportsRow(context, look, this, VodSizes.LIVE_HEAD)
    private val redraw: Runnable = Runnable { row.redraw() }

    private var words = ""
    private var cancel: CancellationSignal? = null
    /** The feed is this search's just now. */
    private var reading: SportsHub? = null
    private var okDown = false

    /** Whether none found yet may still mean some are coming. */
    var looking = false
        private set
    val found: Boolean get() = words.isNotEmpty() && row.model.items.isNotEmpty()

    override val across: Int get() = host.across

    /** The games [asked] for, in place of the last words'. */
    fun search(asked: String) {
        clear()
        words = asked
        looking = true
        main.postDelayed(enough, LOOK)
        val hub = SportsHub.get(context)
        reading = hub
        hub.feed.listener = { later() }
        hub.feed.settled = {
            rest()
            find(last = true)
        }
        hub.feed.hold = host::busy
        hub.feed.want(ALL)
        // All good already: gone through by now.
        if (reading != null) find(last = false)
    }

    /** No words any more. */
    fun clear() {
        rest()
        main.removeCallbacks(enough)
        cancel?.cancel()
        cancel = null
        looking = false
        words = ""
        if (row.model.items.isNotEmpty()) row.show(RowModel(ID, "", emptyList()))
        row.wake(on = false, pictures = false)
    }

    /** Nothing more is read; what's found stays. */
    fun rest() {
        main.removeCallbacks(findNow)
        due = false
        val hub = reading ?: return
        reading = null
        hub.feed.listener = null
        hub.feed.settled = null
        hub.feed.rest()
    }

    fun release() {
        clear()
        logos.onChange = null
        logos.clear()
        main.removeCallbacksAndMessages(null)
    }

    private val enough = Runnable { done() }

    private fun done() {
        if (!looking) return
        looking = false
        host.changed()
    }

    private var due = false
    private val findNow = Runnable {
        due = false
        find(last = false)
    }

    /** The competitions answer one after another: gone through together. */
    private fun later() {
        if (due) return
        due = true
        main.postDelayed(findNow, TOGETHER)
    }

    /** Through the games known, behind the screen. [last]: no more are coming. */
    private fun find(last: Boolean) {
        val asked = words
        val feed = SportsHub.get(context).feed
        val games = League.entries.flatMap(feed::games)
        cancel?.cancel()
        val mine = CancellationSignal().also { cancel = it }
        LiveSearch.worker.execute {
            if (mine.isCanceled) return@execute
            val now = System.currentTimeMillis()
            val got = SportsRows.search(games, asked, now, TimeZone.getDefault())
            main.post {
                if (mine.isCanceled) return@post
                show(got, now)
                if (last) looking = false
                host.changed()
            }
        }
    }

    private fun show(games: List<Game>, now: Long) {
        val feed = SportsHub.get(context).feed
        val old = HashMap<League, Long>()
        for (l in games.mapTo(HashSet()) { it.league }) feed.status(l).asOf?.let { old[l] = it }
        look.at(now, old)
        val next = RowModel(ID, if (games.isEmpty()) "" else TITLE, games.map { Item.OfGame(it, mixed = true) })
        row.show(if (row.hasFocus()) row.model.held(next) { it } else next)
        row.wake(on = games.isNotEmpty(), pictures = true)
    }

    // ---- The row's keys -------------------------------------------------------------------------------------------------

    override fun onChosen(row: SportsRow, item: Item) = host.focused(row)

    override fun onKey(row: SportsRow, item: Item, keyCode: Int, event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // On its release, and only one that was pressed here.
                if (down && event.repeatCount == 0) okDown = true
                if (!down) {
                    val mine = okDown && !event.isCanceled
                    okDown = false
                    if (mine) (row.item as? Item.OfGame)?.let { host.open(it.game) }
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                okDown = false
                if (down) when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> row.step(1)
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (!row.step(-1)) host.left()
                    KeyEvent.KEYCODE_DPAD_UP -> host.up()
                }
            }
            else -> return false
        }
        return true
    }

    private companion object {
        const val ID = "events"
        const val TITLE = "Sports Events"
        const val TOGETHER = 250L
        /** With nothing else found, "Nothing found" waits this long for a game. */
        const val LOOK = 3_000L
        val ALL: Set<League> = League.entries.toSet()
    }
}
