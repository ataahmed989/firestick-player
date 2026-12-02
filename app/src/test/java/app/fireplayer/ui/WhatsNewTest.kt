package app.fireplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WhatsNewTest {

    private val notes = """
        Newer
        - One thing.
        - Another thing.
        ---
        Older
        - Before.
        ---
    """.trimIndent()

    @Test fun parsesNewestFirst() {
        val entries = WhatsNew.parse(notes)
        assertEquals(listOf("Newer", "Older"), entries.map { it.heading })
        // A file without the last separator still ends its last entry; blank lines and stray separators are no entries.
        assertEquals(1, WhatsNew.parse("Only\n- Line").size)
        assertEquals(0, WhatsNew.parse("---\n\n---\n").size)
    }

    @Test fun firstEntryHasHeadingAndLines() {
        val first = WhatsNew.parse(notes).first()
        assertEquals("Newer", first.heading)
        assertEquals(listOf("One thing.", "Another thing."), first.lines)
    }

    @Test fun bundledFileHasNoLinksOrVersionNumbers() {
        val file = listOf(File("src/main/res/raw/whats_new.txt"), File("app/src/main/res/raw/whats_new.txt")).first { it.isFile }
        val text = file.readText()
        assertFalse(text.contains("http"))
        assertFalse(text.contains("1.0."))
        val newest = WhatsNew.parse(text).first()
        // A few plain lines under a heading (each release adds its own entry at the top).
        assertTrue(newest.heading.isNotBlank())
        assertTrue(newest.lines.size in 1..6)
        assertTrue(newest.lines.all { it.isNotBlank() && !it.startsWith("-") })
    }
}
