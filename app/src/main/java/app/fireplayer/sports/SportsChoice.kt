package app.fireplayer.sports

import app.fireplayer.live.SavedGroup
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Someone or something of Sports to follow or look at: a team, country or player in [league], or [league] itself. */
data class Entry(val league: League, val team: Team? = null) {
    /** One key for each, whichever competition a soccer team was found in. */
    val key: String get() = team?.key ?: league.key
    val name: String get() = team?.short ?: league.label
}

/**
 * What a profile chose for Sports: the competitions shown, who it follows, its rows' order and which are hidden, and
 * what it looked at last. Kept as one text per profile ([text], [read]); nothing of it is shared with another profile.
 * Pure.
 */
data class SportsChoice(
    /** The competitions shown. */
    val leagues: Set<League> = emptySet(),
    /** Competitions followed whole: every game of theirs counts as the viewer's (all of men's tennis). */
    val whole: Set<League> = emptySet(),
    /** Teams, countries and players followed, in the order they were chosen; each with the competition it was found in. */
    val follows: List<Entry> = emptyList(),
    /** The rows as the viewer ordered them ([SportsRows]); empty: the usual order. */
    val order: List<String> = emptyList(),
    /** The rows the viewer hid. */
    val hidden: Set<String> = emptySet(),
    /** Teams, players and competitions looked at, the last first. */
    val seen: List<Entry> = emptyList(),
    /** The saved channel group Recent Sports Channels is of. */
    val group: String = SavedGroup.SPORTS,
    /** Home's row of games ([SportsRows.home]): only the viewer's own; only those on now. */
    val homeMine: Boolean = false,
    val homeLive: Boolean = false,
) {

    /** The keys followed ([Team.key]). */
    val keys: Set<String> by lazy(LazyThreadSafetyMode.NONE) { follows.mapNotNullTo(HashSet()) { it.team?.key } }

    /** The competitions whose games are needed: those shown and those someone followed plays in. */
    val needed: Set<League> get() = LinkedHashSet<League>().apply {
        addAll(leagues)
        addAll(whole)
        follows.mapTo(this) { it.league }
    }

    /**
     * The competitions Home's row needs: all of [needed], or, with only the viewer's own games in it, those someone
     * followed is known to play in: a club in every soccer competition shown.
     */
    val homeNeeds: Set<League> get() = if (!homeMine) needed else LinkedHashSet<League>().apply {
        addAll(whole)
        follows.mapTo(this) { it.league }
        val spaces = follows.mapTo(HashSet()) { it.league.space }
        leagues.filterTo(this) { it.space in spaces }
    }

    /** The college competitions that need every team's games, not only the ranked ones': a team in one is followed. */
    val wide: Set<League> get() = follows.mapTo(LinkedHashSet()) { it.league }.filterTo(LinkedHashSet()) { it.everyone > 0 }

    fun follows(e: Entry): Boolean = if (e.team == null) e.league in whole else e.team.key in keys

    /** Whether [g] is one of the viewer's: a side they follow plays in it, or they follow its whole competition. */
    fun mine(g: Game): Boolean =
        (g.league in whole && g.cup.isEmpty()) || g.league.teamKey(g.home.id) in keys || g.league.teamKey(g.away.id) in keys

    // ---- Changes ------------------------------------------------------------------------------------------------------

    fun show(league: League, on: Boolean): SportsChoice = copy(leagues = leagues.with(league, on))

    fun follow(e: Entry, on: Boolean): SportsChoice = when {
        e.team == null -> copy(whole = whole.with(e.league, on))
        !on -> copy(follows = follows.filter { it.key != e.key })
        e.team.key in keys || follows.size >= MOST_FOLLOWED -> this
        else -> copy(follows = follows + e)
    }

    fun hide(row: String, on: Boolean): SportsChoice = copy(hidden = hidden.with(row, on))

    /** [e] was looked at: it goes first, once. */
    fun saw(e: Entry): SportsChoice = copy(seen = (listOf(e) + seen.filter { it.key != e.key }).take(MOST_SEEN))

    // ---- Kept as text ---------------------------------------------------------------------------------------------------

    fun text(): String = JSONObject().apply {
        list("leagues", leagues.map { it.key })
        list("whole", whole.map { it.key })
        list("order", order)
        list("hidden", hidden.toList())
        entries("follows", follows)
        entries("seen", seen)
        if (group != SavedGroup.SPORTS) put("group", group)
        if (homeMine) put("homeMine", true)
        if (homeLive) put("homeLive", true)
    }.toString()

    private fun JSONObject.list(name: String, items: List<String>) {
        if (items.isNotEmpty()) put(name, JSONArray(items))
    }

    private fun JSONObject.entries(name: String, items: List<Entry>) {
        if (items.isNotEmpty()) put(name, JSONArray().also { a ->
            for (e in items) a.put(JSONObject().put("league", e.league.key).apply { e.team?.let { put("team", GameJson.of(it)) } })
        })
    }

    companion object {
        /** The most teams and players one profile follows. */
        const val MOST_FOLLOWED = 60
        const val MOST_SEEN = 12

        private fun <T> Set<T>.with(item: T, on: Boolean): Set<T> = if (on) this + item else this - item

        /** What [text] kept; nothing chosen when there's none, or it can't be read. */
        fun read(text: String?): SportsChoice {
            if (text.isNullOrEmpty()) return SportsChoice()
            return try {
                val o = JSONObject(text)
                fun words(name: String): List<String> = o.optJSONArray(name)?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty().filter { it.isNotEmpty() }.distinct()
                fun leagues(name: String): Set<League> = words(name).mapNotNullTo(LinkedHashSet()) { League.of(it) }
                fun entries(name: String): List<Entry> = o.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty().mapNotNull { e ->
                    val league = League.of(e.optString("league")) ?: return@mapNotNull null
                    val team = e.optJSONObject("team")
                    // Whoever can't be told apart any more isn't followed as someone else.
                    if (team == null) Entry(league) else GameJson.team(team)?.takeIf { it.space == league.space }?.let { Entry(league, it) }
                }.distinctBy { it.key }
                SportsChoice(
                    leagues("leagues"), leagues("whole"), entries("follows").filter { it.team != null },
                    words("order"), words("hidden").toSet(), entries("seen").take(MOST_SEEN),
                    o.optString("group").ifEmpty { SavedGroup.SPORTS },
                    o.optBoolean("homeMine"), o.optBoolean("homeLive"),
                )
            } catch (e: JSONException) {
                SportsChoice()
            }
        }
    }
}
