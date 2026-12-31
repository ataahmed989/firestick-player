package app.fireplayer.sports

/** What a competition's games are: how they're read, worded and matched to channels. */
enum class Sport(val label: String) {
    BASKETBALL("Basketball"), SOCCER("Soccer"), FOOTBALL("Football"), HOCKEY("Hockey"), BASEBALL("Baseball"), TENNIS("Tennis"),
}

/**
 * The competitions Sports has: the seventeen Glass Home has, under the same keys. [path] is ESPN's address for one.
 * [weekly]: its schedule comes a week at a time (football). [countries]: national teams play in it. [everyone]: ESPN's
 * number for all of a college sport's teams (left to itself it gives only the ranked ones' games); 0: always all.
 */
enum class League(
    val key: String,
    val path: String,
    val label: String,
    val sport: Sport,
    val weekly: Boolean = false,
    val countries: Boolean = false,
    val everyone: Int = 0,
) {
    NBA("nba", "basketball/nba", "NBA", Sport.BASKETBALL),
    PREMIER_LEAGUE("epl", "soccer/eng.1", "Premier League", Sport.SOCCER),
    LA_LIGA("laliga", "soccer/esp.1", "La Liga", Sport.SOCCER),
    CHAMPIONS_LEAGUE("ucl", "soccer/uefa.champions", "Champions League", Sport.SOCCER),
    LIGUE_1("ligue1", "soccer/fra.1", "Ligue 1", Sport.SOCCER),
    BUNDESLIGA("bundesliga", "soccer/ger.1", "Bundesliga", Sport.SOCCER),
    MLS("mls", "soccer/usa.1", "MLS", Sport.SOCCER),
    NFL("nfl", "football/nfl", "NFL", Sport.FOOTBALL, weekly = true),
    COLLEGE_FOOTBALL("college-football", "football/college-football", "College Football", Sport.FOOTBALL, weekly = true, everyone = 80),
    COLLEGE_BASKETBALL("college-basketball", "basketball/mens-college-basketball", "College Basketball", Sport.BASKETBALL, everyone = 50),
    MENS_TENNIS("atp", "tennis/atp", "Men's Tennis", Sport.TENNIS),
    NHL("nhl", "hockey/nhl", "NHL", Sport.HOCKEY),
    MLB("mlb", "baseball/mlb", "MLB", Sport.BASEBALL),
    WORLD_CUP("worldcup", "soccer/fifa.world", "World Cup", Sport.SOCCER, countries = true),
    NATIONS_LEAGUE("nations", "soccer/uefa.nations", "Nations League", Sport.SOCCER, countries = true),
    CONCACAF("concacaf", "soccer/concacaf.nations.league", "CONCACAF Nations League", Sport.SOCCER, countries = true),
    FRIENDLIES("friendlies", "soccer/fifa.friendly", "International Friendlies", Sport.SOCCER, countries = true),
    ;

    val soccer: Boolean get() = sport == Sport.SOCCER
    val tennis: Boolean get() = sport == Sport.TENNIS

    /**
     * Where a team's id counts ([teamKey]): a soccer club or country has one id in every competition it plays in, so
     * following it follows it in all of them. Any other competition's ids are its own: the same number, or the same
     * name (a college's football and basketball teams), is another team elsewhere.
     */
    val space: String get() = if (soccer) SOCCER else key

    /** The key a team or player of this competition is followed and remembered by. */
    fun teamKey(id: String): String = "$space:$id"

    companion object {
        const val SOCCER = "soccer"

        fun of(key: String?): League? = entries.firstOrNull { it.key == key }

        /** The competitions a team key ([teamKey]) can be of. */
        fun inSpace(space: String): List<League> = entries.filter { it.space == space }

        /** The rows' order until the viewer changes it: these three, then the others as listed. */
        val DEFAULT_ORDER: List<League> = listOf(PREMIER_LEAGUE, NBA, LA_LIGA).let { first -> first + entries.filter { it !in first } }
    }
}
