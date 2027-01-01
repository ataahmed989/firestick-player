package app.fireplayer.sports.logos

import app.fireplayer.sports.League
import app.fireplayer.ui.Refused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LogoManifestTest {

    private fun read(index: String, competitions: String? = null) = LogoManifest.read(index.reader(), competitions)
    private fun refused(index: String, competitions: String? = null): String = assertThrows(Refused::class.java) { read(index, competitions) }.words
    private fun key(words: String) = LogoKey.parse(words)!!

    @Test fun keysAreAnIdInACompetition() {
        assertEquals(LogoKey(League.PREMIER_LEAGUE, "359"), LogoKey.parse("epl/359"))
        for (good in listOf("epl/0", "epl/7", "epl/123456789012")) assertEquals(good, LogoKey.parse(good)!!.inPack)
        assertTrue(LogoKey.parse("epl/league")!!.self)
        for (bad in listOf("epl", "epl/", "epl/007", "epl/+7", "epl/7a", "epl/Arsenal", "epl/3/5", "cricket/3", "/3", "", "epl/League", "epl/ 3", "epl/٣", "epl/1234567890123")) assertNull(bad, LogoKey.parse(bad))
        // A soccer team is itself in every competition; a college's two teams aren't one.
        assertEquals(key("epl/359").own, key("ucl/359").own)
        assertTrue(key("college-football/2").own != key("college-basketball/2").own)
        assertTrue(key("epl/league").own != key("ucl/league").own)
    }

    @Test fun whoseIsWhat() {
        val m = read(Packs.index("epl/league" to "marks/a.png", "epl/359" to "marks/b.png", "ucl/359" to "marks/b.png", "nba/359" to "marks/c.png", "nhl/4" to ""))
        // Teams of the same name and number in different competitions stay apart; one file can be many teams'.
        assertEquals(mapOf(key("epl/league") to "marks/a.png", key("epl/359") to "marks/b.png", key("ucl/359") to "marks/b.png", key("nba/359") to "marks/c.png"), m.files)
        assertEquals(1, m.missing)
        assertEquals(0, m.rejected)
    }

    @Test fun whatCantBeAnybodys() {
        val m = read("""{"epl":{"359":{"file":"marks/a.png"},"0359":{"file":"marks/a.png"},"Arsenal":{"file":"marks/a.png"},
            "360":{"file":"marks/a.png","id":"361"},"362":{"file":"marks/a.png","id":362},"363":{"file":"marks/a.png","league":"nba"},
            "364":{"file":"../../secret.png"},"365":{"file":"/data/x.png"},"366":"marks/a.png","367":{"file":null},"368":{}},
            "cricket":{"1":{"file":"marks/a.png"}},"version":2,"made":"by hand"}""")
        assertEquals(setOf(key("epl/359"), key("epl/362")), m.files.keys)
        // The two spelled otherwise, the two that say another id or competition, two paths that lead out, one that's no entry, one of an unknown competition.
        assertEquals(8, m.rejected)
        assertEquals(2, m.missing)
    }

    @Test fun oneNamedTwiceCouldBeEither() {
        assertTrue(refused("""{"epl":{"359":{"file":"marks/a.png"},"359":{"file":"marks/b.png"}}}""").contains("twice"))
        assertTrue(refused("""{"epl":{"359":{"file":"marks/a.png"}},"epl":{"360":{"file":"marks/b.png"}}}""").contains("twice"))
        assertTrue(refused("""{"epl":{"359":{"file":"marks/a.png","file":"marks/b.png"}}}""").contains("twice"))
    }

    @Test fun competitionsThatMeanOthers() {
        val index = Packs.index("epl/359" to "marks/a.png", "nba/1" to "marks/b.png", "nhl/1" to "marks/c.png")
        assertEquals(3, read(index, """[["epl","soccer/eng.1","Premier League"],["nba","basketball/nba","NBA"]]""").files.size)
        // "nba" there is another competition than FirePlayer's: none of its logos are taken along.
        val m = read(index, """[["epl","soccer/eng.1","PL"],["nba","basketball/wnba","NBA"],["mine","x/y","Mine"]]""")
        assertEquals(setOf(key("epl/359"), key("nhl/1")), m.files.keys)
        assertEquals(1, m.rejected)
        assertTrue(refused(index, "[[").contains("can't be read"))
    }

    @Test fun indexesThatArent() {
        assertTrue(refused("").contains("can't be read"))
        assertTrue(refused("[1,2]").contains("can't be read"))
        assertTrue(refused("""{"epl":{"359":{"file":"marks/a.png"}}""").contains("can't be read"))
        assertTrue(refused("{\"epl\":".repeat(100)).contains("can't be read"))
        assertTrue(refused("{}").contains("no logos"))
        assertTrue(refused(Packs.index("epl/359" to "")).contains("no logos"))
    }
}
