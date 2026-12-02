package app.fireplayer.live.stalker

import java.io.IOException
import java.io.InterruptedIOException
import java.util.Locale

/**
 * How a portal channel's stream is opened (the pure policy behind `PortalLinkDataSource`): a fresh link at every open
 * of a channel's placeholder, and the live HLS reload table.
 *
 * Media3 reloads a live HLS playlist from the address it was last served from, never from the placeholder: so the
 * resolved address of a portal HLS open is remembered ([put]) and its reloads are recognised by it ([route]). A
 * reload whose link the portal no longer honours gets one fresh link; a portal whose links die within
 * [SHORT_LIVED_MS] gets a fresh link at every reload from then on. Segment and variant requests under a portal
 * stream's directory (scheme, host, port and the path up to the playlist's last `/`) carry the MAG agent too: never
 * every request to the host, so an M3U or Xtream line served from the same panel goes on as it always did. Both tables
 * are small ([MAX]) and forget what is unused for [IDLE_MS].
 *
 * Addresses are plain strings here (the JVM tests build no Media3 or Android object). Nothing here logs, and nothing
 * here puts an address in an exception: what this throws comes from [Portal] or [Opener].
 */
class PortalLinks(private val now: () -> Long) {
    /** What the policy needs from the portals (their registry in the app, a fake in the tests). */
    interface Portal {
        /** A fresh play link for [cmd] by [deadline] (the clock's scale). Throws [StalkerFailure] or [PortalCancelled]. */
        fun link(playlistId: String, cmd: String, deadline: Long): String

        /**
         * The portal's profile asks for a fresh link for every channel, direct ones too. Known once signed in: the
         * first direct open in a process signs in by [deadline] to learn it. False when it can't be known (the portal
         * is down: the direct channel still plays). Throws only [PortalCancelled].
         */
        fun forceLinkCheck(playlistId: String, deadline: Long): Boolean

        /** Keep-alive bookkeeping: a stream of [playlistId] opens; always balanced by [noteClose]. */
        fun noteOpen(playlistId: String)

        fun noteClose(playlistId: String)
    }

    /** Opens a stream with the MAG agent (the data source's delegate; a fake in the tests). */
    interface Opener {
        /** Opens [uri]; returns the address actually opened, after redirects. */
        fun open(uri: String): String

        /** The HTTP status a failed open answered (0: not an HTTP answer). */
        fun codeOf(e: IOException): Int
    }

    /** One live portal HLS playlist: the channel it came from and the link its reloads are served from now. */
    class HlsLink(
        val playlistId: String,
        val cmd: String,
        @Volatile var current: String,
        @Volatile var mintedAt: Long,
        @Volatile var mintEachTime: Boolean = false,
    ) {
        override fun toString() = "HlsLink"
    }

    /** Where a request that isn't a placeholder goes. */
    sealed class Route {
        /** Not the portal's: the ordinary data source, untouched (every M3U and Xtream request). */
        object Plain : Route()
        /** A segment or variant playlist under a portal stream's directory (of [playlistId]): the MAG agent, no link. */
        class Host(val playlistId: String) : Route()
        /** A live reload of a portal HLS playlist. */
        class Reload(val link: HlsLink) : Route()
    }

    /** What a portal outcome means to the player: a refusal with a stand-in HTTP code, or a network failure. */
    sealed class Failure {
        /** The player's refusal rules (LiveRefusal) apply: [code] is 401, 403 or 404. */
        class Refusal(val code: Int) : Failure()
        /** "Can't reach the channel's server"; [kind] is a class name or a machine word, [timeout] the deadline. */
        class Network(val kind: String, val timeout: Boolean) : Failure()
    }

    /** A successful open: the address opened and the playlist whose keep-alive note it holds (null: none). */
    class Opened(val uri: String, val noted: String?) {
        override fun toString() = "Opened"
    }

    private class Stamped<T>(val value: T, var usedAt: Long)

    private val hls = LinkedHashMap<String, Stamped<HlsLink>>(16, 0.75f, true)
    /** A portal stream's directory ([dirOf]) → the playlist it plays for. */
    private val dirs = LinkedHashMap<String, Stamped<String>>(16, 0.75f, true)

    /** Both tables empty: the M3U/Xtream fast path is one volatile read. */
    @Volatile private var empty = true

    /** Where a non-placeholder request for [uri] goes. */
    fun route(uri: String): Route {
        if (empty) return Route.Plain
        val t = now()
        synchronized(this) {
            prune(t)
            hls[uri]?.let { e ->
                dirOf(e.value.current)?.let { d -> dirs[d]?.usedAt = t }
                e.usedAt = t
                return Route.Reload(e.value)
            }
            if (dirs.isEmpty()) return Route.Plain
            val u = normalized(uri) ?: return Route.Plain
            // At most MAX directories; each ends in '/', so a longer path or another port never matches by accident.
            for (e in dirs.entries) {
                if (u.startsWith(e.key)) {
                    e.value.usedAt = t
                    return Route.Host(e.value.value)
                }
            }
        }
        return Route.Plain
    }

    /** Remembers the portal HLS playlist served from [key] (the address Media3 reloads); its directory joins too. */
    fun put(key: String, link: HlsLink) {
        val t = now()
        synchronized(this) {
            prune(t)
            hls[key] = Stamped(link, t)
            while (hls.size > MAX) hls.remove(hls.keys.first())
            addDirLocked(key, link.playlistId, t)
            addDirLocked(link.current, link.playlistId, t)
            empty = false
        }
    }

    /** Segment and variant requests under [uri]'s directory carry the MAG agent from now on (for [playlistId]). */
    fun addDir(uri: String, playlistId: String) {
        val t = now()
        synchronized(this) {
            prune(t)
            addDirLocked(uri, playlistId, t)
            empty = hls.isEmpty() && dirs.isEmpty()
        }
    }

    private fun addDirLocked(uri: String, playlistId: String, t: Long) {
        val d = dirOf(uri) ?: return
        dirs[d] = Stamped(playlistId, t)
        while (dirs.size > MAX) dirs.remove(dirs.keys.first())
    }

    private fun prune(t: Long) {
        // At most MAX each: a full scan is cheap.
        hls.values.removeAll { t - it.usedAt >= IDLE_MS }
        dirs.values.removeAll { t - it.usedAt >= IDLE_MS }
        empty = hls.isEmpty() && dirs.isEmpty()
    }

    /** How many reload entries and directories are held (tests). */
    internal fun sizes(): Pair<Int, Int> = synchronized(this) { prune(now()); hls.size to dirs.size }

    /** The entry for [key], if held (tests). */
    internal fun entry(key: String): HlsLink? = synchronized(this) { prune(now()); hls[key]?.value }

    // ---- Opens ----------------------------------------------------------------------------------------------------

    /**
     * Opens a channel's [placeholder]: a fresh link from the portal (every open: these are only starts and
     * reconnects), or for a direct channel its command as it is. A direct command the stream refuses as expired or
     * forbidden (401, 403, 404, 410) gets one fresh link from the portal (its profile may add a key to every link);
     * when the portal can't give one, the stream's own refusal stands. A failed or cancelled open clears its own
     * keep-alive note before it throws.
     */
    fun openPlaceholder(placeholder: StalkerProtocol.Placeholder, portal: Portal, opener: Opener): Opened {
        val id = placeholder.playlistId
        portal.noteOpen(id)
        try {
            val deadline = now() + DEADLINE_MS
            var mint = placeholder.needsLink || portal.forceLinkCheck(id, deadline)
            val target = if (mint) portal.link(id, placeholder.cmd, deadline)
            else StalkerProtocol.stripSolution(placeholder.cmd)
            checkCancel()
            val opened = try {
                opener.open(target)
            } catch (e: IOException) {
                if (mint || e is InterruptedIOException || opener.codeOf(e) !in EXPIRED_CODES) throw e
                val minted = try {
                    portal.link(id, placeholder.cmd, now() + DEADLINE_MS)
                } catch (f: StalkerFailure) {
                    throw e
                }
                checkCancel()
                mint = true
                opener.open(minted)
            }
            if (placeholder.ext == "m3u8") {
                if (mint) put(opened, HlsLink(id, placeholder.cmd, opened, now())) else addDir(opened, id)
            }
            return Opened(opened, id)
        } catch (t: Throwable) {
            portal.noteClose(id)
            throw t
        }
    }

    /**
     * A live reload of a portal HLS playlist: its current link, or a fresh one when the portal no longer honours it
     * (once), or up front for a portal whose links are short-lived. A failure of a just-made link is final.
     */
    fun openReload(link: HlsLink, portal: Portal, opener: Opener): Opened {
        val id = link.playlistId
        portal.noteOpen(id)
        try {
            if (link.mintEachTime) return Opened(fresh(link, portal, opener), id)
            try {
                return Opened(opener.open(link.current), id)
            } catch (e: IOException) {
                if (e is InterruptedIOException) throw e
                if (opener.codeOf(e) !in EXPIRED_CODES) throw e
                if (now() - link.mintedAt < SHORT_LIVED_MS) link.mintEachTime = true
            }
            return Opened(fresh(link, portal, opener), id)
        } catch (t: Throwable) {
            portal.noteClose(id)
            throw t
        }
    }

    private fun fresh(link: HlsLink, portal: Portal, opener: Opener): String {
        val minted = portal.link(link.playlistId, link.cmd, now() + DEADLINE_MS)
        checkCancel()
        val opened = opener.open(minted)
        link.current = opened
        link.mintedAt = now()
        addDir(opened, link.playlistId)
        return opened
    }

    /**
     * Opens a segment or variant playlist under a portal stream's directory; no link. A playlist reload (a variant of
     * a multivariant link, or a direct HLS channel) holds a keep-alive note, as [openReload] does; a segment doesn't.
     */
    fun openHost(uri: String, playlistId: String, portal: Portal, opener: Opener): Opened {
        if (!isPlaylist(uri)) return Opened(opener.open(uri), null)
        portal.noteOpen(playlistId)
        try {
            return Opened(opener.open(uri), playlistId)
        } catch (t: Throwable) {
            portal.noteClose(playlistId)
            throw t
        }
    }

    private fun checkCancel() {
        if (Thread.currentThread().isInterrupted) throw PortalCancelled()
    }

    companion object {
        /** Reload entries and hosts held at most. */
        const val MAX = 16
        /** An entry or host unused this long is forgotten. */
        const val IDLE_MS = 30 * 60_000L
        /** A link refused younger than this means the portal's links are short-lived. */
        const val SHORT_LIVED_MS = 30_000L
        /** The time a link is asked for in. */
        const val DEADLINE_MS = StalkerSession.PLAY_DEADLINE_MS
        /** Reload answers that mean the link's key no longer works. */
        val EXPIRED_CODES = setOf(401, 403, 404, 410)

        /**
         * The directory a portal stream's address serves from: `scheme://authority` (lower case, port kept) and the
         * path up to its last `/`, with no query or fragment. Null when [uri] isn't an absolute address.
         */
        fun dirOf(uri: String): String? {
            val u = normalized(uri) ?: return null
            val authEnd = u.indexOf('/', u.indexOf("://") + 3).let { if (it < 0) u.length else it }
            var pathEnd = u.length
            for (k in authEnd until u.length) if (u[k] == '?' || u[k] == '#') { pathEnd = k; break }
            val path = u.substring(authEnd, pathEnd)
            val slash = path.lastIndexOf('/')
            return u.substring(0, authEnd) + (if (slash < 0) "/" else path.substring(0, slash + 1))
        }

        /** [uri] with its scheme and authority in lower case (the rest as it is); null when it isn't absolute. */
        private fun normalized(uri: String): String? {
            val i = uri.indexOf("://")
            if (i <= 0) return null
            var end = uri.length
            for (k in i + 3 until uri.length) if (uri[k] == '/' || uri[k] == '?' || uri[k] == '#') { end = k; break }
            if (end == i + 3) return null
            val head = uri.substring(0, end).lowercase(Locale.ROOT)
            val rest = uri.substring(end)
            // "scheme://host?x" has no path: its directory is "/".
            return if (rest.startsWith("/")) head + rest else "$head/$rest"
        }

        /** Whether [uri]'s path names an HLS playlist (a reload), not a segment. */
        fun isPlaylist(uri: String): Boolean {
            val path = uri.substringBefore('#').substringBefore('?')
            return path.endsWith(".m3u8", ignoreCase = true) || path.endsWith(".m3u", ignoreCase = true)
        }

        /** Lower-case host of an http(s) address, without user info or port ("" when there is none). */
        fun hostOf(uri: String): String {
            val i = uri.indexOf("://")
            if (i <= 0) return ""
            val rest = uri.substring(i + 3)
            var end = rest.length
            for ((k, c) in rest.withIndex()) if (c == '/' || c == '?' || c == '#') { end = k; break }
            val auth = rest.substring(0, end).substringAfterLast('@')
            val host = if (auth.startsWith("[")) auth.substringBefore(']') + "]" else auth.substringBefore(':')
            return host.lowercase(Locale.ROOT)
        }

        /** Portal reasons shown as "the provider answered 403". */
        private val FORBIDDEN = setOf("limit", "access_denied", "blocked", "forbidden")

        /** What a portal [outcome] means to the player (§5.3). */
        fun outcomeOf(outcome: Outcome): Failure = when (outcome) {
            is Outcome.Refused -> Failure.Refusal(if (outcome.code in FORBIDDEN) 403 else 404)
            is Outcome.Blocked -> Failure.Refusal(403)
            Outcome.AuthRejected, Outcome.LoginNeeded, Outcome.LoginRejected -> Failure.Refusal(401)
            Outcome.NoEndpoint -> Failure.Refusal(404)
            Outcome.Deadline -> Failure.Network("deadline", timeout = true)
            is Outcome.Unreachable -> Failure.Network(outcome.kind, timeout = false)
            is Outcome.PortalError -> Failure.Network(outcome.code, timeout = false)
        }

    }
}

/**
 * The portal keep-alive (§5.5): while a stream of a portal plays, `watchdog.get_events` every
 * [intervalMs] (the profile's watchdog). Opens and closes are counted per playlist; a due ping with nothing open and
 * the last close more than [GRACE_MS] ago stops without a request (an HLS channel is kept alive by its reloads, which
 * open and close every few seconds). Nothing is scheduled while no portal stream has opened. Pure: the clock, the
 * scheduler and the ping are given.
 */
class PortalKeepAlive(
    private val now: () -> Long,
    /** Runs [task] after [delayMs], once. */
    private val schedule: (delayMs: Long, task: () -> Unit) -> Unit,
    private val intervalMs: (playlistId: String) -> Long,
    /** Sends the keep-alive; true when the portal took it. Exceptions are the caller's to log; they never stop it. */
    private val ping: (playlistId: String, first: Boolean) -> Boolean,
) {
    private class State {
        var open = 0
        var lastClose = 0L
        var scheduled = false
        var first = true
    }

    private val states = HashMap<String, State>()

    fun noteOpen(playlistId: String) {
        val delay: Long
        synchronized(this) {
            val s = states.getOrPut(playlistId) { State() }
            s.open++
            if (s.scheduled) return
            s.scheduled = true
            delay = intervalMs(playlistId)
        }
        schedule(delay) { due(playlistId) }
    }

    fun noteClose(playlistId: String) {
        synchronized(this) {
            val s = states[playlistId] ?: return
            if (s.open > 0) s.open--
            s.lastClose = now()
        }
    }

    /** The next keep-alive of [playlistId] is a first one again (its session was made afresh). */
    fun reset(playlistId: String) {
        synchronized(this) { states[playlistId]?.first = true }
    }

    /** Streams of [playlistId] open now (tests). */
    fun openCount(playlistId: String): Int = synchronized(this) { states[playlistId]?.open ?: 0 }

    /** Whether a keep-alive of [playlistId] is pending (tests). */
    fun pending(playlistId: String): Boolean = synchronized(this) { states[playlistId]?.scheduled == true }

    private fun due(playlistId: String) {
        val first: Boolean
        synchronized(this) {
            val s = states[playlistId] ?: return
            if (s.open == 0 && now() - s.lastClose > GRACE_MS) {
                s.scheduled = false
                return
            }
            first = s.first
        }
        val took = try { ping(playlistId, first) } catch (e: Exception) { false }
        val delay: Long
        synchronized(this) {
            val s = states[playlistId] ?: return
            if (took) s.first = false
            delay = intervalMs(playlistId)
        }
        schedule(delay) { due(playlistId) }
    }

    companion object {
        /** After the last close, the keep-alive goes on this long (HLS reloads close between target durations). */
        const val GRACE_MS = 15_000L
    }
}
