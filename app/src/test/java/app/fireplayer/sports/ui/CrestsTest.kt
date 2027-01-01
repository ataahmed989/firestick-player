package app.fireplayer.sports.ui

import app.fireplayer.sports.Entry
import app.fireplayer.sports.League
import app.fireplayer.sports.Side
import app.fireplayer.sports.Team
import app.fireplayer.sports.logos.LogoKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrestsTest {

    @Test
    fun aLogoIsATeamsByItsIdInItsCompetition() {
        assertEquals(LogoKey(League.NBA, "5"), Crests.of(League.NBA, Side("5", "Cleveland Cavaliers")))
        // Two teams of one name aren't one.
        assertEquals(LogoKey(League.COLLEGE_FOOTBALL, "127"), Crests.of(League.COLLEGE_FOOTBALL, Side("127", "Michigan State Spartans")))
        assertNull(Crests.of(League.NBA, Side.UNKNOWN))
        assertNull(Crests.of(League.NBA, Side("-1", "Winner of game 3")))
        // A player's number isn't a team's.
        assertNull(Crests.of(League.MENS_TENNIS, Side("3782", "Carlos Alcaraz")))
        // The same from a team's or a competition's page.
        assertEquals(LogoKey(League.PREMIER_LEAGUE, "359"), Crests.of(Entry(League.PREMIER_LEAGUE, Team("soccer:359", "Arsenal"))))
        assertEquals(LogoKey(League.PREMIER_LEAGUE), Crests.of(Entry(League.PREMIER_LEAGUE)))
        assertNull(Crests.of(Entry(League.MENS_TENNIS, Team("atp:3782", "Carlos Alcaraz"))))
    }

    @Test
    fun lettersStandInForAMissingOne() {
        assertEquals("LAC", Crests.letters("LAC", "Clippers"))
        assertEquals("RM", Crests.letters("", "Real Madrid"))
        assertEquals("AR", Crests.letters("ARSENAL", "Arsenal"))
        assertEquals("AR", Crests.initials("Arsenal"))
        assertEquals("AM", Crests.initials("Atl\u00e9tico Madrid"))
        assertEquals("", Crests.initials(""))
        // More of them are written smaller, to stay in the disc.
        assertTrue(Crests.letterSize(2) > Crests.letterSize(3) && Crests.letterSize(3) > Crests.letterSize(4))
    }
}
