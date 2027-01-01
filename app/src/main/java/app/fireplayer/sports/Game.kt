package app.fireplayer.sports

/** One set of a tennis match for one player: the [games] won, the [tiebreak]'s points when it had one, and whether they [won] it. */
data class SetScore(val games: Int, val tiebreak: Int?, val won: Boolean)

/**
 * One side of a game: a team, a country or a player. [name] is the whole name ("Cleveland Cavaliers"), [short] the one
 * cards show ("Cavaliers"), [place] where it's from when that's part of its name ("Cleveland").
 */
data class Side(
    val id: String,
    val name: String,
    val short: String = name,
    val abbr: String = "",
    val place: String = "",
    /** Null when there's none to show: not started yet, or not given. */
    val score: String? = null,
    val winner: Boolean = false,
    /** A college team's ranking or a player's seed; 0: none. */
    val rank: Int = 0,
    /** Won and lost this season ("12-5"); blank when not given. */
    val record: String = "",
    /** A tennis player's sets. */
    val sets: List<SetScore> = emptyList(),
    /** Whether it's known to be serving. */
    val serving: Boolean = false,
    /** Its own colour, and its second, opaque; 0: not given ([TeamColors]). */
    val color: Int = 0,
    val other: Int = 0,
) {
    /** Who it will be is known. */
    val known: Boolean get() = id.isNotEmpty() && name.isNotEmpty() && !name.equals(TBD, ignoreCase = true)

    companion object {
        const val TBD = "TBD"
        val UNKNOWN = Side("", TBD)
    }
}

/**
 * A game, a match or a tie as last heard of. [home] and [away] as given; [first] and [second] are the order it's shown
 * in: soccer names the home side first, the American leagues the visitors, tennis the players as listed.
 */
data class Game(
    val id: String,
    val league: League,
    val start: Long,
    val state: State,
    val away: Side,
    val home: Side,
    /** Whether the time of [start] is set (else only its day is, or for tennis not even that). */
    val timed: Boolean = true,
    /** What's out of the ordinary about it. */
    val mark: Mark = Mark.NONE,
    /** Where it's got to in the feed's short words: "Q3 4:12", "63'", "HT", "Final/OT". */
    val detail: String = "",
    /** What it's part of: "NBA Cup", a bowl's name, a tennis tournament's. */
    val note: String = "",
    /** A tennis match's round. */
    val round: String = "",
    val venue: String = "",
    /** The football week, 0 in any other sport. */
    val week: Int = 0,
    /** The channels and services said to show it. */
    val networks: List<String> = emptyList(),
    /** The competition's own name when it's a game of one that isn't in [League] (a cup, on a club's page). */
    val cup: String = "",
    /** Played on neither side's ground (a bowl, a cup's final). */
    val neutral: Boolean = false,
) {
    enum class State { SOON, LIVE, OVER }

    enum class Mark { NONE, POSTPONED, CANCELED, SUSPENDED, DELAYED, RETIRED, WALKOVER, ABANDONED, FORFEIT }

    val first: Side get() = if (league.soccer) home else away
    val second: Side get() = if (league.soccer) away else home

    val live: Boolean get() = state == State.LIVE
    val over: Boolean get() = state == State.OVER

    /** Put off, called off or stopped for good: over without a result. */
    val off: Boolean get() = mark == Mark.POSTPONED || mark == Mark.CANCELED || mark == Mark.ABANDONED

    /** A tennis match's court, or where it is when no court is said. */
    val court: String get() = venue.substringBefore(AT)

    /** "NBA", or the cup it's really a game of. */
    val competition: String get() = cup.ifEmpty { league.label }

    /** The keys its sides are followed by ([League.teamKey]). */
    fun has(teamKey: String): Boolean = sideOf(teamKey) != null

    fun sideOf(teamKey: String): Side? = when (teamKey) {
        league.teamKey(away.id) -> away.takeIf { it.known }
        league.teamKey(home.id) -> home.takeIf { it.known }
        else -> null
    }

    companion object {
        /** In a tennis match's [venue], between its court and where that is. */
        const val AT = " \u2022 "
    }
}

/** A team, country or player to choose, follow or look at. [key] is [League.teamKey]'s. */
data class Team(
    val key: String,
    val name: String,
    val short: String = name,
    val abbr: String = "",
    /** As [Side.color] and [Side.other]. */
    val color: Int = 0,
    val other: Int = 0,
) {
    val space: String get() = key.substringBefore(':')
    val id: String get() = key.substringAfter(':')

    companion object {
        /** [s], a side of a game in [league], to follow or look at. */
        fun of(league: League, s: Side) = Team(league.teamKey(s.id), s.name, s.short, s.abbr, s.color, s.other)
    }
}
