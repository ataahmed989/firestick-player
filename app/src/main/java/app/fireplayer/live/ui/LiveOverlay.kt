package app.fireplayer.live.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.fireplayer.live.Channel
import app.fireplayer.live.ChannelGroup
import app.fireplayer.live.ChannelKey
import app.fireplayer.live.GuideScope
import app.fireplayer.live.Playlist
import app.fireplayer.live.Programme
import app.fireplayer.live.SavedGroup
import app.fireplayer.live.ui.OverlayRules.Level
import app.fireplayer.shell.Tokens
import app.fireplayer.ui.Glass
import app.fireplayer.ui.GlassStyle
import app.fireplayer.ui.SwapFade
import app.fireplayer.vod.ui.VodSizes
import java.util.Date

/**
 * The channel list over the picture (the user's TiviMate photos 2 and 4): full screen's Left, and Multiview's way to
 * pick a channel. Its columns ([OverlayList]) are the guide's own rows on see-through glass (solid dark in Classic),
 * the picture playing full size behind them:
 *
 * - Full screen, Left: the playing channel's group (the list Channel ▲ / ▼ moves through), the playing channel
 *   selected; beside it the focused channel's programmes under its logo and name, and the programme on now's details
 *   at the top right. Left again: every playlist with its groups, as the guide's groups column lists them (the same
 *   list, [GroupColumn]: All playlists, with every playlist's Favorites and All channels, then each playlist; a
 *   heading opens and folds), the channels beside them (the programmes go). Right steps back towards the picture,
 *   Back closes it all. OK on a channel plays it, whichever playlist it's in (the list stays, for browsing on); OK on
 *   the one playing closes the list. OK on a group: its channels. A channel launched from Search's or a game's list
 *   opens on that list instead ([LaunchList]), the groups one step to the left as always.
 * - Picking for Multiview: the groups and the channels beside them, "Search" at the groups' top ([Listener.onSearch]).
 *
 * The rules are [OverlayRules]. Columns move by translation and alpha only, laid out once. A long group or channel name
 * scrolls a moment after the selection rests on it (one copy moved along, as Live TV search's tiles do; nothing laid
 * out). Its lists and listings are read behind the screen ([Io]); nothing runs while it's closed. It never takes
 * Android's focus: the page hands it the keys ([dispatchKey]).
 */
@SuppressLint("ViewConstructor")
class LiveOverlay(context: Context, private val t: Tokens, private val io: Io) : FrameLayout(context) {

    /** Reads for the list, each answered on the main thread. */
    interface Io {
        fun logo(url: String): Logo?
        /**
         * [channel]'s group: the list it plays in (Channel ▲ / ▼'s), else its own group, else its playlist's channels.
         * The list it was launched from ([LaunchList]) is no group: no scope, and its header; never while [picking].
         */
        fun groupOf(channel: Channel, picking: Boolean, then: (GuideScope?, List<Channel>, String?) -> Unit)
        fun channels(scope: GuideScope, then: (List<Channel>) -> Unit)
        /**
         * The guide's groups column: every playlist in the viewer's order, and each one's groups as the guide lists
         * them (the shown ones, in their order); then the viewer's own groups.
         */
        fun column(then: (List<Playlist>, Map<String, List<ChannelGroup>>, List<SavedGroup>) -> Unit)
        /** Which playlists are open: the guide's column's own, so the two show the same. */
        fun folds(): GroupColumn.Folds
        /** A playlist was opened or folded here. */
        fun foldsChanged()
        fun programmes(channels: List<Channel>, from: Long, to: Long, then: (Map<ChannelKey, List<Programme>>) -> Unit)
    }

    interface Listener {
        /** OK on [channel], listed in [scope]. */
        fun onChannel(channel: Channel, scope: GuideScope?)
        /** OK on Search (picking only). */
        fun onSearch() {}
        /** Its keys closed it (Back, or Right from the channels in full screen); not [close]. */
        fun onClosed()
    }

    var isOpen = false
        private set

    /** Open to pick a channel for Multiview (no programmes; Search at the groups' top). */
    var picking = false
        private set

    var level = Level.CLOSED
        private set

    /** The channel playing (or, picking, the picture the pick is for): marked in the list. */
    var playingKey: ChannelKey?
        get() = channelsCol.playingKey
        set(v) {
            if (channelsCol.playingKey == v) return
            channelsCol.playingKey = v
            // The ▶ came to or left the row whose name is scrolling: its window is measured again with the ▶'s room,
            // so the name never runs under it.
            if (marqueeCol === channelsCol) {
                stopMarquee()
                scheduleMarquee()
            }
        }

    private var listener: Listener? = null
    /** The guide's list the groups column shows ([GroupColumn]): the playlists, their groups, which are open. */
    private var colPlaylists: List<Playlist> = emptyList()
    private var colGroups: Map<String, List<ChannelGroup>> = emptyMap()
    private var colSaved: List<SavedGroup> = emptyList()
    private var folds = GroupColumn.Folds()
    private var entries: List<OverlayRules.Entry> = emptyList()
    /** The list the channels column shows (null: none yet, or the one the channel was launched from, [launched]). */
    private var shownScope: GuideScope? = null
    /** The header of the launch's list while the channels column shows it. */
    private var launched: String? = null
    /** Where the groups' selection starts beside a launch's list: the playing channel's own group. */
    private var home: GuideScope? = null
    /** The search page is over the list: it waits, hidden. */
    private var searching = false
    private var serial = 0
    private var listSerial = 0
    private var backDown = false
    private val press = PressHold(ViewConfiguration.getLongPressTimeout().toLong())

    private val groupsW = t.dp(LiveWidths.OV_GROUPS_W)
    private val channelsW = t.dp(LiveWidths.OV_CHANNELS_W)
    private val programmesW = t.dp(LiveWidths.OV_PROGRAMMES_W)

    private val groupsCol = OverlayList(context, t, OverlayList.Kind.GROUPS)
    private val channelsCol = OverlayList(context, t, OverlayList.Kind.CHANNELS)
    private val programmesCol = OverlayList(context, t, OverlayList.Kind.PROGRAMMES)

    // The focused programme's details (photo 4's top right): one line each, fixed sizes, so new words only redraw them.
    private val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val detailTitle = t.label(context, LiveWidths.OV_DETAILS_TITLE_SP, t.semibold).apply {
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
    }
    private val detailTime = t.label(context, LiveWidths.OV_DETAILS_SP).apply { isSingleLine = true }
    private val detailBar = ProgressLine(context, t)
    private val detailLeft = t.label(context, LiveWidths.OV_DETAILS_SP, color = t.textMuted).apply { isSingleLine = true }
    private val detailDesc = t.label(context, LiveWidths.OV_DETAILS_SP, color = t.textMuted).apply {
        setLines(LiveWidths.OV_DETAILS_LINES)
        ellipsize = TextUtils.TruncateAt.END
    }
    private val timeFormat = DateFormat.getTimeFormat(context)

    /** The programme read for each row's channel (on now when read; looked at again by [tick]). */
    private val nowMap = HashMap<ChannelKey, Programme>()
    private val nowAsked = HashSet<ChannelKey>()
    /** Programme lists of channels focused lately. */
    private val kept = object : LinkedHashMap<ChannelKey, List<Programme>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ChannelKey, List<Programme>>?): Boolean = size > LiveWidths.OV_KEPT_LISTS
    }

    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)
    private val box = RectF()

    /** The window the whole name moves in, over the selected row's name ([NameMarquee], the guide's too). */
    private val marqueeLine = NameMarquee(context, t)
    private var marqueeCol: OverlayList? = null
    private val marqueeStart: Runnable = Runnable { startMarquee() }

    init {
        visibility = GONE
        clipChildren = true
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val logo: (String) -> Logo? = { io.logo(it) }
        for (c in listOf(groupsCol, channelsCol, programmesCol)) c.logo = logo
        channelsCol.nowOf = { nowMap[it] }
        addView(programmesCol, LayoutParams(programmesW, ViewGroup.LayoutParams.MATCH_PARENT).apply { leftMargin = channelsW })
        addView(channelsCol, LayoutParams(channelsW, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(groupsCol, LayoutParams(groupsW, ViewGroup.LayoutParams.MATCH_PARENT))
        buildDetails()
        addView(details, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = channelsW + programmesW + t.dp(LiveWidths.OV_DETAILS_GAP)
            rightMargin = t.dp(LiveWidths.GAP)
            topMargin = t.dp(LiveWidths.OV_DETAILS_GAP)
        })
        addView(marqueeLine, marqueeLine.params())
        applyLook()
    }

    private fun buildDetails() {
        val pad = t.dp(LiveWidths.OV_DETAILS_PAD)
        details.setPadding(pad, pad, pad, pad)
        details.addView(detailTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(detailTime, LinearLayout.LayoutParams(t.dp(LiveWidths.OV_DETAILS_TIME_W), ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(detailBar, LinearLayout.LayoutParams(t.dp(LiveWidths.OV_DETAILS_BAR_W), t.dp(LiveWidths.OV_DETAILS_BAR_H)))
            addView(detailLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = t.dp(LiveWidths.OV_GAP) })
        }
        details.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = t.dp(LiveWidths.OV_DETAILS_LINE_GAP)
        })
        details.addView(detailDesc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = t.dp(LiveWidths.OV_DETAILS_LINE_GAP)
        })
    }

    /** The look: see-through glass over the picture, or solid dark (Classic). */
    fun applyLook() {
        val glass = Glass.on
        groupsCol.glass = glass
        channelsCol.glass = glass
        programmesCol.glass = glass
        groupsCol.setBackgroundColor(if (glass) LiveWidths.OV_TINT_GROUPS else LiveWidths.OV_CLASSIC_GROUPS)
        channelsCol.setBackgroundColor(if (glass) LiveWidths.OV_TINT_CHANNELS else LiveWidths.OV_CLASSIC_CHANNELS)
        programmesCol.setBackgroundColor(if (glass) LiveWidths.OV_TINT_PROGRAMMES else LiveWidths.OV_CLASSIC_PROGRAMMES)
        details.background = GradientDrawable().apply {
            setColor(if (glass) LiveWidths.OV_DETAILS_TINT else LiveWidths.OV_DETAILS_CLASSIC)
            cornerRadius = t.dpf(LiveWidths.OV_DETAILS_RADIUS)
            if (glass) setStroke(GlassStyle.hairlinePx(t.density).toInt().coerceAtLeast(1), GlassStyle.HAIRLINE)
        }
    }

    /** A logo landed: the rows showing it draw it. */
    fun logosChanged() {
        if (!isOpen) return
        channelsCol.invalidate()
        programmesCol.invalidate()
    }

    // ---- Opening and closing ---------------------------------------------------------------------------------------

    /**
     * Opens on [channel]'s group in [playlist] ([picking]: for Multiview, the groups first, Search at their top),
     * [channel] selected and marked.
     */
    fun open(channel: Channel, playlist: Playlist, picking: Boolean, listener: Listener) {
        if (isOpen) close(animate = false)
        val s = ++serial
        ++listSerial
        isOpen = true
        searching = false
        backDown = false
        press.cancel()
        this.listener = listener
        this.picking = picking
        level = OverlayRules.opening(picking)
        shownScope = null
        launched = null
        nowMap.clear()
        nowAsked.clear()
        playingKey = channel.key
        // Until the guide's list is read: the playing channel's playlist alone (open or folded as the guide has it; the
        // group shown opens it, [selectGroup]).
        colPlaylists = listOf(playlist)
        colGroups = emptyMap()
        colSaved = emptyList()
        folds = io.folds()
        val start = GuideScope.AllChannels(playlist.id)
        home = channel.groupId?.let { GuideScope.Group(playlist.id, it) } ?: start
        listGroups(start)
        channelsCol.setHeader(playlist.name)
        channelsCol.setEmptyText(LOADING)
        channelsCol.setChannels(emptyList(), -1)
        programmesCol.setHeadChannel(channel, playlist.name)
        programmesCol.setEmptyText("")
        programmesCol.setProgrammes(emptyList(), -1)
        showDetails()
        io.column { playlists, groups, own ->
            if (s != serial) return@column
            colPlaylists = playlists
            colGroups = groups
            colSaved = own
            // As the guide's column starts: the playlist holding the group shown is open.
            if (folds.starting(playlists, shownScope)) io.foldsChanged()
            listGroups(shownScope ?: launched?.let { home } ?: start)
            shownScope?.let { channelsCol.setHeader(headerOf(it)) }
        }
        val ls = listSerial
        io.groupOf(channel, picking) { scope, list, header ->
            // A group picked meanwhile wins.
            if (s != serial || ls != listSerial || shownScope != null) return@groupOf
            // The groups' selection moves to it below: a group's name scrolling goes (showList asks again).
            if (marqueeCol === groupsCol) stopMarquee()
            showList(scope, list, channel.key, header)
            if (scope != null) selectGroup(scope)
        }
        visibility = VISIBLE
        layoutLevel(animate = false)
        animate().cancel()
        alpha = 0f
        translationX = -t.dpf(LiveWidths.OV_ENTER_DX.toFloat())
        animate().alpha(1f).translationX(0f).setDuration(LiveWidths.OV_SLIDE_MS).setInterpolator(ease).withLayer().withEndAction(null).start()
        removeCallbacks(tick)
        postDelayed(tick, LiveWidths.OV_TICK_MS)
        // The group may have been answered at once (the list Channel ▲ / ▼ move through): layoutLevel has just stopped
        // the scroll it asked for, so the selected long name is asked to scroll again here.
        scheduleMarquee()
    }

    /** Closes (fading away with [animate]); nothing more is read or answered. */
    fun close(animate: Boolean = true) {
        if (!isOpen) {
            // Still fading away: gone at once.
            if (!animate && visibility != GONE) {
                animate().cancel()
                hideNow.run()
            }
            return
        }
        isOpen = false
        searching = false
        level = Level.CLOSED
        ++serial
        ++listSerial
        listener = null
        backDown = false
        press.cancel()
        stopMarquee()
        removeCallbacks(preview)
        removeCallbacks(readProgrammes)
        removeCallbacks(tick)
        groupsCol.settle()
        channelsCol.settle()
        animate().cancel()
        if (animate && isShown) {
            animate().alpha(0f).translationX(-t.dpf(LiveWidths.OV_ENTER_DX.toFloat())).setDuration(LiveWidths.OV_SLIDE_MS)
                .setInterpolator(ease).withLayer().withEndAction(hideNow).start()
        } else {
            hideNow.run()
        }
    }

    /** Gone, and what it held let go of (a list of thousands of channels, the listings). */
    private val hideNow = Runnable {
        if (isOpen) return@Runnable
        visibility = GONE
        alpha = 1f
        translationX = 0f
        channelsCol.setChannels(emptyList(), -1)
        programmesCol.setProgrammes(emptyList(), -1)
        nowMap.clear()
        nowAsked.clear()
        kept.clear()
        shownScope = null
        launched = null
        colPlaylists = emptyList()
        colGroups = emptyMap()
        colSaved = emptyList()
        entries = emptyList()
        groupsCol.setGroups(emptyList(), emptyList(), -1)
    }

    /** Its keys closed it: the one who opened it hears of it. */
    private fun closeByKey() {
        val l = listener
        close()
        l?.onClosed()
    }

    /** The search page opens over it: it waits, hidden, as it is. */
    fun hideForSearch() {
        if (!isOpen) return
        searching = true
        press.cancel()
        backDown = false
        stopMarquee()
        removeCallbacks(preview)
        removeCallbacks(readProgrammes)
        visibility = INVISIBLE
    }

    /** Back from the search page: the list as it was. */
    fun showAfterSearch() {
        if (!isOpen || !searching) return
        searching = false
        visibility = VISIBLE
        scheduleMarquee()
    }

    fun release() {
        close(animate = false)
        removeCallbacks(tick)
    }

    // ---- Keys ------------------------------------------------------------------------------------------------------

    /** Every key while it's open; true when used. Keys it has no use for are left to the page. */
    fun dispatchKey(event: KeyEvent): Boolean {
        if (!isOpen || searching) return false
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        when (code) {
            KeyEvent.KEYCODE_BACK -> {
                if (down) {
                    if (event.repeatCount == 0) backDown = true
                } else if (backDown) {
                    backDown = false
                    closeByKey()
                }
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (down) {
                press.cancel()
                move(code == KeyEvent.KEYCODE_DPAD_DOWN, event.repeatCount > 0)
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) {
                press.cancel()
                if (event.repeatCount == 0) left()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) {
                press.cancel()
                if (event.repeatCount == 0) right()
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> when (event.action) {
                // Held, it does nothing (a short press acts on its release).
                KeyEvent.ACTION_DOWN -> press.down(event.repeatCount, event.isLongPress, event.eventTime - event.downTime)
                KeyEvent.ACTION_UP -> if (press.up(event.isCanceled)) ok()
            }
            else -> return false
        }
        return true
    }

    private fun activeCol(): OverlayList = if (level == Level.GROUPS) groupsCol else channelsCol

    private fun move(down: Boolean, held: Boolean) {
        val col = activeCol()
        val to = OverlayRules.step(col.focus, col.count, down, held)
        if (to < 0 || to == col.focus) return
        stopMarquee()
        col.moveTo(to, held)
        if (level == Level.GROUPS) {
            removeCallbacks(preview)
            postDelayed(preview, LiveWidths.OV_PREVIEW_MS)
        } else {
            askNow()
            channelFocused()
        }
        scheduleMarquee()
    }

    private fun left() {
        val next = OverlayRules.left(level)
        if (next == level) {
            // In the groups already: an open playlist folds, as in the guide's column.
            val e = entries.getOrNull(groupsCol.focus)
            if (level == Level.GROUPS && OverlayRules.leftFolds(e)) fold(e)
            return
        }
        selectGroup(shownScope ?: home)
        leftAt = groupsCol.focus
        setLevel(next)
    }

    /** The groups' row Left came to from a launch's list: Right from it goes back to that list, not into the group. */
    private var leftAt = -1

    private fun right() {
        when (OverlayRules.right(level, picking)) {
            Level.CLOSED -> closeByKey()
            Level.CHANNELS -> if (level == Level.GROUPS) {
                val e = entries.getOrNull(groupsCol.focus)
                if (launched != null && groupsCol.focus == leftAt) enter(null)
                else if (OverlayRules.rightFolds(e)) fold(e) else enter(e?.scope ?: shownScope)
            }
            Level.GROUPS -> Unit
        }
    }

    private fun ok() {
        if (level == Level.GROUPS) {
            val e = entries.getOrNull(groupsCol.focus) ?: return
            when (OverlayRules.okOnGroupRow(e)) {
                OverlayRules.GroupOk.SEARCH -> listener?.onSearch()
                OverlayRules.GroupOk.FOLD -> fold(e)
                OverlayRules.GroupOk.ENTER -> enter(e.scope)
            }
            return
        }
        val ch = channelsCol.channels.getOrNull(channelsCol.focus) ?: return
        listener?.onChannel(ch, shownScope)
    }

    /**
     * The groups' rows made again from the guide's list (it was read, or a playlist opened or folded), the selection
     * on [select]'s row ([OverlayRules.rowOf]) or, with [row], on that one with [first] kept on top.
     */
    private fun listGroups(select: GuideScope?, row: Int = -1, first: Int = -1) {
        // The rows are made again: a name scrolling over one of them goes (it starts again on the new row).
        val scrolling = marqueeCol === groupsCol
        if (scrolling) stopMarquee()
        entries = OverlayRules.entries(picking, GroupColumn.items(colPlaylists, colGroups, folds, colSaved))
        groupsCol.setHeader(OverlayRules.groupsHeader(colPlaylists.map { it.name }))
        groupsCol.setGroups(entries.map { it.label }, entries.map { it.row }, if (row >= 0) row else OverlayRules.rowOf(entries, select), first)
        markGroups(shownScope)
        if (scrolling || level == Level.GROUPS) scheduleMarquee()
    }

    /** Blue in the groups: [scope]'s row and the playlist holding it (the guide's column's marks). */
    private fun markGroups(scope: GuideScope?) {
        groupsCol.mark = OverlayRules.markOf(entries, scope)
        groupsCol.markHead = OverlayRules.headMarkOf(entries, scope)
    }

    /**
     * The groups' selection onto [scope]'s row; its heading (its playlist, or All playlists) opens first if it was
     * folded (the guide's rule).
     */
    private fun selectGroup(scope: GuideScope?) {
        val key = scope?.let { GroupColumn.foldOf(it) }
        if (key != null && folds.open(key)) {
            io.foldsChanged()
            listGroups(scope)
        } else {
            groupsCol.place(OverlayRules.rowOf(entries, scope))
        }
    }

    /**
     * OK on a heading (a playlist, or All playlists): it opens or folds, the selection staying on it and the rows above
     * it where they are.
     */
    private fun fold(head: OverlayRules.Entry?) {
        val id = head?.foldKey ?: return
        removeCallbacks(preview)
        val row = groupsCol.focus
        val first = groupsCol.firstRow
        folds.toggle(id)
        io.foldsChanged()
        listGroups(null, row, first)
    }

    private fun playlistName(channel: Channel?): String {
        val id = channel?.playlistId ?: return ""
        return colPlaylists.firstOrNull { it.id == id }?.name.orEmpty()
    }

    /** [scope]'s channels, the selection in them ([OverlayRules.okOnGroup]). */
    private fun enter(scope: GuideScope?) {
        removeCallbacks(preview)
        if (scope != null && scope != shownScope) load(scope)
        setLevel(OverlayRules.okOnGroup())
    }

    private fun setLevel(next: Level) {
        if (next == level) return
        level = next
        layoutLevel(animate = true)
        if (level == Level.CHANNELS) {
            askNow()
            channelFocused()
        } else {
            removeCallbacks(readProgrammes)
        }
        scheduleMarquee()
    }

    /** The columns where [level] puts them: the groups at the edge or away, the channels beside them, the programmes. */
    private fun layoutLevel(animate: Boolean) {
        stopMarquee()
        val gw = groupsW.toFloat()
        val showGroups = OverlayRules.showsGroups(level)
        val showProgrammes = OverlayRules.showsProgrammes(level, picking)
        groupsCol.active = level == Level.GROUPS
        channelsCol.active = level == Level.CHANNELS
        slide(groupsCol, if (showGroups) 0f else -gw, showGroups, animate, hideGroups)
        slide(channelsCol, OverlayRules.channelsX(level, gw), true, animate, null)
        slide(programmesCol, if (showProgrammes) 0f else gw, showProgrammes, animate, hideProgrammes)
        slide(details, if (showProgrammes) 0f else gw, showProgrammes, animate, hideDetails)
    }

    private val hideGroups = Runnable { if (!OverlayRules.showsGroups(level)) groupsCol.visibility = INVISIBLE }
    private val hideProgrammes = Runnable { if (!OverlayRules.showsProgrammes(level, picking)) programmesCol.visibility = INVISIBLE }
    private val hideDetails = Runnable { if (!OverlayRules.showsProgrammes(level, picking)) details.visibility = INVISIBLE }

    /** [v] to [x] (translation), shown or fading away ([hide] once it's gone); at once unless [animate]. */
    private fun slide(v: View, x: Float, shown: Boolean, animate: Boolean, hide: Runnable?) {
        v.animate().cancel()
        val alpha = if (shown) 1f else 0f
        if (!animate) {
            v.translationX = x
            v.alpha = alpha
            v.visibility = if (shown) VISIBLE else INVISIBLE
            return
        }
        if (shown && v.visibility != VISIBLE) {
            v.alpha = 0f
            v.visibility = VISIBLE
        }
        val a = v.animate().translationX(x).alpha(alpha).setDuration(LiveWidths.OV_SLIDE_MS).setInterpolator(ease)
        if (v.alpha != alpha) a.withLayer()
        a.withEndAction(if (shown) null else hide)
        a.start()
    }

    // ---- What the columns show -------------------------------------------------------------------------------------

    /** After the selection rests on a group: its channels beside it, as the guide's groups column previews them. */
    private val preview = Runnable {
        if (!isOpen || searching || level != Level.GROUPS) return@Runnable
        entries.getOrNull(groupsCol.focus)?.scope?.let { if (it != shownScope) load(it) }
    }

    private fun load(scope: GuideScope) {
        val s = ++listSerial
        markGroups(scope)
        io.channels(scope) { list ->
            if (s != listSerial || !isOpen) return@channels
            showList(scope, list, playingKey)
        }
    }

    /** [list] in the channels column: [scope]'s, or (none) the one the channel was launched from, called [header]. */
    private fun showList(scope: GuideScope?, list: List<Channel>, focus: ChannelKey?, header: String? = null) {
        // The channel rows are made again: a name scrolling over the old one goes (scheduled again below). A group's
        // name scrolling beside them carries on undisturbed.
        val restart = marqueeCol !== groupsCol
        if (marqueeCol === channelsCol) stopMarquee()
        shownScope = scope
        launched = header.takeIf { scope == null }
        channelsCol.setHeader(if (scope != null) headerOf(scope) else header.orEmpty())
        channelsCol.setEmptyText(if (scope != null) OverlayRules.emptyText(scope) else OverlayRules.NO_CHANNELS)
        channelsCol.setChannels(list, OverlayRules.focusIn(list, focus) { it.key })
        markGroups(scope)
        askNow()
        if (level == Level.CHANNELS) channelFocused()
        if (restart) scheduleMarquee()
    }

    /** "Playlist · group", as the column's header: the playlist the group shown is in. */
    private fun headerOf(scope: GuideScope): String = GroupColumn.header(colPlaylists, colGroups, scope, colSaved)

    /** The programme on now for the rows on screen and those round them, read once per channel (and when it ends). */
    private fun askNow() {
        val list = channelsCol.channels
        if (list.isEmpty()) return
        val vis = channelsCol.visibleRows()
        val from = (channelsCol.firstRow - LiveWidths.OV_NOW_AROUND).coerceAtLeast(0)
        val to = minOf(list.size, channelsCol.firstRow + vis + LiveWidths.OV_NOW_AROUND)
        var need: ArrayList<Channel>? = null
        for (i in from until to) {
            val ch = list[i]
            if (nowAsked.add(ch.key)) (need ?: ArrayList<Channel>().also { need = it }).add(ch)
        }
        val asked = need ?: return
        val s = serial
        val now = System.currentTimeMillis()
        io.programmes(asked, now, now + 1) { map ->
            if (s != serial) return@programmes
            for (ch in asked) map[ch.key]?.firstOrNull { it.isOn(now) }?.let { nowMap[ch.key] = it }
            channelsCol.programmesChanged()
            if (level == Level.CHANNELS) showDetails()
        }
    }

    private fun focusedChannel(): Channel? = channelsCol.channels.getOrNull(channelsCol.focus)

    /** The selection rests on a channel: its header and details now, its programmes once it has rested a moment. */
    private fun channelFocused() {
        removeCallbacks(readProgrammes)
        if (picking) return
        val ch = focusedChannel()
        programmesCol.setHeadChannel(ch, playlistName(ch))
        val list = ch?.let { kept[it.key] }
        if (list != null) {
            showProgrammes(list)
        } else {
            programmesCol.setEmptyText("")
            programmesCol.setProgrammes(emptyList(), -1)
            if (ch != null) postDelayed(readProgrammes, LiveWidths.OV_PROGRAMMES_AFTER_MS)
        }
        showDetails()
    }

    private val readProgrammes = Runnable {
        if (!isOpen || picking || searching || level != Level.CHANNELS) return@Runnable
        val ch = focusedChannel() ?: return@Runnable
        val s = serial
        val now = System.currentTimeMillis()
        io.programmes(listOf(ch), now - LiveWidths.OV_PROGRAMMES_BEFORE_MS, now + LiveWidths.OV_PROGRAMMES_AHEAD_MS) { map ->
            if (s != serial) return@programmes
            val list = map[ch.key].orEmpty()
            kept[ch.key] = list
            if (focusedChannel()?.key == ch.key && level == Level.CHANNELS) {
                showProgrammes(list)
                showDetails()
            }
        }
    }

    private fun showProgrammes(list: List<Programme>) {
        val now = System.currentTimeMillis()
        programmesCol.setEmptyText(if (list.isEmpty()) NO_INFO else "")
        programmesCol.setProgrammes(list, OverlayRules.onNow(list.size, now, { list[it].start }, { list[it].stop }))
    }

    /**
     * The focused channel's programme on now, at the top right: title, times, progress, minutes left, description.
     * Another programme's words crossfade in ([SwapFade]; a held key's are swapped at once); the minutes and the
     * progress line moving on in the same programme just change.
     */
    private fun showDetails() {
        if (picking) return
        val ch = focusedChannel()
        val now = System.currentTimeMillis()
        val p = ch?.let { c -> nowMap[c.key]?.takeIf { it.isOn(now) } ?: kept[c.key]?.firstOrNull { it.isOn(now) } }
        val title = if (p == null) (if (ch == null) "" else NO_INFO) else p.title.ifEmpty { ch.name }
        val time = if (p == null) "" else "${timeFormat.format(Date(p.start))} – ${timeFormat.format(Date(p.stop))}"
        val desc = p?.description.orEmpty()
        val changed = title != dTitle || time != dTime || desc != dDesc
        dTitle = title
        dTime = time
        dDesc = desc
        dLeft = if (p == null) "" else "${OverlayRules.minutesLeft(p.stop, now)} min"
        dBar = p != null
        dFraction = if (p == null) 0f else OverlayRules.progress(p.start, p.stop, now)
        if (changed) detailFade.change(android.os.SystemClock.uptimeMillis(), isShown) else detailFade.refresh()
    }

    /** The details' words as last asked for ([showDetails]); [putDetails] shows them. */
    private var dTitle = ""
    private var dTime = ""
    private var dLeft = ""
    private var dDesc = ""
    private var dBar = false
    private var dFraction = 0f
    private val detailFade = SwapFade(arrayOf(detailTitle, detailTime, detailBar, detailLeft, detailDesc), floatArrayOf(1f, 1f, 1f, 1f, 1f)) { putDetails() }

    private fun putDetails() {
        setText(detailTitle, dTitle)
        setText(detailTime, dTime)
        setText(detailLeft, dLeft)
        setText(detailDesc, dDesc)
        // Hidden by its strength (never by its visibility: the line beside it keeps its place).
        detailFade.setBase(DETAIL_BAR, if (dBar) 1f else 0f)
        if (dBar) detailBar.fraction = dFraction
    }

    private fun setText(v: TextView, text: String) {
        if (v.text.toString() != text) v.text = text
    }

    /** Every [LiveWidths.OV_TICK_MS] while open: programmes that ended are read again, the progress lines move on. */
    private val tick = object : Runnable {
        override fun run() {
            if (!isOpen) return
            postDelayed(this, LiveWidths.OV_TICK_MS)
            if (searching) return
            val now = System.currentTimeMillis()
            val ended = nowMap.entries.filter { it.value.stop <= now }.map { it.key }
            for (k in ended) {
                nowMap.remove(k)
                nowAsked.remove(k)
            }
            askNow()
            channelsCol.programmesChanged()
            if (level == Level.CHANNELS && !picking) {
                focusedChannel()?.let { ch -> kept[ch.key]?.let { showProgrammes(it) } }
                showDetails()
            }
        }
    }

    // ---- A long name scrolling (Live TV search's marquee: one copy moved along, nothing laid out) ------------------

    private fun scheduleMarquee() {
        removeCallbacks(marqueeStart)
        if (isOpen && !searching) postDelayed(marqueeStart, VodSizes.LIVE_MARQUEE_DELAY_MS)
    }

    /** The selected name, when it doesn't fit: one pass to its end, a pause, back to its start, again while selected. */
    private fun startMarquee() {
        stopMarquee()
        if (!isOpen || searching) return
        val col = activeCol()
        val row = col.focus
        if (row < 0 || !col.active || col.kind == OverlayList.Kind.PROGRAMMES) return
        val name = col.fullName(row)
        col.nameBox(row, box)
        val scrolls = marqueeLine.start(
            name, col.namePaint.textSize, col.nameFace(row), t.accentOnLight,
            col.left + col.translationX + box.left, col.top + col.translationY + box.top, box.width(), box.height(),
        )
        if (!scrolls) return
        col.marqueeRow = row
        marqueeCol = col
    }

    private fun stopMarquee() {
        removeCallbacks(marqueeStart)
        marqueeLine.stop()
        marqueeCol?.marqueeRow = -1
        marqueeCol = null
    }

    override fun onDetachedFromWindow() {
        stopMarquee()
        removeCallbacks(preview)
        removeCallbacks(readProgrammes)
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private companion object {
        /** The progress line's place among the details' fading views. */
        const val DETAIL_BAR = 2
        const val LOADING = "Loading…"
        const val NO_INFO = "No information"
    }
}
