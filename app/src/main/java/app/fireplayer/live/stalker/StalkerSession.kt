package app.fireplayer.live.stalker

import android.os.SystemClock
import android.util.Log
import app.fireplayer.live.ChannelGroup
import app.fireplayer.live.CountingInputStream
import app.fireplayer.live.Http
import app.fireplayer.live.SyncPlan
import app.fireplayer.live.stalker.StalkerProtocol.Answer
import app.fireplayer.live.stalker.StalkerProtocol.Config
import app.fireplayer.live.stalker.StalkerProtocol.Kind
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.io.Reader
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** A GET to a portal; the seam the tests fake. */
interface PortalHttp {
    /** An open answer (200 OK); [close] ends the connection. */
    class Opened(val input: InputStream, private val onClose: () -> Unit) : Closeable {
        override fun close() {
            try { input.close() } catch (_: IOException) { } finally { onClose() }
        }
    }

    /** Opens [url] with [headers]; throws [SyncPlan.HttpStatus] for an answer other than 200 OK. */
    fun open(url: String, headers: Map<String, String>, connectMs: Int, readMs: Int): Opened
}

/** The app's [PortalHttp]: [Http.open] (gzip either way, redirects with the credentials kept to the portal's host). */
class HttpPortal : PortalHttp {
    override fun open(url: String, headers: Map<String, String>, connectMs: Int, readMs: Int): PortalHttp.Opened {
        val (conn, input) = Http.open(url, headers, connectMs, readMs)
        return PortalHttp.Opened(input) { conn.disconnect() }
    }
}

/** What went wrong with a portal, in words the sync and the player each turn into their own. */
sealed class Outcome(val name: String) {
    /** No address tried answered as a portal. */
    object NoEndpoint : Outcome("no_endpoint")
    /** The portal asks for a login and none is saved. */
    object LoginNeeded : Outcome("login_needed")
    object LoginRejected : Outcome("login_rejected")
    /** Signed out again right after signing in, or too many sign-ins lately: the MAC is likely in use elsewhere. */
    object AuthRejected : Outcome("auth_rejected")
    /** The caller's time ran out (playback). */
    object Deadline : Outcome("deadline")
    /** The portal refused this device; [message] is the portal's own reason, redacted (may be empty). */
    class Blocked(val message: String) : Outcome("blocked")
    /** create_link gave no link; [code] is the portal's reason (`limit`, `nothing_to_play`...). */
    class Refused(val code: String) : Outcome("refused")
    /** Any other portal answer that isn't usable; [code] a machine word (`not_json`, `config`...). */
    class PortalError(val code: String) : Outcome("portal_error")
    /** Playback calls only: the portal couldn't be reached; [kind] is the exception's class name. */
    class Unreachable(val kind: String) : Outcome("unreachable")
}

/** A portal outcome as an exception. Its message is the outcome's fixed name: never a host, MAC, token or link. */
class StalkerFailure(val outcome: Outcome) : IOException("portal: " + outcome.name)

/** A call cancelled by an interrupt (Media3 cancelling a load); the thread's interrupt flag stays set. */
class PortalCancelled : InterruptedIOException("cancelled")

/**
 * One portal account (one playlist): the found API address, the sign-in and its token, shared by everything that
 * talks to the portal (the update, the settings, the player, every Multiview picture). A sign-in replaces the
 * account's token on the server, so two sign-ins would sign each other out: there is one session per playlist
 * ([StalkerPortals]), and its first sign-in and every renewal are single-flight.
 *
 * Calls block: never on the main thread. A call made for the update ([Budget.sync]) retries a reset connection, a
 * server error or an empty answer twice, and lets network exceptions through as they are (the update describes them
 * in plain words). A playback call ([Budget.play]) has a deadline, never retries, and throws only
 * [StalkerFailure] or [PortalCancelled]. No exception made here carries portal text, an address or a secret.
 */
class StalkerSession(
    val playlistId: String,
    val cfg: Config,
    private val http: PortalHttp = HttpPortal(),
    private val clock: Clock = Clock.SYSTEM,
) {
    /** Time for the session: [now] on the elapsedRealtime scale; [sleep] blocks (interruptibly). */
    interface Clock {
        fun now(): Long
        fun sleep(ms: Long)
        fun epochSeconds(): Long

        companion object {
            val SYSTEM = object : Clock {
                override fun now() = SystemClock.elapsedRealtime()
                override fun sleep(ms: Long) = Thread.sleep(ms)
                override fun epochSeconds() = System.currentTimeMillis() / 1000
            }
        }
    }

    /** How a call may spend time: the update's (retries, [check] at each safe point) or the player's ([deadline]). */
    class Budget private constructor(val sync: Boolean, val deadline: Long, val check: (() -> Unit)?) {
        companion object {
            fun sync(check: (() -> Unit)? = null) = Budget(true, NO_DEADLINE, check)
            fun play(deadline: Long) = Budget(false, deadline, null)
        }
    }

    private class Auth(val token: String, val gen: Int)

    private val lock = ReentrantLock()
    @Volatile private var auth: Auth? = null
    /** Raised at every sign-in (under [lock]). */
    private var gen = 0
    /** The current token came from a renewal and no call has worked with it yet. */
    @Volatile private var renewedUnproven = false
    /** When recent renewals signed in (under [lock]). */
    private val renewals = ArrayDeque<Long>()
    @Volatile private var everSignedIn = false

    /** The API address found ([StalkerProtocol.endpointCandidates]), once per session. */
    @Volatile var endpoint: String? = null
        private set

    /** The portal's base address (logos, relative links); set with [endpoint]. */
    @Volatile var base: String? = null
        private set

    /** The keep-alive interval the profile asked for, in seconds (30..300). */
    @Volatile var watchdogSeconds: Int = DEFAULT_WATCHDOG_S
        private set

    /** The profile asks for a fresh link for every channel, direct ones too. */
    @Volatile var forceLinkCheck: Boolean = false
        private set

    /** Whether the session holds a token now. */
    val signedIn: Boolean get() = auth != null

    /** Whether a profile has been read ([forceLinkCheck] and [watchdogSeconds] are the portal's, not defaults). */
    val profileRead: Boolean get() = everSignedIn

    /** The time zone the portal's dates are read in (the cookie's). */
    val timeZone: TimeZone get() = TimeZone.getTimeZone(cfg.timezone)

    @Volatile private var paced = false
    private val lastSyncCall = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE / 2)

    // ---- Sign-in --------------------------------------------------------------------------------------------------

    /**
     * Signs in unless the session already holds a token (a stale one is found, and renewed, by the first call it
     * fails). Throws [StalkerFailure] (no portal, login needed or refused, blocked, signed out), or for the update
     * the network's own exception.
     */
    fun signIn(sync: Boolean = true, check: (() -> Unit)? = null, deadline: Long = NO_DEADLINE) {
        val b = if (sync) Budget.sync(check) else Budget.play(deadline)
        guarded(b) { ensureAuth(b) }
    }

    private fun ensureAuth(b: Budget): Auth {
        auth?.let { return it }
        return locked(b) { auth ?: signInLocked(b) }
    }

    private inline fun <T> locked(b: Budget, block: () -> T): T {
        checkCancel()
        try {
            if (b.sync) {
                lock.lockInterruptibly()
            } else {
                val left = b.deadline - clock.now()
                if (left <= 0 || !lock.tryLock(left, TimeUnit.MILLISECONDS)) throw StalkerFailure(Outcome.Deadline)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw PortalCancelled()
        }
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    /** Under [lock]: handshake (finding the API address the first time), then the profile; a new token and gen. */
    private fun signInLocked(b: Budget): Auth {
        val renewal = everSignedIn
        if (renewal) {
            val now = clock.now()
            while (renewals.isNotEmpty() && now - renewals.first() >= RENEW_WINDOW_MS) renewals.removeFirst()
            if (renewals.size >= MAX_RENEWALS) {
                Log.w(TAG, "Live: portal sign-ins stopped for now (too many renewals)")
                throw StalkerFailure(Outcome.AuthRejected)
            }
        }
        val t0 = clock.now()
        val hs = if (endpoint == null) discover(b) else handshake(b)
        val token = hs.optString("token")
        profile(token, hs, b, secondStep = false)
        gen++
        val a = Auth(token, gen)
        auth = a
        renewedUnproven = renewal
        if (renewal) {
            renewals.addLast(clock.now())
            Log.i(TAG, "Live: portal sign-in renewed")
        } else {
            val ms = clock.now() - t0
            Log.i(TAG, "Live: portal signed in in $ms ms")
        }
        everSignedIn = true
        return a
    }

    /**
     * Tries each likely API address with the real handshake; the first that gives a token is the portal's. "No portal
     * there" only when an address answered and none failed on the server's side: a server error (5xx, 408, 429) at
     * any address is the server's failure (a portal whose scripts are down answers 502 where it lives, and 404
     * where it doesn't), and timeouts with no answer at all are the network's.
     */
    private fun discover(b: Budget): JSONObject {
        val candidates = StalkerProtocol.endpointCandidates(cfg.portalUrl)
        var answered = false
        var last: IOException? = null
        var serverError: SyncPlan.HttpStatus? = null
        for (c in candidates) {
            val cBase = StalkerProtocol.baseOf(c)
            try {
                val a = fetch(handshakeUrl(c), StalkerProtocol.headers(cfg, cBase, null), b, SMALL_CONNECT_MS, SMALL_READ_MS, retry = false)
                answered = true
                val js = a.jsObject
                if (a.kind == Kind.OK && js != null && js.optString("token").isNotBlank()) {
                    endpoint = c
                    base = cBase
                    return js
                }
            } catch (e: UnknownHostException) {
                throw e // every candidate is on the same host
            } catch (e: ConnectException) {
                throw e
            } catch (e: NoRouteToHostException) {
                throw e
            } catch (e: PortalCancelled) {
                throw e
            } catch (e: StalkerFailure) {
                throw e
            } catch (e: SyncPlan.PutOff) {
                throw e
            } catch (e: SyncPlan.HttpStatus) {
                if (transient(e.code)) serverError = e else answered = true
            } catch (e: SyncPlan.TooLarge) {
                answered = true
            } catch (e: IOException) {
                last = e // a timeout or a reset: the next address
            }
        }
        serverError?.let { throw it }
        // Nothing answered at all: that's the network's failure, not a missing portal.
        if (!answered && last != null) throw last
        throw StalkerFailure(Outcome.NoEndpoint)
    }

    private fun handshakeUrl(endpoint: String) = StalkerProtocol.query(endpoint, "stb", "handshake", listOf("token" to ""))

    private fun handshake(b: Budget): JSONObject {
        val ep = endpoint!!
        val a = fetch(handshakeUrl(ep), StalkerProtocol.headers(cfg, base!!, null), b, SMALL_CONNECT_MS, SMALL_READ_MS)
        val js = a.jsObject
        if (a.kind == Kind.OK && js != null && js.optString("token").isNotBlank()) return js
        throw StalkerFailure(
            when (a.kind) {
                Kind.BLOCKED, Kind.AUTH_EXPIRED -> Outcome.Blocked("")
                Kind.CONFIG -> Outcome.PortalError("config")
                else -> Outcome.PortalError(a.error ?: "no_token")
            },
        )
    }

    private fun profile(token: String, hs: JSONObject, b: Budget, secondStep: Boolean) {
        val notValid = hs.opt("not_valid")?.takeIf { it != JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() } ?: "0"
        val url = StalkerProtocol.query(
            endpoint!!, "stb", "get_profile",
            StalkerProtocol.profileParams(cfg, notValid, clock.epochSeconds(), secondStep),
        )
        val a = fetch(url, StalkerProtocol.headers(cfg, base!!, token), b, SMALL_CONNECT_MS, SMALL_READ_MS)
        when (a.kind) {
            Kind.AUTH_EXPIRED -> throw StalkerFailure(Outcome.AuthRejected)
            Kind.BLOCKED -> throw StalkerFailure(Outcome.Blocked(""))
            Kind.CONFIG -> throw StalkerFailure(Outcome.PortalError("config"))
            Kind.PORTAL_ERROR -> throw StalkerFailure(Outcome.PortalError(a.error ?: "other"))
            Kind.UNSUPPORTED -> throw StalkerFailure(Outcome.PortalError("unsupported"))
            Kind.OK -> Unit
        }
        // The answer is the account's whole row (login, password, token): read a few fields, keep nothing else.
        val js = a.jsObject ?: throw StalkerFailure(Outcome.PortalError("not_json"))
        val status = js.opt("status")?.takeIf { it != JSONObject.NULL }?.toString()?.trim()?.toIntOrNull() ?: 0
        when (status) {
            0 -> {
                watchdogSeconds = js.optString("watchdog_timeout").trim().toIntOrNull()?.coerceIn(30, 300) ?: DEFAULT_WATCHDOG_S
                forceLinkCheck = StalkerProtocol.truthy(js.opt("force_ch_link_check")?.takeIf { it != JSONObject.NULL }?.toString())
            }
            2 -> {
                if (secondStep) throw StalkerFailure(Outcome.LoginRejected)
                if (cfg.extra.login.isBlank()) throw StalkerFailure(Outcome.LoginNeeded)
                val authUrl = StalkerProtocol.query(endpoint!!, "stb", "do_auth", StalkerProtocol.authParams(cfg))
                val ok = fetch(authUrl, StalkerProtocol.headers(cfg, base!!, token), b, SMALL_CONNECT_MS, SMALL_READ_MS)
                val js2 = ok.js
                if (ok.kind != Kind.OK || !(js2 == true || StalkerProtocol.truthy(js2?.toString()))) {
                    throw StalkerFailure(Outcome.LoginRejected)
                }
                profile(token, hs, b, secondStep = true)
            }
            else -> {
                val msg = listOf("msg", "block_msg").map { js.optString(it) }.firstOrNull { it.isNotBlank() && it != "null" }
                throw StalkerFailure(Outcome.Blocked(StalkerProtocol.redact(msg)))
            }
        }
    }

    /**
     * Signs in again after [usedGen]'s token was refused: at once for the token another caller already replaced;
     * never twice in a row without a call working in between, nor more than [MAX_RENEWALS] times in
     * [RENEW_WINDOW_MS] (the MAC is then most likely in use on another device: the two would sign each other out
     * forever).
     */
    private fun renew(usedGen: Int, b: Budget): Auth = locked(b) {
        val cur = auth
        if (cur != null && cur.gen != usedGen) return@locked cur
        if (cur != null) {
            if (renewedUnproven) {
                auth = null
                Log.w(TAG, "Live: portal signed out again right after signing in")
                throw StalkerFailure(Outcome.AuthRejected)
            }
            auth = null
        }
        auth ?: signInLocked(b)
    }

    private fun proven(gen: Int) {
        if (auth?.gen == gen) renewedUnproven = false
    }

    // ---- Calls ----------------------------------------------------------------------------------------------------

    /**
     * One API call, signed in first, renewed once if the token was refused. Returns OK, UNSUPPORTED (`js` false) and
     * PORTAL_ERROR answers to the caller; throws [StalkerFailure] for a refused device or sign-in.
     */
    fun call(
        type: String,
        action: String,
        params: List<Pair<String, String>>,
        b: Budget,
        connectMs: Int = SMALL_CONNECT_MS,
        readMs: Int = SMALL_READ_MS,
    ): Answer {
        var a = ensureAuth(b)
        var refused = 0
        while (true) {
            val ans = fetch(
                StalkerProtocol.query(endpoint!!, type, action, params),
                StalkerProtocol.headers(cfg, base!!, a.token), b, connectMs, readMs,
            )
            when (ans.kind) {
                Kind.AUTH_EXPIRED -> {
                    if (++refused > 2) throw StalkerFailure(Outcome.AuthRejected)
                    a = renew(a.gen, b)
                }
                Kind.BLOCKED -> throw StalkerFailure(Outcome.Blocked(""))
                Kind.CONFIG -> throw StalkerFailure(Outcome.PortalError("config"))
                else -> {
                    proven(a.gen)
                    return ans
                }
            }
        }
    }

    /** The groups (`itv.get_genres`), for the update. */
    fun genres(check: (() -> Unit)? = null): List<ChannelGroup> {
        val ans = call("itv", "get_genres", emptyList(), Budget.sync(check))
        if (ans.kind != Kind.OK) throw StalkerFailure(Outcome.PortalError(ans.error ?: "unsupported"))
        return StalkerParser.genres(playlistId, ans.root) ?: throw StalkerFailure(Outcome.PortalError("not_json"))
    }

    /** One page (from 1) of `itv.get_ordered_list` over every genre, by number. Never sends `hd`. */
    fun orderedPage(page: Int, check: (() -> Unit)? = null): Answer = call(
        "itv", "get_ordered_list",
        listOf("genre" to "*", "fav" to "0", "sortby" to "number", "p" to page.toString()),
        Budget.sync(check),
    )

    /** Every channel at once (`itv.get_all_channels`), streamed; may be `js: false` on portals without it. */
    fun allChannels(check: (() -> Unit)? = null): PortalStream =
        openStream("itv", "get_all_channels", emptyList(), check, 10_000, 60_000, ALL_CHANNELS_MAX_BYTES)

    /** The guide for every channel (`itv.get_epg_info`, 24 h ahead), streamed. */
    fun epg(check: (() -> Unit)? = null): PortalStream =
        openStream("itv", "get_epg_info", listOf("period" to "22"), check, 10_000, 90_000, EPG_MAX_BYTES)

    /** When the account ends (epoch ms), best effort: 0 when the portal doesn't say or the call fails. */
    fun expiry(check: (() -> Unit)? = null): Long = try {
        val ans = call("account_info", "get_main_info", emptyList(), Budget.sync(check))
        if (ans.kind == Kind.OK) StalkerParser.expiry(ans.root, timeZone) else 0L
    } catch (e: SyncPlan.PutOff) {
        throw e
    } catch (e: PortalCancelled) {
        throw e
    } catch (e: Exception) {
        0L
    }

    /**
     * A fresh play link for channel command [cmd] (`itv.create_link`), by [deadline] (elapsedRealtime). Throws
     * [StalkerFailure] (Refused with the portal's reason; Deadline; Unreachable; a sign-in outcome) or
     * [PortalCancelled]; returns only an absolute http(s) link.
     */
    fun link(cmd: String, deadline: Long): String {
        val b = Budget.play(deadline)
        return guarded(b) {
            val t0 = clock.now()
            val ans = call("itv", "create_link", StalkerProtocol.createLinkParams(cmd), b)
            checkCancel()
            val url = when (ans.kind) {
                Kind.UNSUPPORTED -> throw StalkerFailure(Outcome.Refused("nothing_to_play"))
                Kind.PORTAL_ERROR -> if (ans.root == null) {
                    throw StalkerFailure(Outcome.Unreachable(ans.error ?: "not_json"))
                } else {
                    throw StalkerFailure(Outcome.Refused(ans.error ?: "other"))
                }
                else -> {
                    val r = StalkerProtocol.linkOf(ans.root, cmd, base!!)
                    r.url ?: throw StalkerFailure(Outcome.Refused(r.error ?: "nothing_to_play"))
                }
            }
            val ms = clock.now() - t0
            Log.i(TAG, "Live: portal link in $ms ms")
            url
        }
    }

    /**
     * The keep-alive (`watchdog.get_events`), by [deadline]; never signs in. A refused token is dropped, so the next
     * call signs in again. Returns whether the portal took it. Throws like [link].
     */
    fun ping(first: Boolean, deadline: Long): Boolean {
        val a = auth ?: return false
        val b = Budget.play(deadline)
        return guarded(b) {
            val ans = fetch(
                StalkerProtocol.query(endpoint!!, "watchdog", "get_events", StalkerProtocol.watchdogParams(first)),
                StalkerProtocol.headers(cfg, base!!, a.token), b, SMALL_CONNECT_MS, SMALL_READ_MS,
            )
            when (ans.kind) {
                Kind.AUTH_EXPIRED -> {
                    if (lock.tryLock()) {
                        try { if (auth?.gen == a.gen) auth = null } finally { lock.unlock() }
                    }
                    false
                }
                Kind.OK, Kind.UNSUPPORTED -> { proven(a.gen); true }
                else -> false
            }
        }
    }

    // ---- Streams --------------------------------------------------------------------------------------------------

    /**
     * Opens a big answer for streaming (update only): signed in, its first bytes checked (a refused token is renewed
     * once), then handed over unread. Throws [StalkerFailure] when the answer isn't JSON.
     */
    fun openStream(
        type: String,
        action: String,
        params: List<Pair<String, String>>,
        check: (() -> Unit)?,
        connectMs: Int,
        readMs: Int,
        maxBytes: Long,
    ): PortalStream {
        val b = Budget.sync(check)
        var a = ensureAuth(b)
        var refused = 0
        while (true) {
            checkCancel()
            check?.invoke()
            pace()
            val url = StalkerProtocol.query(endpoint!!, type, action, params)
            val verdict: Answer = try {
                val o = http.open(url, StalkerProtocol.headers(cfg, base!!, a.token), connectMs, readMs)
                try {
                    val input = BufferedInputStream(o.input, 64 * 1024)
                    skipBom(input)
                    input.mark(StalkerProtocol.PEEK)
                    val head = ByteArray(StalkerProtocol.PEEK)
                    var n = 0
                    while (n < head.size) {
                        val r = input.read(head, n, head.size - n)
                        if (r < 0) break
                        n += r
                    }
                    input.reset()
                    val v = StalkerProtocol.classifyStart(200, String(head, 0, n, Charsets.UTF_8))
                    if (v == null) {
                        proven(a.gen)
                        return PortalStream(input, o, check, maxBytes)
                    }
                    o.close()
                    v
                } catch (t: Throwable) {
                    o.close()
                    throw t
                }
            } catch (e: SyncPlan.HttpStatus) {
                if (e.code == 401 || e.code == 403) Answer(Kind.AUTH_EXPIRED) else throw e
            }
            when (verdict.kind) {
                Kind.AUTH_EXPIRED -> {
                    if (++refused > 2) throw StalkerFailure(Outcome.AuthRejected)
                    a = renew(a.gen, b)
                }
                Kind.BLOCKED -> throw StalkerFailure(Outcome.Blocked(""))
                Kind.CONFIG -> throw StalkerFailure(Outcome.PortalError("config"))
                else -> throw StalkerFailure(Outcome.PortalError(verdict.error ?: "not_json"))
            }
        }
    }

    private fun skipBom(input: BufferedInputStream) {
        input.mark(3)
        val a = input.read()
        val b = input.read()
        val c = input.read()
        if (!(a == 0xEF && b == 0xBB && c == 0xBF)) input.reset()
    }

    // ---- Transport ------------------------------------------------------------------------------------------------

    /**
     * One request, its whole (small) answer classified. Update calls ([Budget.sync], [retry]) try again after
     * 600 ms then 1.2 s on a reset connection, a server error (5xx, 408, or 429 "too many requests", which also
     * spaces the update's later calls) or an empty answer. A 401/403 is a refused token.
     */
    private fun fetch(
        url: String,
        headers: Map<String, String>,
        b: Budget,
        connectMs: Int,
        readMs: Int,
        retry: Boolean = b.sync,
    ): Answer {
        var attempt = 0
        while (true) {
            checkCancel()
            b.check?.invoke()
            if (b.sync) pace()
            val (c, r) = timeouts(b, connectMs, readMs)
            var failure: IOException? = null
            var ans: Answer? = null
            try {
                val body = http.open(url, headers, c, r).use { readCapped(it.input) }
                ans = StalkerProtocol.classify(200, body)
            } catch (e: SyncPlan.HttpStatus) {
                if (e.code == 401 || e.code == 403) {
                    ans = Answer(Kind.AUTH_EXPIRED)
                } else if (transient(e.code)) {
                    // Too many requests: the update's calls to this portal go spaced from now on.
                    if (e.code == 429) paced = true
                    failure = e
                } else {
                    throw e
                }
            } catch (e: SocketException) {
                if (e is ConnectException || e is NoRouteToHostException || e is PortUnreachableException) throw e
                paced = true
                failure = e
            }
            checkCancel()
            val again = ans == null || ans.error == "empty"
            if (!again) return ans!!
            if (!retry || attempt >= 2) {
                failure?.let { throw it }
                return ans!!
            }
            sleep(if (attempt == 0) 600 else 1_200)
            attempt++
        }
    }

    /** An HTTP status that says "not now" rather than "not here". */
    private fun transient(code: Int) = code in 500..599 || code == 408 || code == 429

    /** Waits [ms] on the session's clock between two update calls; an interrupt is a [PortalCancelled]. */
    fun pause(ms: Long) = sleep(ms)

    private fun timeouts(b: Budget, connectMs: Int, readMs: Int): Pair<Int, Int> {
        if (b.sync) return connectMs to readMs
        val left = b.deadline - clock.now()
        if (left <= 0) throw StalkerFailure(Outcome.Deadline)
        val l = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return minOf(PLAY_CONNECT_MS, l) to minOf(PLAY_READ_MS, l)
    }

    /** After a portal has reset a connection, update calls to it go at least [PACE_MS] apart. */
    private fun pace() {
        if (paced) {
            val wait = lastSyncCall.get() + PACE_MS - clock.now()
            if (wait > 0) sleep(wait)
        }
        lastSyncCall.set(clock.now())
    }

    private fun sleep(ms: Long) {
        try {
            clock.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw PortalCancelled()
        }
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > SMALL_MAX_BYTES) throw SyncPlan.TooLarge()
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    /** Media3's loader interrupts its thread to cancel: checked, never cleared ([Thread.interrupted] would clear it). */
    private fun checkCancel() {
        if (Thread.currentThread().isInterrupted) throw PortalCancelled()
    }

    /**
     * A playback call lets out only [StalkerFailure] and [PortalCancelled]: anything else becomes Unreachable (its
     * class name only), or Deadline once the time is up. An update call lets everything through as it is.
     */
    private inline fun <T> guarded(b: Budget, block: () -> T): T {
        if (b.sync) return block()
        try {
            return block()
        } catch (e: StalkerFailure) {
            throw e
        } catch (e: PortalCancelled) {
            throw e
        } catch (e: InterruptedIOException) {
            if (e !is SocketTimeoutException && Thread.currentThread().isInterrupted) throw PortalCancelled()
            throw StalkerFailure(if (clock.now() >= b.deadline) Outcome.Deadline else Outcome.Unreachable(e.javaClass.simpleName))
        } catch (e: Exception) {
            throw StalkerFailure(if (clock.now() >= b.deadline) Outcome.Deadline else Outcome.Unreachable(e.javaClass.simpleName))
        }
    }

    override fun toString() = "StalkerSession($playlistId)"

    companion object {
        private const val TAG = "FirePlayerLive"
        const val NO_DEADLINE = Long.MAX_VALUE
        const val DEFAULT_WATCHDOG_S = 120
        const val MAX_RENEWALS = 3
        const val RENEW_WINDOW_MS = 120_000L
        const val SMALL_CONNECT_MS = 8_000
        const val SMALL_READ_MS = 10_000
        const val PLAY_CONNECT_MS = 4_000
        const val PLAY_READ_MS = 5_000
        const val PLAY_DEADLINE_MS = 8_000L
        const val PACE_MS = 250L
        const val SMALL_MAX_BYTES = 2 * 1024 * 1024
        const val ALL_CHANNELS_MAX_BYTES = 96L * 1024 * 1024
        const val EPG_MAX_BYTES = 128L * 1024 * 1024
    }
}

/**
 * A big portal answer open for streaming. [read] parses it and closes it; a stop at the update's safe point stays a
 * stop ([SyncPlan.PutOff]) whatever the JSON reader made of it. [bytes] is how much was read (for the log).
 */
class PortalStream internal constructor(
    input: InputStream,
    private val opened: PortalHttp.Opened,
    check: (() -> Unit)?,
    maxBytes: Long,
) : Closeable {
    private val counted = CountingInputStream(Capped(input, maxBytes), check)

    val reader: Reader = InputStreamReader(counted, Charsets.UTF_8).buffered(64 * 1024)

    val bytes: Long get() = counted.count

    val putOff: Boolean get() = counted.putOff

    fun <T> read(
        make: (Reader) -> JsonIn = { AndroidJsonIn(android.util.JsonReader(it)) },
        block: (JsonIn) -> T,
    ): T = try {
        block(make(reader))
    } catch (t: Throwable) {
        if (counted.putOff && t !is SyncPlan.PutOff) throw SyncPlan.PutOff()
        throw t
    } finally {
        close()
    }

    override fun close() = opened.close()

    /** Past [max] bytes the answer is too large (never cut off). */
    private class Capped(inner: InputStream, private val max: Long) : FilterInputStream(inner) {
        private var n = 0L

        override fun read(): Int = super.read().also { if (it >= 0) grow(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) grow(it.toLong()) }

        private fun grow(by: Long) {
            n += by
            if (n > max) throw SyncPlan.TooLarge()
        }
    }
}
