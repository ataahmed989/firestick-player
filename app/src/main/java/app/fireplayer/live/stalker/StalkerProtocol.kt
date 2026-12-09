package app.fireplayer.live.stalker

import app.fireplayer.live.StalkerExtra
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.TimeZone

/**
 * The Stalker (MAG / Ministra) portal protocol as pure rules: addresses, requests, headers, answers, MACs, channel
 * commands and the play placeholder. No network and no Android classes here (the JVM tests run all of it).
 *
 * Nothing this object returns is meant for a log: portal addresses, MACs, tokens, commands and links are as secret
 * as an Xtream login. [redact] is the one way portal text reaches the screen.
 */
object StalkerProtocol {
    /** A MAG box's browser. Kept constant: portals can filter channel links on it plus [X_USER_AGENT]. */
    const val USER_AGENT =
        "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
    const val X_USER_AGENT = "Model: MAG250; Link: WiFi"

    /** The firmware description get_profile wants; the portal refuses a profile request without the player engine. */
    const val VER =
        "ImageDescription: 0.2.18-r14-pub-250; ImageDate: Fri Jan 15 15:20:44 EET 2016; PORTAL version: 5.6.1; " +
            "API Version: JS API version: 343; STB API version: 146; Player Engine version: 0x566"

    /** What the viewer typed for a portal, plus the values a session is built from (its fingerprint, too). */
    data class Config(
        val portalUrl: String,
        /** Canonical upper case `AA:BB:CC:DD:EE:FF`. */
        val mac: String,
        val password: String = "",
        val extra: StalkerExtra = StalkerExtra(),
        val timezone: String = defaultTimezone(),
    ) {
        // Never print the values (a data class would).
        override fun toString() = "Config"
    }

    /** The device's time zone id for the cookie (the portal fails on an invalid zone): UTC when there is none. */
    fun defaultTimezone(): String = TimeZone.getDefault()?.id?.takeIf { it.isNotBlank() } ?: "UTC"

    // ---- MAC ------------------------------------------------------------------------------------------------------

    /** A MAC in any usual form (colons, dashes, none; any case) as `AA:BB:CC:DD:EE:FF`, or null. */
    fun normalizeMac(text: String?): String? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val hex = when {
            Regex("^[0-9A-Fa-f]{12}$").matches(raw) -> raw
            Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$").matches(raw) -> raw.filter { it != ':' && it != '-' }
            else -> return null
        }
        return hex.uppercase(Locale.ROOT).chunked(2).joinToString(":")
    }

    /** A MAC for the screen: the maker's part and the last pair, the rest hidden (`00:1A:79:**:**:EF`). */
    fun maskMac(mac: String?): String {
        val m = normalizeMac(mac) ?: return ""
        val p = m.split(':')
        return "${p[0]}:${p[1]}:${p[2]}:**:**:${p[5]}"
    }

    // ---- Addresses ------------------------------------------------------------------------------------------------

    /** `scheme://authority` and the path of a typed portal address (no query, fragment, trailing `/` or index.html). */
    internal fun split(portalUrl: String): Pair<String, String>? {
        var t = portalUrl.trim()
        if (t.isEmpty()) return null
        if ("://" !in t) t = "http://$t"
        t = t.substringBefore('#').substringBefore('?')
        val scheme = t.substringBefore("://").lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        val rest = t.substringAfter("://")
        val authority = rest.substringBefore('/')
        if (authority.isEmpty()) return null
        var path = if ('/' in rest) "/" + rest.substringAfter('/') else ""
        while (true) {
            val before = path
            path = path.trimEnd('/')
            if (path.endsWith("/index.html", ignoreCase = true)) path = path.dropLast("/index.html".length)
            if (path == before) break
        }
        return "$scheme://$authority" to path
    }

    /**
     * Where a portal's API may be, most likely first: the address itself when it names a `.php`; beside a `/c`
     * folder; `/server/load.php` under the address and under the host; `/stalker_portal/server/load.php`; and
     * `/portal.php` (reseller panels). Each is tried with the real sign-in, the first that answers wins.
     */
    fun endpointCandidates(portalUrl: String): List<String> {
        val (root, path) = split(portalUrl) ?: return emptyList()
        val out = LinkedHashSet<String>()
        if (path.endsWith(".php", ignoreCase = true)) out += root + path
        val dir = when {
            path.endsWith(".php", ignoreCase = true) -> path.substringBeforeLast('/')
            path.equals("/c", true) || path.endsWith("/c", true) -> path.dropLast(2)
            else -> path
        }
        if (dir.isNotEmpty()) out += "$root$dir/server/load.php"
        out += "$root/server/load.php"
        if (!dir.contains("stalker_portal", ignoreCase = true)) out += "$root/stalker_portal/server/load.php"
        out += "$root/portal.php"
        return out.toList()
    }

    /** The portal's base (logos, relative links, the referer) from its API [endpoint]. */
    fun baseOf(endpoint: String): String = when {
        endpoint.endsWith("/server/load.php", ignoreCase = true) -> endpoint.dropLast("/server/load.php".length)
        endpoint.endsWith(".php", ignoreCase = true) -> endpoint.substringBeforeLast('/')
        else -> endpoint.trimEnd('/')
    }

    fun refererOf(base: String): String = "$base/c/"

    /** `scheme://authority` of an address, or null. */
    fun rootOf(url: String): String? = split(url)?.first

    /**
     * What a portal guide is stored under (`epg_status.url`): `scheme://host[:port]/path` of the portal address, with
     * no login, query or fragment. Never logged.
     */
    fun epgMarker(portalUrl: String): String {
        val (root, path) = split(portalUrl) ?: return ""
        val scheme = root.substringBefore("://")
        val host = root.substringAfter("://").substringAfterLast('@')
        return "$scheme://$host$path"
    }

    // ---- Requests -------------------------------------------------------------------------------------------------

    fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    /** `<endpoint>?type=..&action=..&<params>&JsHttpRequest=1-xml`, every value encoded. */
    fun query(endpoint: String, type: String, action: String, params: List<Pair<String, String>> = emptyList()): String {
        val sb = StringBuilder(endpoint).append("?type=").append(enc(type)).append("&action=").append(enc(action))
        for ((k, v) in params) sb.append('&').append(enc(k)).append('=').append(enc(v))
        return sb.append("&JsHttpRequest=1-xml").toString()
    }

    /** The headers of every portal call; [token] null for the handshake (no Bearer). */
    fun headers(cfg: Config, base: String, token: String?): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        h["User-Agent"] = USER_AGENT
        h["X-User-Agent"] = X_USER_AGENT
        h["Referer"] = refererOf(base)
        h["Accept"] = "*/*"
        h["Cookie"] = "mac=${enc(cfg.mac)}; stb_lang=en; timezone=${enc(cfg.timezone)}"
        if (!token.isNullOrEmpty()) h["Authorization"] = "Bearer $token"
        if (cfg.extra.serial.isNotBlank()) h["SN"] = cfg.extra.serial.trim()
        return h
    }

    /** get_profile's parameters (the portal stores the Bearer token it came with as the account's current one). */
    fun profileParams(cfg: Config, notValid: String, timestampS: Long, secondStep: Boolean): List<Pair<String, String>> = listOf(
        "hd" to "1",
        "ver" to VER,
        "num_banks" to "2",
        "sn" to cfg.extra.serial.trim(),
        "stb_type" to "MAG250",
        "client_type" to "STB",
        "image_version" to "218",
        "video_out" to "hdmi",
        "device_id" to cfg.extra.deviceId.trim(),
        "device_id2" to cfg.extra.deviceId2.trim(),
        "signature" to cfg.extra.signature.trim(),
        "auth_second_step" to if (secondStep) "1" else "0",
        "hw_version" to "1.7-BD-00",
        "not_valid_token" to notValid,
        "timestamp" to timestampS.toString(),
    )

    fun authParams(cfg: Config): List<Pair<String, String>> = listOf(
        "login" to cfg.extra.login.trim(),
        "password" to cfg.password,
        "device_id" to cfg.extra.deviceId.trim(),
        "device_id2" to cfg.extra.deviceId2.trim(),
    )

    fun createLinkParams(cmd: String): List<Pair<String, String>> = listOf(
        "cmd" to cmd, "series" to "", "forced_storage" to "undefined", "disable_ad" to "0", "download" to "0",
    )

    fun watchdogParams(init: Boolean): List<Pair<String, String>> = listOf(
        "init" to if (init) "1" else "0", "cur_play_type" to "1", "event_active_id" to "0",
    )

    // ---- Answers --------------------------------------------------------------------------------------------------

    enum class Kind { OK, AUTH_EXPIRED, BLOCKED, CONFIG, PORTAL_ERROR, UNSUPPORTED }

    /**
     * A classified answer. [error] is a short machine word (`limit`, `not_json`, `empty`...), never portal prose;
     * [root] is the parsed JSON when the answer was JSON.
     */
    class Answer(val kind: Kind, val error: String? = null, val root: JSONObject? = null) {
        /** `js`, whatever it is (object, array, string, boolean), or null. */
        val js: Any? get() = root?.opt("js")?.takeIf { it != JSONObject.NULL }
        val jsObject: JSONObject? get() = js as? JSONObject
        override fun toString() = "Answer($kind${error?.let { ", $it" } ?: ""})"
    }

    private const val BOM = '﻿'

    /** The portal's plain-text answers, decided on at most this many bytes. */
    const val PEEK = 64

    /** What an API answer means (§3.5): [code] is the HTTP status, [body] the whole (small) answer. */
    fun classify(code: Int, body: String): Answer {
        if (code == 401 || code == 403) return Answer(Kind.AUTH_EXPIRED)
        val t = body.trimStart(BOM).trim()
        if (t.isEmpty()) return Answer(Kind.PORTAL_ERROR, "empty")
        textKind(t)?.let { return Answer(it) }
        if (!t.startsWith("{")) return Answer(Kind.PORTAL_ERROR, "not_json")
        val root = try { JSONObject(t) } catch (e: Exception) { return Answer(Kind.PORTAL_ERROR, "not_json") }
        val js = root.opt("js")
        if (js is JSONObject) {
            val err = js.opt("error")
            if (err is String && err.isNotBlank()) return Answer(Kind.PORTAL_ERROR, errorCode(err), root)
        }
        if (js == false) return Answer(Kind.UNSUPPORTED, null, root)
        return Answer(Kind.OK, null, root)
    }

    /**
     * The start of a streamed answer: null when it looks like JSON (the parser reads it), else its class (a plain
     * text answer, or `not_json`).
     */
    fun classifyStart(code: Int, start: String): Answer? {
        if (code == 401 || code == 403) return Answer(Kind.AUTH_EXPIRED)
        val t = start.trimStart(BOM).trim()
        if (t.startsWith("{") || t.startsWith("[")) return null
        if (t.isEmpty()) return Answer(Kind.PORTAL_ERROR, "empty")
        textKind(t)?.let { return Answer(it) }
        return Answer(Kind.PORTAL_ERROR, "not_json")
    }

    private fun textKind(t: String): Kind? {
        if (t.length > PEEK) return null
        return when {
            t.equals("Authorization failed.", true) || t.equals("Authorization failed", true) -> Kind.AUTH_EXPIRED
            t.equals("Access denied.", true) || t.equals("Access denied", true) -> Kind.BLOCKED
            t.equals("Unauthorized request.", true) || t.equals("Unauthorized request", true) -> Kind.CONFIG
            t.startsWith("Identification failed", true) -> Kind.CONFIG
            else -> null
        }
    }

    /** A portal error as a short machine word ("limit", "nothing_to_play"); anything else is "other". */
    fun errorCode(raw: String): String {
        val t = raw.trim().lowercase(Locale.ROOT)
        return if (Regex("^[a-z0-9_]{1,40}$").matches(t)) t else "other"
    }

    private val TAG_RE = Regex("<[^>]*>")
    private val ENTITY_RE = Regex("&(#\\d+|#x[0-9a-fA-F]+|[a-zA-Z]+);")
    private val URL_RE = Regex("[a-zA-Z][a-zA-Z0-9+.-]*://\\S*")
    private val MAC_ANY_RE = Regex("([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}")
    private val IP_RE = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?\\b")
    private val HOST_RE = Regex("\\b([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(:\\d+)?(/\\S*)?")
    private val SECRETISH_RE = Regex("[A-Za-z0-9+/=_-]{20,}")
    private val SPACE_RE = Regex("\\s+")

    /**
     * Portal text made safe for the playlist's status line (database and screen only, never a log): no HTML, and
     * anything shaped like a MAC, a URL, a host or a key replaced by "…"; whitespace collapsed; 160 characters at most.
     */
    fun redact(text: String?): String {
        if (text.isNullOrBlank()) return ""
        var t = TAG_RE.replace(text, " ")
        t = ENTITY_RE.replace(t, " ")
        t = URL_RE.replace(t, "…")
        t = MAC_ANY_RE.replace(t, "…")
        t = IP_RE.replace(t, "…")
        t = HOST_RE.replace(t, "…")
        t = SECRETISH_RE.replace(t, "…")
        t = SPACE_RE.replace(t, " ").trim()
        return if (t.length > 160) t.take(159).trimEnd() + "…" else t
    }

    // ---- Channel commands and links -------------------------------------------------------------------------------

    private val SOLUTION_RE = Regex("^(ffmpeg|ffrt|ffrt2|ffrt3|ffrt4|auto|rtp)\\s+", RegexOption.IGNORE_CASE)

    /** A channel command without its player "solution" word (`ffmpeg http://…` → `http://…`). */
    fun stripSolution(cmd: String): String = SOLUTION_RE.replace(cmd.trim(), "").trim()

    private fun isHttp(u: String) = u.startsWith("http://", true) || u.startsWith("https://", true)

    private fun hostOf(u: String): String =
        u.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':')
            .lowercase(Locale.ROOT)

    private fun pathOf(u: String): String = u.substringAfter("://").substringBefore('?').substringBefore('#')
        .let { if ('/' in it) "/" + it.substringAfter('/') else "" }

    /**
     * Whether a channel is played through a fresh link from the portal (create_link) rather than its command as it
     * is. [useHttpTmpLink] and [useLoadBalancing] are the row's flag values, null when the row lacks the key. The
     * profile's force_ch_link_check is applied at play time, not here.
     */
    fun needsLink(useHttpTmpLink: String?, useLoadBalancing: String?, cmd: String): Boolean {
        if (truthy(useHttpTmpLink) || truthy(useLoadBalancing)) return true
        if (useHttpTmpLink == null && useLoadBalancing == null) return true
        val u = stripSolution(cmd)
        if (!isHttp(u)) return true
        if (hostOf(u) == "localhost") return true
        if (CH_PATH.containsMatchIn(pathOf(u))) return true
        return false
    }

    // Made once: needsLink runs for every channel of a portal.
    private val CH_PATH = Regex("^/ch/\\d+")

    /** "1", "true" or a non-zero number. */
    fun truthy(v: String?): Boolean {
        val t = v?.trim()?.lowercase(Locale.ROOT) ?: return false
        return t == "true" || (t.toLongOrNull()?.let { it != 0L } ?: false)
    }

    /** The stream format a link shows: "m3u8" or "ts", or null when it doesn't say (`/ch/123`). */
    fun formatHint(link: String): String? {
        val u = stripSolution(link)
        val path = pathOf(u).lowercase(Locale.ROOT)
        val query = u.substringAfter('?', "").substringBefore('#').lowercase(Locale.ROOT)
        val ext = query.split('&').firstOrNull { it.startsWith("extension=") }?.substringAfter('=')
        return when {
            path.endsWith(".m3u8") || ext == "m3u8" -> "m3u8"
            path.endsWith(".ts") || ext == "ts" || ext == "mpegts" -> "ts"
            else -> null
        }
    }

    /** What create_link gave: a link to play, or the portal's reason ([error], a machine word). */
    class LinkResult(val url: String?, val error: String?) {
        override fun toString() = if (url != null) "LinkResult(ok)" else "LinkResult($error)"
    }

    /**
     * The play link in a create_link [answer]: `js.error` first; else `js.cmd` (or `js` itself as a string), its
     * solution word stripped; an absolute http(s) link as it is, `/path` against the portal's [base], `?q` on the
     * channel's own [originalCmd]. Nothing to play is `nothing_to_play`.
     */
    fun linkOf(answer: JSONObject?, originalCmd: String, base: String): LinkResult {
        val js = answer?.opt("js")
        val raw: String? = when (js) {
            is JSONObject -> {
                val err = js.opt("error")
                if (err is String && err.isNotBlank()) return LinkResult(null, errorCode(err))
                js.opt("cmd")?.takeIf { it != JSONObject.NULL }?.toString()
            }
            is String -> js
            else -> null
        }
        val t = raw?.let { stripSolution(it) }.orEmpty()
        if (t.isEmpty()) return LinkResult(null, "nothing_to_play")
        val url = when {
            isHttp(t) -> t
            t.startsWith("//") -> (rootOf(base)?.substringBefore("://") ?: "http") + ":" + t
            t.startsWith("/") -> (rootOf(base) ?: return LinkResult(null, "nothing_to_play")) + t
            t.startsWith("?") -> {
                val own = stripSolution(originalCmd)
                if (!isHttp(own)) return LinkResult(null, "nothing_to_play")
                own.substringBefore('?').substringBefore('#') + t
            }
            else -> return LinkResult(null, "nothing_to_play")
        }
        return LinkResult(url, null)
    }

    // ---- The play placeholder -------------------------------------------------------------------------------------

    const val SCHEME = "stalker"

    /**
     * What a Stalker channel stores as its URL: `stalker://<playlistId>/<channelId>.<ts|m3u8>?l=<0|1>&c=<cmd>`. Stable
     * from one open to the next; the link is minted from it at every open. As secret as an Xtream stream URL.
     */
    data class Placeholder(
        val playlistId: String,
        val channelId: String,
        /** "ts" or "m3u8". */
        val ext: String,
        val needsLink: Boolean,
        val cmd: String,
    ) {
        fun encode(): String =
            "$SCHEME://$playlistId/${enc(channelId)}.$ext?l=${if (needsLink) 1 else 0}&c=${enc(cmd)}"

        override fun toString() = "Placeholder"

        companion object {
            fun isPlaceholder(url: String?): Boolean = url != null && url.startsWith("$SCHEME://", ignoreCase = true)

            fun parse(url: String?): Placeholder? {
                if (url == null || !isPlaceholder(url)) return null
                val rest = url.substring(SCHEME.length + 3)
                val slash = rest.indexOf('/')
                if (slash <= 0) return null
                val playlistId = rest.substring(0, slash)
                val pathAndQuery = rest.substring(slash + 1)
                val path = pathAndQuery.substringBefore('?')
                val query = pathAndQuery.substringAfter('?', "")
                val dot = path.lastIndexOf('.')
                if (dot <= 0) return null
                val ext = path.substring(dot + 1).lowercase(Locale.ROOT)
                if (ext != "ts" && ext != "m3u8") return null
                val channelId = dec(path.substring(0, dot)) ?: return null
                var l: String? = null
                var c: String? = null
                for (part in query.split('&')) {
                    val k = part.substringBefore('=')
                    val v = part.substringAfter('=', "")
                    when (k) {
                        "l" -> l = v
                        "c" -> c = dec(v)
                    }
                }
                if (c == null || (l != "0" && l != "1")) return null
                return Placeholder(playlistId, channelId, ext, l == "1", c)
            }

            private fun dec(s: String): String? = try { URLDecoder.decode(s, "UTF-8") } catch (e: Exception) { null }
        }
    }
}
