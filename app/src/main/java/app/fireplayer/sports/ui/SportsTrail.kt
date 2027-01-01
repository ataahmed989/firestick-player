package app.fireplayer.sports.ui

import app.fireplayer.sports.Entry
import app.fireplayer.sports.Game

/**
 * Where the viewer is on the Sports pages: the tab, the pages opened from it one from another, and on each the row and
 * card they were on, for Back. A game opened from elsewhere (search) is a visit of its own: Back from it goes back there,
 * and the pages opened from the tabs stay as they were. Pure; kept while the page itself is let go of.
 */
class SportsTrail {

    enum class Tab(val label: String) { ALL("All Teams"), MINE("My Teams"), RESULTS("Results") }

    sealed class Screen {
        /** The row and card the viewer is on ([RowModel.id], [Item.key]). */
        var row: String? = null
        var card: String? = null
    }

    class OfTab(val tab: Tab) : Screen()
    class OfEntry(val entry: Entry) : Screen()
    /** [game] as it was when it was opened. */
    class OfGame(val game: Game) : Screen()

    /** What Back does. */
    enum class Back { PAGE, LEAVE, RAIL }

    private val tabs = Tab.entries.map(::OfTab)
    private val own = ArrayList<Screen>()
    private var visit: ArrayList<Screen>? = null

    var tab = Tab.ALL
        private set

    val here: Screen get() = visit?.last() ?: own.lastOrNull() ?: tabs[tab.ordinal]

    /** A game opened from elsewhere is what's open ([visit]). */
    val visiting: Boolean get() = visit != null

    /** The last visit's game was found in a search opened from the pages here, which wait for Back from that search. */
    var searched = false
        private set

    fun pick(t: Tab) {
        visit = null
        own.clear()
        tab = t
    }

    fun open(s: Screen) {
        val on = visit ?: own
        on += s
        // Team to game to team without end: the oldest are forgotten.
        if (on.size > DEEPEST) on.removeAt(0)
    }

    /** [s] opened from elsewhere in the app. [searched]: found in a search opened from Sports. */
    fun visit(s: Screen, searched: Boolean = false) {
        // A search opened from a visited game's page came from where that game did.
        this.searched = searched && (visit == null || this.searched)
        visit = arrayListOf(s)
    }

    /** The viewer came to Sports itself: a visit is over. */
    fun home() {
        visit = null
    }

    /** The viewer went elsewhere in the app: what was opened from the tab closes, as on the film pages. */
    fun close() {
        visit = null
        own.clear()
    }

    /** Back: one page back, or out of the visit; at a tab it's the shell's. */
    fun back(): Back {
        val on = visit ?: own
        return when {
            visit != null && on.size == 1 -> Back.LEAVE.also { visit = null }
            on.isEmpty() -> Back.RAIL
            else -> Back.PAGE.also { on.removeAt(on.lastIndex) }
        }
    }

    private companion object { const val DEEPEST = 20 }
}
