package app.fireplayer.live

import java.io.IOException
import java.io.Reader

/**
 * A JSON list of objects read as it arrives, one object at a time: a long list (an Xtream provider's channels) is
 * never held whole in memory, as text or as a tree. Each object's members come as text, as Android's org.json gave
 * them (optString): numbers, true and false as it wrote them, a JSON null as null. A member whose value is a list or
 * an object is passed over, as if it weren't there, and so is an item of the list that isn't an object.
 *
 * As lenient as org.json (single quotes, `=` or `=>` for `:`, `;` for `,`, empty items, names without quotes, a byte
 * order mark, anything after the list), but comments aren't taken. Text that isn't such a list, or ends too soon, is
 * [Malformed]; a failed read goes on as it is.
 */
internal class JsonListReader(private val reader: Reader, keep: Set<String>? = null) {

    /** The text isn't a JSON list of objects, or ends too soon. Says where, never what the text was. */
    class Malformed(what: String) : IOException(what)

    /** The names whose values are kept (null: every one). */
    private val keep: Array<String>? = keep?.toTypedArray()
    private val buf = CharArray(16 * 1024)
    private var pos = 0
    private var lim = 0
    /** Characters read before [buf]'s first: where a [Malformed] was found. */
    private var before = 0L
    private var ended = false
    /** The name, string or word being read. */
    private val text = StringBuilder()
    private val quad = CharArray(4)
    private val members = HashMap<String, String?>()

    /** Hands each object of the list to [each] as it arrives: its members, in one map used again for the next. */
    fun forEach(each: (Map<String, String?>) -> Unit) {
        // org.json was given the answer trimmed, and passed over a byte order mark.
        var first = next()
        while (first >= 0 && (first.toChar().isWhitespace() || first == BOM)) first = next()
        if (first != '['.code) throw malformed("Not a list")
        while (true) {
            when (val c = clean()) {
                -1 -> throw malformed("Unterminated list")
                ']'.code -> return
                // An empty item (org.json's null): nothing to hand over.
                ','.code, ';'.code -> continue
                '{'.code -> {
                    members.clear()
                    readObject()
                    each(members)
                }
                else -> skipValue(c, 1)
            }
            when (clean()) {
                ']'.code -> return
                ','.code, ';'.code -> {}
                else -> throw malformed("Unterminated list")
            }
        }
    }

    /** An object's members into [members], its `{` read. */
    private fun readObject() {
        var c = clean()
        if (c == '}'.code) return
        while (true) {
            val name = name(c)
            c = clean()
            if (name != null) value(name, c) else skipValue(c, 2)
            when (clean()) {
                '}'.code -> return
                ','.code, ';'.code -> c = clean()
                else -> throw malformed("Unterminated object")
            }
        }
    }

    /**
     * A member's name, starting with [c], and the `:` after it: the name when it's one to keep, else null. As org.json
     * took names: quoted, or a word that isn't null, true, false or a number.
     */
    private fun name(c: Int): String? {
        text.setLength(0)
        if (c == '"'.code || c == '\''.code) {
            string(c.toChar(), text)
        } else if (word(c, text) == 0 || literal(text.toString()) !is String) {
            throw malformed("Expected a name")
        }
        val colon = clean()
        if (colon != ':'.code && colon != '='.code) throw malformed("Expected a colon")
        if (peek() == '>'.code) pos++
        val names = keep ?: return text.toString()
        for (n in names) if (n.contentEquals(text)) return n
        return null
    }

    /** Member [name]'s value, starting with [c], as text; a list or an object leaves the member out. */
    private fun value(name: String, c: Int) {
        when (c) {
            '"'.code, '\''.code -> {
                text.setLength(0)
                string(c.toChar(), text)
                members[name] = text.toString()
            }
            '{'.code, '['.code -> {
                skipValue(c, 2)
                // The last of a repeated name counts.
                members.remove(name)
            }
            else -> {
                text.setLength(0)
                if (word(c, text) == 0) throw malformed("Expected a value")
                val v = literal(text.toString())
                // org.json refused these in an object.
                if (v is Double && (v.isNaN() || v.isInfinite())) throw malformed("Not a number")
                members[name] = v?.toString()
            }
        }
    }

    /** Passes over the value starting with [c], [depth] lists and objects in. */
    private fun skipValue(c: Int, depth: Int) {
        when (c) {
            '"'.code, '\''.code -> string(c.toChar(), null)
            '{'.code -> skipObject(depth)
            '['.code -> skipList(depth)
            else -> if (word(c, null) == 0) throw malformed("Expected a value")
        }
    }

    private fun skipObject(depth: Int) {
        if (depth > MAX_DEPTH) throw malformed("Nested too deep")
        var c = clean()
        if (c == '}'.code) return
        while (true) {
            name(c)
            skipValue(clean(), depth + 1)
            when (clean()) {
                '}'.code -> return
                ','.code, ';'.code -> c = clean()
                else -> throw malformed("Unterminated object")
            }
        }
    }

    private fun skipList(depth: Int) {
        if (depth > MAX_DEPTH) throw malformed("Nested too deep")
        while (true) {
            when (val c = clean()) {
                -1 -> throw malformed("Unterminated list")
                ']'.code -> return
                ','.code, ';'.code -> continue
                else -> skipValue(c, depth + 1)
            }
            when (clean()) {
                ']'.code -> return
                ','.code, ';'.code -> {}
                else -> throw malformed("Unterminated list")
            }
        }
    }

    /** A string to its closing [quote] (the opening one read), into [into] (null: passed over). */
    private fun string(quote: Char, into: StringBuilder?) {
        while (true) {
            if (pos == lim && !fill()) throw malformed("Unterminated string")
            val start = pos
            while (pos < lim) {
                val c = buf[pos]
                if (c == quote || c == '\\') break
                pos++
            }
            into?.append(buf, start, pos - start)
            if (pos == lim) continue
            if (buf[pos++] == quote) return
            val e = next()
            if (e < 0) throw malformed("Unterminated escape")
            val c = when (e.toChar()) {
                'u' -> hex()
                't' -> '\t'
                'b' -> '\b'
                'n' -> '\n'
                'r' -> '\r'
                'f' -> '\u000C'
                // Any other as itself (\", \\, \/ and the rest), as org.json took them.
                else -> e.toChar()
            }
            into?.append(c)
        }
    }

    /** The character of a \u escape's four hex digits (its `\u` read). */
    private fun hex(): Char {
        var v = 0
        var plain = true
        for (i in 0 until 4) {
            val c = next()
            if (c < 0) throw malformed("Unterminated escape")
            quad[i] = c.toChar()
            val d = Character.digit(c, 16)
            if (d < 0) plain = false else v = v * 16 + d
        }
        if (plain) return v.toChar()
        // As org.json read them (Integer.parseInt: a sign too).
        return try {
            String(quad).toInt(16).toChar()
        } catch (e: NumberFormatException) {
            throw malformed("Bad escape")
        }
    }

    /** A word (an unquoted value or name) starting with [c], into [into] (null: passed over); its length. */
    private fun word(c: Int, into: StringBuilder?): Int {
        if (c < 0 || ends(c.toChar())) return 0
        into?.append(c.toChar())
        var n = 1
        while (true) {
            if (pos == lim && !fill()) return n
            val start = pos
            while (pos < lim && !ends(buf[pos])) pos++
            into?.append(buf, start, pos - start)
            n += pos - start
            if (pos < lim) return n
        }
    }

    /** Where a word ends, as org.json's did. */
    private fun ends(c: Char): Boolean = when (c) {
        '{', '}', '[', ']', '/', '\\', ':', ',', '=', ';', '#', ' ', '\t', '\u000C', '\r', '\n' -> true
        else -> false
    }

    /**
     * A word as Android's org.json read it: null, true or false in any case, a whole number (0x hex, a leading 0
     * octal), a decimal one, else the word as text.
     */
    private fun literal(w: String): Any? {
        if (w.equals("null", ignoreCase = true)) return null
        if (w.equals("true", ignoreCase = true)) return true
        if (w.equals("false", ignoreCase = true)) return false
        if (w.indexOf('.') < 0) {
            val (digits, base) = when {
                w.startsWith("0x") || w.startsWith("0X") -> w.substring(2) to 16
                w.startsWith("0") && w.length > 1 -> w.substring(1) to 8
                else -> w to 10
            }
            try {
                return digits.toLong(base)
            } catch (e: NumberFormatException) {
                // Past a Long, an exponent, or not a number: tried as a decimal one.
            }
        }
        return try {
            w.toDouble()
        } catch (e: NumberFormatException) {
            w
        }
    }

    /** The next character but spaces, tabs and line ends, or -1 at the end. */
    private fun clean(): Int {
        while (true) {
            val c = next()
            if (c != ' '.code && c != '\t'.code && c != '\n'.code && c != '\r'.code) return c
        }
    }

    private fun next(): Int = if (pos < lim || fill()) buf[pos++].code else -1

    private fun peek(): Int = if (pos < lim || fill()) buf[pos].code else -1

    /** Reads on once [buf] is used up; false at the end of the text. */
    private fun fill(): Boolean {
        if (ended) return false
        before += lim
        pos = 0
        lim = 0
        while (true) {
            val n = reader.read(buf, 0, buf.size)
            if (n < 0) {
                ended = true
                return false
            }
            if (n > 0) {
                lim = n
                return true
            }
        }
    }

    private fun malformed(what: String) = Malformed("$what at character ${before + pos}")

    private companion object {
        const val BOM = 0xFEFF
        /** Lists and objects in lists and objects: far more than any answer has, far less than a stack can take. */
        const val MAX_DEPTH = 64
    }
}
