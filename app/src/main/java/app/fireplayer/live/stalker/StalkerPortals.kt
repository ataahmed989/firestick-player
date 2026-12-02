package app.fireplayer.live.stalker

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.fireplayer.live.LiveDb
import app.fireplayer.live.Playlist
import app.fireplayer.live.PlaylistKind
import app.fireplayer.live.StalkerExtra
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Every portal session in the process, one per playlist: the update, the settings, the player and every Multiview
 * picture share it, because a second sign-in on the same MAC signs the first out. Nothing here runs at app start;
 * a session is made on first use and made again when what it signs in with changes (address, MAC, password,
 * identity values, time zone).
 *
 * It also serves the player ([PortalLinks.Portal]): play links, the HLS reload table ([links]) and the keep-alive,
 * which runs only while a portal stream plays (one lazily made daemon thread, nothing pending once streams stop).
 */
object StalkerPortals : PortalLinks.Portal {
    private const val TAG = "FirePlayerLive"

    @Volatile private var app: Context? = null

    private val sessions = HashMap<String, StalkerSession>()

    /** How a session is made (the tests' seam). */
    @Volatile internal var make: (String, StalkerProtocol.Config) -> StalkerSession = { id, cfg -> StalkerSession(id, cfg) }

    /** Lazy and idempotent; keeps the application context only. */
    fun init(context: Context) {
        if (app == null) synchronized(this) { if (app == null) app = context.applicationContext }
    }

    /** The session for [p] (a Stalker playlist); its identity values are read from the database on this thread. */
    fun session(p: Playlist): StalkerSession {
        val extra = app?.let { LiveDb.get(it).stalkerExtra(p.id) } ?: StalkerExtra()
        return session(p, extra)
    }

    /** The session for [p] with [extra] as its identity values. */
    fun session(p: Playlist, extra: StalkerExtra): StalkerSession {
        val cfg = configOf(p, extra)
        synchronized(sessions) {
            val s = sessions[p.id]
            if (s != null && s.cfg == cfg) return s
            return make(p.id, cfg).also { sessions[p.id] = it }
        }
    }

    /** The session for the Stalker playlist [playlistId] (read from the database on this background thread), or null. */
    fun session(playlistId: String): StalkerSession? {
        val ctx = app ?: return null
        val db = LiveDb.get(ctx)
        val p = db.playlist(playlistId)?.takeIf { it.kind == PlaylistKind.STALKER } ?: return null
        return session(p, db.stalkerExtra(p.id))
    }

    /** [playlistId]'s session if one is made already; never reads the database. */
    fun peek(playlistId: String): StalkerSession? = synchronized(sessions) { sessions[playlistId] }

    /** Drops [playlistId]'s session (its address, MAC, password or identity values changed, or it was deleted). */
    fun forget(playlistId: String) {
        synchronized(sessions) { sessions.remove(playlistId) }
        directSignInFailedAt.remove(playlistId)
        keepAlive.reset(playlistId)
    }

    // ---- Playback -------------------------------------------------------------------------------------------------

    /** The HLS reload table, process-wide (every player and Multiview picture). */
    val links = PortalLinks { SystemClock.elapsedRealtime() }

    /**
     * A fresh play link for channel command [cmd] of [playlistId] by [deadline] (elapsedRealtime), on the caller's
     * (background) thread. Throws [StalkerFailure] or [PortalCancelled]; a playlist that is gone, or no longer a
     * portal, has nothing to play.
     */
    override fun link(playlistId: String, cmd: String, deadline: Long): String {
        val s = session(playlistId) ?: throw StalkerFailure(Outcome.Refused("nothing_to_play"))
        return s.link(cmd, deadline)
    }

    /** When a sign-in for a direct channel last failed, per playlist (elapsedRealtime). */
    private val directSignInFailedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Whether the portal wants a fresh link for direct channels too. A session that has read its profile knows; else
     * (the first direct open in this process, or after a settings edit) it signs in now, by [deadline], which also
     * gives the keep-alive a session to ping. When that fails the channel plays its command directly, and no sign-in
     * is tried for a direct open again for [DIRECT_SIGN_IN_RETRY_MS] (a portal that is down doesn't hold up every zap).
     */
    override fun forceLinkCheck(playlistId: String, deadline: Long): Boolean {
        peek(playlistId)?.let { if (it.profileRead) return it.forceLinkCheck }
        val failed = directSignInFailedAt[playlistId]
        if (failed != null && SystemClock.elapsedRealtime() - failed < DIRECT_SIGN_IN_RETRY_MS) return false
        val s = session(playlistId) ?: return false
        if (s.profileRead) return s.forceLinkCheck
        try {
            s.signIn(sync = false, deadline = deadline)
        } catch (f: StalkerFailure) {
            directSignInFailedAt[playlistId] = SystemClock.elapsedRealtime()
            val word = f.outcome.name
            Log.i(TAG, "Live: portal sign-in for a direct channel failed ($word)")
            return false
        }
        directSignInFailedAt.remove(playlistId)
        return s.forceLinkCheck
    }

    /** After a failed sign-in for a direct channel, direct opens don't try again for this long. */
    private const val DIRECT_SIGN_IN_RETRY_MS = 60_000L

    override fun noteOpen(playlistId: String) = keepAlive.noteOpen(playlistId)

    override fun noteClose(playlistId: String) = keepAlive.noteClose(playlistId)

    @Volatile private var timer: ScheduledThreadPoolExecutor? = null

    private fun timer(): ScheduledThreadPoolExecutor = timer ?: synchronized(this) {
        timer ?: ScheduledThreadPoolExecutor(1) { r -> Thread(r, "PortalKeepAlive").apply { isDaemon = true } }
            .apply {
                removeOnCancelPolicy = true
                // The thread goes too once nothing is pending (a pending ping keeps it: the queue isn't empty).
                setKeepAliveTime(30, TimeUnit.SECONDS)
                allowCoreThreadTimeOut(true)
            }
            .also { timer = it }
    }

    private val keepAlive = PortalKeepAlive(
        now = { SystemClock.elapsedRealtime() },
        schedule = { delayMs, task -> timer().schedule({ task() }, delayMs, TimeUnit.MILLISECONDS) },
        intervalMs = { id -> (peek(id)?.watchdogSeconds ?: StalkerSession.DEFAULT_WATCHDOG_S) * 1000L },
        ping = ping@{ id, first ->
            val s = peek(id) ?: return@ping false
            try {
                s.ping(first, SystemClock.elapsedRealtime() + StalkerSession.PLAY_DEADLINE_MS)
            } catch (f: StalkerFailure) {
                val word = f.outcome.name
                Log.i(TAG, "Live: portal keep-alive failed ($word)")
                false
            } catch (e: Exception) {
                val simpleName = e.javaClass.simpleName
                Log.i(TAG, "Live: portal keep-alive failed ($simpleName)")
                false
            }
        },
    )

    fun configOf(p: Playlist, extra: StalkerExtra): StalkerProtocol.Config = StalkerProtocol.Config(
        portalUrl = p.url,
        mac = StalkerProtocol.normalizeMac(p.username) ?: p.username.trim(),
        password = p.password,
        extra = extra,
        timezone = StalkerProtocol.defaultTimezone(),
    )
}
