package app.fireplayer.live

import app.fireplayer.profiles.GroupRef
import app.fireplayer.profiles.Profile

/**
 * A kids profile's Live TV (pure): only the channels of the groups chosen for it in Edit profile ([groups]). The
 * guide's column, All playlists, Favorites, All channels, channel up and down, Multiview's list, Live TV search and
 * Home's recent channels all go by it. Another profile has none ([of] gives null) and sees every channel as before.
 */
data class LiveLimit(val groups: Set<GroupRef>) {

    /** The playlists with a group chosen. */
    val playlists: Set<String> = groups.mapTo(HashSet()) { it.playlistId }

    private val byPlaylist: Map<String, Set<String>> =
        groups.groupBy({ it.playlistId }, { it.groupId }).mapValues { (_, ids) -> ids.toHashSet() }

    /** Whether a channel of [groupId] in [playlistId] may be watched: never one in no group. */
    fun allows(playlistId: String, groupId: String?): Boolean = groupId != null && byPlaylist[playlistId]?.contains(groupId) == true

    fun allows(c: Channel): Boolean = allows(c.playlistId, c.groupId)

    /** [playlistId]'s chosen groups. */
    fun groupsOf(playlistId: String): Set<String> = byPlaylist[playlistId].orEmpty()

    /**
     * The guide's playlists-and-groups column, limited: the playlists with a chosen group, in their order, each with its
     * chosen groups among [groups]' (shown ones, in their order).
     */
    fun column(pls: List<Playlist>, groups: Map<String, List<ChannelGroup>>): Pair<List<Playlist>, Map<String, List<ChannelGroup>>> {
        val shown = pls.filter { it.id in playlists }
        return shown to shown.associate { p -> p.id to groups[p.id].orEmpty().filter { allows(p.id, it.id) } }
    }

    /**
     * The chosen groups as SQL for Live TV search, on its channel table `c`: "((c.playlist_id = ? AND c.group_id = ?)
     * OR …)" and its arguments; "0" (nothing) with none chosen; null past [MAX_SQL_GROUPS] (search then filters what it
     * reads instead).
     */
    fun sqlClause(): Pair<String, Array<String>>? {
        if (groups.isEmpty()) return "0" to emptyArray()
        if (groups.size > MAX_SQL_GROUPS) return null
        val sorted = groups.sortedWith(compareBy({ it.playlistId }, { it.groupId }))
        val sql = sorted.joinToString(" OR ", "(", ")") { "(c.playlist_id = ? AND c.group_id = ?)" }
        return sql to sorted.flatMap { listOf(it.playlistId, it.groupId) }.toTypedArray()
    }

    companion object {
        /** Kept under SQLite's 999 arguments on Fire OS with the search's own (500 EPG ids and these 400). */
        const val MAX_SQL_GROUPS = 200

        /** [p]'s limit: none for a profile that isn't a kids profile; for one, its chosen groups (none: nothing). */
        fun of(p: Profile): LiveLimit? = if (!p.kids) null else LiveLimit(p.liveGroups.orEmpty().toSet())

        /** Whether [p]'s Live TV is hidden: a kids profile's set to Hidden, or to Chosen groups with none chosen. */
        fun hidden(p: Profile): Boolean = p.kids && p.liveGroups.isNullOrEmpty()

        /** Channel lists put together as All channels orders them: by their place in the playlist. */
        fun merge(lists: List<List<Channel>>): List<Channel> = lists.flatten().sortedBy { it.position }
    }
}
