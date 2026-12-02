package app.fireplayer.live

/**
 * The order of All playlists › Favorites within one playlist (pure, unit-tested): its favorites by its groups in the
 * viewer's order (Manage groups, as the guide's column lists them), each group's by channel position; then those whose
 * group is hidden, not listed, or that have none, by position.
 */
object FavoritesOrder {

    /** [favorites] (one playlist's, in any order) arranged by [groups] (its shown groups, in their order). */
    fun arrange(favorites: List<Channel>, groups: List<ChannelGroup>): List<Channel> {
        if (favorites.size < 2) return favorites
        val rank = HashMap<String, Int>(groups.size * 2)
        groups.forEachIndexed { i, g -> rank.putIfAbsent(g.id, i) }
        // After every listed group: a hidden group's, one not listed, and a channel without a group.
        val after = groups.size
        return favorites.sortedWith(compareBy<Channel>({ c -> c.groupId?.let { rank[it] } ?: after }, { it.position }))
    }
}
