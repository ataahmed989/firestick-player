package app.fireplayer.live.stalker

import java.io.Reader

/**
 * A streaming [JsonIn] over a [Reader], for JVM tests of big answers (android.util.JsonReader is a stub here and
 * [TreeJsonIn] holds the whole tree). Lenient where the portal parsers don't care: `,` and `:` are separators only.
 */
class StreamJsonIn(private val r: Reader) : JsonIn {
    private enum class L { BO, EO, BA, EA, STR, NUM, TRUE, FALSE, NULL, EOF }

    private val buf = CharArray(64 * 1024)
    private var pos = 0
    private var lim = 0
    private var la: L? = null
    private var laText: String? = null
    private var started = false

    /** Open containers: true for an object whose next string is a name. */
    private val objects = ArrayList<Boolean?>()

    private fun read(): Int {
        if (pos == lim) {
            lim = r.read(buf, 0, buf.size)
            pos = 0
            if (lim <= 0) { lim = 0; return -1 }
        }
        return buf[pos++].code
    }

    private fun unread() { pos-- }

    private fun look(): L {
        la?.let { return it }
        var c = read()
        if (!started) { started = true; if (c == 0xFEFF) c = read() }
        while (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == ','.code || c == ':'.code) c = read()
        laText = null
        val l = when (c) {
            -1 -> L.EOF
            '{'.code -> L.BO
            '}'.code -> L.EO
            '['.code -> L.BA
            ']'.code -> L.EA
            '"'.code -> { laText = string(); L.STR }
            't'.code -> { word("rue"); L.TRUE }
            'f'.code -> { word("alse"); L.FALSE }
            'n'.code -> { word("ull"); L.NULL }
            else -> {
                val sb = StringBuilder()
                var d = c
                while (d >= 0 && (d.toChar().isDigit() || d == '-'.code || d == '+'.code || d == '.'.code || d == 'e'.code || d == 'E'.code)) {
                    sb.append(d.toChar())
                    d = read()
                }
                if (d >= 0) unread()
                check(sb.isNotEmpty()) { "unexpected character ${c.toChar()}" }
                laText = sb.toString()
                L.NUM
            }
        }
        la = l
        return l
    }

    private fun word(rest: String) {
        for (ch in rest) check(read() == ch.code) { "bad literal" }
    }

    private fun string(): String {
        val sb = StringBuilder()
        while (true) {
            val c = read()
            check(c >= 0) { "unterminated string" }
            when (c) {
                '"'.code -> return sb.toString()
                '\\'.code -> when (val e = read()) {
                    'n'.code -> sb.append('\n')
                    't'.code -> sb.append('\t')
                    'r'.code -> sb.append('\r')
                    'b'.code -> sb.append('\b')
                    'f'.code -> sb.append('\u000C')
                    'u'.code -> {
                        var v = 0
                        repeat(4) { v = v * 16 + Character.digit(read(), 16) }
                        sb.append(v.toChar())
                    }
                    else -> sb.append(e.toChar())
                }
                else -> sb.append(c.toChar())
            }
        }
    }

    private fun take(l: L): String? {
        check(look() == l) { "Expected $l but was ${look()}" }
        la = null
        return laText
    }

    private fun inObjectExpectingName() = objects.isNotEmpty() && objects.last() == true

    private fun valueDone() {
        if (objects.isNotEmpty() && objects.last() == false) objects[objects.size - 1] = true
    }

    override fun peek(): JsonIn.Token = when (look()) {
        L.BO -> JsonIn.Token.BEGIN_OBJECT
        L.EO -> JsonIn.Token.END_OBJECT
        L.BA -> JsonIn.Token.BEGIN_ARRAY
        L.EA -> JsonIn.Token.END_ARRAY
        L.STR -> if (inObjectExpectingName()) JsonIn.Token.NAME else JsonIn.Token.STRING
        L.NUM -> JsonIn.Token.NUMBER
        L.TRUE, L.FALSE -> JsonIn.Token.BOOLEAN
        L.NULL -> JsonIn.Token.NULL
        L.EOF -> JsonIn.Token.END_DOCUMENT
    }

    override fun beginArray() { take(L.BA); objects += null }
    override fun endArray() { take(L.EA); objects.removeAt(objects.size - 1); valueDone() }
    override fun beginObject() { take(L.BO); objects += true }
    override fun endObject() { take(L.EO); objects.removeAt(objects.size - 1); valueDone() }

    override fun hasNext(): Boolean = look().let { it != L.EA && it != L.EO && it != L.EOF }

    override fun nextName(): String {
        check(inObjectExpectingName()) { "Expected a name" }
        val n = take(L.STR)!!
        objects[objects.size - 1] = false
        return n
    }

    override fun nextString(): String {
        val l = look()
        check(l == L.STR || l == L.NUM) { "Expected a string but was $l" }
        la = null
        valueDone()
        return laText!!
    }

    override fun nextBoolean(): Boolean {
        val l = look()
        check(l == L.TRUE || l == L.FALSE) { "Expected a boolean but was $l" }
        la = null
        valueDone()
        return l == L.TRUE
    }

    override fun nextNull() { take(L.NULL); valueDone() }

    override fun nextLong(): Long = nextString().toLong()

    override fun skipValue() {
        if (peek() == JsonIn.Token.NAME) { nextName(); return }
        var depth = 0
        do {
            when (look()) {
                L.BO, L.BA -> depth++
                L.EO, L.EA -> depth--
                L.EOF -> return
                else -> {}
            }
            la = null
        } while (depth > 0)
        valueDone()
    }
}
