package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Test

/** How the film's own subtitle tracks are named in the windows ([ReferenceCues.Info.name], [ReferenceCues.Info.tidy]). */
class TrackNamesTest {

    private fun info(language: String?, label: String?, sdh: Boolean = false, picture: Boolean = false) =
        ReferenceCues.Info("1", language, label, forced = false, hearingImpaired = sdh, picture = picture)

    @Test
    fun labelsLoseTheirOwnBrackets() {
        assertEquals("Korra-avatar", ReferenceCues.Info.tidy("[Korra-avatar]"))
        assertEquals("BD", ReferenceCues.Info.tidy(" (BD) "))
        assertEquals("Signs & Songs", ReferenceCues.Info.tidy("Signs_&_Songs"))
        // Brackets that aren't the label's own stay.
        assertEquals("[a] [b]", ReferenceCues.Info.tidy("[a] [b]"))
        assertEquals("Full (SDH)", ReferenceCues.Info.tidy("Full (SDH)"))
        assertEquals("[]", ReferenceCues.Info.tidy("[]"))
    }

    @Test
    fun namesReadPlainly() {
        assertEquals("Russian (Korra-avatar)", info("ru", "[Korra-avatar]").name())
        assertEquals("English (BD)", info("en", "BD").name())
        assertEquals("English", info("en", "[English]").name())
        assertEquals("English SDH", info("en", null, sdh = true).name())
        assertEquals("French (pictures)", info("fr", null, picture = true).name())
        // The kept choice still goes by the label as the file has it.
        assertEquals("ru|[Korra-avatar]|text|", info("ru", "[Korra-avatar]").key)
    }
}
