package app.fireplayer.subs

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Goes over what text recognition found in a picture, letter by letter, by their shapes. The recognition knows words and is
 * seldom wrong about them, but guesses at signs and at short lines: "[wailingl", "0K". A shape says which sign it is, and
 * nothing about a word. Each letter becomes what both together make most likely. In the original the recognition is another
 * one: [MISTAKES] are counted for the one here.
 */
internal object SecondLook {

    /** [agreed]: how much of it both see the same, up to 1. Where the recognition found nothing: how sure its letters are. */
    class Read(val text: String, val agreed: Double)

    private const val NONE = LetterReader.NONE
    private fun number(c: Char): Int = LetterSense.KNOWN.indexOf(c).let { if (it < 0) NONE else it }

    // Which accent a letter has the recognition often doesn't see, nor that there is one at all where they are common; where it
    // sees one there is one, though the two dots of a DVD's small ü are lost to its shape; whether a letter is a large or a
    // small one, now and then; and what it was never seen to mistake.
    private const val ACCENT = .03f
    private const val BARE = .00001f
    private const val SIZE = .01f
    private const val RARE = .001f
    private const val NEVER = .001f

    /**
     * What the recognition said, and how often in ten thousand it was something else that it doesn't know or easily takes for it:
     * of all the J it found 74 in 100 were notes. Counted over 8,897 made-up lines in 15 fonts; none of them is in the tests.
     * What it never said wrong isn't here, and what was seen only once.
     */
    private const val MISTAKES = "A ♫24 Á24 Â20 ♪16 À12|B ß29|C c73|D ♪278 ♫149|E É40 Ê35 È25 Ë20|F ♪25|I [59 l55 ]30 /10 Í8|" +
        "J ♪7439 ♫470 ]136|L l50 [25|M ™48|N ♪166 Ñ24|O o157 Õ20 ©15 Ô15|S s130 ♪67|U Ú36 Ü36|V ¼36|W w134|X x286|Z z1311|" +
        "a ¼2|c C5|e œ6|f [8|h ½4|i ï12 ¡8 ¿2 !2|l ]141 I94 [15 /10 Í4 13 Î3|n ♫20|o O8 ø6|q g206|r ♪2|t ±5|x ×597|" +
        "0 o284 º63 O63|1 /27|2 ½137 ª34|4 ¼212 ¾106|. ♪6 ,4|' ’2009 ‘1974|- —552 ~20|! ]9|( [275 {77|) ♫647 ♪216 ]82 }51|" +
        "% ½1789 ¾1263 ¼211|+ ÷2179 ±513|° ª261 º500|> ♪1923|Ä Â1818|É È588 Ê588|Ë È1667|Ö Ô1765 Õ1471 Ó588|Ü Ú1250|í Í488"
    private val MISTAKEN: Array<FloatArray?> = arrayOfNulls<FloatArray>(NONE).also { all ->
        for (row in MISTAKES.split('|')) {
            val parts = row.split(' ')
            val was = FloatArray(NONE)
            for (i in 1 until parts.size) was[number(parts[i][0])] = parts[i].substring(1).toInt() / 10000f
            all[number(row[0])] = was
        }
    }

    /** For each sign it says, how likely it was each: worked out when it first says it. */
    private class Was(private val accent: Float) {
        private val all = arrayOfNulls<FloatArray>(NONE)
        operator fun get(said: Int): FloatArray = all[said] ?: FloatArray(NONE) { i ->
            when {
                i == said -> 0f
                LetterReader.sameLetter(i, said) -> if (!LetterReader.accented(said)) accent else if (LetterReader.accented(i)) ACCENT else BARE
                LetterReader.sameButSize(i, said) -> SIZE
                LetterSense.KNOWN[i].uppercaseChar() == LetterSense.KNOWN[said].uppercaseChar() -> RARE
                else -> NEVER
            }.let { max(it, MISTAKEN[said]?.get(i) ?: 0f) }
        }.also { all[said] = it }
    }
    private val WAS = Was(RARE)
    private val WAS_ABROAD = Was(ACCENT)

    /** One sign that it says as two: a note is "J'" to it. */
    private val HALVED: Map<Char, Set<String>> = mapOf(
        '♪' to setOf("J'", "J‘", "J’", "J)", ".b", ".h", ".D", ".l", ".1", ".I", "l)", "I)", ".)", "J1", "Jl", "JI"),
        '♫' to setOf("J)", "JJ", "J3", "Jl"),
        'ñ' to setOf("fi", "ii", "fl"), 'Ñ' to setOf("fi"), '!' to setOf("'.", "l.", "I."), '?' to setOf("'."),
        'T' to setOf("'I", "'l"), 'H' to setOf("I-"), 'N' to setOf("BJ", "IJ"), 'M' to setOf("IV"), 'W' to setOf("VV"),
        'œ' to setOf("oe"), 'Œ' to setOf("OE"), 'æ' to setOf("ae"), 'Æ' to setOf("AE"), 'ü' to setOf("ii"), 'ö' to setOf("ii"),
        '«' to setOf("<<"), '»' to setOf(">>"), '%' to setOf("0/", "o/"), '=' to setOf("--"), 'ß' to setOf("fs"),
        'É' to setOf("E'"), 'é' to setOf("e'"), 'à' to setOf("a'"), 'è' to setOf("e'"), 'K' to setOf("l<", "I<"), 'k' to setOf("l<"),
        'R' to setOf("I2", "l2"), '½' to setOf("1/", "I/", "l/", "Y2"), '¼' to setOf("1/", "I/", "l/"), '¾' to setOf("3/"),
        '™' to setOf("TM"), '©' to setOf("(c"), '®' to setOf("(R"),
    )

    /** All lines of a picture, put right. [abroad]: in a language with accents. */
    fun over(rows: List<LetterRow>, found: List<Heard>, sense: LetterSense, abroad: Boolean): Read {
        val words = rows.map { ArrayList<Heard>() }
        for (word in found) {
            fun off(row: LetterRow) = abs(row.line - row.capital / 2 - word.middle) / row.capital
            val near = rows.indices.minByOrNull { off(rows[it]) } ?: continue
            if (off(rows[near]) < .8) words[near].add(word)
        }
        val pairs = paired(rows.flatMap { it.letters })
        val text = ArrayList<String>()
        var same = 0.0
        var all = 0
        for ((i, row) in rows.withIndex()) {
            val line = Line(row, words[i].sortedBy { it.left }, sense, pairs, if (abroad) WAS_ABROAD else WAS)
            val read = line.read()
            if (read.isNotEmpty()) text.add(read)
            same += line.same
            all += line.of
        }
        return Read(text.joinToString("\n"), same / max(all, 1))
    }

    /** What each may be called in what the recognition finds. */
    private fun plain(text: String) = text.replace("\"", "''").replace("“", "‘‘").replace("”", "’’").replace("„", ",,").replace('‚', ',').replace("…", "...")
        .replace('|', 'I').replace('`', '‘').replace('´', '\'').replace(" ", "")

    /** "9l11" is no word: among figures it can only have meant one. But "1Il" may well be "I'll". */
    private fun figures(text: String): String {
        if (text.none { it in '0'..'9' } || text.all { it in "1lI" }) return text
        val all = text.toCharArray()
        for (i in all.indices) {
            if ((i == 0 || all[i - 1] !in '0'..'9') && (i + 1 == all.size || all[i + 1] !in '0'..'9')) continue
            if (all.any { it.isLetter() && it !in "lIOo" }) break
            all[i] = when (all[i]) {
                'l', 'I' -> '1'
                'O', 'o' -> '0'
                else -> all[i]
            }
        }
        return String(all)
    }

    /** About how wide a letter is, to know where in its word it stands. */
    private fun wide(c: Char): Double = when (c) {
        'i', 'l', 'I', 'j', '.', ',', '\'', '‘', '’', '!', ':', ';', '|' -> .4
        't', 'f', 'r', '(', ')', '[', ']', '1', '-', 'J' -> .55
        'm', 'w', 'M', 'W', '@', '%', '—' -> 1.3
        in 'A'..'Z' -> 1.0
        else -> .8
    }

    /** What a bracket has to be, and how much likelier that makes it. */
    private const val PAIR = 20.0
    private val NOTE = number('♪')
    private val LESS = number('<')
    private val BRACKETS = listOf("[]", "()", "{}", "«»").map { number(it[0]) to number(it[1]) }

    /**
     * What is opened is closed: where only one of two brackets is plain to see, the other is where it looks most like it. And
     * what is sung has a note at both ends.
     */
    private fun paired(letters: List<Letter>): Map<Letter, Int> {
        val all = HashMap<Letter, Int>()
        fun best(from: Int, to: Int, of: Int): Int {
            var at = -1
            for (i in from until to) if (letters[i].chances[of] > (if (at < 0) 0f else letters[at].chances[of])) at = i
            return at
        }
        fun chance(at: Int, of: Int) = if (at < 0) 0f else letters[at].chances[of]
        fun pair(a: Int, b: Int, open: Int, close: Int) {
            if (letters[a] !in all) all[letters[a]] = open
            if (letters[b] !in all) all[letters[b]] = close
        }
        for ((open, close) in BRACKETS) {
            val a = best(0, letters.size, open)
            val after = if (chance(a, open) > .3) best(a + 1, letters.size, close) else -1
            if (chance(after, close) > .002) {
                pair(a, after, open, close)
                continue
            }
            val b = best(0, letters.size, close)
            val before = if (chance(b, close) > .3) best(0, b, open) else -1
            if (chance(before, open) > .002) pair(before, b, open, close)
        }
        if (letters.size > 3) {
            // Inside brackets, if there are any around it all.
            val inside = if (letters.first() in all && letters.last() in all) 1 else 0
            val a = letters[inside]
            val b = letters[letters.size - 1 - inside]
            val less = min(a.chances[NOTE], b.chances[NOTE])
            if (less > .1f || (less > .02f && max(a.chances[NOTE], b.chances[NOTE]) > .5f)) {
                all[a] = NOTE
                all[b] = NOTE
            }
        }
        return all
    }

    /**
     * A letter seen. [chances]: what it may be, and that shapes mislead; [alone]: what it is when nobody else says anything;
     * [sure]: how sure it is that this is a letter; [paired]: that it has another to go with it.
     */
    private class Seen(val letter: Letter, val chances: DoubleArray, val alone: Int, val sure: Float, val paired: Boolean)

    /** A letter the recognition says, in which word and about where. [it]: its number, for those the shapes know. */
    private class Said(val it: Int, val sign: Char, val word: Int, val at: Double)

    /** So many letters seen that are so many said. */
    private class Step(val from: Int, val to: Int, val first: Int, val end: Int)

    private class Line(
        private val row: LetterRow,
        private val words: List<Heard>,
        private val sense: LetterSense,
        pairs: Map<Letter, Int>,
        private val was: Was,
    ) {
        private val said = ArrayList<Said>()
        // In a short line the recognition has nothing to go by, and guesses more.
        private val guesses: Int
        private val seen: List<Seen>

        /** How many of its letters both see the same, and how many there are. */
        var same = 0.0
            private set
        val of: Int

        init {
            for ((w, word) in words.withIndex()) {
                val text = figures(plain(word.text))
                val all = text.sumOf { wide(it) }
                var at = 0.0
                for (c in text) {
                    said.add(Said(number(c), c, w, word.left + (at + wide(c) / 2) / all * (word.right - word.left)))
                    at += wide(c)
                }
            }
            of = max(row.letters.size, said.size)
            guesses = if (of <= 8) 6 else 1
            seen = row.letters.map { l ->
                val chances = doubted(l)
                val pair = pairs[l]
                if (pair != null) chances[pair] *= PAIR
                val sure = LetterReader.sure(l.chances)
                Seen(l, chances, likeliest(chances, NONE), if (pair != null) max(sure, .7f) else sure, pair != null)
            }
        }

        private val made = StringBuilder()
        private var last: Letter? = null
        private var lastSaid = -1
        private var lastIs = NONE
        private var usual = 0.0

        fun read(): String {
            usual = usual()
            for (step in beside()) {
                val from = step.from
                val first = step.first
                val saids = step.end - first
                // Letters of the recognition's nobody sees.
                if (step.to == from) continue
                val one = seen[from]
                if (step.to - from == 1 && saids == 1) {
                    val it = likeliest(one.chances, said[first].it)
                    if (it == NONE) continue
                    if (isTheirs(said[first].sign, it, one.chances[it])) {
                        add(step, said[first].sign.toString(), one.letter, it, it)
                        same++
                        continue
                    }
                    if (it == said[first].it || LetterReader.sameLetter(it, said[first].it)) same++
                    add(step, it, one.letter)
                } else if (saids == 0) {
                    // One the recognition passed over has to be plain to see, and not half of what it did find.
                    if (one.sure < .6 || one.alone == NONE || (words.isNotEmpty() && one.letter.cut && !one.paired)) continue
                    if (words.isEmpty()) same += one.sure
                    add(step, one.alone, one.letter)
                } else if (step.to - from == 1) {
                    val them = text(first, saids)
                    if (halved(one, them) || (one.sure > .9 && one.alone != NONE && !mayTouch(LetterSense.KNOWN[one.alone], them, words[said[first].word].text))) {
                        add(step, one.alone, one.letter)
                        same++
                    } else {
                        // Letters that touch: the recognition knows the word.
                        add(step, them, one.letter, said[first].it, said[step.end - 1].it)
                        same += saids
                    }
                } else {
                    val two = seen[from + 1]
                    val fell = said[first].sign in "Kk" && two.alone == LESS
                    if ((said[first].it != NONE || said[first].sign in THEIRS) && (one.letter.cut || two.letter.cut || one.sure < .8 || two.sure < .8 || fell)) {
                        // Two that it took for one: "cl" for "d". Where they were cut apart here, or fell apart ("I<" for K), it knows better.
                        add(step, said[first].sign.toString(), both(one.letter, two.letter), said[first].it, said[first].it)
                        same++
                    } else {
                        for (i in from until step.to) add(step, seen[i].alone, seen[i].letter)
                    }
                }
            }
            return quotes(made.toString())
        }

        private fun text(first: Int, many: Int): String = buildString {
            for (j in first until first + many) if (said[j].it != NONE || said[j].sign in THEIRS) append(said[j].sign)
        }

        private fun add(step: Step, it: Int, letter: Letter) = add(step, LetterSense.KNOWN[it].toString(), letter, it, it)

        /** Writes down what [letter] is, after a space if there is one. [left], [right]: its first and its last sign. */
        private fun add(step: Step, text: String, letter: Letter, left: Int, right: Int) {
            val one = last
            if (one != null) {
                var gap = (letter.left - one.right) / row.capital - after(lastIs) - before(left) - usual
                // Whether the recognition took them for two words, if it said both.
                val apart = if (lastSaid >= 0 && step.end > step.first) said[lastSaid].word != said[step.first].word else null
                // "1, 2", but "1,000".
                if (isFigure(lastIs) && isFigure(left) && !(apart == true && LetterSense.KNOWN[lastIs] == ',')) gap -= FIGURE
                if (isNote(lastIs) && isNote(left)) gap -= NOTES
                if (gap > SPACE + UNSURE || (gap > SPACE - UNSURE && (apart ?: (gap > SPACE)))) made.append(' ')
            }
            made.append(text)
            last = letter
            lastSaid = if (step.end > step.first) step.end - 1 else -1
            lastIs = right
        }

        private fun after(letter: Int): Double = if (letter == NONE) .08 else sense.after[letter].toDouble()
        private fun before(letter: Int): Double = if (letter == NONE) .08 else sense.before[letter].toDouble()

        /** What a font leaves free between its letters beyond what most do. */
        private fun usual(): Double {
            if (seen.size < 8) return -.03
            val free = DoubleArray(seen.size - 1) { i ->
                (seen[i + 1].letter.left - seen[i].letter.right) / row.capital - after(seen[i].alone) - before(seen[i + 1].alone)
            }
            free.sort()
            return free[(free.size * .4).toInt()].coerceIn(-.1, .1)
        }

        /** What a letter is, by its shape ([chances]) and by what the recognition took it for. */
        private fun likeliest(chances: DoubleArray, said: Int): Int {
            var best = NONE
            var most = 0.0
            val was = if (said == NONE) null else was[said]
            for (i in 0 until NONE) {
                val chance = if (was == null || i == said) chances[i] else chances[i] * min(was[i] * guesses, .5f)
                if (chance > most) {
                    best = i
                    most = chance
                }
            }
            return best
        }

        private fun chance(chances: DoubleArray, said: Int, it: Int): Double = when {
            it == NONE -> 0.0
            said == NONE || it == said -> chances[it]
            else -> chances[it] * min(was[said][it] * guesses, .5f)
        }

        // Where a letter stands in its word is only about known.
        private fun place(at: Double, j: Int): Double {
            val off = max(abs(said[j].at - at) / row.capital - .3, 0.0)
            return -min(off * off * 2.5, 6.0)
        }

        // Whether so many letters are about as wide as this one.
        private fun fits(letter: Letter, first: Int, many: Int): Double {
            var wide = 0.0
            for (j in first until first + many) {
                val it = said[j].it
                wide += if (it == NONE) .5 else sense.width[it] + if (j > first) before(it) + after(said[j - 1].it) else 0.0
            }
            return -min(max(ln(wide * row.capital / (letter.right - letter.left)) - .3, 0.0) * 8, 6.0)
        }

        /** Lays the recognition's letters beside those seen. Each step takes so many of the ones and so many of the others. */
        private fun beside(): List<Step> {
            val n = seen.size
            val m = said.size
            val wide = m + 1
            val best = DoubleArray((n + 1) * wide) { if (it == 0) 0.0 else -Double.MAX_VALUE }
            // How it came there: letters * 8 + said.
            val steps = IntArray(best.size)
            for (i in 0..n) {
                for (j in 0..m) {
                    val so = best[i * wide + j]
                    if (so == -Double.MAX_VALUE) continue
                    fun go(letters: Int, saids: Int, score: Double) {
                        val to = (i + letters) * wide + j + saids
                        if (so + score > best[to]) {
                            best[to] = so + score
                            steps[to] = letters * 8 + saids
                        }
                    }
                    if (j < m) go(0, 1, if (isSmall(said[j].it)) -2.0 else -3.5)
                    if (i == n) continue
                    val letter = seen[i]
                    val at = letter.letter.middle
                    go(1, 0, if (letter.sure < .6 || isSmall(letter.alone)) -2.0 else -3.0)
                    if (j == m) continue
                    // A shape it doesn't know may be anything.
                    val chance = chance(letter.chances, said[j].it, likeliest(letter.chances, said[j].it))
                    go(1, 1, place(at, j) + max(ln(max(chance, letter.letter.chances[NONE] * .2)), if (letter.letter.cut) -2.0 else -4.5))
                    // Letters that touch, or one it took for two.
                    var k = 2
                    while (k <= 4 && j + k <= m && said[j + k - 1].word == said[j].word) {
                        val one = if (k <= 3 && halved(letter, text(j, k))) -.5 else ln(max(1.0 - letter.sure, .02)) - .3 * k
                        go(1, k, fits(letter.letter, j, k) + place(at, j) / 2 + place(at, j + k - 1) / 2 + one)
                        k++
                    }
                    if (i + 1 < n) {
                        val next = seen[i + 1]
                        val torn = letter.letter.cut || next.letter.cut || letter.sure < .8 || next.sure < .8
                        go(2, 1, place((at + next.letter.middle) / 2, j) + if (torn) -3.0 else -4.5)
                    }
                }
            }
            val path = ArrayList<Step>()
            var i = n
            var j = m
            while (i > 0 || j > 0) {
                val step = steps[i * wide + j]
                path.add(Step(i - step / 8, i, j - step % 8, j))
                i -= step / 8
                j -= step % 8
            }
            path.reverse()
            return path
        }
    }

    /** Letters of other languages that the recognition knows and the shapes don't, each before what it is without its accent: names. */
    private val THEIRS: Map<Char, Char> = HashMap<Char, Char>().also { all ->
        "ĆCČCĎDĐDĘEĚEĞGĢGŁLĽLŃNŇNŐOŘRŔRŚSŞSŠSȘSŤTŢTȚTŮUŰUŹZŻZŽZĄA".chunked(2) { all[it[0]] = it[1]; all[it[0].lowercaseChar()] = it[1].lowercaseChar() }
    }

    /**
     * Whether [said] is such a letter, and what is seen ([seen], so likely) isn't plainly the same one with an accent they do
     * know, nor a star or an å, which none of these look like.
     */
    private fun isTheirs(said: Char, seen: Int, chance: Double): Boolean {
        val plain = THEIRS[said] ?: return false
        val known = LetterReader.accented(seen) && LetterReader.sameLetter(seen, number(plain)) || LetterSense.KNOWN[seen] in "*åÅ"
        return !(known && chance > .85)
    }

    /**
     * Whether what is seen is rather the two letters that the recognition says, touching: "rn" for m, "cl" for d, "ft" for an i
     * with an accent, and any two for a sign. It knows words; "rn²" is none.
     */
    private fun mayTouch(seen: Char, said: String, word: String): Boolean {
        if (!said.all { it.isLetter() } || word.none { it in "aeiouyAEIOUY" }) return false
        if (!seen.isLetter() || seen == 'ª' || seen == 'º') return seen !in '0'..'9'
        val pairs = when (seen) {
            'm' -> "rn nr ni in nn ri rr ill lil lll ll il li"
            'f' -> "ff ft tf fi fl"
            'n' -> "ri rr ii ti rt"
            'd' -> "cl ci ol"
            'w' -> "vv vi iv"
            'W' -> "VV"
            'u' -> "ii li il ti it"
            'h' -> "li ln il"
            'b' -> "lo li"
            'k' -> "lc lt"
            'H' -> "II LI TI"
            'N' -> "II IV"
            'M' -> "IV VI"
            'U' -> "LI IJ LJ"
            else -> if (seen > '\u007f') "ft fi fl ff ti tt it ri rt tr rr" else ""
        }
        return said in pairs
    }

    private fun both(a: Letter, b: Letter) = Letter(min(a.left, b.left), max(a.right, b.right), min(a.top, b.top), max(a.foot, b.foot), a.chances)
    private fun halved(seen: Seen, said: String): Boolean =
        seen.alone != NONE && seen.sure > .8 && HALVED[LetterSense.KNOWN[seen.alone]]?.contains(said.take(2)) == true

    // More than this beyond what is usual inside a word is a space, give or take so much; there the recognition decides.
    private const val SPACE = .17
    private const val UNSURE = .06
    private const val FIGURE = .1
    // Notes beside each other stand wide apart in some fonts.
    private const val NOTES = .3

    /** All figures are as wide as each other: a 1 has much free beside it. */
    private fun isFigure(letter: Int) = letter != NONE && LetterSense.KNOWN[letter] in "0123456789.,:/\$£€"
    private fun isNote(letter: Int) = letter != NONE && LetterSense.KNOWN[letter] in "♪♫"
    private fun isSmall(letter: Int) = letter != NONE && LetterSense.KNOWN[letter] in ".,'’‘-:"

    /**
     * Its chances, and how far shapes are to be trusted: large or small, which accent, or which of a few plain strokes it is,
     * they tell less surely than what kind of letter; and of what was cut out of others they tell little.
     */
    private fun doubted(letter: Letter): DoubleArray {
        val any = letter.chances[NONE] * .02 + if (letter.cut) .005 else .00001
        val all = DoubleArray(NONE) { letter.chances[it] + any }
        for (family in LetterReader.FAMILIES) {
            var sum = 0.0
            for (i in family.alike) sum += letter.chances[i]
            // An l and a capital I, where it was seen how high it is.
            val doubt = if (letter.measured && family === LetterReader.STROKE) HIGH else family.doubt
            for (i in family.alike) all[i] += sum * doubt
        }
        // An l with a tail looks like an L.
        all[LetterReader.SMALL_L] += letter.chances[TAILED] * TAIL
        return all
    }
    private const val HIGH = .0003
    private const val TAIL = .002
    private val TAILED = number('L')

    /** Two marks beside each other are one quotation mark. */
    private fun quotes(text: String) = text.replace("''", "\"").replace("‘‘", "“").replace("’’", "”")
        .replace("'’", "\"").replace("’'", "\"").replace("‘'", "\"").replace("'‘", "\"").replace(",,", "„")
}
