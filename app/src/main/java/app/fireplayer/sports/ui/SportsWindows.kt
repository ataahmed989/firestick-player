package app.fireplayer.sports.ui

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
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
import app.fireplayer.sports.Team
import app.fireplayer.sports.logos.LogoStore
import app.fireplayer.shell.Tokens
import app.fireplayer.titles.TitleStatus
import app.fireplayer.ui.FireDialog
import app.fireplayer.ui.ListEntry
import app.fireplayer.ui.LongList
import app.fireplayer.ui.SettingsPanels
import app.fireplayer.ui.SidePanel
import app.fireplayer.vod.Page
import app.fireplayer.vod.data.PageRows
import app.fireplayer.vod.data.RowSettings
import app.fireplayer.vod.data.Services
import app.fireplayer.vod.data.Sports
import app.fireplayer.vod.data.VodRepositories

/**
 * The windows where a profile chooses its Sports, in the shared settings window (Settings › Sports, and the page's own
 * button): the competitions shown, the teams and players it follows, its rows, whose channels Recent Sports Channels has,
 * the games Home shows, and where Sports is opened from (a card among Home's streaming services, a shortcut on the rail);
 * and the team and league logos on this TV, which are every profile's. The first visit's choosing is the first two of
 * them, and then the logos while there are none. Every change is kept at once, so Back is always safe. [placed]: its
 * card or its shortcut changed; [grouped]: the guide's groups did. [busy]: playback struggles.
 */
class SportsWindows(
    private val activity: Activity,
    private val panel: SidePanel,
    private val placed: () -> Unit,
    private val grouped: () -> Unit,
    private val busy: () -> Boolean,
) {

    /** What to open: the first visit's choosing, whom to follow, or everything. */
    enum class Ask { START, TEAMS, SETTINGS }

    private val hub = SportsHub.get(activity)
    private val prefs = Prefs(activity)
    private val main = Handler(Looper.getMainLooper())
    /** The team list being read, and the search under way, for the window that's open. */
    private var reading: SportsFeed.Ask? = null
    private var finding: SportsFeed.Ask? = null
    /** The viewer's channel groups; null until they're read. */
    private var groups: List<SavedGroup>? = null
    private var logos = LogoStore.Index()
    private val paints by lazy { SportsPaints(Tokens(activity), activity.resources.displayMetrics.scaledDensity) }
    /** Home's own rows, which its card is in; null when they couldn't be read. */
    private val rowSettings by lazy { runCatching { VodRepositories.repository(activity).rowSettings }.getOrNull() }

    private val choice: SportsChoice get() = hub.choice

    fun open(ask: Ask, onClose: () -> Unit) {
        val closed = {
            reading?.cancel()
            reading = null
            finding?.cancel()
            finding = null
            onClose()
        }
        when (ask) {
            Ask.START -> {
                panel.open("Choose your sports", closed, wide = true) { competitions(this, first = true) }
                // On the first competition: the button above it is for when they're chosen.
                if (choice.leagues.isEmpty()) panel.focusEntry(League.DEFAULT_ORDER[0].key)
            }
            Ask.TEAMS -> panel.open(FOLLOW, closed, wide = true) { sports(this) }
            Ask.SETTINGS -> {
                panel.open(TITLE, closed) { all(this) }
                readGroups()
            }
        }
        LogoImport.read(activity, ::now)
    }

    /** From a settings window: Sports over it. */
    fun openOver() {
        panel.openSub(TITLE) { all(this) }
        readGroups()
        LogoImport.read(activity, ::now)
    }

    /**
     * The viewer's channel groups, one of which the window in front names: read behind the screen, after what's being
     * written. The window doesn't wait for them, for a playlist's update can take a while.
     */
    private fun readGroups() {
        val window = panel.session
        LiveDb.writes.execute {
            val all = LiveDb.get(activity).savedGroups()
            main.post {
                groups = all
                // One opened from it meanwhile stays as it is: back from there, it's drawn again with them.
                if (!activity.isDestroyed && panel.isOpen && panel.session == window) panel.refresh()
            }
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
        row(ROWS, SportsRows.order(c).count { it !in c.hidden }.let { if (it == 1) "1 row" else "$it rows" }) { openSub(ROWS, wide = true) { rows(this) } }
        groupRow(this)
        row(LOGOS, if (logos.size == 0) "None" else many(logos.size)) { openSub(LOGOS) { logos(this) } }
        rowSettings?.let { home(this, it) }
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

    /** The games Home has: its row, which is also among Home's in Settings › Rows, and which ones it shows. */
    private fun home(p: SidePanel, rows: RowSettings): Unit = with(p) {
        header("${HomeGames.TITLE} on Home")
        val on = rows.entries(Page.HOME).any { it.on && it.spec.key == PageRows.GAMES }
        row(ON_HOME, SettingsPanels.onOff(on)) {
            rows.setOn(Page.HOME, PageRows.GAMES, !on)
            refresh()
        }
        if (!on) return
        choice(HomeGames.FROM, HomeGames.FROMS, if (choice.homeMine) 1 else 0) { i -> hub.change { it.copy(homeMine = i == 1) } }
        choice(HomeGames.SHOW, HomeGames.SHOWS, if (choice.homeLive) 1 else 0) { i -> hub.change { it.copy(homeLive = i == 1) } }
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
                else leagues[index - head].let { l -> tick(l.key, l.label, l in choice.leagues, of = Entry(l)) }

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

    private fun tick(key: String, label: String, on: Boolean, value: String? = null, of: Entry? = null) =
        ListEntry(key, label, value, icon = if (on) R.drawable.ic_box_checked else R.drawable.ic_box, chosen = on, lead = of?.let(::crest))

    /** [e]'s logo before its name, or its letters as its pages have them; nothing while there are no logos at all. */
    private fun crest(e: Entry): ((Context) -> View)? = if (logos.size == 0) null else { c -> CrestView(c, e, paints) }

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
                in Int.MIN_VALUE until 0 -> ListEntry("done", if (logos.size == 0) "Next: team & league logos" else "Done", icon = R.drawable.ic_check)
                in 0 until own -> if (i == 0) ListEntry("following", "Following", kind = ListEntry.Kind.HEADING) else followed[i - 1].let { e ->
                    tick("e|" + e.key, if (e.team == null) everything(e.league) else e.team.name, choice.follows(e), if (e.team == null) null else e.league.label, of = e)
                }
                own -> ListEntry("find", if (own == 0) "Choose from" else "Add from", kind = ListEntry.Kind.HEADING)
                else -> leagues[i - own - 1].let { l -> ListEntry(l.key, l.label, choice.follows.count { it.league == l }.takeIf { it > 0 }?.toString(), lead = crest(Entry(l))) }
            }

            override fun onClick(index: Int) {
                val i = index - head
                when {
                    i < 0 -> if (logos.size == 0) p.openSub(LOGOS) { first(this) } else p.close()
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
    private fun teams(p: SidePanel, league: League) = show(p, object : Teams(p, league) {
        override fun whole() = tick("whole", everything(league), league in choice.whole, of = Entry(league))

        override fun row(e: Entry, t: Team) = tick(t.key, t.name, t.key in choice.keys, of = e)

        override fun chosen(e: Entry, index: Int) {
            follow(e)
            p.changed(index)
        }
    })

    private fun show(p: SidePanel, list: Teams) {
        p.openSub(list.league.label, wide = true) { longList(list) }
        list.read()
    }

    /** [league] itself and then all in it, as the feed lists them, with a search above those. */
    private abstract inner class Teams(private val p: SidePanel, val league: League) : LongList {
        abstract fun whole(): ListEntry
        abstract fun row(e: Entry, t: Team): ListEntry
        /** OK on one of them: what its row says may have changed. */
        abstract fun chosen(e: Entry, index: Int)

        private val picks = TeamPicks(league)
        private val who = if (league.tennis) "players" else if (league.countries) "countries" else "teams"

        /** The list kept from last time at once, a newer one when it comes; only into this window. */
        fun read() {
            val from = p.session
            reading?.cancel()
            reading = hub.feed.teams(league) { teams, _ -> if (p.isOpen && p.session == from && picks.listed(teams)) p.refresh() }
        }

        private fun find(words: String) {
            val from = p.session
            finding?.cancel()
            finding = if (!picks.search(words)) null else hub.feed.search(league, picks.words) { players ->
                if (!p.isOpen || p.session != from) return@search
                // Nobody was there to go to, and the viewer still waits at the search.
                val waiting = picks.shown.isEmpty() && p.focusedEntry == SEARCH
                picks.found(players)
                p.refresh()
                if (waiting && picks.shown.isNotEmpty()) p.focusEntry(FIRST)
            }
            p.refresh()
            p.focusEntry(if (picks.shown.isEmpty()) SEARCH else FIRST)
        }

        override val size: Int get() = FIRST + picks.shown.size

        override fun entry(index: Int): ListEntry = when (index) {
            0 -> whole()
            SEARCH -> ListEntry("search", "Search $who", picks.words.ifEmpty { null }, icon = R.drawable.ic_search, dimmed = !picks.canSearch)
            2 -> when (picks.line) {
                TeamPicks.Line.LOADING -> note("Loading $who…")
                TeamPicks.Line.FAILED -> ListEntry("again", "Couldn't load the $who. Try again")
                TeamPicks.Line.ALL -> ListEntry("heading", who.replaceFirstChar { it.uppercase() }, kind = ListEntry.Kind.HEADING)
                TeamPicks.Line.SEARCHING -> note("Searching…")
                TeamPicks.Line.SEARCH_FAILED -> ListEntry("again", "Couldn't search the $who. Try again")
                TeamPicks.Line.RESULTS -> ListEntry("heading", "Results", kind = ListEntry.Kind.HEADING)
                TeamPicks.Line.NOTHING -> note("Nothing found for ${picks.words}")
            }
            else -> picks.shown[index - FIRST].let { t -> row(Entry(league, t), t) }
        }

        private fun note(text: String) = ListEntry("note", text, kind = ListEntry.Kind.NOTE)

        override fun onClick(index: Int) {
            when (index) {
                0 -> chosen(Entry(league), index)
                SEARCH -> if (picks.canSearch) SidePanel.prompt(activity, "Search $who", picks.words, done = "Search", onDone = ::find)
                2 -> when (picks.line) {
                    TeamPicks.Line.FAILED -> {
                        picks.again()
                        p.refresh()
                        read()
                    }
                    TeamPicks.Line.SEARCH_FAILED -> find(picks.words)
                    else -> {}
                }
                else -> picks.shown.getOrNull(index - FIRST)?.let { chosen(Entry(league, it), index) }
            }
        }
    }

    // ---- Team and league logos -----------------------------------------------------------------------------------------------

    /** What's on this TV, to send more or take some away. */
    private fun logos(p: SidePanel): Unit = with(p) {
        row(LogoImport.IMPORT) { import(this) {} }
        row("One team or league") { openSub("One team or league", wide = true) { logoOf(this, null) } }
        val pack = logos.pack.size
        val own = logos.own.size
        if (pack > 0) row("Remove imported pack", many(pack)) {
            remove("Remove the imported pack?" + if (own > 0) " Logos you sent one at a time stay." else "") { LogoStore.Index(own = it.own) }
        }
        if (own > 0) row("Remove logos sent one at a time", many(own)) {
            remove("Remove the logos you sent one at a time?" + if (pack > 0) " The pack's stay." else "") { LogoStore.Index(pack = it.pack) }
        }
        message(if (logos.size == 0) "Teams are shown by their letters until you send their logos. Files stay on this TV. ${LogoPage.RIGHTS}" else LogoPage.RIGHTS)
    }

    private fun many(n: Int): String = if (n == 1) "1 logo" else "${TitleStatus.count(n)} logos"

    /** The last step of the first visit's choosing, while there are no logos. */
    private fun first(p: SidePanel): Unit = with(p) {
        row(LogoImport.IMPORT) { import(this) { if (logos.size > 0) close() } }
        row("Skip") { close() }
        message("Sports can show your own team and league logos. Without them, teams are shown by their letters. You can do this any time in Settings › Sports.")
        message(LogoPage.RIGHTS)
    }

    /** A pack, or one logo whose owner is said as it comes. [after]: that's done, or wasn't. */
    private fun import(p: SidePanel, after: () -> Unit) {
        val from = p.session
        LogoImport(activity, null, busy, ::now, one = { picture ->
            p.openSub("Whose logo is it?", wide = true) {
                logoOf(this) { e ->
                    LogoImport(activity, e, busy, { index ->
                        // Back to the window it was all opened from.
                        while (p.hasParent && p.session != from) p.back()
                        now(index)
                    }, closed = { if (p.session == from) after() }).confirm(picture)
                }
            }
        }, closed = after).open()
    }

    /** The logos on this TV are [index]: what's in the window follows. */
    private fun now(index: LogoStore.Index) {
        val none = logos.size == 0 && index.size == 0
        logos = index
        if (!none && panel.isOpen) panel.refresh()
    }

    /** Whose: a competition, then itself or a team in it. [sent]: takes the one chosen; null: the logos there are, to change. */
    private fun logoOf(p: SidePanel, sent: ((Entry) -> Unit)?) {
        val leagues = League.DEFAULT_ORDER.sortedBy { it !in choice.leagues }
        val take = sent ?: ::logo
        p.longList(object : LongList {
            override val size: Int get() = leagues.size

            override fun entry(index: Int): ListEntry = leagues[index].let { ListEntry(it.key, it.label, lead = crest(Entry(it))) }

            override fun onClick(index: Int) {
                val l = leagues[index]
                // Its players have none.
                if (l.tennis) take(Entry(l)) else show(p, object : Teams(p, l) {
                    override fun whole() = marked("whole", "${l.label} itself", Entry(l))
                    override fun row(e: Entry, t: Team) = marked(t.key, t.name, e)
                    override fun chosen(e: Entry, index: Int) = take(e)
                })
            }
        })
    }

    private fun marked(key: String, label: String, e: Entry): ListEntry {
        val whose = Crests.of(e)
        val said = when {
            whose == null || logos.size == 0 -> null
            whose.own in logos.own -> "Sent on its own"
            logos.mark(whose) == null -> "No logo"
            else -> null
        }
        return ListEntry(key, label, said, lead = crest(e))
    }

    private fun logo(e: Entry) {
        val whose = Crests.of(e) ?: return
        val send = { LogoImport(activity, e, busy, ::now).open() }
        if (logos.mark(whose) == null) return send()
        FireDialog.ask(activity, e.team?.name ?: e.name, listOf("Replace from phone" to send, "Remove logo" to { change { it.without(whose) } }), fromPanel = true)
    }

    private fun remove(question: String, change: (LogoStore.Index) -> LogoStore.Index) {
        FireDialog.ask(activity, question, listOf("Remove" to { change(change) }, "Keep" to {}), focus = 1, fromPanel = true)
    }

    private fun change(change: (LogoStore.Index) -> LogoStore.Index) = LogoImport.change(activity, change) { index, why ->
        if (index != null) now(index) else FireDialog.ask(activity, why, emptyList(), fromPanel = true)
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
        val groups = groups
        if (groups == null) {
            p.row(GROUP, "", enabled = false) {}
            return
        }
        val own = groups.any { it.id == SavedGroup.SPORTS }
        val at = groups.indexOfFirst { it.id == choice.group }
        p.choice(GROUP, groups.map { it.name } + if (own) emptyList() else listOf("Restore the Sports group"), at, valueText = groups.getOrNull(at)?.name ?: "No group") { i ->
            val g = groups.getOrNull(i) ?: restored(groups)
            hub.change { it.copy(group = g.id) }
        }
    }

    private fun restored(all: List<SavedGroup>): SavedGroup {
        val name = SavedGroups.SPORTS_NAME.takeIf { SavedGroups.refusal(all, it) == null } ?: "Sports channels"
        val g = SavedGroup(SavedGroup.SPORTS, name)
        groups = all + g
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
        private const val ROWS = "Rows"
        private const val GROUP = "Recent channels from"
        private const val ON_HOME = "Show on Home"
        const val SHORTCUT = "Shortcut on the rail"
        private val PLACES = listOf("Most recent", "First", "Second")
        const val CARD = "Card in Streaming Services"
        private const val LOGOS = "Team & League Logos"

        /** Every row of the window, as the settings' list names them ([app.fireplayer.ui.SettingsCategory.SPORTS]). */
        val SETTINGS = listOf(COMPETITIONS, FOLLOW, ROWS, GROUP, LOGOS, ON_HOME, HomeGames.FROM, HomeGames.SHOW, CARD, SHORTCUT)
        /** The team window's search and its rows before its teams, and the rows window's before its rows. */
        private const val SEARCH = 1
        private const val FIRST = 3
        private const val ROWS_FIRST = 2
    }
}
