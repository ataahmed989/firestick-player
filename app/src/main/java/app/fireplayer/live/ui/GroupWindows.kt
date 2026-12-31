package app.fireplayer.live.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import app.fireplayer.R
import app.fireplayer.live.Channel
import app.fireplayer.live.ChannelGroup
import app.fireplayer.live.ChannelKey
import app.fireplayer.live.GuideScope
import app.fireplayer.live.LiveDb
import app.fireplayer.live.LiveLimit
import app.fireplayer.live.LiveSearch
import app.fireplayer.live.MemberEdit
import app.fireplayer.live.Playlist
import app.fireplayer.live.SavedGroup
import app.fireplayer.live.SavedGroups
import app.fireplayer.profiles.Profiles
import app.fireplayer.ui.FireDialog
import app.fireplayer.ui.ListEntry
import app.fireplayer.ui.LongList
import app.fireplayer.ui.SidePanel
import java.util.UUID

/**
 * The windows of the viewer's own groups ([SavedGroup]), in the shared settings window:
 * - Add to Group ([Ask.Add]): one channel, each group ticked while it holds it; OK puts it in or takes it out at once.
 * - Assign channels to group ([Ask.Assign]): a group first, then channels to tick, of a playlist's group or found by
 *   name; nothing is stored before Done ([MemberEdit]), and Back asks when something was ticked.
 * - Channel groups ([Ask.Manage]): every group (assign, order, rename, delete), their order, and Sports back if it was
 *   deleted.
 * Every read and write goes through [LiveDb.writes], one after another, so a read always sees what was set before it.
 * [tell]: the guide hears of a change, and how many groups there are now.
 */
class GroupWindows(private val activity: Activity, private val panel: SidePanel, private val tell: (count: Int) -> Unit) {

    /** What to open. */
    sealed class Ask {
        class Add(val channel: ChannelKey, val name: String) : Ask()
        /** Starting on [playlistId]'s [groupId], [channel] selected there; [into]: the group, when it's known already. */
        class Assign(val playlistId: String?, val groupId: String?, val channel: ChannelKey?, val into: String? = null) : Ask()
        class Manage(val id: String? = null) : Ask()
    }

    private val db = LiveDb.get(activity)
    private val search = LiveSearch(db)
    private val main = Handler(Looper.getMainLooper())
    private var released = false
    private var groups: List<SavedGroup> = emptyList()
    private var counts: Map<String, Int> = emptyMap()

    fun release() {
        released = true
    }

    /** [read] behind the screen, after every change made before it; then [then] on the main thread. */
    private fun <T> read(read: () -> T, then: (T) -> Unit) = LiveDb.writes.execute {
        val x = read()
        main.post { if (!released && !activity.isDestroyed) then(x) }
    }

    /** The groups read again, then [then]; asked from a window, only while that one is still open. */
    private fun load(from: Int? = null, then: () -> Unit) = read({ db.savedGroups() to db.savedCounts() }) { (g, n) ->
        if (from != null && (!panel.isOpen || panel.session != from)) return@read
        groups = g
        counts = n
        then()
    }

    /** A change is in the database (told from its queue). */
    private fun stored() {
        val count = db.savedGroups().size
        main.post { if (!released) tell(count) }
    }

    /** [change] stored; the guide hears of it and [then] runs once the groups are read again. */
    private fun store(change: () -> Unit, then: () -> Unit = {}) {
        val from = panel.session.takeIf { panel.isOpen }
        LiveDb.writes.execute {
            change()
            stored()
        }
        load(from, then)
    }

    fun open(ask: Ask, onClose: () -> Unit) = load {
        when (ask) {
            is Ask.Add -> openAdd(ask, onClose)
            is Ask.Manage -> openManage(ask.id, onClose)
            is Ask.Assign -> {
                val into = ask.into?.let { id -> groups.firstOrNull { it.id == id } }
                if (into != null) openChannels(into, ask, first = true, onClose) else panel.open(ASSIGN, onClose) { chooseGroup(this, ask) }
            }
        }
    }

    private fun countText(id: String): String = channelsText(counts[id] ?: 0)

    private fun channelsText(n: Int): String = if (n == 1) "1 channel" else "$n channels"

    // ---- A new group, or a new name ---------------------------------------------------------------------------------

    /** Asks for a group's name; one that can't be used is asked for again, saying why. Blank (or Cancel) stops. */
    private fun askName(title: String, initial: String, except: String?, then: (String) -> Unit) {
        SidePanel.prompt(activity, title, initial) { typed ->
            if (typed.isBlank()) return@prompt
            val refused = SavedGroups.refusal(groups, typed, except)
            if (refused != null) askName(refused, typed, except, then) else SavedGroups.name(typed)?.let(then)
        }
    }

    private fun create(then: (SavedGroup) -> Unit) = askName("New group's name", "", null) { name ->
        val group = SavedGroup(UUID.randomUUID().toString(), name)
        store({ db.saveGroup(group) }) { then(group) }
    }

    // ---- Add to Group -----------------------------------------------------------------------------------------------

    private fun openAdd(ask: Ask.Add, onClose: () -> Unit) = read({ db.savedGroupsOf(ask.channel) }) { holding ->
        val within = HashSet(holding)
        panel.open("Add to Group", onClose) {
            longList(object : LongList {
                override val size: Int get() = groups.size + 2

                override fun entry(index: Int): ListEntry = when (index) {
                    0 -> ListEntry("channel", ask.name, kind = ListEntry.Kind.NOTE)
                    size - 1 -> ListEntry("create", "Create group", icon = R.drawable.ic_add)
                    else -> groups[index - 1].let { g -> tick(g.id, g.name, g.id in within) }
                }

                override fun onClick(index: Int) {
                    val g = groups.getOrNull(index - 1) ?: return create { made ->
                        within += made.id
                        store({ db.setSavedMember(made.id, ask.channel, true) })
                        panel.refresh()
                        panel.focusEntry(made.id)
                    }
                    val member = within.add(g.id) || !within.remove(g.id)
                    panel.changed(index)
                    store({ db.setSavedMember(g.id, ask.channel, member) })
                }
            })
        }
    }

    private fun tick(key: String, label: String, on: Boolean, note: String? = null) =
        ListEntry(key, label, icon = if (on) R.drawable.ic_box_checked else R.drawable.ic_box, chosen = on, note = note)

    // ---- Assign channels to group -----------------------------------------------------------------------------------

    private fun chooseGroup(p: SidePanel, ask: Ask.Assign): Unit = with(p) {
        message("Choose the group to put channels in.")
        for (g in groups) row(g.name, countText(g.id)) { openChannels(g, ask, first = false) }
        iconRow("Create group", R.drawable.ic_add) { create { openChannels(it, ask, first = false) } }
    }

    /** A list of channels to tick from: [name] over its [picks]. */
    private class Source(val name: String, val picks: List<Pick>)

    private class Pick(val key: ChannelKey, val label: String, val note: String? = null)

    /** What the channel window needs, read before it opens. */
    private class Start(val edit: MemberEdit, val members: Source, val source: Source, val playlists: List<Playlist>, val groups: Map<String, List<ChannelGroup>>)

    /**
     * [group]'s channels to tick: those of the list [ask] names (else the group's own), others through Search or another
     * list. [first]: a window of its own; else over the one that's open.
     */
    private fun openChannels(group: SavedGroup, ask: Ask.Assign, first: Boolean, onClose: () -> Unit = {}) {
        val from = panel.session.takeIf { !first }
        val limit = LiveLimit.of(Profiles.of(activity).current())
        read({
            val stored = db.savedMembers(group.id)
            val listed = db.channels(GuideScope.Saved(group.id)).filter { limit?.allows(it) != false }
            val seen = listed.mapTo(HashSet()) { it.key }
            val all = db.playlists()
            val (playlists, shown) = all.associate { it.id to db.groups(it.id) }.let { limit?.column(all, it) ?: (all to it) }
            val members = Source(IN_GROUP, listed.map(::pick))
            val at = ask.groupId?.let { id -> shown[ask.playlistId]?.firstOrNull { it.id == id } }
            val source = at?.let { Source(it.name, channelsOf(GuideScope.Group(it.playlistId, it.id), limit).map(::pick)) } ?: members
            Start(MemberEdit(stored, stored.filterTo(HashSet()) { it !in seen }), members, source, playlists, shown)
        }) { start ->
            if (from != null && (!panel.isOpen || panel.session != from)) return@read
            val window = ChannelTicks(group, start, limit, closes = ask.into == null)
            if (first) panel.open(group.name, onClose, wide = true) { window.show(this) } else panel.openSub(group.name, wide = true) { window.show(this) }
            // On the channel it was opened from; else where channels are found (Done, the first row, would close it).
            panel.focusEntry(ask.channel?.toString() ?: "search")
        }
    }

    private fun pick(c: Channel) = Pick(c.key, "${c.number}  ${c.name}")

    private fun channelsOf(scope: GuideScope, limit: LiveLimit?): List<Channel> = db.channels(scope).filter { limit?.allows(it) != false }

    /** The channels to tick. [closes]: Done closes the whole window (it was opened from a channel), not only this one. */
    private inner class ChannelTicks(private val group: SavedGroup, private val start: Start, private val limit: LiveLimit?, private val closes: Boolean) : LongList {
        private val edit = start.edit
        private var source = start.source
        private var words = ""
        private var stored = false

        fun show(p: SidePanel) {
            p.longList(this)
            p.onBack = ::leaving
        }

        override val size: Int get() = FIRST_PICK + source.picks.size

        override fun entry(index: Int): ListEntry = when (index) {
            DONE -> ListEntry("done", "Done", "${edit.count} selected", icon = R.drawable.ic_check)
            SEARCH -> ListEntry("search", "Search channels", words.ifEmpty { null }, icon = R.drawable.ic_search)
            LIST -> ListEntry("list", "Show", if (words.isEmpty()) source.name else null)
            HEADING -> if (source.picks.isEmpty()) ListEntry("none", if (words.isEmpty()) "No channels yet. Search, or show another list." else "Nothing found for $words", kind = ListEntry.Kind.NOTE)
            else ListEntry("heading", if (words.isEmpty()) source.name else "Results", kind = ListEntry.Kind.HEADING)
            else -> source.picks[index - FIRST_PICK].let { tick(it.key.toString(), it.label, it.key in edit, it.note) }
        }

        override fun onClick(index: Int) {
            when (index) {
                DONE -> done()
                SEARCH -> SidePanel.prompt(activity, "Search channels", words, done = "Search") { find(it.trim()) }
                LIST -> panel.openSub("Show channels of", wide = true) { chooseList(this) }
                in FIRST_PICK until size -> {
                    edit.toggle(source.picks[index - FIRST_PICK].key)
                    panel.changed(DONE)
                    panel.changed(index)
                }
            }
        }

        private fun find(typed: String) {
            if (typed.isEmpty()) return list(start.source)
            val from = panel.session
            read({
                val names = start.playlists.associate { it.id to it.name }
                search.channels(typed, limit, MOST_FOUND).map { h ->
                    // Two playlists may each have a channel of this name: where each is says which.
                    val at = start.groups[h.key.playlistId]?.firstOrNull { it.id == h.groupId }?.name
                    Pick(h.key, h.name, listOfNotNull(names[h.key.playlistId], at).joinToString(" · "))
                }
            }) { found ->
                if (!panel.isOpen || panel.session != from) return@read
                words = typed
                list(Source("", found), keepWords = true)
            }
        }

        private fun list(s: Source, keepWords: Boolean = false) {
            source = s
            if (!keepWords) words = ""
            panel.refresh()
            panel.focusEntry(if (s.picks.isEmpty()) SEARCH else FIRST_PICK)
        }

        /** Another list to tick from: the group's own channels, or a playlist's groups. */
        private fun chooseList(p: SidePanel) {
            val lists = ArrayList<Pair<String, GuideScope?>>()
            lists += IN_GROUP to null
            val heads = HashMap<Int, String>()
            for (pl in start.playlists) {
                heads[lists.size] = pl.name
                lists += pl.name to null
                lists += GroupColumn.ALL_CHANNELS to GuideScope.AllChannels(pl.id)
                start.groups[pl.id].orEmpty().mapTo(lists) { it.name to GuideScope.Group(pl.id, it.id) }
            }
            p.longList(object : LongList {
                override val size: Int get() = lists.size
                override fun entry(index: Int): ListEntry = heads[index]?.let { ListEntry("h$index", it, kind = ListEntry.Kind.HEADING) } ?: ListEntry("l$index", lists[index].first)
                override fun onClick(index: Int) {
                    val (name, scope) = lists[index]
                    val from = p.session
                    if (scope == null) { p.back(); list(start.members); return }
                    // Only into this window's own: it may be closed, or left, while a long list is read.
                    read({ channelsOf(scope, limit).map(::pick) }) { picks ->
                        if (!p.isOpen || p.session != from) return@read
                        p.back()
                        list(Source(name, picks))
                    }
                }
            })
        }

        private fun done() {
            stored = true
            if (edit.changed) edit.result().let { members -> store({ db.setSavedMembers(group.id, members) }) { panel.refresh() } }
            if (closes) panel.close() else panel.back()
        }

        /** Back with channels ticked or unticked: kept or not, as the viewer says. */
        private fun leaving(): Boolean {
            if (stored || !edit.changed) return false
            FireDialog.ask(activity, "Keep your changes to ${group.name}?", listOf<Pair<String, () -> Unit>>(
                "Save" to { done() },
                "Don't save" to { stored = true; panel.back() },
            ), fromPanel = true)
            return true
        }
    }

    // ---- Channel groups ---------------------------------------------------------------------------------------------

    private fun openManage(id: String?, onClose: () -> Unit) {
        val group = id?.let { g -> groups.firstOrNull { it.id == g } }
        if (group != null) panel.open(group.name, onClose) { manageOne(this, group.id) } else panel.open(TITLE, onClose) { manageAll(this) }
    }

    /** From a settings window: Channel groups over it. */
    fun openOver() = panel.session.let { from -> load(from) { panel.openSub(TITLE) { manageAll(this) } } }

    /** From a playlist's Manage groups: Assign channels to group over it. */
    fun assignOver(playlistId: String) = panel.session.let { from ->
        load(from) { panel.openSub(ASSIGN) { chooseGroup(this, Ask.Assign(playlistId, null, null)) } }
    }

    private fun manageAll(p: SidePanel): Unit = with(p) {
        header("Groups")
        if (groups.isEmpty()) message("No groups. Create one, then add channels to it from the guide.")
        for (g in groups) row(g.name, countText(g.id)) { openSub(g.name) { manageOne(this, g.id) } }
        iconRow("Create group", R.drawable.ic_add) { create { refresh() } }
        // The group Sports' recent channels come from: the same one again, whatever it was called.
        if (groups.none { it.id == SavedGroup.SPORTS }) row("Restore the Sports group") {
            val name = SavedGroups.SPORTS_NAME.takeIf { SavedGroups.refusal(groups, it) == null } ?: "Sports channels"
            store({ db.saveGroup(SavedGroup(SavedGroup.SPORTS, name)) }) { refresh() }
        }
        reorderRow(this)
    }

    private fun reorderRow(p: SidePanel) {
        val ready = groups.size > 1
        val row = p.row("Reorder groups", if (ready) null else "Needs 2 groups") {
            if (groups.size < 2) return@row
            val r = Reorder(groups)
            val save = LatestSave<List<String>>(LiveDb.writes) { ids -> db.setSavedOrder(ids); stored() }
            p.openSub("Reorder groups", wide = true) {
                reorderList(this, r, LiveSettings.REORDER_NOTE, "", { it.name }, { it.id }) { order ->
                    groups = order
                    save.submit(order.map { it.id })
                }
            }
        }
        if (!ready) p.dim(row)
    }

    private fun manageOne(p: SidePanel, id: String): Unit = with(p) {
        val g = groups.firstOrNull { it.id == id } ?: return@with message("This group was deleted.")
        setTitle(g.name)
        row("Assign channels", countText(id)) { openChannels(g, Ask.Assign(null, null, null, into = id), first = false) }
        val several = (counts[id] ?: 0) > 1
        val order = row("Reorder channels", if (several) null else "Needs 2 channels") { if (several) reorderChannels(id) }
        if (!several) dim(order)
        row("Rename") {
            askName("Group's name", g.name, id) { name -> store({ db.saveGroup(g.copy(name = name)) }) { refresh() } }
        }
        row("Delete group") {
            // Focus starts on the safe answer, so a double press doesn't delete.
            FireDialog.ask(activity, "Delete ${g.name}? Its channels and Favorites stay as they are.", listOf<Pair<String, () -> Unit>>(
                "Delete" to { store({ db.deleteGroup(id) }) { if (hasParent) back() else close() } },
                "Keep it" to {},
            ), focus = 1, fromPanel = true)
        }
    }

    private fun reorderChannels(id: String) {
        val from = panel.session
        read({ db.channels(GuideScope.Saved(id)) to db.savedMembers(id) }) { (channels, stored) ->
            if (!panel.isOpen || panel.session != from) return@read
            val r = Reorder(channels)
            val unseen = stored - channels.mapTo(HashSet()) { it.key }
            val save = LatestSave<List<ChannelKey>>(LiveDb.writes) { keys -> db.setSavedMembers(id, keys); stored() }
            panel.openSub("Reorder channels", wide = true) {
                // Members not listed just now stay in the group, after the others.
                reorderList(this, r, LiveSettings.REORDER_NOTE, "No channels in this group yet.", { it.name }, { it.key.toString() }) { order -> save.submit(order.map { it.key } + unseen) }
            }
        }
    }

    companion object {
        /**
         * A channel's small window after its star: Add to Group, then the windows that assign many channels at once, to
         * Favorites ([favorites]) and to a group. The channel is [key], in its playlist's [groupId].
         */
        fun channelButtons(key: ChannelKey, name: String, groupId: String?, favorites: () -> Unit, groups: (Ask) -> Unit): List<HoldPopup.Button> = listOf(
            HoldPopup.Button("Add to Group", R.drawable.ic_add) { groups(Ask.Add(key, name)) },
            HoldPopup.Button("Assign favorites", R.drawable.ic_playlist_add, onClick = favorites),
            HoldPopup.Button(ASSIGN, R.drawable.ic_playlist_add) { groups(Ask.Assign(key.playlistId, groupId, key)) },
        )

        /** The settings windows' row, and the window it opens. */
        const val TITLE = "Channel groups"
        const val ASSIGN = "Assign channels to group"
        private const val IN_GROUP = "In this group"
        /** The channel window's rows before its channels. */
        private const val DONE = 0
        private const val SEARCH = 1
        private const val LIST = 2
        private const val HEADING = 3
        private const val FIRST_PICK = 4
        /** Channels a search lists at most: more words narrow it down. */
        private const val MOST_FOUND = 200
    }
}
