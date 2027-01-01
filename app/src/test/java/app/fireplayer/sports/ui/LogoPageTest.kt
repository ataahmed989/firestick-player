package app.fireplayer.sports.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogoPageTest {

    @Test
    fun aPackOrOneLogo() {
        val page = LogoPage.html(null)
        assertTrue("Choose logo pack" in page && "Choose one logo" in page)
        assertTrue(LogoPage.RIGHTS in page)
        // Nothing of the TV's, and nothing from anywhere else.
        assertFalse(Regex("https?:|src=|@import").containsMatchIn(page))
        assertEquals(1, Regex("<script>").findAll(page).count())
    }

    @Test
    fun forOneTeamOnlyItsLogo() {
        val page = LogoPage.html("Brighton & Hove <b>\"Albion\"</b>")
        assertFalse("Choose logo pack" in page)
        assertTrue("Brighton &amp; Hove &lt;b&gt;&quot;Albion&quot;&lt;/b&gt;" in page)
        assertFalse("<b>" in page)
    }
}
