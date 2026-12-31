package app.fireplayer.sports

import app.fireplayer.sports.SideNames.Hit
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * Which channels show one game, by what's already on the TV: their names and the guide's programmes. Nothing is tuned
 * or tried. Each is judged by its evidence ([Why], the best first); what speaks against it (another opponent, another
 * day, a replay, another sport) rules it out. Pure.
 *
 * [others]: the competition's other teams, so that one of them named beside a side of this game tells it's another's.
 */
class GameMatch(private val game: Game, others: Collection<Side> = emptyList(), private val zone: TimeZone = TimeZone.getDefault()) {

    /** Why a channel is thought to show the game, the strongest first. [words]: what the page says of it. */
    enum class Why(val words: String) {
        /** Both sides are in the channel's name. */
        CHANNEL("Channel match"),
        /** Both are in a programme on it at the time. */
        GUIDE("Guide match"),
        /** The channel is one side's own. */
        TEAM("Team channel"),
        /** A programme on it at the time is of one side alone, or from where the game is played. */
        LIKELY("Likely match"),
        /** It's of the network said to show the game, or of the tournament or the competition: only a guess. */
        TRY("Try this channel"),
    }

    /** [score]: within one [why], the higher the better. [programme]: the guide's words it's from. */
    data class Evidence(val why: Why, val score: Int, val programme: String? = null) : Comparable<Evidence> {
        override fun compareTo(other: Evidence): Int = compareValuesBy(this, other, { it.why.ordinal }, { -it.score })
    }

    /** Whether its time is known, or only its day. */
    val timed: Boolean get() = game.timed

    private val sport = SportWords.of(game.league)
    private val a = SideNames.of(game.first, game.league)
    private val b = SideNames.of(game.second, game.league)
    private val bothKnown = game.first.known && game.second.known
    private val rivals: List<SideNames> = others.filter { it.known && it.id != game.first.id && it.id != game.second.id }.distinctBy { it.id }
        .map { SideNames.of(it, game.league) }.filter { !it.meets(a) && !it.meets(b) }
    private val networks: List<List<String>> = game.networks.flatMap(SportWords::network).distinct()
    /** The tournament's name without its sponsor's. */
    private val tournament: List<String> =
        if (game.league.tennis) SportsText.words(game.note.substringBefore(" presented by ")).filter { it !in TOURNAMENT_FILL } else emptyList()

    /** Where it's played, by each of its names, without what's the same everywhere when enough is left ("Stade Bollaert-Delelis" is "Bollaert-Delelis Stadium"). */
    private val venues: List<List<String>> = game.venue.substringBefore(" (").split(" - ").mapNotNull { name ->
        val words = SportsText.words(name)
        val own = words.filter { it !in VENUE_FILL }
        own.takeIf { it.size > 1 || (it.singleOrNull()?.length ?: 0) >= 7 } ?: words.takeIf { it.size > 1 && own.isNotEmpty() }
    }
    /** The home side's town, as a programme says where it's from. */
    private val town: List<List<String>> = if (game.home.known && !game.league.tennis) listOf(SportsText.words(game.home.place)).filter { it.isNotEmpty() } else emptyList()

    /** The moments a programme showing the game live can be on: it starts from [earliest] to [latest], and is still on at [mustReach]. */
    val earliest: Long
    val latest: Long
    val mustReach: Long
    /** The game's days ("month * 100 + day") by any clock its channels may go by. */
    private val days: Set<Int>
    private val years: IntRange

    init {
        if (game.timed) {
            // A tennis match starts when the one before it on its court is over.
            earliest = game.start - (if (game.league.tennis) 10 else 5) * HOUR
            latest = game.start + if (game.league.tennis) 3 * HOUR else 40 * MINUTE
            mustReach = game.start + 20 * MINUTE
        } else {
            val day = Boards.dayStart(game.start, zone, 0)
            earliest = day
            latest = day + 24 * HOUR
            mustReach = day
        }
        val c = GregorianCalendar(TimeZone.getTimeZone("UTC"))
        fun day(at: Long): Int { c.timeInMillis = at; return (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH) }
        days = setOf(day(game.start - 8 * HOUR), day(game.start), day(game.start + 10 * HOUR))
        val year = c.get(Calendar.YEAR)
        years = year - 1..year + 1
    }

    /**
     * What a channel's own [name] says for it, with its [group]'s name (the provider's list it's in); null: nothing, or
     * something against.
     */
    fun channel(name: String, group: String? = null): Evidence? {
        val said = Said(name)
        val listed = Said(group.orEmpty())
        if (against(said) || listed.words.any { it in SportWords.NOT_LIVE }) return null
        val ofSport = sport.named(said.words) || sport.named(listed.words)
        val elsewhere = !sport.named(said.words) && sport.foreign(listed.words)
        if (bothKnown) {
            if (both(said, ofSport, NAME_GAP)) return Evidence(Why.CHANNEL, if (ofSport) 2 else 1)
            if (letters(said) && ofSport) return Evidence(Why.CHANNEL, 0)
        }
        if (elsewhere) return null
        // A soccer club's own channel shows other things than its league games, unless it's one of the league's.
        if (own(said, ofSport)) return if (game.league.soccer && !sport.named(said.words)) Evidence(Why.TRY, 2) else Evidence(Why.TEAM, if (ofSport) 1 else 0)
        val words = SportWords.name(name)
        if (networks.any { SportWords.only(words, it) }) return Evidence(Why.TRY, 3)
        if (tournament.isNotEmpty() && SportsText.find(said.words, tournament) >= 0) return Evidence(Why.TRY, 4)
        return if (game.networks.isEmpty() && sport.homes.any { SportWords.only(words, it) }) Evidence(Why.TRY, 1) else null
    }

    /**
     * Whether a channel only thought of by its name ([Why.TRY]) can still have the game when the guide says [title] and
     * [category] are on it then: something of its sport, not another game's nor a talk about it.
     */
    fun suits(title: String, text: String?, category: String?): Boolean {
        val said = Said(title)
        if (said.words.isEmpty()) return true
        val more = Said(text.orEmpty().take(LONGEST_TEXT))
        val kind = SportsText.words(category.orEmpty())
        return (sport.named(said.words) || sport.named(kind) || !sport.foreign(kind) && said.words.any { it in SportWords.ANY_SPORT }) && !against(said) && said.versus.isEmpty() &&
            said.words.none { it in SportWords.AROUND } && !rivalIn(said.words, 0, said.words.size) && !rivalIn(more.words, 0, more.words.size)
    }

    /**
     * What a programme says for the channel it's on: [title], [text] (what it's about) and [category], on from [start]
     * to [stop]; [channel] and [group] tell its sport when it doesn't.
     */
    fun programme(title: String, text: String?, category: String?, start: Long, stop: Long, channel: String = "", group: String? = null): Evidence? {
        if (start < earliest || start > latest || stop <= mustReach) return null
        val said = Said(title)
        if (against(said)) return null
        val more = Said(text.orEmpty().take(LONGEST_TEXT))
        val kind = SportsText.words(category.orEmpty())
        val ofSport = sport.named(said.words) || sport.named(kind) || sport.named(more.words) || sport.named(SportsText.words(channel)) || sport.named(SportsText.words(group.orEmpty()))
        if (sport.foreign(kind) && !sport.named(said.words) && !sport.named(kind)) return null
        // How near its start is to the game's: of two showings the nearer is the live one. Talk of the game comes last.
        val near = 100 - (kotlin.math.abs(start - game.start) / (10 * MINUTE)).toInt().coerceAtMost(60) - if ((said.words + more.words + kind).any { it in SportWords.TALK }) 160 else 0
        if (bothKnown && both(said, ofSport, NAME_GAP)) return Evidence(Why.GUIDE, 100 + near, title)
        if (!notLive(more)) {
            if (bothKnown && both(more, ofSport, TEXT_GAP) && !sport.foreign(more.words)) return Evidence(Why.GUIDE, near, title)
            // A side in the title and the other in the text: "Lakers Basketball", "Tonight the Cavaliers come to town".
            if (bothKnown && split(said, more)) return Evidence(Why.GUIDE, near, title)
        }
        if (own(said, ofSport, programme = true)) return Evidence(Why.LIKELY, near, title)
        if (ofSport && !notLive(more)) {
            if (from(said, more, venues)) return Evidence(Why.LIKELY, near, title)
            if (from(said, more, town.map { listOf("in") + it })) return Evidence(Why.LIKELY, near - 50, title)
        }
        if (tournament.isNotEmpty() && (SportsText.find(said.words, tournament) >= 0 || sport.named(said.words) && SportsText.find(more.words, tournament) >= 0)) {
            return Evidence(Why.TRY, 5, title)
        }
        return null
    }

    /** A text's [words], where it breaks ("|", ":", " - ") and where it says "versus", in the same count. */
    private class Said(text: String) {
        val words = ArrayList<String>()
        /** Words that stand between two opponents. */
        val versus = HashSet<Int>()
        val dates: List<IntArray>
        val years: List<Int>

        init {
            // "@" and "x" between two names are words of their own.
            for (w in SportsText.words(text.replace("@", " at "))) {
                if (w in VERSUS) versus += words.size
                words += w
            }
            dates = Dated.days(text)
            years = words.mapNotNull { w -> if (w.length == 4 && w[0] in "12") w.toIntOrNull()?.takeIf { it in 1930..2099 } else null }
        }
    }

    /** Something that rules it out: not live coverage, another day, another sport or kind of team. */
    private fun against(s: Said): Boolean = notLive(s) || (sport.foreign(s.words) && !sport.named(s.words)) || s.words.any { it in SportWords.OTHER_TEAMS } ||
        (s.dates.isNotEmpty() && s.dates.none { d -> d.any { it in days } }) || s.years.any { it !in years }

    private fun notLive(s: Said): Boolean = s.words.any { it in SportWords.NOT_LIVE } || classic(s.words) || SportWords.NOT_LIVE_PHRASES.any { SportsText.find(s.words, it) >= 0 }

    /** "NBA Classics", not the "Cotton Bowl Classic" or the "Winter Classic". */
    private fun classic(words: List<String>): Boolean = words.indices.any { i -> (words[i] == "classic" || words[i] == "classics") && words.getOrNull(i - 1) !in SportWords.CLASSICS && "live" !in words }

    /** Both sides are named as each other's opponents: near one another, with no other team between. */
    private fun both(s: Said, ofSport: Boolean, gap: Int): Boolean {
        val first = a.find(s.words)
        if (first.isEmpty()) return false
        val second = b.find(s.words)
        for (x in first) for (y in second) {
            val (l, r) = if (x.from <= y.from) x to y else y to x
            if (r.from < l.to || r.from - l.to > gap) continue
            val versus = (l.to until r.from).any { it in s.versus }
            // Two cities, or two short forms, are enough only as "one at the other" in a game of this sport.
            if (!l.sure && !r.sure && !(versus && ofSport)) continue
            if ((!l.sure || !r.sure) && !versus) continue
            if (rivalIn(s.words, l.to, r.from)) continue
            return true
        }
        return false
    }

    /** "CLE @ LAL": the scoreboard's letters for both, one against the other. */
    private fun letters(s: Said): Boolean = s.versus.any { i ->
        val l = s.words.getOrNull(i - 1) ?: return@any false
        val r = s.words.getOrNull(i + 1) ?: return@any false
        (a.lettersAre(l) && b.lettersAre(r)) || (b.lettersAre(l) && a.lettersAre(r))
    }

    /** One side in the title, against nobody else, and the other in the text. */
    private fun split(title: Said, text: Said): Boolean {
        if (title.versus.isNotEmpty() || rivalIn(title.words, 0, title.words.size)) return false
        fun sure(hits: List<Hit>) = hits.any { it.sure }
        return (sure(a.find(title.words)) && sure(b.find(text.words)) || sure(b.find(title.words)) && sure(a.find(text.words))) && !rivalIn(text.words, 0, text.words.size)
    }

    /** The channel or programme is one side's own: that side alone is named, by its whole name or with its sport. */
    private fun own(s: Said, ofSport: Boolean, programme: Boolean = false): Boolean {
        if (s.versus.isNotEmpty()) return false
        val side = listOf(a, b).firstOrNull { n -> n.find(s.words).any { it.sure } } ?: return false
        if (!ofSport && !(side.wholeIn(s.words) && !programme)) return false
        return !rivalIn(s.words, 0, s.words.size) && s.words.none { it in SportWords.AROUND }
    }

    /** "NBA Basketball": "From Delta Center in Salt Lake City." One of [places] is named, nobody else is, and nothing but a game is on. */
    private fun from(title: Said, text: Said, places: List<List<String>>): Boolean = places.any { SportsText.find(text.words, it) >= 0 } && title.versus.isEmpty() &&
        title.words.none { it in SportWords.AROUND } && !rivalIn(title.words, 0, title.words.size) && !rivalIn(text.words, 0, text.words.size)

    private fun rivalIn(words: List<String>, from: Int, to: Int): Boolean =
        to > from && rivals.any { r -> r.find(words).any { it.sure && it.from >= from && it.to <= to } }

    /**
     * What to look for in the channels' names, and in the guide's titles and texts: every channel or programme that has
     * evidence holds at least one of them (as a part of a word, without regard to accents or case).
     */
    fun nameWords(): Set<String> = LinkedHashSet<String>().apply {
        addAll(guideWords())
        // Letters only count in pairs: one side's are enough to find them by.
        addAll(a.letterWords())
        (networks + sport.homes).forEach { net -> net.maxByOrNull { it.length }?.let { add(it) } }
    }

    fun guideWords(): Set<String> = LinkedHashSet<String>().apply {
        if (game.first.known) addAll(a.keywords())
        if (game.second.known) addAll(b.keywords())
        tournament.maxByOrNull { it.length }?.takeIf { it.length >= 4 }?.let { add(it) }
        (venues + town).forEach { v -> v.maxByOrNull { it.length }?.takeIf { it.length >= 3 }?.let { add(it) } }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        /** Words between two opponents at most: in a name or title, and in a text ("the Lakers welcome ... and the Cavaliers"). */
        const val NAME_GAP = 6
        const val TEXT_GAP = 14
        const val LONGEST_TEXT = 600
        val VERSUS = setOf("vs", "v", "versus", "at", "x", "contra")
        val VENUE_FILL = ("arena center centre stadium stade estadio estadi stadio stadion field park coliseum garden gardens memorial community municipal municipale fieldhouse forum " +
            "dome ground bowl the of de la le du al").split(' ').toSet()
        val TOURNAMENT_FILL = setOf("the", "atp", "tennis")
    }
}

/** The days a text names ("12/31", "31.12.", "Dec 31", "31 December", "2026-12-31"), each as "month * 100 + day" read every way it can be. Pure. */
internal object Dated {
    private const val MONTHS = "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
    private val ISO = Regex("""\b(20\d\d)-(\d\d)-(\d\d)\b""")
    private val NUMBERS = Regex("""(?<![\d/.:-])(\d{1,2})([/.-])(\d{1,2})(?:\2(?:\d{4}|\d{2}))?(?![\d/:]|\.\d|-\d|\s?[ap]m)""", RegexOption.IGNORE_CASE)
    private val MONTH_FIRST = Regex("""\b($MONTHS)\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b(?!:\d)""", RegexOption.IGNORE_CASE)
    private val DAY_FIRST = Regex("""\b(\d{1,2})(?:st|nd|rd|th)?\.?\s+($MONTHS)\b""", RegexOption.IGNORE_CASE)

    fun days(text: String): List<IntArray> {
        if (text.none { it.isDigit() }) return emptyList()
        val out = ArrayList<IntArray>()
        for (m in ISO.findAll(text)) out += intArrayOf(m.groupValues[2].toInt() * 100 + m.groupValues[3].toInt())
        if (out.isNotEmpty()) return out
        for (m in NUMBERS.findAll(text)) {
            val x = m.groupValues[1].toInt()
            val y = m.groupValues[3].toInt()
            // "24-6" is a record and "3-1" a score, "24/7" is always, "5.1" is sound: only what's written as a date is one.
            val whole = m.value.count { it == m.groupValues[2][0] } == 2
            if (!whole && (m.groupValues[2] != "/" || (x == 24 && y == 7))) continue
            val both = listOfNotNull(if (x in 1..12 && y in 1..31) x * 100 + y else null, if (y in 1..12 && x in 1..31) y * 100 + x else null)
            if (both.isNotEmpty()) out += both.toIntArray()
        }
        for (m in MONTH_FIRST.findAll(text)) day(m.groupValues[1], m.groupValues[2])?.let { out += intArrayOf(it) }
        for (m in DAY_FIRST.findAll(text)) day(m.groupValues[2], m.groupValues[1])?.let { out += intArrayOf(it) }
        return out
    }

    private fun day(month: String, day: String): Int? {
        val m = "janfebmaraprmayjunjulaugsepoctnovdec".indexOf(month.take(3).lowercase()) / 3 + 1
        return day.toInt().takeIf { it in 1..31 }?.let { m * 100 + it }
    }
}

/** The words that name a sport and its competitions, those that say it's another, and those of channels in general. Pure. */
internal class SportWords private constructor(
    private val own: List<List<String>>,
    private val not: Set<String>,
    /** Channels that are the competition's own. */
    val homes: Set<List<String>>,
) {
    /** Whether [words] name this competition or its sport. */
    fun named(words: List<String>): Boolean = own.any { SportsText.find(words, it) >= 0 }

    /** Whether [words] name another sport. */
    fun foreign(words: List<String>): Boolean = words.any { it in not }

    companion object {
        private fun phrases(text: String): List<List<String>> = text.split('|').map { it.trim().split(' ') }
        private fun set(text: String): Set<String> = text.split(' ').toSet()

        private const val SOCCER = "soccer|football|futbol|futebol|fussball|calcio|premier league|epl|laliga|la liga|champions league|ucl|bundesliga|ligue 1|mls|world cup|nations league|friendly|friendlies|efl|fa cup|copa del rey|carabao cup|dfb pokal"
        private val OWN: Map<League, List<List<String>>> = League.entries.associateWith { l ->
            phrases(
                when (l) {
                    League.NBA -> "nba|basketball|baloncesto|basket"
                    League.COLLEGE_BASKETBALL -> "ncaa|ncaab|ncaam|cbb|college|basketball|march madness"
                    League.NFL -> "nfl|football"
                    League.COLLEGE_FOOTBALL -> "ncaa|ncaaf|cfb|cfp|college|bowl|football"
                    League.NHL -> "nhl|hockey"
                    League.MLB -> "mlb|baseball|beisbol"
                    League.MENS_TENNIS -> "atp|tennis|tenis|wimbledon|roland garros|us open|french open|australian open"
                    League.CONCACAF -> "$SOCCER|concacaf"
                    else -> SOCCER
                },
            )
        }

        /** Sports and leagues with no team of any competition here. */
        private const val ELSEWHERE = "wnba nwsl wsl cricket rugby nrl ufc mma golf pga nascar f1 motogp boxing wwe aew volleyball softball lacrosse wrestling gymnastics handball futsal darts snooker poker afl"
        private val NOT: Map<Sport, Set<String>> = mapOf(
            Sport.BASKETBALL to set("$ELSEWHERE nfl nhl mlb mls ncaaf cfb football hockey baseball soccer futbol tennis atp wta"),
            Sport.FOOTBALL to set("$ELSEWHERE nba nhl mlb mls ncaab ncaam cbb basketball hockey baseball soccer futbol tennis atp wta"),
            Sport.HOCKEY to set("$ELSEWHERE nba nfl mlb mls ncaaf ncaab basketball baseball soccer futbol tennis atp wta football"),
            Sport.BASEBALL to set("$ELSEWHERE nba nfl nhl mls ncaaf ncaab basketball hockey soccer futbol tennis atp wta football"),
            Sport.SOCCER to set("$ELSEWHERE nba nfl nhl mlb ncaa ncaaf ncaab cfb cbb basketball hockey baseball tennis atp wta"),
            Sport.TENNIS to set("$ELSEWHERE nba nfl nhl mlb mls ncaaf ncaab basketball hockey baseball soccer futbol football wta"),
        )

        private val HOMES: Map<League, Set<List<String>>> = mapOf(
            League.NBA to "nba tv", League.NFL to "nfl network|nfl redzone|nfl red zone", League.NHL to "nhl network", League.MLB to "mlb network|mlb strike zone",
            League.MENS_TENNIS to "tennis channel|tennis", League.PREMIER_LEAGUE to "sky sports premier league|premier league", League.LA_LIGA to "laliga tv|la liga tv|laliga",
            League.BUNDESLIGA to "sky sport bundesliga|sky bundesliga|bundesliga", League.LIGUE_1 to "ligue 1", League.CHAMPIONS_LEAGUE to "champions league",
        ).mapValues { phrases(it.value).toSet() }

        private val KEPT = HashMap<League, SportWords>()

        @Synchronized
        fun of(league: League): SportWords = KEPT.getOrPut(league) {
            var not = NOT.getValue(league.sport)
            // A college's teams play the same sports as the professionals': each is the other's "another".
            if (league == League.NBA) not = not + "ncaab" + "ncaam" + "cbb" + "college"
            if (league == League.NFL) not = not + "ncaaf" + "cfb" + "college"
            if (league == League.COLLEGE_BASKETBALL) not = not + "nba"
            if (league == League.COLLEGE_FOOTBALL) not = not + "nfl"
            SportWords(OWN.getValue(league), not, HOMES[league].orEmpty())
        }

        /** A game shown again, or only parts of it. */
        val NOT_LIVE = set("replay replays rerun reair encore highlight highlights recap condensed rewind repeat repeats archive archives vod flashback greatest throwback rewound delayed resumen repeticion")
        /** What a game that's called a "Classic" is. */
        val CLASSICS = set("bowl winter heritage stadium hoops invitational tipoff off holiday thanksgiving christmas rivalry kickoff city")
        val NOT_LIVE_PHRASES = phrases("next game|next match|coming up|road to|full game|full match|best of|re air|catch up|post game|postgame show|press conference|on demand|extended cut|the vault")

        /** Around a game, not the game: a programme of these is no sign that the channel shows it. */
        val AROUND = set("pregame postgame preview review countdown talk podcast radio weekly magazine show insider report news documentary history story legends")

        /** Sound only, or people watching it: worth less than the picture. */
        val TALK = set("radio commentary gameday analysis betting odds bets watchalong reaction updates")

        /** What a sports programme is called when it doesn't say which sport. */
        val ANY_SPORT = set("sport sports live deportes deporte game match")

        /** Teams of the same name that aren't the one that plays. */
        val OTHER_TEAMS = set("women womens ladies wnba ncaaw femenino femenina feminine frauen feminin girls u23 u21 u20 u19 u18 u17 youth academy reserves reserve esports efootball simulated virtual 2k25 2k26 2k27")

        /** The picture's words in a channel's name; after them "+" and a rate ("60") are the picture's too. */
        private val PICTURE = set("hd fhd uhd qhd sd 4k 8k hevc h265 h264 1080p 1080 720p 720 2160p")
        private val RATES = set("60 50 30 25")

        /** What channel names have besides the channel's: countries, picture, copies. */
        private val FILL = PICTURE + set("us usa uk ca can au nz ie en eng english america american 60fps 50fps 30fps fps raw vip hq lq hdr sdr hdr10 dolby atmos east west eastern pacific et pt e w backup alt feed main live channel ppv event only")

        /** A channel's [name] in words, its "+" one of them ("ESPN+" isn't "ESPN"), without what only tells the picture's rate. */
        fun name(name: String): List<String> {
            val out = ArrayList<String>()
            var picture = false
            for (w in SportsText.words(name.replace("+", " plus "))) {
                if (picture && (w == "plus" || w in RATES)) continue
                picture = w in PICTURE
                out += w
            }
            return out
        }

        /** Whether [words] ([name]) are [net] and nothing besides but what any channel's name has: "USA | USA Network HD" is "USA Network". */
        fun only(words: List<String>, net: List<String>): Boolean {
            val at = SportsText.find(words, net)
            return at >= 0 && words.indices.all { it in at until at + net.size || words[it] in FILL }
        }

        /** The names a network the feed gives goes by among channels; none for one that's only an app. */
        fun network(name: String): List<List<String>> {
            val words = SportsText.words(name.replace("+", " plus "))
            val key = words.joinToString(" ")
            if (words.isEmpty() || key in APPS || words.last() == "com") return emptyList()
            return listOf(words) + NETWORKS[key]?.let(::phrases).orEmpty()
        }

        private val APPS = phrases("espn plus|peacock|prime video|nba league pass|apple tv|apple tv plus|paramount plus|hbo max|max|netflix|youtube|nfl plus|mlb tv|espn unlmtd|espn unlimited|fubo|dazn|espn app|disney plus|amazon prime video|nhl tv|espn3|b1g plus|sec network plus|acc network extra|accnx|secn plus|flosports|victory plus")
            .mapTo(HashSet()) { it.joinToString(" ") }

        private val NETWORKS: Map<String, String> = mapOf(
            "fs1" to "fox sports 1", "fs2" to "fox sports 2", "fox sports 1" to "fs1", "fox sports 2" to "fs2", "usa net" to "usa network", "usa" to "usa network",
            "accn" to "acc network", "secn" to "sec network", "btn" to "big ten network|big 10 network", "cbssn" to "cbs sports network", "nfl net" to "nfl network", "nfln" to "nfl network",
            "nhl net" to "nhl network", "nhln" to "nhl network", "mlb net" to "mlb network|mlbn", "mlbn" to "mlb network", "nba tv" to "nbatv", "nbcsn" to "nbc sports network", "espn 2" to "espn2",
            "espn2" to "espn 2", "espnu" to "espn u", "tennis channel" to "tennis", "msgsn" to "msg sportsnet|msg sports net|msg plus", "msg" to "msg network", "yes" to "yes network", "nesn" to "new england sports network",
            "tudn" to "univision tudn", "unimas" to "uni mas", "cw" to "the cw", "ion" to "ion television", "trutv" to "tru tv", "golf" to "golf channel", "sn" to "sportsnet", "sny" to "sportsnet new york",
        )
    }
}
