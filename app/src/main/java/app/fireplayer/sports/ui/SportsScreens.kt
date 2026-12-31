package app.fireplayer.sports.ui

import app.fireplayer.live.ChannelKey
import app.fireplayer.sports.Boards
import app.fireplayer.sports.Entry
import app.fireplayer.sports.Game
import app.fireplayer.sports.League
import app.fireplayer.sports.SportsChoice
import app.fireplayer.sports.SportsRows
import app.fireplayer.sports.Team
import java.util.TimeZone

/** What one card of the Sports pages shows. Two with one [key] are the same card, in newer or older state. */
sealed class Item {
    abstract val key: String

    /** [mixed]: its row has games of several competitions, so the card names its own. */
    data class OfGame(val game: Game, val mixed: Boolean) : Item() {
        override val key: String get() = "game:" + game.id
    }

    /** A team, a player or a competition, to open its page. [all]: the one at the end of a competition's row. */
    data class OfEntry(val entry: Entry, val followed: Boolean = false, val all: Boolean = false) : Item() {
        override val key: String get() = "entry:" + entry.key
    }

    /** A channel: what's [on] it; for a game's, the [reason] it's here and [where] it is. */
    data class OfChannel(val channel: ChannelKey, val name: String, val logo: String?, val on: String, val reason: String = "", val where: String = "") : Item() {
        override val key: String get() = "channel:$channel"
    }

    data class Act(val what: What) : Item() {
        override val key: String get() = "act:" + what.name
    }

    enum class What(val label: String) { CHOOSE("Choose teams"), SEARCH("Search channels") }
}

/** One row: its [title] and cards. [id] stays the same from one look at the games to the next. */
data class RowModel(val id: String, val title: String, val items: List<Item>) {

    /**
     * This row for the viewer who is on it, now that it would be [next] (null: gone): its games in their places, each as
     * it stands ([latest]), and what's new after them. The card that closes the row stays the last.
     */
    fun held(next: RowModel?, latest: (Game) -> Game): RowModel {
        val now = LinkedHashMap<String, Item>()
        for (i in next?.items.orEmpty()) now[i.key] = i
        val end = items.lastOrNull()?.takeIf { it !is Item.OfGame }
        val out = items.filter { it !== end }.mapTo(ArrayList()) { i -> now.remove(i.key) ?: (i as? Item.OfGame)?.let { it.copy(game = latest(it.game)) } ?: i }
        val last = end?.let { now.remove(it.key) ?: it }
        out += now.values
        if (last != null) out += last
        return copy(items = out)
    }
}

/**
 * What each Sports page lists, from the games known ([games] of a competition), at [now] for a viewer in [zone] who
 * chose [choice]. Rows with nothing in them aren't there. Pure.
 */
class SportsScreens(
    private val choice: SportsChoice,
    private val games: (League) -> List<Game>,
    private val now: Long,
    private val zone: TimeZone,
) {
    private val known: List<Game> by lazy(LazyThreadSafetyMode.NONE) { choice.needed.flatMap(games) }

    private fun row(id: String, title: String, games: List<Game>, mixed: Boolean, end: Item? = null): RowModel? =
        if (games.isEmpty()) null else RowModel(id, title, games.map { Item.OfGame(it, mixed) } + listOfNotNull(end))

    private fun tile(e: Entry, all: Boolean = false) = Item.OfEntry(e, choice.follows(e), all)

    /** All Teams: the rows as the viewer ordered them. [recent]: Recent Sports Channels' cards. */
    fun all(recent: List<Item>): List<RowModel> = SportsRows.order(choice).filter { it !in choice.hidden }.mapNotNull { id ->
        when (id) {
            SportsRows.LIVE -> row(id, SportsRows.name(id), SportsRows.live(known.filter { it.league in choice.leagues || choice.mine(it) }, choice), mixed = true)
            SportsRows.MINE -> row(id, SportsRows.name(id), SportsRows.mine(known, choice, now, zone), mixed = true)
            SportsRows.CHANNELS -> RowModel(id, SportsRows.name(id), recent).takeIf { recent.isNotEmpty() }
            else -> League.of(id)?.let { l -> row(id, l.label, SportsRows.league(games(l), choice, now, zone), mixed = false, end = tile(Entry(l), all = true)) }
        }
    }

    /** My Teams: who's followed, and their games. [seasons]: those of theirs read whole. */
    fun mine(seasons: List<Game>): List<RowModel> {
        val follows = choice.whole.map { Entry(it) } + choice.follows
        if (follows.isEmpty()) return emptyList()
        val own = SportsRows.together(known.filter(choice::mine), seasons)
        return listOfNotNull(
            row(SportsRows.LIVE, SportsRows.name(SportsRows.LIVE), SportsRows.live(own, choice), mixed = true),
            row(NEXT, "Upcoming", SportsRows.toCome(own, now).filter { it.start - now < Boards.AHEAD }, mixed = true),
            RowModel(FOLLOWING, "Following", follows.map { tile(it) } + Item.Act(Item.What.CHOOSE)),
            row(LATEST, "Recent results", SportsRows.results(own), mixed = true),
        )
    }

    /** Results: what was looked at last, the viewer's own results, then each competition's. */
    fun results(seasons: List<Game>): List<RowModel> {
        val own = SportsRows.together(known.filter(choice::mine), seasons)
        val seen = choice.seen.map { tile(it) }
        return listOfNotNull(
            RowModel(SEEN, "Recently viewed", seen).takeIf { seen.isNotEmpty() },
            row(SportsRows.MINE, "My Teams", SportsRows.results(own), mixed = true),
        ) + SportsRows.order(choice).mapNotNull { League.of(it) }.mapNotNull { l ->
            row(l.key, l.label, SportsRows.results(games(l)), mixed = false, end = tile(Entry(l), all = true))
        }
    }

    /** A team's or player's page. [season]: games read for it beside those known. */
    fun entry(e: Entry, season: List<Game>): List<RowModel> {
        val key = e.team?.key ?: return league(e.league, season, emptyList())
        val own = SportsRows.together((choice.needed + e.league).flatMap(games), season).filter { it.has(key) }
        val leagues = (listOf(e.league) + own.filter { it.cup.isEmpty() }.map { it.league }).distinct()
        return play(own, mixed = !e.league.tennis) + RowModel(EXPLORE, "Explore", leagues.map { tile(Entry(it)) })
    }

    /** A competition's page. [past]: its games of the days before; [teams]: those it has, or its first players. */
    fun league(l: League, past: List<Game>, teams: List<Team>): List<RowModel> {
        val all = SportsRows.together(games(l), past)
        val some = teams.take(MOST_TEAMS).map { tile(Entry(l, it)) }
        return play(all, mixed = false) + listOfNotNull(RowModel(TEAMS, if (l.tennis) "Players" else if (l.countries) "Countries" else "Teams", some).takeIf { some.isNotEmpty() })
    }

    private fun play(own: List<Game>, mixed: Boolean): List<RowModel> = listOfNotNull(
        row(SportsRows.LIVE, SportsRows.name(SportsRows.LIVE), own.filter { it.live }.sortedWith(SportsRows.ORDER), mixed),
        row(NEXT, "Upcoming", SportsRows.toCome(own, now), mixed),
        row(LATEST, "Recent results", SportsRows.results(own), mixed),
    )

    /** A game's page. [channels]: those that may show it, null while they're still looked for by the guide; none for one that's over. */
    fun game(g: Game, channels: List<Item>, looking: Boolean): List<RowModel> {
        val who = listOf(g.first, g.second).filter { it.known }.map { s -> tile(Entry(g.league, Team(g.league.teamKey(s.id), s.name, s.short, s.abbr, s.logo))) }
        // A cup's game on a club's page: the club's competition says nothing of the game.
        val explore = who + listOfNotNull(Entry(g.league).takeIf { g.cup.isEmpty() }?.let { tile(it) })
        val title = when {
            channels.isNotEmpty() -> if (g.live) "Watch live" else "Where to watch"
            looking -> "Looking for channels"
            else -> "No channel found"
        }
        return listOfNotNull(
            RowModel(WATCH, title, channels + Item.Act(Item.What.SEARCH)).takeIf { !g.over },
            RowModel(EXPLORE, "Explore", explore).takeIf { explore.isNotEmpty() },
        )
    }

    companion object {
        const val NEXT = "next"
        const val LATEST = "latest"
        const val FOLLOWING = "following"
        const val SEEN = "seen"
        const val TEAMS = "teams"
        const val EXPLORE = "explore"
        const val WATCH = "watch"
        private const val MOST_TEAMS = 40
    }
}
