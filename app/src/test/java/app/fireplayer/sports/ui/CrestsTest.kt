package app.fireplayer.sports.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CrestsTest {

    private fun shown(path: String, px: Int = 112) = "https://a.espncdn.com/combiner/i?img=$path&w=$px&h=$px"

    @Test
    fun aCrestIsReadSmallAndForDarkGrounds() {
        assertEquals(shown("/i/teamlogos/nba/500-dark/lal.png"), Crests.address("https://a.espncdn.com/i/teamlogos/nba/500/lal.png"))
        assertEquals(shown("/i/teamlogos/nba/500/lal.png"), Crests.address("https://a.espncdn.com/i/teamlogos/nba/500/lal.png", dark = false))
        assertEquals(shown("/i/teamlogos/soccer/500-dark/83.png"), Crests.address("http://a.espncdn.com/i/teamlogos/soccer/500/83.png?x=1"))
        // The banner's are larger.
        assertEquals(shown("/i/teamlogos/nba/500-dark/lal.png", 208), Crests.address("https://a.espncdn.com/i/teamlogos/nba/500/lal.png", px = Crests.BIG_PX))
        // A flag has one version.
        assertEquals(shown("/i/teamlogos/countries/500/usa.png"), Crests.address("https://a.espncdn.com/i/teamlogos/countries/500/usa.png"))
        // Another place's picture as it is.
        assertEquals("https://example.com/i/500/a.png", Crests.address("https://example.com/i/500/a.png"))
    }

    @Test
    fun initialsStandInForAMissingOne() {
        assertEquals("RM", Crests.initials("Real Madrid"))
        assertEquals("AR", Crests.initials("Arsenal"))
        assertEquals("AM", Crests.initials("Atl\u00e9tico Madrid"))
        assertEquals("", Crests.initials(""))
    }
}
