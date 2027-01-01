package app.fireplayer

import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import app.fireplayer.data.Dimmer
import app.fireplayer.data.GlassShades
import app.fireplayer.data.KeyShare
import app.fireplayer.data.KeyStore
import app.fireplayer.data.Prefs
import app.fireplayer.data.Settings
import app.fireplayer.live.ChannelKey
import app.fireplayer.live.GuideScope
import app.fireplayer.live.LiveLimit
import app.fireplayer.live.LiveSync
import app.fireplayer.live.ui.GroupWindows
import app.fireplayer.live.ui.LaunchList
import app.fireplayer.live.ui.LivePage
import app.fireplayer.live.ui.PipRules
import app.fireplayer.live.ui.LivePicture
import app.fireplayer.live.ui.LiveSettings
import app.fireplayer.playback.PlayerHost
import app.fireplayer.playback.SpareRoom
import app.fireplayer.profiles.ProfileChange
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import app.fireplayer.player.PausedRoom
import app.fireplayer.player.PictureFit
import app.fireplayer.shell.NavRail
import app.fireplayer.shell.ProfilePicker
import app.fireplayer.shell.Tokens
import app.fireplayer.shell.WallpaperView
import app.fireplayer.sports.Game
import app.fireplayer.sports.SportsHub
import app.fireplayer.sports.ui.LogoImport
import app.fireplayer.sports.ui.LogoPictures
import app.fireplayer.sports.ui.SportsPage
import app.fireplayer.sports.ui.SportsTrail
import app.fireplayer.sports.ui.SportsWindows
import app.fireplayer.subs.SubtitlePresets
import app.fireplayer.subs.SubtitleStyler
import app.fireplayer.titles.TitleService
import app.fireplayer.ui.Accent
import app.fireplayer.ui.AccentLook
import app.fireplayer.ui.FireDialog
import app.fireplayer.ui.Glass
import app.fireplayer.ui.ModeRules
import app.fireplayer.ui.PageRow
import app.fireplayer.ui.Perf
import app.fireplayer.ui.ProfileCircle
import app.fireplayer.ui.ProfileWindows
import app.fireplayer.ui.GlassBackdrop
import app.fireplayer.ui.GlassBakes
import app.fireplayer.ui.GlassSource
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.Rows
import app.fireplayer.ui.SettingsCategory
import app.fireplayer.ui.SettingsPanels
import app.fireplayer.ui.SidePanel
import app.fireplayer.vod.ui.SearchKind
import app.fireplayer.vod.ui.SearchRules
import app.fireplayer.update.Updater
import app.fireplayer.vod.PlayHandoff
import app.fireplayer.vod.PlayRequest
import app.fireplayer.vod.Title
import app.fireplayer.vod.play.FilmMode
import app.fireplayer.vod.play.VodLaunch
import app.fireplayer.vod.data.Brand
import app.fireplayer.vod.data.Service
import app.fireplayer.vod.data.VodRepositories
import app.fireplayer.vod.data.Services
import app.fireplayer.vod.data.Shortcut
import app.fireplayer.vod.data.Sports
import app.fireplayer.vod.data.TitleJson
import app.fireplayer.vod.ui.PipHolder
import app.fireplayer.vod.ui.SettingsPip
import app.fireplayer.vod.ui.VodPage
import app.fireplayer.vod.ui.VodPages
import app.fireplayer.vod.ui.VodSizes

/**
 * What opens from the Fire TV home screen: the app shell. A tab rail (one FirePlayer mark; only tabs that work are
 * shown) and its pages: Home, Movies and TV Shows (films and shows, [VodPages]), Live TV (guide, miniature and
 * full-screen player) and Settings: every setting in its category (Playlists & EPG, Live TV, Playback, Remote &
 * skipping, Subtitles & audio, Add-ons, This TV, …), each category its own window, and Open a link, as the old home
 * menu had. It opens on Home (design-brief.md §6.3); Live TV is one press away on the rail.
 *
 * A film or episode started from Home, Movies or TV Shows runs in film mode first ([FilmMode], §6.6): Live TV stops and
 * releases its decoder, and once the player covers this screen its pictures, glass frames and guide data go; coming
 * back shows a snapshot at once while the posters return from the disk cache. In the background for other reasons the
 * same release waits a while.
 *
 * Both looks share this layout, each over its own background (the user's): glass, the blurred beach wallpaper, with
 * every surface the one dark translucent glass of [app.fireplayer.ui.GlassStyle]; classic, the original dark solid
 * surfaces over the dark fog. A glass surface in the page is the tint over what's behind it; a glass window over the
 * page (the settings window, a hold window, a dialog, the widened rail) shows the page behind it softly blurred, from
 * one small shared picture ([pageGlass]) copied when a window appears and when the page under one changes, never while
 * nothing shows it. Full-screen Live TV's glass shows the live picture, as the film player's does ([glassSource]).
 */
class HomeActivity : AppCompatActivity(), GlassSource.Host, LivePage.Host, VodPage.Host, SportsPage.Host {

    private var still: GlassSource? = null
    /** The live picture, blurred, for the full-screen controls' glass (Android 7+); made when first needed. */
    private var film: GlassBackdrop? = null
    private var filmOn = false
    /** When [play] last handed a film to the player (elapsedRealtime ms); cleared once this screen shows again. */
    private var launchedAt = Long.MIN_VALUE / 2
    override val glassSource: GlassSource? get() = if (filmOn) film ?: still else still
    override val stillGlass: app.fireplayer.ui.StillGlass? get() = still as? app.fireplayer.ui.StillGlass
    /** What glass windows over the pages show: the wallpaper and the page behind them, blurred ([PageGlass]). */
    private var behind: app.fireplayer.ui.PageGlass? = null
    override val pageGlass: GlassSource? get() = behind
    private lateinit var shellTokens: Tokens
    override val tokens: Tokens get() = shellTokens

    private lateinit var settingsPanels: SettingsPanels
    private lateinit var panel: SidePanel
    private lateinit var liveSettings: LiveSettings
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var captions: SubtitleView
    private val captionStyler by lazy { SubtitleStyler(this) }
    private lateinit var wallpaper: WallpaperView
    private lateinit var pages: FrameLayout
    private lateinit var rail: NavRail
    private lateinit var live: LivePage
    /** Home, Movies and TV Shows. */
    private lateinit var vodPages: VodPages
    private lateinit var glassPrebake: app.fireplayer.ui.GlassPrebake
    private lateinit var settingsPage: LinearLayout
    /** The live picture's box on the Settings tab ([pipHolder]). */
    private lateinit var settingsPip: SettingsPip
    private var consumeBackUp = false
    private var lookOn = false
    /** The accent this screen has ([applyAccent]). */
    private var accentOn = Accent.now
    /** The user's glass (Settings › Look) this screen was last drawn with ([Glass.shadeChanges]). */
    private var shadesSeen = 0
    private var videoTarget: RectF? = null
    private var videoFull = false
    private var videoRadius = 0f
    /** Darkens the full-screen live picture (Screen dimmer), under the controls. */
    private lateinit var liveDimmer: View
    /**
     * The buffering symbol over the live picture, miniature and full screen (under the page, so the guide and the
     * controls draw over it), and when it shows ([app.fireplayer.ui.BusySigns]: after about 300 ms, gone the moment
     * frames play; "Reconnecting…" under it after a few seconds of that).
     */
    private lateinit var busy: app.fireplayer.ui.BusyOverlay
    private val busySigns = app.fireplayer.ui.BusySigns()
    private val busyCheck = Runnable { showBusy(player.status()) }

    private val player by lazy { PlayerHost.get(this) }
    /** A second Home that closed in onCreate ([app.fireplayer.shell.SecondHome]): nothing was set up to undo. */
    private var closedAtOnce = false
    /** Film mode memory and background release (§6.6). */
    private lateinit var filmMode: FilmMode
    /** Display size (shared with the VOD player) and the screen dimmer's customs, read as the live picture is laid out. */
    private val videoPrefs by lazy { Prefs(this) }
    private val dimmer by lazy { Dimmer(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened again from a launcher while this app's Home is open: that one comes forward instead ([SecondHome]).
        if (app.fireplayer.shell.SecondHome.closes(homesOpen, isTaskRoot, intent?.action, intent?.categories)) {
            closedAtOnce = true
            finish()
            return
        }
        homesOpen++
        // The bench build's isolation flags, before any view reads them (and again at each start).
        Perf.readFlags(this)
        // Whether anything plays: the one place that says so, from the start.
        SpareRoom.init(applicationContext)
        val prefs = Prefs(this)
        pagesHadKey = prefs.keys.isSet(KeyStore.Key.TMDB)
        Glass.on = prefs.glassLook
        // Settings › Look › Accent color, before the first view takes its colours.
        AccentLook.start(this, prefs.accent)
        // Settings › Look's three glasses (App glass, Rail, cards & header, Playback glass).
        GlassShades(this).apply()
        shadesSeen = Glass.shadeChanges
        shellTokens = Tokens(this)
        // Pictures keep on disk across runs (posters, backdrops).
        ImageLoader.init(applicationContext)
        setContentView(R.layout.activity_home)
        root = findViewById(R.id.home_root)
        surface = findViewById(R.id.live_surface)
        captions = findViewById(R.id.live_captions)
        liveDimmer = findViewById(R.id.live_dimmer)
        busy = app.fireplayer.ui.BusyOverlay(this, shellTokens)
        root.addView(busy, root.indexOfChild(liveDimmer) + 1, busy.params())
        pages = findViewById(R.id.page_container)
        // Glass windows over the page show these two layers, blurred: copied when a window appears, and again only
        // when something under one changes (each layer says when).
        val wallpaperHost = findViewById<app.fireplayer.ui.GlassLayer>(R.id.wallpaper_host)
        val pageLayer = findViewById<app.fireplayer.ui.GlassLayer>(R.id.page_container)
        val glass = app.fireplayer.ui.PageGlass(root, listOf(wallpaperHost, pageLayer)) { prefs.glassRefreshPerSec }
        behind = glass
        wallpaperHost.onContentChanged = { glass.contentChanged(it) }
        pageLayer.onContentChanged = { glass.contentChanged(it) }
        settingsPanels = SettingsPanels(this, prefs, SubtitlePresets(prefs))
        panel = SidePanel(this)
        liveSettings = LiveSettings(this, panel)
        // App settings' list opens Playlists & EPG and Live TV from here.
        settingsPanels.liveWindows = { liveSettings.openCategory(it) }
        // The Search bubble (Search and App Settings; Live TV's settings window): as the rail's Search.
        settingsPanels.onSearch = ::searchFromHere
        // Settings › Picture-in-picture switched off while the picture plays: it stops now; Recent channels changed:
        // Home, Movies and TV Shows are made again for it, where the viewer was (the picture plays on).
        settingsPanels.onPipChanged = {
            if (PipRules.stopsAfterChange(pipOn, pipPageOf(rail.selected), prefs.pipKeep)) stopPip(closed = false)
            followLiveOnHome()
        }

        wallpaper = WallpaperView(this).apply { glassLook = Glass.on }
        wallpaperHost.addView(wallpaper, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        wallpaper.onReady = { glass ->
            still = glass
            // Glass made before the wallpaper was ready showed the dark fill: made again now with the wallpaper.
            if (Glass.on) applyLook()
        }

        // Who's watching: asked only at a cold start, with two or more profiles and none chosen to start with. The
        // player's Search bubble starting this screen (after a Glass Home resume chose the profile) neither asks nor
        // applies the profile to start with. Otherwise the profile is settled now, before anything reads it (the rail's
        // shortcuts, Live TV's recents, the library made with the first page). One profile: one cached read, no write.
        val profiles = Profiles.of(this)
        val cold = savedInstanceState == null && !intent.getBooleanExtra(EXTRA_SEARCH, false)
        val profileList = profiles.list()
        val ask = ProfileRules.asksAtStart(cold, profileList.size, profiles.start(), profileList)
        if (!ask) {
            if (cold) profiles.setCurrent(profiles.start() ?: profiles.current().id)
            val id = profiles.current().id
            appliedProfile = id
            // A library made earlier in this process (Glass Home's reads) may be on another profile.
            if (profiles.everAdded()) runCatching { VodRepositories.repository(this) }.getOrNull()?.let { if (it.profile != id) it.useProfile(id) }
        }
        profiles.addListener(profileListener)

        rail = NavRail(this, tokens)
        // Always as wide as the widened rail: it draws its window inside that, so widening lays nothing out.
        findViewById<FrameLayout>(R.id.rail_host).addView(rail, FrameLayout.LayoutParams(rail.viewWidth, ViewGroup.LayoutParams.MATCH_PARENT))
        // A kids profile's Live TV may be hidden: no tab for it on the rail.
        rail.setLiveShown(!liveHidden())
        appliedKids = ProfileRules.kidsState(profiles.current())
        appliedKidsPages = ProfileRules.kidsPagesState(profiles.current())
        rail.onTab = { tab ->
            // Chosen in the rail: Back from it goes to the rail, as from any tab.
            serviceFrom = null
            when (val picked = railServices.getOrNull(NavRail.SERVICE_TABS.indexOf(tab))) {
                is Service -> showService(picked)
                Sports -> showSports()
                null -> if (tab == NavRail.Tab.SEARCH) searchFromHere() else showTab(tab)
            }
        }
        if (!ask) showRailServices()
        rail.onEnterPage = { focusPage() }
        rail.onProfile = { openPicker(atStart = false) }
        showRailProfile()
        root.viewTreeObserver.addOnGlobalFocusChangeListener(focusWatcher)

        live = LivePage(this, this)
        pages.addView(live.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Each film page is made the first time its tab opens.
        vodPages = VodPages(this, this, pages)
        // What's made ahead while nothing plays, and let go of the moment anything does (SpareRoom): the next tabs'
        // pages and the pictures their moves would bind, a title rested on, the title page's button glass.
        glassPrebake = app.fireplayer.ui.GlassPrebake(resources.displayMetrics.density) {
            app.fireplayer.vod.ui.TitleButtons.glassShapes(shellTokens)
        }
        SpareRoom.add(vodPages)
        SpareRoom.add(app.fireplayer.vod.ui.TitleWarm)
        SpareRoom.add(glassPrebake)
        // Each frame Home draws is noted (its time only): spare work that waits for a still screen waits for a pause.
        root.viewTreeObserver.addOnDrawListener { SpareRoom.frameDrawn() }
        settingsPage = buildSettingsPage()
        pages.addView(settingsPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL).apply {
            leftMargin = tokens.dp(VodSizes.SETTINGS_X)
        })
        // The live picture on the Settings tab: where Search has it, clear of the tab's columns.
        settingsPip = SettingsPip(this, shellTokens).apply {
            box.onButton = { pipButton(it) }
            box.onStripShown = { pipStripShown() }
            focusBack = { settingsRows.firstOrNull()?.requestFocus() }
            covered = { panel.isOpen }
        }
        settingsPip.box.attachTo(pages, settingsPip.layoutParams())

        player.attach(surface)
        player.addListener(videoSizeListener)

        lookOn = Glass.on
        accentOn = Accent.now
        clipForLook()
        settingsPanels.onLookChanged = { applyLook() }
        settingsPanels.onAccentChanged = { applyAccent() }
        // Settings › Rows › Service shortcuts: the rail follows at once.
        settingsPanels.onRailServicesChanged = { showRailServices() }
        settingsPanels.onSports = { sportsWindows().openOver() }
        // Subtitle style changed in a settings window: the live captions follow at once, as the film player's do.
        settingsPanels.onSubtitleStyleChanged = { applyCaptionStyle() }
        settingsPanels.onAssStylingChanged = { applyCaptionStyle() }
        // Info pods are one setting for films and live channels: the live controls follow a change at once.
        settingsPanels.onChipsChanged = { live.refreshPods() }
        // Simple / Advanced Mode switched (Settings › App): the Settings tab and the live controls follow at once.
        settingsPanels.onModeChanged = { applyMode() }
        // Look › Reset to defaults forgets Default's unsaved display dimness: full screen's darkness follows at once.
        settingsPanels.onShadesReset = { applyLiveDim() }
        filmMode = FilmMode(this, object : FilmMode.Hooks {
            override fun stopLive() {
                // The channel stops and its player is released: its decoders are the film's now. Multiview's pictures
                // too, for good (they don't come back after the film), and the live picture on Home or Search.
                live.endMultiview()
                // Its pictures' players are let go of now, not a message each: the film needs their decoders.
                PlayerHost.retiring.flush()
                stopPip(closed = false)
                pipResume = false
                live.stop()
                player.stop()
                placeVideo(null, 0f, false)
            }

            override fun release() {
                // Anything kept only while nothing plays went at the busy edge already; this makes sure.
                SpareRoom.busy("release")
                // The pages' pictures went with onStop; what's left of them in memory, the live picture's glass
                // frames and the guide's listings and logos go too.
                vodPages.trimImages()
                ImageLoader.trim()
                film?.stop()
                behind?.trim()
                live.dropMemory()
                // The glass look's full-screen wallpaper (about 8 MB) too; it loads again on return.
                wallpaper.release()
                // The pages out of sight go altogether, keeping their places (made again when their tab next opens),
                // then the glass no one sees lets go of its drawings, and the databases their page caches. The page
                // shown and Home's own stay as they are, so Back finds them at once.
                val pages = vodPages.releaseHidden()
                releaseSports()
                val glass = GlassBakes.forgetOffScreen()
                SQLiteDatabase.releaseMemory()
                android.util.Log.i("FirePlayerFilmMode", "Film mode: $pages hidden pages and $glass glass drawings let go")
            }
        })
        val trailer = trailerBack(savedInstanceState)
        if (ask) {
            // Home stays unmade until a profile is picked; selected meanwhile, so the start doesn't play Live TV.
            rail.setSelected(NavRail.Tab.HOME)
            setRailShown(false, 0L)
            // Under it, Home's state (as showTab leaves it): Live TV's page and the Settings tab's hidden, so nothing
            // there can take the focus the picker hands back when it goes (Live TV's guide, focused, slid the rail away).
            live.root.visibility = View.GONE
            settingsPage.visibility = View.GONE
            // Glass Home's Open FirePlayer: Live TV once a profile is picked.
            liveAfterPicker = opensLive(intent)
            openPicker(atStart = true)
        } else if (trailer == null && opensLive(intent) && !liveHidden()) {
            // Glass Home's Open FirePlayer (a game's button, Sports): straight to Live TV, focus in its page.
            showTab(NavRail.Tab.LIVE)
            root.post { rail.focusSelected(); focusPage() }
        } else {
            // Home is the start page; Live TV is one press away on the rail.
            showTab(NavRail.Tab.HOME)
            root.post {
                trailer?.let { vodPages.current?.reopen(it) }
                focusPage()
            }
        }

        // A test build is signed differently from the releases, so a release can't install over it: don't offer one.
        val updater = Updater(this)
        if (updater.offered) updater.check { release -> release?.let { updater.offer(it) } }
        // Normally running since the TV started; the first time after installing, from here.
        TitleService.start(this, prefs.tivimateTitles)
        // The add-ons' links, decrypted in the background now: the first title page needn't on the main thread.
        app.fireplayer.vod.sources.AddonVault.of(this).warm(app.fireplayer.vod.sources.AddonChecks.THREAD)
    }

    override fun onStart() {
        super.onStart()
        shellStarted = true
        // An update downloaded while a film was open (it would have opened over the film): installed now.
        app.fireplayer.update.Updater.installWaiting(this)
        // Back from a film (or a while away): the snapshot shows at once while the page fills again.
        filmMode.onStart(root)
        behind?.start()
        wallpaper.restore()
        launchedAt = Long.MIN_VALUE / 2
        // This screen's surface shows live again (another instance may have taken it meanwhile).
        player.attach(surface)
        if (rail.selected == NavRail.Tab.LIVE && picker == null) live.start()
        // The live picture on Home or Search when the screen stopped comes back with it, its sound as it was.
        // Live TV on Home may have been changed in the player's settings meanwhile.
        followLiveOnHome()
        if (pipResume) {
            pipResume = false
            val back = PipRules.keepsPicture(pipPageOf(rail.selected)) && Prefs(this).pipKeep && live.keepAgain()
            if (back) showPip(fresh = false, muted = pipResumeMuted) else placeVideo(null, 0f, false)
        }
        armLiveRoom(rail.selected == NavRail.Tab.LIVE, pictureFull)
        vodPages.start()
        sports?.start()
        // A TMDB key that came meanwhile (typed here, or shared from Glass Home): the film pages made again with it. Then
        // Glass Home's copy and this one made one, in the background.
        followKey()
        syncKey()
        // The dimmer may have been changed in the VOD player meanwhile.
        applyLiveDim()
        // Playlists and EPGs not updated within their intervals are updated in the background: at start, and each
        // time the app comes back (it can stay alive for days on a TV).
        LiveSync.get(this).updateDue()
        Perf.readFlags(this)
        // Shown: spare time may come once nothing plays (back from a film, the player's own stop says when).
        SpareRoom.shellShown(true)
    }

    override fun onStop() {
        // Out of sight: anything kept only while nothing plays goes now, before a film's buffer is sized.
        SpareRoom.shellShown(false)
        LogoImport.stop()
        armLiveRoom(false, full = false)
        // The live picture's channel stops with the screen (remembered): it comes back with it (onStart).
        pipBackHeld = false
        if (pipOn) {
            pipResume = true
            pipResumeMuted = pipMuted
            stopPip(closed = false)
        }
        live.stop()
        // The film pages' pictures go, and half the decoded ones kept in memory: a film may be starting in the player.
        vodPages.stop()
        sports?.stop()
        ImageLoader.trim(ImageLoader.TRIM_HALF)
        // Posters queued ahead of need aren't downloaded with nothing on screen to show them.
        ImageLoader.quiet()
        film?.stop()
        behind?.stop()
        root.keepScreenOn = false
        shellStarted = false
        smartTube.stopped()
        // A film starting: the rest of the memory goes now; otherwise after a while in the background.
        filmMode.onStop()
        super.onStop()
    }

    /** Between onStart and onStop. */
    private var shellStarted = false

    // ---- The TMDB key shared with Glass Home ([KeyShare]) ----

    /** Whether the film pages were made with a TMDB key: one that comes later has them made again ([followKey]). */
    private var pagesHadKey = false

    /** Glass Home last asked (uptime ms): at most this often as the app comes back. */
    private var keySyncedAt = Long.MIN_VALUE / 2

    /**
     * FirePlayer's TMDB key and Glass Home's made one, in the background: a key saved there (or FirePlayer just
     * installed beside it) is used here, and the film pages follow it ([followKey]).
     */
    private fun syncKey() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - keySyncedAt < KEY_SYNC_EVERY_MS) return
        keySyncedAt = now
        KeyShare.syncLater(this) { got ->
            if (got != null) runOnUiThread { if (!isDestroyed) followKey() }
        }
    }

    /**
     * A TMDB key the pages weren't made with (none before): the film page shown is made again with it, the others as
     * they next show. Not while the profile picker is up or the screen is away: then at the next start.
     */
    private fun followKey() {
        val has = Prefs(this).keys.isSet(KeyStore.Key.TMDB)
        if (has == pagesHadKey || !shellStarted || picker != null) return
        pagesHadKey = has
        if (!has) return
        if (vodPages.isVodTab(rail.selected) && !rail.selected.isService) {
            vodPages.releaseAll()
            filmMode.forgetSnapshot()
            showTab(rail.selected)
        } else {
            vodPages.releaseHidden()
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from a trailer: SmartTube, behind this screen now, is closed.
        smartTube.shown()
    }

    override fun onPause() {
        super.onPause()
        // Any setting still on its way to the TV's storage is put there now: Home may be pressed next.
        Settings.flush(this)
        // The rail's motion ends where it was heading: nothing is left half-way or moving unseen.
        if (::rail.isInitialized) rail.finishMotion()
        // A live picture whose player's thread may be blocked is let go of before Android takes its surface (a 2 s
        // wait on this thread otherwise); healthy ones go with onStop as before.
        if (::live.isInitialized) live.screenGoing()
        filmMode.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (closedAtOnce) return
        // Spare time ends first, so the pictures' cache is back to its usual size before any trim below.
        SpareRoom.trimmed(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && ::vodPages.isInitialized) {
            vodPages.trimImages()
            sports?.trimImages()
            LogoPictures.trim()
            ImageLoader.trim()
        }
        // Fire OS asking for memory (not the screens merely hidden): the databases' page caches go (Android only asks
        // them at its last level); with the shell out of sight (a film in front), its hidden pages and unseen glass too.
        @Suppress("DEPRECATION")
        val asked = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || PausedRoom.backgroundAsks(level)
        if (asked) {
            SQLiteDatabase.releaseMemory()
            if (!shellStarted && ::vodPages.isInitialized) {
                releaseSports()
                if (vodPages.releaseHidden() > 0) GlassBakes.forgetOffScreen()
            }
        }
        // In the background and Fire OS wants memory from the apps there: what would go after a while goes now.
        if (PausedRoom.backgroundAsks(level) && ::filmMode.isInitialized && filmMode.releaseIfAway()) {
            android.util.Log.i("FirePlayer", "Background: memory asked for (level $level), the pages let go now")
        }
    }

    override val videoOwner: Any get() = surface

    override fun overlayOpen(): Boolean = panel.isOpen || FireDialog.isShowing(this)

    override val sidePanel: SidePanel get() = panel

    /** Glass made while the full-screen controls show the live picture is dimmed like the VOD player's glass. */
    override val glassShowsFilm: Boolean get() = filmOn

    override fun pictureChanged() {
        layoutVideo()
        applyLiveDim()
    }

    /** Multiview shows: its pictures (its board, under the pages) take the screen's video in place of the one picture. */
    private var multiviewOn = false

    override fun addMultiview(board: View) {
        // Under the pages, over the wallpaper and the one picture's buffering symbol: the controls, windows and notices
        // draw over it.
        root.addView(board, root.indexOfChild(busy) + 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    override fun setMultiview(on: Boolean) {
        if (multiviewOn == on) return
        multiviewOn = on
        SpareRoom.multiview(on)
        // The one picture hides (its surface, buffering symbol and captions); the wallpaper draws nothing under the
        // board while it shows (it would only be drawn over), and comes back as it closes.
        if (on) placeVideo(null, 0f, false) else wallpaper.setHole(null, 0f)
    }

    override fun setFilmGlass(on: Boolean) {
        filmOn = on && Glass.on && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N
        if (filmOn) {
            val f = film ?: GlassBackdrop(this, surface).also { film = it }
            f.start()
            f.playing = player.status().playing
            f.frameChanged()
        } else {
            film?.stop()
        }
    }

    override fun onDestroy() {
        if (closedAtOnce) {
            super.onDestroy()
            return
        }
        homesOpen--
        Profiles.of(this).removeListener(profileListener)
        picker?.release()
        root.viewTreeObserver.removeOnGlobalFocusChangeListener(focusWatcher)
        root.removeCallbacks(liveRowDwell)
        root.removeCallbacks(busyCheck)
        player.removeListener(videoSizeListener)
        player.detach(surface)
        live.release()
        SpareRoom.remove(glassPrebake)
        SpareRoom.remove(app.fireplayer.vod.ui.TitleWarm)
        SpareRoom.remove(vodPages)
        vodPages.release()
        sports?.release()
        liveSettings.release()
        film?.release()
        behind?.stop()
        filmMode.release()
        super.onDestroy()
    }

    /**
     * A film or an episode from Home, Movies or TV Shows: room is made first (film mode), then FirePlayer's player
     * starts with the request (a token in the Intent, never a link).
     */
    override fun play(request: PlayRequest) {
        // One launch at a time: a second OK while the player is on its way (snapshot, activity switch) is ignored.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - launchedAt < LAUNCH_GUARD_MS) return
        launchedAt = now
        filmMode.beforeFilm {
            // The link check starts here, at OK, while this screen makes room and the player's comes up.
            if (!isFinishing && !isDestroyed) startActivity(
                PlayHandoff.intent(this, VodLaunch.pressedAt(VodLaunch.withFilmMode(request), now), app.fireplayer.vod.Sources.get(this), now),
            )
        }
    }

    // ---- Trailers (the title page's Trailer button), played in SmartTube ----

    private val smartTube by lazy { app.fireplayer.vod.play.SmartTube(this) }
    /** The title whose trailer was opened last. */
    private var trailerOf: Title? = null

    override val trailers: Boolean get() = smartTube.isHere()

    /**
     * Room is made as for a film: SmartTube gets the decoder and the memory, and the title page is back at once, from
     * its snapshot, when Back leaves the trailer.
     */
    override fun playTrailer(title: Title, id: String): Boolean {
        // One launch at a time, as for a film.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - launchedAt < LAUNCH_GUARD_MS) return true
        launchedAt = now
        trailerOf = title
        var opened = false
        filmMode.beforeFilm { opened = smartTube.play(id) }
        return opened
    }

    /** Android may close FirePlayer while SmartTube plays: Back then makes this screen again, on that title's page. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (smartTube.open) trailerOf?.let { outState.putString(STATE_TRAILER, TitleJson.write(it).toString()) }
    }

    /** The title whose trailer was playing when Android closed FirePlayer ([onSaveInstanceState]), or null. */
    private fun trailerBack(state: Bundle?): Title? {
        val saved = state?.getString(STATE_TRAILER) ?: return null
        smartTube.reopened()
        return runCatching { TitleJson.read(org.json.JSONObject(saved)) }.getOrNull()
    }

    /**
     * OK on one of Home's recent channels: Live TV opens on it, in the miniature, as the channel watched last does.
     */
    override fun openChannel(key: ChannelKey) {
        if (rail.selected == NavRail.Tab.LIVE || liveHidden()) return
        // Remembered first: Live TV's start plays it when nothing is playing.
        live.openChannel(key)
        showTab(NavRail.Tab.LIVE)
        // And in place of a channel still playing from before.
        live.openChannel(key)
        // As when Live TV is entered from the rail: focus on its tab (Home's row is gone), then into the page, at once
        // or when its channels have loaded.
        rail.focusSelected()
        focusPage()
    }

    /** Search, on the side that fits the page in front ([SearchRules.opensOn]); from Sports, Back goes there again. */
    private fun searchFromHere() {
        val on = vodPages.current?.searchKind.takeIf { rail.selected == NavRail.Tab.SEARCH }
        openSearch(SearchRules.opensOn(live = rail.selected == NavRail.Tab.LIVE, sports = sportsOn, on = on), sports = sportsOn || on != null && sportsSearch)
    }

    /** Search opens anew, in [kind], focus on its bar ([words] in it, if any). [sports]: from Sports, which waits for Back ([leaveSearch]). */
    private fun openSearch(kind: SearchKind, words: String = "", sports: Boolean = false) {
        if (panel.isOpen) panel.close()
        vodPages.freshSearch()
        sportsSearch = sports
        showTab(NavRail.Tab.SEARCH)
        vodPages.current?.openSearch(kind, words)
    }

    /** The player's Search and App Settings window chose Search: the film has ended, Search opens here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (opensLive(intent)) {
            // Glass Home's Open FirePlayer with this screen already made: Live TV, or after the picker's pick.
            if (picker != null) {
                liveAfterPicker = true
            } else {
                if (panel.isOpen) panel.close()
                backToLive()
            }
            return
        }
        if (intent.getBooleanExtra(EXTRA_SEARCH, false)) {
            // Back from a film the player played for a profile (Glass Home's resume chose it): that one, no picker.
            if (picker != null) takeCurrentProfile()
            openSearch(SearchKind.VOD)
        }
    }

    /** Live TV search: the channel plays full screen ([at] null), or the guide shows it (a later programme). */
    override fun openLiveResult(key: ChannelKey, at: Long?, launch: LaunchList?, from: GuideScope?) {
        if (liveHidden()) return
        // Remembered first, so Live TV's start tunes this channel and not the one watched before.
        live.openChannel(key)
        showTab(NavRail.Tab.LIVE)
        rail.focusSelected()
        focusPage()
        live.openFromSearch(key, full = at == null, launch, from)
    }

    /** Back from Live TV search's starting view: Live TV, or the page of Sports it was opened from, as it was left. */
    override fun leaveSearch() {
        if (!sportsSearch) return backToLive()
        sportsOn = true
        showTab(tabOf(Sports))
        rail.focusSelected()
        focusPage()
    }

    private fun backToLive() {
        if (liveHidden()) return
        showTab(NavRail.Tab.LIVE)
        rail.focusSelected()
        focusPage()
    }

    // ---- The live picture on Home and Search (automatic picture-in-picture, PipRules) -----------------------------
    //
    // The channel playing on Live TV carries on top right on Home and Search: the same player and surface as the
    // guide's miniature and full screen (no second player), its place the page's box ([VodPage.pipSpot]). It moves up
    // and down with the page frame by frame (translation only), and plays on unseen, under the wallpaper, while a title
    // page, See all or the settings window covers its place. Movies, TV Shows, My List and Settings stop it; Live TV
    // takes it back into the miniature.

    /** A channel plays on in the picture on Home or Search. */
    private var pipOn = false
    /** Its sound is off (the strip's Volume; Settings › Picture-in-picture › Start with sound). */
    private var pipMuted = false
    /** The picture was on when the screen stopped: it comes back with the screen, its sound as it was. */
    private var pipResume = false
    private var pipResumeMuted = false
    /** How far the page has moved the picture up from its place (px, 0 at rest). */
    private var pipShift = 0f
    /** The line the picture is cut at as its page takes it up (px on screen; 0: none), [VodPage.pipClipTop]. */
    private var pipClip = 0f
    /** Its place is covered (or not laid out yet): it plays on under the wallpaper. */
    private var pipVeiled = false
    /** A held Back opened the picture full screen: its release does nothing more. */
    private var pipBackHeld = false
    /** The playing channel's failure the picture's page has said (once per failure). */
    private var pipErrorSaid: String? = null
    /** Whether a SurfaceView follows its view's transforms here (Android 7 and later): else the picture waits at rest. */
    private val canFollow = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N
    /**
     * Home's window for the picture is changing width ([VodPage.Host.pipResize]): the picture follows it frame by frame
     * by its transforms, laid out where it was put last, until the window's [pipMoved] at the end.
     */
    private var pipSizing = false
    /** Where the window is drawn this frame (at rest, without the page's shift), and the picture fitted in it. */
    private val sizingSpot = RectF()
    private val sizingPicture = app.fireplayer.live.ui.PictureMotion.Box()

    private fun pipPageOf(tab: NavRail.Tab): PipRules.Page = when (tab) {
        NavRail.Tab.SEARCH -> PipRules.Page.SEARCH
        NavRail.Tab.HOME -> PipRules.Page.HOME
        NavRail.Tab.MOVIES -> PipRules.Page.MOVIES
        NavRail.Tab.SHOWS -> PipRules.Page.TV_SHOWS
        NavRail.Tab.MY_LIST -> PipRules.Page.MY_LIST
        NavRail.Tab.LIVE -> PipRules.Page.LIVE
        NavRail.Tab.SETTINGS -> PipRules.Page.SETTINGS
        // A service's page is Home's tab (without Recent channels): the picture stays there the same way.
        NavRail.Tab.SERVICE_1, NavRail.Tab.SERVICE_2, NavRail.Tab.SERVICE_PAGE -> PipRules.Page.HOME
    }

    /**
     * The picture on the page shown now: [fresh] as Live TV is left (its sound as Start with sound says), otherwise
     * moving from the other page (or back with the screen), its sound as it was.
     */
    private fun showPip(fresh: Boolean, muted: Boolean = pipMuted) {
        val page = pipHolder() ?: return
        pipOn = true
        pipMuted = if (fresh) PipRules.mutedAtStart(Prefs(this).pipSound) else muted
        player.setMuted(pipMuted)
        vodPages.pipOffExcept(page as? VodPage)
        if (page !== sports) sports?.pipOff(closed = false)
        if (::settingsPip.isInitialized && page !== settingsPip) settingsPip.pipOff(closed = false)
        page.setPip(true, pipMuted)
        pipWords()
        pipMoved()
    }

    /** The page the live picture is on now: the Settings tab's, Sports', or the film page shown ([PipRules.spot]). */
    private fun pipHolder(): PipHolder? = when {
        rail.selected == NavRail.Tab.SETTINGS -> settingsPip.takeIf { ::settingsPip.isInitialized }
        sportsOn -> sports
        else -> vodPages.current
    }

    /** The strip's words: the channel playing and what's on it now. */
    private fun pipWords() {
        live.keptInfo { name, programme -> if (pipOn) pipHolder()?.pipInfo(name, programme) }
    }

    /**
     * The picture leaves Home and Search; the channel's stream is left as it is (Live TV takes it, or [stopPip] stops
     * it). Where the page had moved it up, it stays there for a move that follows (full screen grows from it).
     */
    private fun endPip(closed: Boolean = false) {
        if (!pipOn) return
        pipOn = false
        val page = pipHolder()
        // Focus on the strip moves first (Close: the first recent channel where the page has them), then the boxes go.
        page?.pipOff(closed)
        vodPages.pipOffExcept(null)
        sports?.pipOff(closed = false)
        if (::settingsPip.isInitialized) settingsPip.pipOff(closed = false)
        if (pipShift != 0f && laidAt != null && mover == null && canFollow) {
            // The picture is shown shifted: the next move sets off from there.
            motion.picture.set(motion.picture.left, motion.picture.top + pipShift, motion.picture.right, motion.picture.bottom + pipShift)
            motion.hole.set(motion.hole.left, motion.hole.top + pipShift, motion.hole.right, motion.hole.bottom + pipShift)
        }
        pipShift = 0f
        pipSizing = false
        pipVeiled = false
        pipMuted = false
        player.setMuted(false)
    }

    /**
     * The picture's channel stops (Close; another tab; the setting switched off): its stream and connection go, the
     * channel remembered, so Live TV carries on with it as it always did.
     */
    private fun stopPip(closed: Boolean) {
        if (!pipOn) return
        endPip(closed)
        live.letGo()
        placeVideo(null, 0f, false)
    }

    /** The picture full screen on Live TV (its Full screen; Back held on its page), growing from where it is. */
    private fun pipToFull() {
        // Full screen is coming: a picture let go of out of sight asks for its video now.
        player.pictureComing()
        val key = ChannelKey.parse(player.currentKey)
        if (!pipOn || key == null || liveHidden()) return
        if (panel.isOpen) panel.close()
        endPip()
        // Remembered first, as for a channel from Live TV search.
        live.openChannel(key)
        showTab(NavRail.Tab.LIVE)
        rail.focusSelected()
        focusPage()
        live.openKeptFull(key)
    }

    /** Puts the picture in the page's box (its place at rest, moved by the page's shift), or under the wallpaper. */
    override fun pipMoved() {
        if (!pipOn) return
        // Laid out where its window is now: the frames that follow (if it's still changing) start from there.
        pipSizing = false
        val page = pipHolder()
        // The Settings tab's box shows or hides with what covers it (the settings window).
        if (page is SettingsPip) page.sync()
        val spot = page?.pipSpot()
        if (page == null || spot == null) {
            placeVideo(null, 0f, false)
            return
        }
        // The page's box is laid out by its margins, in the pages' frame (right of the rail's strip): known at once,
        // before any layout pass (the frame's margin changes as Live TV is left). It stays there however far the page
        // scrolls (the user's answer of 2026-12-11).
        val frame = pages.layoutParams as ViewGroup.MarginLayoutParams
        spot.offset(frame.marginStart.toFloat(), frame.topMargin.toFloat())
        pipShift = 0f
        pipClip = frame.topMargin.toFloat()
        pipVeiled = page.pipCovered() || panel.isOpen
        placeVideo(spot, page.pipRadius(), false)
    }

    override fun pipStop() = stopPip(closed = false)

    override fun pipResize() {
        if (!pipOn) return
        val page = pipHolder() ?: return
        if (!page.pipSpotNow(sizingSpot)) return
        val frame = pages.layoutParams as ViewGroup.MarginLayoutParams
        sizingSpot.offset(frame.marginStart.toFloat(), frame.topMargin.toFloat())
        pipShift = 0f
        pipClip = frame.topMargin.toFloat()
        pipSizing = true
        showPipSizing()
    }

    /**
     * One frame of Home's window changing width: the picture fitted in it where it's drawn now, shown there by the
     * surface's scale and translation from where it's laid out (never resized frame by frame), the wallpaper's hole
     * the window's bounds, both moved by the page's shift. Kept as where the picture is ([motion]), so a move that
     * starts now (full screen) sets off from here. Where a surface can't follow transforms, it waits unseen.
     */
    private fun showPipSizing() {
        if (videoFull || mover != null) return
        val laid = laidAt ?: return
        val s = sizingSpot
        if (!canFollow || !PipRules.pictureShows(pipVeiled, pipShift, canFollow)) {
            wallpaper.setHole(null, 0f)
            busy.away()
            noteSeen()
            return
        }
        val size = lastSize
        val aspect = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
        app.fireplayer.live.ui.LivePicture.fit(s.left, s.top, s.width(), s.height(), aspect, sizingPicture)
        motion.picture.set(sizingPicture)
        motion.hole.set(s.left, s.top, s.right, s.bottom)
        endHole.set(s.left, s.top, s.right, s.bottom)
        app.fireplayer.live.ui.PictureMotion.transform(laid, sizingPicture, transformNow)
        surface.pivotX = 0f
        surface.pivotY = 0f
        surface.scaleX = transformNow[0]
        surface.scaleY = transformNow[1]
        surface.translationX = transformNow[2]
        surface.translationY = transformNow[3] + pipShift
        showPipHole(s.left, s.top, s.right, s.bottom)
    }

    /** The picture where the page has moved its box to, by translation only (or unseen; see [PipRules.pictureShows]). */
    private fun showPipShift() {
        if (!pipOn || videoFull || mover != null || laidAt == null) return
        // Its window changing width too: the frame's transforms carry the shift.
        if (pipSizing) return showPipSizing()
        if (canFollow && surface.translationY != pipShift) surface.translationY = pipShift
        if (!PipRules.pictureShows(pipVeiled, pipShift, canFollow) || endHole.width <= 0f) {
            wallpaper.setHole(null, 0f)
            busy.away()
            noteSeen()
            return
        }
        showPipHole(endHole.left, endHole.top, endHole.right, endHole.bottom)
    }

    /**
     * The wallpaper's hole for the picture's window (at rest: [left], [top], [right], [bottom]) where the page has it
     * now: moved by the page's shift and cut at the viewport's top ([pipClip]), as the banner beside it is, so the
     * picture shows only inside its window all the way up, and not at all once the window is out of sight. The
     * surface itself only moves (translation); the wallpaper covers what's above the line.
     */
    private fun showPipHole(left: Float, top: Float, right: Float, bottom: Float) {
        holeNow.set(left, top + pipShift, right, bottom + pipShift)
        if (holeNow.bottom <= pipClip) {
            wallpaper.setHole(null, 0f)
            busy.away()
        } else {
            wallpaper.setHole(holeNow, videoRadius, full = false, cutAbove = pipClip)
            // The buffering symbol only while the picture's middle is in sight.
            if (holeNow.centerY() > pipClip) busy.place(holeNow.centerX(), holeNow.centerY(), 0f) else busy.away()
        }
        noteSeen()
    }

    /** What the player was last told of whether the picture can be seen (null: nothing yet). */
    private var seenNoted: Boolean? = null

    /**
     * Tells the player whether its picture can be seen now: laid out and shown, not under Multiview, and on Home or
     * Search not covered and not taken up out of sight by the page. Out of sight a minute, it lets go of the video
     * decoder ([app.fireplayer.playback.PlayerHost]). Only a change is told.
     */
    private fun noteSeen() {
        val v = surface.visibility == View.VISIBLE && laidAt != null && !multiviewOn &&
            (!pipOn || videoFull || (PipRules.pictureShows(pipVeiled, pipShift, canFollow) && holeNow.bottom > pipClip))
        if (v == seenNoted) return
        seenNoted = v
        player.setPictureSeen(v)
    }

    override fun pipButton(button: PipRules.Button) {
        if (!pipOn) return
        when (button) {
            PipRules.Button.VOLUME -> {
                pipMuted = !pipMuted
                player.setMuted(pipMuted)
                pipHolder()?.pipMuted(pipMuted)
            }
            PipRules.Button.FULL_SCREEN -> pipToFull()
            PipRules.Button.CLOSE -> stopPip(closed = true)
        }
    }

    override fun pipStripShown() = pipWords()

    /** A held Back on the picture's page: full screen ([PipRules.back]); its release then does nothing more. */
    private fun pipBack(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP) {
            if (!pipBackHeld) return false
            pipBackHeld = false
            return true
        }
        if (pipBackHeld) return true
        val held = event.repeatCount >= 1
        val page = pipHolder()
        val inFront = page?.pipInFront() == true && !panel.isOpen
        if (PipRules.back(held, inStrip = false, playing = pipOn, pageInFront = inFront) != PipRules.BackAct.FULL_SCREEN) return false
        pipBackHeld = true
        pipToFull()
        return true
    }

    // LivePage.Host: the channel kept playing on Home or Search.
    override fun keptChanged() {
        if (pipOn) pipWords()
    }

    override fun keptNotice(text: String) {
        if (pipOn) pipHolder()?.showNotice(text)
    }

    override fun keptGone() {
        if (pipOn) stopPip(closed = true)
    }

    override fun keptSleep() {
        if (!pipOn) return
        val page = pipHolder()
        stopPip(closed = false)
        player.stop()
        page?.showNotice("Sleep timer: Live TV stopped")
    }

    override fun onRestart() {
        super.onRestart()
        // Service shortcuts may have been changed in the player's settings meanwhile.
        showRailServices()
        // So may Simple / Advanced Mode (the player's App window): the Settings tab and Live TV's controls follow it.
        if (ModeRules.needsReapply(appliedSimple, videoPrefs.simpleMode)) applyMode()
        // So may the user's glass (Settings › Look, the players' dimness presets): everything drawn again with it, once.
        if (shadesSeen != Glass.shadeChanges) {
            shadesSeen = Glass.shadeChanges
            Glass.redraw(window.decorView)
        }
        // The look or the accent was switched in the player while this screen was behind it.
        if (accentOn != Accent.now) applyAccent() else if (lookOn != Glass.on) applyLook() else return
        if (panel.isOpen) {
            Glass.overlay(panel.root, Glass.Kind.PANEL)
            panel.refresh()
        }
    }

    // ---- Profiles ---------------------------------------------------------------------------------------------------

    /** "Who's watching?" while it shows. */
    private var picker: ProfilePicker? = null
    /** It was shown at the start (Back leaves the app), not from the rail (Back closes it). */
    private var pickerAtStart = false
    /** Glass Home asked for Live TV while the profile picker showed: it opens after the pick. */
    private var liveAfterPicker = false

    /** The intent is Glass Home's Open FirePlayer: Live TV ([EXTRA_TAB] [TAB_LIVE]). */
    private fun opensLive(intent: Intent?): Boolean = intent?.getStringExtra(EXTRA_TAB) == TAB_LIVE
    /** The captions were showing when the picker covered them. */
    private var captionsUnderPicker = false
    /** The live picture was on Home or Search when the rail's picker stopped it, and its sound was off. */
    private var pipUnderPicker = false
    private var pipUnderPickerMuted = false
    /** The profile this screen shows ([applyProfile]); null while the picker at the start waits for one. */
    private var appliedProfile: String? = null
    /** Its kids settings as last applied ([ProfileRules.kidsState]): a change made in Edit profile is applied once. */
    private var appliedKids: String? = null
    /** The part of them the film pages and the rail were made for ([ProfileRules.kidsPagesState]). */
    private var appliedKidsPages: String? = null

    /** The current profile is a kids profile whose Live TV is hidden: no tab, no way in. */
    private fun liveHidden(): Boolean = LiveLimit.hidden(Profiles.of(this).current())

    override fun liveShown(): Boolean = !liveHidden()

    override fun homeCornerShown(): Boolean = PipRules.homeCorner(liveShown(), Prefs(this).liveOnHome)

    /** Live TV on Home as Home's pages were last made for it ([followLiveOnHome]). */
    private var appliedLiveOnHome: Boolean? = null

    /**
     * Settings › Picture-in-picture › Recent channels changed (here, or in the player's settings): Home's, Movies' and
     * TV Shows' layouts go, each keeping its place, and the page shown is made again at once for the new layout, on the
     * row and cards the viewer was on. The live picture, playing, plays on there ([PipRules.stopsAfterChange]).
     */
    private fun followLiveOnHome() {
        val on = Prefs(this).liveOnHome
        val before = appliedLiveOnHome
        appliedLiveOnHome = on
        if (before == null || before == on) return
        vodPages.remakeHomeLayouts()
        if (picker == null && vodPages.isVodTab(rail.selected) && rail.selected != NavRail.Tab.LIVE) {
            vodPages.show(rail.selected, service, studio)
            if (pipOn) showPip(fresh = false)
        }
    }

    /** The rail's circle: the picture decoded for it, and for which profile and picture stamp. */
    private var railPicture: android.graphics.Bitmap? = null
    private var railPictureKey: String? = null

    /** Profiles changed, here or elsewhere (a Glass Home resume in the player, a profile deleted in a settings window). */
    private val profileListener: (ProfileChange) -> Unit = { change ->
        val profiles = Profiles.of(this)
        when (change.what) {
            // With the picker up, it's the one to choose; otherwise the screen follows at once.
            ProfileChange.What.CURRENT -> if (picker != null) refreshPicker() else applyProfile(profiles.current().id)
            ProfileChange.What.LIST -> {
                showRailProfile()
                refreshPicker()
                // Its kids settings changed in Edit profile (with the picker up, it's applied when the picker goes).
                if (picker == null) reapplyKids()
            }
            ProfileChange.What.START -> Unit
        }
    }

    /**
     * The picker. From the rail ([atStart] false), the playing channel stops first, as when Live TV is left for another
     * tab. The pages under it are hidden while it covers them.
     */
    private fun openPicker(atStart: Boolean) {
        if (picker != null) return
        if (!atStart) {
            if (rail.selected == NavRail.Tab.LIVE) {
                live.endMultiview()
                live.leave(keepPlaying = false)
                placeVideo(null, 0f, false)
            } else {
                // The live picture on Home or Search stops as the screen stopping stops it: a picker closed without a
                // switch brings it back ([closePicker]).
                pipUnderPicker = pipOn
                pipUnderPickerMuted = pipMuted
                stopPip(closed = false)
            }
        }
        pickerAtStart = atStart
        val p = ProfilePicker(
            this, tokens,
            onPick = { id -> pickProfile(id) },
            onAdd = { settingsPanels.profileWindows.add { made -> openPickerWindow(ProfileWindows.EDIT, made.id) } },
            onManage = { openPickerWindow(ProfileWindows.MANAGE, null) },
        )
        // Under the settings window and the small windows, over everything else.
        root.addView(p, root.indexOfChild(panel.root), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        picker = p
        val profiles = Profiles.of(this)
        p.show(profiles.list(), focus = profiles.current().id)
        // At the start the screen isn't shown yet: the selection is put on the circle again once it is.
        root.post { if (picker === p && !p.hasFocus() && !panel.isOpen) p.focusProfile(Profiles.of(this).current().id) }
        pages.visibility = View.INVISIBLE
        captionsUnderPicker = captions.visibility == View.VISIBLE
        if (captionsUnderPicker) captions.visibility = View.INVISIBLE
    }

    /** Manage profiles, or a new profile's Edit profile, over the picker; the selection comes back to the picker after. */
    private fun openPickerWindow(title: String, id: String?) {
        panel.open(title, onClose = { if (id != null) picker?.focusProfile(id) else picker?.focusManage() }, wide = id != null) {
            if (id != null) settingsPanels.profileWindows.renderEdit(this, id) else settingsPanels.profileWindows.renderManage(this)
        }
    }

    private fun refreshPicker() {
        val p = picker ?: return
        p.show(Profiles.of(this).list())
    }

    /** OK on a profile in the picker. */
    private fun pickProfile(id: String) {
        // Saved first; with the picker up, its listener only redraws the picker.
        Profiles.of(this).setCurrent(id)
        closePicker()
    }

    /**
     * The picker goes (Back from the rail's, or a profile picked). The current profile is applied when the screen or the
     * library isn't on it (a pick of another, or a switch made while the picker showed: a Glass Home resume, the profile
     * in use deleted); otherwise back where it was.
     */
    private fun closePicker() {
        val now = Profiles.of(this).current().id
        if (ProfileRules.needsApply(now, appliedProfile, VodRepositories.existing()?.profile)) {
            applyProfile(now)
            return
        }
        val pipBack = pipUnderPicker
        removePicker()
        // Edit profile over the picker may have changed its kids settings (Live TV now hidden: Home shows instead).
        reapplyKids()
        // Live TV starts again as when its tab is shown; the live picture comes back as with the screen (onStart).
        if (rail.selected == NavRail.Tab.LIVE) {
            showTab(NavRail.Tab.LIVE)
        } else if (pipBack) {
            val back = PipRules.keepsPicture(pipPageOf(rail.selected)) && Prefs(this).pipKeep && live.keepAgain()
            if (back) showPip(fresh = false, muted = pipUnderPickerMuted) else placeVideo(null, 0f, false)
        }
        rail.focusProfile()
    }

    /** The picker goes, the current profile shown (a film's return to Search while it waited). */
    private fun takeCurrentProfile() {
        val now = Profiles.of(this).current().id
        if (ProfileRules.needsApply(now, appliedProfile, VodRepositories.existing()?.profile)) {
            applyProfile(now)
            return
        }
        removePicker()
        // Edit profile over the picker may have changed its kids settings, as for [closePicker].
        reapplyKids()
    }

    private fun removePicker() {
        val p = picker ?: return
        picker = null
        // Opened for Live TV (Glass Home): it shows once whatever the pick shows (Home) is up.
        if (liveAfterPicker) {
            liveAfterPicker = false
            root.post { backToLive() }
        }
        pipUnderPicker = false
        p.release()
        // The start's picker hid the rail: it shows again first, so the focus the picker held passes to it (as from the
        // rail's picker) and not to whatever the page under the picker has.
        if (pickerAtStart) setRailShown(true, 0L)
        root.removeView(p)
        pages.visibility = View.VISIBLE
        if (captionsUnderPicker) captions.visibility = View.VISIBLE
        captionsUnderPicker = false
    }

    /**
     * Profile [id] is now the one shown: its library, Home's services order and the rail's shortcuts, its pages made again
     * (the snapshot kept for a film's return is of the last one's Home), and the rail's circle. From the picker, or while
     * a film page shows, Home opens on it. Once per switch: nothing happens for the profile applied last while the library
     * is on it too.
     */
    private fun applyProfile(id: String) {
        if (!ProfileRules.needsApply(id, appliedProfile, VodRepositories.existing()?.profile)) return
        appliedProfile = id
        val fromPicker = picker != null
        removePicker()
        runCatching { VodRepositories.repository(this) }.getOrNull()?.let {
            it.useProfile(id)
            it.rowSettings.servicesReloaded()
        }
        showRailServices()
        appliedKids = ProfileRules.kidsState(Profiles.of(this).current())
        appliedKidsPages = ProfileRules.kidsPagesState(Profiles.of(this).current())
        live.profileChanged()
        // Each profile has its own Simple / Advanced Mode.
        applyMode()
        vodPages.releaseAll()
        dropSports()
        filmMode.forgetSnapshot()
        val home = fromPicker || vodPages.isVodTab(rail.selected)
        if (home) {
            serviceFrom = null
            studio = null
            showTab(NavRail.Tab.HOME)
        }
        if (rail.selected == NavRail.Tab.LIVE && liveHidden()) showTab(NavRail.Tab.HOME)
        rail.setLiveShown(!liveHidden())
        showRailProfile()
        if (home && !panel.isOpen) focusPage()
    }

    /**
     * The same profile's kids settings changed (Edit profile: Kids profile turned on or off, or its Live TV): Live TV,
     * the rail and the film pages follow, once per change. Nothing happens for any other change of the list; a change
     * of its chosen groups alone reaches only Live TV and Home's recent channels (each switch in the groups list is
     * one, so the pages aren't made again under the window).
     */
    private fun reapplyKids() {
        val p = Profiles.of(this).current()
        val state = ProfileRules.kidsState(p)
        if (state == appliedKids) return
        appliedKids = state
        val pagesState = ProfileRules.kidsPagesState(p)
        if (pagesState == appliedKidsPages) {
            live.profileChanged()
            vodPages.refreshRecent()
            return
        }
        appliedKidsPages = pagesState
        val hidden = LiveLimit.hidden(p)
        if (rail.selected == NavRail.Tab.LIVE && hidden) showTab(NavRail.Tab.HOME)
        if (pipOn && hidden) stopPip(closed = true)
        rail.setLiveShown(!hidden)
        live.profileChanged()
        showRailServices()
        settingsFollow()
        vodPages.releaseAll()
        dropSports()
        filmMode.forgetSnapshot()
        if (rail.selected.isService) {
            serviceFrom = null
            studio = null
            showTab(NavRail.Tab.HOME)
        } else if (vodPages.isVodTab(rail.selected)) {
            // Made again, with the kids rows or without them.
            showTab(rail.selected)
        }
    }

    /** The rail's profile row: the current profile, its picture decoded (small, off the main thread) when it has one. */
    private fun showRailProfile() {
        val p = Profiles.of(this).current()
        val key = if (p.pic != 0L) "${p.id}:${p.pic}" else null
        if (key == null || key != railPictureKey) railPicture = null
        rail.setProfile(p, railPicture)
        if (key == null || key == railPictureKey) {
            railPictureKey = key
            return
        }
        railPictureKey = key
        ProfileCircle.load(this, p, RAIL_PICTURE_SAMPLE) { bmp ->
            if (isDestroyed || railPictureKey != key) return@load
            railPicture = bmp
            rail.setProfile(Profiles.of(this).current(), bmp)
        }
    }

    // ---- Streaming services ---------------------------------------------------------------------------------------

    /** The services' and Sports' pages opened last, newest first, kept across restarts: they fill the shortcuts not pinned. */
    private var recentServices: List<Shortcut> = emptyList()
    /** What the rail's two shortcuts under Live TV show, top first (null: none there; empty: switched off). */
    private var railServices: List<Shortcut?> = emptyList()
    /** The service whose page shows on a service tab. */
    private var service: Service? = null
    /** The tab a service's page was opened from by a card: Back on the page goes back there. */
    private var serviceFrom: NavRail.Tab? = null

    /**
     * The rail's service shortcuts as Settings › Rows › Service shortcuts has them ([Services.railSlots]): the pinned
     * ones in their slots, the pages opened last in the others; Sports among them, in the first while it has no card on
     * Home. The page shown just now, a service's or Sports', moves to its shortcut's tab, or to the tab of a page with
     * none.
     */
    private fun showRailServices() {
        val prefs = Prefs(this)
        recentServices = Services.shortcuts(prefs.recentServices)
        // A kids profile has no service shortcuts (nor Home's Streaming Services row), and no Sports.
        railServices = if (Profiles.of(this).current().kids) emptyList()
            else Services.railSlots(prefs.serviceShortcuts, Services.shortcuts(prefs.pinnedServices), recentServices, locked = !prefs.sportsCard)
        rail.setServices(railServices.map { s ->
            when (s) {
                is Service -> NavRail.ServiceTab(s.label, iconOf(s), focusedIconOf(s))
                Sports -> NavRail.ServiceTab(Sports.label, R.drawable.ic_sports, null, tinted = true)
                null -> null
            }
        })
        (if (sportsOn) Sports else service)?.let { if (rail.selected.isService) rail.setSelected(tabOf(it)) }
        rail.standsIn = sportsOn && tabOf(Sports) == NavRail.Tab.SERVICE_PAGE
    }

    /** The tab [s]'s page shows on: its shortcut's, or the one for a page with no shortcut. */
    private fun tabOf(s: Shortcut): NavRail.Tab =
        NavRail.SERVICE_TABS.getOrNull(railServices.indexOf(s)) ?: NavRail.Tab.SERVICE_PAGE

    private fun iconOf(service: Service): Int = when (service) {
        Service.DISNEY -> R.drawable.ic_service_disney_plus
        Service.HULU -> R.drawable.ic_service_hulu
        Service.NETFLIX -> R.drawable.ic_service_netflix
        Service.HBO_MAX -> R.drawable.ic_service_hbo_max
        Service.APPLE_TV -> R.drawable.ic_service_apple_tv
        Service.PRIME_VIDEO -> R.drawable.ic_service_prime_video
    }

    /** A service's dark rail icon, for the light highlight while its tab holds focus; Hulu and Netflix keep their one icon. */
    private fun focusedIconOf(service: Service): Int? = when (service) {
        Service.DISNEY -> R.drawable.ic_service_disney_plus_focused
        Service.HBO_MAX -> R.drawable.ic_service_hbo_max_focused
        Service.APPLE_TV -> R.drawable.ic_service_apple_tv_focused
        Service.PRIME_VIDEO -> R.drawable.ic_service_prime_video_focused
        Service.HULU, Service.NETFLIX -> null
    }

    /**
     * [s]'s page opens: a visit, so it becomes the service visited last (once in the list; focus on its card is
     * none). It shows on its shortcut's tab, or, with no shortcut on the rail, on the tab of a page with none.
     */
    private fun showService(s: Service) {
        service = s
        sportsOn = false
        opened(s)
    }

    private fun opened(s: Shortcut) {
        recentServices = Services.visited(recentServices, s)
        Prefs(this).recentServices = Services.encode(recentServices)
        showRailServices()
        showTab(tabOf(s))
    }

    /** OK on a service's card (Home's Streaming Services row): its page opens, and Back on it comes back here. */
    override fun openService(service: Service) {
        val from = rail.selected
        showService(service)
        serviceFrom = from.takeIf { !it.isService }
        // As when a tab is entered from the rail: focus on its tab, then into the page, at once or when its rows have come.
        rail.focusSelected()
        focusPage()
    }

    /** A Home service card's small window pinned or unpinned one: the rail's shortcuts follow at once, shown with [show]. */
    override fun pinServices(pins: List<Shortcut>, show: Boolean) {
        val prefs = Prefs(this)
        prefs.pinnedServices = Services.encode(pins)
        if (show != prefs.serviceShortcuts) prefs.serviceShortcuts = show
        showRailServices()
    }

    // ---- Sports ([SportsPage]): on a service's tab, in place of its page ----------------------------------------------

    /** Sports is what the service tab shows. */
    private var sportsOn = false
    /** Its page, made as it opens; it goes with the hidden film pages ([releaseSports]). */
    private var sports: SportsPage? = null
    /** Where the viewer is on it: kept without the page, for the profile in use. */
    private var sportsTrail = SportsTrail()

    /** Sports' page opens: a visit, as a service's is ([showService]). A game's page opened from elsewhere is none ([openGame]). */
    private fun showSports() {
        sportsTrail.home()
        sportsOn = true
        opened(Sports)
    }

    /** OK on Sports' card (Home's Streaming Services row): its page opens, and Back on it comes back here. */
    override fun openSports() {
        val from = rail.selected
        showSports()
        serviceFrom = from.takeIf { !it.isService }
        rail.focusSelected()
        focusPage()
    }

    /** The tab a game's page was opened from: Home's row, or Live TV search, where [gameWords] had found it. */
    private var gameFrom = NavRail.Tab.SEARCH
    private var gameWords = ""

    /** A game in Home's row, or one Live TV search found: its page, which Back leaves for that one as it was ([leaveSports]). */
    override fun openGame(game: Game) {
        gameFrom = rail.selected
        gameWords = vodPages.current?.keepSearch().orEmpty()
        serviceFrom = null
        sportsTrail.visit(SportsTrail.OfGame(game), searched = sportsSearch)
        sportsOn = true
        showTab(tabOf(Sports))
        rail.focusSelected()
        focusPage()
    }

    override fun leaveSports() {
        // As it was for the search this game was found in: another may have been opened from the game's page meanwhile.
        sportsSearch = sportsTrail.searched
        showTab(gameFrom)
        vodPages.current?.searchAgain(gameWords)
        rail.focusSelected()
        focusPage()
    }

    /** Search was opened from Sports (a game's page, with its words, or the rail): what's open there waits for Back ([leaveSearch]). */
    private var sportsSearch = false

    override fun searchChannels(words: String) = openSearch(SearchKind.LIVE, words, sports = true)

    private fun sportsPage(): SportsPage = sports ?: SportsPage(this, this, sportsTrail).also {
        sports = it
        pages.addView(it.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (shellStarted) it.start()
    }

    private fun sportsWindows() = SportsWindows(this, panel, placed = { showRailServices() }, grouped = { liveSettings.groupsChanged() }, busy = ::liveBusy)

    /** One of Sports' windows over its page; focus returns where it was, or to the games that came with the choice. */
    override fun openSports(ask: SportsWindows.Ask) {
        val page = sports ?: return
        val back = currentFocus
        stepBack(page.root)
        sportsWindows().open(ask) {
            stepForward(page.root)
            page.chosen()
            if (back == null || !back.isShown || !back.requestFocus()) focusPage()
        }
    }

    /** Out of sight, Sports' page and the games read for it go; it opens again where the viewer left it. */
    private fun releaseSports() {
        if (sportsOn) return
        sports?.let {
            it.release()
            pages.removeView(it.root)
        }
        sports = null
        SportsHub.letGo()
    }

    /** Another profile's (or none, for a kids one): Sports opens anew. */
    private fun dropSports() {
        LogoImport.stop()
        sportsOn = false
        sportsTrail = SportsTrail()
        releaseSports()
    }

    /** The Disney+ studio whose page shows over the service's, opened from its card there; null: the service's own page. */
    private var studio: Brand? = null

    /** OK on a studio's card (Disney+'s row): its page of rows opens over the service's, and Back comes back to the card. */
    override fun openStudio(brand: Brand) {
        if (!rail.selected.isService || service == null) return
        studio = brand
        vodPages.show(rail.selected, service, brand)
        // The live picture goes with the page shown: into the studio page's own window.
        if (pipOn) showPip(fresh = false)
        rail.focusSelected()
        focusPage()
    }

    /** Back on a studio's page: the service's page again, as it was left, on the studio's card. False otherwise. */
    private fun backFromStudio(): Boolean {
        if (studio == null || !rail.selected.isService) return false
        studio = null
        vodPages.show(rail.selected, service)
        if (pipOn) showPip(fresh = false)
        rail.focusSelected()
        focusPage()
        return true
    }

    /** Back on a service's page opened from a card: the page it was opened from, on that card. False otherwise. */
    private fun backFromService(): Boolean {
        val to = serviceFrom?.takeIf { rail.selected.isService } ?: return false
        serviceFrom = null
        showTab(to)
        rail.focusSelected()
        focusPage()
        return true
    }

    // ---- Tabs -----------------------------------------------------------------------------------------------------

    private fun showTab(tab: NavRail.Tab) {
        // A kids profile's Live TV hidden: every way in (the rail, the picker, Home's recents, search) comes to Home.
        if (tab == NavRail.Tab.LIVE && liveHidden()) return showTab(NavRail.Tab.HOME)
        if (!tab.isService) sportsOn = false
        // A game that search found is a visit from it; anywhere else, the search is over.
        if (tab != NavRail.Tab.SEARCH && !(sportsOn && sportsTrail.visiting)) sportsSearch = false
        // Live TV in front leaves no spare time (entering it is a busy edge, before its page shows).
        SpareRoom.liveTab(tab == NavRail.Tab.LIVE)
        val from = rail.selected
        // A tab chosen anew shows its own page, never a studio's left open.
        studio = null
        rail.setSelected(tab)
        rail.standsIn = sportsOn && tab == NavRail.Tab.SERVICE_PAGE
        // Live TV's rail is a strip attached to the screen's edge; every other tab's a floating window. It moves from
        // one to the other as Live TV is entered or left.
        rail.setAttached(tab == NavRail.Tab.LIVE, animate = true)
        pageInset(tab)
        if (tab != NavRail.Tab.LIVE) setRailShown(true, 0L)
        val isLive = tab == NavRail.Tab.LIVE
        live.root.visibility = if (isLive) View.VISIBLE else View.GONE
        settingsPage.visibility = if (tab == NavRail.Tab.SETTINGS) View.VISIBLE else View.GONE
        if (::settingsPip.isInitialized) {
            settingsPip.shown = tab == NavRail.Tab.SETTINGS
            settingsPip.sync()
        }
        // Settings opening: an add-on not checked (or used) for a day is checked now, so Add-ons shows it fresh.
        if (tab == NavRail.Tab.SETTINGS && from != tab) runCatching { app.fireplayer.vod.Sources.get(this).checks?.checkStale() }
        // Search, Home, Movies, TV Shows or My List (the others hidden, their pictures let go), or Sports.
        if (!sportsOn) {
            sports?.hide()
            // What was opened there closes, but for Live TV (a game's channel may be what plays there) and a search from there.
            if (tab != NavRail.Tab.LIVE && !sportsSearch) sportsTrail.close()
        }
        vodPages.show(tab, service.takeIf { !sportsOn })
        if (sportsOn) sportsPage().show()
        // Live TV in front a while: what the other tabs left in memory goes (LiveRoom).
        armLiveRoom(isLive, full = false)
        if (isLive) {
            // The live picture on Home or Search comes back into the guide's miniature, still playing, with its sound
            // (and its video at once, if it was let go of out of sight).
            player.pictureComing()
            if (pipOn) endPip()
            live.start()
        } else {
            // Multiview lives inside Live TV's full screen: leaving the tab closes it for good.
            live.endMultiview()
            // A playing channel follows to every other tab, top right (PipRules), in the same place on each.
            val to = pipPageOf(tab)
            val keep = if (from == NavRail.Tab.LIVE) {
                val prefs = Prefs(this)
                live.leave(PipRules.keepOnLeavingLive(prefs.pipKeep, to, playing = player.currentKey != null, multiview = live.multiviewActive, paused = player.paused))
            } else {
                (pipOn && PipRules.whenGoingTo(to) == PipRules.Move.KEEP).also { if (pipOn && !it) stopPip(closed = false) }
            }
            if (keep) showPip(fresh = from == NavRail.Tab.LIVE) else placeVideo(null, 0f, false)
        }
    }

    /** The picture was full screen when the release below was last set going. */
    private var roomFull = false
    private val liveRoom = Runnable { freeLiveRoom() }
    private val liveRoomStale = Runnable { if (rail.selected == NavRail.Tab.LIVE) app.fireplayer.player.GraphicsTrim.trim() }

    /** Lets go of what's out of sight [LiveRoom.dueMs] after Live TV is in front ([on]) or its picture went [full]. */
    private fun armLiveRoom(on: Boolean, full: Boolean) {
        root.removeCallbacks(liveRoom)
        root.removeCallbacks(liveRoomStale)
        roomFull = on && full
        if (on) root.postDelayed(liveRoom, app.fireplayer.playback.LiveRoom.dueMs(full))
        // Live TV in front [LiveRoom.TAB_MS], full screen or not (counted from when it came in front, not reset by
        // full screen coming and going): the film pages behind it go too ([liveSettled]).
        if (!on) {
            root.removeCallbacks(liveSettled)
            liveSettledArmed = false
        } else if (!liveSettledArmed) {
            liveSettledArmed = true
            root.postDelayed(liveSettled, app.fireplayer.playback.LiveRoom.TAB_MS)
        }
    }

    private var liveSettledArmed = false

    /**
     * Someone settled in to watch Live TV: the film pages hidden behind it (none shows while Live TV is in front) go
     * altogether with their glass, keeping their places ([app.fireplayer.vod.ui.VodPages.releaseHidden]); Home's own
     * stays, as the live picture goes there. The guide, its logos, the wallpaper and the glass drawings kept for the
     * guide stay: nothing on screen goes.
     */
    private val liveSettled = Runnable {
        liveSettledArmed = false
        if (rail.selected == NavRail.Tab.LIVE && !isFinishing) {
            val pages = vodPages.releaseHidden()
            releaseSports()
            if (pages > 0) android.util.Log.i("FirePlayerLive", "Live memory (Live TV a while): $pages film pages out of sight let go")
        }
    }

    /**
     * Live TV's memory (measured: 397 MB, 208 MB of it graphics, with a channel selected): the pages' pictures still
     * kept in memory, the page glass's copies while the picture is full screen and no window shows, and the graphics
     * no window draws any more. Nothing on screen goes; it all comes back as it's shown again.
     */
    private fun freeLiveRoom() {
        if (rail.selected != NavRail.Tab.LIVE || isFinishing) return
        val full = pictureFull
        val (pictures, bytes) = ImageLoader.trimLarger(app.fireplayer.playback.LiveRoom::isLarge)
        val glass = full && !overlayOpen() && behind?.trimIfIdle() == true
        // Android's own trim drops the guide's drawing caches too (drawn again next frame): only under the full-screen
        // picture. The other way (only what went unused half a minute) is safe with the guide on screen.
        val trim = app.fireplayer.player.GraphicsTrim
        val graphics = (full || trim.staleOnly) && trim.trim()
        // Where Android only lets go of what went unused for half a minute, it's asked again once that's passed.
        if (graphics && trim.staleOnly) root.postDelayed(liveRoomStale, trim.STALE_MS + 1_000L)
        android.util.Log.i("FirePlayerLive", app.fireplayer.playback.LiveRoom.line(full, pictures, bytes, glass, graphics))
    }

    private fun focusPage() {
        when (rail.selected) {
            NavRail.Tab.LIVE -> live.takeFocus()
            NavRail.Tab.SETTINGS -> settingsRows.firstOrNull()?.requestFocus()
            // Search, Home, Movies, TV Shows, My List; Sports.
            else -> if (sportsOn) sports?.takeFocus() else vodPages.current?.takeFocus()
        }
    }

    /** The settings window was open over the live picture when last looked (focus goes in and out with it). */
    private var pipUnderPanel = false

    /** Focus stayed on the rail's Live TV a moment: the picture may be about to show there. */
    private val liveRowDwell = Runnable { player.pictureComing() }

    private val focusWatcher = ViewTreeObserver.OnGlobalFocusChangeListener { _, now ->
        val inRail = now != null && isInside(now, rail)
        rail.setExpanded(inRail)
        // Focus resting on the rail's Live TV: the picture may be about to show there, so a video let go of comes
        // back now. Only once it rests there: passing over the row on the way to another must not bring the video
        // back (a plain stream reconnects for it). Opening Live TV brings it back anyway.
        root.removeCallbacks(liveRowDwell)
        if (inRail && rail.tabOf(now!!) == NavRail.Tab.LIVE) root.postDelayed(liveRowDwell, LIVE_ROW_DWELL_MS)
        // The settings window opened over the live picture's page, or closed: it plays on unseen under it meanwhile
        // (the window's glass would show it through its blur).
        if (pipOn && panel.isOpen != pipUnderPanel) {
            pipUnderPanel = panel.isOpen
            pipMoved()
        }
    }

    private fun isInside(v: View, parent: View): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === parent) return true
            p = p.parent as? View
        }
        return false
    }

    // ---- Settings tab ---------------------------------------------------------------------------------------------

    /** The Settings tab's rows, column by column: App settings' categories, then Open a link. */
    private val settingsRows = ArrayList<View>()

    /** The Simple / Advanced Mode the Settings tab was made for (null until it's made), and whether for a kids profile. */
    private var appliedSimple: Boolean? = null
    private var appliedKidsRows = false

    private val kidsProfile: Boolean get() = Profiles.of(this).current().kids

    /**
     * Simple / Advanced Mode, the current profile's ([Prefs.simpleMode]), switched or another profile's: the live
     * controls and the Settings tab follow. Nothing playing is touched.
     */
    private fun applyMode() {
        live.applyMode()
        settingsFollow()
    }

    /**
     * The Settings tab is made again when it lists other rows now: TiviMate titles and Open a link are Advanced Mode's
     * (their settings keep working either way), and a kids profile has no Sports.
     */
    private fun settingsFollow() {
        if (!::settingsPage.isInitialized || appliedSimple == videoPrefs.simpleMode && appliedKidsRows == kidsProfile) return
        val index = pages.indexOfChild(settingsPage)
        val params = settingsPage.layoutParams
        val visibility = settingsPage.visibility
        val alpha = settingsPage.alpha
        val focused = settingsRows.firstOrNull { it.hasFocus() }?.let { rowLabel(it) }
        pages.removeView(settingsPage)
        settingsRows.clear()
        settingsPage = buildSettingsPage().apply {
            this.visibility = visibility
            this.alpha = alpha
        }
        pages.addView(settingsPage, index, params)
        if (focused != null) (settingsRows.firstOrNull { rowLabel(it) == focused } ?: settingsRows.firstOrNull())?.requestFocus()
    }

    private fun rowLabel(row: View): String? = (row as? PageRow)?.text?.text?.toString()

    /**
     * The Settings tab: a row for each category of App settings ([SettingsCategory]), each opening its own window,
     * and Open a link last. Rows that don't fit one column under the title go on in a second ([settingsColumns]).
     */
    private fun buildSettingsPage(): LinearLayout {
        // No title above them (the rail names the tab: the user's answer of 2026-12-11).
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Simple Mode leaves out TiviMate titles and Open a link ([ModeRules]); Advanced Mode lists them all.
        val simple = videoPrefs.simpleMode
        appliedSimple = simple
        val kids = kidsProfile
        appliedKidsRows = kids
        val rows = SettingsCategory.entries.filter { ModeRules.showsCategory(simple, it, kids) }.map { category ->
            SettingsRow(category.title, category.icon) { from -> openCategory(category, from) }
        } + listOfNotNull(SettingsRow(SettingsCategory.OPEN_A_LINK, R.drawable.ic_link) { openLink() }.takeIf { ModeRules.showsOpenLink(simple) })
        val columns = SettingsCategory.inColumns(rows, settingsColumns(rows.size))
        val side = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        // Its own width (the columns'): left to match the page, it would only get the title's width, as the page is
        // as wide as its widest child.
        page.addView(side, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Narrower in two columns, so the second stays clear of the settings window (its left edge is about 644 dp in)
        // and of the live picture at Search's spot ([VodSizes.SETTINGS_COLUMN_W]).
        val width = tokens.dp(if (columns.size > 1) VodSizes.SETTINGS_COLUMN_W else ONE_COLUMN_DP.toFloat())
        columns.forEachIndexed { i, column ->
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            side.addView(list, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = tokens.dp(VodSizes.SETTINGS_COLUMN_GAP)
            })
            val last = i == columns.lastIndex
            for (row in column) settingsRows += addRow(list, row.label, row.icon, row.onClick, toPip = last)
        }
        return page
    }

    private class SettingsRow(val label: String, val icon: Int, val onClick: (View) -> Unit)

    /**
     * Columns for the Settings tab's [rows], from addRow's sizes: each row 44 dp and 8 dp under it, and 27 dp kept clear
     * above and below (the 5% a TV may cut off); no title since 2026-12-11. On the Fire TV's 960 x 540 dp screen nine
     * rows fit a column (486 dp): sixteen rows go in two columns, so nothing has to scroll.
     */
    private fun settingsColumns(rows: Int): Int {
        val metrics = resources.displayMetrics
        return SettingsCategory.columnsFor(
            rows, screenDp = (metrics.heightPixels / metrics.density).toInt(), rowDp = ROW_DP, gapDp = ROW_GAP_DP,
            titleDp = 0, edgeDp = SAFE_EDGE_DP,
        )
    }

    /** A category's own window; the page dims while it's open and focus comes back to [from] when it closes. */
    private fun openCategory(category: SettingsCategory, from: View) {
        when (category) {
            SettingsCategory.PLAYLISTS_EPG -> liveSettings.openPlaylistsAndEpg(onClose = { restore(from) }).also { stepBack(settingsPage) }
            SettingsCategory.LIVE_TV -> liveSettings.openLiveOptions(onClose = { restore(from) }).also { stepBack(settingsPage) }
            SettingsCategory.SPORTS -> sportsWindows().open(SportsWindows.Ask.SETTINGS, onClose = { restore(from) }).also { stepBack(settingsPage) }
            else -> openPanel(category.title, from) { settingsPanels.renderCategory(this, category) }
        }
    }

    /**
     * [page] steps back behind a window opened over it. Classic: it fades to about a third (the classic window is
     * partly see-through), as one layer, drawn once rather than each frame and dropped when the fade ends. Glass: it
     * stays as it is, since the window's glass shows that very page, blurred, under its own tint; fading it too would
     * darken the glass twice.
     */
    private fun stepBack(page: View, layer: Boolean = true) {
        if (Glass.on) return
        val fade = page.animate().alpha(0.35f).setDuration(160)
        if (layer) fade.withLayer()
        fade.start()
    }

    /** [page] comes forward again as the window over it closes (nothing to do if it never stepped back). */
    private fun stepForward(page: View, layer: Boolean = true) {
        page.animate().cancel()
        if (page.alpha == 1f) return
        val fade = page.animate().alpha(1f).setDuration(160)
        // Glass (switched on while the page was stepped back): no layer, as the closing window's glass may still copy
        // the page, and a page held as a layer would be drawn full size for that copy.
        if (layer && !Glass.on) fade.withLayer()
        fade.start()
    }

    private fun restore(from: View) {
        stepForward(settingsPage)
        // The row it was opened from, if it's on screen (Menu can open Settings over the Live TV tab); the same row made
        // again when Simple / Advanced Mode was switched in the window.
        val again = if (from.isShown) from else rowLabel(from)?.let { label -> settingsRows.firstOrNull { rowLabel(it) == label && it.isShown } }
        if (again != null) again.requestFocus() else focusPage()
    }

    private fun openPanel(title: String, from: View, render: SidePanel.() -> Unit) {
        // The menu steps back while a window is open, so the window stands out.
        stepBack(settingsPage)
        panel.open(title, onClose = { restore(from) }, render = render)
    }

    /** From the Live TV tab with no playlists: the Playlists window. */
    override fun openPlaylists() {
        liveSettings.openPlaylists(onClose = { live.takeFocus() })
    }

    /** Live FirePlayer Settings over the Live TV tab; focus returns where it was when it closes. */
    override fun openPlayerSettings(onClosed: (() -> Unit)?) {
        val back = currentFocus
        // The guide steps back while the window is open (the classic window is see-through), as the Settings tab does.
        stepBack(live.root, layer = false)
        liveSettings.openPlayerSettings(settingsPanels, onClose = {
            stepForward(live.root, layer = false)
            when {
                // Live TV went from under the window (Kids profile turned on there, its Live TV hidden): Home shows.
                rail.selected != NavRail.Tab.LIVE -> focusPage()
                onClosed != null -> onClosed()
                back != null && back.isShown -> back.requestFocus()
                else -> focusPage()
            }
        })
    }

    /**
     * Subtitle style over the full-screen live picture, the window the film player opens: each change shows on the
     * captions at once (example text stands in while none are on screen).
     */
    override fun openSubtitleStyle(onClosed: () -> Unit) {
        captionPreview = true
        showCues(player.currentCues)
        panel.open("Subtitle style", onClose = {
            captionPreview = false
            showCues(player.currentCues)
            onClosed()
        }) {
            settingsPanels.renderSubtitleStyle(this, onStyleChanged = { applyCaptionStyle() }, onAssChanged = { applyCaptionStyle() })
        }
    }

    /** Subtitle style's window is open over the picture: with no captions on screen, example text shows the style. */
    private var captionPreview = false

    /** The live captions in the Subtitle style as it is now (it was changed), those on screen with them. */
    private fun applyCaptionStyle() {
        captionStyler.apply(captions, SubtitlePresets(Prefs(this)).active())
        showCues(player.currentCues)
    }

    /** Assign favorites over the Live TV tab (from the guide); focus returns where it was when it closes. */
    override fun openAssignFavorites(playlistId: String, groupId: String?, channel: ChannelKey?) {
        // A window already open closes first, so its own close runs (its focus, the guide brightening again).
        if (panel.isOpen) panel.close()
        val back = currentFocus
        // The guide steps back while the window is open, as for Live FirePlayer Settings: one fade, drawn as one layer.
        stepBack(live.root)
        liveSettings.openAssignFavorites(playlistId, groupId, channel, onClose = {
            stepForward(live.root)
            // Back where it was. A popup it came from is gone by now, and a row of the groups column may show another
            // group after the guide read its data again: then the page puts focus back on its current entry.
            if (back != null && back.isShown && !isInside(back, live.sidebar)) back.requestFocus() else focusPage()
        })
    }

    /** A window of the viewer's own groups, over Live TV or Search ([GroupWindows]); focus returns as for Assign favorites. */
    override fun openGroups(ask: GroupWindows.Ask) {
        if (panel.isOpen) panel.close()
        val back = currentFocus
        val page = live.root.takeIf { rail.selected == NavRail.Tab.LIVE }
        page?.let { stepBack(it) }
        liveSettings.openGroups(ask, onClose = {
            page?.let { stepForward(it) }
            if (back != null && back.isShown && !isInside(back, live.sidebar)) back.requestFocus() else focusPage()
        })
    }

    /** Manage groups over the Live TV tab (a group's held window); focus returns to the page when it closes. */
    override fun openManageGroups(playlistId: String, groupId: String?) {
        if (panel.isOpen) panel.close()
        val back = currentFocus
        stepBack(live.root)
        liveSettings.openManageGroups(playlistId, groupId, onClose = {
            stepForward(live.root)
            // The column's rows may show other groups after the edits made there (hidden, moved): then the page puts
            // focus back on its current entry.
            if (back != null && back.isShown && !isInside(back, live.sidebar)) back.requestFocus() else focusPage()
        })
    }

    private fun openLink() {
        SidePanel.prompt(this, "Video link", "", inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { text ->
            var link = text.trim()
            if (link.isEmpty()) return@prompt
            // "example.com/movie.mkv" typed without http:// still opens.
            if (!Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(link)) link = "http://$link"
            val scheme = Uri.parse(link).scheme?.lowercase()
            if (scheme !in PLAYABLE_SCHEMES) {
                FireDialog.ask(this, "FirePlayer can't open $scheme:// links.", listOf<Pair<String, () -> Unit>>("OK" to {}))
                return@prompt
            }
            // A film starts: live playback stops (design-layout).
            player.stop()
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link), this, PlayerActivity::class.java)
            SpareRoom.filmAsked()
            startActivity(intent)
        }
    }

    private fun addRow(list: LinearLayout, label: String, icon: Int, onClick: (View) -> Unit, toPip: Boolean = false): View {
        val density = resources.displayMetrics.density
        val row = PageRow(this, icon).apply { text.text = label }
        row.setOnClickListener { onClick(it) }
        // Up from the top row of a column goes to its bottom one and the other way round, like the settings lists;
        // left and right go across, to the row beside it (or the rail); Right from the last column, to the live
        // picture's strip while it plays here ([toPip]).
        row.setOnKeyListener { v, keyCode, event ->
            if (toPip && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_DOWN && ::settingsPip.isInitialized &&
                settingsPip.focusStrip(v)
            ) {
                true
            } else {
                Rows.verticalNav(list, v, keyCode, event)
            }
        }
        list.addView(
            row,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = (ROW_GAP_DP * density).toInt() },
        )
        return row
    }

    // ---- Look -----------------------------------------------------------------------------------------------------

    /** Gives the shell the look Settings now has (the settings window redraws its own). */
    private fun applyLook() {
        lookOn = Glass.on
        // Each look has its own background.
        wallpaper.glassLook = Glass.on
        // The rail's and Settings tab's glass blur the wallpaper (never the film, never dimmed), even when the look
        // changes over full screen; the live page re-makes its controls over the film itself.
        val film = filmOn
        filmOn = false
        for (row in settingsRows) (row as? PageRow)?.applyLook()
        if (::settingsPip.isInitialized) settingsPip.box.applyLook()
        rail.applyLook()
        filmOn = film && Glass.on
        live.applyLook()
        vodPages.applyLook()
        sports?.applyLook()
        root.jumpDrawablesToCurrentState()
        clipForLook()
        // A page that stepped back behind a classic window comes forward if the look is switched to glass meanwhile:
        // the glass window shows it blurred, never faded as well (stepBack).
        if (Glass.on && ::settingsPage.isInitialized) {
            settingsPage.animate().cancel()
            settingsPage.alpha = 1f
            live.root.animate().cancel()
            live.root.alpha = 1f
        }
    }

    /** Another accent is in use (Settings › Look › Accent color): this screen takes it, as it takes a look. */
    private fun applyAccent() = AccentLook.change(this) {
        accentOn = Accent.now
        applyLook()
    }

    /** The glass settings window's shadow falls outside it, which this screen would otherwise cut off. */
    private fun clipForLook() {
        (panel.root.parent as? ViewGroup)?.clipChildren = !Glass.on
    }

    // ---- Live video placement (LivePage.Host) ---------------------------------------------------------------------

    override fun placeVideo(rect: RectF?, radius: Float, full: Boolean, animateMs: Long) {
        videoTarget = rect?.let { RectF(it) }
        // Captions follow the Subtitle style setting, read again each time full screen opens.
        if (full && !videoFull) captionStyler.apply(captions, SubtitlePresets(Prefs(this)).active())
        if (!full) captionPreview = false
        videoFull = full
        videoRadius = radius
        layoutVideo(animateMs)
        applyLiveDim()
    }

    /*
     * Moving smoothly (miniature <-> full screen, Android 7 and later, where a SurfaceView follows its view
     * transforms). The surface keeps its layout while the picture moves, and its transforms (scale and translation
     * from its top left) show it on the way, so it's never resized frame by frame; the wallpaper's hole follows it,
     * its corners rounding off or back, and full screen's dimmer fades with it. At the end the surface is laid out
     * where the picture stopped, untransformed: its one resize, made once the picture is exactly there. (Resized at
     * the start instead, the surface would flash at the wrong size for a frame: Fire OS sets a resized surface's
     * place without its transform and only puts the transform back on the next frame.) Captions, full screen's
     * dimmer and Display size's full-screen picture are the end's: they apply when it's reached.
     */
    private val motion = app.fireplayer.live.ui.PictureMotion()
    /** Where the surface is laid out; null while hidden. While the picture moves, its transforms show it elsewhere. */
    private var laidAt: LivePicture.Placement? = null
    private var mover: android.animation.ValueAnimator? = null
    /** Full screen as it shows: reached once a move there has ended. Captions and the dimmer wait for it. */
    private var pictureFull = false
    private val endHole = app.fireplayer.live.ui.PictureMotion.Box()
    private val holeNow = RectF()
    private val transformNow = FloatArray(4)
    /** Screen dimmer's display amount (0 to 1) as last read; it shows as much of it as of full screen. */
    private var dimDisplay = 0f
    /** Fast out, slow in: the picture sets off briskly and settles gently into place. */
    private val moveEasing by lazy { android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f) }
    private val moveFrame = android.animation.ValueAnimator.AnimatorUpdateListener { showMove(it.animatedFraction) }
    private val moveEnd = object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: android.animation.Animator) {
            // A move cancelled for another one: that one carries on from where this one stood.
            if (mover !== animation) return
            mover = null
            layoutVideo()
        }
    }

    /**
     * The surface fits the video's shape inside its target (black bars come from the window behind it). Full screen
     * follows Display size, the VOD player's saved choice ([LivePicture]); a picture bigger than the screen (Fill
     * screen, Zoom) starts above and left of it and the screen crops it.
     *
     * With [animateMs] the picture moves there from where it is over that time (see [motion]). Placed again while
     * it moves (a layout pass, the picture's shape now known), it heads for the new place in the time left.
     */
    private fun layoutVideo(animateMs: Long = 0L) {
        val target = when {
            videoFull -> RectF(0f, 0f, root.width.toFloat(), root.height.toFloat())
            else -> videoTarget
        }
        if (target == null || target.isEmpty) {
            hideVideo()
            return
        }
        val size = player.status().videoSize
        val aspect = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
        val mode = if (videoFull) videoPrefs.displayMode else PictureFit.NORMAL
        // The live picture on Home and Search fills its 16:9 window when the channel is 16:9 (no hairline of bars).
        val at = LivePicture.place(target.left, target.top, target.width(), target.height(), aspect, videoFull, mode, fill = pipOn && !videoFull)
        val radius = if (videoFull) 0f else videoRadius
        endHole.set(target.left, target.top, target.right, target.bottom)
        val running = mover
        // Already on its way there: it carries on undisturbed.
        if (running != null && motion.endsAt(at, endHole, radius, videoFull)) return
        val ms = when {
            animateMs > 0 -> animateMs
            running != null -> maxOf(running.duration - running.currentPlayTime, app.fireplayer.live.ui.PictureMotion.MIN_RETARGET_MS)
            else -> 0L
        }
        val canMove = ms > 0 && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
            laidAt != null && surface.visibility == View.VISIBLE && !motion.isAt(at, endHole, radius, videoFull)
        if (canMove) {
            startMove(at, radius, ms)
        } else {
            stopMove()
            settleVideo(at, target, radius)
        }
    }

    private fun hideVideo() {
        stopMove()
        motion.clear()
        laidAt = null
        pictureFull = false
        wallpaper.setHole(null, 0f, full = multiviewOn)
        busy.away()
        resetTransform()
        if (surface.visibility != View.INVISIBLE) {
            val lp = surface.layoutParams as FrameLayout.LayoutParams
            lp.width = 1; lp.height = 1; lp.leftMargin = 0; lp.topMargin = 0
            surface.layoutParams = lp
            surface.visibility = View.INVISIBLE
        }
        captions.setCues(emptyList())
        captions.visibility = View.GONE
        showDimmer()
        noteSeen()
    }

    /** The picture at [at] at once (or at the end of a move): laid out there, untransformed, the hole around [target]. */
    private fun settleVideo(at: LivePicture.Placement, target: RectF, radius: Float) {
        motion.settle(at, endHole, radius, videoFull)
        resetTransform()
        val moved = laidAt != at
        if (moved || surface.visibility != View.VISIBLE) {
            val lp = surface.layoutParams as FrameLayout.LayoutParams
            lp.width = at.width
            lp.height = at.height
            lp.leftMargin = at.left
            lp.topMargin = at.top
            lp.gravity = Gravity.TOP or Gravity.START
            surface.layoutParams = lp
        }
        laidAt = at
        surface.visibility = View.VISIBLE
        wallpaper.setHole(target, radius, full = videoFull)
        busy.place(target.centerX(), target.centerY(), if (videoFull) 1f else 0f)
        // The live picture on Home or Search: where the page has moved its box, or unseen while it's covered.
        if (pipOn && !videoFull) showPipShift()
        pictureFull = videoFull
        // Full screen a moment: what's out of sight lets go of its memory (LiveRoom); back in the guide, the tab's wait.
        if (videoFull != roomFull && rail.selected == NavRail.Tab.LIVE) armLiveRoom(true, videoFull)
        // The full-screen controls' glass shows a copy of the picture: one of it where it is now.
        if (moved && filmOn) film?.frameChanged()
        // Captions only over the full-screen picture (in the miniature they'd be too small to read), and only over
        // the part of it on screen.
        if (videoFull) {
            val shown = LivePicture.onScreen(at, root.width, root.height)
            captions.layoutParams = FrameLayout.LayoutParams(shown.width, shown.height).apply {
                leftMargin = shown.left; topMargin = shown.top; gravity = Gravity.TOP or Gravity.START
            }
            captions.visibility = View.VISIBLE
            // What's on screen already, not just from the next line on.
            showCues(player.currentCues)
        } else {
            captions.setCues(emptyList())
            captions.visibility = View.GONE
        }
        showDimmer()
        noteSeen()
    }

    /** The picture sets off from where it is now (mid-move too) towards [at], arriving in [ms]. */
    private fun startMove(at: LivePicture.Placement, radius: Float, ms: Long) {
        stopMove()
        motion.start(at, endHole, radius, videoFull)
        // Captions come back at full screen's end; none on the way.
        pictureFull = false
        captions.setCues(emptyList())
        captions.visibility = View.GONE
        surface.pivotX = 0f
        surface.pivotY = 0f
        val move = android.animation.ValueAnimator.ofFloat(0f, 1f)
        move.duration = ms
        move.interpolator = moveEasing
        move.addUpdateListener(moveFrame)
        move.addListener(moveEnd)
        mover = move
        // Where it starts, in this very frame (no frame shows anything else).
        showMove(0f)
        move.start()
    }

    private fun stopMove() {
        val move = mover ?: return
        mover = null
        move.cancel()
    }

    /** One frame of a move, [f] of the way (eased): the surface's transform, the wallpaper's hole and the dimmer. */
    private fun showMove(f: Float) {
        val laid = laidAt ?: return
        motion.at(f)
        app.fireplayer.live.ui.PictureMotion.transform(laid, motion.picture, transformNow)
        surface.scaleX = transformNow[0]
        surface.scaleY = transformNow[1]
        surface.translationX = transformNow[2]
        surface.translationY = transformNow[3]
        val hole = motion.hole
        holeNow.set(hole.left, hole.top, hole.right, hole.bottom)
        // Not full screen until the end: the wallpaper shows around the picture all the way.
        wallpaper.setHole(holeNow, motion.radius, full = false)
        // The buffering symbol stays on the picture's middle and grows with it (translation and scale only).
        busy.place(holeNow.centerX(), holeNow.centerY(), motion.fullness)
        showDimmer()
    }

    private fun resetTransform() {
        surface.scaleX = 1f
        surface.scaleY = 1f
        surface.translationX = 0f
        surface.translationY = 0f
    }

    /** Full screen's dimmer, as much of it as of full screen shows (all of it there, fading in and out on the way). */
    private fun showDimmer() {
        val alpha = dimDisplay * motion.fullness
        liveDimmer.alpha = alpha
        liveDimmer.visibility = if (alpha > 0f) View.VISIBLE else View.GONE
    }

    /**
     * Screen dimmer, as the VOD player's applyDim: the full-screen live picture and its captions darken by the preset's
     * display dimness (never the miniature, the controls or the windows), and the glass over it takes the preset's glass
     * tint and glass dimness (Playback glass, [GlassShades.apply]). Only glass showing the live picture is dimmed
     * ([glassShowsFilm]); the guide's glass over the wallpaper never is.
     */
    private fun applyLiveDim() {
        dimDisplay = dimmer.display() / 100f
        showDimmer()
        // Every glass shape reads it as it draws: all drawn again, once, if it changed.
        GlassShades(this).applyTo(this)
        shadesSeen = Glass.shadeChanges
    }

    private var lastSize: VideoSize = VideoSize.UNKNOWN
    private val videoSizeListener = object : PlayerHost.Listener {
        override fun onLiveStatus(status: PlayerHost.Status) {
            // The screen stays on while a channel plays (the Fire TV screensaver would cover it), as films do; paused, it
            // may sleep, as a paused film's does.
            // A channel that's down to a try every half minute lets the screen sleep too (it would otherwise hold a
            // still picture on the TV for good).
            root.keepScreenOn = status.key != null && status.error == null && !status.paused && (status.waiting == null || !status.reconnecting) &&
                status.refused == null
            film?.playing = status.playing
            showBusy(status)
            // The live picture on Home or Search can't play its channel (a picture this TV can't decode, say): the
            // page says so once (Live TV's own page, which would, is away).
            val error = status.error
            if (error == null) pipErrorSaid = null
            else if (pipOn && error != pipErrorSaid) {
                pipErrorSaid = error
                pipHolder()?.showNotice(error)
            }
            if (status.videoSize != lastSize) {
                lastSize = status.videoSize
                layoutVideo()
            }
        }

        override fun onLiveCues(cues: List<Cue>) = showCues(cues)
    }

    @Volatile private var liveWaiting = false

    override fun liveBusy(): Boolean = liveWaiting

    /** The buffering symbol and its text as [status] and the time so far say; asks itself again when they're next due. */
    private fun showBusy(status: PlayerHost.Status) {
        val refused = status.refused
        val waiting = status.key != null && status.error == null && !status.paused && !status.playing &&
            (status.buffering || status.reconnecting || refused != null)
        liveWaiting = waiting
        val next = busySigns.update(waiting, status.reconnecting, android.os.SystemClock.uptimeMillis(), refused = refused != null || (status.waiting != null && !status.reconnecting))
        root.removeCallbacks(busyCheck)
        if (next != app.fireplayer.ui.BusySigns.NONE) root.postDelayed(busyCheck, next)
        // A channel the provider refused says so in place of "Reconnecting…" (PlayerHost.Status.refused).
        busy.show(busySigns.spinner, if (busySigns.text) refused ?: status.waiting ?: "Reconnecting…" else null)
    }

    /**
     * Captions over the full-screen picture: text ones in the Subtitle style, picture ones (DVB subtitles) as they
     * come (they have no text to restyle).
     */
    private fun showCues(cues: List<Cue>) {
        if (!pictureFull) { captions.setCues(emptyList()); return }
        val (pictures, text) = cues.partition { it.bitmap != null }
        val shown = captionStyler.normalize(text) + pictures
        captions.setCues(if (shown.isEmpty() && captionPreview) captionStyler.sample() else shown)
    }

    override fun setChromeVisible(visible: Boolean) {
        // Full screen hides the rail; back in the guide, Live TV shows or slides it itself (setRailShown).
        findViewById<View>(R.id.rail_host).visibility = if (visible) View.VISIBLE else View.GONE
    }

    /**
     * Live TV lays out its own left side (the rail slides over it, the column and content move), so its page starts at
     * the screen's edge; other tabs start right of the rail's strip.
     */
    private fun pageInset(tab: NavRail.Tab) {
        (pages.layoutParams as ViewGroup.MarginLayoutParams).let { lp ->
            lp.marginStart = if (tab == NavRail.Tab.LIVE) 0 else rail.collapsedWidth
            pages.layoutParams = lp
        }
    }

    override fun setRailShown(shown: Boolean, animateMs: Long) {
        val host = findViewById<View>(R.id.rail_host)
        host.animate().cancel()
        if (shown) host.visibility = View.VISIBLE
        // By the strip's width (the rail's view is always the widened rail's width).
        val to = if (shown) 0f else -rail.collapsedWidth.toFloat()
        if (animateMs <= 0) {
            host.translationX = to
            if (!shown) host.visibility = View.INVISIBLE
            return
        }
        // The same easing as the column and the content sliding with it (one motion).
        host.animate().translationX(to).setDuration(animateMs).setInterpolator(moveEasing)
            .withEndAction { if (!shown) host.visibility = View.INVISIBLE }.start()
    }

    override fun focusRail() = rail.focusSelected()

    override fun railHasFocus(): Boolean = rail.hasFocus() || panel.isOpen

    // ---- Keys -----------------------------------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        SpareRoom.keyPressed()
        Perf.key(event)
        val isBack = event.keyCode == KeyEvent.KEYCODE_BACK
        if (!isBack && event.action == KeyEvent.ACTION_DOWN) consumeBackUp = false
        // A Back that closes a dialog: its release (and repeats) must not act again on what's underneath.
        if (isBack && event.action == KeyEvent.ACTION_DOWN && FireDialog.isShowing(this)) consumeBackUp = true
        // A small window (a list of choices, a question) open over the screen takes the keys first.
        if (FireDialog.dispatch(this, event)) return true
        if (isBack && consumeBackUp) {
            if (event.action == KeyEvent.ACTION_UP) consumeBackUp = false
            return true
        }
        // The picker takes every key (its windows theirs): Back closes it, or leaves the app at the start.
        if (picker != null) return pickerKey(event, isBack)
        if (event.action == KeyEvent.ACTION_DOWN && rail.selected == NavRail.Tab.LIVE) live.noteKey()
        // Channel ▲ / ▼ change the playing channel wherever it plays ("Channel buttons only"; a dialog keeps them): on
        // Live TV, and in the live picture on Home and Search.
        if ((rail.selected == NavRail.Tab.LIVE || pipOn) && live.channelKey(event)) return true
        // Back held on the live picture's page (or its rail): the picture full screen on Live TV (its release too).
        if (isBack && (pipOn || pipBackHeld) && pipBack(event)) return true
        // Live TV (full screen, guide gestures) next, unless the settings window is open over it.
        if (!panel.isOpen && rail.selected == NavRail.Tab.LIVE && !rail.hasFocus() && live.dispatchKey(event)) return true
        // The Settings tab's live picture strip: Back goes back to the row focus came from (held, full screen above).
        if (!panel.isOpen && rail.selected == NavRail.Tab.SETTINGS && ::settingsPip.isInitialized && settingsPip.dispatchKey(event)) return true
        // A film page's own Back (its small window, See all) before the shell's; Sports' own.
        if (!panel.isOpen && vodPages.isVodTab(rail.selected) && !rail.hasFocus() &&
            (if (sportsOn) sports?.dispatchKey(event) == true else vodPages.dispatchKey(event))
        ) return true
        // Play/Pause still pauses the channel with a window, a small window or the rail in front, as the VOD player does.
        if (rail.selected == NavRail.Tab.LIVE && live.mediaKey(event)) return true
        // Media buttons this screen didn't use stay here. Left to Android, they go to the last app that played
        // something: on the Fire TV, Play/Pause over this screen started a paused Stremio film playing behind it.
        if (event.keyCode in MEDIA_KEYS) return true
        // The menu button (three lines) opens Settings, or Subtitle style as chosen in Settings, as in the player;
        // pressed again, it closes the window.
        if (event.keyCode == KeyEvent.KEYCODE_MENU && ::settingsPage.isInitialized) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (panel.isOpen) panel.close() else openMenuWindow()
            }
            return true
        }
        if (isBack) {
            if (event.action == KeyEvent.ACTION_DOWN && panel.isOpen) {
                consumeBackUp = true
                // A window opened from another (a playlist from the list) goes back to it.
                panel.back()
                return true
            }
            // Back from a page goes to the rail; Back on the rail leaves the app.
            if (!panel.isOpen && !rail.hasFocus()) {
                if (event.action == KeyEvent.ACTION_UP && !backFromStudio() && !backFromService()) rail.focusSelected()
                return true
            }
            // On the rail over a title page: back into the page (its place kept), never out of the app.
            if (!panel.isOpen && rail.hasFocus() && vodPages.isVodTab(rail.selected) && (vodPages.hasTitle() || sportsOn && sportsTrail.here !is SportsTrail.OfTab)) {
                if (event.action == KeyEvent.ACTION_UP) focusPage()
                return true
            }
        }
        if (!panel.isOpen) return super.dispatchKeyEvent(event)
        return windowKey(event)
    }

    /** Keys while the picker shows: a window over it has them first; otherwise the picker, Back and nothing else. */
    private fun pickerKey(event: KeyEvent, isBack: Boolean): Boolean {
        if (panel.isOpen) {
            if (event.keyCode == KeyEvent.KEYCODE_MENU) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) panel.close()
                return true
            }
            if (isBack) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    consumeBackUp = true
                    panel.back()
                }
                return true
            }
            return windowKey(event)
        }
        if (isBack) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (pickerAtStart) finish() else closePicker()
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode in MEDIA_KEYS) return true
        // The selection is the picker's: brought back to it if it went anywhere else.
        val p = picker
        if (p != null && !p.hasFocus()) {
            if (event.action == KeyEvent.ACTION_DOWN) p.focusProfile(Profiles.of(this).current().id)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Keys while the settings window is open: its rows', focus kept inside it. */
    private fun windowKey(event: KeyEvent): Boolean {
        val before = currentFocus
        val handled = super.dispatchKeyEvent(event)
        // Keep focus inside the window while it's open.
        if (panel.isOpen && !panel.root.hasFocus()) {
            if (before != null && before.isAttachedToWindow) before.requestFocus() else panel.focusRow(0)
        }
        // Arrows the rows didn't use (a row drawn anew and not laid out yet gets none) would otherwise let Android move
        // focus out of the window, onto the page behind it, as the player's window keeps them.
        val arrow = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        return handled || (panel.isOpen && arrow)
    }

    /**
     * Menu: Settings (App settings' categories; Live FirePlayer Settings over Live TV) or Subtitle style, as chosen,
     * over whichever tab shows. Focus returns to where it was when the window closes; over the Settings tab the page
     * dims behind it, as when a row opens a window.
     */
    private fun openMenuWindow() {
        val style = Prefs(this).menuOpensStyle
        // On the Live TV tab, Settings means Live FirePlayer Settings (user spec).
        if (!style && rail.selected == NavRail.Tab.LIVE) return openPlayerSettings()
        val title = if (style) "Subtitle style" else SettingsCategory.LIST_TITLE
        val render: SidePanel.() -> Unit = {
            if (style) settingsPanels.renderSubtitleStyle(this, onStyleChanged = { applyCaptionStyle() }, onAssChanged = { applyCaptionStyle() })
            else settingsPanels.renderCategories(this)
        }
        val back = currentFocus
        if (rail.selected == NavRail.Tab.SETTINGS) return openPanel(title, back ?: settingsRows.first(), render)
        panel.open(title, {
            // Sports may have been chosen anew in it.
            sports?.chosen()
            if (back != null && back.isShown) back.requestFocus() else focusPage()
        }, render = render)
    }

    companion object {
        /** Glass Home is asked for the shared TMDB key at most this often as the app comes back ([syncKey]). */
        private const val KEY_SYNC_EVERY_MS = 10_000L
        /** Homes created and not yet destroyed (main thread): a launcher's second one closes ([app.fireplayer.shell.SecondHome]). */
        private var homesOpen = 0

        /** The rail's circle: the saved 320 px picture at a quarter, about 80 px. */
        private const val RAIL_PICTURE_SAMPLE = 4

        /** How long focus rests on the rail's Live TV before the live picture's video is brought back (longer than a pass). */
        private const val LIVE_ROW_DWELL_MS = 500L

        /** In the saved state: the title whose trailer was playing in SmartTube. */
        private const val STATE_TRAILER = "trailer"

        /** On the intent that brings this screen back from the player: open Search (films and shows). */
        const val EXTRA_SEARCH = "app.fireplayer.extra.OPEN_SEARCH"
        /** On the intent another app (Glass Home) opens this screen with: the tab to show, so far only [TAB_LIVE]. */
        const val EXTRA_TAB = "app.fireplayer.extra.TAB"
        const val TAB_LIVE = "live"
        /** Link types the player can open; others (rtsp://, rtmp://) would need extra modules. */
        private val PLAYABLE_SCHEMES = setOf("http", "https", "file", "content")
        /** A second play this soon after one is a repeated OK while the player opens, not a new play. */
        private const val LAUNCH_GUARD_MS = 3_000L
        /** The remote's (and Alexa's) media buttons. */
        private val MEDIA_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )

        // The Settings tab's sizes, in dp (see settingsColumns).
        private const val ROW_DP = PageRow.ROW_DP.toInt()
        private const val ROW_GAP_DP = PageRow.GAP_DP.toInt()
        private const val SAFE_EDGE_DP = 27
        private const val ONE_COLUMN_DP = 380
    }
}
