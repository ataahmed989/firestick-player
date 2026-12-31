package app.fireplayer.live.ui

import app.fireplayer.live.ChannelGroup
import app.fireplayer.live.GuideScope
import app.fireplayer.live.Playlist
import app.fireplayer.live.SavedGroup

/**
 * The playlists-and-groups list, as a model (pure, unit-tested): "All playlists", a heading like a playlist's that
 * opens to Favorites (every playlist's favorites), the viewer's own groups (Sports among them, [SavedGroup]) and All
 * channels (every playlist's channels); then each playlist in
 * the viewer's order as a heading that opens to Favorites, All channels and its groups (the shown ones, in their
 * order). One list for both places it shows: the guide's groups column ([GuideSidebar]) and the groups column of the
 * channel list over full screen and Multiview ([LiveOverlay]), so the two never differ.
 */
object GroupColumn {

    sealed class Item {
        /** A heading: All playlists or a playlist. [Folds] opens it by [key]: the playlist's id, or [ALL_KEY]. */
        data class Head(val key: String, val name: String, val expanded: Boolean) : Item() {
            constructor(playlist: Playlist, expanded: Boolean) : this(playlist.id, playlist.name, expanded)

            val isAll: Boolean get() = key == ALL_KEY
        }
        data class Entry(val scope: GuideScope, val label: String) : Item()
    }

    /** The All playlists heading's key in [Folds]: never a playlist's id (those are UUIDs). */
    const val ALL_KEY = "*"

    /**
     * Which headings are open (playlists by id, All playlists by [ALL_KEY]). One set for the guide's column and the
     * list over the picture: a heading opened or folded in one is so in the other.
     */
    class Folds {
        private val open = HashSet<String>()

        fun isOpen(key: String): Boolean = key in open

        /** Opens or folds the heading [key]; true when it's open now. */
        fun toggle(key: String): Boolean {
            if (open.remove(key)) return false
            open += key
            return true
        }

        /** Opens the heading [key]; false when it was open already. */
        fun open(key: String): Boolean = open.add(key)

        /**
         * As the list starts: the heading holding [scope] is open (its playlist's, or All playlists' for every
         * playlist's lists), and an only playlist with no playlist open yet. True when something opened.
         */
        fun starting(playlists: List<Playlist>, scope: GuideScope?): Boolean {
            var changed = scope?.let { open(foldOf(it)) } ?: false
            // An only playlist opens by itself while no playlist is open (All playlists open or not).
            if (open.none { it != ALL_KEY } && playlists.size == 1) changed = open(playlists[0].id) || changed
            return changed
        }
    }

    /**
     * The rows: [groups] by playlist, as the guide lists them (hidden ones left out by whoever read them); [saved], the
     * viewer's own groups in their order.
     */
    fun items(playlists: List<Playlist>, groups: Map<String, List<ChannelGroup>>, folds: Folds, saved: List<SavedGroup> = emptyList()): List<Item> =
        buildList {
            val all = folds.isOpen(ALL_KEY)
            add(Item.Head(ALL_KEY, ALL_PLAYLISTS, all))
            if (all) {
                add(Item.Entry(GuideScope.AllFavorites, FAVORITES))
                for (g in saved) add(Item.Entry(GuideScope.Saved(g.id), g.name))
                add(Item.Entry(GuideScope.AllPlaylists, ALL_CHANNELS))
            }
            for (p in playlists) {
                val open = folds.isOpen(p.id)
                add(Item.Head(p, open))
                if (open) {
                    add(Item.Entry(GuideScope.Favorites(p.id), FAVORITES))
                    add(Item.Entry(GuideScope.AllChannels(p.id), ALL_CHANNELS))
                    for (g in groups[p.id].orEmpty()) add(Item.Entry(GuideScope.Group(p.id, g.id), g.name))
                }
            }
        }

    /** A row's words. */
    fun labelOf(item: Item): String = when (item) {
        is Item.Head -> item.name
        is Item.Entry -> item.label
    }

    /** The list a row shows; none for a heading. */
    fun scopeOf(item: Item): GuideScope? = when (item) {
        is Item.Entry -> item.scope
        is Item.Head -> null
    }

    /** The playlist holding [scope]; none for All playlists' lists. */
    fun playlistOf(scope: GuideScope): String? = when (scope) {
        GuideScope.AllPlaylists, GuideScope.AllFavorites, is GuideScope.Saved -> null
        is GuideScope.AllChannels -> scope.playlistId
        is GuideScope.Favorites -> scope.playlistId
        is GuideScope.Group -> scope.playlistId
    }

    /** The heading holding [scope]: its playlist's, or All playlists' ([ALL_KEY]). */
    fun foldOf(scope: GuideScope): String = playlistOf(scope) ?: ALL_KEY

    /**
     * What [scope] is called over its channels: "playlist · group" (Favorites and All channels as groups; a group not
     * listed, the playlist alone); "All playlists · Favorites" and "All playlists · All channels" for every
     * playlist's, and "All playlists · group" for one of the viewer's own ([saved]).
     */
    fun header(playlists: List<Playlist>, groups: Map<String, List<ChannelGroup>>, scope: GuideScope, saved: List<SavedGroup> = emptyList()): String {
        if (scope is GuideScope.Saved) return saved.firstOrNull { it.id == scope.id }?.let { "$ALL_PLAYLISTS · ${it.name}" } ?: ALL_PLAYLISTS
        val id = playlistOf(scope) ?: return "$ALL_PLAYLISTS · ${if (scope == GuideScope.AllFavorites) FAVORITES else ALL_CHANNELS}"
        val pl = playlists.firstOrNull { it.id == id }?.name.orEmpty()
        val label = when (scope) {
            is GuideScope.Favorites -> FAVORITES
            is GuideScope.AllChannels -> ALL_CHANNELS
            is GuideScope.Group -> groups[id]?.firstOrNull { it.id == scope.groupId }?.name
            GuideScope.AllPlaylists, GuideScope.AllFavorites, is GuideScope.Saved -> null
        } ?: return pl
        return if (pl.isEmpty()) label else "$pl · $label"
    }

    const val ALL_PLAYLISTS = "All playlists"
    const val FAVORITES = "Favorites"
    const val ALL_CHANNELS = "All channels"
}
