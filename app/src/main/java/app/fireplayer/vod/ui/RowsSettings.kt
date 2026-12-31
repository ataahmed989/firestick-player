package app.fireplayer.vod.ui

import android.app.Activity
import android.view.KeyEvent
import app.fireplayer.R
import app.fireplayer.data.Prefs
import app.fireplayer.live.ui.Reorder
import app.fireplayer.live.ui.reorderList
import app.fireplayer.profiles.Profiles
import app.fireplayer.sports.SportsChoice
import app.fireplayer.sports.SportsHub
import app.fireplayer.sports.ui.HomeGames
import app.fireplayer.ui.FireDialog
import app.fireplayer.ui.ListEntry
import app.fireplayer.ui.LongList
import app.fireplayer.ui.SettingsPanels
import app.fireplayer.ui.SidePanel
import app.fireplayer.vod.Card
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Page
import app.fireplayer.vod.data.DefaultVodRepository
import app.fireplayer.vod.data.PageRows
import app.fireplayer.vod.data.RowEntry
import app.fireplayer.vod.data.RowLayouts
import app.fireplayer.vod.data.RowSettings
import app.fireplayer.vod.data.Service
import app.fireplayer.vod.data.Services
import app.fireplayer.vod.data.VodRepositories

/**
 * Settings › Rows: for Home, Movies and TV Shows, which rows show and in what order. Each page's window is laid out
 * like Manage groups: Order (Reorder rows, the same list as Reorder playlists; Add a row; Reset to default), then
 * Hide or show (a switch per row; rows the viewer added have a button to remove them), and for Home which games its
 * Live & Upcoming has ([Games]). Every change is stored and the page rebuilds its rows at once ([RowSettings]). The
 * Sports page has a window of its own
 * ([app.fireplayer.sports.ui.SportsWindows]). Then Streaming Services (the order of Home's service cards, put in order
 * the same way) and Service shortcuts (whether the rail shows them, and the services pinned there, or Sports).
 */
object RowsSettings {

    /**
     * The Rows window: a row per page, Sports' window ([onSports]; not a kids profile's, which has no Sports), Home's
     * services' order and the rail's service shortcuts ([onRailChanged]).
     */
    fun render(panel: SidePanel, activity: Activity, prefs: Prefs, onSports: (() -> Unit)?, onRailChanged: () -> Unit): Unit = with(panel) {
        val sports = onSports?.takeIf { !Profiles.of(activity).current().kids }
        header("Rows")
        val repo = repository(activity)
        if (repo == null) {
            message("Films & Shows couldn't start, so its rows can't be changed just now.")
        } else {
            for (page in Page.entries) {
                val shown = repo.rowSettings.entries(page).count { it.on }
                row(nameOf(page), if (shown == 1) "1 row" else "$shown rows") {
                    openSub(nameOf(page), wide = true) { renderPage(this, activity, repo, page, sports) }
                }
            }
            sports?.let { row(Services.SPORTS, onClick = it) }
            message("Choose the rows each page shows and their order. A row with nothing in it yet stays hidden on the page; Top 10 This Week needs a TMDB key.")
            header(STREAMING_SERVICES)
            val count = repo.rowSettings.serviceCards().size
            row(REORDER_SERVICES, "$count services") {
                openSub(REORDER_SERVICES, wide = true) { renderServiceOrder(this, repo.rowSettings) }
            }
        }
        shortcuts(panel, activity, prefs, sports != null, onRailChanged)
    }

    // ---- Streaming Services and Service shortcuts --------------------------------------------------------------------

    const val STREAMING_SERVICES = "Streaming Services"
    const val SERVICE_SHORTCUTS = "Service shortcuts"
    private const val REORDER_SERVICES = "Reorder services"
    private const val SHOW_ON_RAIL = "Show streaming services on rail"
    private val SHORTCUT_NAMES = listOf("First shortcut", "Second shortcut")
    private const val MOST_RECENT = "Most recent"

    // Home's services (and Sports' card) being put in order live while their window is open (by its session), as Reorder
    // rows' do.
    private var serviceReorder: Reorder<Card>? = null
    private var serviceSession = -1

    private fun renderServiceOrder(p: SidePanel, rs: RowSettings) {
        val r = serviceReorder?.takeIf { serviceSession == p.session } ?: Reorder(rs.serviceCards()).also {
            serviceReorder = it
            serviceSession = p.session
        }
        reorderList(p, r, SERVICES_NOTE, "There are no services.", name = { it.title.name }, key = { it.title.id }) { order ->
            rs.setServiceCards(order.map { it.title.id })
        }
    }

    /**
     * Service shortcuts: the rail's switch, then a row per shortcut picking the service pinned there (or the most
     * recent). The second is pinned only after the first ([Services.pin]); a service is pinned once. The first can be
     * [sports], on the rail whether the services are or not.
     */
    private fun shortcuts(p: SidePanel, activity: Activity, prefs: Prefs, sports: Boolean, onRailChanged: () -> Unit) = with(p) {
        header(SERVICE_SHORTCUTS)
        val on = prefs.serviceShortcuts
        row(SHOW_ON_RAIL, SettingsPanels.onOff(on), twoLines = true) {
            prefs.serviceShortcuts = !prefs.serviceShortcuts
            onRailChanged()
            refresh()
        }
        val pins = Services.decode(prefs.pinnedServices)
        val first = sports && prefs.sportsPinned
        val shown = Services.railSlots(true, pins, emptyList(), first)
        for ((slot, label) in SHORTCUT_NAMES.withIndex()) {
            // Sports, where it can be, comes after the services.
            val options = listOf(MOST_RECENT) + Service.entries.map { it.label } + if (sports && slot == 0) listOf(Services.SPORTS) else emptyList()
            val here = first && slot == 0
            val pinned = shown.getOrNull(slot)
            val selected = if (here) options.size - 1 else pinned?.let { it.ordinal + 1 } ?: 0
            row(label, options[selected], enabled = on && (first || slot <= pins.size)) {
                FireDialog.choose(activity, label, options, selected, besidePanel = true) { i ->
                    if (i != selected) {
                        val service = Service.entries.getOrNull(i - 1)
                        if (i > Service.entries.size) prefs.sportsPinned = true else {
                            prefs.pinnedServices = Services.encode(if (first) Services.pinBesideSports(pins, slot, service) else Services.pin(pins, slot, service))
                            if (here) prefs.sportsPinned = false
                        }
                        onRailChanged()
                    }
                    refresh()
                }
            }
        }
        message("Pin up to two services to the rail. A shortcut without a pin shows a service page you opened lately, newest first.")
    }

    fun nameOf(page: Page): String = when (page) {
        Page.HOME -> "Home"
        Page.MOVIES -> "Movies"
        Page.SHOWS -> "TV Shows"
    }

    private fun repository(activity: Activity): DefaultVodRepository? = try {
        VodRepositories.repository(activity)
    } catch (e: RuntimeException) {
        null
    }

    // ---- A page's rows ----------------------------------------------------------------------------------------------

    private const val REORDER = 1
    private const val ADD = 2
    private const val RESET = 3
    private const val FIRST_ROW = 5

    private fun renderPage(p: SidePanel, activity: Activity, repo: DefaultVodRepository, page: Page, onSports: (() -> Unit)?) {
        val rs = repo.rowSettings
        val games = onSports?.takeIf { page == Page.HOME }?.let { Games(activity, it) }
        p.longList(object : LongList {
            private val all: List<RowEntry> get() = rs.entries(page)
            private val gamesOn: Boolean get() = all.any { it.on && it.spec.key == PageRows.GAMES }

            override val size: Int get() = FIRST_ROW + all.size + if (games == null) 0 else Games.SIZE

            override fun entry(index: Int): ListEntry = when (index) {
                0 -> ListEntry("orderHeading", "Order", kind = ListEntry.Kind.HEADING)
                REORDER -> all.size.let { n -> ListEntry("reorder", "Reorder rows", if (n > 1) "$n rows" else "Needs 2 rows", dimmed = n < 2) }
                ADD -> ListEntry("add", "Add a row")
                RESET -> rs.isDefault(page).let { same -> ListEntry("reset", "Reset to default", if (same) "In use" else null, dimmed = same) }
                4 -> ListEntry("hideOrShow", "Hide or show", kind = ListEntry.Kind.HEADING)
                else -> all.getOrNull(index - FIRST_ROW)?.let { e ->
                    ListEntry(
                        ROW + e.spec.key, e.spec.label, SettingsPanels.onOff(e.on), sub = true,
                        button = if (e.added) R.drawable.ic_close else null, buttonLabel = if (e.added) "Remove" else "",
                    )
                } ?: games!!.entry(index - FIRST_ROW - all.size, gamesOn)
            }

            override fun onClick(index: Int) {
                when (index) {
                    REORDER -> if (all.size > 1) p.openSub("Reorder rows", wide = true) { renderReorder(this, rs, page) }
                    ADD -> p.openSub("Add a row", wide = true) { renderAdd(this, repo, page) }
                    RESET -> if (!rs.isDefault(page)) {
                        FireDialog.ask(
                            activity, "Put ${nameOf(page)}'s rows back as they came? Rows you added go.",
                            listOf("Reset" to { rs.reset(page); p.refresh() }, "Keep them" to {}),
                            focus = 1, fromPanel = true,
                        )
                    }
                    in FIRST_ROW until size -> {
                        // The row as it is now (it may have been flipped since it was drawn).
                        val e = all.getOrNull(index - FIRST_ROW)
                        if (e == null) {
                            if (gamesOn) games?.onClick(index - FIRST_ROW - all.size) { p.refresh() }
                            return
                        }
                        rs.setOn(page, e.spec.key, !e.on)
                        p.changed(index)
                        p.changed(RESET)
                        if (games != null && e.spec.key == PageRows.GAMES) p.changed(FIRST_ROW + all.size, Games.SIZE)
                    }
                }
            }

            override fun onButton(index: Int) {
                val e = all.getOrNull(index - FIRST_ROW)?.takeIf { it.added } ?: return
                rs.remove(page, e.spec.key)
                p.refresh()
            }

            override fun onKey(index: Int, keyCode: Int, event: KeyEvent): Boolean = false
        })
    }

    /**
     * Under Home's rows: which games its Live & Upcoming has, of the sports and teams chosen in Sports' own window
     * ([onSports]). Dimmed while the row is off.
     */
    private class Games(private val activity: Activity, private val onSports: () -> Unit) {
        private val hub: SportsHub get() = SportsHub.get(activity)
        private val choice: SportsChoice get() = hub.choice

        fun entry(i: Int, on: Boolean): ListEntry = when (i) {
            0 -> ListEntry("gamesHeading", HomeGames.TITLE, kind = ListEntry.Kind.HEADING)
            1 -> ListEntry("gamesSports", "Sports and teams", chosen(), dimmed = !on)
            2 -> ListEntry("gamesFrom", FROM, FROMS[choice.homeMine.at], dimmed = !on)
            3 -> ListEntry("gamesShow", SHOW, SHOWS[choice.homeLive.at], dimmed = !on)
            else -> ListEntry("gamesNote", note(), kind = ListEntry.Kind.NOTE)
        }

        private val Boolean.at: Int get() = if (this) 1 else 0

        private fun chosen(): String {
            val c = choice
            val teams = c.follows.size + c.whole.size
            return listOfNotNull(
                c.leagues.size.takeIf { it > 0 }?.let { if (it == 1) "1 sport" else "$it sports" },
                teams.takeIf { it > 0 }?.let { if (it == 1) "1 team" else "$it teams" },
            ).joinToString(" · ").ifEmpty { "None chosen" }
        }

        private fun note(): String = when {
            choice.homeNeeds.isNotEmpty() -> "Games on now come first. The row is hidden while there are none to show."
            choice.homeMine -> "Follow a team to see its games on Home."
            else -> "Choose your sports to see their games on Home."
        }

        fun onClick(i: Int, changed: () -> Unit) {
            when (i) {
                1 -> onSports()
                2 -> FireDialog.choose(activity, FROM, FROMS, choice.homeMine.at, besidePanel = true) { at ->
                    hub.change { it.copy(homeMine = at == 1) }
                    changed()
                }
                3 -> FireDialog.choose(activity, SHOW, SHOWS, choice.homeLive.at, besidePanel = true) { at ->
                    hub.change { it.copy(homeLive = at == 1) }
                    changed()
                }
            }
        }

        companion object {
            const val SIZE = 5
            private const val FROM = "Games from"
            private const val SHOW = "Show"
            private val FROMS = listOf("All my sports", "My teams only")
            private val SHOWS = listOf("Live and upcoming", "Live only")
        }
    }

    // ---- Reorder rows -----------------------------------------------------------------------------------------------

    // The list being put in order lives while its window is open (by the window's session), so a redraw keeps it.
    private var reorder: Reorder<RowEntry>? = null
    private var reorderSession = -1

    private fun renderReorder(p: SidePanel, rs: RowSettings, page: Page) {
        val r = reorder?.takeIf { reorderSession == p.session } ?: Reorder(rs.entries(page)).also {
            reorder = it
            reorderSession = p.session
        }
        reorderList(
            p, r, REORDER_NOTE, "This page has no rows.",
            name = { e -> if (e.on) e.spec.label else "${e.spec.label} · Off" },
            key = { it.spec.key },
        ) { order -> rs.setOrder(page, order.map { it.spec.key }) }
    }

    // ---- Add a row --------------------------------------------------------------------------------------------------

    private fun renderAdd(p: SidePanel, repo: DefaultVodRepository, page: Page) {
        val rs = repo.rowSettings
        val tmdb = repo.hasTmdbKey()
        val choices = rs.choices(page, tmdb)
        // Under each heading: its rows, and for films and series a genre row picked from Cinemeta's genres.
        val entries = ArrayList<ListEntry>()
        val actions = ArrayList<(() -> Unit)?>()
        fun add(entry: ListEntry, action: (() -> Unit)?) {
            entries += entry
            actions += action
        }
        for (group in listOf(RowLayouts.groupOf(Kind.MOVIE), RowLayouts.groupOf(Kind.SERIES), RowLayouts.BOTH_GROUP)) {
            val kind = Kind.entries.firstOrNull { RowLayouts.groupOf(it) == group }
            val inGroup = choices.filter { it.group == group }
            if (inGroup.isEmpty() && kind == null) continue
            add(ListEntry("h|$group", group, kind = ListEntry.Kind.HEADING), null)
            for (c in inGroup) add(ListEntry(c.key, c.label)) { addRow(p, rs, page, c.key, back = 1) }
            if (kind != null) {
                add(ListEntry("genre|$group", "A genre", "Action, Comedy…")) {
                    p.openSub("${RowLayouts.groupOf(kind)} genres", wide = true) { renderGenres(this, repo, page, kind) }
                }
            }
        }
        if (!tmdb) add(ListEntry("noKey", "Top 10 This Week needs a TMDB key: add yours in Accounts & services.", kind = ListEntry.Kind.NOTE), null)
        p.longList(object : LongList {
            override val size: Int get() = entries.size
            override fun entry(index: Int): ListEntry = entries[index]
            override fun onClick(index: Int) {
                actions.getOrNull(index)?.invoke()
            }
        })
    }

    /** Cinemeta's genres of [kind], as genre rows the page hasn't got; stored list at once, a newer one when it comes. */
    private fun renderGenres(p: SidePanel, repo: DefaultVodRepository, page: Page, kind: Kind) {
        val names = genres[kind]
        if (names == null) {
            p.message("Loading genres…")
            val session = p.session
            repo.genres(kind) { list ->
                // The stored list first (none before Cinemeta was first read), the fresh one after: shown when the window
                // had none to show yet.
                val shownNone = genres[kind].isNullOrEmpty()
                genres[kind] = list
                if (shownNone && p.isOpen && p.session == session) p.refresh()
            }
            return
        }
        val choices = repo.rowSettings.genreChoices(page, kind, names)
        if (choices.isEmpty()) {
            // None read (offline, or not yet): asked again the next time the window opens.
            if (names.isEmpty()) genres.remove(kind)
            p.message("Every genre is on this page already, or Cinemeta's genres couldn't be read. Check the connection.")
            return
        }
        p.longList(object : LongList {
            override val size: Int get() = choices.size
            override fun entry(index: Int): ListEntry = choices[index].let { ListEntry(it.key, it.label) }
            override fun onClick(index: Int) {
                choices.getOrNull(index)?.let { addRow(p, repo.rowSettings, page, it.key, back = 2) }
            }
        })
    }

    /** Cinemeta's genre names, once read (they rarely change; the page's own Genres row reads them again). */
    private val genres = HashMap<Kind, List<String>>()

    /** Adds the row at the end of the page and goes [back] windows, to the page's rows. */
    private fun addRow(p: SidePanel, rs: RowSettings, page: Page, key: String, back: Int) {
        rs.add(page, key)
        repeat(back) { p.back() }
        p.focusEntry(ROW + key)
    }

    private const val ROW = "row|"
    private const val REORDER_NOTE = "Press OK on a row to pick it up, move it with Up and Down, and press OK again to put it down. " +
        "The button beside each moves it to the top. Rows that are off keep their place."
    private const val SERVICES_NOTE = "Press OK on a service to pick it up, move it with Up and Down, and press OK again to put it down. " +
        "The button beside each moves it to the top. Home's cards follow this order."
}
