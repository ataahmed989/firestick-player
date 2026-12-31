package app.fireplayer.subs

import kotlin.math.abs

/**
 * What is easily mistaken in a picture of words, put right: a capital I and a small l are the same stroke in most of their
 * fonts, so they go by their word. What is marked "Here" is not in the original: it is for the recognition on Android.
 *
 * What counts as a letter is written out in the patterns ([W]): \w and \b mean something else on a Fire TV than in tests.
 */
internal object PictureWords {

    // A letter, a figure or a low line; and where a word ends.
    private const val W = "\\p{L}\\p{M}\\p{Nd}_"
    private const val END = "(?![$W])"
    private const val OPEN = "(?<![$W'’])"
    private const val SHUT = "(?![$W'’])"

    // A figure, "1O", "I00" or "Rp5.OOO", but not "5l".
    private val FIGURES = Regex("(?:$OPEN|(?<=(?<![$W])Rp))[0-9OoIl]*(?:[.,:/][0-9OoIl]+)*[0-9Oo](?=[%°\$£€¢]?$SHUT)")
    private val INSIDE = Regex("(?<=\\p{L}|\\p{L}['’])(?<!(?<![$W])Ma?c)I+(?=I*['’]?\\p{Ll})")
    // "She'II", "wiII" and "ÖI".
    private val ENDS = Regex("(?<=\\p{Ll}['’])II$END|(?<=\\p{Ll}|(?<![$W])Ö)I+$END")
    // "lV", "HELlO", "Vll" and "FBl", but not "All".
    private val CAPITALS = Regex("(?<![$W])(?:l+\\p{Lu}(?:\\p{Lu}|l)*|\\p{Lu}+l+\\p{Lu}(?:\\p{Lu}|l)*|[VX]+l+|\\p{Lu}{2,}l)$END")
    // "World War I11", but not "Ill".
    private val ROMANS = Regex("$OPEN(?=[Il1]*I)(?=[Il1]*(?:1|I[Il1]*I))[Il1]{2,3}$SHUT")
    // "Iv." is a four.
    private val FOURS = Regex("$OPEN(?:X*I[vx]|X+vI*)$SHUT")
    // "iHola!", but not "iPhone".
    private val OPENING = Regex("${OPEN}i(?=\\p{Lu}(?!(?:hone|ad|od|unes|ac|loud|ook|S)s?$END)[^\n¡]*!)")
    private val ALONE = Regex("(?<![$W'’-])l(?![$W'’-])")
    private val SHORTENED = Regex("(?<![$W'’\$£€.,])(?:[Il1][’']|[I1l](?=(?:d|m|ve)$END)[’']?|[I1l][l1](?=(?:d|m|ve|ll)$END))(d|m|ve|(?=1?[Il])[Il1]{2})$END")
    private val BEGINS = Regex("${OPEN}l(?=[bcdfghjkmnpqrstvwxz])")
    // "Illness", and "Ill" where a sentence begins: three strokes alike. "Lloyd", "llama" and "Henry III" are something else.
    private val ILL = Regex("${OPEN}ll[lI](?=[a-z ])|(?<=^|\n|[.!?] |- |[\"“])III(?= [a-z])")

    // Here: "[♪]" with nothing else to tell how large its brackets are.
    private val NOTES = Regex("(?<=^|\n)(?!\\[ [♪ ]* ](?:\n|$))(?:[\\[EFCLÈÉÊËIÌÍÎÏil1] ?(♪[♪ ]*?) ?[\\]IÌÍÎÏil1]?|(♪[♪ ]*?) ?[\\]IÌÍÎÏil1])(?=\n|$)")
    // An l with a tail is an L to it: "alL", "viLLage", "ILLness", "I'LL be" and "AlL"; but "McLean", "DeLuca" and "5 mL".
    private val TAILED = Regex("(?<=\\p{Ll}|\\p{Ll}['’])(?<!(?<![$W])(?:Ma?c|D[aeiu]|L[ae]|V[ao]n|Fitz|[mcdk]))L+(?=\\p{Ll}*$END)")
    private val ILLNESS = Regex("${OPEN}I(?:LL|Ll|lL)(?=\\p{Ll})")
    private val WILL = Regex("(?<=(?<![$W])I['’]|\\p{Ll}['’])(?:LL|Ll|lL|IL|LI)(?= \\p{Ll})")
    private val EVERY = Regex("${OPEN}A(?:lL|Ll|IL)$END")
    // "I<ay": a K taken for two.
    private val CUT = Regex("(?<![$W])[Il]<(?=[\\p{L}'’])")
    // An opening quotation mark, very small. Before a letter there is no "1ª".
    private val RAISED = Regex("(?<![$W.])[ªº](?=[\\p{Lu}\\p{Ll}])")
    // "EI Niño".
    private val SPANISH = Regex("${OPEN}EI(?= (?:\\p{Lu}?\\p{Ll}|[0-9]))")
    // "0.J.".
    private val INITIAL = Regex("${OPEN}0(?=\\.\\p{Lu}\\.)")
    // "CI... clever."
    private val STUTTER = Regex("${OPEN}(\\p{Lu})I(?=(?:\\.{2,3}|…|[-–—]) ?(?i:\\1)l)")
    // "Maclntyre" and "Mclvor", but "Maclean".
    private val MAC = Regex("(?<=(?<![$W])Ma?c)l(?=[bcdfghjkmnpqrstvwxz])")
    // "“I will,’ he said": what a double mark opens a double one closes, unless a single one was opened in between.
    private val QUOTED = Regex("(?<![$W.,!?…])([\"“])([^\"“”„]*[,.!?…])['’](?=[\\s)\\]]|$)")
    private val INNER = Regex("(?<![$W])['‘](?=[$W])")
    // "[ ♪]" and "[♪ ]"; "[ ♪ ]" is as somebody wrote it.
    private val HOLLOW = Regex("([\\[({])( *)([^\n\\[\\](){}]*?)( *)([\\])}])")
    private const val STARTS = "(?<=^|\n|[.!?…] |[.!?…][\"”»] |- |[\"“«(]|« )"
    // "1, for one", "didn't 1?", "Where am 1?", "1-I think" and "ANN: 1 will".
    private val MYSELF = Regex("${STARTS}1(?=, [a-z])|(?<=n['’]t |(?<![$W])(?<!(?:I|[0-9]) )[Aa]m )1(?=[?!.,…]| [a-z])|(?<![$W.,-])1(?=-I$END)|(?<=(?<![$W])I-)1$END|" +
        "(?:$STARTS|(?<=\\p{Lu}: ))1(?= (?:will|have|had|do|did|don['’]t|didn['’]t|can|can['’]t|could|should|would|know|think|thought|want|need|mean|guess|said|just)$END)")
    private val IAN = Regex("${OPEN}l(?=an$END)")

    // A closing one: "„Jaª". Only Spanish, Portuguese and Italian write "Mª".
    private val HIGH = Regex("(?<![0-9])ª")
    // An opening quotation mark at the foot of the line, "„Ja“": no word begins with a comma.
    private val LOW = Regex("(?<![$W.,:;!?'’\"“”])[,‚](?=\\p{L})")
    // Here, for other languages. No word of theirs begins so: "lch", "ltalia". But "lhe", and "ljus".
    private fun begins(but: String) = Regex("(?<![$W])l(?=[${"bcdfghjkmnpqrstvwxz".filter { it !in but }}])")
    private val ABROAD = begins("")
    private val PORTUGUESE = begins("h")
    private val NORDIC = begins("j")
    // "llse", "ll capo", "lls sont", but not "USB:llä"; "II" too, where a sentence begins.
    private val TWICE = Regex("(?<![$W:])ll(?=\\p{Ll})")
    private val HE = Regex("(?<![$W])(?:ll|II)(?=s$END)|${STARTS}(?:ll|II)(?= \\p{Ll})")
    // "I'heure", but not "I'm" in an English song.
    private val ARTICLE = Regex("(?<![$W])I(?=['’]\\p{L})(?!['’](?:m|d|ll|ve)$END)")
    // "lo non": "lo" goes with none of these.
    private val ME = Regex("${OPEN}lo(?=,| (?:non|e|ed|ti|mi|vi|ci|lo|la|li|le|ne)$END)")
    private val SOMEBODY = Regex("${OPEN}l(?=emand$END|ets$END|edereen$END|J)")
    private val YES = Regex("${OPEN}l(?=ya$END)")

    // "we' ll".
    private val APART = Regex("(?<=[a-z]['’]) (?=(?:ll|s|t|re|ve|d|m)$END)|(?<=[a-z]) (?=['’](?:ll|s|t|re|ve|d|m)$END)")
    // "World War ll", "Henry Ill": in the middle of a sentence nobody is Ill.
    private val THIRD = Regex("(?<=[$W] )[Il]l{1,2}$SHUT|${OPEN}l{2,3}$SHUT")
    // "Iow" and "beIieve" are "low" and "believe", names aside.
    private val SMALL = Regex("${OPEN}I(?=a$END|[aeiouy][a-z])(?!a[ni]n?$END|ago$END|o(?:wa|n|t[ah]|l|d[io])|yer$END)")
    private val WITHIN = Regex("(?<=[a-z])(?<!(?<![$W])Ma?c)I+(?=[a-z]|$END)")
    private val ROUND = Regex("(?<![0-9])0(?=[a-z]|K$END|[A-Z]{2})|(?<=[A-Za-z])0(?=[A-Za-z]|$END)")
    private val LOOSE = Regex(" +([,.!?;:])(?=\\s|$)")
    private val CLOSING = Regex("(?<=[,.!?…]) +([\"”])(?=\\s|$)")

    private val VOICELESS = Regex("(?:mrs?|ms|[djs]r|st|tv|[hmps]+t?|[kszvw])", RegexOption.IGNORE_CASE)
    private val VOWEL = Regex("[aeiouyàâäáãåæèéêëìíîïòóôöõøùúûüýœ0-9]", RegexOption.IGNORE_CASE)
    private val WORD = Regex("(?:[0-9.,:/\$£€%-]+|(?:\\p{Lu}?\\p{Ll}+|\\p{Lu}+)(?:['’-](?:\\p{Lu}?\\p{Ll}+|\\p{Lu}+))*)")

    private fun inWord(c: Char) = c == '_' || when (c.category) {
        CharCategory.UPPERCASE_LETTER, CharCategory.LOWERCASE_LETTER, CharCategory.TITLECASE_LETTER, CharCategory.MODIFIER_LETTER, CharCategory.OTHER_LETTER,
        CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK, CharCategory.DECIMAL_DIGIT_NUMBER,
        -> true
        else -> false
    }

    /** Whether the I just before [end] is the last of several capitals before an s: "DVIs". */
    private fun isPlural(words: String, end: Int): Boolean {
        if (words.getOrNull(end) != 's' || words.getOrNull(end + 1)?.let { inWord(it) } == true) return false
        var from = end - 1
        while (from > 0 && words[from - 1].category == CharCategory.UPPERCASE_LETTER) from--
        return from < end - 1 && (from == 0 || !inWord(words[from - 1]))
    }

    /** Whether the word around a letter is one of small letters: "alL", but not "BlLL". */
    private fun isSmall(words: String, at: Int): Boolean {
        fun small(i: Int) = words[i] != 'l' && words[i].category == CharCategory.LOWERCASE_LETTER
        fun goesOn(i: Int) = inWord(words[i]) || words[i] == '\'' || words[i] == '’'
        var i = at
        while (i > 0 && goesOn(i - 1)) if (small(--i)) return true
        i = at
        while (++i < words.length && goesOn(i)) if (small(i)) return true
        return false
    }

    /** What is closed by such a mark, or begins a line. */
    private fun lowered(words: String, at: Int): String {
        for (i in at + 1 until words.length) {
            if (words[i] in "\"“”") return "„"
            if (words[i] in "'‘’" && words.getOrNull(i + 1)?.let { inWord(it) } != true) return "‚"
        }
        return if (at == 0 || words[at - 1] == '\n') "„" else words[at].toString()
    }

    private fun abroad(words: String, language: String): String {
        val plain = language.substringBefore('-')
        val closed = if (plain in setOf("es", "pt", "it")) words else HIGH.replace(words, "“")
        val quoted = LOW.replace(closed) { lowered(closed, it.range.first) }
        val w = when (plain) {
            "pt" -> PORTUGUESE
            "sv", "no", "nb", "nn", "da" -> NORDIC
            else -> ABROAD
        }.replace(quoted, "I")
        return when (plain) {
            // "Llamar".
            "es" -> w
            "fr" -> TWICE.replace(ARTICLE.replace(HE.replace(w, "Il"), "l"), "Il")
            "it" -> ALONE.replace(TWICE.replace(ME.replace(ARTICLE.replace(HE.replace(w, "Il"), "l"), "Io"), "Il"), "I")
            // "l morgen".
            "sv", "no", "nb", "nn", "da" -> ALONE.replace(TWICE.replace(w, "Il"), "I")
            "nl" -> TWICE.replace(SOMEBODY.replace(w, "I"), "Il")
            "id", "ms" -> TWICE.replace(YES.replace(w, "I"), "Il")
            else -> TWICE.replace(w, "Il")
        }
    }

    /** [words] put right. [language]: "en" or "en-US" for English, where more is known. */
    fun mend(words: String, language: String): String {
        val english = language == "en" || language.startsWith("en-")
        // "1o" is no ten where it means the first.
        var w = FIGURES.replace(words.replace('|', 'I')) { m ->
            val v = m.value
            if (v.any { it in '0'..'9' } && !v.all { it in "Il1" } && (english || v.last() != 'o')) v.replace('O', '0').replace('o', '0').replace('I', '1').replace('l', '1') else v
        }
        // Inside a word it is the small one, and among capitals the large one, in every language.
        val before = w
        w = INSIDE.replace(w) { m -> if (isPlural(before, m.range.last + 1)) "l".repeat(m.value.length - 1) + "I" else "l".repeat(m.value.length) }
        w = ENDS.replace(w) { "l".repeat(it.value.length) }
        val tailed = w
        w = TAILED.replace(w) { m -> if (isSmall(tailed, m.range.first)) "l".repeat(m.value.length) else m.value }
        w = ILLNESS.replace(w, "Ill")
        w = WILL.replace(w, "ll")
        if (w.any { it != 'l' && it.category == CharCategory.LOWERCASE_LETTER }) w = EVERY.replace(w, "All")
        w = CAPITALS.replace(w) { it.value.replace('l', 'I') }
        w = ROMANS.replace(w) { it.value.replace('l', 'I').replace('1', 'I') }
        w = FOURS.replace(w) { it.value.uppercase() }
        w = OPENING.replace(w, "¡")
        // "<<Oui.>>".
        if ("<<" in w) w = w.replace("<<", "«").replace(">>", "»")
        w = w.replace("l•l", "l·l")
        w = CUT.replace(w, "K")
        w = NOTES.replace(w) { "[" + it.groupValues[1] + it.groupValues[2] + "]" }
        w = RAISED.replace(w, "“")
        w = SPANISH.replace(w, "El")
        w = INITIAL.replace(w, "O")
        w = STUTTER.replace(w, "$1l")
        w = MAC.replace(w, "I")
        w = HOLLOW.replace(w) { m ->
            val (open, before, inside, after, shut) = m.destructured
            if (inside.isNotEmpty() && before.isEmpty() != after.isEmpty()) open + inside + shut else m.value
        }
        w = QUOTED.replace(w) { m ->
            val (open, inside) = m.destructured
            if (INNER.containsMatchIn(inside)) m.value else open + inside + if (open == "“") "”" else "\""
        }
        if (!english) return abroad(w, language)
        w = MYSELF.replace(w, "I")
        w = IAN.replace(w, "I")
        // "l", "l'm" and "1'll" are "I…"; "lt" and "ln" are "It" and "In": no English word begins so.
        w = ALONE.replace(w, "I")
        w = SHORTENED.replace(w) { "I'" + it.groupValues[1].replace('I', 'l').replace('1', 'l') }
        w = BEGINS.replace(w, "I")
        w = ILL.replace(w, "Ill")
        w = APART.replace(w, "")
        w = THIRD.replace(w) { "I".repeat(it.value.length) }
        w = SMALL.replace(w, "l")
        w = WITHIN.replace(w) { "l".repeat(it.value.length) }
        val figures = w
        w = ROUND.replace(w) { m -> if (m.range.first == 0 || !figures[m.range.first - 1].isLetter()) "O" else "o" }
        return CLOSING.replace(LOOSE.replace(w, "$1"), "$1")
    }

    /** The recognition's own lines in reading order: top to bottom, and pieces of one row left to right. */
    fun assemble(lines: List<Heard>): String {
        val rows = ArrayList<ArrayList<Heard>>()
        for (line in lines.sortedBy { it.middle }) {
            val row = rows.lastOrNull()
            val previous = row?.last()
            if (previous != null && abs(line.middle - previous.middle) < (previous.foot - previous.top) / 2) row.add(line) else rows.add(arrayListOf(line))
        }
        return rows.joinToString("\n") { row -> row.sortedBy { it.left }.joinToString(" ") { clean(it.text) } }.trim()
    }

    // A bar is a capital I in many subtitle fonts; but where a bracket was opened and nothing closed it, that's what it is.
    private val BARS = listOf(Regex("(\\[[^\\[\\]\n|]*)\\|(?![$W])") to "$1]", Regex("(\\([^()\n|]*)\\|(?![$W])") to "$1)")
    private val SPACES = Regex("\\s+")

    fun clean(text: String): String = BARS.fold(text) { t, (bar, bracket) -> bar.replace(t, bracket) }.replace('|', 'I').replace(SPACES, " ").trim()

    // "MocKBa" and "3OBYT", but not "McDonald", "iPhone", "3D" and "1st".
    private val ODD = Regex("(?<=\\p{Ll})(?<!(?<![$W])(?:Ma?c|D[aeiu]|L[ae]|i))\\p{Lu}|[0-9]\\p{Lu}{2}|\\p{L}[0-9]\\p{L}")

    /** Whether there are words in it as no language written in these letters has them: made of another alphabet's. */
    fun looksOdd(words: String): Boolean = ODD.containsMatchIn(words)

    /** Whether it reads like a language written in these letters: what was found in pictures of another alphabet doesn't. */
    fun looksWritten(words: String): Boolean {
        val all = words.split(' ', '\n').map { w -> w.trim { it in "\"“”'’‘-–—.,!?:;()[]…♪¿¡" } }.filter { it.isNotEmpty() }
        return all.isNotEmpty() && all.count { WORD.matches(it) && (VOWEL.containsMatchIn(it) || VOICELESS.matches(it)) } >= all.size * .75
    }
}
