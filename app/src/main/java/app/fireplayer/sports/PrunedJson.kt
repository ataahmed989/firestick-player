package app.fireplayer.sports

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.Reader

/**
 * Reads JSON as it arrives and keeps only the fields named in [keep], at any depth. A scores answer is mostly links,
 * odds, photos and statistics (a Grand Slam day is 1.8 MB, a day of basketball 0.2 MB) that would otherwise all be
 * made into objects on a small TV: what isn't named is read past without making anything of it.
 *
 * What's kept is ordinary [JSONObject]s and [JSONArray]s. Numbers and the words true, false and null are read as
 * org.json reads them. Broken or cut-off JSON is an [IOException]; so is anything nested deeper than [DEEPEST].
 *
 * [drop] is asked before a named field's value is read, with what's read of its object so far: true passes over it too.
 */
class PrunedJson(
    private val input: Reader,
    private val keep: Fields,
    private val drop: ((into: JSONObject, name: String) -> Boolean)? = null,
) {

    /**
     * The names of the fields kept, found by hash so a name that isn't kept is never made into a String. Of a list in
     * [firstOnly] only the first entry is kept. [every]: all of them are kept, whatever they're called.
     */
    class Fields(vararg names: String, internal val firstOnly: Set<String> = emptySet(), private val every: Boolean = false) {
        private val sorted = names.distinct().sortedBy { it.hashCode() }
        private val hashes = IntArray(sorted.size) { sorted[it].hashCode() }

        internal fun find(hash: Int, text: StringBuilder): String? {
            if (every) return text.toString()
            var i = hashes.binarySearch(hash)
            if (i < 0) return null
            while (i > 0 && hashes[i - 1] == hash) i--
            while (i < hashes.size && hashes[i] == hash) {
                if (sorted[i].contentEquals(text)) return sorted[i]
                i++
            }
            return null
        }
    }

    private val buffer = CharArray(8 * 1024)
    private var at = 0
    private var end = 0
    private val text = StringBuilder(128)
    private var hash = 0

    /** The whole answer, which must be an object. */
    fun readObject(): JSONObject {
        if (next() != '{'.code) throw broken()
        return objectBody(1)
    }

    private fun broken() = IOException("Not the JSON expected")

    /** The next character, or -1 at the end. */
    private fun read(): Int {
        if (at >= end) {
            end = input.read(buffer, 0, buffer.size)
            at = 0
            if (end <= 0) {
                end = 0
                return -1
            }
        }
        return buffer[at++].code
    }

    /** The next character that isn't white space; the end is broken JSON. */
    private fun next(): Int {
        while (true) {
            val c = read()
            if (c < 0) throw broken()
            if (c > ' '.code) return c
        }
    }

    private fun objectBody(depth: Int): JSONObject {
        if (depth > DEEPEST) throw broken()
        val out = JSONObject()
        fields { name ->
            if (name == null || drop?.invoke(out, name) == true) skip(next())
            else out.put(name, value(next(), depth, name in keep.firstOnly))
        }
        return out
    }

    /** Each field of an object just opened: [each] gets its name (null: not kept) and reads its value. */
    private inline fun fields(each: (String?) -> Unit) {
        var c = next()
        if (c == '}'.code) return
        while (true) {
            if (c != '"'.code) throw broken()
            string()
            val name = keep.find(hash, text)
            if (next() != ':'.code) throw broken()
            each(name)
            c = next()
            if (c == '}'.code) return
            if (c != ','.code) throw broken()
            c = next()
        }
    }

    private fun value(first: Int, depth: Int, one: Boolean = false): Any = when (first) {
        '{'.code -> objectBody(depth + 1)
        '['.code -> array(depth + 1, one)
        '"'.code -> { string(); text.toString() }
        else -> word(first)
    }

    private fun array(depth: Int, one: Boolean): JSONArray {
        if (depth > DEEPEST) throw broken()
        val out = JSONArray()
        var c = next()
        if (c == ']'.code) return out
        while (true) {
            if (one && out.length() == 1) skip(c) else out.put(value(c, depth))
            c = next()
            if (c == ']'.code) return out
            if (c != ','.code) throw broken()
            c = next()
        }
    }

    /** A number, true, false or null: up to the character that ends it, which is left to be read again. */
    private fun word(first: Int): Any {
        text.setLength(0)
        var c = first
        while (c > ' '.code && c != ','.code && c != '}'.code && c != ']'.code) {
            if (text.length >= LONGEST_WORD) throw broken()
            text.append(c.toChar())
            c = read()
        }
        if (c >= 0) at--
        return when (val s = text.toString()) {
            "true" -> true
            "false" -> false
            "null" -> JSONObject.NULL
            else -> s.toIntOrNull() ?: s.toLongOrNull() ?: s.toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() } ?: throw broken()
        }
    }

    /** A string's text into [text], and its [hash]; its opening quote has been read. */
    private fun string() {
        text.setLength(0)
        var h = 0
        while (true) {
            var c = read()
            if (c < 0) throw broken()
            if (c == '"'.code) break
            if (c == '\\'.code) c = escaped()
            text.append(c.toChar())
            h = 31 * h + c
        }
        hash = h
    }

    private fun escaped(): Int = when (val c = read()) {
        'n'.code -> '\n'.code
        't'.code -> '\t'.code
        'r'.code -> '\r'.code
        'b'.code -> '\b'.code
        'f'.code -> 12
        'u'.code -> {
            var code = 0
            repeat(4) {
                val d = Character.digit(read(), 16)
                if (d < 0) throw broken()
                code = code * 16 + d
            }
            code
        }
        -1 -> throw broken()
        else -> c
    }

    /** Past the value starting with [first], whatever is in it. */
    private fun skip(first: Int) {
        when (first) {
            '"'.code -> skipString()
            '{'.code, '['.code -> {
                var open = 1
                while (open > 0) {
                    when (next()) {
                        '"'.code -> skipString()
                        '{'.code, '['.code -> open++
                        '}'.code, ']'.code -> open--
                    }
                }
            }
            else -> {
                var c = first
                while (c > ' '.code && c != ','.code && c != '}'.code && c != ']'.code) c = read()
                if (c < 0) throw broken()
                at--
            }
        }
    }

    private fun skipString() {
        while (true) {
            val c = read()
            if (c < 0) throw broken()
            if (c == '"'.code) return
            if (c == '\\'.code && read() < 0) throw broken()
        }
    }

    private companion object {
        const val DEEPEST = 40
        const val LONGEST_WORD = 64
    }
}
