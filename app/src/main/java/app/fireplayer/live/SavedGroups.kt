package app.fireplayer.live

import app.fireplayer.live.ui.GroupColumn

/**
 * A group of channels the viewer made, from any of the playlists ([LiveDb.savedGroups]): listed under All playlists
 * beside Favorites, and every profile's, as favorites are. [id] never changes, so what goes by it outlives a new name:
 * [SPORTS]' channels are the ones Sports takes its recent channels from.
 */
data class SavedGroup(val id: String, val name: String) {
    companion object {
        const val SPORTS = "sports"
    }
}

/** The rules for the viewer's own groups (pure, unit-tested). */
object SavedGroups {

    const val SPORTS_NAME = "Sports"

    /** What there is before the viewer changes anything: Sports, still without channels. */
    val START = listOf(SavedGroup(SavedGroup.SPORTS, SPORTS_NAME))

    const val NAME_MAX = 40
    private val SPACES = Regex("\\s+")

    /** [typed] as a name: spaces tidied, at most [NAME_MAX] long. Null when nothing is left. */
    fun name(typed: String): String? = typed.trim().replace(SPACES, " ").take(NAME_MAX).trim().ifEmpty { null }

    /** Why [typed] can't name a group among [groups] ([except]: the one being renamed); null when it can. */
    fun refusal(groups: List<SavedGroup>, typed: String, except: String? = null): String? {
        val name = name(typed) ?: return "Give the group a name"
        val used = groups.any { it.id != except && it.name.equals(name, ignoreCase = true) } ||
            name.equals(GroupColumn.FAVORITES, ignoreCase = true) || name.equals(GroupColumn.ALL_CHANNELS, ignoreCase = true)
        return if (used) "There's already a list called $name" else null
    }
}

/**
 * Assign Channels to Group until Done: the group's channels as stored ([before], in their order) with others ticked and
 * unticked, whichever list or search they were shown in. Nothing is stored before [result] is. [unseen]: members that
 * can't be shown just now (their playlist left them out, or this profile may not watch them): they stay, uncounted.
 */
class MemberEdit(before: List<ChannelKey>, unseen: Set<ChannelKey> = emptySet()) {
    private val before = LinkedHashSet(before)
    private val chosen = LinkedHashSet(before)
    private val uncounted = this.before.count { it in unseen }

    /** How many channels are ticked. */
    val count: Int get() = chosen.size - uncounted

    /** Whether Done would store anything new. */
    val changed: Boolean get() = chosen != before

    operator fun contains(key: ChannelKey): Boolean = key in chosen

    /** Ticks or unticks [key]; true when it's ticked now. */
    fun toggle(key: ChannelKey): Boolean = if (chosen.remove(key)) false else chosen.add(key)

    /** The group's channels now: those kept in the order they had, then the new ones as they were ticked. */
    fun result(): List<ChannelKey> = before.filter { it in chosen } + chosen.filter { it !in before }
}
