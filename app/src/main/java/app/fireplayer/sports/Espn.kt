package app.fireplayer.sports

import app.fireplayer.sports.Game.Mark
import app.fireplayer.sports.Game.State
import app.fireplayer.vod.data.Dates
import org.json.JSONArray
import org.json.JSONObject
import java.io.Reader
import java.net.URLEncoder

/**
 * ESPN's public scores feed, the one Glass Home uses (no key; not a promised service, so anything in it may be missing):
 * its addresses, and its answers made into [Game]s and [Team]s. Pure. A game that can't be read is left out alone, and
 * nothing is made up: a score, a time or an opponent the feed doesn't give stays unknown.
 */
object Espn {

    private const val SITE = "https://site.api.espn.com/apis/site/v2/sports/"
    private const val SEARCH = "https://site.web.api.espn.com/apis/common/v3/search"

    /** What the Sports pages say where the scores come from. */
    const val CREDIT = "Scores and schedules: ESPN"

    // ---- Addresses ----

    /**
     * A schedule page's address: a day's games ("yyyyMMdd"), a football week's, or with neither what the feed calls now
     * (today's games or the next day's with some, this week's football). [wide]: every college team's, not only the
     * games of the ranked ones.
     */
    fun board(league: League, page: Page, wide: Boolean = false): String {
        val asks = ArrayList<String>(4)
        if (page.week != null) asks += "seasontype=${page.week.type}&week=${page.week.number}"
        if (page.day.isNotEmpty()) asks += "dates=${page.day}"
        if (wide && league.everyone != 0) asks += "groups=${league.everyone}&limit=400"
        return SITE + league.path + "/scoreboard" + if (asks.isEmpty()) "" else asks.joinToString("&", "?")
    }

    fun teams(league: League): String = SITE + league.path + "/teams?limit=1000"

    /** The world's first 150 players; nobody while a new season has no ranking yet. */
    fun players(league: League): String = SITE + league.path + "/rankings"

    /** The players with [words] in their names, or parts of them, whoever they are: the feed's own search. */
    fun search(league: League, words: String): String =
        "$SEARCH?query=${URLEncoder.encode(words, "UTF-8")}&limit=20&type=player&sport=${league.path.replace("/", "&league=")}"

    /** A team's season; a soccer club's or country's in every competition, played or (with [fixtures]) still to come. */
    fun schedule(league: League, teamId: String, fixtures: Boolean = false): String =
        if (league.soccer) "${SITE}soccer/all/teams/$teamId/schedule" + (if (fixtures) "?fixture=true" else "")
        else "$SITE${league.path}/teams/$teamId/schedule"

    /** An answer as it arrives, with only what the readers below look at (of tennis, only the men's singles). */
    fun open(input: Reader): JSONObject = PrunedJson(input, FIELDS) { into, name ->
        name == "competitions" && into.has("grouping") && !mensSingles(into)
    }.readObject()

    /** As [open], of an answer to [search]. */
    fun openFound(input: Reader): JSONObject = PrunedJson(input, FOUND).readObject()

    private val FOUND = PrunedJson.Fields("items", "id", "displayName", "shortName", "league")

    private val FIELDS = PrunedJson.Fields(
        "events", "id", "date", "timeValid", "competitions", "competitors", "homeAway", "order", "score", "displayValue", "winner",
        "team", "abbreviation", "displayName", "shortDisplayName", "location", "records", "record", "summary",
        "curatedRank", "current", "status", "type", "name", "state", "shortDetail", "notes", "headline", "venue", "fullName",
        "broadcasts", "names", "media", "shortName", "week", "number", "season", "day", "groupings", "grouping", "round", "athlete",
        "shortname", "linescores", "value", "tiebreak", "possession", "serving", "league", "slug", "sports", "leagues", "teams",
        "rankings", "ranks", "court", "calendar", "calendarIsWhitelist", "entries", "startDate", "endDate", "color", "alternateColor", "neutralSite",
        firstOnly = setOf("records", "record", "notes"),
    )

    // ---- Answers ----

    /**
     * A schedule answer: its [games], the [day] they're of ("yyyyMMdd"; blank when it doesn't say) and what the
     * competition says of its season: the [days] with games ("yyyyMMdd", in order; empty when it doesn't list them), or
     * for football its [weeks] and which one this is.
     */
    class Board(val games: List<Game>, val day: String = "", val days: List<String> = emptyList(), val week: Week? = null, val weeks: List<Week> = emptyList())

    /** A football week: its number in its part of the season ([type]: before, regular, after), from [start] to [end]. */
    data class Week(val type: Int, val number: Int, val start: Long, val end: Long)

    fun readBoard(o: JSONObject, league: League): Board {
        val about = o.optJSONArray("leagues")?.optJSONObject(0)
        val number = o.optJSONObject("week")?.optInt("number") ?: 0
        val type = o.optJSONObject("season")?.optInt("type") ?: 0
        val weeks = if (league.weekly) about?.each("calendar") { part -> part.each("entries") { week(it, part.text("value")) } }?.flatten().orEmpty() else emptyList()
        val games = if (league.tennis) o.each("events") { tournament(it, league) }.flatten()
        else o.each("events") { game(it, league, if (league.weekly) number else 0) }
        return Board(
            games, dayOf(o.optJSONObject("day")?.text("date").orEmpty()),
            days = if (league.weekly || about == null || !about.optBoolean("calendarIsWhitelist")) emptyList() else days(about.optJSONArray("calendar")),
            week = weeks.firstOrNull { it.type == type && it.number == number }, weeks = weeks,
        )
    }

    /** The days of a season's calendar that is a plain list of them (each at midnight in the US, so its text's day is the day). */
    private fun days(calendar: JSONArray?): List<String> {
        if (calendar == null) return emptyList()
        val out = ArrayList<String>(calendar.length())
        for (i in 0 until calendar.length()) (calendar.opt(i) as? String)?.let { dayOf(it) }?.takeIf { it.isNotEmpty() }?.let { out += it }
        return out
    }

    /** "20270102" of "2027-01-02" or an instant that starts with it; "" for anything else. */
    private fun dayOf(text: String): String = if (Dates.parse(text.take(10)) == null) "" else text.take(10).replace("-", "")

    private fun week(o: JSONObject, type: String): Week? {
        return Week(
            type.toIntOrNull() ?: return null, o.text("value").toIntOrNull() ?: return null,
            Dates.parse(o.text("startDate")) ?: return null, Dates.parse(o.text("endDate")) ?: return null,
        )
    }

    /** A team's own schedule ([schedule]); a soccer one names each game's competition. */
    fun readSchedule(o: JSONObject, league: League): List<Game> = o.each("events") { e ->
        val slug = e.optJSONObject("league")?.text("slug").orEmpty()
        val of = if (league.soccer && slug.isNotEmpty()) League.entries.firstOrNull { it.path == "soccer/$slug" } else league
        game(e, of ?: league, e.optJSONObject("week")?.optInt("number") ?: 0, cup = if (of == null) e.optJSONObject("league")?.text("name").orEmpty() else "")
    }

    fun readTeams(o: JSONObject, league: League): List<Team> =
        o.each("sports") { s -> s.each("leagues") { l -> l.each("teams") { t -> t.optJSONObject("team")?.let { team(it, league) } } }.flatten() }.flatten()

    fun readPlayers(o: JSONObject, league: League): List<Team> = o.each("rankings") { r ->
        r.each("ranks") { it.optJSONObject("athlete")?.let { a -> player(a) } }.map { Team(league.teamKey(it.id), it.name, it.short) }
    }.flatten().distinctBy { it.key }

    /** The players of an answer to [search], in its order; the others it names are not of [league]. */
    fun readFound(o: JSONObject, league: League): List<Team> = o.each("items") { a ->
        player(a).takeIf { it.known && a.text("league") == league.path.substringAfter('/') }?.let { Team.of(league, it) }
    }.distinctBy { it.key }

    private fun team(t: JSONObject, league: League): Team? {
        val s = side(JSONObject().put("team", t), State.SOON)
        return if (s.known) Team.of(league, s) else null
    }

    private fun game(e: JSONObject, league: League, week: Int, cup: String = ""): Game? {
        val c = e.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val start = Dates.parse(e.text("date").ifEmpty { c.text("date") }) ?: return null
        val type = (e.optJSONObject("status") ?: c.optJSONObject("status"))?.optJSONObject("type")
        val mark = markOf(type?.text("name").orEmpty())
        val state = stateOf(type?.text("state").orEmpty(), mark)
        val sides = c.optJSONArray("competitors") ?: return null
        var home: Side? = null
        var away: Side? = null
        for (i in 0 until sides.length()) {
            val s = sides.optJSONObject(i) ?: continue
            if (s.text("homeAway") == "home") home = side(s, state, mark) else away = side(s, state, mark)
        }
        if (home == null || away == null || (!home.known && !away.known)) return null
        val detail = type?.text("shortDetail").orEmpty()
        return Game(
            id = e.text("id").ifEmpty { return null },
            league = league, start = start, state = state, away = away, home = home,
            timed = e.optBoolean("timeValid", c.optBoolean("timeValid", true)) && !detail.equals(Side.TBD, ignoreCase = true),
            mark = mark, detail = detail,
            note = noteOf(c), venue = c.optJSONObject("venue")?.text("fullName").orEmpty(),
            week = week, networks = networks(c), cup = cup, neutral = c.optBoolean("neutralSite"),
        )
    }

    private fun side(s: JSONObject, state: State, mark: Mark = Mark.NONE): Side {
        val t = s.optJSONObject("team") ?: return Side.UNKNOWN
        val name = t.text("displayName").ifEmpty { t.text("name") }
        return Side(
            id = t.text("id"), name = name,
            short = t.text("shortDisplayName").ifEmpty { name },
            abbr = t.text("abbreviation"), place = t.text("location"),
            // The feed says "0" for a game that hasn't started, or never was played.
            score = if (state == State.SOON || mark == Mark.POSTPONED || mark == Mark.CANCELED) null else scoreOf(s),
            winner = s.optBoolean("winner"),
            rank = rankOf(s),
            record = (s.optJSONArray("records") ?: s.optJSONArray("record"))?.optJSONObject(0)?.let { r -> r.text("summary").ifEmpty { r.text("displayValue") } }.orEmpty(),
            color = TeamColors.read(t.text("color")), other = TeamColors.read(t.text("alternateColor")),
        )
    }

    private fun scoreOf(s: JSONObject): String? = when (val v = s.opt("score")) {
        is JSONObject -> v.text("displayValue")
        null, JSONObject.NULL -> ""
        else -> v.toString()
    }.trim().ifEmpty { null }

    private fun rankOf(s: JSONObject): Int = (s.optJSONObject("curatedRank")?.optInt("current") ?: 0).takeIf { it in 1..98 } ?: 0

    private fun noteOf(c: JSONObject): String = c.optJSONArray("notes")?.optJSONObject(0)?.text("headline").orEmpty()

    /** The channels named: a day's schedule lists names, a team's own a name each. */
    private fun networks(c: JSONObject): List<String> = c.each("broadcasts") { b ->
        val names = b.optJSONArray("names")
        if (names != null) (0 until names.length()).map { names.optString(it).trim() }
        else listOf(b.optJSONObject("media")?.text("shortName").orEmpty())
    }.flatten().filter { it.isNotEmpty() }.distinct()

    // ---- Tennis ----

    /** A tournament's men's singles, qualifying left out: a game each, once a player in it is known. */
    private fun tournament(e: JSONObject, league: League): List<Game> {
        val name = e.text("shortName").ifEmpty { e.text("name") }
        val place = e.optJSONObject("venue")?.let { v -> v.text("displayName").ifEmpty { v.text("fullName") } }.orEmpty()
        return e.each("groupings") { g ->
            if (mensSingles(g)) g.each("competitions") { match(it, league, name, place) } else emptyList()
        }.flatten()
    }

    private fun mensSingles(group: JSONObject): Boolean =
        group.optJSONObject("grouping")?.text("displayName").orEmpty().startsWith(MENS_SINGLES, ignoreCase = true)

    private fun match(c: JSONObject, league: League, tournament: String, place: String): Game? {
        val round = c.optJSONObject("round")?.text("displayName").orEmpty()
        if (round.contains("qualif", ignoreCase = true)) return null
        val start = Dates.parse(c.text("date")) ?: return null
        val type = c.optJSONObject("status")?.optJSONObject("type")
        val mark = markOf(type?.text("name").orEmpty())
        val state = stateOf(type?.text("state").orEmpty(), mark)
        val sides = c.optJSONArray("competitors") ?: return null
        if (sides.length() != 2) return null
        val a = sides.optJSONObject(0)?.let { opponent(it, state) } ?: return null
        val b = sides.optJSONObject(1)?.let { opponent(it, state) } ?: return null
        if (!a.known && !b.known) return null
        val court = c.optJSONObject("venue")?.let { v -> listOf(v.text("court"), v.text("fullName")).filter { it.isNotEmpty() }.joinToString(Game.AT) }.orEmpty()
        return Game(
            id = c.text("id").ifEmpty { return null },
            league = league, start = start, state = state, away = a, home = b,
            timed = c.optBoolean("timeValid", true), mark = mark, detail = type?.text("shortDetail").orEmpty(),
            note = tournament, round = round, venue = court.ifEmpty { place }, networks = networks(c),
        )
    }

    private fun opponent(s: JSONObject, state: State): Side {
        // The player's id is the entry's own; the athlete in it has a name and a flag.
        val p = s.optJSONObject("athlete")?.let { a -> player(a).let { if (it.id.isEmpty()) it.copy(id = s.text("id")) else it } }
        if (p == null || !p.known) return Side.UNKNOWN
        val sets = if (state == State.SOON) emptyList() else s.each("linescores") { l ->
            val games = l.optDouble("value", -1.0)
            if (games < 0) null else SetScore(games.toInt(), if (l.isNull("tiebreak")) null else l.optInt("tiebreak"), l.optBoolean("winner"))
        }
        return p.copy(
            winner = s.optBoolean("winner"), rank = rankOf(s), sets = sets,
            score = if (sets.isEmpty()) null else sets.count { it.won }.toString(),
            serving = state == State.LIVE && (s.optBoolean("possession") || s.optBoolean("serving")),
        )
    }

    private fun player(a: JSONObject): Side {
        val name = a.text("displayName")
        return Side(a.text("id"), name, a.text("shortName").ifEmpty { a.text("shortname") }.ifEmpty { name })
    }

    // ---- What the words mean ----

    internal fun markOf(name: String): Mark = when {
        name.contains("POSTPONED") -> Mark.POSTPONED
        name.contains("CANCEL") -> Mark.CANCELED
        name.contains("ABANDON") -> Mark.ABANDONED
        name.contains("SUSPEND") -> Mark.SUSPENDED
        name.contains("DELAY") -> Mark.DELAYED
        name.contains("RETIRED") -> Mark.RETIRED
        name.contains("WALKOVER") -> Mark.WALKOVER
        name.contains("FORFEIT") -> Mark.FORFEIT
        else -> Mark.NONE
    }

    /** A game put off or called off is over, whatever state it's given; one suspended is still being played. */
    private fun stateOf(state: String, mark: Mark): State = when {
        mark == Mark.POSTPONED || mark == Mark.CANCELED || mark == Mark.ABANDONED -> State.OVER
        mark == Mark.SUSPENDED && state != "pre" -> State.LIVE
        state == "in" -> State.LIVE
        state == "post" -> State.OVER
        else -> State.SOON
    }

    private const val MENS_SINGLES = "Men's Singles"

    // ---- Reading ----

    /** The text of [name], trimmed; "" when it's missing, null or not text. */
    private fun JSONObject.text(name: String): String = when (val v = opt(name)) {
        is String -> v.trim()
        is Number -> v.toString()
        else -> ""
    }

    /** What [read] makes of each object in the list [name]; one that can't be read is left out. */
    private inline fun <T : Any> JSONObject.each(name: String, read: (JSONObject) -> T?): List<T> {
        val a: JSONArray = optJSONArray(name) ?: return emptyList()
        val out = ArrayList<T>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val made = try {
                read(o)
            } catch (e: RuntimeException) {
                null
            }
            if (made != null) out += made
        }
        return out
    }
}
