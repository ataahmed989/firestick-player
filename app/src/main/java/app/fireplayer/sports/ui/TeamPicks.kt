package app.fireplayer.sports.ui

import app.fireplayer.sports.League
import app.fireplayer.sports.SportsText
import app.fireplayer.sports.Team

/**
 * The teams or players a competition's window lists: all that are on its list or, once there are [words], those with
 * such a name. A competition's teams are all on its list, but of players only the first in the world are (and while a
 * new season has no ranking, who plays just now): for them the feed's own search is asked too, and whom it finds comes
 * after those of the list. Pure.
 */
class TeamPicks(private val league: League) {

    /** What the line over them says: a heading, or why there's nobody. */
    enum class Line { LOADING, FAILED, ALL, SEARCHING, SEARCH_FAILED, RESULTS, NOTHING }

    var words = ""
        private set
    var shown: List<Team> = emptyList()
        private set

    private var all: List<Team>? = null
    private var failed = false
    /** The feed's search is under way, or couldn't be had; whom it found. */
    private var searching = false
    private var missed = false
    private var found: List<Team> = emptyList()

    val canSearch: Boolean get() = league.tennis || all != null

    val line: Line get() = when {
        words.isEmpty() -> if (failed) Line.FAILED else if (all == null) Line.LOADING else Line.ALL
        shown.isNotEmpty() -> Line.RESULTS
        searching -> Line.SEARCHING
        missed -> Line.SEARCH_FAILED
        else -> Line.NOTHING
    }

    /** The list is asked for again. */
    fun again() {
        failed = false
    }

    /** The list came, or (null) can't be had; one that's there stays then. True: there's something to show anew. */
    fun listed(teams: List<Team>?): Boolean {
        if (teams == null) {
            failed = all == null
            return failed
        }
        failed = false
        if (teams == all) return false
        all = teams
        pick()
        return true
    }

    /** [typed] is searched for. True: the feed is to be asked for it too ([found]). */
    fun search(typed: String): Boolean {
        words = typed.trim()
        found = emptyList()
        missed = false
        searching = league.tennis && words.count { it.isLetterOrDigit() } >= LEAST
        pick()
        return searching
    }

    /** Whom the feed's search found for [words]; null: it couldn't be had. */
    fun found(players: List<Team>?) {
        searching = false
        missed = players == null
        found = players.orEmpty()
        pick()
    }

    private fun pick() {
        val wanted = SportsText.words(words)
        val own = if (wanted.isEmpty() && words.isNotEmpty()) emptyList() else all.orEmpty().filter { t ->
            val name = SportsText.words("${t.name} ${t.short} ${t.abbr}")
            wanted.all { w -> name.any { it.startsWith(w) } }
        }
        shown = (own + found).distinctBy { it.key }
    }

    private companion object {
        /** The fewest letters the feed's search takes. */
        const val LEAST = 2
    }
}
