package app.fireplayer.sports

import app.fireplayer.sports.SportsText.words

/**
 * How channels and guides name one side of a game: its whole name, its short one, what it's commonly called and, for
 * less, its city or its letters. Whole words only ([SportsText]). Pure.
 *
 * A [Hit] is [Hit.sure] when the words are that side's own ("Cavaliers", "Cavs", "Ohio State"); else they may be
 * another's too ("Cleveland", "CLE"), and count only against a sure opponent or with the competition named.
 */
class SideNames private constructor(
    private val whole: List<List<String>>,
    private val sure: List<List<String>>,
    private val loose: List<List<String>>,
    private val letters: Set<String>,
    private val college: Boolean,
) {

    class Hit(val from: Int, val to: Int, val sure: Boolean)

    /** Where this side is named in [words], the surest of overlapping ones. */
    fun find(words: List<String>): List<Hit> {
        val out = ArrayList<Hit>(2)
        fun look(phrases: List<List<String>>, isSure: Boolean) {
            for (p in phrases) {
                var i = SportsText.find(words, p)
                while (i >= 0) {
                    val to = i + p.size
                    if (out.none { i < it.to && to > it.from } && ownName(words, i, to)) out += Hit(i, to, isSure)
                    i = SportsText.find(words, p, i + 1)
                }
            }
        }
        look(sure, true)
        look(loose, false)
        out.sortBy { it.from }
        return out
    }

    /** Whether [words] has its whole name (city and all), which needs nothing else to be it. */
    fun wholeIn(words: List<String>): Boolean = whole.any { p -> SportsText.find(words, p).let { it >= 0 && ownName(words, it, it + p.size) } }

    /** Whether [word] is what a scoreboard calls it ("LAL"). */
    fun lettersAre(word: String): Boolean = word in letters

    /** Whether one of its sure names is one of [other]'s. */
    fun meets(other: SideNames): Boolean = sure.any { it in other.sure || it in other.loose } || loose.any { it in other.sure }

    /** Not a part of another's name: "Michigan" in "Michigan State", "Ireland" in "Northern Ireland". */
    private fun ownName(words: List<String>, from: Int, to: Int): Boolean {
        val before = words.getOrNull(from - 1)
        val after = words.getOrNull(to)
        val phrase = words.subList(from, to)
        if (college && (after in COLLEGE_AFTER || before in COLLEGE_BEFORE) && whole.none { w -> within(words, from, to, w) }) return false
        return NOT_WITH[phrase.joinToString(" ")]?.none { x -> x == before || x == after } != false
    }

    /** Whether [name] stands around the words from [from] to [to]: they're only its middle. */
    private fun within(words: List<String>, from: Int, to: Int, name: List<String>): Boolean {
        var i = SportsText.find(words, name)
        while (i >= 0) {
            if (i <= from && i + name.size >= to && (i < from || i + name.size > to)) return true
            i = SportsText.find(words, name, i + 1)
        }
        return false
    }

    /** The words to look for in a database first: one of each way it's named, the longest (so the rarest). */
    fun keywords(): Set<String> = (sure + loose).mapNotNullTo(LinkedHashSet()) { p -> p.maxByOrNull { it.length }?.takeIf { it.length >= 3 } }

    /** What it's scored as, for the same. */
    fun letterWords(): Set<String> = letters

    /** Every word of every way it's named, its letters too: what a viewer may type for it. */
    fun allWords(): Set<String> = (sure + loose).flatMapTo(LinkedHashSet(letters)) { it }

    companion object {
        /** [side] of a game of [league]. */
        fun of(side: Side, league: League): SideNames = if (league.tennis) player(side) else team(side, league)

        private fun team(side: Side, league: League): SideNames {
            val name = words(side.name)
            val short = words(side.short)
            val place = words(side.place)
            val college = league.everyone != 0
            val sure = LinkedHashSet<List<String>>()
            val loose = LinkedHashSet<List<String>>()
            sure += name
            for (called in NICKNAMES[name.joinToString(" ")].orEmpty()) (if (called.startsWith("~")) loose else sure) += called.removePrefix("~").split(' ')
            when {
                // A college's short name and place are the school's; its team's name ("Tigers") is a dozen others' too.
                college -> { sure += short; sure += place }
                league.soccer -> {
                    val bare = name.filter { it !in CLUB_WORDS }.ifEmpty { name }
                    // An American club without its "FC" is only its city.
                    (if (league == League.MLS && bare == place.filter { it !in CLUB_WORDS } && bare != name) loose else sure) += bare
                    (if (short == name || short == bare) sure else if (short.singleOrNull() in SHARED) loose else sure) += short
                }
                else -> { sure += short; loose += place }
            }
            sure.removeAll { it.isEmpty() || it.singleOrNull()?.let { w -> w.length < 2 } == true }
            loose.removeAll { it.isEmpty() || it in sure }
            val letters = words(side.abbr).singleOrNull()?.takeIf { it.length >= 2 }?.let { a -> setOf(a) + LETTERS["${league.key}:$a"].orEmpty() }.orEmpty()
            return SideNames(
                listOf(name).filter { it.size > 1 || !league.soccer && !college }, sure.sortedByDescending { it.size }, loose.sortedByDescending { it.size }, letters, college,
            )
        }

        /** A tennis player: the whole name either way round, the family name, or a part of a double one. */
        private fun player(side: Side): SideNames {
            val name = words(side.name)
            // "R. Bautista Agut": what follows the initial is the family name.
            val family = words(side.short).let { if (it.size > 1 && it[0].length == 1) it.drop(1) else name.takeLast(1) }
            val sure = LinkedHashSet<List<String>>()
            sure += name
            if (name.size > 1) sure += name.takeLast(1) + name.dropLast(1)
            sure += family
            if (family.size > 1) family.filterTo(ArrayList()) { it.length >= 4 && it !in PARTICLES }.forEach { sure += listOf(it) }
            sure.removeAll { it.isEmpty() || it.singleOrNull()?.let { w -> w.length < 3 } == true }
            return SideNames(listOf(name), sure.sortedByDescending { it.size }, emptyList(), emptySet(), false)
        }

        private val PARTICLES = setOf("van", "von", "der", "den", "della", "del")

        /** Parts of a club's name that say only that it is one. */
        private val CLUB_WORDS = ("fc cf afc sc ac as ssc ss sl rc rcd cd ud sd ca fk sk nk bk if krc kv tsg vfb vfl sv fsv ogc losc 1 04 05 09 1899 1910 1846 club").split(' ').toSet() - "club"

        /** A soccer club's short name that isn't enough by itself. */
        private val SHARED = setOf("united", "city", "real", "athletic", "racing", "union", "sporting", "inter", "milan", "madrid", "manchester")

        /** After a school's name, these make it another's: "Texas Tech", "Miami (OH)". */
        private val COLLEGE_AFTER = ("state st tech southern a am christian international atlantic gulf poly valley baptist central northern western eastern oh ohio " +
            "monroe lafayette wilmington greensboro asheville birmingham martin chattanooga corpus arlington rio dallas permian pine wesleyan upstate denton").split(' ').toSet()

        /** Before it, these do: "North Texas", "Western Michigan". */
        private val COLLEGE_BEFORE = "north south east west northern southern eastern western central middle southeast southeastern northwestern southwestern northeastern coastal".split(' ').toSet()

        /** Names that are another's with one of these words beside them. */
        private val NOT_WITH: Map<String, Set<String>> = mapOf(
            "inter" to setOf("miami", "milan"), "ireland" to setOf("northern"), "guinea" to setOf("equatorial", "bissau", "papua", "new"), "congo" to setOf("dr"),
            "sudan" to setOf("south"), "korea" to setOf("north", "dpr"), "samoa" to setOf("american"), "milan" to setOf("inter"), "sporting" to setOf("gijon", "kansas", "kc", "sky", "news"),
            "real" to setOf("madrid", "salt"), "rangers" to setOf("queens", "park", "berwick"), "hawks" to setOf("sea"), "sox" to emptySet(), "city" to emptySet(),
        )

        /** The letters scoreboards use where the feed's are others. */
        private val LETTERS: Map<String, List<String>> = ("nba:gs=gsw nba:no=nop nba:ny=nyk nba:sa=sas nba:wsh=was nba:utah=uta nba:phx=pho nba:cha=cho nba:bkn=brk " +
            "nfl:wsh=was nfl:jax=jac nhl:tb=tbl nhl:la=lak nhl:nj=njd nhl:sj=sjs nhl:wsh=was nhl:mtl=mon nhl:cbj=clb " +
            "mlb:chw=cws mlb:wsh=was mlb:sf=sfg mlb:sd=sdp mlb:tb=tbr mlb:kc=kcr mlb:ari=az").split(' ').associate { it.substringBefore('=') to listOf(it.substringAfter('=')) }

        /** What teams are also called, by their names in the feed ("~": others are called that too). */
        private val NICKNAMES: Map<String, List<String>> by lazy {
            val out = HashMap<String, List<String>>()
            for (line in CALLED.trimIndent().split('\n', ';')) {
                val (name, called) = line.split('=', limit = 2).takeIf { it.size == 2 } ?: continue
                out[name.trim()] = called.split('|').map { it.trim() }
            }
            out
        }

        private const val CALLED = """
            boston celtics=celts;cleveland cavaliers=cavs;dallas mavericks=mavs;golden state warriors=dubs|gsw;la clippers=los angeles clippers|clips;los angeles lakers=la lakers
            memphis grizzlies=grizz;minnesota timberwolves=t wolves|twolves|wolves;new orleans pelicans=pels;new york knicks=ny knicks;oklahoma city thunder=okc thunder|okc
            philadelphia 76ers=sixers|philly;portland trail blazers=trailblazers|blazers;toronto raptors=raps
            jacksonville jaguars=jags;kansas city chiefs=kc chiefs;las vegas raiders=lv raiders;los angeles chargers=la chargers;los angeles rams=la rams;minnesota vikings=vikes
            new england patriots=pats;new york giants=ny giants;new york jets=ny jets;san francisco 49ers=sf 49ers|niners;tampa bay buccaneers=tb buccaneers|bucs
            carolina hurricanes=canes;columbus blue jackets=jackets;colorado avalanche=avs;los angeles kings=la kings;montreal canadiens=canadiens|habs;nashville predators=preds
            new jersey devils=nj devils;new york islanders=ny islanders|isles;new york rangers=ny rangers;ottawa senators=sens;pittsburgh penguins=pens;san jose sharks=sj sharks
            st louis blues=saint louis blues;tampa bay lightning=tb lightning;toronto maple leafs=leafs;utah mammoth=mammoth;vancouver canucks=nucks;vegas golden knights=vgk|~knights
            washington capitals=caps
            arizona diamondbacks=d backs|dbacks;athletics=oakland athletics|oakland as;boston red sox=redsox;chicago white sox=whitesox;kansas city royals=kc royals
            los angeles angels=la angels;los angeles dodgers=la dodgers;new york mets=ny mets;new york yankees=ny yankees|yanks;philadelphia phillies=phils
            san diego padres=sd padres;san francisco giants=sf giants;st louis cardinals=saint louis cardinals|stl cardinals;tampa bay rays=tb rays;toronto blue jays=bluejays|jays;washington nationals=nats
            aston villa=~villa;brighton hove albion=brighton|brighton and hove albion|brighton hove;crystal palace=~palace;leeds united=leeds|leeds utd;liverpool=lfc
            manchester city=man city|man c|mcfc;manchester united=man united|man utd|manchester utd|man u|mufc;newcastle united=newcastle|newcastle utd;nottingham forest=nottm forest|notts forest|~forest
            tottenham hotspur=tottenham|spurs|thfc;west ham united=west ham|west ham utd;wolverhampton wanderers=wolverhampton|wolves;sheffield united=sheffield utd|sheff utd|sheff united
            leicester city=leicester;ipswich town=ipswich;coventry city=coventry;hull city=hull;norwich city=norwich;birmingham city=birmingham;middlesbrough=boro
            athletic club=athletic bilbao|athletic de bilbao|~athletic;atletico madrid=atletico de madrid|atl madrid|at madrid|atleti|atletico;barcelona=barca|fcb|barcellona|barcelone;celta vigo=celta de vigo|celta
            deportivo la coruna=deportivo de la coruna|depor;racing santander=racing de santander|~racing;rayo vallecano=rayo;real betis=betis;real madrid=r madrid|rmadrid
            real oviedo=oviedo;real sociedad=sociedad|la real;sevilla=seville;alaves=deportivo alaves;mallorca=real mallorca
            internazionale=inter milan|internazionale milano|~inter;ac milan=~milan;juventus=juve;as roma=roma;bayern munich=bayern munchen|bayern monaco|bayern;borussia dortmund=dortmund|bvb
            borussia monchengladbach=monchengladbach|m gladbach|gladbach;bayer leverkusen=leverkusen;rb leipzig=leipzig;eintracht frankfurt=frankfurt|eintracht;werder bremen=bremen|werder
            fc cologne=koln|cologne;hamburg sv=hamburger sv|hamburg|hsv;vfb stuttgart=stuttgart;vfl wolfsburg=wolfsburg;st pauli=sankt pauli
            paris saint germain=paris sg|paris st germain|psg;marseille=olympique de marseille|olympique marseille;lyon=olympique lyonnais|olympique lyon;lille=losc lille;stade rennais=rennes
            sporting cp=sporting lisbon|sporting portugal|~sporting;fc porto=porto;ajax amsterdam=ajax;psv eindhoven=psv;club brugge=club bruges|brugge|bruges;olympiacos=olympiakos
            red star belgrade=crvena zvezda;shakhtar donetsk=shakhtar;slavia prague=slavia praha;f c kobenhavn=copenhagen|kobenhavn;union st gilloise=union saint gilloise|union sg
            lafc=los angeles fc|la fc;la galaxy=los angeles galaxy|galaxy;new york city fc=nycfc|new york city;red bull new york=new york red bulls|ny red bulls|red bulls;new york red bulls=ny red bulls|red bulls
            sporting kansas city=sporting kc|skc;seattle sounders fc=seattle sounders|sounders;portland timbers=timbers;new england revolution=revs|~revolution;real salt lake=rsl
            san jose earthquakes=quakes|earthquakes;colorado rapids=rapids;vancouver whitecaps=whitecaps;d c united=dc united;houston dynamo fc=houston dynamo|dynamo;chicago fire fc=chicago fire
            united states=usa|usmnt|estados unidos;south korea=korea republic|korea;north korea=korea dpr;turkiye=turkey;czechia=czech republic;ivory coast=cote divoire;bosnia herzegovina=bosnia and herzegovina|bosnia
            congo dr=dr congo;cape verde=cabo verde;iran=ir iran;republic of ireland=ireland;netherlands=holland|paises bajos;mexico=el tri;england=inglaterra;spain=espana;germany=alemania|deutschland
            france=francia;brazil=brasil;switzerland=suiza;japan=japon;croatia=croacia;morocco=marruecos;wales=gales;scotland=escocia;italy=italia;belgium=belgica;trinidad and tobago=trinidad tobago|trinidad
            north macedonia=macedonia;saudi arabia=arabia saudita;new zealand=nueva zelanda;canada=canmnt
            uconn huskies=connecticut;ole miss rebels=mississippi;lsu tigers=louisiana state;byu cougars=brigham young;tcu horned frogs=texas christian;smu mustangs=southern methodist;usc trojans=southern california|southern cal
            ucf knights=central florida;pittsburgh panthers=pitt;north carolina tar heels=unc|tar heels;nc state wolfpack=north carolina state|n c state;app state mountaineers=appalachian state|appalachian st
            alabama crimson tide=crimson tide|bama;ohio state buckeyes=buckeyes|ohio st;michigan state spartans=michigan st|mich st;florida state seminoles=fsu|florida st|seminoles;penn state nittany lions=penn st|nittany lions
            missouri tigers=mizzou;california golden bears=cal|cal bears;massachusetts minutemen=umass;miami hurricanes=miami fl|miami florida;miami oh redhawks=miami ohio|miami oh;notre dame fighting irish=fighting irish
            texas longhorns=longhorns;oklahoma sooners=sooners;kansas jayhawks=jayhawks;arkansas razorbacks=razorbacks;nebraska cornhuskers=cornhuskers|huskers;duke blue devils=blue devils;gonzaga bulldogs=zags
            texas a m aggies=texas a m|texas am|tamu;oklahoma state cowboys=oklahoma st|ok state;iowa state cyclones=iowa st;kansas state wildcats=kansas st|k state;arizona state sun devils=arizona st|sun devils
            mississippi state bulldogs=mississippi st|miss state;washington state cougars=washington st|wazzu;oregon state beavers=oregon st;boise state broncos=boise st;san diego state aztecs=san diego st|sdsu
            st john s red storm=st johns|saint johns;st johns red storm=saint johns;saint mary s gaels=saint marys|st marys;saint marys gaels=st marys;florida atlantic owls=fau;virginia commonwealth rams=vcu
        """
    }
}
