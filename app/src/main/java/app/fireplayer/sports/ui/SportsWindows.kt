package app.fireplayer.sports.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import app.fireplayer.R
import app.fireplayer.data.Prefs
import app.fireplayer.live.LiveDb
import app.fireplayer.live.SavedGroup
import app.fireplayer.live.SavedGroups
import app.fireplayer.live.ui.LiveSettings
import app.fireplayer.live.ui.Reorder
import app.fireplayer.live.ui.reorderList
import app.fireplayer.sports.Entry
import app.fireplayer.sports.Espn
import app.fireplayer.sports.League
import app.fireplayer.sports.SportsChoice
import app.fireplayer.sports.SportsFeed
import app.fireplayer.sports.SportsHub
import app.fireplayer.sports.SportsRows
import app.fireplayer.sports.SportsText
import app.fireplayer.sports.Team
import app.fireplayer.ui.ListEntry
import app.fireplayer.ui.LongList
import app.fireplayer.ui.SettingsPanels
import app.fireplayer.ui.SidePanel
import app.fireplayer.vod.data.Services
import app.fireplayer.vod.data.Sports
import app.fireplayer.vod.data.VodRepositories

/**
 * The windows where a profile chooses its Sports, in the shared settings window: the competitions shown, the teams and
 * players it follows, its rows, whose channels Recent Sports Channels has, and where Sports is opened from (a card among
 * Home's streaming services, a shortcut on the rail). The first visit's choosing is the first two of them. Every change
 * is kept at once, so Back is always safe. [placed]: its card or its shortcut changed.
 */
class SportsWindows(private val activity: Activity, private val panel: SidePanel, private val placed: () -> Unit, /** The guide's groups changed. */ private val grouped: () -> Unit) {

    /** What to open: the first visit's choosing, whom to follow, or everything. */
    enum class Ask { START, TEAMS, SETTINGS }

    private val hub = SportsHub.get(activity)
    private val prefs = Prefs(activity)
    private val main = Handler(Looper.getMainLooper())
    /** The team list being read, for the window that's open. */
    private var reading: SportsFeed.Ask? = null
    private var groups: List<SavedGroup> = emptyList()
    /** Home's own rows, which its card is in; null when they couldn't be read. */
    private val rowSettings by lazy { runCatching { VodRepositories.repository(activity).rowSettings }.getOrNull() }

    private val choice: SportsChoice get() = hub.choice

    fun open(ask: Ask, onClose: () -> Unit) {
        val closed = {
            reading?.cancel()
            reading = null
            onClose()
        }
        when (ask) {
            Ask.START -> {
                panel.open("Choose your sports", closed, wide = true) { competitions(this, first = true) }
                // On the first competition: the button above it is for when they're chosen.
                if (choice.leagues.isEmpty()) panel.focusEntry(League.DEFAULT_ORDER[0].key)
            }
            Ask.TEAMS -> panel.open(FOLLOW, closed, wide = true) { sports(this) }
            Ask.SETTINGS -> load { panel.open(TITLE, closed) { all(this) } }
        }
    }

    /** From a settings window: Sports over it. */
    fun openOver() = panel.session.let { from -> load { if (panel.isOpen && panel.session == from) panel.openSub(TITLE) { all(this) } } }

    /** The viewer's channel groups first, read behind the screen: one of them is named in the window. */
    private fun load(then: () -> Unit) = LiveDb.writes.execute {
        val all = LiveDb.get(activity).savedGroups()
        main.post {
            groups = all
            if (!activity.isDestroyed) then()
        }
    }

    private fun count(n: Int, none: String): String = if (n == 0) none else "$n chosen"

    // ---- Everything -------------------------------------------------------------------------------------------------------

    private fun all(p: SidePanel): Unit = with(p) {
        val c = choice
        header("Your sports")
        row(COMPETITIONS, count(c.leagues.size, "None")) { openSub(COMPETITIONS, wide = true) { competitions(this, first = false) } }
        row(FOLLOW, count(c.follows.size + c.whole.size, "None")) { openSub(FOLLOW, wide = true) { sports(this) } }
        header("Sports page")
        row("Rows", SportsRows.order(c).count { it !in c.hidden }.let { if (it == 1) "1 row" else "$it rows" }) { openSub("Rows", wide = true) { rows(this) } }
        groupRow(this)
        header("Open Sports from")
        rowSettings?.let { rows ->
            row(CARD, SettingsPanels.onOff(rows.sportsCard != null), twoLines = true) {
                rows.showSportsCard(rows.sportsCard == null)
                placed()
                refresh()
            }
        }
        shortcut(this)
        message(Espn.CREDIT)
    }

    /**
     * Its shortcut on the rail, as Settings › Rows › Service shortcuts has it: pinned to the first or (with another
     * pinned) the second, or there when it's one of the pages opened last. Without its card it keeps the first.
     */
    private fun shortcut(p: SidePanel) {
        val stored = Services.shortcuts(prefs.pinnedServices)
        if (!prefs.sportsCard) {
            p.row(SHORTCUT, PLACES[1], enabled = false) {}
            p.message(Services.lockedNote(stored))
            return
        }
        val on = prefs.serviceShortcuts
        val at = stored.indexOf(Sports) + 1
        val places = if ((stored - Sports).isEmpty()) PLACES.take(2) else PLACES
        p.choice(SHORTCUT, places, if (on) at else -1, valueText = if (on) places[at] else "Off") { i ->
            prefs.pinnedServices = Services.encode(if (i == 0) stored - Sports else Services.pin(stored, i - 1, Sports))
            prefs.serviceShortcuts = true
            placed()
        }
    }

    // ---- Competitions -----------------------------------------------------------------------------------------------------

    /** The seventeen, each ticked while it's shown. [first]: on the way to choosing teams, with a button to go on. */
    private fun competitions(p: SidePanel, first: Boolean) {
        val leagues = League.DEFAULT_ORDER
        val head = if (first) 1 else 0
        p.longList(object : LongList {
            override val size: Int get() = head + leagues.size

            override fun entry(index: Int): ListEntry =
                if (index < head) ListEntry("next", if (choice.leagues.isEmpty()) "Skip" else "Next: teams and players", count(choice.leagues.size, "None chosen"), icon = R.drawable.ic_check)
                else leagues[index - head].let { l -> tick(l.key, l.label, l in choice.leagues) }

            override fun onClick(index: Int) {
                if (index < head) return next()
                val l = leagues[index - head]
                hub.change { it.show(l, l !in it.leagues) }
                p.changed(index)
                if (first) p.changed(0)
            }

            private fun next() {
                if (choice.leagues.isEmpty()) p.close() else p.openSub(FOLLOW, wide = true) { sports(this, last = true) }
            }
        })
    }

    private fun tick(key: String, label: String, on: Boolean, value: String? = null) =
        ListEntry(key, label, value, icon = if (on) R.drawable.ic_box_checked else R.drawable.ic_box, chosen = on)

    // ---- Teams and players --------------------------------------------------------------------------------------------------

    /** Who's followed, to stop following with a press, and the competitions to find others in. [last]: ends the choosing. */
    private fun sports(p: SidePanel, last: Boolean = false) {
        // Those shown first: the others' teams can be followed too.
        val leagues = League.DEFAULT_ORDER.sortedBy { it !in choice.leagues }
        // They stay in the list while it's open, unticked: a slip is put right with another press.
        val followed = choice.whole.map { Entry(it) } + choice.follows
        val head = if (last) 1 else 0
        val own = if (followed.isEmpty()) 0 else followed.size + 1
        p.longList(object : LongList {
            override val size: Int get() = head + own + 1 + leagues.size

            override fun entry(index: Int): ListEntry = when (val i = index - head) {
                in Int.MIN_VALUE until 0 -> ListEntry("done", "Done", icon = R.drawable.ic_check)
                in 0 until own -> if (i == 0) ListEntry("following", "Following", kind = ListEntry.Kind.HEADING) else followed[i - 1].let { e ->
                    tick("e|" + e.key, if (e.team == null) everything(e.league) else e.team.name, choice.follows(e), if (e.team == null) null else e.league.label)
                }
                own -> ListEntry("find", if (own == 0) "Choose from" else "Add from", kind = ListEntry.Kind.HEADING)
                else -> leagues[i - own - 1].let { l -> ListEntry(l.key, l.label, choice.follows.count { it.league == l }.takeIf { it > 0 }?.toString()) }
            }

            override fun onClick(index: Int) {
                val i = index - head
                when {
                    i < 0 -> p.close()
                    i in 1 until own -> {
                        follow(followed[i - 1])
                        p.changed(index)
                    }
                    i > own -> teams(p, leagues[i - own - 1])
                }
            }
        })
    }

    private fun everything(l: League): String = if (l.tennis) "All men's singles" else "All ${l.label} games"

    private fun follow(e: Entry) = hub.change { it.follow(e, !it.follows(e)) }

    /** [league]'s teams or players, each ticked while it's followed; above them the whole competition, and a search. */
    private fun teams(p: SidePanel, league: League) {
        val list = Teams(p, league)
        p.openSub(league.label, wide = true) { longList(list) }
        list.read()
    }

    private inner class Teams(private val p: SidePanel, private val league: League) : LongList {
        private var all: List<Team>? = null
        private var failed = false
        private var words = ""
        private var shown: List<Team> = emptyList()
        private val who = if (league.tennis) "players" else if (league.countries) "countries" else "teams"

        /** The list kept from last time at once, a newer one when it comes; only into this window. */
        fun read() {
            val from = p.session
            reading?.cancel()
            reading = hub.feed.teams(league) { teams, _ ->
                if (!p.isOpen || p.session != from) return@teams
                if (teams == null) {
                    if (all != null) return@teams
                    failed = true
                } else {
                    failed = false
                    if (teams == all) return@teams
                    all = teams
                    pick()
                }
                p.refresh()
            }
        }

        private fun pick() {
            val wanted = SportsText.words(words)
            shown = all.orEmpty().filter { t ->
                val name = SportsText.words("${t.name} ${t.short} ${t.abbr}")
                wanted.all { w -> name.any { it.startsWith(w) } }
            }
        }

        override val size: Int get() = FIRST + shown.size

        override fun entry(index: Int): ListEntry = when (index) {
            0 -> tick("whole", everything(league), league in choice.whole)
            1 -> ListEntry("search", "Search $who", words.ifEmpty { null }, icon = R.drawable.ic_search, dimmed = all == null)
            2 -> when {
                failed -> ListEntry("again", "Couldn't load the $who. Try again")
                all == null -> ListEntry("note", "Loading $who…", kind = ListEntry.Kind.NOTE)
                shown.isEmpty() -> ListEntry("note", "Nothing found for $words", kind = ListEntry.Kind.NOTE)
                else -> ListEntry("heading", if (words.isEmpty()) who.replaceFirstChar { it.uppercase() } else "Results", kind = ListEntry.Kind.HEADING)
            }
            else -> shown[index - FIRST].let { t -> tick(t.key, t.name, t.key in choice.keys) }
        }

        override fun onClick(index: Int) {
            when (index) {
                0 -> {
                    follow(Entry(league))
                    p.changed(0)
                }
                1 -> if (all != null) SidePanel.prompt(activity, "Search $who", words, done = "Search") { typed ->
                    words = typed.trim()
                    pick()
                    p.refresh()
                    p.focusEntry(if (shown.isEmpty()) 1 else FIRST)
                }
                2 -> if (failed) {
                    failed = false
                    p.refresh()
                    read()
                }
                else -> shown.getOrNull(index - FIRST)?.let { t ->
                    follow(Entry(league, t))
                    p.changed(index)
                }
            }
        }
    }

    // ---- The page's rows ----------------------------------------------------------------------------------------------------

    private fun rows(p: SidePanel) {
        p.longList(object : LongList {
            private val ids: List<String> get() = SportsRows.order(choice)

            override val size: Int get() = ROWS_FIRST + ids.size

            override fun entry(index: Int): ListEntry = when (index) {
                0 -> ListEntry("reorder", "Reorder rows", "${ids.size} rows")
                1 -> ListEntry("show", "Hide or show", kind = ListEntry.Kind.HEADING)
                else -> ids[index - ROWS_FIRST].let { ListEntry("r|$it", SportsRows.name(it), SettingsPanels.onOff(it !in choice.hidden), sub = true) }
            }

            override fun onClick(index: Int) {
                if (index == 0) return reorder(p)
                val id = ids.getOrNull(index - ROWS_FIRST) ?: return
                hub.change { it.hide(id, id !in it.hidden) }
                p.changed(index)
            }
        })
    }

    private fun reorder(p: SidePanel) {
        val r = Reorder(SportsRows.order(choice))
        p.openSub("Reorder rows", wide = true) {
            reorderList(this, r, LiveSettings.REORDER_NOTE, "", { if (it in choice.hidden) "${SportsRows.name(it)} · Off" else SportsRows.name(it) }, { it }) { order ->
                hub.change { it.copy(order = order) }
            }
        }
    }

    // ---- Recent Sports Channels' group --------------------------------------------------------------------------------------

    /**
     * The saved channel group Recent Sports Channels is of: any of the viewer's. Deleted, the row has no channels until
     * another is chosen here, or Sports' own comes back, for its channels to be put in anew.
     */
    private fun groupRow(p: SidePanel) {
        val own = groups.any { it.id == SavedGroup.SPORTS }
        val at = groups.indexOfFirst { it.id == choice.group }
        p.choice("Recent channels from", groups.map { it.name } + if (own) emptyList() else listOf("Restore the Sports group"), at, valueText = groups.getOrNull(at)?.name ?: "No group") { i ->
            val g = groups.getOrNull(i) ?: restored()
            hub.change { it.copy(group = g.id) }
        }
    }

    private fun restored(): SavedGroup {
        val name = SavedGroups.SPORTS_NAME.takeIf { SavedGroups.refusal(groups, it) == null } ?: "Sports channels"
        val g = SavedGroup(SavedGroup.SPORTS, name)
        groups = groups + g
        LiveDb.writes.execute {
            LiveDb.get(activity).saveGroup(g)
            main.post { grouped() }
        }
        return g
    }

    companion object {
        const val TITLE = "Sports"
        private const val COMPETITIONS = "Competitions"
        private const val FOLLOW = "Teams and players"
        const val SHORTCUT = "Shortcut on the rail"
        private val PLACES = listOf("Most recent", "First", "Second")
        const val CARD = "Card in Streaming Services"
        /** The team window's rows before its teams, and the rows window's before its rows. */
        private const val FIRST = 3
        private const val ROWS_FIRST = 2
    }
}
