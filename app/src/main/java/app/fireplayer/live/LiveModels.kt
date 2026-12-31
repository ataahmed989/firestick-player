package app.fireplayer.live

/**
 * The Live TV model. A channel is identified by its playlist plus the provider's own id for it ([Channel.key]),
 * never by its display name or stream link: names change, links change (new server, new token), and two playlists
 * can carry channels with the same name that aren't the same channel.
 */

enum class PlaylistKind(val code: String) {
    XTREAM("xtream"), M3U("m3u"), STALKER("stalker");

    companion object {
        /** A MAC as a Stalker playlist stores it in [Playlist.username]: upper case, colon separated. */
        val MAC_RE = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

        /** The kind a code names; an unknown code (or none) is M3U, as older versions read it. */
        fun of(code: String?): PlaylistKind = values().firstOrNull { it.code == code } ?: M3U

        /**
         * The kind of a stored playlist. An older version reads "stalker" as M3U and writes "m3u" back at its next
         * save of the playlist; no M3U playlist ever has a username, so "m3u" with a MAC as username is a Stalker
         * playlist again (the next save writes "stalker" back). Only "m3u" heals: any other code is read by [of].
         */
        fun read(code: String?, username: String?): PlaylistKind =
            if (code == M3U.code && username != null && MAC_RE.matches(username)) STALKER else of(code)
    }
}

/**
 * One playlist the viewer added. For Xtream Codes, [url] is the server address and [username]/[password] the
 * account; for M3U, [url] is the playlist link and the account fields are empty. For a Stalker portal, [url] is the
 * portal address as typed, [username] the MAC (upper case, `AA:BB:CC:DD:EE:FF`, also what tells a Stalker playlist
 * from M3U after an older version saved it: [PlaylistKind.read]), [password] the optional portal password, [output]
 * "auto", "ts" or "m3u8", [epgUrl] the viewer's own XMLTV link (blank: the portal's guide), and [maxConnections] the
 * viewer's own allowance (portals don't report one; 0 means 1). Its optional identity values are in [StalkerExtra].
 * Saved in the app's private database (ordinary private storage, not encrypted) and never written to logs.
 */
data class Playlist(
    val id: String,
    val name: String,
    val kind: PlaylistKind,
    val url: String,
    val username: String = "",
    val password: String = "",
    /** The playlist's own EPG link; blank means the default (Xtream: the server's xmltv.php; M3U: its url-tvg). */
    val epgUrl: String = "",
    /** Stream format. Xtream: "ts" or "m3u8"; Stalker: "auto", "ts" or "m3u8". */
    val output: String = "ts",
    val includeLive: Boolean = true,
    val includeVod: Boolean = true,
    val position: Int = 0,
    val updateHours: Int = 24,
    val lastSync: Long = 0,
    val lastStatus: String = "",
    /**
     * Account details: when it expires, how many streams it allows. Provider-reported (read-only), except a Stalker
     * playlist's [maxConnections], which the viewer sets.
     */
    val expiresAt: Long = 0,
    val maxConnections: Int = 0,
    /** Manage groups: groups a later update adds start hidden. */
    val hideNewGroups: Boolean = false,
)

/**
 * A Stalker playlist's optional identity values, as the provider issued them (blank when not). Never derived from the
 * MAC. Kept apart from the playlist row (table `stalker_portal`, made on the first save of one); never logged.
 */
data class StalkerExtra(
    val login: String = "",
    val serial: String = "",
    val deviceId: String = "",
    val deviceId2: String = "",
    val signature: String = "",
) {
    val isBlank get() = login.isBlank() && serial.isBlank() && deviceId.isBlank() && deviceId2.isBlank() && signature.isBlank()
}

data class ChannelKey(val playlistId: String, val channelId: String) {
    override fun toString() = "$playlistId/$channelId"

    companion object {
        fun parse(s: String?): ChannelKey? {
            if (s.isNullOrEmpty()) return null
            val i = s.indexOf('/')
            if (i <= 0 || i == s.length - 1) return null
            return ChannelKey(s.substring(0, i), s.substring(i + 1))
        }
    }
}

data class Channel(
    val playlistId: String,
    val id: String,
    /** The number shown in the guide: the provider's when it gives one, else the playlist position + 1. */
    val number: Int,
    val name: String,
    val logo: String?,
    val groupId: String?,
    val url: String,
    /** The XMLTV channel id its programmes are listed under (tvg-id / epg_channel_id); null shows no EPG. */
    val epgRef: String?,
    /** Days of catch-up the provider offers (0: none). Shown only; catch-up playback is not implemented yet. */
    val archiveDays: Int = 0,
    val position: Int = 0,
    val favorite: Boolean = false,
    val blocked: Boolean = false,
) {
    val key get() = ChannelKey(playlistId, id)
}

data class ChannelGroup(val playlistId: String, val id: String, val name: String, val position: Int, val hidden: Boolean = false)

data class Programme(
    val start: Long,
    val stop: Long,
    val title: String,
    val description: String?,
    val category: String?,
) {
    fun isOn(at: Long) = at in start until stop
}

/** What the guide lists: every playlist, every playlist's favorites, one playlist, or a part of one. */
sealed class GuideScope {
    /** Every playlist's channels, playlists in their order. */
    object AllPlaylists : GuideScope()
    /** Every playlist's favorites: playlists in their order, each one's by its groups' order ([LiveDb.channels]). */
    object AllFavorites : GuideScope()
    data class AllChannels(val playlistId: String) : GuideScope()
    data class Favorites(val playlistId: String) : GuideScope()
    data class Group(val playlistId: String, val groupId: String) : GuideScope()
    /** One of the viewer's own groups ([SavedGroup]), of any playlists' channels. */
    data class Saved(val id: String) : GuideScope()

    /** A Favorites list: a playlist's own, or every playlist's. */
    val isFavorites: Boolean get() = this is Favorites || this == AllFavorites

    fun encode(): String = when (this) {
        AllPlaylists -> "all"
        // An older FirePlayer reads this as no scope, and opens on All playlists.
        AllFavorites -> "fav"
        is AllChannels -> "p|$playlistId"
        is Favorites -> "f|$playlistId"
        is Group -> "g|$playlistId|$groupId"
        // As for "fav": an older FirePlayer opens on All playlists.
        is Saved -> "s|$id"
    }

    companion object {
        fun decode(s: String?): GuideScope? {
            if (s == null) return null
            if (s == "all") return AllPlaylists
            if (s == "fav") return AllFavorites
            val parts = s.split('|', limit = 3)
            return when {
                parts.size == 2 && parts[0] == "p" -> AllChannels(parts[1])
                parts.size == 2 && parts[0] == "f" -> Favorites(parts[1])
                parts.size == 2 && parts[0] == "s" -> Saved(parts[1])
                parts.size == 3 && parts[0] == "g" -> Group(parts[1], parts[2])
                else -> null
            }
        }
    }
}
