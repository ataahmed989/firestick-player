package app.fireplayer.sports

import app.fireplayer.sports.GameMatch.Why
import app.fireplayer.vod.data.Dates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which channels are taken to show a game, on made-up channel names and programmes in the shapes playlists and guides use. */
class GameMatchTest {

    private fun at(text: String) = Dates.parse(text)!!

    private fun side(name: String, short: String, abbr: String, place: String = name.substringBeforeLast(' ')) = Side(name, name, short, abbr, place)
    private val lakers = side("Los Angeles Lakers", "Lakers", "LAL")
    private val cavs = side("Cleveland Cavaliers", "Cavaliers", "CLE")
    private val celtics = side("Boston Celtics", "Celtics", "BOS")
    private val clippers = side("LA Clippers", "Clippers", "LAC", "LA")
    private val heat = side("Miami Heat", "Heat", "MIA")
    private val league = listOf(lakers, cavs, celtics, clippers, heat)

    /** Cavaliers at Lakers, December 31 at 10:30 PM in New York. */
    private val start = at("2027-01-01T03:30Z")
    private val nba = Game("1", League.NBA, start, Game.State.SOON, cavs, lakers, networks = listOf("ESPN", "NBA League Pass"))

    private fun match(game: Game = nba, others: List<Side> = league) = GameMatch(game, others, Boards.NEW_YORK)
    private fun name(text: String, group: String? = null, game: Game = nba, others: List<Side> = league): Why? = match(game, others).channel(text, group)?.why

    private fun soccer(home: String, homeShort: String, away: String, awayShort: String, league: League = League.PREMIER_LEAGUE) =
        Game("s", league, at("2027-01-02T15:00Z"), Game.State.SOON, Side("a", away, awayShort, place = away), Side("h", home, homeShort, place = home))

    @Test
    fun bothSidesInTheChannelsName() {
        for (text in listOf(
            "NBA 03: Cleveland Cavaliers @ Los Angeles Lakers", "US| NBA 5 - Lakers vs Cavs", "Cavaliers at Lakers 10:30 PM ET", "NBA | LA Lakers v Cavaliers (12/31)",
            "CLEVELAND CAVALIERS (24-6) AT LOS ANGELES LAKERS (20-10)", "NBA 12/31 10:30PM Cavaliers x Lakers", "nba cavs - lakers fhd", "[NBA] Lakers-Cavaliers 31.12.2026", "NBA: Cleveland @ Los Angeles",
        )) assertEquals(text, Why.CHANNEL, name(text))
        assertEquals(Why.CHANNEL, name("NBA 07 | CLE @ LAL"))
        assertEquals(Why.CHANNEL, name("LAL vs CLE", "NBA GAMES"))
    }

    @Test
    fun whatIsAnotherGameOrNoGame() {
        for (text in listOf(
            // Another opponent, or two games of others.
            "NBA 04: Boston Celtics @ Los Angeles Lakers", "NBA: Lakers vs Celtics", "Lakers - Celtics", "NBA Heat vs Cavaliers / Celtics vs Lakers",
            // Another city's or sport's.
            "NBA: Cavaliers @ LA Clippers", "MLB: Cleveland @ Los Angeles", "NFL: Cleveland at Los Angeles", "WNBA: Cleveland vs Los Angeles",
            // Yesterday's, last season's, shown again.
            "NBA 03: Cavaliers @ Lakers 12/29", "NBA Dec 28: Cavs vs Lakers", "Cavaliers vs Lakers 2023", "NBA REPLAY: Cavs @ Lakers", "Cavaliers @ Lakers (Highlights)", "NBA Classics: Lakers vs Cavaliers",
            // Not a name of either.
            "LA 5 News", "Los Angeles", "Cleveland 19 News", "LAL", "Clear TV", "The Lake House", "ESPN 2", "ESPN Deportes", "ESPNews",
        )) assertNull(text, name(text))
        // The provider's own list says it's not live, or another sport.
        assertNull(name("Cavaliers @ Lakers", "NBA REPLAYS"))
        assertNull(name("Lakers", "MLB TEAMS"))
        assertNull(name("CLE @ LAL", "24/7 Movies"))
    }

    @Test
    fun aSidesOwnChannel() {
        assertEquals(Why.TEAM, name("NBA: Los Angeles Lakers"))
        assertEquals(Why.TEAM, name("LOS ANGELES LAKERS HD"))
        assertEquals(Why.TEAM, name("Lakers", "US | NBA TEAMS"))
        assertEquals(Why.TEAM, name("Spectrum SportsNet Lakers", "NBA"))
        assertNull(name("Lakers Talk Radio", "NBA"))
        // The nickname alone is a word like any other.
        assertNull(name("Heat", game = nba.copy(home = heat)))
        assertEquals(Why.TEAM, name("Heat", "NBA", game = nba.copy(home = heat)))
    }

    @Test
    fun theNetworkSaidToShowIt() {
        for (text in listOf("ESPN", "US: ESPN HD", "USA | ESPN FHD", "ESPN 4K", "ESPN (East)")) assertEquals(text, Why.TRY, name(text))
        // The league's own channel only while nobody says who shows it.
        assertNull(name("NBA TV"))
        assertEquals(Why.TRY, name("NBA TV", game = nba.copy(networks = emptyList())))
        assertNull(name("CBS Sports HQ", game = nba.copy(networks = listOf("CBS"))))
        assertEquals(Why.TRY, name("FOX Sports 1", game = nba.copy(networks = listOf("FS1"))))
        assertEquals(Why.TRY, name("US: Big Ten Network HD", game = nba.copy(networks = listOf("BTN"))))
        assertNull(name("NBA League Pass 3"))
        assertNull(name("ESPN+ 14"))
    }

    @Test
    fun aNumberedSlotOrAnotherServiceIsNotTheNetwork() {
        // "50" and "60" are a picture's rate only after the picture's size; "+" is part of a name, but not of the picture's.
        for (text in listOf("USA┃ ESPN+ 50:", "USA┃ ESPN+ 60:", "ESPN+", "US: ESPN+ HD", "ESPN 60:", "ESPN 50")) assertNull(text, name(text))
        for (text in listOf("ESPN FHD 60", "ESPN 1080p 50", "US: ESPN 60FPS", "ESPN HD 60FPS", "ESPN HD+", "ESPN UHD+ 60")) assertEquals(text, Why.TRY, name(text))
        assertEquals(Why.TRY, name("US: MSG+", game = nba.copy(networks = listOf("MSGSN"))))
    }

    @Test
    fun aNetworkNamedAsItsCountry() {
        val game = soccer("Leeds United", "Leeds", "Everton", "Everton").copy(networks = listOf("USA Net", "Universo"))
        for (text in listOf("USA Network", "USA┃ USA NETWORK HD", "US: USA Network (East)", "USA | USA NETWORK FHD 60", "USA┃ UNIVERSO HD")) assertEquals(text, Why.TRY, name(text, game = game, others = emptyList()))
        for (text in listOf("USA┃ ABC NETWORK HD", "USA┃ NETWORK 10", "USA┃ HBO HD", "US: NEWS NETWORK")) assertNull(text, name(text, game = game, others = emptyList()))
    }

    @Test
    fun theStrongestEvidenceComesFirst() {
        val m = match()
        val channel = m.channel("NBA 03: Cavaliers @ Lakers")!!
        val guide = m.programme("NBA Basketball: Cleveland Cavaliers at Los Angeles Lakers", null, "Sports", start, start + 9_000_000)!!
        val team = m.channel("NBA Lakers")!!
        val guess = m.channel("ESPN")!!
        assertEquals(listOf(channel, guide, team, guess), listOf(guess, team, guide, channel).sorted())
        assertEquals(listOf(Why.CHANNEL, Why.GUIDE, Why.TEAM, Why.TRY), listOf(channel, guide, team, guess).map { it.why })
        assertEquals("NBA Basketball: Cleveland Cavaliers at Los Angeles Lakers", guide.programme)
    }

    @Test
    fun aGuessIsDroppedWhenTheGuideHasSomethingElseThen() {
        val m = match()
        assertTrue(m.suits("NBA Basketball", null, "Sports"))
        assertTrue(m.suits("Live Sports", null, null))
        assertTrue(m.suits("", null, null))
        for ((title, text) in listOf("SportsCenter" to null, "College Football" to null, "NBA Basketball" to "The Celtics host the Heat.", "NBA: Celtics at Heat" to null, "The Matrix" to "A hacker learns the truth.", "NBA Classics" to null, "Inside the NBA: Postgame" to null)) {
            assertEquals("$title $text", false, m.suits(title, text, null))
        }
    }

    private fun on(title: String, text: String? = null, from: String = "2027-01-01T03:30Z", hours: Double = 2.5, game: Game = nba, category: String? = null, channel: String = "", others: List<Side> = league): Why? =
        match(game, others).programme(title, text, category, at(from), at(from) + (hours * 3600_000).toLong(), channel)?.why

    @Test
    fun aProgrammeWithBothAtTheTime() {
        assertEquals(Why.GUIDE, on("NBA Basketball: Cleveland Cavaliers at Los Angeles Lakers"))
        assertEquals(Why.GUIDE, on("Lakers vs. Cavaliers", from = "2027-01-01T03:00Z", hours = 3.0))
        assertEquals(Why.GUIDE, on("NBA Basketball", "Cavaliers at Lakers. From Crypto.com Arena in Los Angeles."))
        assertEquals(Why.GUIDE, on("NBA Basketball", "LeBron James and the Lakers welcome Donovan Mitchell and the Cavaliers to Los Angeles."))
        assertEquals(Why.GUIDE, on("Lakers Basketball", "The Cavaliers come to town."))
        assertEquals(Why.GUIDE, on("NBA: Cleveland at Los Angeles"))
        // A long block that the game is in.
        assertEquals(Why.GUIDE, on("NBA Doubleheader: Cavaliers at Lakers", from = "2027-01-01T00:00Z", hours = 7.0))
    }

    @Test
    fun aProgrammeAtAnotherTimeOrOfAnotherGame() {
        assertNull(on("NBA Basketball: Cleveland Cavaliers at Los Angeles Lakers", from = "2027-01-01T06:30Z"))
        assertNull(on("NBA Basketball: Cleveland Cavaliers at Los Angeles Lakers", from = "2026-12-31T03:30Z"))
        assertNull(on("NBA Basketball: Cleveland Cavaliers at Los Angeles Lakers", from = "2027-01-01T01:00Z", hours = 2.5))
        assertNull(on("NBA Basketball: Boston Celtics at Los Angeles Lakers"))
        assertNull(on("NBA Basketball", "Celtics at Lakers."))
        assertNull(on("NBA Basketball: Cavaliers at Lakers (Replay)"))
        assertNull(on("NBA Basketball", "Replay: Cavaliers at Lakers."))
        assertNull(on("NBA Basketball"))
        assertNull(on("NBA Tonight", "Celtics-Heat and Cavaliers-Clippers, and a look at the Lakers."))
        assertNull(on("Lakers Pregame", channel = "NBA TV"))
        assertNull(on("SportsCenter"))
        assertNull(on("Los Angeles Now", "News from Cleveland and Los Angeles."))
        assertNull(on("Cleveland Browns at Los Angeles Rams", category = "Football"))
    }

    @Test
    fun aSidesOwnProgramme() {
        assertEquals(Why.LIKELY, on("NBA: Lakers Live"))
        assertEquals(Why.LIKELY, on("Lakers Basketball"))
        assertNull(on("Lakers"))
        assertEquals(Why.LIKELY, on("Lakers", category = "Basketball"))
    }

    @Test
    fun aProgrammeFromWhereItIsPlayed() {
        val game = nba.copy(venue = "Crypto.com Arena")
        assertEquals(Why.LIKELY, on("NBA Basketball", "From Crypto.com Arena in Los Angeles.", game = game))
        // The same hall has hockey games and concerts, and other nights others.
        assertNull(on("NHL Hockey", "From Crypto.com Arena in Los Angeles.", game = game))
        assertNull(on("Concert", "From Crypto.com Arena in Los Angeles.", game = game))
        assertNull(on("NBA Basketball", "The Celtics visit Crypto.com Arena.", game = game))
        assertNull(on("NBA Basketball", "From TD Garden in Boston.", game = game))
        // By another name of the place, or its town.
        val lens = soccer("Lens", "Lens", "Paris Saint-Germain", "PSG", League.LIGUE_1)
        fun ligue(text: String, venue: String) = on("Live: French Ligue 1 Soccer", text, from = "2027-01-02T14:50Z", hours = 2.0, game = lens.copy(venue = venue), others = emptyList())
        assertEquals(Why.LIKELY, ligue("From Bollaert-Delelis Stadium in Lens, France.", "Stade Bollaert-Delelis"))
        assertEquals(Why.LIKELY, ligue("From Stade Pierre-Mauroy in Lille.", "Decathlon Arena - Stade Pierre-Mauroy"))
        assertEquals(Why.LIKELY, ligue("From the New Ground in Lens.", "Stade Bollaert-Delelis"))
        assertNull(ligue("From the New Ground in Lille.", "Stade Bollaert-Delelis"))
    }

    @Test
    fun aGameThatIsCalledAClassic() {
        val bowl = Game("b", League.COLLEGE_FOOTBALL, at("2027-01-01T17:00Z"), Game.State.SOON, Side("1", "Iowa Hawkeyes", "Iowa", "IOWA", "Iowa"), Side("2", "Notre Dame Fighting Irish", "Notre Dame", "ND", "Notre Dame"))
        fun bowl(title: String) = on(title, "The Iowa Hawkeyes play the Notre Dame Fighting Irish.", from = "2027-01-01T17:00Z", hours = 4.0, game = bowl, others = emptyList())
        assertEquals(Why.GUIDE, bowl("Live: CFP Quarterfinal at the Goodyear Cotton Bowl Classic"))
        assertEquals(Why.GUIDE, bowl("Cotton Bowl Classic"))
        assertNull(bowl("College Football Classics"))
    }

    @Test
    fun talkOfTheGameComesAfterIt() {
        val m = match()
        val picture = m.programme("NBA: Cavaliers at Lakers", null, "Sports", start, start + 9_000_000)!!
        val talk = m.programme("NBA: Cavaliers at Lakers Gameday", "Analysis and odds.", "Sports", start, start + 9_000_000)!!
        assertEquals(listOf(picture, talk), listOf(talk, picture).sorted())
    }

    @Test
    fun whatSaysWhenTheNextOneIs() {
        assertNull(on("Next game: Cleveland Cavaliers at Los Angeles Lakers at 12/31/2026 10:30 PM EST", from = "2026-12-31T21:00Z", hours = 7.0))
        assertNull(on("Next game: Cavaliers at Lakers"))
    }

    @Test
    fun aGameWhoseTimeIsNotSetGoesByItsDay() {
        val game = nba.copy(start = at("2027-01-09T05:00Z"), timed = false)
        assertEquals(Why.GUIDE, on("NBA Basketball: Cavaliers at Lakers", from = "2027-01-10T01:30Z", game = game))
        assertNull(on("NBA Basketball: Cavaliers at Lakers", from = "2027-01-11T01:30Z", game = game))
    }

    @Test
    fun soccerClubsByAnyOfTheirNames() {
        val united = soccer("Manchester United", "Man United", "Wolverhampton Wanderers", "Wolves")
        for (text in listOf("EPL 03 | Man Utd v Wolves", "PREMIER LEAGUE: Manchester United vs Wolverhampton 15:00", "UK: Man United - Wolverhampton Wanderers", "Wolves x Manchester Utd")) {
            assertEquals(text, Why.CHANNEL, name(text, game = united, others = listOf(Side("c", "Manchester City", "Man City"), Side("n", "Newcastle United", "Newcastle"))))
        }
        for (text in listOf("EPL: Manchester City v Wolves", "NBA: Wolves vs Heat", "Man Utd Women v Wolves Women", "PL2: Man Utd U21 v Wolves U21")) {
            assertNull(text, name(text, game = united, others = listOf(Side("c", "Manchester City", "Man City"))))
        }
        val madrid = soccer("Real Madrid", "Real Madrid", "Atlético Madrid", "Atlético", League.LA_LIGA)
        assertEquals(Why.CHANNEL, name("LALIGA: Real Madrid - Atletico de Madrid", game = madrid))
        assertEquals(Why.CHANNEL, name("ES | R. MADRID - ATLÉTICO", game = madrid))
        val paris = soccer("Paris Saint-Germain", "PSG", "Marseille", "Marseille", League.LIGUE_1)
        assertEquals(Why.CHANNEL, name("FR - Paris SG / Marseille", game = paris))
        assertEquals(Why.GUIDE, on("Football : Ligue 1", "PSG - Marseille. En direct du Parc des Princes.", from = "2027-01-02T14:45Z", hours = 2.0, game = paris))
        // A club's own channel shows other things than its matches.
        assertEquals(Why.TRY, name("Real Madrid TV", "ES SPORTS SOCCER", game = madrid))
        assertEquals(Why.TEAM, name("LALIGA | Real Madrid", game = madrid))
    }

    @Test
    fun namesThatArePartOfAnothers() {
        val michigan = Game("c", League.COLLEGE_BASKETBALL, at("2027-01-03T00:00Z"), Game.State.SOON, Side("1", "Michigan Wolverines", "Michigan", "MICH", "Michigan"), Side("2", "Ohio State Buckeyes", "Ohio State", "OSU", "Ohio State"))
        assertEquals(Why.CHANNEL, name("NCAAB: Michigan at Ohio State", game = michigan, others = emptyList()))
        assertEquals(Why.CHANNEL, name("CBB 12: #8 Michigan Wolverines vs. Ohio St. Buckeyes", game = michigan, others = emptyList()))
        for (text in listOf("NCAAB: Michigan State at Ohio State", "NCAAB: Western Michigan vs Ohio State", "NCAAF: Michigan at Ohio State", "Women's Basketball: Michigan at Ohio State", "NCAAB: Michigan at Ohio")) {
            assertNull(text, name(text, game = michigan, others = emptyList()))
        }
        val ireland = soccer("Republic of Ireland", "Rep. Ireland", "Wales", "Wales", League.NATIONS_LEAGUE)
        assertEquals(Why.CHANNEL, name("Nations League: Ireland v Wales", game = ireland))
        assertNull(name("Nations League: Northern Ireland v Wales", game = ireland))
        val inter = soccer("Internazionale", "Inter Milan", "Arsenal", "Arsenal", League.CHAMPIONS_LEAGUE)
        assertEquals(Why.CHANNEL, name("UCL: Inter vs Arsenal", game = inter))
        assertEquals(Why.CHANNEL, name("UCL | Inter Milan v Arsenal", game = inter))
        assertNull(name("Friendly: Inter Miami vs Arsenal", game = inter))
    }

    @Test
    fun tennisPlayersHoweverTheyAreWritten() {
        val match = Game("t", League.MENS_TENNIS, at("2027-01-02T08:00Z"), Game.State.SOON, Side("1", "Félix Auger-Aliassime", "F. Auger-Aliassime"), Side("2", "Roberto Bautista Agut", "R. Bautista Agut"), note = "Brisbane International presented by ANZ", round = "Final")
        for (text in listOf("ATP: Felix Auger Aliassime vs Roberto Bautista-Agut", "Tennis | AUGER-ALIASSIME v BAUTISTA AGUT", "ATP Brisbane: Bautista Agut - Auger-Aliassime", "Auger Aliassime F. x Bautista Agut R.")) {
            assertEquals(text, Why.CHANNEL, name(text, game = match, others = emptyList()))
        }
        assertNull(name("ATP: Auger-Aliassime vs Draper", game = match, others = emptyList()))
        assertNull(name("WTA: Auger vs Bautista", game = match, others = emptyList()))
        // The guide rarely names the players: the tournament is worth a try.
        assertEquals(Why.TRY, on("ATP Tennis: Brisbane International", "Day 6.", from = "2027-01-02T05:00Z", hours = 6.0, game = match, others = emptyList()))
        assertNull(on("Brisbane Tonight", from = "2027-01-02T07:30Z", game = match, others = emptyList()))
        val cerundolo = match.copy(away = Side("1", "Francisco Cerundolo", "F. Cerundolo"), home = Side("2", "Wu Yibing", "W. Yibing"))
        assertEquals(Why.CHANNEL, name("ATP Cerúndolo vs Wu Yibing", game = cerundolo, others = emptyList()))
    }

    @Test
    fun anOpponentStillUnknownIsNeverMatched() {
        val open = nba.copy(home = Side.UNKNOWN, networks = emptyList())
        assertNull(name("NBA: Cavaliers @ TBD", game = open))
        assertEquals(Why.TEAM, name("NBA Cavaliers", game = open))
    }

    @Test
    fun dates() {
        fun days(text: String) = Dated.days(text).map { it.toList() }
        assertEquals(listOf(listOf(1231)), days("NBA 12/31 Cavs"))
        assertEquals(listOf(listOf(1231)), days("31/12/2026"))
        assertEquals(listOf(listOf(102, 201)), days("1/2 Cavs"))
        assertEquals(listOf(listOf(1231)), days("31.12.2026 20:30"))
        assertEquals(listOf(listOf(1231)), days("2026-12-31 20:30"))
        assertEquals(listOf(listOf(1231)), days("Thu, Dec 31 10:30 PM"))
        assertEquals(listOf(listOf(1231)), days("31st December"))
        for (text in listOf("24/7", "24-6", "5.1", "H.265", "10:30", "NBA 03", "1080p/60", "Channel 4", "March Madness", "May 10:30", "2-1")) assertEquals(text, emptyList<List<Int>>(), days(text))
    }

    @Test
    fun everyMatchHoldsAWordLookedFor() {
        val words = match().nameWords()
        for (text in listOf("nba 03: cleveland cavaliers @ los angeles lakers", "nba: cleveland @ los angeles", "cle @ lal", "lakers", "us: espn hd")) {
            assertTrue(text, words.any { it in text })
        }
        assertTrue(match().guideWords().containsAll(listOf("cavaliers", "cavs", "lakers", "cleveland")))
        assertNotNull(words)
    }
}
