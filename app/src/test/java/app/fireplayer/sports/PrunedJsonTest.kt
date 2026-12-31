package app.fireplayer.sports

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.Reader
import java.io.StringReader

/** The slim JSON reader: what's named is kept exactly, the rest is read past, and broken answers are refused. */
class PrunedJsonTest {

    private val fields = PrunedJson.Fields("events", "id", "name", "score", "live", "note", "at")

    private fun read(text: String) = PrunedJson(StringReader(text), fields).readObject()

    /** Hands over a few characters at a time, as a slow connection does. */
    private class Drip(text: String, private val step: Int) : Reader() {
        private val inner = StringReader(text)
        override fun read(b: CharArray, off: Int, len: Int): Int = inner.read(b, off, minOf(len, step))
        override fun close() = inner.close()
    }

    @Test
    fun keepsOnlyTheNamedFields() {
        val o = read("""{"links":[{"href":"x","name":"no"}],"events":[{"id":"7","odds":{"id":"1"},"score":3}],"day":{"id":"2"}}""")
        assertEquals(listOf("events"), o.keys().asSequence().toList())
        val e = o.getJSONArray("events").getJSONObject(0)
        assertEquals(setOf("id", "score"), e.keys().asSequence().toSet())
        assertEquals("7", e.getString("id"))
        assertEquals(3, e.getInt("score"))
    }

    @Test
    fun readsEveryKindOfValue() {
        val o = read("""{ "id" : -12 , "score":2.5, "live":true, "note":null, "at":1798707974500, "name":"", "events":[ 1, false, null, "a", [], {} ] }""")
        assertEquals(-12, o.getInt("id"))
        assertEquals(2.5, o.getDouble("score"), 0.0)
        assertTrue(o.getBoolean("live"))
        assertTrue(o.isNull("note"))
        assertEquals(1798707974500L, o.getLong("at"))
        assertEquals("", o.getString("name"))
        val a = o.getJSONArray("events")
        assertEquals(6, a.length())
        assertFalse(a.getBoolean(1))
        assertEquals("a", a.getString(3))
        assertEquals(0, a.getJSONArray(4).length())
        assertEquals(0, a.getJSONObject(5).length())
    }

    @Test
    fun textWithEscapesAndAccents() {
        val o = read("""{"name":"Bj\u00f6rn \"B\" O\/K\\ \n Ñ 日本","skip\"ped":"a\"}","id":"after"}""")
        assertEquals("Björn \"B\" O/K\\ \n Ñ 日本", o.getString("name"))
        assertEquals("after", o.getString("id"))
    }

    @Test
    fun whatIsPassedOverMayHoldAnything() {
        val o = read("""{"x":{"events":[{"a":"]}\\"},{"b":[1,2,{"c":-0.5e3}]}]},"y":-1.5,"z":null,"id":"kept","w":[[[]]]}""")
        assertEquals("kept", o.getString("id"))
        assertEquals(1, o.length())
    }

    @Test
    fun sameAnswerHoweverItArrives() {
        val text = """{"events":[{"id":"1","name":"Cavs at Lakers","score":101.0,"skip":[{"q":"\\"}],"live":false},{"id":"2","note":"ab"}]}"""
        for (step in 1..7) assertEquals(read(text).toString(), PrunedJson(Drip(text, step), fields).readObject().toString())
    }

    @Test
    fun twoNamesWithOneHashAreToldApart() {
        // "Aa" and "BB" have the same hash.
        val o = PrunedJson(StringReader("""{"BB":1,"Aa":2,"AaBB":3}"""), PrunedJson.Fields("Aa", "BBAa")).readObject()
        assertEquals(1, o.length())
        assertEquals(2, o.getInt("Aa"))
        val both = PrunedJson(StringReader("""{"BB":1,"Aa":2}"""), PrunedJson.Fields("Aa", "BB")).readObject()
        assertEquals(1, both.getInt("BB"))
        assertEquals(2, both.getInt("Aa"))
    }

    @Test
    fun onlyTheFirstOfAListAndNothingOfADroppedOne() {
        val o = PrunedJson(StringReader("""{"events":[{"id":"1"},{"id":"2"},[3]],"name":[],"note":[1,2],"id":"x"}"""), PrunedJson.Fields("events", "id", "name", "note", firstOnly = setOf("events", "name"))).readObject()
        assertEquals(1, o.getJSONArray("events").length())
        assertEquals(0, o.getJSONArray("name").length())
        assertEquals(2, o.getJSONArray("note").length())
        assertEquals("x", o.getString("id"))
        val dropped = PrunedJson(StringReader("""{"name":"no","events":[{"id":"1"}],"id":"x"}"""), fields) { into, name -> name == "events" && into.optString("name") == "no" }.readObject()
        assertFalse(dropped.has("events"))
        assertEquals("x", dropped.getString("id"))
    }

    @Test
    fun brokenAnswersAreRefused() {
        for (bad in listOf("", "[]", "<html>", "{", "{\"id\"", "{\"id\":}", "{\"id\":\"1\"", "{\"id\":\"1\" \"x\":2}", "{\"x\":[1,2", "{\"id\":nope}", "{\"id\":\"\\u00g1\"}", "{\"x\":\"cut")) {
            assertThrows("$bad was taken", IOException::class.java) { read(bad) }
        }
        val deep = "{\"events\":" + "[".repeat(60) + "]".repeat(60) + "}"
        assertThrows(IOException::class.java) { read(deep) }
    }

    @Test
    fun agreesWithTheOrdinaryReader() {
        val text = """{"id":"1","events":[{"name":"A","score":1.25,"events":[{"id":"x"}]},{"name":"B","live":true}],"at":5}"""
        assertEquals(JSONObject(text).toString(), read(text).toString())
    }
}
