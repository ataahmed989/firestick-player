package app.fireplayer.subs

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A line that text recognition found in a picture, or a word of one, and where it stands there. */
internal class Heard(
    val text: String,
    val left: Double,
    val top: Double,
    val right: Double,
    val foot: Double,
    /** For a line: its words. */
    val words: List<Heard> = emptyList(),
) {
    val middle: Double get() = (top + foot) / 2
}

/** What is drawn in a picture of words: 255 where the letters are, 0 where nothing is and on their dark edge. */
internal class Ink(val dots: ByteArray, val width: Int, val height: Int)

/**
 * Puts right what text recognition made of a picture subtitle. It knows words, but guesses at signs: "[wailing]" comes back
 * as "[wailingI". So each letter is looked at once more by its shape alone ([LetterReader]), and becomes what both together
 * make most likely ([SecondLook]). Where they hardly agree the recognition's own text is used, as before there were shapes.
 *
 * One for a film: it remembers how large its letters are. Plain Kotlin, so tests run it without a device. Not thread safe.
 */
internal class PictureLetters(private val sense: LetterSense) {
    private val letters = LetterReader(sense)
    private val fainter = LetterReader(sense, LetterReader.FAINT)

    /**
     * The words in a picture; "" when there are none, or none to be sure of. [screen]: how high the whole screen it was made for
     * is, in its dots. [heard]: the lines the recognition found, in the picture's dots. [language]: "en"; one [LetterSense]
     * knows. [sure]: that the words are in it; when nobody says so, only what looks like writing counts, or what the
     * recognition was [confident] of.
     */
    fun read(ink: Ink, screen: Int, heard: List<Heard>, language: String, sure: Boolean, confident: Boolean = false): String {
        val bands = bands(ink, screen)
        if (bands.isEmpty()) return ""
        val lines = heard.groupBy { line -> bands.minBy { max(max(it.first - line.middle, line.middle - it.last), 0.0) } }
        return bands.map { words(ink, it, screen, lines[it].orEmpty(), language, sure, confident) }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** What stands far apart is read apart: a sign at the top, and what is said at the foot. */
    private fun bands(ink: Ink, screen: Int): List<IntRange> {
        val bands = ArrayList<IntRange>()
        val gap = max(screen / 9, 20)
        for (y in 0 until ink.height) {
            if (!drawn(ink, y)) continue
            val last = bands.lastOrNull()
            if (last != null && y - last.last - 1 <= gap) bands[bands.size - 1] = last.first..y else bands.add(y..y)
        }
        return bands
    }

    private fun drawn(ink: Ink, y: Int): Boolean {
        for (i in y * ink.width until (y + 1) * ink.width) if ((ink.dots[i].toInt() and 0xFF) > SEEN) return true
        return false
    }

    private fun words(ink: Ink, band: IntRange, screen: Int, heard: List<Heard>, language: String, sure: Boolean, confident: Boolean): String {
        val abroad = language != "en"
        val own = PictureWords.assemble(heard)
        val found = heard.flatMap { it.words }
        var rows = letters.read(ink.dots, ink.width, band.first, band.last + 1, screen)
        var both = if (rows.isEmpty()) null else SecondLook.over(rows, found, sense, abroad)
        // Where not every letter is plain to see, a faint part of them may have been missing. More of them plain to see is better;
        // more that both agree on is only a hint, for it may be the recognition that is wrong.
        val plain = LetterReader.plain(rows)
        if (plain < SEEN_WELL) {
            val more = fainter.read(ink.dots, ink.width, band.first, band.last + 1, screen)
            val too = if (more.isEmpty()) null else SecondLook.over(more, found, sense, abroad)
            if (too != null && LetterReader.plain(more) + too.agreed * HINT > plain + (both?.agreed ?: 0.0) * HINT + BETTER) {
                rows = more
                both = too
            }
        }
        if (!sure) {
            // Much of another alphabet looks like letters of this one: "KAK BAC 3OBYT?".
            val agreed = both?.agreed ?: 1.0
            val mended = PictureWords.mend(own, language)
            val counts = confident && agreed >= CONFIDENT && !PictureWords.looksOdd(mended) || agreed >= WRITTEN && PictureWords.looksWritten(mended)
            if (own.isEmpty() || !counts) return ""
        }
        if (both != null && both.agreed >= HALF) return PictureWords.mend(both.text, language)
        // Nothing was found, nor any letter; or something else than there is, and every letter is plain to see.
        if (both != null) {
            val alone = SecondLook.over(rows, emptyList(), sense, abroad)
            if (alone.text.isNotEmpty() && alone.agreed > (if (own.none { it.isLetterOrDigit() }) HALF else PLAIN)) return PictureWords.mend(alone.text, language)
        }
        // Nothing but a note or two: that somebody sings, or that music plays.
        if (own.isEmpty() && isNote(ink, band)) return "♪"
        return PictureWords.mend(own, language)
    }

    /** Whether something is drawn there that is no longer than a few letters. */
    private fun isNote(ink: Ink, band: IntRange): Boolean {
        var left = ink.width
        var right = 0
        // How high a row of words is: dots and accents stand by themselves.
        var high = 8
        var begun = -1
        for (y in band.first..band.last + 1) {
            val on = y <= band.last && drawn(ink, y)
            if (on) {
                if (begun < 0) begun = y
                for (x in 0 until ink.width) {
                    if ((ink.dots[y * ink.width + x].toInt() and 0xFF) <= SEEN) continue
                    left = min(left, x)
                    right = max(right, x + 1)
                }
            } else if (begun >= 0) {
                high = max(high, y - begun)
                begun = -1
            }
        }
        return right > left && right - left < high * 3.2 && band.last + 1 - band.first < high * 1.5
    }

    companion object {
        private const val SEEN = 96

        /**
         * Both read so much of it the same: that it is the same line at all; letters nobody could take for others; and, where
         * nobody says what language it is, that it's written in these letters, by whether the recognition was confident.
         */
        private const val HALF = .5
        private const val PLAIN = .9
        private const val CONFIDENT = .7
        private const val WRITTEN = .9

        // Counted over 33,000 lines: one in nine is looked at again.
        private const val SEEN_WELL = .98
        private const val HINT = .1
        private const val BETTER = .01
    }
}
