package app.fireplayer.live.stalker

import android.util.JsonReader
import android.util.JsonToken

/**
 * A streaming JSON reader, as little of one as the portal parsers need: big answers (the channel list, the guide)
 * are read token by token and never held whole. [AndroidJsonIn] is the app's; the JVM tests drive the same parsers
 * over a parsed tree (android.util.JsonReader is a stub there).
 */
interface JsonIn {
    enum class Token { BEGIN_ARRAY, END_ARRAY, BEGIN_OBJECT, END_OBJECT, NAME, STRING, NUMBER, BOOLEAN, NULL, END_DOCUMENT }

    fun peek(): Token
    fun beginArray()
    fun endArray()
    fun beginObject()
    fun endObject()
    fun hasNext(): Boolean
    fun nextName(): String
    /** A string, or a number as its text. */
    fun nextString(): String
    fun nextBoolean(): Boolean
    fun nextNull()
    fun nextLong(): Long
    fun skipValue()
}

/** Reads a scalar as text: strings and numbers as they are, booleans as "1"/"0", null (or a nested value, skipped) as null. */
fun JsonIn.scalar(): String? = when (peek()) {
    JsonIn.Token.STRING, JsonIn.Token.NUMBER -> nextString()
    JsonIn.Token.BOOLEAN -> if (nextBoolean()) "1" else "0"
    JsonIn.Token.NULL -> { nextNull(); null }
    else -> { skipValue(); null }
}

class AndroidJsonIn(private val r: JsonReader) : JsonIn {
    init {
        r.isLenient = true
    }

    override fun peek(): JsonIn.Token = when (r.peek()) {
        JsonToken.BEGIN_ARRAY -> JsonIn.Token.BEGIN_ARRAY
        JsonToken.END_ARRAY -> JsonIn.Token.END_ARRAY
        JsonToken.BEGIN_OBJECT -> JsonIn.Token.BEGIN_OBJECT
        JsonToken.END_OBJECT -> JsonIn.Token.END_OBJECT
        JsonToken.NAME -> JsonIn.Token.NAME
        JsonToken.STRING -> JsonIn.Token.STRING
        JsonToken.NUMBER -> JsonIn.Token.NUMBER
        JsonToken.BOOLEAN -> JsonIn.Token.BOOLEAN
        JsonToken.NULL -> JsonIn.Token.NULL
        else -> JsonIn.Token.END_DOCUMENT
    }

    override fun beginArray() = r.beginArray()
    override fun endArray() = r.endArray()
    override fun beginObject() = r.beginObject()
    override fun endObject() = r.endObject()
    override fun hasNext(): Boolean = r.hasNext()
    override fun nextName(): String = r.nextName()
    override fun nextString(): String = r.nextString()
    override fun nextBoolean(): Boolean = r.nextBoolean()
    override fun nextNull() = r.nextNull()
    override fun nextLong(): Long = r.nextLong()
    override fun skipValue() = r.skipValue()
}
