package app.fireplayer.live.ui

import app.fireplayer.live.ChannelKey
import app.fireplayer.live.GuideScope

/**
 * Which channel the remote's Channel ▲ / ▼ (and, with "D-pad + channel buttons", Up / Down in full screen) goes to:
 * the playing channel's group only (TUNING-1.md section 4), in the order the guide shows that group.
 */
object ZapOrder {

    /**
     * The index [delta] places on from [from] in a list of [size] whose [from] sits at [cur] (-1 when it isn't there:
     * counted from the first, as before), round at the ends. -1 for an empty list.
     */
    fun nextIndex(size: Int, cur: Int, delta: Int): Int {
        if (size <= 0) return -1
        return Math.floorMod((if (cur < 0) 0 else cur) + delta, size)
    }

    /** The item [delta] on from the one keyed [from] in [list] (see [nextIndex]); null for an empty list. */
    fun <T> next(list: List<T>, from: ChannelKey?, delta: Int, keyOf: (T) -> ChannelKey): T? {
        val cur = if (from == null) -1 else list.indexOfFirst { keyOf(it) == from }
        return list.getOrNull(nextIndex(list.size, cur, delta))
    }

    /**
     * The lists to look for a channel's group in, first first: the one it was started from ([startedFrom]: a guide
     * list, All playlists' Favorites and All channels among them), else the one it was last played from ([lastFrom]),
     * then its own group in its playlist, then its playlist's All channels (its group may be hidden). The first that
     * still holds the channel is its group.
     */
    fun candidates(startedFrom: GuideScope?, lastFrom: GuideScope?, playlistId: String, groupId: String?): List<GuideScope> =
        listOfNotNull(
            startedFrom ?: lastFrom,
            groupId?.let { GuideScope.Group(playlistId, it) },
            GuideScope.AllChannels(playlistId),
        ).distinct()

    /** Where [LivePrefs] keeps the list each channel was last played from: this, then the channel's [ChannelKey]. */
    const val ZAP_GROUP = "zap_group:"

    /**
     * The keys in [stored] (a preferences file's) of remembered lists that are gone: any of a channel whose playlist
     * isn't there any more, else one of a group, or a playlist's list, that isn't. [groups]: every playlist's group ids,
     * hidden ones too (a hidden group is still there); [saved]: the viewer's own groups' ids. All playlists' lists stay,
     * and so does one that can't be read.
     */
    fun gone(stored: Map<String, *>, groups: Map<String, Set<String>>, saved: Set<String> = emptySet()): List<String> = stored.mapNotNull { (k, v) ->
        if (!k.startsWith(ZAP_GROUP)) return@mapNotNull null
        val channel = ChannelKey.parse(k.substring(ZAP_GROUP.length)) ?: return@mapNotNull null
        val there = channel.playlistId in groups && when (val s = GuideScope.decode(v as? String)) {
            is GuideScope.Group -> groups[s.playlistId]?.contains(s.groupId) == true
            is GuideScope.AllChannels -> s.playlistId in groups
            is GuideScope.Favorites -> s.playlistId in groups
            is GuideScope.Saved -> s.id in saved
            GuideScope.AllPlaylists, GuideScope.AllFavorites, null -> true
        }
        k.takeUnless { there }
    }
}
