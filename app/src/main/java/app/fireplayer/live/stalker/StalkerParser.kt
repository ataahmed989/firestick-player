package app.fireplayer.live.stalker

import app.fireplayer.live.Channel
import app.fireplayer.live.ChannelGroup
import app.fireplayer.live.Programme
import org.json.JSONArray
import org.json.JSONObject
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Reads a portal's answers into the Live TV model: genres, channels (streamed, or a page at a time), the guide
 * (streamed) and the account's expiry. Pure: org.json for small answers, [JsonIn] for big ones.
 */
object StalkerParser {
    /** Genres that are not TV channel groups (all, DVB tuners, recordings). */
    val SKIP_GENRES = setOf("*", "dvb", "pvr")

    const val MAX_CHANNELS = 60_000
    const val MAX_PAGES = 1_000

    /** The genres of `itv.get_genres` as groups, or null when the answer has no list. */
    fun genres(playlistId: String, root: JSONObject?): List<ChannelGroup>? {
        val js = root?.opt("js")
        val arr = (js as? JSONArray) ?: ((js as? JSONObject)?.opt("data") as? JSONArray) ?: return null
        val out = ArrayList<ChannelGroup>()
        val known = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = str(o.opt("id"))?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (id.lowercase(Locale.ROOT) in SKIP_GENRES) continue
            if (!known.add(id)) continue
            val title = str(o.opt("title"))?.trim()?.takeIf { it.isNotEmpty() } ?: id
            out += ChannelGroup(playlistId, id, title, out.size)
        }
        return out
    }

    // ---- Channels -------------------------------------------------------------------------------------------------

    /** One channel row as read: its scalar fields, and its `cmds` entries (each a scalar map). */
    class Row(val fields: Map<String, String?>, val cmds: List<Map<String, String?>> = emptyList()) {
        operator fun get(key: String): String? = fields[key]
        override fun toString() = "Row"
    }

    /** What turns rows into channels: the playlist, the portal's base (logos), its genre ids, the stream format. */
    class ChannelRules(
        val playlistId: String,
        val base: String,
        val genreIds: Set<String>,
        /** "auto", "ts" or "m3u8". */
        val output: String = "auto",
        val max: Int = MAX_CHANNELS,
    )

    /** Channels in the order read; a repeated id or an unsubscribed channel is skipped, at most [ChannelRules.max]. */
    class Channels(private val rules: ChannelRules) {
        val list = ArrayList<Channel>()
        private val seen = HashSet<String>()

        val full: Boolean get() = list.size >= rules.max

        /** Every id seen, skipped ones included (paging stops when a page brings none). */
        val seenCount: Int get() = seen.size

        /** Adds [row]; false when it was skipped. */
        fun add(row: Row): Boolean {
            if (full) return false
            val id = row["id"]?.trim()?.takeIf { it.isNotEmpty() } ?: return false
            if (!seen.add(id)) return false
            val ch = channelOf(row, id, list.size, rules) ?: return false
            list += ch
            return true
        }
    }

    private val PICK = compareBy<Map<String, String?>>(
        { it["priority"]?.trim()?.toLongOrNull() ?: Long.MAX_VALUE },
        { it["id"]?.trim()?.toLongOrNull() ?: Long.MAX_VALUE },
        { it["id"].orEmpty() },
    )

    private fun channelOf(row: Row, id: String, position: Int, rules: ChannelRules): Channel? {
        // A cmds list: the lowest (priority, id), so the stored URL stays the same from one update to the next.
        val pick = row.cmds.filter { !it["url"].isNullOrBlank() }.minWithOrNull(PICK)
        val cmd = (pick?.get("url") ?: row["cmd"]).orEmpty().trim()
        if (StalkerProtocol.stripSolution(cmd).startsWith("udp://wtf", ignoreCase = true)) return null
        val httpTmp = if (pick != null && pick.containsKey("use_http_tmp_link")) pick["use_http_tmp_link"]
        else row.fields["use_http_tmp_link"]
        val balancing = if (pick != null && pick.containsKey("use_load_balancing")) pick["use_load_balancing"]
        else row.fields["use_load_balancing"]
        val hasFlags = (pick != null && (pick.containsKey("use_http_tmp_link") || pick.containsKey("use_load_balancing"))) ||
            row.fields.containsKey("use_http_tmp_link") || row.fields.containsKey("use_load_balancing")
        val needsLink = StalkerProtocol.needsLink(
            if (hasFlags) httpTmp ?: "0" else null,
            if (hasFlags) balancing ?: "0" else null,
            cmd,
        )
        val ext = when (rules.output) {
            "ts", "m3u8" -> rules.output
            else -> StalkerProtocol.formatHint(cmd) ?: "ts"
        }
        val genre = row["tv_genre_id"]?.trim()?.takeIf { it.isNotEmpty() && it in rules.genreIds }
        val xmltv = row["xmltv_id"]?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        val archive = if (StalkerProtocol.truthy(row["enable_tv_archive"])) {
            (row["tv_archive_duration"]?.trim()?.toIntOrNull() ?: 0) / 24
        } else 0
        return Channel(
            playlistId = rules.playlistId,
            id = id,
            number = row["number"]?.trim()?.toIntOrNull() ?: (position + 1),
            name = row["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: id,
            logo = logoOf(row["logo"], rules.base),
            groupId = genre,
            url = StalkerProtocol.Placeholder(rules.playlistId, id, ext, needsLink, cmd).encode(),
            epgRef = xmltv ?: syntheticRef(rules.playlistId, id),
            archiveDays = archive.coerceAtLeast(0),
            position = position,
        )
    }

    /** The guide ref of a channel without an XMLTV id; the playlist prefix keeps it from matching another playlist. */
    fun syntheticRef(playlistId: String, channelId: String) = "sp:${playlistId.take(8)}:$channelId"

    /** A logo as given when it is an absolute address, else the portal's logo folder. */
    fun logoOf(logo: String?, base: String): String? {
        val l = logo?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return when {
            l.startsWith("http://", true) || l.startsWith("https://", true) -> l
            l.startsWith("//") -> (base.substringBefore("://", "http")) + ":" + l
            l.startsWith("/") -> (StalkerProtocol.rootOf(base) ?: return null) + l
            else -> "$base/misc/logos/320/$l"
        }
    }

    /**
     * Streams `itv.get_all_channels` (`js.data[]` or `js[]`) into channels; null when the answer has no list (`js`
     * false, an error), never an empty list for a garbled answer. Unknown and nested keys are skipped unread.
     */
    fun channels(input: JsonIn, rules: ChannelRules): List<Channel>? {
        val acc = Channels(rules)
        var found = false
        if (input.peek() != JsonIn.Token.BEGIN_OBJECT) return null
        input.beginObject()
        while (input.hasNext()) {
            if (input.nextName() != "js") { input.skipValue(); continue }
            when (input.peek()) {
                JsonIn.Token.BEGIN_ARRAY -> { found = true; readRows(input, acc) }
                JsonIn.Token.BEGIN_OBJECT -> {
                    input.beginObject()
                    while (input.hasNext()) {
                        if (input.nextName() == "data" && input.peek() == JsonIn.Token.BEGIN_ARRAY) {
                            found = true
                            readRows(input, acc)
                        } else input.skipValue()
                        if (acc.full) return acc.list
                    }
                    input.endObject()
                }
                else -> input.skipValue()
            }
            if (acc.full) return acc.list
        }
        input.endObject()
        return if (found) acc.list else null
    }

    private fun readRows(input: JsonIn, acc: Channels) {
        input.beginArray()
        while (input.hasNext()) {
            if (input.peek() != JsonIn.Token.BEGIN_OBJECT) { input.skipValue(); continue }
            acc.add(readRow(input))
            if (acc.full) return
        }
        input.endArray()
    }

    private val ROW_KEYS = setOf(
        "id", "number", "name", "logo", "tv_genre_id", "xmltv_id", "cmd", "use_http_tmp_link", "use_load_balancing",
        "enable_tv_archive", "tv_archive_duration",
    )
    private val CMD_KEYS = setOf("id", "url", "priority", "use_http_tmp_link", "use_load_balancing")

    /** One row object, only the keys a channel needs; anything else (the `epg` blob...) is skipped unread. */
    fun readRow(input: JsonIn): Row {
        val f = HashMap<String, String?>()
        var cmds: List<Map<String, String?>> = emptyList()
        input.beginObject()
        while (input.hasNext()) {
            val k = input.nextName()
            when {
                k == "cmds" && input.peek() == JsonIn.Token.BEGIN_ARRAY -> cmds = readCmds(input)
                k in ROW_KEYS -> f[k] = input.scalar()
                else -> input.skipValue()
            }
        }
        input.endObject()
        return Row(f, cmds)
    }

    private fun readCmds(input: JsonIn): List<Map<String, String?>> {
        val out = ArrayList<Map<String, String?>>()
        input.beginArray()
        while (input.hasNext()) {
            if (input.peek() != JsonIn.Token.BEGIN_OBJECT) { input.skipValue(); continue }
            val m = HashMap<String, String?>()
            input.beginObject()
            while (input.hasNext()) {
                val k = input.nextName()
                if (k in CMD_KEYS) m[k] = input.scalar() else input.skipValue()
            }
            input.endObject()
            out += m
        }
        input.endArray()
        return out
    }

    /** A row from org.json (a page of get_ordered_list). */
    fun rowOf(o: JSONObject): Row {
        val f = HashMap<String, String?>()
        for (k in ROW_KEYS) if (o.has(k)) f[k] = str(o.opt(k))
        val cmds = ArrayList<Map<String, String?>>()
        (o.opt("cmds") as? JSONArray)?.let { arr ->
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val m = HashMap<String, String?>()
                for (k in CMD_KEYS) if (c.has(k)) m[k] = str(c.opt(k))
                cmds += m
            }
        }
        return Row(f, cmds)
    }

    // ---- Paging (get_ordered_list) ---------------------------------------------------------------------------------

    /** One page of `itv.get_ordered_list`: its rows, and the portal's total (0 when it doesn't say). */
    class Page(val rows: List<Row>, val totalItems: Int)

    /** A page, or null when the answer has no list. */
    fun page(root: JSONObject?): Page? {
        val js = root?.opt("js") as? JSONObject ?: return null
        val data = js.opt("data") as? JSONArray ?: return null
        val rows = ArrayList<Row>(data.length())
        for (i in 0 until data.length()) data.optJSONObject(i)?.let { rows += rowOf(it) }
        return Page(rows, str(js.opt("total_items"))?.trim()?.toIntOrNull() ?: 0)
    }

    /** How many pages [total] channels fill at [perPage] a page (as many as are kept at most); 0 when either isn't known. */
    fun pagesFor(total: Int, perPage: Int): Int =
        if (total <= 0 || perPage <= 0) 0 else (minOf(total, MAX_CHANNELS) + perPage - 1) / perPage

    /**
     * Collects pages into channels. [accept] says whether to ask for the next page: not after an empty or missing
     * page, one that brings no new id (a portal that ignores `p`), the portal's total, the row cap or the page cap
     * ([atLeast] pages, or as many as the portal's total fills).
     */
    class Paging(rules: ChannelRules, private val atLeast: Int = MAX_PAGES) {
        val channels = Channels(rules)
        var pages = 0
            private set

        /** The portal's own count of channels, the largest a page gave; 0 when it doesn't say. */
        var total = 0
            private set
        private var rowsSeen = 0
        private var perPage = 0
        private var lastRows = 0

        /**
         * The pages broke off: the portal counts more channels than came, and the last page with any was a full one.
         * After one that wasn't full the list was at its end, and the count is what's off (it may count channels this
         * account doesn't have).
         */
        val cutShort: Boolean get() = !channels.full && rowsSeen < total && lastRows >= perPage

        /** The page just taken was empty though the portal counts more ([cutShort]): worth asking for again. */
        var emptyEarly = false
            private set

        fun accept(page: Page?): Boolean {
            pages++
            if (page != null) total = maxOf(total, page.totalItems)
            val empty = page == null || page.rows.isEmpty()
            emptyEarly = empty && perPage > 0 && cutShort
            if (page == null || empty) return false
            rowsSeen += page.rows.size
            lastRows = page.rows.size
            perPage = maxOf(perPage, lastRows)
            val before = channels.seenCount
            for (r in page.rows) {
                channels.add(r)
                if (channels.full) return false
            }
            if (channels.seenCount == before) return false
            if (page.totalItems > 0 && channels.seenCount >= page.totalItems) return false
            return pages < maxOf(atLeast, pagesFor(total, perPage))
        }
    }

    // ---- Guide ----------------------------------------------------------------------------------------------------

    /**
     * Streams `itv.get_epg_info` (`js.data` as `{"<ch_id>": [programme…]}`) into [put], keeping programmes that
     * overlap [from, until) on channels in [refs] (portal channel id to the ref its programmes are stored under).
     * Each ref is written from one channel only: the first that names it. Returns how many were put.
     */
    fun epg(
        input: JsonIn,
        refs: Map<String, String>,
        from: Long,
        until: Long,
        tz: TimeZone = TimeZone.getDefault(),
        put: (String, Programme) -> Unit,
    ): Int {
        val owner = HashMap<String, String>()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = tz; isLenient = false }
        var count = 0
        fun channel(chId: String) {
            val ref = refs[chId]
            val mine = ref != null && owner.getOrPut(ref) { chId } == chId
            input.beginArray()
            while (input.hasNext()) {
                if (!mine || input.peek() != JsonIn.Token.BEGIN_OBJECT) { input.skipValue(); continue }
                val p = readProgramme(input, fmt) ?: continue
                if (p.second.stop > from && p.second.start < until) {
                    put(ref!!, p.second)
                    count++
                }
            }
            input.endArray()
        }
        fun loose() { // data as a flat list, each programme naming its ch_id
            input.beginArray()
            while (input.hasNext()) {
                if (input.peek() != JsonIn.Token.BEGIN_OBJECT) { input.skipValue(); continue }
                val p = readProgramme(input, fmt) ?: continue
                val chId = p.first ?: continue
                val ref = refs[chId] ?: continue
                if (owner.getOrPut(ref) { chId } != chId) continue
                if (p.second.stop > from && p.second.start < until) {
                    put(ref, p.second)
                    count++
                }
            }
            input.endArray()
        }
        fun map() {
            input.beginObject()
            while (input.hasNext()) {
                val k = input.nextName()
                if (input.peek() == JsonIn.Token.BEGIN_ARRAY) channel(k) else input.skipValue()
            }
            input.endObject()
        }
        if (input.peek() != JsonIn.Token.BEGIN_OBJECT) return 0
        input.beginObject()
        while (input.hasNext()) {
            if (input.nextName() != "js" || input.peek() != JsonIn.Token.BEGIN_OBJECT) { input.skipValue(); continue }
            input.beginObject()
            while (input.hasNext()) {
                val k = input.nextName()
                when {
                    k == "data" && input.peek() == JsonIn.Token.BEGIN_OBJECT -> map()
                    k == "data" && input.peek() == JsonIn.Token.BEGIN_ARRAY -> loose()
                    input.peek() == JsonIn.Token.BEGIN_ARRAY && k.isNotEmpty() && k.all { it.isDigit() } -> channel(k)
                    else -> input.skipValue()
                }
            }
            input.endObject()
        }
        input.endObject()
        return count
    }

    private val PROG_KEYS = setOf("ch_id", "start_timestamp", "stop_timestamp", "name", "descr", "time", "time_to")

    private fun readProgramme(input: JsonIn, fmt: SimpleDateFormat): Pair<String?, Programme>? {
        val f = HashMap<String, String?>()
        input.beginObject()
        while (input.hasNext()) {
            val k = input.nextName()
            if (k in PROG_KEYS) f[k] = input.scalar() else input.skipValue()
        }
        input.endObject()
        val start = f["start_timestamp"]?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.times(1000)
            ?: parseTime(f["time"], fmt) ?: return null
        val stop = f["stop_timestamp"]?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.times(1000)
            ?: parseTime(f["time_to"], fmt) ?: return null
        if (stop <= start) return null
        val title = f["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val descr = f["descr"]?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        return f["ch_id"]?.trim() to Programme(start, stop, title, descr, null)
    }

    private fun parseTime(s: String?, fmt: SimpleDateFormat): Long? {
        val t = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val pos = ParsePosition(0)
        val d = fmt.parse(t, pos) ?: return null
        return d.time.takeIf { pos.index == t.length && it > 0 }
    }

    // ---- Account --------------------------------------------------------------------------------------------------

    /**
     * When the account ends (epoch ms) from `account_info.get_main_info`: `end_date` or `expire_billing_date`
     * (`yyyy-MM-dd[ HH:mm:ss]` in the portal's time zone [tz]), else `phone` when it reads as a date
     * (`MMMM d, yyyy, h:mm a`); else 0.
     */
    fun expiry(root: JSONObject?, tz: TimeZone): Long {
        val js = root?.opt("js") as? JSONObject ?: return 0
        for (k in arrayOf("end_date", "expire_billing_date")) {
            val v = str(js.opt(k))?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            for (pattern in arrayOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")) {
                val t = parseWhole(v, pattern, tz)
                if (t != null) return t
            }
        }
        val phone = str(js.opt("phone"))?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
        return parseWhole(phone, "MMMM d, yyyy, h:mm a", tz) ?: 0
    }

    private fun parseWhole(s: String, pattern: String, tz: TimeZone): Long? {
        val fmt = SimpleDateFormat(pattern, Locale.US).apply { timeZone = tz; isLenient = false }
        val pos = ParsePosition(0)
        val d = runCatching { fmt.parse(s, pos) }.getOrNull() ?: return null
        if (pos.index != s.length) return null
        return d.time.takeIf { it > 0 }
    }

    private fun str(v: Any?): String? = when (v) {
        null, JSONObject.NULL -> null
        is Boolean -> if (v) "1" else "0"
        is JSONObject, is JSONArray -> null
        else -> v.toString()
    }
}
