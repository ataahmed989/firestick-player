package app.fireplayer.ui

import android.content.Context
import app.fireplayer.R

/**
 * The notes of what each update brought, shipped in the app (res/raw/whats_new.txt), so "What's new" works offline:
 * entries newest first, each ended by a line "---"; an entry's first line is its heading, the rest its lines "- …".
 * Only the newest is shown. Each release adds its entry at the top. Read when the button is pressed, never at the start.
 */
object WhatsNew {

    class Entry(val heading: String, val lines: List<String>)

    /** The entries in [text], newest first; blank entries are skipped. */
    fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        var heading: String? = null
        val lines = ArrayList<String>()
        fun end() {
            heading?.let { out += Entry(it, lines.toList()) }
            heading = null
            lines.clear()
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line == SEPARATOR -> end()
                line.isEmpty() -> Unit
                heading == null -> heading = line
                else -> lines += line.removePrefix("-").trim()
            }
        }
        end()
        return out
    }

    /** The newest entry in the app, or null if there's none to show. */
    fun newest(context: Context): Entry? = runCatching {
        context.resources.openRawResource(R.raw.whats_new).bufferedReader().use { parse(it.readText()).firstOrNull() }
    }.getOrNull()

    private const val SEPARATOR = "---"
}
