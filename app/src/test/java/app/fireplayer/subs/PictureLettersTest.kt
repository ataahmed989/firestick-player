package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Letters and signs in a disc's pictures, looked at by their shape: what text recognition gets wrong is put right. */
class PictureLettersTest {

    private fun read(line: DrawnLines.Line, heard: List<Heard> = line.heard, sure: Boolean = true) =
        PictureLetters(DrawnLines.sense).read(line.ink, line.screen, heard, line.language, sure)

    private fun check(lines: List<DrawnLines.Line>) {
        val wrong = lines.mapNotNull { line -> read(line).takeIf { it != line.words }?.let { "${line.words} → $it" } }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** What somebody saw: "[wailing]" on the disc, "[wailingI" from FirePlayer. */
    @Test
    fun `a letter is what its shape says`() = check(DrawnLines.original { _, said -> said })

    @Test
    fun `what was read right stays`() = check(DrawnLines.original { words, _ -> words })

    /**
     * A line for each sign that this app's recognition lost, for names whose letters only it knows, and for what only it saw:
     * the dots of a DVD's small ü.
     */
    @Test
    fun `what this recognition says is put right`() {
        val lines = DrawnLines.heard()
        assertTrue(lines.size > 150)
        check(lines)
    }

    /** On some DVDs thin letters fall apart: then what is fainter is looked at too. */
    @Test
    fun `thin letters are seen whole at a second look`() {
        val lines = DrawnLines.faint()
        assertTrue(lines.size > 4)
        check(lines)
        for (line in DrawnLines.faint(without = true)) assertNotEquals(line.words, read(line))
    }

    /** Large and small letters are told apart by their height, which is remembered from line to line. */
    @Test
    fun `one reader for all lines of a film reads as well`() {
        val reader = PictureLetters(DrawnLines.sense)
        val lines = DrawnLines.heard().filter { it.language == "en" }
        val right = lines.count { reader.read(it.ink, it.screen, it.heard, it.language, true) == it.words }
        assertTrue("$right of ${lines.size}", right >= lines.size - 3)
    }

    @Test
    fun `nothing heard, but every letter is plain to see`() {
        val line = DrawnLines.original { words, _ -> words }.first { it.words == "[wailing]" }
        assertEquals("[wailing]", read(line, heard = emptyList()))
    }

    @Test
    fun `nothing drawn is nothing`() {
        assertEquals("", PictureLetters(DrawnLines.sense).read(Ink(ByteArray(200 * 50), 200, 50), 1080, emptyList(), "en", true))
        assertEquals("", PictureLetters(DrawnLines.sense).read(Ink(ByteArray(0), 0, 0), 1080, emptyList(), "en", true))
    }

    /**
     * Where nobody says what language it is, only what looks like writing counts, or what the recognition was confident of;
     * and only if both see the same.
     */
    @Test
    fun `in an unknown language only what is sure`() {
        val lines = DrawnLines.original { words, _ -> words }
        fun read(words: String, heard: String = words, confident: Boolean = false): String {
            val line = lines.first { it.words == words }
            return PictureLetters(DrawnLines.sense).read(line.ink, line.screen, DrawnLines.overheard(heard, line.ink), "en", sure = false, confident = confident)
        }
        assertEquals("[wailing]", read("[wailing]"))
        assertEquals("", read("Tom & Jerry"))
        assertEquals("Tom & Jerry", read("Tom & Jerry", confident = true))
        assertEquals("", read("Tom & Jerry", heard = "Paul went home", confident = true))
        assertEquals("", read("[wailing]", heard = "MaKBr", confident = true))
        assertEquals("", read("[wailing]", heard = "", confident = true))
    }

    @Test
    fun `it knows the letters of some languages`() {
        for (known in listOf("en", "fr", "de", "es", "it", "pt", "nl", "sv", "no", "nb", "nn", "da", "fi", "id", "ms")) assertTrue(known, LetterSense.knows(known))
        for (other in listOf("ru", "pl", "cs", "tr", "ar", "")) assertFalse(other, LetterSense.knows(other))
    }

    /** Every sign it knows has a chance, none of them is nothing, and all together are one. */
    @Test
    fun `its chances are whole`() {
        val sense = DrawnLines.sense
        val seen = FloatArray(sense.inner)
        val place = FloatArray(LetterSense.PLACE)
        val chances = FloatArray(LetterSense.KINDS)
        LetterSense.placed(1f, 0f, .1f, place)
        sense.look(FloatArray(LetterSense.SHAPE), seen)
        sense.say(seen, place, chances)
        assertEquals(1f, chances.sum(), .001f)
        assertTrue(chances.all { it in 0f..1f })
        assertEquals(LetterSense.KINDS, LetterSense.KNOWN.length)
        assertEquals(LetterSense.KNOWN.length, LetterSense.KNOWN.toSet().size)
    }
}
