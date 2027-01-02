package app.fireplayer.sports

import app.fireplayer.vod.data.JsonCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.Reader
import java.util.TimeZone
import java.util.concurrent.Executor

/**
 * The games of the competitions on screen: read when a page shows them ([want]) and kept good for as long as it does.
 * Nothing runs when none does ([rest]): no timer, no request, and one under way is cut off.
 *
 * A competition's games come at once from the cache, however old, then page by page ([Boards]) from the feed. What
 * can't be had leaves the last good games in place ([Status] says how old they are) and is tried again later and later
 * apart. A page is never asked for twice at a time, and pages wanted by several screens are read once.
 *
 * Main thread, but for the reading ([work]: two background threads at most). Told of news by [listener].
 */
class SportsFeed(
    private val source: Source,
    private val cache: JsonCache,
    private val work: Executor,
    private val main: Executor,
    private val timer: Timer,
    private val clock: () -> Long,
    private val zone: () -> TimeZone,
) {

    /** Where the answers come from. */
    interface Source {
        /** [url]'s answer, made into what's kept of it by [read]. Blocks. */
        @Throws(IOException::class)
        fun <T> get(url: String, read: (Reader) -> T): T

        /** Cuts off what's being read. */
        fun cancel()
    }

    /** One wait at a time. */
    interface Timer {
        fun start(delayMs: Long, run: Runnable)
        fun stop()
    }

    /**
     * How a competition's games stand: still [loading] the first ones, or as of [asOf] because newer ones couldn't be
     * had (when the scores of those that are on were read, else the oldest of its pages).
     */
    data class Status(val loading: Boolean, val asOf: Long?)

    /** A competition's games changed, or how they stand. */
    var listener: ((League) -> Unit)? = null

    /** Everything wanted has been read, or can't be had for now. */
    var settled: (() -> Unit)? = null

    /** Whether to wait with what's due (the picture in the corner is having trouble): asked before each round. */
    var hold: () -> Boolean = { false }

    private class Held {
        var reads: Map<String, Read> = emptyMap()
        var games: List<Game> = emptyList()
        /** The cache has been asked for, has answered. */
        var opened = false
        var open = false
        val asked = HashSet<String>()
        var failures = 0
        var retryAt = 0L
        var unsaved = false
        var savedAt = 0L
        /** The pages held are of every team's games ([League.everyone]). */
        var wide = false
    }

    private val held = HashMap<League, Held>()
    private var wanted: Set<League> = emptySet()
    private var wide: Set<League> = emptySet()
    /** Counts the times everything was let go: what was asked before the last isn't read any more. */
    @Volatile private var turn = 0

    /** The games of [leagues] are on screen (those of [wide] every team's): what isn't good any more is asked for now. */
    fun want(leagues: Set<League>, wide: Set<League> = emptySet()) {
        wanted = leagues
        this.wide = wide
        next()
    }

    /** Nothing is on screen. */
    fun rest() {
        if (wanted.isEmpty()) return
        wanted = emptySet()
        turn++
        timer.stop()
        source.cancel()
        for ((league, h) in held) {
            h.asked.clear()
            if (!h.open) h.opened = false
            save(league, h)
        }
    }

    /** Asks for all that's on screen again now, good or not. */
    fun again() {
        for (league in wanted) held[league]?.let { h ->
            h.retryAt = 0
            h.reads = h.reads.mapValues { Read(it.value.page, 0, it.value.board) }
        }
        next()
    }

    /** [league]'s games as last heard, to show or not ([Boards.Shown]). */
    fun games(league: League): List<Game> = held[league]?.games.orEmpty()

    fun status(league: League): Status {
        // Chosen just now, in a window over the page: asked for as that closes.
        val h = held[league] ?: return Status(loading = true, asOf = null)
        return Status(loading = h.reads.isEmpty() && h.failures == 0 && league in wanted, asOf = if (h.failures > 0) readAt(h.reads.values) else null)
    }

    /** When [league]'s games were read: the scores of those that are on, else the oldest of its pages; 0: never. */
    fun heardAt(league: League): Long = readAt(held[league]?.reads?.values.orEmpty())

    private fun readAt(pages: Collection<Read>): Long {
        val on = pages.filter { p -> p.board.games.any { it.live } }
        return on.ifEmpty { pages }.minOfOrNull { it.at } ?: 0L
    }

    private fun next() {
        timer.stop()
        if (wanted.isEmpty()) return
        if (hold()) return timer.start(HOLD, ::next)
        val now = clock()
        val here = zone()
        var soonest = Long.MAX_VALUE
        for (league in wanted) {
            val h = held.getOrPut(league) { Held() }
            if (!h.open) {
                if (!h.opened) open(league, h)
                continue
            }
            if (h.wide != (league in wide)) {
                h.wide = league in wide
                h.reads = emptyMap()
            }
            if (h.retryAt > now) {
                soonest = minOf(soonest, h.retryAt)
                continue
            }
            for (page in Boards.pages(league, h.reads, now, here)) {
                if (page.key in h.asked) continue
                val r = h.reads[page.key]
                val due = if (r == null || r.at > now) now else r.at + Boards.freshFor(r, now)
                if (due <= now) ask(league, h, page) else soonest = minOf(soonest, due)
            }
        }
        if (soonest != Long.MAX_VALUE) timer.start(maxOf(LEAST, soonest - now), ::next)
        if (wanted.all { l -> held.getValue(l).let { it.open && it.asked.isEmpty() } }) settled?.invoke()
    }

    /** The games kept from last time. */
    private fun open(league: League, h: Held) {
        h.opened = true
        val mine = turn
        work.execute {
            if (mine != turn) return@execute
            val entry = cache.read(key(league))
            val reads = entry?.data?.optJSONArray("reads")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(GameJson::read) } }.orEmpty()
            val wide = entry?.data?.optBoolean("wide") == true
            main.execute {
                if (h.open) return@execute
                h.open = true
                h.wide = wide
                if (reads.isNotEmpty()) set(league, h, reads.associateBy { it.page.key })
                next()
            }
        }
    }

    private fun ask(league: League, h: Held, page: Page) {
        h.asked += page.key
        val mine = turn
        val url = Espn.board(league, page, h.wide)
        val wide = h.wide
        work.execute {
            if (mine != turn) return@execute
            val board = tried { source.get(url) { Espn.readBoard(Espn.open(it), league) } }
            main.execute {
                if (mine != turn) return@execute
                h.asked -= page.key
                if (board == null) {
                    // Pages asked together fail together: that's one failure.
                    if (h.retryAt <= clock()) h.retryAt = clock() + backOff(++h.failures)
                    listener?.invoke(league)
                } else if (wide == h.wide) {
                    h.failures = 0
                    h.retryAt = 0
                    h.unsaved = true
                    set(league, h, h.reads + (page.key to Read(page, clock(), board)))
                    if (clock() - h.savedAt >= SAVE_EVERY) save(league, h)
                }
                next()
            }
        }
    }

    private fun set(league: League, h: Held, reads: Map<String, Read>) {
        val now = clock()
        val plan = Boards.pages(league, reads, now, zone())
        // What's no longer asked for goes once all that is has come.
        h.reads = if (plan.all { it.key in reads }) plan.associate { it.key to reads.getValue(it.key) } else reads
        h.games = Boards.merge(h.reads.values).let { games ->
            val old = h.reads.values.filter { now - it.at > Boards.LONGEST }
            // Games said to be on, or due, so long ago: how they ended isn't known.
            if (old.isEmpty()) games else {
                val lost = old.flatMapTo(HashSet()) { r -> r.board.games.filter { !it.over && it.start < now }.map { it.id } }
                games.filter { it.id !in lost || h.reads.values.any { r -> r !in old && r.board.games.any { g -> g.id == it.id } } }
            }
        }
        listener?.invoke(league)
    }

    private fun save(league: League, h: Held) {
        if (!h.unsaved) return
        h.unsaved = false
        h.savedAt = clock()
        val reads = h.reads.values.toList()
        val wide = h.wide
        work.execute {
            val data = JSONObject().put("reads", JSONArray().also { a -> reads.forEach { a.put(GameJson.of(it)) } })
            if (wide) data.put("wide", true)
            cache.write(key(league), data, 0)
        }
    }

    /** What [get] brings; null when it can't be had. */
    private inline fun <T : Any> tried(get: () -> T): T? = try {
        get()
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    // ---- Lists asked for once: a team's season, the teams of a competition ----------------------------------------------

    /** One list being fetched; [cancel]led, its answer isn't told. */
    class Ask internal constructor() {
        @Volatile internal var gone = false
        fun cancel() { gone = true }
    }

    /** The games [team] played and has coming, in every competition when it's a soccer team. [league]: one it's in. */
    fun schedule(league: League, team: Team, done: (games: List<Game>?, old: Boolean) -> Unit): Ask {
        val urls = if (league.soccer) listOf(Espn.schedule(league, team.id), Espn.schedule(league, team.id, fixtures = true)) else listOf(Espn.schedule(league, team.id))
        fun good(games: List<Game>) = if (games.any { it.live }) Boards.LIVE else if (games.none { it.home.color != 0 }) BARE_GOOD else SCHEDULE_GOOD
        return list(KEPT + "schedule/" + team.key, SCHEDULE_GOOD, ::good, GameJson::ofGames, GameJson::games, done) {
            val out = LinkedHashMap<String, Game>()
            for (url in urls) source.get(url) { Espn.readSchedule(Espn.open(it), league) }.forEach { out[it.id] = it }
            colored(out.values.sortedBy { it.start })
        }
    }

    /**
     * [games] with their sides' colours: a team's own schedule leaves those out, the lists of teams of the competitions
     * it plays in have them. Blocks.
     */
    private fun colored(games: List<Game>): List<Game> {
        val teams = HashMap<String, Team>()
        for (league in games.mapTo(LinkedHashSet()) { it.league }) for (t in teamsNow(league)) teams[t.key] = t
        fun Side.colored(league: League) = teams[league.teamKey(id)]?.let { copy(color = it.color, other = it.other) } ?: this
        return games.map { it.copy(away = it.away.colored(it.league), home = it.home.colored(it.league)) }
    }

    /** [league]'s teams as kept, or read and kept now; none when they can't be had. Blocks. */
    private fun teamsNow(league: League): List<Team> {
        cache.read(teamsKey(league))?.takeIf { it.isFresh(clock()) }?.let { someTeams(it.data.optJSONArray("list")) }?.let { return it }
        return tried { readTeams(league).also { cache.write(teamsKey(league), JSONObject().put("list", GameJson.ofTeams(it)), TEAMS_GOOD) } }.orEmpty()
    }

    private fun readTeams(league: League): List<Team> = source.get(Espn.teams(league)) { Espn.readTeams(Espn.open(it), league) }.sortedBy { it.name.lowercase() }.some()

    /**
     * The world's first players in their order. A new season has no ranking at first: then those of the tournaments on
     * now, the seeded ones first, and after them whoever was on the list before.
     */
    private fun readPlayers(league: League): List<Team> =
        source.get(Espn.players(league)) { Espn.readPlayers(Espn.open(it), league) }.ifEmpty {
            val playing = source.get(Espn.board(league, Page())) { Espn.readBoard(Espn.open(it), league) }.games
                .flatMap { listOf(it.first, it.second) }.filter { it.known }.sortedBy { if (it.rank > 0) it.rank else Int.MAX_VALUE }
            val before = cache.read(teamsKey(league))?.let { someTeams(it.data.optJSONArray("list")) }.orEmpty()
            (playing.map { Team.of(league, it) } + before).distinctBy { it.key }.take(MOST_PLAYERS)
        }.some()

    /** Every competition has someone in it: an empty list is no answer, isn't kept, and one kept by an earlier version isn't read. */
    private fun List<Team>.some(): List<Team> = ifEmpty { throw IOException("An empty list") }

    private fun someTeams(kept: JSONArray?): List<Team>? = GameJson.teams(kept).ifEmpty { null }

    /** Who can be followed in [league]: its teams by name, or the world's first players in their order ([search] finds the others). */
    fun teams(league: League, done: (teams: List<Team>?, old: Boolean) -> Unit): Ask {
        val good = if (league.tennis) PLAYERS_GOOD else TEAMS_GOOD
        return list(teamsKey(league), good, { good }, GameJson::ofTeams, ::someTeams, done) { if (league.tennis) readPlayers(league) else readTeams(league) }
    }

    /** The players of [league] with [words] in their names, as the feed's own search finds them; null: it couldn't be asked. */
    fun search(league: League, words: String, done: (players: List<Team>?) -> Unit): Ask {
        val ask = Ask()
        work.execute {
            if (ask.gone) return@execute
            val got = tried { source.get(Espn.search(league, words)) { Espn.readFound(Espn.openFound(it), league) } }
            main.execute { if (!ask.gone) done(got) }
        }
        return ask
    }

    /** [league]'s last games before those on its pages now ([Boards.before]). Null while it isn't known where those are. */
    fun past(league: League, done: (games: List<Game>?, old: Boolean) -> Unit): Ask? {
        val pages = Boards.before(league, held[league]?.reads.orEmpty(), clock(), zone())
        if (pages.isEmpty()) return null
        return list(KEPT + "past/" + league.key + "/" + pages.joinToString(",") { it.key }, Boards.PAST, { Boards.PAST }, GameJson::ofGames, GameJson::games, done) {
            pages.flatMap { page -> source.get(Espn.board(league, page)) { Espn.readBoard(Espn.open(it), league).games } }.distinctBy { it.id }
        }
    }

    /**
     * A list from the cache while it's good for, else from the feed: [done] is told on the main thread, twice when an
     * old one is shown while it's asked for again. Null: it couldn't be had.
     */
    private fun <T> list(
        key: String, kept: Long, good: (List<T>) -> Long, write: (List<T>) -> JSONArray, read: (JSONArray?) -> List<T>?,
        done: (List<T>?, Boolean) -> Unit, fetch: () -> List<T>,
    ): Ask {
        val ask = Ask()
        fun tell(list: List<T>?, old: Boolean) = main.execute { if (!ask.gone) done(list, old) }
        work.execute {
            if (ask.gone) return@execute
            val entry = cache.read(key)
            val had = entry?.data?.let { read(it.optJSONArray("list")) }
            if (had != null && entry.isFresh(clock())) return@execute tell(had, false)
            if (had != null) tell(had, true)
            val got = tried(fetch)
            if (got != null) cache.write(key, JSONObject().put("list", write(got)), minOf(kept, good(got)))
            // The old one stays when a new one can't be had.
            if (got != null || had == null) tell(got, false)
        }
        return ask
    }

    companion object {
        /** In every key: another one once more of an answer is kept, so what an earlier version kept isn't taken for all of it. */
        private const val KEPT = "2/"

        private fun key(league: League) = KEPT + "games/" + league.key
        private fun teamsKey(league: League) = KEPT + "teams/" + league.key

        /** Between two tries after [failures] in a row: 1, 2, 4, 8, then 15 minutes. */
        fun backOff(failures: Int): Long = minOf(15L, 1L shl (failures - 1).coerceIn(0, 4)) * 60_000L

        /** The least wait between two rounds. */
        private const val LEAST = 5_000L
        private const val HOLD = 10_000L
        /** Scores change by the minute; the games are written to the TV's storage much less often. */
        private const val SAVE_EVERY = 10 * 60_000L
        private const val SCHEDULE_GOOD = 6 * 3600_000L
        /** A schedule whose sides' colours couldn't be had. */
        private const val BARE_GOOD = 10 * 60_000L
        private const val TEAMS_GOOD = 7 * 24 * 3600_000L
        private const val PLAYERS_GOOD = 24 * 3600_000L
        private const val MOST_PLAYERS = 200
    }
}
