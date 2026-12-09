package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a picture subtitle read as text shows: its words once read, nothing before, never the picture. */
class PictureLinesTest {

    @Test fun `every picture read - its words show, top to bottom`() {
        assertEquals(listOf(1, 0), PictureLines.shown(listOf("bottom line", "top line"), listOf(0.9f, 0.1f)))
        assertFalse(PictureLines.waiting(listOf("bottom line", "top line")))
    }

    @Test fun `a line not read yet shows nothing - never its picture`() {
        assertEquals(emptyList<Int>(), PictureLines.shown(listOf(null), listOf(0.9f)))
        assertTrue(PictureLines.waiting(listOf(null)))
    }

    @Test fun `each picture shows as soon as it's read, the rest when they are`() {
        assertEquals(listOf(0), PictureLines.shown(listOf("top line", null), listOf(0.1f, 0.9f)))
        assertTrue(PictureLines.waiting(listOf("top line", null)))
        // The second is read: both show, for the rest of the line's time.
        assertEquals(listOf(0, 1), PictureLines.shown(listOf("top line", "bottom line"), listOf(0.1f, 0.9f)))
    }

    @Test fun `a picture with no words in it shows nothing`() {
        assertEquals(emptyList<Int>(), PictureLines.shown(listOf(""), listOf(0.9f)))
        assertFalse(PictureLines.waiting(listOf("")))
        assertEquals(listOf(1), PictureLines.shown(listOf("", "words"), listOf(0.1f, 0.9f)))
    }

    @Test fun `a picture whose place isn't given counts as the top`() {
        assertEquals(listOf(0, 1), PictureLines.shown(listOf("unplaced", "low"), listOf(null, 0.5f)))
    }
}
