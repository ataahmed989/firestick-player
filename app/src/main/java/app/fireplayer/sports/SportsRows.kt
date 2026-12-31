package app.fireplayer.sports

import java.util.TimeZone

/**
 * The rows of the Sports pages: which there are, in what order, and which games are in each, in an order that a changed
 * score never touches. Pure.
 */
object SportsRows {

    /** The rows that aren't a competition's ([League.key]). */
    const val LIVE = "live"
    const val MINE = "mine"
    const val CHANNELS = "channels"

    /** The most games in one row. */
    const val MOST = 20

    /** All Teams' rows until the viewer moves them. */
    val USUAL: List<String> = listOf(LIVE, MINE, CHANNELS) + League.DEFAULT_ORDER.map { it.key }

    fun name(id: String): String = when (id) {
        LIVE -> "Live Now"
        MINE -> "My Teams"
        CHANNELS -> "Recent Sports Channels"
        else -> League.of(id)?.label ?: id
    }

    /**
     * Every row [choice] has, hidden ones too, as the viewer ordered them. One they never placed (a competition chosen
     * since) comes after the row that's before it in the usual order.
     */
    fun order(choice: SportsChoice): List<String> {
        val all = USUAL.filter { id -> League.of(id)?.let { it in choice.leagues } ?: true }
        val out = choice.order.filterTo(ArrayList()) { it in all }
        if (out.isEmpty()) return all
        all.forEachIndexed { i, id -> if (id !in out) out.add(out.indexOf(all.subList(0, i).lastOrNull { it in out }) + 1, id) }
        return out
    }

    /** On now first, then those to come, the next first, then those over, the last first. */
    val ORDER: Comparator<Game> = Comparator { a, b ->
        val x = rank(a)
        val y = rank(b)
        when {
            x != y -> x - y
            x == 2 && a.start != b.start -> b.start.compareTo(a.start)
            else -> Boards.BY_START.compare(a, b)
        }
    }

    private fun rank(g: Game): Int = if (g.live) 0 else if (g.over) 2 else 1

    /** Live now: the viewer's own first, then as the competitions' rows are ordered. */
    fun live(games: Collection<Game>, choice: SportsChoice): List<Game> {
        val at = order(choice)
        return games.filter { it.live }.distinctBy { it.id }
            .sortedWith(compareBy<Game>({ !choice.mine(it) }, { at.indexOf(it.league.key).let { i -> if (i < 0) at.size else i } }).then(Boards.BY_START)).take(MOST)
    }

    /** The viewer's own games among [games], those of the days shown ([Boards.Shown]) and the ones to come. */
    fun mine(games: Collection<Game>, choice: SportsChoice, now: Long, zone: TimeZone): List<Game> =
        Boards.Shown(now, zone).let { shown -> games.filter { choice.mine(it) && shown.has(it) } }.distinctBy { it.id }.sortedWith(ORDER).take(MOST)

    /**
     * A competition's row: its games of the days shown. With every college's games in ([SportsChoice.wide]) only the
     * ranked teams' and the viewer's own are, as long as there are any.
     */
    fun league(games: Collection<Game>, choice: SportsChoice, now: Long, zone: TimeZone): List<Game> {
        val shown = games.filter(Boards.Shown(now, zone)::has).sortedWith(ORDER)
        if (shown.size <= MOST || shown[0].league.everyone == 0) return shown.take(MOST)
        return shown.filter { it.away.rank > 0 || it.home.rank > 0 || choice.mine(it) }.ifEmpty { shown }.take(MOST)
    }

    /** Games to come among [games], the next first. */
    fun toCome(games: Collection<Game>, now: Long): List<Game> =
        games.filter { !it.over && !it.live && now - it.start < Boards.LONGEST }.distinctBy { it.id }.sortedWith(Boards.BY_START).take(MOST)

    /** The most games in Home's row. */
    const val MOST_HOME = 15

    /**
     * Home's row, as [choice] has it: the games on now, the viewer's own first, then those to come, the next first. When
     * there are more than fit, the viewer's own are in, and each competition has its share of the rest: a day of sixty
     * tennis matches isn't all there is. Of a college sport only the ranked teams' and the viewer's own.
     */
    fun home(games: Collection<Game>, choice: SportsChoice, now: Long, zone: TimeZone): List<Game> {
        val shown = Boards.Shown(now, zone)
        fun wanted(g: Game) = choice.mine(g) ||
            !choice.homeMine && g.league in choice.leagues && (g.league !in choice.wide || g.away.rank > 0 || g.home.rank > 0)
        val all = games.filter { !it.over && it.first.known && it.second.known && shown.has(it) && wanted(it) }.distinctBy { it.id }
        val (on, next) = all.partition { it.live }
        val live = live(share(on, choice, MOST_HOME), choice)
        return if (choice.homeLive) live else live + share(next, choice, MOST_HOME - live.size).sortedWith(Boards.BY_START)
    }

    /** [most] of [games]: the viewer's own first, and among those as among the others one of each competition in turn, the next first. */
    private fun share(games: List<Game>, choice: SportsChoice, most: Int): List<Game> {
        if (games.size <= most) return games
        val turns = HashMap<Pair<League, Boolean>, Int>()
        return games.sortedWith(Boards.BY_START)
            .map { g ->
                val mine = choice.mine(g)
                val turn = turns[g.league to mine] ?: 0
                turns[g.league to mine] = turn + 1
                Triple(!mine, turn, g)
            }
            .sortedWith(compareBy({ it.first }, { it.second })).take(most).map { it.third }
    }

    /** Results among [games], the last first; none of a game called off. */
    fun results(games: Collection<Game>): List<Game> = games.filter { it.over && !it.off }.distinctBy { it.id }.sortedWith(ORDER).take(MOST)

    /** Of each game in several lists the one from the first: [lists] go from the freshest to the oldest. */
    fun together(vararg lists: Collection<Game>): List<Game> {
        val out = LinkedHashMap<String, Game>()
        for (list in lists) for (g in list) if (g.id !in out) out[g.id] = g
        return out.values.toList()
    }

    // ---- Search ---------------------------------------------------------------------------------------------------------

    /** Search's Sports Events at most. */
    const val MOST_FOUND = 12
    /** The fewest letters a search needs. */
    const val LEAST_LETTERS = 3

    /** What [query] asks of a game's names; nothing when it's too short to say. */
    fun asked(query: String): List<String> =
        SportsText.words(query).filter { it !in BETWEEN }.takeIf { w -> w.sumOf { it.length } >= LEAST_LETTERS }.orEmpty()

    /**
     * The games of [games] that [query] names: a side, both, or the competition. Every word of it must be of the same
     * game; the last one may be only begun.
     */
    fun search(games: Collection<Game>, query: String, now: Long, zone: TimeZone): List<Game> {
        val asked = asked(query)
        if (asked.isEmpty()) return emptyList()
        val shown = Boards.Shown(now, zone)
        return games.filter { g -> shown.has(g) && names(g).let { names -> asked.withIndex().all { (i, w) -> names.any { it == w || (i == asked.lastIndex || w.length >= LEAST_LETTERS) && it.startsWith(w) } } } }
            .distinctBy { it.id }.sortedWith(ORDER).take(MOST_FOUND)
    }

    private fun names(g: Game): Set<String> = LinkedHashSet<String>().apply {
        for (side in listOf(g.first, g.second)) if (side.known) {
            addAll(SportsText.words(side.name))
            addAll(SportsText.words(side.short))
            addAll(SideNames.of(side, g.league).allWords())
        }
        addAll(SportsText.words(g.league.label))
        addAll(SportsText.words(g.note))
        addAll(SportsText.words(g.cup))
    }

    private val BETWEEN = setOf("vs", "v", "versus", "at", "and", "the")
}
