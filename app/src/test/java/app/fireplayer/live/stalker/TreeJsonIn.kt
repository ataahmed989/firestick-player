package app.fireplayer.live.stalker

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * [JsonIn] over an org.json tree, so the JVM tests drive the streaming parsers (android.util.JsonReader is a stub
 * here). Object keys come in org.json's order, not the text's.
 */
class TreeJsonIn(root: Any?) : JsonIn {
    private class Tok(val t: JsonIn.Token, val v: Any? = null)

    private val toks = ArrayList<Tok>()
    private var i = 0

    init {
        walk(root)
        toks += Tok(JsonIn.Token.END_DOCUMENT)
    }

    private fun walk(v: Any?) {
        when (v) {
            is JSONObject -> {
                toks += Tok(JsonIn.Token.BEGIN_OBJECT)
                for (k in v.keys()) {
                    toks += Tok(JsonIn.Token.NAME, k)
                    walk(v.opt(k))
                }
                toks += Tok(JsonIn.Token.END_OBJECT)
            }
            is JSONArray -> {
                toks += Tok(JsonIn.Token.BEGIN_ARRAY)
                for (j in 0 until v.length()) walk(v.opt(j))
                toks += Tok(JsonIn.Token.END_ARRAY)
            }
            null, JSONObject.NULL -> toks += Tok(JsonIn.Token.NULL)
            is Boolean -> toks += Tok(JsonIn.Token.BOOLEAN, v)
            is Number -> toks += Tok(JsonIn.Token.NUMBER, v)
            else -> toks += Tok(JsonIn.Token.STRING, v.toString())
        }
    }

    private fun take(t: JsonIn.Token): Tok {
        val k = toks[i]
        check(k.t == t) { "Expected $t but was ${k.t}" }
        i++
        return k
    }

    override fun peek(): JsonIn.Token = toks[i].t
    override fun beginArray() { take(JsonIn.Token.BEGIN_ARRAY) }
    override fun endArray() { take(JsonIn.Token.END_ARRAY) }
    override fun beginObject() { take(JsonIn.Token.BEGIN_OBJECT) }
    override fun endObject() { take(JsonIn.Token.END_OBJECT) }
    override fun hasNext(): Boolean = peek() != JsonIn.Token.END_ARRAY && peek() != JsonIn.Token.END_OBJECT && peek() != JsonIn.Token.END_DOCUMENT
    override fun nextName(): String = take(JsonIn.Token.NAME).v as String
    override fun nextString(): String {
        val k = toks[i]
        check(k.t == JsonIn.Token.STRING || k.t == JsonIn.Token.NUMBER) { "Expected a string but was ${k.t}" }
        i++
        return k.v.toString()
    }
    override fun nextBoolean(): Boolean = take(JsonIn.Token.BOOLEAN).v as Boolean
    override fun nextNull() { take(JsonIn.Token.NULL) }
    override fun nextLong(): Long = nextString().toLong()
    override fun skipValue() {
        var depth = 0
        do {
            when (toks[i].t) {
                JsonIn.Token.BEGIN_ARRAY, JsonIn.Token.BEGIN_OBJECT -> depth++
                JsonIn.Token.END_ARRAY, JsonIn.Token.END_OBJECT -> depth--
                else -> {}
            }
            i++
        } while (depth > 0)
    }

    companion object {
        fun of(text: String) = TreeJsonIn(JSONTokener(text).nextValue())
    }
}
