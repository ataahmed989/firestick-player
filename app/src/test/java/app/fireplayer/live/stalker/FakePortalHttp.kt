package app.fireplayer.live.stalker

import app.fireplayer.live.SyncPlan
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * A scripted portal. Answers per `action` come from [script] (taken in order, the last one repeats); without one, a
 * small working portal answers: the handshake hands out a new token, get_profile makes it the current one, and any
 * other call with another token is "Authorization failed.". Every request is recorded.
 */
class FakePortalHttp : PortalHttp {
    class Req(val url: String, val headers: Map<String, String>, val connectMs: Int, val readMs: Int) {
        val endpoint: String get() = url.substringBefore('?')
        val params: Map<String, String> = url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val action: String get() = params["action"].orEmpty()
        val bearer: String? get() = headers["Authorization"]?.removePrefix("Bearer ")
    }

    sealed class Resp {
        class Body(val text: String, val code: Int = 200, val delayMs: Long = 0, val onServe: (() -> Unit)? = null) : Resp()
        class Fail(val e: IOException, val delayMs: Long = 0) : Resp()
        /** The working portal's own answer. */
        object Default : Resp()
    }

    val requests = CopyOnWriteArrayList<Req>()
    private val scripts = ConcurrentHashMap<String, ConcurrentLinkedQueue<Resp>>()
    private val lastOf = ConcurrentHashMap<String, Resp>()

    /** Endpoints that answer like a portal; others answer 404. Null: every endpoint. */
    @Volatile var portalAt: String? = null

    private val tokens = AtomicLong()
    val current = AtomicReference<String?>(null)
    @Volatile var profileBody: String = Fixtures.text("profile_ok.json")

    /** Invalidates the current token on the server (another device signed in). */
    fun rotate() { current.set("someone-else") }

    fun script(action: String, vararg r: Resp) {
        scripts.getOrPut(action) { ConcurrentLinkedQueue() }.addAll(r)
    }

    fun count(action: String) = requests.count { it.action == action }

    override fun open(url: String, headers: Map<String, String>, connectMs: Int, readMs: Int): PortalHttp.Opened {
        val req = Req(url, headers, connectMs, readMs)
        requests += req
        // The portal stores the token a profile request came with as the account's current one.
        if (req.action == "get_profile" && (portalAt == null || req.endpoint == portalAt)) current.set(req.bearer)
        val r = next(req)
        when (r) {
            is Resp.Fail -> {
                if (r.delayMs > 0) Thread.sleep(r.delayMs)
                throw r.e
            }
            is Resp.Default -> error("unreachable")
            is Resp.Body -> {
                if (r.delayMs > 0) {
                    try { Thread.sleep(r.delayMs) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
                }
                r.onServe?.invoke()
                if (r.code != 200) throw SyncPlan.HttpStatus(r.code)
                return PortalHttp.Opened(ByteArrayInputStream(r.text.toByteArray())) {}
            }
        }
    }

    private fun next(req: Req): Resp {
        val q = scripts[req.action] ?: return portal(req)
        val r = q.poll() ?: lastOf[req.action] ?: return portal(req)
        lastOf[req.action] = r
        return if (r is Resp.Default) portal(req) else r
    }

    /** The default working portal. */
    private fun portal(req: Req): Resp {
        val at = portalAt
        if (at != null && req.endpoint != at) return Resp.Body("<html>not here</html>", 404)
        return when (req.action) {
            "handshake" -> Resp.Body("""{"js":{"token":"tok${tokens.incrementAndGet()}","random":"r"}}""")
            "get_profile" -> Resp.Body(profileBody)
            else -> if (req.bearer == null || req.bearer != current.get()) Resp.Body("Authorization failed.")
            else when (req.action) {
                "create_link" -> Resp.Body(Fixtures.text("create_link_ok.json"))
                "get_genres" -> Resp.Body(Fixtures.text("genres.json"))
                "get_main_info" -> Resp.Body(Fixtures.text("main_info.json"))
                "get_all_channels" -> Resp.Body(Fixtures.text("all_channels.json"))
                "get_epg_info" -> Resp.Body(Fixtures.text("epg_info.json"))
                "get_ordered_list" -> Resp.Body(Fixtures.text("ordered_p1.json"))
                "get_events" -> Resp.Body("""{"js":{"data":{"msgs":0}}}""")
                "do_auth" -> Resp.Body("""{"js":true}""")
                else -> Resp.Body("""{"js":false}""")
            }
        }
    }
}

/** A clock the test moves: sleeping moves it and records the wait. */
class FakeClock(start: Long = 1_000_000L) : StalkerSession.Clock {
    val at = AtomicLong(start)
    val sleeps = CopyOnWriteArrayList<Long>()
    override fun now() = at.get()
    override fun sleep(ms: Long) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        sleeps += ms
        at.addAndGet(ms)
    }
    override fun epochSeconds() = 1_767_254_400L
    fun advance(ms: Long) { at.addAndGet(ms) }
}
