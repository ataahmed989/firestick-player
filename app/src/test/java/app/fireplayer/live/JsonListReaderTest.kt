package app.fireplayer.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.Reader
import java.io.StringReader

/** A JSON list of objects read as it arrives ([JsonListReader]), its members as Android's org.json read them. */
class JsonListReaderTest {

    /** Every object of [json], its members copied (the reader hands over the same map each time). */
    private fun read(json: String, keep: Set<String>? = null, reader: Reader = StringReader(json)): List<Map<String, String?>> {
        val out = ArrayList<Map<String, String?>>()
        JsonListReader(reader, keep).forEach { out += HashMap(it) }
        return out
    }

    /** Member "v" of the one object in a list, [value] written as it is. */
    private fun value(value: String): String? = read("""[{"v":$value}]""").single()["v"]

    @Test fun `an empty list has no objects`() {
        assertEquals(0, read("[]").size)
        assertEquals(0, read(" \n\t[ \r\n ] ").size)
        // org.json was given the answer trimmed, and passed over a byte order mark.
        assertEquals(0, read("\uFEFF[]").size)
        assertEquals(0, read("\u00A0 \uFEFF\n[]").size)
    }

    @Test fun `each object's members as text`() {
        assertEquals(listOf(mapOf("a" to "x", "b" to "1"), emptyMap(), mapOf("c" to "y")), read("""[{"a":"x","b":1},{},{"c":"y"}]"""))
    }

    @Test fun `escapes`() {
        assertEquals("a\"b\\c/d\be\u000Cf\ng\rh\ti", value(""""a\"b\\c\/d\be\ff\ng\rh\ti""""))
        // org.json took any other escaped character as itself.
        assertEquals("'xq", value(""""\'\x\q""""))
        // A raw control character in a string stays, as org.json kept it.
        assertEquals("a\tb\nc", value("\"a\tb\nc\""))
        assertEquals("", value("\"\""))
    }

    @Test fun `u escapes and surrogate pairs`() {
        assertEquals("A", value(""""\u0041""""))
        assertEquals("Français ★ €", value(""""Fran\u00e7ais \u2605 \u20AC""""))
        assertEquals("é", value(""""\u00E9""""))
        // A character past the first plane: two escapes make one surrogate pair, the same text as when written out.
        val smile = value(""""\ud83d\ude00"""")
        assertEquals("😀", smile)
        assertEquals(0x1F600, smile!!.codePointAt(0))
        assertEquals("😀 Ελληνικά 中文", value("\"😀 Ελληνικά 中文\""))
        // A lone half is kept as it came (org.json didn't check them).
        assertEquals("\ud83dx", value(""""\ud83dx""""))
        assertEquals("\u0000", value(""""\u0000""""))
    }

    @Test fun `numbers as org json read them`() {
        assertEquals("101", value("101"))
        assertEquals("-7", value("-7"))
        assertEquals("0", value("0"))
        assertEquals("0", value("-0"))
        assertEquals("12345678901", value("12345678901"))
        assertEquals("1.5", value("1.5"))
        assertEquals("1.5", value("1.50"))
        assertEquals("-2.25", value("-2.25"))
        assertEquals("100.0", value("1e2"))
        assertEquals("100.0", value("1E+2"))
        assertEquals("0.0025", value("2.5e-3"))
        // Past a Long: a Double.
        assertEquals("1.0E20", value("100000000000000000000"))
        // Android's org.json read a leading 0 as octal, and 0x as hex.
        assertEquals("8", value("010"))
        assertEquals("31", value("0x1F"))
        assertEquals("8.0", value("08"))
    }

    @Test fun `true false and null`() {
        assertEquals("true", value("true"))
        assertEquals("false", value("false"))
        // In any case, as org.json took them.
        assertEquals("true", value("TRUE"))
        val o = read("""[{"v":null,"w":Null}]""").single()
        assertTrue(o.containsKey("v"))
        assertNull(o["v"])
        assertTrue(o.containsKey("w"))
        assertNull(o["w"])
    }

    @Test fun `a bare word is text`() {
        assertEquals("abc", value("abc"))
        assertEquals("12abc", value("12abc"))
    }

    @Test fun `nested lists and objects are passed over`() {
        val o = read("""[{"a":[1,{"b":[2,"]}\"",{}]}],"c":"x","d":{"e":{"f":[]},"g":"}"},"h":[],"i":{},"j":2}]""").single()
        assertEquals(mapOf("c" to "x", "j" to "2"), o)
    }

    @Test fun `items that aren't objects are passed over`() {
        assertEquals(listOf(mapOf("a" to "2"), mapOf("a" to "3")), read("""[1, "x", null, true, [{"a":1}], {"a":2}, -3.5, {"a":3}]"""))
    }

    @Test fun `org json's leniency`() {
        assertEquals(listOf(mapOf("a" to "b")), read("""[{'a':'b'}]"""))
        assertEquals(listOf(mapOf("a" to "b", "c" to "d")), read("""[{"a"="b";"c"=>"d"}]"""))
        // A name without quotes, but not one that reads as a number, true, false or null.
        assertEquals(listOf(mapOf("a" to "1")), read("""[{a:1}]"""))
        // Empty items are nulls, passed over.
        assertEquals(listOf(mapOf("a" to "1"), mapOf("a" to "2")), read("""[,{"a":1},,{"a":2};]"""))
        // What follows the list isn't read.
        assertEquals(listOf(mapOf("a" to "1")), read("""[{"a":1}] <b>Notice</b>: ..."""))
    }

    @Test fun `the last of a repeated name counts`() {
        assertEquals(mapOf("a" to "2"), read("""[{"a":1,"a":2}]""").single())
        assertEquals(emptyMap<String, String?>(), read("""[{"a":1,"a":[1]}]""").single())
    }

    @Test fun `only the names asked for are kept`() {
        val list = read("""[{"a":1,"b":"two","c":[3],"d":null},{"b":"x","e":"y"}]""", keep = setOf("a", "d", "e"))
        assertEquals(listOf(mapOf("a" to "1", "d" to null), mapOf("e" to "y")), list)
    }

    @Test fun `objects are handed over as they arrive, before the rest is read`() {
        var handed = 0
        val parts = ArrayDeque(listOf("""[{"a":1},""", """{"a":2}""", "]"))
        val reader = object : Reader() {
            override fun read(cbuf: CharArray, off: Int, len: Int): Int {
                val p = parts.removeFirstOrNull() ?: return -1
                // The second object is asked for only once the first was handed over.
                if (p.startsWith("""{"a":2""")) assertEquals(1, handed)
                p.toCharArray().copyInto(cbuf, off)
                return p.length
            }
            override fun close() {}
        }
        JsonListReader(reader).forEach { handed++ }
        assertEquals(2, handed)
    }

    @Test fun `the same however the text arrives`() {
        val name = "x".repeat(40_000) + "\\u00e9\\\"" + "y".repeat(20_000)
        val json = buildString {
            append("[")
            for (i in 0 until 500) {
                if (i > 0) append(",\n")
                append("""{"id":$i,"name":"Channel $i é😀","n":${i * 7},"x":[{"y":"]"}],"z":null,"t":true}""")
            }
            append(""",{"id":"long","name":"$name"}]""")
        }
        val whole = read(json)
        assertEquals(501, whole.size)
        assertEquals(mapOf("id" to "3", "name" to "Channel 3 é😀", "n" to "21", "z" to null, "t" to "true"), whole[3])
        assertEquals("x".repeat(40_000) + "é\"" + "y".repeat(20_000), whole.last()["name"])
        for (size in listOf(1, 2, 7, 4096, 16 * 1024 + 3)) {
            assertEquals("$size at a time", whole, read(json, reader = Trickle(json, size)))
        }
    }

    @Test fun `malformed text fails, never a list cut short`() {
        val bad = listOf(
            "", "   ", "<html>Login failed</html>", """{"a":1}""", "null", "\"[]\"",
            "[", "[{", """[{"a":1}""", """[{"a":1},""", """[{"a":1""", """[{"a":"x""", """[{"a":"x\"""",
            """[{"a" 1}]""", """[{"a":1 "b":2}]""", """[{"a":}]""", """[{"a":1,}]""", """[{1:2}]""", """[{true:1}]""",
            """[1 2]""", """[{"a":1}{"a":2}]""", """[{"a":[1}]""", """[{"a":{"b":1]}]""", """[{"a":"\u12"}]""",
            """[{"a":"\u12G4"}]""", "[{\"a\":\"\\", """[{"a":NaN}]""", """[{"a":Infinity}]""", """[{"a":1e999}]""",
        )
        for (json in bad) assertThrows(json, JsonListReader.Malformed::class.java) { read(json) }
    }

    @Test fun `lists nested too deep fail without running out of stack`() {
        assertThrows(JsonListReader.Malformed::class.java) { read("""[{"a":""" + "[".repeat(100_000)) }
        assertThrows(JsonListReader.Malformed::class.java) { read("""[{"a":""" + "[".repeat(50_000) + "]".repeat(50_000) + "}]") }
        // Not so deep: passed over.
        assertEquals(listOf(mapOf("b" to "1")), read("""[{"a":""" + "[".repeat(20) + "]".repeat(20) + ""","b":1}]"""))
    }

    @Test fun `what went wrong names no part of the text`() {
        val e = assertThrows(JsonListReader.Malformed::class.java) { read("""[{"url":"http://host.example/live/user/pass" "b":1}]""") }
        assertFalse(e.message!!.contains("host"))
        assertFalse(e.message!!.contains("user"))
    }

    @Test fun `a failed read goes on as it is`() {
        class Cut : IOException()
        val reader = object : Reader() {
            var n = 0
            override fun read(cbuf: CharArray, off: Int, len: Int): Int {
                if (n++ > 0) throw Cut()
                "[{\"a\":1},".toCharArray().copyInto(cbuf, off)
                return 9
            }
            override fun close() {}
        }
        assertThrows(Cut::class.java) { read("", reader = reader) }
    }
}

/** [text] handed out [size] characters at a time; [at]: how much so far. */
class Trickle(private val text: String, private val size: Int) : Reader() {
    var at = 0
        private set

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (at >= text.length) return -1
        val n = minOf(size, len, text.length - at)
        text.toCharArray(cbuf, off, at, at + n)
        at += n
        return n
    }

    override fun close() {}
}
