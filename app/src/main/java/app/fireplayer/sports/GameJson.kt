package app.fireplayer.sports

import org.json.JSONArray
import org.json.JSONObject

/** Games, teams and schedule pages as the cache keeps them: only what isn't the usual value is written. Pure. */
internal object GameJson {

    fun of(read: Read): JSONObject = JSONObject().put("at", read.at).put("games", ofGames(read.board.games)).apply {
        if (read.page.day.isNotEmpty()) put("page", read.page.day)
        read.page.week?.let { put("pageWeek", week(it)) }
        if (read.board.day.isNotEmpty()) put("day", read.board.day)
        if (read.board.days.isNotEmpty()) put("days", JSONArray(read.board.days))
        read.board.week?.let { put("week", week(it)) }
        if (read.board.weeks.isNotEmpty()) put("weeks", JSONArray().also { a -> read.board.weeks.forEach { w -> a.put(week(w)) } })
    }

    fun read(o: JSONObject): Read {
        val days = o.optJSONArray("days")
        return Read(
            Page(o.optString("page"), week(o.optJSONArray("pageWeek"))), o.optLong("at"),
            Espn.Board(
                games(o.optJSONArray("games")), o.optString("day"),
                if (days == null) emptyList() else List(days.length()) { days.optString(it) },
                week(o.optJSONArray("week")), o.optJSONArray("weeks").map { a: JSONArray -> week(a) },
            ),
        )
    }

    private fun week(w: Espn.Week) = JSONArray().put(w.type).put(w.number).put(w.start).put(w.end)
    private fun week(a: JSONArray?): Espn.Week? = if (a == null) null else Espn.Week(a.optInt(0), a.optInt(1), a.optLong(2), a.optLong(3))

    fun ofGames(games: List<Game>): JSONArray = JSONArray().also { a -> for (g in games) a.put(of(g)) }

    fun games(a: JSONArray?): List<Game> = a.map { o: JSONObject -> game(o) }

    private fun of(g: Game): JSONObject = JSONObject().put("id", g.id).put("league", g.league.key).put("start", g.start)
        .put("away", of(g.away)).put("home", of(g.home)).apply {
            if (g.state != Game.State.SOON) put("state", g.state.name)
            if (g.mark != Game.Mark.NONE) put("mark", g.mark.name)
            if (!g.timed) put("untimed", true)
            text("detail", g.detail); text("note", g.note); text("round", g.round); text("venue", g.venue); text("cup", g.cup)
            if (g.week != 0) put("week", g.week)
            if (g.neutral) put("neutral", true)
            if (g.networks.isNotEmpty()) put("on", JSONArray(g.networks))
        }

    private fun game(o: JSONObject): Game? {
        val on = o.optJSONArray("on")
        return Game(
            o.optString("id"), League.of(o.optString("league")) ?: return null, o.optLong("start"),
            Game.State.entries.firstOrNull { it.name == o.optString("state") } ?: Game.State.SOON,
            side(o.optJSONObject("away")), side(o.optJSONObject("home")), timed = !o.optBoolean("untimed"),
            mark = Game.Mark.entries.firstOrNull { it.name == o.optString("mark") } ?: Game.Mark.NONE,
            detail = o.optString("detail"), note = o.optString("note"), round = o.optString("round"), venue = o.optString("venue"),
            week = o.optInt("week"), networks = if (on == null) emptyList() else List(on.length()) { on.optString(it) }, cup = o.optString("cup"),
            neutral = o.optBoolean("neutral"),
        )
    }

    private fun of(s: Side): JSONObject = JSONObject().put("id", s.id).put("name", s.name).apply {
        if (s.short != s.name) put("short", s.short)
        text("abbr", s.abbr); text("place", s.place); text("logo", s.logo); text("score", s.score); text("record", s.record)
        if (s.winner) put("won", true)
        if (s.rank != 0) put("rank", s.rank)
        if (s.serving) put("serving", true)
        color("color", s.color); color("other", s.other)
        // A set: games won, whether it was won (1 or 0), and the tiebreak's points when there was one.
        if (s.sets.isNotEmpty()) put("sets", JSONArray().also { a ->
            for (x in s.sets) a.put(JSONArray().put(x.games).put(if (x.won) 1 else 0).also { if (x.tiebreak != null) it.put(x.tiebreak) })
        })
    }

    private fun side(o: JSONObject?): Side {
        if (o == null) return Side.UNKNOWN
        val name = o.optString("name")
        return Side(
            o.optString("id"), name, o.optString("short").ifEmpty { name }, o.optString("abbr"), o.optString("place"),
            o.optString("logo").ifEmpty { null }, o.optString("score").ifEmpty { null }, o.optBoolean("won"), o.optInt("rank"), o.optString("record"),
            o.optJSONArray("sets").map { a: JSONArray -> SetScore(a.optInt(0), if (a.length() > 2) a.optInt(2) else null, a.optInt(1) == 1) },
            o.optBoolean("serving"), o.optInt("color"), o.optInt("other"),
        )
    }

    fun ofTeams(teams: List<Team>): JSONArray = JSONArray().also { a -> for (t in teams) a.put(of(t)) }

    fun of(t: Team): JSONObject = JSONObject().put("key", t.key).put("name", t.name).apply {
        if (t.short != t.name) put("short", t.short)
        text("abbr", t.abbr); text("logo", t.logo)
        color("color", t.color); color("other", t.other)
    }

    fun teams(a: JSONArray?): List<Team> = a.map { o: JSONObject -> team(o) }

    fun team(o: JSONObject): Team? {
        val key = o.optString("key")
        val name = o.optString("name")
        if (key.substringAfter(':', "").isEmpty() || name.isEmpty()) return null
        return Team(key, name, o.optString("short").ifEmpty { name }, o.optString("abbr"), o.optString("logo").ifEmpty { null }, o.optInt("color"), o.optInt("other"))
    }

    private fun JSONObject.text(name: String, value: String?) {
        if (!value.isNullOrEmpty()) put(name, value)
    }

    private fun JSONObject.color(name: String, value: Int) {
        if (value != 0) put(name, value)
    }

    /** What [make] makes of each entry of its kind; the others, and those it makes nothing of, are left out. */
    private inline fun <reified A : Any, T : Any> JSONArray?.map(make: (A) -> T?): List<T> {
        if (this == null || length() == 0) return emptyList()
        val out = ArrayList<T>(length())
        for (i in 0 until length()) (opt(i) as? A)?.let(make)?.let { out += it }
        return out
    }
}
