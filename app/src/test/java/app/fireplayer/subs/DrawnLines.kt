package app.fireplayer.subs

import java.io.File
import java.util.Base64
import java.util.zip.Inflater

/** Made-up subtitles drawn with free fonts, as on a disc, and what text recognition makes of them. */
internal object DrawnLines {

    class Line(val words: String, val language: String, val screen: Int, val ink: Ink, val heard: List<Heard>)

    val sense: LetterSense by lazy {
        val file = listOf(File("src/main/res/raw/letters.bin"), File("app/src/main/res/raw/letters.bin")).first { it.isFile }
        file.inputStream().use { LetterSense(it) }
    }

    private fun rows(name: String) = requireNotNull(DrawnLines::class.java.getResource("/subs/$name")) { "missing $name" }.readText()
        .lines().filter { it.isNotEmpty() && it[0] != '~' }.map { it.split('\t') }

    private fun ink(width: Int, height: Int, packed: String): Ink {
        val bits = ByteArray((width * height + 7) / 8)
        val inflater = Inflater(true)
        // A byte more, as Java asks for when there is no header.
        inflater.setInput(Base64.getDecoder().decode(packed) + byteArrayOf(0))
        inflater.inflate(bits)
        inflater.end()
        return Ink(ByteArray(width * height) { if (bits[it / 8].toInt() and (128 shr it % 8) != 0) -1 else 0 }, width, height)
    }

    /** The original's lines, and what the recognition there says of them. As [said]: what it might say instead. */
    fun original(said: (words: String, said: String) -> String): List<Line> = rows("letters.txt").map { p ->
        val words = p[0].replace('¶', '\n')
        val ink = ink(p[2].toInt(), p[3].toInt(), p[4])
        Line(words, "en", 1080, ink, overheard(said(words, p[1].replace('¶', '\n')), ink))
    }

    /** Lines that the recognition in this app was given, with just what it said and where. */
    fun heard(): List<Line> = lines("heard.txt")

    /** Such lines from DVDs with thin letters, of which a part is only half as bright. [without]: that part left out. */
    fun faint(without: Boolean = false): List<Line> = lines("faint.txt", without)

    private fun lines(name: String, without: Boolean = false) = rows(name).map { p ->
        fun box(word: String) = word.substringAfterLast('@').split(',').map { it.toDouble() }
        val lines = p[2].split('¶').map { line ->
            val words = line.split(' ').map { w -> box(w).let { Heard(w.substringBeforeLast('@'), it[0], it[1], it[2], it[3]) } }
            around(words)
        }
        val ink = ink(p[4].toInt(), p[5].toInt(), p[6])
        if (p.size > 7 && !without) ink(ink.width, ink.height, p[7]).dots.forEachIndexed { i, dot -> if (dot.toInt() != 0) ink.dots[i] = 140.toByte() }
        Line(p[1].replace('¶', '\n'), p[0], p[3].toInt(), ink, lines)
    }

    private fun around(words: List<Heard>) =
        Heard(words.joinToString(" ") { it.text }, words.minOf { it.left }, words.minOf { it.top }, words.maxOf { it.right }, words.maxOf { it.foot }, words)

    /** [says] of what is drawn, each word where one stands. */
    fun overheard(says: String, ink: Ink): List<Heard> {
        if (says.isEmpty()) return emptyList()
        fun drawn(x: Int, y: Int) = ink.dots[y * ink.width + x].toInt() != 0
        val rows = (0 until ink.height).filter { y -> (0 until ink.width).any { drawn(it, y) } }
        val top = rows.first()
        val foot = rows.last() + 1
        val lines = says.split('\n')
        return lines.mapIndexed { n, line ->
            val from = top + (foot - top) * n / lines.size
            val to = top + (foot - top) * (n + 1) / lines.size
            val on = (0 until ink.width).filter { x -> (from until to).any { drawn(x, it) } }
            // The widest gaps are those between words.
            val words = line.split(' ')
            val gaps = on.zipWithNext { a, b -> a + 1 to b }.sortedByDescending { it.second - it.first }.take(words.size - 1).sortedBy { it.first }
            around(words.mapIndexed { i, word ->
                val left = if (i == 0) on.first() else gaps[i - 1].second
                val right = if (i == words.size - 1) on.last() + 1 else gaps[i].first
                Heard(word, left.toDouble(), from.toDouble(), right.toDouble(), to.toDouble())
            })
        }
    }
}
