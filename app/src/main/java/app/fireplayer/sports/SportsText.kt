package app.fireplayer.sports

import java.text.Normalizer

/**
 * Names as whole words, however they're written: lower case, without accents or punctuation. "Atlético Madrid" and
 * "ATLETICO-MADRID" are both [atletico, madrid]. Pure.
 */
object SportsText {

    /** [text]'s words in order. */
    fun words(text: String): List<String> {
        val out = ArrayList<String>(8)
        val word = StringBuilder()
        fun end() {
            if (word.isNotEmpty()) out += word.toString()
            word.setLength(0)
        }
        for (ch in plain(text)) {
            when {
                // "Hawai'i", "Nott'm", "St. John's": one word each.
                ch == '\'' || ch == '’' || ch == '`' || ch == 'ʻ' -> Unit
                ch.isLetterOrDigit() -> word.append(ch.lowercaseChar())
                else -> end()
            }
        }
        end()
        return out
    }

    /** Without accents, and with the letters that aren't an accented one of ours in their usual spelling. */
    fun plain(text: String): String {
        var plain = true
        for (ch in text) if (ch.code >= 128) { plain = false; break }
        if (plain) return text
        val b = StringBuilder(text.length + 4)
        for (ch in Normalizer.normalize(text, Normalizer.Form.NFKD)) {
            when (ch) {
                'ß' -> b.append("ss")
                'ø', 'Ø' -> b.append('o')
                'ł', 'Ł' -> b.append('l')
                'đ', 'Đ', 'ð', 'Ð' -> b.append('d')
                'ı' -> b.append('i')
                'æ', 'Æ' -> b.append("ae")
                'œ', 'Œ' -> b.append("oe")
                'þ', 'Þ' -> b.append("th")
                else -> if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) b.append(ch)
            }
        }
        return b.toString()
    }

    /** Where [phrase] stands in [words] as whole words, from [from] on, or -1. */
    fun find(words: List<String>, phrase: List<String>, from: Int = 0): Int {
        if (phrase.isEmpty()) return -1
        for (i in from..words.size - phrase.size) {
            var k = 0
            while (k < phrase.size && words[i + k] == phrase[k]) k++
            if (k == phrase.size) return i
        }
        return -1
    }
}
