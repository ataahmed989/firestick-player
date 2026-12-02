package app.fireplayer.live.stalker

import android.content.Context
import app.fireplayer.live.LiveDb
import app.fireplayer.live.Playlist
import app.fireplayer.live.PlaylistKind
import app.fireplayer.live.StalkerExtra

/**
 * Every portal session in the process, one per playlist: the update, the settings, the player and every Multiview
 * picture share it, because a second sign-in on the same MAC signs the first out. Nothing here runs at app start;
 * a session is made on first use and made again when what it signs in with changes (address, MAC, password,
 * identity values, time zone).
 */
object StalkerPortals {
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

    /** Drops [playlistId]'s session (its address, MAC, password or identity values changed, or it was deleted). */
    fun forget(playlistId: String) {
        synchronized(sessions) { sessions.remove(playlistId) }
    }

    fun configOf(p: Playlist, extra: StalkerExtra): StalkerProtocol.Config = StalkerProtocol.Config(
        portalUrl = p.url,
        mac = StalkerProtocol.normalizeMac(p.username) ?: p.username.trim(),
        password = p.password,
        extra = extra,
        timezone = StalkerProtocol.defaultTimezone(),
    )
}
