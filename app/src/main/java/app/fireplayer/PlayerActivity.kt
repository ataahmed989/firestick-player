package app.fireplayer

import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.graphics.Paint
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.lifecycle.Lifecycle
import app.fireplayer.vod.Opened
import app.fireplayer.vod.PlayHandoff
import app.fireplayer.vod.PlayRequest
import app.fireplayer.vod.StartAt
import app.fireplayer.vod.Sources
import app.fireplayer.vod.TitleDetails
import app.fireplayer.vod.WatchedRule
import app.fireplayer.vod.endReached
import app.fireplayer.vod.data.VodRepositories
import app.fireplayer.vod.play.MainTicker
import app.fireplayer.vod.play.FilmMode
import app.fireplayer.vod.play.LaunchLog
import app.fireplayer.vod.play.PlayRules
import app.fireplayer.vod.play.PlayerMeta
import app.fireplayer.vod.play.Recovery
import app.fireplayer.vod.play.SourcePlayback
import app.fireplayer.vod.play.SourcesModel
import app.fireplayer.vod.play.KeptTracks
import app.fireplayer.vod.play.ResumeTracks
import app.fireplayer.vod.play.VodFix
import app.fireplayer.vod.sources.Words
import app.fireplayer.vod.ui.SourcesPanel
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import app.fireplayer.data.Dimmer
import app.fireplayer.data.GlassShades
import app.fireplayer.data.Prefs
import app.fireplayer.data.Settings
import app.fireplayer.history.ContinueWatching
import app.fireplayer.history.LibraryContinue
import app.fireplayer.history.VodContinue
import app.fireplayer.vod.play.VodLaunch
import app.fireplayer.history.ShowEpisodes
import app.fireplayer.history.WatchHistory
import app.fireplayer.playback.SpareRoom
import app.fireplayer.player.AssOverlay
import app.fireplayer.player.BufferWait
import app.fireplayer.player.DecoderCheck
import app.fireplayer.player.Delays
import app.fireplayer.player.DvBaseLayer
import app.fireplayer.player.FilmMemory
import app.fireplayer.player.FilmRoom
import app.fireplayer.player.MemoryPressure
import app.fireplayer.player.PausedRoom
import app.fireplayer.player.DisplaySwitch
import app.fireplayer.player.FpsMeter
import app.fireplayer.player.GraphicsTrim
import app.fireplayer.player.JumpFrameCheck
import app.fireplayer.player.JumpLine
import app.fireplayer.player.LeaveSave
import app.fireplayer.player.FrameRateMatcher
import app.fireplayer.player.HdmiWatch
import app.fireplayer.player.FreezeWatch
import app.fireplayer.player.PictureWatch
import app.fireplayer.player.FrameTally
import app.fireplayer.player.PreviewGuard
import app.fireplayer.player.IdleCloseDataSource
import app.fireplayer.player.NextEpisode
import app.fireplayer.player.MatchFixes
import app.fireplayer.player.NextPick
import app.fireplayer.player.ShowGuide
import app.fireplayer.player.SpeechTap
import app.fireplayer.player.PictureFit
import app.fireplayer.player.PlaybackDiag
import app.fireplayer.player.PlayerFactory
import app.fireplayer.player.ServerSwitch
import app.fireplayer.player.ThreadBeat
import app.fireplayer.player.TitleInfo
import app.fireplayer.player.TwoRanges
import app.fireplayer.player.SafeLog
import app.fireplayer.player.VsyncFix
import app.fireplayer.player.Hdr10PlusGate
import app.fireplayer.player.Hdr10PlusLatch
import app.fireplayer.player.PlayFacts
import app.fireplayer.player.QualitySeen
import app.fireplayer.player.XtreamAccount
import app.fireplayer.player.Copies
import app.fireplayer.player.CopyRank
import app.fireplayer.player.CopyHealth
import app.fireplayer.player.CopyLanguage
import app.fireplayer.player.MediaSpec
import app.fireplayer.titles.TitleStatus
import app.fireplayer.player.RedirectMemoryDataSource
import app.fireplayer.subs.AutoSync
import app.fireplayer.subs.EmbeddedCues
import app.fireplayer.subs.FontImport
import app.fireplayer.subs.LikeLast
import app.fireplayer.subs.MovieHash
import app.fireplayer.subs.SavedSubtitles
import app.fireplayer.subs.OpenSubtitles
import app.fireplayer.subs.OtherFiles
import app.fireplayer.subs.SubtitleRanker
import app.fireplayer.subs.SyncMatcher
import app.fireplayer.subs.Tmdb
import app.fireplayer.titles.TitleBook
import app.fireplayer.titles.TitleMatcher
import app.fireplayer.titles.TitleProxy
import app.fireplayer.titles.TitleService
import app.fireplayer.subs.PictureText
import app.fireplayer.subs.ReferenceCues
import app.fireplayer.subs.SubtitlePresets
import app.fireplayer.subs.SubtitleStyler
import app.fireplayer.subs.PictureLines
import app.fireplayer.subs.placedLikePicture
import app.fireplayer.ui.BarWatch
import app.fireplayer.ui.CountdownPill
import app.fireplayer.player.SkipTimes
import app.fireplayer.player.MkvChapters
import app.fireplayer.player.MkvJump
import app.fireplayer.player.Segments
import app.fireplayer.ui.DetailsLook
import app.fireplayer.ui.DimmerWindow
import app.fireplayer.ui.EpisodesSheet
import app.fireplayer.ui.ExtraRowFit
import app.fireplayer.ui.FireDialog
import app.fireplayer.ui.Glass
import app.fireplayer.ui.GlassBackdrop
import app.fireplayer.ui.GlassLoad
import app.fireplayer.ui.ModeRules
import app.fireplayer.ui.SeekBarView
import app.fireplayer.ui.SeekPreview
import app.fireplayer.ui.SettingsPanels
import app.fireplayer.ui.SidePanel
import app.fireplayer.ui.Rows
import app.fireplayer.ui.asSubRow
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity(), Player.Listener, GlassBackdrop.Host {

    /** One video to play, with any subtitles we were handed or added. */
    private class Entry(
        val uri: Uri,
        val rawTitle: String?,
        val mimeType: String? = null,
        val subtitles: MutableList<MediaItem.SubtitleConfiguration> = mutableListOf(),
        /** The next episode of a show, found with the provider: gets the end-of-episode card. */
        val nextEpisode: Boolean = false,
        /**
         * A film or episode from the add-ons: what it is kept by instead of its link ("vod|tt…:2:5|<hash>|<index>"), as
         * the link holds the Real-Debrid download and changes daily. Subtitles, chapters and the like key by it.
         */
        val storeKey: String? = null,
    ) {
        /** The subtitles the opening app handed over with it, and their names, to hand over again on resuming. */
        val handedSubtitles = mutableListOf<Pair<Uri, String?>>()
        /** The provider's name for the show, for an episode that came named only by its number ("S01E03"). */
        var showName: String? = null
            set(value) {
                field = value
                parsed = null
            }
        /** Its English name, found by FirePlayer's title server (see [lookUpEnglishName]); and whether it was asked for. */
        var english: TitleInfo? = null
            set(value) {
                field = value
                parsed = null
            }
        var englishAsked = false
        /** For an episode through the title server, which one it really is by the provider's numbers (see [NextPick]). */
        var real: NextPick.Real? = null
            set(value) {
                field = value
                parsed = null
            }
        var realTries = 0
        private var parsed: TitleInfo? = null
        val info: TitleInfo
            get() = parsed ?: english ?: TitleInfo.parse(rawTitle, uri).let { base ->
                showName?.takeIf { !base.named }?.let { base.withShow(it) } ?: base
            }.let { base ->
                // Numbered as the provider numbers it, not by its place in TiviMate's list.
                real?.takeIf { base.episode != null }?.let { base.withEpisode(it.season, it.episode) } ?: base
            }.also { parsed = it }
        val key: String get() = storeKey ?: uri.toString()
    }

    private class TrackOption(
        val group: Tracks.Group,
        val trackIndex: Int,
        val label: String,
        val external: Boolean,
        val selected: Boolean,
    )

    private class MoreItem(val view: View, val value: TextView, val open: () -> Unit)

    /** What a track picked by hand was like, to find its match among another episode's tracks. */
    private class TrackWish(val language: String?, val label: String?, val roleFlags: Int, val forced: Boolean, val channels: Int)

    private lateinit var prefs: Prefs
    private lateinit var presets: SubtitlePresets
    private lateinit var styler: SubtitleStyler
    private lateinit var pictureText: PictureText
    private lateinit var settingsPanels: SettingsPanels
    private lateinit var panel: SidePanel
    /** Live TV's Playlists & EPG and Live TV windows, for App settings' list: made the first time one opens. */
    private var liveSettings: app.fireplayer.live.ui.LiveSettings? = null
    private lateinit var frameRateMatcher: FrameRateMatcher
    private lateinit var openSubtitles: OpenSubtitles
    private lateinit var tmdb: Tmdb
    private lateinit var matchFixes: MatchFixes
    private lateinit var episodesSheet: EpisodesSheet
    // The show playing, with all its episodes paired with TMDB's (see ShowGuide); null until known.
    private var guide: ShowGuide? = null
    // What the provider said about the show the last time it was asked, to pair it again after a fix without asking.
    private var lastFound: NextEpisode.Found? = null
    private var lastFoundUri: Uri? = null
    // Shows whose guide was made fresh while this player runs: the next episode's look-up doesn't make it again.
    private val guidesMade = HashSet<String>()

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    // The provider asked about a title's copies: slow at worst, so not in the way of subtitle searches on [io].
    private val copiesIo = Executors.newSingleThreadExecutor()
    // FirePlayer's title server's names, opened when first needed (on [io]).
    private var titleBook: TitleBook? = null
    private val delays = Delays()
    // Subtitle auto sync: listens to a copy of the sound while it lines downloaded subtitles up (see AutoSync).
    private val speechTap = SpeechTap()
    // The timing of the film's own subtitle tracks as they load: auto sync lines downloaded subtitles up against it.
    private val embeddedCues = EmbeddedCues()
    // Damaged stretches of the film gone past, told in a corner note as playback reaches them.
    private val damageSkips = app.fireplayer.player.DamageSkips()
    private lateinit var skipNote: View
    private lateinit var skipNoteTitle: TextView
    private lateinit var skipNoteDetail: TextView
    private lateinit var autoSync: AutoSync
    // The Subtitle delay window is open, so auto sync's news shows in it at once.
    private var delayPanelOpen = false

    private var player: ExoPlayer? = null
    // The frames shown and lost, and the FirePlayerDiag log (see PlaybackDiag): one for the screen, across its players.
    private val diagMade = lazy { PlaybackDiag(this) }
    private val diag by diagMade
    // Picture & sound's "Dropped" value while it's on screen, kept up to date once a second.
    private var droppedFact: TextView? = null
    // Keeps the film's frames evenly paced on a TV switched to the film's refresh rate (see VsyncFix).
    private var vsyncFix: VsyncFix? = null
    // Whether the TV takes HDR10+, which the film's decoder isn't given when it doesn't (see Hdr10PlusGate).
    private var hdr10PlusGate: Hdr10PlusGate? = null
    // HDR10+ found wanting in this screen's plays (a frame without it, a broken message): held for the rest of the screen,
    // whatever player, decoder or track plays the copy again, and kept with each copy as it's found (keepHeld), never
    // waiting for its rate to be measured. A copy with no lasting key (qualityKey) is held for this screen only.
    private val hdr10PlusLatch by lazy {
        Hdr10PlusLatch(
            key = { link -> qualityKey(Uri.parse(link)) },
            saved = { s -> s.link?.let { measuredQuality(Uri.parse(it)) }?.hdr10PlusHeld ?: 0 },
            keep = { key, why -> keepHeld(key, why) },
            later = { keepLater.post(it) },
        )
    }
    // Where findings are kept from: not [handler], which the screen's closing clears, so a finding is kept even then.
    private val keepLater = Handler(Looper.getMainLooper())
    // The blurred film the glass look shows (see GlassBackdrop): this player's own, made once the views are.
    private var backdrop: GlassBackdrop? = null
    override val glassBackdrop: GlassBackdrop? get() = backdrop
    // A jump was made: the glass copies the picture again once the player is ready at the new spot.
    private var glassAfterSeek = false
    private var assHandler: AssHandler? = null
    private var bufferWait: () -> BufferWait? = { null }
    /** The film's player as built, for squeezing its buffer and putting up libass's overlay; null without a player. */
    private var builtPlayer: PlayerFactory.Built? = null
    /**
     * How far the film's buffer is squeezed for the TV's memory, and when it may grow; kept across new players (see
     * checkMemory). An eighth at a time on a Fire TV Stick, as ever on the others.
     */
    private val memoryPressure by lazy { MemoryPressure(fine = FilmMemory.tier(this).tight) }

    // Views
    private lateinit var root: ViewGroup
    private lateinit var videoFrame: AspectRatioFrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var frameSubtitles: SubtitleView
    private lateinit var screenSubtitles: SubtitleView
    private lateinit var buffering: ProgressBar
    private lateinit var postPlay: View
    private lateinit var postPlayNext: TextView
    private lateinit var postPlayCredits: CountdownPill
    private lateinit var postPlayGo: CountdownPill
    private lateinit var dimmerView: View
    private lateinit var dimmer: Dimmer
    // The episode whose end card was put away (Watch credits, or Back), so it doesn't come straight back.
    private var postPlayDismissedFor = -1
    // Where the end card's count started, and how long it runs.
    private var postPlayFrom = 0L
    private var postPlayCountMs = POST_PLAY_COUNT_MS
    // What the end card offers: the next episode, or Exit once only a film's (or last episode's) credits remain.
    private var postPlayExit = false
    // Next episode starts by itself when its count ends: the credits surely run to the end.
    private var postPlayAuto = false
    private var postPlayIcon: android.graphics.drawable.Drawable? = null

    // Where this episode's intro and credits are ([Segments]), worked out for [segmentsFor] (entry key and episode).
    private var segments: Segments? = null
    @Volatile private var segmentsFor: String? = null
    // Each look-up's number: an answer from an earlier one for the same episode is dropped.
    @Volatile private var segmentsAsked = 0
    // A newer answer for the same episode, held while a skip button or pod shows (it isn't moved under the viewer).
    private var segmentsWaiting: Segments? = null
    private var segmentsWait = false
    private var segmentsAgainAt = 0L
    private val lookUpSegmentsAgain = Runnable { lookUpSegmentsAgain() }
    // One look-up at a time; one for an episode no longer playing is dropped before it asks anything.
    private val segmentWorker = Executors.newSingleThreadExecutor()
    // A file's own chapters, read once per file, by entry key (null: it has none to use).
    private val chapterSegments = HashMap<String, Segments?>()
    private lateinit var skipButton: CountdownPill
    private lateinit var skipPod: CountdownPill
    // The part whose button came up, and when (uptime): after SKIP_SHOWN_MS untouched it slips away for good, and
    // the part can still be skipped from the pod over the time bar while the controls are up.
    private var skipShownFor = -1L
    private var skipShownAt = 0L
    private var skipFadedFor = -1L
    private var skipStart = -1L
    private var skipTarget = -1L
    // The part whose button was put away with Back, so it doesn't come straight back.
    private var skipDismissed = -1L
    // Where the part whose button was put away (or slipped away) began before auto sync's offsets moved it later:
    // only going back before that brings the button back, not playing on into its new start.
    private var skipDismissedFrom = -1L
    private var skipFadedFrom = -1L
    private lateinit var bufferingInfo: TextView
    private lateinit var scrimTop: View
    private lateinit var scrimBottom: View
    private lateinit var topBar: View
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var clockView: TextView
    private lateinit var bottomBlock: View
    private lateinit var chips: View
    private lateinit var chipResolution: TextView
    private lateinit var chipFps: TextView
    private lateinit var chipAudio: TextView
    private lateinit var chipFormat: TextView
    private lateinit var chipPortal: TextView
    private lateinit var btnEpisodes: View
    private lateinit var episodesGroup: View
    private lateinit var seekBubble: TextView
    private lateinit var seekPreview: SeekPreview
    // The skip preview's own short note, shown in the "+4:00" card's place when previews stop for a film.
    private lateinit var previewNote: TextView
    // Keeps the skip preview's load off the film's source, and stops previews for a film they make lag.
    private val previewGuard = PreviewGuard()
    private lateinit var seekRow: View
    private lateinit var timeElapsed: TextView
    private lateinit var seekBar: SeekBarView
    private lateinit var timeRemaining: TextView
    private lateinit var buttonsArea: View
    private lateinit var mainRow: View
    private lateinit var moreRow: LinearLayout
    private lateinit var arrowDown: View
    private lateinit var arrowUp: View
    private lateinit var btnPlay: ImageButton
    private lateinit var btnRestart: View
    private lateinit var btnNext: View
    private lateinit var nextGroup: View
    private lateinit var btnSubs: View
    private lateinit var btnAudio: View
    private lateinit var subsLabel: TextView
    private lateinit var subsMisfit: View
    private lateinit var audioLabel: TextView
    private lateinit var errorBox: View
    private lateinit var errorHint: TextView
    private lateinit var errorText: TextView
    /** Counts errors shown, so a late answer about the account's screens only changes the error it was asked for. */
    private var errorsShown = 0
    private lateinit var focusSink: View

    private val moreItems = LinkedHashMap<String, MoreItem>()

    // Playlist
    private val entries = ArrayList<Entry>()
    private var startIndex = 0
    // Whether the next episode is looked up with the provider (only when the opening app sent one episode), and the
    // episode it was last looked up for.
    private var findsNextEpisode = false
    private var nextLookedUpFor: String? = null
    // Which look-up is the current one, and whether it hasn't answered yet; leaving the player drops it.
    private var lookupRun = 0
    private var lookupInFlight = false
    // When a look-up was asked for that waits for the film to be well ahead (elapsedRealtime; 0 when none waits).
    private var lookupWantedAt = 0L
    // The episodes played here, by their real numbers: a copy of one of them further down the list isn't played next.
    private val watchedReal = HashSet<NextPick.Real>()
    // Times this video's connection was dropped just after the skip preview connected, and when that last happened.
    private var previewCutOffs = 0
    private var lastPreviewCutOffAt = 0L
    // The sound and subtitles picked by hand, to pick the same kind again in the next episode.
    private val trackWishes = HashMap<Int, TrackWish>()
    private var reapplyWishes = false
    // The film or show whose remembered sound was put back, so it's done once per title.
    private var audioRecalledFor: String? = null
    // A resume from the add-ons: the sound and subtitles last chosen for its film or episode (see ResumeTracks), read
    // off the main thread as it starts and put back once its tracks are in (applyResumeTracks); null once done or none.
    private var resumeKept: ResumeTracks.Kept? = null
    // That read, until what it found is taken into resumeKept (takeResumeRead).
    private var resumeRead: FutureTask<ResumeTracks.Kept?>? = null
    // The kinds of track just put back by it, left alone by reapplyChoices until they're on.
    private val resumePutBack = ResumeTracks.PutBack()
    // The sound or subtitles chosen by hand in this play: what was kept from before isn't put back over them.
    private var chosenAudio = false
    private var chosenSubs = false
    // The film was paused for the TV to change refresh rate, and goes on by itself afterwards.
    private var pausedForSwitch = false
    // The film stood still while meant to be playing (see FreezeWatch): paused for a moment, and played again by itself.
    private var pausedForFreeze = false
    private val freezeWatch = FreezeWatch { SystemClock.elapsedRealtime() }
    // A film from the add-ons whose picture this Stick doesn't show gives way to the next copy (see PictureWatch).
    private val pictureWatch = PictureWatch()
    /** Whether the current player's own thread still answers; one per player. */
    private var threadBeat: ThreadBeat? = null
    // The next quiet retry builds a new player instead of loading again (a film that froze).
    private var rebuildOnRetry = false
    // The error shown is for a film that froze and couldn't be started again: OK builds a new player.
    private var frozeOut = false
    // A sleep timer's time left while the player is away; it only counts down on screen.
    private var sleepRemainingMs = 0L
    /** The minutes picked in Sleep timer while it runs (ticked there), 0 for none. */
    private var sleepChosenMin = 0
    // The link is of a kind the player can't open at all, so OK can't try again.
    private var cannotOpen = false
    // The most the buffering line has shown during this wait, so it never counts backwards.
    private var shownPercent = 0
    /** Brought back by Android after FirePlayer was closed: closes without playing (see onCreate). */
    private var stale = false
    /** The player is opening a screen of its own (the update's installer): not leaving the film. */
    private var openingOwn = false
    // When the latest jump was made (elapsedRealtime): a reading of the wait from before it is about the old spot.
    private var percentFrom = 0L
    private var startPositionMs = C.TIME_UNSET
    private var savedTrackParams: TrackSelectionParameters? = null
    private var savedPlayWhenReady = true
    private var pendingExternalSubId: String? = null
    /** Downloaded subtitles in the videos' lists: their file in SavedSubtitles.dir, by subtitle id. */
    private val savedFiles = HashMap<String, String>()
    private var externalCounter = 0

    // UI state
    private var controlsShown = false
    private var moreShown = false
    private var completed = false
    /** Exit on the end card noted a video another app opened as watched to its end: leaving notes nothing more. */
    private var endNoted = false
    /** The item playing before the latest switch, so a finished episode's resume point can be cleared. */
    private var playingIndex = 0
    /** Whether the current player was built with libass ("Keep embedded styling" on). */
    private var builtWithAss = false
    private var matchedFpsForIndex = -1
    // The frame rate the TV was switched for (for matchedFpsForIndex): one remembered from the last play may be wrong.
    private var matchedFps = 0f
    // The video the TV wouldn't stay on the film's rate for: not asked again (see rematchFrameRate). And how often it was
    // asked again for the video playing.
    private var refusedForIndex = -1
    private var rematches = 0
    private var displayMode = 0
    private var barWatch: BarWatch? = null
    // The film and the picture shape black bars were last looked for in: found afresh only when one of them changes
    // (not for the same film loaded again with a subtitle added, or a stream moving to another quality).
    private var barsShape = 0f
    private var barsFilm: String? = null

    // Seeking
    private var seeking = false
        set(value) {
            field = value
            // Time spent lining up a jump isn't time watched.
            countPlaying(player?.isPlaying == true)
        }
    private var seekBaseMs = 0L
    private var seekOffsetMs = 0L
    private var lastNudgeTime = 0L
    private var consumeBackUp = false

    // Sleep timer
    private var sleepEndsAt = 0L
    private var sleepAtEnd = false

    // Frame rate worked out from the frames, for streams that don't say
    private var measuredFps = 0f
    // Only for the chip: by the time it's measured the video is playing, and switching the TV's
    // refresh rate then would blank the picture mid-scene. MKVs get their rate before the first frame.
    private val fpsMeter = FpsMeter { fps ->
        measuredFps = fps
        updateChips()
    }

    // Network hiccups are retried quietly before an error is shown
    private var retries = 0
    private var firstErrorAt = 0L
    // When the viewer started waiting for the film (0 while it plays), and when the latest try started loading.
    private var waitingSince = 0L
    private var roundStartedAt = 0L
    private var retryPending = false
    /** Cancels the wait for the decoder list (see [DecoderCheck]); null when not waiting. */
    private var decoderWait: (() -> Unit)? = null
    /** The decoder service is stuck, so no player is built and the error says to restart the TV. */
    private var decoderStuck = false
    private val retryRunnable = object : Runnable {
        override fun run() {
            // A refresh-rate switch that began after this was scheduled (the next video's) has to settle first.
            val settle = displaySwitchAt + DISPLAY_SETTLE_MS - SystemClock.elapsedRealtime()
            if (settle > 0) {
                handler.postDelayed(this, settle)
                return
            }
            retryPending = false
            roundStartedAt = SystemClock.elapsedRealtime()
            if (rebuildOnRetry) {
                // A new thread, in case the old one is what's stuck.
                rebuildOnRetry = false
                rebuildPlayer()
            } else {
                player?.prepare()
            }
        }
    }
    // Sound or a decoder the device couldn't start, counted apart: these can fail again right after
    // playback resumes, so only half a minute of playing (or another video) gives them back.
    private var deviceRetries = 0
    private var firstDeviceErrorAt = 0L
    private val deviceRetriesBack = Runnable { deviceRetries = 0 }
    // When the TV was last asked to change refresh rate; its sound output drops out while it switches. Passed on to
    // the player's sound, which waits that out (see SwitchTolerantAudioSink).
    private val displaySwitch = DisplaySwitch()
    private val hdmiWatch = HdmiWatch(this, handler)
    private var displaySwitchAt = 0L
        set(value) {
            field = value
            displaySwitch.atMs = value
            suspendGlass()
        }

    private var resumeDialogShowing = false
    // Real playing time not yet noted for Continue Watching (see noteWatched), since when it's been playing
    // (elapsedRealtime; 0 while it isn't), and when it was last noted.
    private var playedMs = 0L
    private var playingSince = 0L
    private var watchNotedAt = 0L
    // Opened from Glass Home's Continue Watching row: the link is FirePlayer's own, never handed back in a result.
    private var resumedFromRow = false

    // ---- A film or episode from the add-ons (Films & Shows step 3; design-brief.md §6.5) ----
    /** The play from the add-ons this player runs (stages 2-4), or null for any other video. */
    private var source: SourcePlayback? = null

    /** The profile the film or episode began in ([startSourcePlay]): what it records and keeps goes there. */
    private var playProfile: String = app.fireplayer.profiles.ProfileRules.FIRST
    private var sourceToken: String? = null
    private var sourcesPanel: SourcesPanel? = null
    private var nextLookup: app.fireplayer.vod.Cancel? = null
    /**
     * What the title page loaded of a film or show played from Films & Shows (Cinemeta's details, TMDB's where there's
     * a key): the show's episodes for the Episodes sheet and Next episode, and Film details / Show details without
     * asking again. Null until read (from the store: at once).
     */
    private var vodDetails: TitleDetails? = null
    /**
     * A film or show from Films & Shows as put right by hand in Fix match (kept per title): its name, Film details /
     * Show details, Skip intro's times and the subtitles search go by it ([vodMeta]). Null: as handed over.
     */
    private var vodFix: VodFix? = null
    private var nextSkipWarmed = false
    /** How long this start takes, step by step, for one "FirePlayerDiag: start …" line at the first picture. */
    private var launch = LaunchLog(SystemClock.elapsedRealtime())
    private var launchNote = ""

    private fun launchMark(step: String) = launch.mark(step, SystemClock.elapsedRealtime())
    /** When Back (or the film's end) began closing this screen; 0 when it isn't closing. For the "leave" line in the log. */
    private var leftAt = 0L
    /** How long each step of closing held the main thread (ms): saving the place, the TV's refresh rate, the player's stop. */
    private var leftSave = 0L
    private var leftRate = 0L
    private var leftStop = 0L
    /** Whether onStop saves the place again after leaving saved it (only when a jump landed since). */
    private val leaveSave = LeaveSave()
    /** The receiver refused this play's sound: decoded on the Stick for the rest of it. */
    private var soundOnDevice = false
    // When the player last went off screen without closing (the TV slept, the screensaver, Home while paused).
    private var stoppedAt = 0L
    // Film mode has been told this screen is started (FilmMode.filmStarted), and is told again when it stops.
    private var shownToFilmMode = false
    // A newer title was handed to this player (onNewIntent): it starts over with that one, the old film never shows.
    private var replaced = false
    private var pendingAudioId: String? = null
    private var notice = false
    // The notice on show is the skip preview's (previewNote), not one in the "+4:00" card.
    private var previewNotice = false
    private var pendingNotice: String? = null

    // Subtitle style preview
    private var lastTextCues: List<Cue> = emptyList()
    private var lastPictureCues: List<Cue> = emptyList()
    private var stylePreviewing = false

    // What's on screen: picture subtitles that were read as text count as text.
    private var shownTextCues: List<Cue> = emptyList()
    private var shownPictureCues: List<Cue> = emptyList()
    // Pictures being read now that they're due (not read ahead in time), and since when (they show nothing till then).
    private var readingPictures: List<Cue>? = null
    private var readingSince = 0L

    // Time labels keep a fixed width so the bar never changes length
    private var longTimes: Boolean? = null

    // ---------------------------------------------------------------------
    // Lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Whether anything plays is told from here too (a film started from Glass Home or a link, Home not made).
        SpareRoom.init(applicationContext)
        // Brought back by Android after Fire OS closed FirePlayer (its task shown again), or from the recent apps: the
        // film it had is over, and it never starts again by itself. It closes at once, before anything else, so a
        // film playing now is left alone.
        val oldRun = savedInstanceState != null && savedInstanceState.getLong(STATE_PROCESS) != PROCESS_MARK
        if (oldRun || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            stale = true
            if (isTaskRoot || inPlayerTask()) finishAndRemoveTask() else finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
            return
        }
        // A player left open behind (TiviMate reopened, or Home pressed instead of Back) would be where Back lands
        // after this one, showing the episode watched before. Only the newest stays, so Back goes to TiviMate.
        shown?.get()?.takeIf { it !== this && !it.isFinishing }?.let { old ->
            // Its task is this one's too when this was started into it (players share a task affinity): removing the
            // task would close this player as well, and the film would never open.
            if (old.isTaskRoot && old.taskId != taskId) old.finishAndRemoveTask() else old.finish()
        }
        shown = WeakReference(this)
        // Glass Home's play of a show: what working it out reads from storage (VodContinue.request, below) is read in the
        // background meanwhile, as the screen is made, instead of on the main thread.
        if (intent.action == ContinueWatching.ACTION_RESUME || intent.action == ContinueWatching.ACTION_PLAY_EPISODE) {
            val row = intent.getStringExtra(ContinueWatching.EXTRA_ID)
            VodContinue.readAhead(this, row, intent.getStringExtra(ContinueWatching.EXTRA_PROFILE))
        }
        // Usually answered in a tenth of a second, before the player is built.
        DecoderCheck.ask()
        setContentView(R.layout.activity_player)
        prefs = Prefs(this)
        dimmer = Dimmer(this)
        presets = SubtitlePresets(prefs)
        styler = SubtitleStyler(this)
        pictureText = PictureText(this) { handler.post { if (readingPictures != null) showCues() } }
        settingsPanels = SettingsPanels(this, prefs, presets, inPlayer = true)
        frameRateMatcher = FrameRateMatcher(this)
        openSubtitles = OpenSubtitles(prefs)
        tmdb = Tmdb(prefs)
        matchFixes = MatchFixes(this)
        // Fix match is for the title only: episode fixes kept by earlier releases go, once, before a kept guide is read.
        io.execute { app.fireplayer.player.FixReset.runOnce(applicationContext) }
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, 0)
        autoSync = AutoSync(
            speechTap,
            prefs,
            delayUs = { delays.subtitleUs },
            setDelayUs = { delays.subtitleUs = it; refreshLabels() },
            position = { player?.let { it.currentPosition to it.duration.coerceAtLeast(0L) } ?: (0L to 0L) },
            onChanged = {
                refreshLabels()
                if (delayPanelOpen && panel.isOpen) panel.refresh()
            },
            // The show this episode is of, when TMDB knows it: a bumper's jump found here is tried first in its others.
            showKey = {
                val g = guide
                val entry = currentEntry()
                if (g != null && g.tmdbId > 0 && entry != null && guideEpisode(entry) != null) "tmdb:${g.tmdbId}" else null
            },
            embedded = embeddedCues,
            filmUri = { player?.currentMediaItem?.localConfiguration?.uri?.toString() },
            // Only a film's sound is heard ahead as it loads, not a live stream's.
            isVod = { player?.let { !it.isCurrentMediaItemLive && it.duration != C.TIME_UNSET } ?: false },
        )
        autoSync.onMappingChanged = { syncMappingChanged() }
        // Another downloaded file fits the talking where the one on screen doesn't: switched to, at the delay it fit at.
        autoSync.onOtherFileFits = { f, delayMs -> switchToFitting(f, delayMs) }
        // The file on isn't sure and there's no other to try: the next search result, fetched quietly, is.
        autoSync.wantMoreFiles = { fetchAnotherFile() }
        // Lined up: kept for the show, so its next episode can have subtitles like these (LikeLast).
        autoSync.onSynced = { noteLikeLast() }
        // The file on clearly isn't for this video: said over the film once, and in the windows (the Subtitles one too).
        autoSync.onMisfit = {
            // Worded as the badge, with what to do, as the notice of a file made for a different cut.
            showNotice("These subtitles don't seem to fit this video. Try another one in Find subtitles.", 5_000)
            if (panel.isOpen) panel.refresh()
        }
        // A line held back for auto sync is shown once it's lined up (or has waited long enough).
        autoSync.onHoldEnded = { showCues() }
        settingsPanels.onAutoSyncChanged = { autoSync.setOn(prefs.autoSync); followSubtitle() }
        settingsPanels.onFontChanged = {
            styler.reloadImportedFont()
            applySubtitleStyle()
        }
        bindViews()
        // Before applyLook: the glass looks for its film here.
        backdrop = GlassBackdrop(this, surfaceView).also {
            // With no glass on screen for a few seconds (the controls hidden, the windows closed) the drawing cache's
            // unused pictures go too, on a TV short of memory: the film needs it (41 MB measured on the Stick 4K Max).
            it.onIdle = { trimGraphicsWhenQuiet() }
        }
        // Another display size moves the picture on screen: the glass's copy of it is out of place.
        videoFrame.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) backdrop?.frameChanged()
        }
        // The frame is given its size outright (applyDisplayMode), never the film's shape to work out by itself.
        videoFrame.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
        barWatch = BarWatch(surfaceView, { player?.isPlaying == true }) { applyDisplayMode() }
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) applyDisplayMode()
        }
        panel = SidePanel(this)
        // A wider or narrower window opened over another (or come back to): the subtitles move aside by as much.
        panel.onWidthChanged = { w -> if (panel.isOpen) subtitlesBeside(w) }
        buildMoreRow()
        ExtraRowFit.attach(moreRow)
        // Simple / Advanced Mode (this profile's): which of the Extra row's items show.
        applyMode()
        // Settings › Look's glass: the windows over the film's (Playback glass), and the app's other two.
        GlassShades(this).apply()
        applyLook()
        settingsPanels.onLookChanged = { applyLook() }
        settingsPanels.onChipsChanged = { updateChips() }
        // Switched in the menu's App section: the rows and pods follow at once; the film plays on untouched.
        settingsPanels.onModeChanged = { applyMode() }
        // Look › Reset to defaults forgets Default's unsaved display dimness: the film's darkness follows at once.
        settingsPanels.onShadesReset = { applyDim() }
        // Search and App Settings' Search bubble: the film ends here (its place saved, as on Back) and Search opens on Home.
        settingsPanels.onSearch = {
            startActivity(
                Intent(this, HomeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(HomeActivity.EXTRA_SEARCH, true),
            )
            finishWithResult()
        }
        // Subtitle style opened from App settings (Subtitles & audio): the subtitles follow, as in the player's own.
        settingsPanels.onSubtitleStyleChanged = { applySubtitleStyle(); refreshLabels() }
        settingsPanels.onAssStylingChanged = { applySubtitleStyle(); if (stylingNeedsRebuild()) rebuildPlayer() }
        // Paused, example lines follow each change there too, as in the player's own Subtitle style window.
        settingsPanels.onStylePreview = { on ->
            if (stylePreviewing != on) {
                stylePreviewing = on
                showTextCues()
            }
        }
        settingsPanels.liveWindows = { category ->
            val live = liveSettings ?: app.fireplayer.live.ui.LiveSettings(this, panel).also { liveSettings = it }
            live.openCategory(category)
        }
        displayMode = prefs.displayMode
        applyDim()

        // From Glass Home's Continue Watching row, a film or show played from Films & Shows: as OK on its Continue card,
        // the same file from where it stopped (its add-on asked first), straight away, also when FirePlayer wasn't
        // running. It becomes a Films & Shows play (below), whose token keeps it across a recreate; Back closes this
        // task, so Glass Home is what shows again.
        val rowAction = intent.action == ContinueWatching.ACTION_RESUME || intent.action == ContinueWatching.ACTION_PLAY_EPISODE
        val rowId = if (rowAction) intent.getStringExtra(ContinueWatching.EXTRA_ID) else null
        if (LibraryContinue.isLibraryId(rowId)) {
            val chosen = intent.action == ContinueWatching.ACTION_PLAY_EPISODE
            val now = SystemClock.elapsedRealtime()
            val request = try {
                // The profile the row came from (an older Glass Home names none: the first) is FirePlayer's from now on,
                // and the play records into it. A TiviMate or other app's row (below) never changes it.
                val profiles = app.fireplayer.profiles.Profiles.of(this)
                val profile = app.fireplayer.profiles.ProfileRules.resolve(intent.getStringExtra(ContinueWatching.EXTRA_PROFILE), profiles.list())
                profiles.setCurrent(profile)
                app.fireplayer.vod.data.VodRepositories.repository(this).useProfile(profile)
                VodContinue.request(this, rowId, if (chosen) intent.getStringExtra(ContinueWatching.EXTRA_EPISODE_ID) else null, profile)
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Couldn't resume from Glass Home: ${e.javaClass.simpleName}")
                null
            }
            if (request == null) {
                // A kids profile's row Glass Home still showed from before: said plainly.
                val notForKids = runCatching {
                    val profiles = app.fireplayer.profiles.Profiles.of(this)
                    VodContinue.notForKids(this, rowId, profiles.current().id)
                }.getOrDefault(false)
                val why = when {
                    notForKids -> "Not available in a kids profile."
                    chosen -> "This episode can't be played just now."
                    else -> "This title can't be played from where it was left."
                }
                Toast.makeText(this, why, Toast.LENGTH_LONG).show()
                finish()
                return
            }
            setIntent(PlayHandoff.intent(this, VodLaunch.pressedAt(request, now), Sources.get(this), now))
        }

        // A film or episode from Films & Shows: the request is handed over in memory, the Intent holds only a token (its
        // "fireplayer-vod:" link is never opened as a video).
        if (intent.action == PlayHandoff.ACTION || intent.data?.scheme == PlayHandoff.SCHEME) {
            val token = PlayHandoff.tokenOf(intent)
            val request = PlayHandoff.get(token)
            if (request == null) {
                // From before the app was restarted: nothing to play, as for an old film.
                finish()
                return
            }
            sourceToken = token
            // Carry only a still-active mode from this in-process episode handoff. Do this
            // before the new window appears, even while the add-on link is resolving.
            if (savedInstanceState == null && prefs.matchFrameRate) {
                frameRateMatcher.inheritMode(intent.getIntExtra(EXTRA_HANDOFF_MODE, 0))
            }
            // Never hand a link back to an app as a result.
            resumedFromRow = true
            applySubtitleStyle()
            startSourcePlay(request)
            return
        }

        // From Glass Home's Continue Watching row: the title just as its app first opened it, from where it was left; or
        // another episode of its show, chosen in Glass Home's Episodes window.
        val chosenEpisode = intent.action == ContinueWatching.ACTION_PLAY_EPISODE
        val resuming = intent.action == ContinueWatching.ACTION_RESUME || chosenEpisode
        if (resuming) {
            val id = intent.getStringExtra(ContinueWatching.EXTRA_ID)
            val resumed = if (chosenEpisode) {
                ContinueWatching.episodeIntent(this, id, intent.getStringExtra(ContinueWatching.EXTRA_EPISODE_ID))
            } else ContinueWatching.resumeIntent(this, id)
            if (resumed == null) {
                val why = if (chosenEpisode) "This episode can't be played just now." else "This title can't be played from where it was left."
                Toast.makeText(this, why, Toast.LENGTH_LONG).show()
                finish()
                return
            }
            setIntent(resumed)
            resumedFromRow = true
        }
        if (!readIntent(intent)) {
            finish()
            return
        }
        // Straight from there, without asking (also from the start, for a show's next episode).
        if (resuming && startPositionMs == C.TIME_UNSET) startPositionMs = 0L
        applySubtitleStyle()
    }

    /**
     * Another title handed to this player while it's still around, rather than to a new one (the app that opened it
     * brought it back to the front with the new link): it starts over with the new title at once, so the film it had
     * never plays again in its place.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val fromRow = intent.action == ContinueWatching.ACTION_RESUME || intent.action == ContinueWatching.ACTION_PLAY_EPISODE
        if (stale || (intent.data == null && !fromRow)) return
        replaced = true
        setIntent(intent)
        // The old film is silenced now; the rebuilt player reads the new intent from the start.
        player?.pause()
        recreate()
    }

    override fun onStart() {
        super.onStart()
        if (replaced) return
        // Come back to after a while away (the app that opened it reopened, Back pressed there): the film it had is
        // long over, and it closes before showing, so an old film never pops up. Back sooner, it's there but paused,
        // and never starts again by itself.
        if (stoppedAt > 0) {
            val away = SystemClock.elapsedRealtime() - stoppedAt
            stoppedAt = 0L
            if (away > AWAY_CLOSES_MS) {
                if (isTaskRoot || inPlayerTask()) finishAndRemoveTask() else finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
                return
            }
            savedPlayWhenReady = false
            pausedForSwitch = false
        }
        // FirePlayer's Home in the background (Glass Home's Continue Watching, another app) lets go of its pages now,
        // not after its usual wait: the film's buffer is sized from the memory free in its first second.
        if (!shownToFilmMode) {
            shownToFilmMode = true
            FilmMode.filmStarted()
        }
        backdrop?.start()
        source?.resume()
        if (entries.isNotEmpty() && player == null) {
            // Back from Home with the TV on another refresh rate: it switches again as the window shows, so the film
            // waits for the picture instead of playing into the blank.
            val tvSwitching = frameRateMatcher.switchPending()
            val play = savedPlayWhenReady
            if (tvSwitching) {
                displaySwitchAt = SystemClock.elapsedRealtime()
                savedPlayWhenReady = false
            }
            initPlayer()
            if (tvSwitching && play) {
                pausedForSwitch = true
                waitForSwitch()
            }
        }
        if (sleepRemainingMs > 0) {
            sleepEndsAt = SystemClock.elapsedRealtime() + sleepRemainingMs
            sleepRemainingMs = 0
        }
        updateOverlay()
        handler.post(clockTick)
        handler.post(postPlayTick)
        // TiviMate's titles aren't looked up on TMDB while a film is on.
        TitleService.playing(this, prefs.tivimateTitles, true)
        if (prefs.tivimateTitles) handler.post(playingBeat)
        watchNotedAt = SystemClock.elapsedRealtime()
    }

    override fun onStop() {
        super.onStop()
        if (shownToFilmMode) {
            shownToFilmMode = false
            FilmMode.filmStopped()
        }
        decoderWait?.invoke()
        decoderWait = null
        handler.removeCallbacks(playingBeat)
        TitleService.playing(this, prefs.tivimateTitles, false)
        commitSeek()
        seekPreview.release()
        notice = false
        retryPending = false
        // Left with Back (or the film's end): finishWithResult saved already, with the player stopped since. Saved again,
        // the library wrote the same place a second time and Glass Home was told twice. A jump lined up as Home was
        // pressed lands only now (commitSeek above), or by its timer since: that place is saved (LeaveSave).
        if (leaveSave.saveOnStop()) savePosition()
        source?.pause()
        // Before the player goes, so no copy is taken of a film being taken down.
        backdrop?.stop()
        val releaseFrom = SystemClock.elapsedRealtime()
        releasePlayer()
        // Whatever player comes next is built later, from the memory free then.
        keepBudgetBytes = 0
        // For the log on the TV: how long after Back this screen was taken down, and how long letting go of the player
        // held the app's main thread (the page is on screen by then).
        if (leftAt > 0) {
            val now = SystemClock.elapsedRealtime()
            android.util.Log.i(PlaybackDiag.TAG, "leave stop +${now - leftAt}ms · player let go in ${now - releaseFrom}ms · " +
                "back: place saved in ${leftSave}ms, TV's rate in ${leftRate}ms, player stopped in ${leftStop}ms")
            leftAt = 0L
        }
        // Nothing for auto sync to listen to till the player is back (onStart builds it; its tracks start it again).
        if (::autoSync.isInitialized) autoSync.playerGone()
        cancelSwitchWait()
        pausedForSwitch = false
        pausedForFreeze = false
        freezeWatch.reset()
        // The player is gone with the screen: nothing stands still to give memory back (onStart builds it again, paused).
        pausedRoom.moving()
        if (!isFinishing) stoppedAt = SystemClock.elapsedRealtime()
        if (sleepEndsAt > 0) {
            sleepRemainingMs = (sleepEndsAt - SystemClock.elapsedRealtime()).coerceAtLeast(1L)
            sleepEndsAt = 0
        }
        // A look-up still on its way is dropped with the player; it runs again on return.
        if (lookupInFlight) {
            lookupInFlight = false
            lookupRun++
            nextLookedUpFor = null
        }
        lookupWantedAt = 0L
        handler.removeCallbacksAndMessages(null)
        // That dropped the end of any refresh-rate wait (glassSettled); onStart starts another if the TV switches again.
        backdrop?.suspended = false
    }

    override fun onResume() {
        super.onResume()
        openingOwn = false
    }

    override fun onPause() {
        super.onPause()
        // Any setting still on its way to the TV's storage is put there now: Home may be pressed next.
        Settings.flush(this)
    }

    /**
     * Home (or another app opened over it) while the film plays: it ends as with Back, so nothing is left behind to
     * start again later, and the app that opened it gets the position. A paused film stays (the screensaver comes
     * this way too, and a paused film never starts by itself); so does one opening a screen of its own (an update).
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Playing, or only paused for the TV's refresh-rate switch or to get a frozen film going (it plays on after that)
        if (!openingOwn && !isFinishing && (player?.playWhenReady == true || pausedForSwitch || pausedForFreeze)) {
            finishWithResult(animate = false)
        }
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        openingOwn = true
        try {
            super.startActivity(intent, options)
        } catch (e: RuntimeException) {
            openingOwn = false
            throw e
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(STATE_PROCESS, PROCESS_MARK)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Never left pointing at a screen that's gone (onStop's releasePlayer normally takes it away first).
        if (FilmRoom.film === filmRoom) FilmRoom.film = null
        barWatch?.release()
        liveSettings?.release()
        if (diagMade.isInitialized()) diag.release()
        if (stale) return
        io.execute { titleBook?.close() }
        // One replaced by a newer player leaves the screen's mode to that one.
        if (shown?.get() === this) {
            shown = null
            frameRateMatcher.reset()
        }
        pictureText.release()
        backdrop?.release()
        handler.removeCallbacks(lookUpSegmentsAgain)
        autoSync.release()
        io.shutdownNow()
        copiesIo.shutdownNow()
        segmentWorker.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        FontImport.stopAll()
        nextLookup?.cancel()
        source?.close()
        if (isFinishing) {
            PlayHandoff.done(sourceToken)
            // The daily pass over copies' notes and downloaded subtitles, if due: the copies this screen had (the one
            // just played, the next episode queued) stay.
            val playing = HashSet(copyKeys.values)
            for (e in entries) qualityKey(e.uri)?.let { playing += it }
            app.fireplayer.player.RetentionPass.after(this, playing)
        }
        // This screen's views and pictures are let go of once Android has dropped it (right after this): collected
        // then, not whenever Android next gets to it. Only the app is held meanwhile, never this screen.
        val app = applicationContext
        Handler(Looper.getMainLooper()).post { FilmRoom.made(app, forFilm = false) }
    }

    // ---------------------------------------------------------------------
    // Intent: TiviMate and other apps launch us with ACTION_VIEW (MX Player-style extras).

    private fun readIntent(intent: Intent): Boolean {
        val data = intent.data ?: return false
        val extras = intent.extras
        val title = extras?.getString("title") ?: extras?.getString("name")

        // Optional playlist, as MX Player's API defines it.
        @Suppress("DEPRECATION")
        val list = extras?.getParcelableArray("video_list")?.mapNotNull { it as? Uri }
        val names = extras?.getStringArray("video_list.name")
        val type = intent.type
        NextEpisode.status = null
        if (!list.isNullOrEmpty()) {
            list.forEachIndexed { i, uri -> entries += Entry(uri, names?.getOrNull(i)) }
            val index = list.indexOf(data)
            if (index >= 0) {
                startIndex = index
                entries[index] = Entry(data, title ?: names?.getOrNull(index), type)
            } else {
                // The video itself isn't in the list it came with; play it first.
                entries.add(0, Entry(data, title, type))
                startIndex = 0
            }
        } else {
            entries += Entry(data, title, type)
            entries.addAll(siblingFiles(data))
            findsNextEpisode = entries.size == 1 && NextEpisode.canFind(data)
            // Named only by its number: the show's name, if this show was found before, goes up at once.
            if (findsNextEpisode && !entries[0].info.named) {
                NextEpisode.rememberedShow(this, data)?.let { entries[0].showName = it }
            }
            // A show played before: its names and episodes as they were then, until the look-up has them fresh.
            if (findsNextEpisode) loadSavedGuide(data)
            NextEpisode.status = if (!findsNextEpisode && entries.size == 1 && NextEpisode.isEpisodeLink(data)) {
                "This episode's link isn't in the usual shape for your provider, so the next one can't be looked up."
            } else null
        }

        // Subtitles handed to us.
        @Suppress("DEPRECATION")
        val subs = extras?.getParcelableArray("subs")?.mapNotNull { it as? Uri }.orEmpty()
        val subNames = extras?.getStringArray("subs.name")
        subs.forEachIndexed { i, uri ->
            val name = subNames?.getOrNull(i)
            entries[startIndex].subtitles += subtitleConfig(uri, name, guessLanguage(name))
            entries[startIndex].handedSubtitles += uri to name
        }
        entries.forEach { it.subtitles += localSubtitles(it.uri) }
        // Subtitles downloaded for these videos before; the one on when the video was left goes on again.
        entries.forEachIndexed { i, e -> attachSaved(e, chooseOn = i == startIndex) }

        // Some apps send the position as an Int, others as a Long.
        @Suppress("DEPRECATION")
        val position = (extras?.get("position") as? Number)?.toLong() ?: 0L
        if (position > 0) startPositionMs = position
        return true
    }

    /** "English", "English (SDH)", "eng" or "en" → "en", so named subtitles sort and label properly. */
    private fun guessLanguage(name: String?): String? {
        val clean = name?.trim()?.lowercase() ?: return null
        if (clean.length in 2..3 && clean.all { it.isLetter() }) return clean
        return Locale.getISOLanguages().firstOrNull { code ->
            val display = Locale(code).getDisplayLanguage(Locale.ENGLISH).lowercase()
            display.length >= 4 && Regex("\\b${Regex.escape(display)}\\b").containsMatchIn(clean)
        }
    }

    /** For local files, the following files in the same folder become "next episode". */
    private fun siblingFiles(uri: Uri): List<Entry> {
        if (uri.scheme != "file") return emptyList()
        val file = File(uri.path ?: return emptyList())
        val dir = file.parentFile ?: return emptyList()
        val videos = dir.listFiles()?.filter { it.isFile && it.extension.lowercase() in VIDEO_EXTENSIONS }
            ?.sortedBy { it.name.lowercase() } ?: return emptyList()
        val index = videos.indexOfFirst { it.name == file.name }
        if (index < 0) return emptyList()
        return videos.drop(index + 1).map { Entry(Uri.fromFile(it), null) }
    }

    /** Subtitle files next to a local video ("Movie.srt", "Movie.en.srt", "Subs/…"). */
    private fun localSubtitles(uri: Uri): List<MediaItem.SubtitleConfiguration> {
        if (uri.scheme != "file") return emptyList()
        val file = File(uri.path ?: return emptyList())
        val base = file.nameWithoutExtension.lowercase()
        val dirs = listOfNotNull(file.parentFile) + listOf("Subs", "Subtitles", "subs", "subtitles")
            .mapNotNull { name -> file.parentFile?.let { File(it, name) }?.takeIf { it.isDirectory } }
        return dirs.flatMap { dir -> dir.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.extension.lowercase() in SUBTITLE_EXTENSIONS }
            .filter { it.name.lowercase().startsWith(base) || it.parentFile != file.parentFile }
            .map { sub ->
                val lang = sub.name.lowercase().removePrefix(base).split('.', '_', '-')
                    .firstOrNull { it.length in 2..3 && it != sub.extension.lowercase() }
                subtitleConfig(Uri.fromFile(sub), null, lang)
            }
    }

    private fun subtitleConfig(uri: Uri, label: String?, language: String?): MediaItem.SubtitleConfiguration {
        val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val mime = when (ext) {
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "vtt" -> MimeTypes.TEXT_VTT
            "ttml", "dfxp", "xml" -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        externalCounter++
        return MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mime)
            .setLanguage(language)
            .setLabel(label)
            .setId("$EXT_PREFIX$externalCounter")
            .build()
    }

    /** Puts the subtitles downloaded for this video before in its list, last used first. */
    private fun attachSaved(entry: Entry, chooseOn: Boolean) {
        val dir = SavedSubtitles.dir(this)
        SavedSubtitles.forVideo(this, entry.key).forEach { s ->
            val config = subtitleConfig(Uri.fromFile(File(dir, s.file)), null, s.language)
            val id = config.id ?: return@forEach
            entry.subtitles += config
            savedFiles[id] = s.file
            if (chooseOn && s.on && pendingExternalSubId == null) pendingExternalSubId = id
        }
    }

    /** The downloaded file behind a subtitle track, if it is one. */
    private fun savedFileOf(trackId: String?): String? {
        trackId ?: return null
        return savedFiles.entries.firstOrNull { (id, _) -> trackId == id || trackId.endsWith(":$id") }?.value
    }

    private fun headersFromIntent(): Map<String, String> {
        val arr = intent.getStringArrayExtra("headers") ?: return emptyMap()
        val map = HashMap<String, String>()
        var i = 0
        while (i + 1 < arr.size) {
            map[arr[i]] = arr[i + 1]
            i += 2
        }
        return map
    }

    private fun mediaItem(entry: Entry): MediaItem {
        // The subtitle files by track id, for the text renderer: it reads a file's lines itself as well, so the ones
        // from before where the film is are there after a rewind (see TextOffsetRenderer).
        // (Added to the ones known: every video in the list comes through here, and each track id is used once.)
        delays.textFiles = delays.textFiles + entry.subtitles.mapNotNull { s ->
            val id = s.id ?: return@mapNotNull null
            val path = s.uri.takeIf { it.scheme == "file" }?.path ?: return@mapNotNull null
            id to (path to (s.mimeType ?: MimeTypes.APPLICATION_SUBRIP))
        }
        val builder = MediaItem.Builder()
            .setUri(entry.uri)
            .setMediaId(entry.key)
            .setSubtitleConfigurations(entry.subtitles.toList())
        val path = entry.uri.path?.lowercase().orEmpty()
        // Links without an extension rely on the type the launching app told us.
        val mime = when {
            path.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> when (entry.mimeType?.lowercase()) {
                "application/x-mpegurl", "application/vnd.apple.mpegurl", "audio/x-mpegurl" -> MimeTypes.APPLICATION_M3U8
                "application/dash+xml" -> MimeTypes.APPLICATION_MPD
                else -> null
            }
        }
        if (mime != null) builder.setMimeType(mime)
        return builder.build()
    }

    // ---------------------------------------------------------------------
    // Player

    // This player's two requests ("Faster downloads"), to turn them off when the setting is; null without them.
    private var filmRanges: TwoRanges? = null

    private fun initPlayer() {
        // Every way of building a player comes here: none is built until the decoder list is in, or it would wait on
        // a stuck decoder service forever.
        if (!DecoderCheck.answered) {
            if (decoderWait == null) {
                buffering.visibility = View.VISIBLE
                decoderWait = DecoderCheck.whenAnswered(DECODER_STUCK_MS, ready = {
                    decoderWait = null
                    if (decoderStuck) {
                        decoderStuck = false
                        errorBox.visibility = View.GONE
                    }
                    if (player == null && !isFinishing && !isDestroyed) initPlayer()
                }, stuck = { showDecoderStuck() })
            }
            return
        }
        // Whoever builds a player wakes a film that was let go of while paused ([sleepFilm]).
        if (asleep) {
            asleep = false
            backdrop?.suspended = false
        }
        val vsync = VsyncFix(this)
        // What a play of a copy found of its HDR10+ (not on every frame, broken) starts the next one masked: held for this
        // screen, else read with the copy's kept facts, once a stream, as its frame rate is for the TV's switch.
        val hdr10Plus = Hdr10PlusGate(this, { prefs.hdr10PlusReaches }, hdr10PlusLatch)
        // "Faster downloads", as set when this film or source starts; null is one request, as ever.
        val twoRanges = if (prefs.fasterDownloads) TwoRanges() else null
        filmRanges = twoRanges
        // On a Fire TV Stick, how small the buffer may start with little free goes by the copy's own rate and what
        // this connection was measured to bring (FilmMemory.plan). Only read there, and only for that.
        val copyMbps = copyMbpsForBuffer()
        val lineMbps = lineMbpsForBuffer(copyMbps)
        val built = PlayerFactory.build(
            context = this,
            delays = delays,
            passthrough = prefs.passthrough && !soundOnDevice,
            useAss = prefs.keepAssStyling,
            assSubtitleView = frameSubtitles,
            headers = headersFromIntent(),
            pictureText = pictureText,
            vsync = vsync,
            hdr10Plus = hdr10Plus,
            displaySwitch = displaySwitch,
            speechTap = speechTap,
            embeddedCues = embeddedCues,
            damageSkips = damageSkips,
            frameCounts = diag.counts,
            byteMeter = diag.meter,
            freshLinks = source != null,
            keepBudgetBytes = keepBudgetBytes,
            twoRanges = twoRanges,
            rateMbps = copyMbps,
            lineMbps = lineMbps,
        )
        keepBudgetBytes = 0
        builtAt = SystemClock.elapsedRealtime()
        // A buffer started small grows only once memory has been quiet from here on.
        memoryPressure.filmStarted(builtAt)
        growWaitTold = false
        // A new buffer holds nothing yet: what it gives back under a squeeze is counted from there (checkMemory).
        heldAtCollect = 0L
        vsyncFix = vsync.also { it.start() }
        // Read from the display now, before the film's first frame reaches the decoder, and again whenever it changes.
        hdr10PlusGate = hdr10Plus.also { it.start() }
        // The TV's mode can change under the film (turned on, reconnected): its rate is asked for again then.
        frameRateMatcher.watch { rematchFrameRate() }
        val p = built.player
        player = p
        threadBeat = ThreadBeat(p.playbackLooper)
        builtWithAss = prefs.keepAssStyling
        assHandler = built.assHandler
        bufferWait = built.bufferWait
        builtPlayer = built
        // A new player while the TV is still short of memory starts squeezed.
        if (memoryPressure.step > 0) built.squeeze(memoryPressure.step)
        // Its buffer was sized by the memory free just now; told when room made for it is back with the TV (FilmRoom).
        FilmRoom.film = filmRoom
        p.setVideoSurfaceView(surfaceView)
        p.addListener(this)
        p.addAnalyticsListener(filmLoadErrors)
        p.addAnalyticsListener(droppedFrames)
        diag.newPlayer(twoRanges)
        diag.filmBytes = built.filmBytes
        diag.fillBytes = built.fillBytes
        diag.note = ::diagNote
        p.addAnalyticsListener(diag)
        p.setVideoFrameMetadataListener(JumpFrameCheck(fpsMeter, ::firstFrameAfterBreak))
        fpsMeter.reset()
        p.pauseAtEndOfMediaItems = sleepAtEnd
        p.trackSelectionParameters = savedTrackParams ?: defaultTrackParams(p.trackSelectionParameters)

        val items = entries.map { mediaItem(it) }
        val index = startIndex.coerceIn(0, items.size - 1)
        val entry = entries[index]

        var position = startPositionMs
        var askResume = false
        if (position == C.TIME_UNSET) {
            val saved = prefs.savedPosition(entry.key)
            if (saved > 0) when (prefs.resume) {
                Prefs.Resume.ALWAYS -> position = saved
                // Loads from the saved spot while the question is up, so Resume starts at once.
                Prefs.Resume.ASK -> {
                    position = saved
                    askResume = true
                }
                Prefs.Resume.NEVER -> Unit
            }
        }
        playingIndex = index
        deviceRetries = 0
        // A new player starts its quiet retries afresh, and a retry meant for the old one doesn't touch it.
        retries = 0
        firstErrorAt = 0L
        waitingSince = 0L
        retryPending = false
        handler.removeCallbacks(retryRunnable)
        rebuildOnRetry = false
        // A new player behind the freeze message (a setting changed in front of it) answers it as OK would: the film is
        // watched from the first step again, or a second freeze would go unseen.
        if (frozeOut) freezeWatch.reset()
        frozeOut = false
        freezeWatch.jumped()
        pictureWatch.reset()
        // A rebuilt player's first load (back from Home, sound decoded here) isn't a stage-4 stall either.
        source?.jumped()
        cannotOpen = false
        previewCutOffs = 0
        previewGuard.reset()
        // TIME_UNSET starts VOD at the beginning and live at the live edge.
        try {
            // A film starting part-way in (resumed): the log says where its first picture came against the sound.
            if (position > 0L) jumpLogArm(position, start = true) else jumpLogAt = 0L
            p.setMediaItems(items, index, position)
            // Arm the switch before prepare can prime the audio sink. Preserve the resume dialog.
            switchEarly(entry, index, !askResume && savedPlayWhenReady)
            // Not known before the tracks: the sound waits for matchFrameRate's decision (the main thread may be
            // busy as the film opens), at most UNDECIDED_HOLD_MS; no switch, and it goes on at once.
            if (prefs.matchFrameRate && !pausedForSwitch && displaySwitch.holdUntilMs == 0L) {
                undecidedHoldUntil = SystemClock.elapsedRealtime() + UNDECIDED_HOLD_MS
                displaySwitch.holdUntilMs = undecidedHoldUntil
            }
            p.prepare()
            launchMark(LaunchLog.PLAYER)
        } catch (e: RuntimeException) {
            cancelSwitchWait()
            pausedForSwitch = false
            // A kind of link the player has no module for (rtsp://) fails here instead of as a playback error.
            updateTitle()
            errorText.text = "FirePlayer can't open this kind of link."
            errorHint.text = "Press Back to return"
            errorBox.visibility = View.VISIBLE
            cannotOpen = true
            updateKeepScreenOn()
            return
        }
        if (askResume) {
            p.playWhenReady = false
            askToResume(prefs.savedPosition(entry.key))
        } else {
            p.playWhenReady = savedPlayWhenReady && !pausedForSwitch
        }
        // The film's first picture before subtitles are read (see PictureText.holdFor).
        pictureText.holdFor(START_HOLD_MS)
        updateTitle()
        updatePlayButton()
        updateKeepScreenOn()
        refreshLabels()
        // A rebuilt player has no subtitles yet; puts the style example back if its window is open.
        showTextCues()
        lineUpNext()
        learnRealEpisodes()
        // A player that starts paused (back from the screensaver, the resume question) stands still from now.
        watchPause()
    }

    // ---------------------------------------------------------------------
    // A paused film gives memory back (PausedRoom)

    private val pausedRoom = PausedRoom()

    /** A film paused for long was let go of with its place kept ([sleepFilm]); the next key builds it again there. */
    private var asleep = false
    // How long the sleeping film is, for the app that opened it (the player that knew is gone).
    private var sleptDurationMs = C.TIME_UNSET

    /** Paused by the viewer: not for the TV's refresh-rate switch or to get a frozen film going, which play on by themselves. */
    private fun filmStill(): Boolean {
        val p = player ?: return false
        // Stopped with a message is not paused by the viewer: Retry and the other sources need the player.
        if (::errorBox.isInitialized && errorBox.visibility == View.VISIBLE) return false
        return !p.playWhenReady && !pausedForSwitch && !pausedForFreeze
    }

    /** A window open over the film, a jump being made: nothing is let go of under it. */
    private fun windowOpen(): Boolean =
        panel.isOpen || episodesSheet.isOpen || resumeDialogShowing || seeking || FireDialog.isShowing(this)

    /** Starts or ends the paused film's clock, as it stands still or plays; from every place that changes which. */
    private fun watchPause() {
        handler.removeCallbacks(pausedTick)
        if (!filmStill()) {
            pausedRoom.moving()
            return
        }
        val now = SystemClock.elapsedRealtime()
        pausedRoom.still(now)
        handler.postDelayed(pausedTick, pausedRoom.waitMs(now, windowOpen()))
    }

    /** The viewer is there (a key pressed, a window closed over the paused film): the clock starts again from now. */
    private fun restartPause() {
        if (asleep || !filmStill()) return
        pausedRoom.moving()
        watchPause()
    }

    private val pausedTick = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (!filmStill()) {
                pausedRoom.moving()
                return
            }
            when (pausedRoom.due(SystemClock.elapsedRealtime(), windowOpen())) {
                PausedRoom.Step.LIGHT -> lightenPausedFilm()
                // Where Android only lets go of what went unused for half a minute: what the first trim left.
                PausedRoom.Step.STALE -> if (GraphicsTrim.staleOnly && GlassLoad.smallRam(this@PlayerActivity)) GraphicsTrim.trim()
                PausedRoom.Step.PLAYER -> sleepFilm("paused ${PausedRoom.PLAYER_MS / 60_000} min")
                null -> Unit
            }
            val wait = pausedRoom.waitMs(SystemClock.elapsedRealtime(), windowOpen())
            if (wait >= 0L) handler.postDelayed(this, wait)
        }
    }

    /**
     * Paused a minute: what costs nothing to bring back goes. Decoded pictures (the Episodes sheet's come back from
     * disk), the skip preview's player, the second request's segments (fetched again behind what is loaded) and the
     * drawing cache's unused pictures. The film's buffer and the glass on screen stay: Play goes on at once.
     */
    private fun lightenPausedFilm() {
        app.fireplayer.ui.ImageLoader.trim()
        seekPreview.release()
        val ranges = filmRanges
        val segments = ranges?.heldBytes ?: 0L
        // Off this thread: cutting the second request off closes its connection. Not while the film still loads (its
        // buffer isn't full yet): the second request is in use, and the wait for its segment would count against it.
        if (ranges != null && player?.isLoading == false) Thread({ ranges.rest() }, "FilmSecondRequestRest").apply { isDaemon = true }.start()
        if (GlassLoad.smallRam(this)) GraphicsTrim.trim()
        FilmRoom.made(this, forFilm = false)
        android.util.Log.i(TAG, "Film paused ${PausedRoom.LIGHT_MS / 1000} s: pictures, drawing cache and ${segments shr 20} MiB of segments let go")
    }

    /**
     * A film paused for long (or paused while the TV is critically short of memory) is let go of with its place kept,
     * as when the screen is stopped, but with the screen still up: its buffer, the decoder's frames, the sound, both
     * connections and the loading threads go. The next key press builds it again where it was ([wakeFilm]); it never
     * starts playing by itself. The controls stay up over whatever the picture shows meanwhile.
     */
    private fun sleepFilm(why: String) {
        val p = player ?: return
        if (isFinishing || isDestroyed || asleep) return
        val from = SystemClock.elapsedRealtime()
        val held = builtPlayer?.filmBytes?.invoke() ?: 0L
        seekPreview.release()
        retryPending = false
        handler.removeCallbacks(retryRunnable)
        sleptDurationMs = p.duration
        savePosition()
        source?.pause()
        // No copy is taken of a picture that is being taken down; the blurred one the glass has stays.
        backdrop?.suspended = true
        releasePlayer()
        keepBudgetBytes = 0
        if (::autoSync.isInitialized) autoSync.playerGone()
        freezeWatch.reset()
        savedPlayWhenReady = false
        asleep = true
        pausedRoom.moving()
        handler.removeCallbacks(pausedTick)
        app.fireplayer.ui.ImageLoader.trim()
        pictureText.stop()
        if (GlassLoad.smallRam(this)) GraphicsTrim.trim()
        if (!controlsShown && !panel.isOpen && !episodesSheet.isOpen) showControls()
        updatePlayButton()
        updateKeepScreenOn()
        android.util.Log.i(TAG, "Film $why: player let go with ${held shr 20} MiB loaded, in ${SystemClock.elapsedRealtime() - from} ms; a key brings it back")
    }

    /** A key pressed over a sleeping film: its player is built again at its place, paused (the key decides the rest). */
    private fun wakeFilm() {
        if (!asleep) return
        asleep = false
        savedPlayWhenReady = false
        source?.resume()
        backdrop?.suspended = false
        if (!controlsShown && !panel.isOpen && !episodesSheet.isOpen) showControls()
        if (entries.isNotEmpty() && player == null) initPlayer()
        android.util.Log.i(TAG, "Film woken by a key")
    }

    /**
     * The player screen is not in front and has no film loaded (stopped while paused, or asleep): what it still keeps
     * in memory goes when Fire OS asks. Everything named is made again as it's drawn or read.
     */
    private fun trimWithoutFilm() {
        app.fireplayer.ui.ImageLoader.trim()
        app.fireplayer.ui.GlassBakes.trim()
        pictureText.stop()
        GraphicsTrim.trim(GRAPHICS_TRIM_GAP_MS)
        FilmRoom.made(this, forFilm = false)
    }

    private fun defaultTrackParams(base: TrackSelectionParameters): TrackSelectionParameters {
        val b = base.buildUpon().setPreferredAudioLanguage(prefs.audioLanguage)
        if (prefs.subtitleLanguage.isEmpty()) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            b.setPreferredTextLanguage(prefs.subtitleLanguage)
        }
        return b.build()
    }

    /** Remembers where we are, so the player can be rebuilt or restored later. */
    private fun captureState() {
        val p = player ?: return
        startIndex = p.currentMediaItemIndex
        startPositionMs = if (p.isCurrentMediaItemLive) C.TIME_UNSET else p.currentPosition
        savedTrackParams = p.trackSelectionParameters
        savedPlayWhenReady = p.playWhenReady
    }

    private fun releasePlayer() {
        val p = player ?: return
        captureState()
        countPlaying(false)
        vsyncFix?.stop()
        vsyncFix = null
        hdr10PlusGate?.stop()
        hdr10PlusGate = null
        cancelSwitchWait()
        frameRateMatcher.unwatch()
        threadBeat = null
        p.removeListener(this)
        if (diagMade.isInitialized()) diag.playerGone()
        // Its listener is gone, so the glass won't hear that it stopped playing.
        backdrop?.playing = false
        // Only this player's own: the next player's screen may be up already (Next episode) with its own set.
        if (FilmRoom.film === filmRoom) FilmRoom.film = null
        p.release()
        // The second request's segment memory goes with the player (16 MiB at most).
        filmRanges?.release()
        filmRanges = null
        // What it had loaded is let go of: back with the TV now, not whenever Android next collects, and a player
        // built meanwhile (the next episode's) hears when it's there.
        FilmRoom.made(this)
        assHandler?.release()
        assHandler = null
        builtPlayer = null
        player = null
        // The old player can't clear its last line any more, so do it here.
        lastTextCues = emptyList()
        lastPictureCues = emptyList()
        shownTextCues = emptyList()
        shownPictureCues = emptyList()
        readingPictures = null
        screenSubtitles.setCues(emptyList())
        frameSubtitles.setCues(emptyList())
        // The ASS overlay view belongs to the old handler (by its type: a renamed class's name wouldn't say "Ass").
        for (i in frameSubtitles.childCount - 1 downTo 0) {
            if (frameSubtitles.getChildAt(i) is AssSubtitleView) frameSubtitles.removeViewAt(i)
        }
    }

    private fun rebuildPlayer() {
        // The same film in a new player: its buffer is the old one's memory over again (see FilmMemory.plan).
        keepBudgetBytes = builtPlayer?.budgetBytes?.invoke() ?: 0
        releasePlayer()
        initPlayer()
    }

    /** The budget of the player just let go of, for the one built in its place in the same moment; 0 otherwise. */
    private var keepBudgetBytes = 0
    /** When the player was built (elapsedRealtime). */
    private var builtAt = 0L

    private val filmRoom = object : FilmRoom.Film {
        override fun heldBytes(): Long = builtPlayer?.filmBytes?.invoke() ?: 0L
        override fun roomMade(askedAt: Long, gainedBytes: Long) = filmRoomMade(askedAt, gainedBytes)
    }

    /**
     * Memory let go of for this film is back with the TV ([FilmRoom]: the pages' pictures and caches, the buffer of the
     * film or episode before): a buffer held down by the memory free as the player was built is sized by what's free
     * now, or by what was free then with what came back since ([gainedBytes]), up to this TV's own size for it.
     * Logged when it changes, to be read on the TV.
     */
    private fun filmRoomMade(askedAt: Long, gainedBytes: Long) {
        val built = builtPlayer ?: return
        val free = FilmMemory.freeNow(this)
        // What came back counts when it was let go of in this player's first moments, as room is made for a film
        // (the page behind it, the episode before). Later, more free memory may be the film's own (after a jump).
        val gained = if (askedAt >= builtAt && askedAt - builtAt <= ROOM_GAIN_MS) gainedBytes else 0L
        val bytes = built.roomMade(free, gained)
        if (bytes > 0) {
            val step = memoryPressure.step
            android.util.Log.i(TAG, "Room made, ${free shr 20} MiB free" + (if (gained > 0L) ", ${gained shr 20} MiB came back" else "") +
                ": the film's buffer is now ${bytes shr 20} MiB" +
                if (step > 0) " (filling to ${built.fillBytes() shr 20} MiB while memory is short)" else "")
        }
    }

    /** The decoder service hasn't answered: say so once, instead of a spinner that never ends. */
    private fun showDecoderStuck() {
        if (decoderStuck || isFinishing) return
        decoderStuck = true
        hideBuffering()
        updateTitle()
        errorText.text = "Fire TV's video decoder is stuck, so no app can play video right now."
        errorHint.text = "Restart the Fire TV: Settings > My Fire TV > Restart (or hold Select and Play/Pause for 5 seconds)."
        errorBox.visibility = View.VISIBLE
        hideControls()
        updateKeepScreenOn()
    }

    private fun askToResume(positionMs: Long) {
        resumeDialogShowing = true
        FireDialog.ask(
            this,
            "Resume from ${formatTime(positionMs)}?",
            listOf<Pair<String, () -> Unit>>(
                // The player is already waiting at the saved spot.
                "Resume" to {
                    resumeDialogShowing = false
                    player?.play()
                    updateKeepScreenOn()
                },
                "Start over" to {
                    resumeDialogShowing = false
                    player?.seekTo(0)
                    player?.play()
                    updateKeepScreenOn()
                },
            ),
            // Back means "never mind": carry on from where you were rather than losing the spot.
            onDismiss = {
                resumeDialogShowing = false
                player?.play()
                updateKeepScreenOn()
            },
        )
    }

    private fun savePosition() {
        rememberQuality()
        // Until the question is answered, the old resume point still stands.
        if (resumeDialogShowing) return
        val p = player ?: return
        val entry = entries.getOrNull(p.currentMediaItemIndex) ?: return
        val pos = p.currentPosition
        val dur = p.duration
        val ends = endsOf(entry)
        // From the add-ons: the library keeps it by title and episode (never by link, nor in Glass Home's row yet).
        source?.let {
            it.record(pos, if (dur == C.TIME_UNSET) 0L else dur, ends?.creditsAt, ends?.sceneAt)
            return
        }
        // Exit on the end card noted its end already ([exitAfterCredits]): leaving notes nothing more.
        if (endNoted) return
        // Watched to the end: the last 3 minutes, or with its credits (or a scene after them) known, those reached.
        val finished = dur != C.TIME_UNSET && endReached(pos, dur, ends?.creditsAt, ends?.sceneAt)
        prefs.savePosition(entry.key, if (pos > 30_000 && !finished && !p.isCurrentMediaItemLive) pos else 0L)
        noteWatched(entry, pos, dur, finished = finished, live = p.isCurrentMediaItemLive)
    }

    /**
     * What's known of [entry]'s end for the watched rule ([app.fireplayer.vod.countsAsWatched]): its parts, with where
     * its credits start and a real scene after them ([Segments.sceneAt]); null when none are known, or the ones kept are
     * still another's.
     */
    private fun endsOf(entry: Entry?): Segments? =
        segments?.takeIf { entry != null && segmentsFor?.startsWith(entry.key + "|") == true }

    /** [endsOf] the video playing now. */
    private fun currentEnds(): Segments? = endsOf(entries.getOrNull(player?.currentMediaItemIndex ?: -1))

    /**
     * Notes a film or episode for Glass Home's Continue Watching row (see [ContinueWatching]): where it is, how long it
     * really played since it was last noted, and whether it was watched to the end. Live channels never.
     */
    private fun noteWatched(entry: Entry, positionMs: Long, durationMs: Long, finished: Boolean, live: Boolean) {
        val played = takePlayed()
        watchNotedAt = SystemClock.elapsedRealtime()
        // Never a play from the add-ons: Glass Home's row would keep its link (FirePlayer's library has it instead).
        if (live || entry.storeKey != null) return
        // The episode found with the provider, or the one in the list that really is the next (see [lineUpNext]); otherwise
        // Continue Watching finds it by the title server's numbers itself.
        val next = entries.getOrNull(entries.indexOf(entry) + 1)?.takeIf { n ->
            val r = entry.real
            val nr = n.real
            n.nextEpisode || (r != null && nr != null && nr.series == r.series && nr > r)
        }
        ContinueWatching.watched(
            applicationContext,
            ContinueWatching.Played(
                uri = entry.uri,
                rawTitle = entry.rawTitle,
                type = entry.mimeType,
                headers = intent.getStringArrayExtra("headers")?.toList().orEmpty(),
                subtitles = entry.handedSubtitles.toList(),
                shown = entry.info,
                positionMs = positionMs,
                durationMs = durationMs.takeIf { it != C.TIME_UNSET } ?: 0L,
                playedMs = played,
                finished = finished,
                real = entry.real,
                next = next?.let { it.uri to it.rawTitle },
                nextReal = next?.real,
                match = matchFor(entry),
                nextMatch = next?.let { matchFor(it) },
            ),
        )
    }

    /**
     * What FirePlayer's own TMDB match says [entry] is, for Continue Watching: the show's guide (its TMDB id, name, year,
     * and the episode's TMDB numbers and name when the episode is matched), or a film's Fix match. Null for neither.
     */
    private fun matchFor(entry: Entry): WatchHistory.Match? {
        // From Films & Shows: the ids handed over with the play, never a name match.
        source?.takeIf { entry.storeKey != null }?.let { vod ->
            val t = vod.request.target.title
            val tmdbId = vod.request.tmdbId ?: return null
            val ref = vod.request.target.episode
            return WatchHistory.Match(
                tmdbId = tmdbId, title = t.name, year = PlayerMeta.year(t),
                season = ref?.season ?: 0, episode = ref?.episode ?: 0, episodeTitle = ref?.name,
            )
        }
        val g = guide
        val ep = guideEpisode(entry)
        if (g != null && ep != null && g.tmdbId > 0) {
            val m = SHOW_YEAR.matchEntire(g.show)
            val numbered = ep.match != ShowGuide.Match.NONE
            return WatchHistory.Match(
                tmdbId = g.tmdbId,
                title = m?.groupValues?.get(1)?.trim() ?: g.show,
                year = m?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                season = if (numbered) ep.season else 0,
                episode = if (numbered) ep.number else 0,
                episodeTitle = if (numbered) ep.name.ifEmpty { null } else null,
            )
        }
        if (entry.info.episode != null || NextEpisode.isEpisodeLink(entry.uri)) return null
        val portal = NextEpisode.portal(entry.uri) ?: return null
        val id = entry.uri.lastPathSegment?.substringBeforeLast('.') ?: return null
        val f = matchFixes.filmMatch(portal, id) ?: return null
        return WatchHistory.Match(f.tmdbId, f.name, f.year)
    }

    /** After a Fix match: Continue Watching's row for this video takes the new match at once. */
    private fun noteRematch(entry: Entry, episode: Boolean) {
        if (entry.storeKey != null) return
        val m = matchFor(entry) ?: return
        ContinueWatching.rematch(applicationContext, entry.uri, episode, m)
    }

    /** From [postPlayTick]: now and then while it plays, so a crash, a power cut or Fire OS stopping it loses little. */
    private fun noteWhilePlaying() {
        val p = player ?: return
        if (!p.isPlaying || resumeDialogShowing || SystemClock.elapsedRealtime() - watchNotedAt < WATCH_NOTE_EVERY_MS) return
        // Watched a while with the subtitles on now: kept for the show (LikeLast), looked at every half minute.
        val at = SystemClock.elapsedRealtime()
        if (likeLastSubs != null && at - likeLastSubsAt >= LIKE_LAST_WATCHED_MS && at - likeLastNotedAt >= 30_000L) {
            likeLastNotedAt = at
            noteLikeLast()
        }
        val entry = entries.getOrNull(p.currentMediaItemIndex) ?: return
        val pos = p.currentPosition
        val dur = p.duration
        // Not in the last minutes ("watched to the end" on leaving): credits playing on after a finish was noted would
        // bring the title back. Leaving or moving on notes it, with the time played meanwhile.
        if (dur != C.TIME_UNSET && dur - pos < 3 * 60_000) return
        // The resume point too: behind Home, Fire OS stops FirePlayer outright when memory is short, without onStop.
        val ends = endsOf(entry)
        source?.let {
            watchNotedAt = SystemClock.elapsedRealtime()
            it.record(pos, if (dur == C.TIME_UNSET) 0L else dur, ends?.creditsAt, ends?.sceneAt)
            return
        }
        // Nor once it's watched to the end by its known credits (or the scene after them), for the same reason.
        if (dur != C.TIME_UNSET && endReached(pos, dur, ends?.creditsAt, ends?.sceneAt)) return
        if (pos > 30_000 && !p.isCurrentMediaItemLive) prefs.savePosition(entry.key, pos)
        noteWatched(entry, pos, dur, finished = false, live = p.isCurrentMediaItemLive)
    }

    /** Adds up the time the film really plays: not paused, loading, or while a jump is being lined up. */
    private fun countPlaying(isPlaying: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (playingSince > 0) playedMs += now - playingSince
        playingSince = if (isPlaying && !seeking) now else 0L
    }

    private fun takePlayed(): Long {
        countPlaying(player?.isPlaying == true)
        return playedMs.also { playedMs = 0L }
    }

    /** Lets TiviMate know where we stopped (MX Player result contract). */
    private fun finishWithResult(animate: Boolean = true) {
        val p = player
        leftAt = SystemClock.elapsedRealtime()
        val result = Intent("com.mxtech.intent.result.VIEW")
        // Which episode the position is for, once a list has moved on to the next one. Web links only: handing back a
        // file:// link would crash the app on newer Android.
        // Never for a title opened from Continue Watching: its link (with the provider's login) is FirePlayer's alone.
        entries.getOrNull(p?.currentMediaItemIndex ?: if (asleep) startIndex else 0)?.uri
            ?.takeIf { !resumedFromRow && (it.scheme == "http" || it.scheme == "https") }
            ?.let { result.data = it }
        // A finished video is reported as finished, without a position, as MX Player does.
        if (p != null && !completed) {
            val duration = p.duration.takeIf { it != C.TIME_UNSET }
            result.putExtra("position", p.currentPosition.toInt())
            duration?.let { result.putExtra("duration", it.toInt()) }
            // VLC's names too, for apps that only read those.
            result.putExtra("extra_position", p.currentPosition)
            duration?.let { result.putExtra("extra_duration", it) }
        } else if (p == null && asleep && !completed && startPositionMs != C.TIME_UNSET) {
            // Let go of while paused: its place as kept then.
            val duration = sleptDurationMs.takeIf { it != C.TIME_UNSET }
            result.putExtra("position", startPositionMs.toInt())
            duration?.let { result.putExtra("duration", it.toInt()) }
            result.putExtra("extra_position", startPositionMs)
            duration?.let { result.putExtra("extra_duration", it) }
        }
        savePosition()
        leftSave = SystemClock.elapsedRealtime() - leftAt
        leaveSave.left()
        // Silence at once, and the film let go of: its decoders and what was loaded ahead are freed now, on the
        // player's own thread, while the TV changes back to its usual refresh rate (the screen blank anyway). Paused
        // instead, all of that came with the release a second later, in the middle of the app's first moments back
        // (on the Fire TV Stick 4K Max, 2 s of work while Glass Home was coming back). The player itself is released
        // only after the app is back on screen. Nothing more is heard from it: the screen is closing.
        // The TV back to its usual refresh rate now, while the app behind comes up: left to the window's going (once the
        // app behind had drawn), the switch came 1.4 s after Home on the Fire TV Stick 4K Plus, and everything coming up
        // meanwhile ran at the film's 24 frames a second, then waited for the switch.
        var stepAt = SystemClock.elapsedRealtime()
        if (shown?.get() === this) frameRateMatcher.reset()
        leftRate = SystemClock.elapsedRealtime() - stepAt
        stepAt += leftRate
        p?.let {
            it.removeListener(this)
            it.stop()
        }
        leftStop = SystemClock.elapsedRealtime() - stepAt
        result.putExtra("end_by", if (completed) "playback_completion" else "user")
        setResult(RESULT_OK, result)
        // Glass Home, if a film had it let go of the GPU, puts its screen back on it while this closes, not in its
        // first frame (over 2 s on the Fire TV Stick 4K Max, the remote not answering meanwhile)
        try {
            // At once (the foreground queue): with Home pressed, Glass Home starts its trip back on it
            sendBroadcast(Intent(GLASS_HOME_WARM).setPackage(GLASS_HOME).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
        } catch (_: RuntimeException) {
        }
        // Straight back to the app that opened us, without a lingering empty task. Opened by another app, the whole
        // player task goes: a player left in it from before (Home pressed, then Fire OS closed the app, so the newer
        // one couldn't close it) would otherwise come back and play the old film on Back.
        if (isTaskRoot || inPlayerTask()) finishAndRemoveTask() else finish()
        // Leaving with Home, Fire OS's own animation stays
        if (animate) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, android.R.anim.fade_out)
        }
    }

    /** This player's task was started by a player (opened from another app), not by FirePlayer's own home screen. */
    private fun inPlayerTask(): Boolean = try {
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).appTasks.any { t ->
            val info = t.taskInfo
            val id = if (Build.VERSION.SDK_INT >= 29) info.taskId else @Suppress("DEPRECATION") info.persistentId
            id == taskId && info.baseIntent.component?.className == PlayerActivity::class.java.name
        }
    } catch (e: RuntimeException) {
        false
    }

    // ---------------------------------------------------------------------
    // Player.Listener

    override fun onPlaybackStateChanged(state: Int) {
        handler.removeCallbacks(showBuffering)
        updateKeepScreenOn()
        noteStall(state)
        val now = SystemClock.elapsedRealtime()
        // Stage 4's watch: stalls while playing (after the first frame). One while the skip preview loads beside the
        // film, or just did, is the preview's: not counted toward a switch.
        source?.let { s ->
            if (state == Player.STATE_BUFFERING) s.buffering(true, excused = previewGuard.covers(now))
            else if (state == Player.STATE_READY) s.buffering(false)
        }
        // The film stopped to load while the preview ran (or just after, with no jump since): previews stop for it.
        if (state == Player.STATE_BUFFERING && readyOnce && player?.playWhenReady == true &&
            previewGuard.stalled(now, jumpedAt)
        ) previewOverloaded("stopped to load")
        if (state == Player.STATE_BUFFERING) {
            shownPercent = 0
            handler.postDelayed(showBuffering, 400)
            // A wait that quiet retries carry on with is still the same wait.
            if (retries == 0) waitingSince = SystemClock.elapsedRealtime()
        } else if (!(state == Player.STATE_IDLE && retryPending)) {
            hideBuffering()
        }
        if (state == Player.STATE_READY) {
            launchMark(LaunchLog.LOADED)
            // A film's copy far shorter than the film, picked by FirePlayer, gives way to the next copy at once: the
            // wrong video is held meanwhile (SourcePlayback.lengthKnown), and the end of a refresh-rate switch for it
            // doesn't start it again (the next copy's own rate is matched as it starts). With no copy left, its stop
            // message stays up.
            val held = source?.let { s -> player?.duration?.takeIf { it > 0 }?.let { d -> s.lengthKnown(d) } } == true
            if (held) {
                cancelSwitchWait()
                pausedForSwitch = false
                player?.pause()
            }
            pictureText.go()
            noteEpisodeLength()
            // The film's picture is known by now: how often the black-bar watch looks.
            updateGlassLoad()
            if (glassAfterSeek) {
                glassAfterSeek = false
                backdrop?.frameChanged()
            }
            findNextEpisode()
            if (!held) errorBox.visibility = View.GONE
            // The stopped player loaded again behind the freeze message (a subtitle added): it plays, so it's answered.
            if (frozeOut) {
                frozeOut = false
                freezeWatch.reset()
            }
            waitingSince = 0L
            retries = 0
            retryPending = false
            handler.removeCallbacks(deviceRetriesBack)
            handler.postDelayed(deviceRetriesBack, DEVICE_RETRY_WINDOW_MS / 2)
        }
        if (state == Player.STATE_ENDED && seeking && seekOffsetMs < 0) {
            // The film ended while a jump back in it was being lined up: make that jump instead of closing.
            commitSeek()
            player?.play()
            return
        }
        // An end the jump above has already left behind (the player is loading the new spot).
        if (state == Player.STATE_ENDED && player?.playbackState != Player.STATE_ENDED) {
            updateProgress()
            return
        }
        // Nothing could be opened at all: that isn't the film played to the end.
        if (state == Player.STATE_ENDED && player?.mediaItemCount == 0) {
            updateProgress()
            return
        }
        if (state == Player.STATE_ENDED) {
            val s = source
            // A copy that ended without really playing (a switch started it past its end), or a film's copy far shorter
            // than the film, isn't the film's end: nothing is recorded or closed, and the next copy plays from where the
            // film was (SourcePlayback.reachedEnd).
            if (s != null && !s.reachedEnd(player?.duration?.takeIf { it > 0 } ?: 0L)) {
                updateProgress()
                return
            }
            completed = true
            if (s != null) {
                // Watched to the end, recorded once; the next episode then starts from its own sources, when there is one.
                val e = currentEnds()
                player?.duration?.takeIf { it > 0 }?.let { d -> s.recordEnd(d, d, e?.creditsAt, e?.sceneAt) }
                if (s.ended(prefs.playNextEpisode)) return
            } else {
                prefs.savePosition(entries.getOrNull(player?.currentMediaItemIndex ?: 0)?.key ?: "", 0L)
            }
            finishWithResult()
        }
        updateProgress()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        countPlaying(isPlaying)
        noteWatching(isPlaying)
        backdrop?.playing = isPlaying
        updatePlayButton()
        updateKeepScreenOn()
        if (isPlaying) scheduleHide() else handler.removeCallbacks(hideControlsRunnable)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (sleepAtEnd && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && seeking && seekOffsetMs < 0) {
            // Same for a jump back right at the end with sleep set for the end of the video: it still stops there later.
            commitSeek()
            player?.play()
            return
        }
        updateKeepScreenOn()
        watchPause()
        // Only while still paused there: a jump back made at the very end has already set it playing again.
        if (sleepAtEnd && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && player?.playWhenReady == false) {
            // A copy from the add-ons that isn't the whole film didn't end it: the next copy plays (as at STATE_ENDED),
            // and the sleep waits for the film's own end.
            val s = source
            if (s != null && !s.reachedEnd(player?.duration?.takeIf { it > 0 } ?: 0L)) return
            completed = true
            entries.getOrNull(player?.currentMediaItemIndex ?: -1)?.let { prefs.savePosition(it.key, 0L) }
            finishWithResult()
            return
        }
        if (stylePreviewing) showTextCues()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Another episode: its black bars, if any, are found afresh.
        val film = mediaItem?.localConfiguration?.uri?.toString()
        if (film != barsFilm) {
            barsFilm = film
            barWatch?.reset()
            applyDisplayMode()
        }
        // The next episode's preloaded start is playing now: nothing more to load ahead.
        preloadNext(false)
        // Its first picture isn't that of a jump made near the end of the last one.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) jumpLogAt = 0L
        val now = player?.currentMediaItemIndex ?: playingIndex
        if (seeking && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && now != playingIndex && seekOffsetMs < 0) {
            // The episode ended while a jump back in it was being lined up: make that jump instead of moving on.
            val target = seekTarget()
            val previous = playingIndex
            cancelSeek()
            player?.seekTo(previous, target)
            return
        }
        // An episode that played to the end starts from the top next time.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && now != playingIndex) {
            entries.getOrNull(playingIndex)?.let {
                prefs.savePosition(it.key, 0L)
                noteWatched(it, 0L, C.TIME_UNSET, finished = true, live = false)
            }
        }
        // Any other jump being lined up was for the video that was playing, not this one.
        if (seeking) cancelSeek()
        if (now != playingIndex) {
            pictureText.discardAhead()
            // Another episode: the refresh rate is checked again, and the sound and subtitles picked are matched.
            matchedFpsForIndex = -1
            refusedForIndex = -1
            rematches = 0
            reapplyWishes = trackWishes.isNotEmpty()
            // Nothing a resume put back holds over another video's tracks.
            resumePutBack.clear()
        }
        playingIndex = now
        deviceRetries = 0
        freezeWatch.jumped()
        pictureWatch.reset()
        measuredFps = 0f
        fpsMeter.reset()
        lineUpNext()
        updateTitle()
        refreshLabels()
        // Moving on by itself keeps the picture up, so the episode after this one is looked up from here.
        if (player?.playbackState == Player.STATE_READY) findNextEpisode()
    }

    override fun onTracksChanged(tracks: Tracks) {
        // Another sound track (or the same one set up again) gets its own time to start.
        freezeWatch.jumped()
        pictureWatch.reset()
        // A resume: the sound and subtitles chosen last time, first (what's remembered for the show, or the downloaded
        // subtitles last on for this copy, aren't put over them).
        applyResumeTracks()
        pendingExternalSubId?.let { id ->
            val option = trackOptions(C.TRACK_TYPE_TEXT).firstOrNull { sameId(it, id) }
            if (option != null) {
                pendingExternalSubId = null
                selectTrack(option)
                // A downloaded one back on screen counts as used.
                savedFiles[id]?.let { name -> currentEntry()?.let { SavedSubtitles.use(this, it.key, name) } }
            }
        }
        // Adding a subtitle reloads the video; stay on the audio track that was playing.
        pendingAudioId?.let { id ->
            val option = trackOptions(C.TRACK_TYPE_AUDIO).firstOrNull { sameId(it, id) }
            if (option != null) {
                pendingAudioId = null
                if (!option.selected) selectTrack(option)
            }
        }
        recallAudio()
        if (reapplyWishes) reapplyChoices()
        // What a resume put back is left alone only in this pass (or until its downloaded file is on, after the reload).
        resumePutBack.settled(waiting = pendingExternalSubId != null)
        // The sound track playing is the one auto sync hears ahead, as it loads.
        embeddedCues.playingAudioId = selectedFormat(C.TRACK_TYPE_AUDIO)?.id
        followSubtitle()
        checkLikeLast()
        refreshLabels()
        updateChips()
        updateGlassLoad()
        matchFrameRate()
        updatePictureReading()
        // libass's overlay goes up the first time a styled track is chosen (see AssOverlay).
        if (libassShowing()) builtPlayer?.assOverlay?.show()
        // "Keep embedded styling" was switched before an ASS track showed up (still loading, or added later).
        if (stylingNeedsRebuild()) {
            handler.removeCallbacks(rebuildForAss)
            handler.post(rebuildForAss)
        }
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width > 0 && videoSize.height > 0) {
            val shape = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            if (abs(shape - barsShape) > 0.01f) {
                barsShape = shape
                barWatch?.reset()
            }
        }
        applyDisplayMode()
        updateChips()
        updateGlassLoad()
        backdrop?.frameChanged()
    }

    /**
     * Tells the black-bar watch whether the film is 4K on a TV short of memory ([GlassLoad.heavy]): it looks less often
     * then. The glass copies every film as the Glass refresh setting says, whatever its size or data rate (the user's
     * choice). Asked again whenever the video's format or size changes and when the film is ready.
     */
    private fun updateGlassLoad() {
        val smallRam = GlassLoad.smallRam(this)
        barWatch?.heavyVideo = GlassLoad.heavy(
            selectedFormat(C.TRACK_TYPE_VIDEO),
            player?.videoSize?.width ?: 0,
            player?.videoSize?.height ?: 0,
            smallRam,
        )
    }

    // When the picture was last brought back in step with the sound, so a file that keeps landing ahead can't loop.
    private var lastFrameFixAt = 0L
    // Set by a jump the viewer made, used up by the first frame after it.
    private var frameCheckArmed = false

    // The jump (or start part-way in) whose first picture the log's line waits for: when it was made (0: none waits),
    // where it was to go and where the film went on from.
    private var jumpLogAt = 0L
    private var jumpLogTargetMs = 0L
    private var jumpLogLandedMs = 0L
    private var jumpLogStart = false
    // What the film's reader had noted before it ([MkvJump]): a note that's another one by then is this jump's.
    private var jumpLogNoteBefore: MkvJump.Mark? = null

    /** A jump to [targetMs] is made (or, [start], a film set to start there): its first picture gets a line in the log. */
    private fun jumpLogArm(targetMs: Long, start: Boolean = false) {
        jumpLogAt = SystemClock.elapsedRealtime()
        jumpLogTargetMs = targetMs
        jumpLogLandedMs = targetMs
        jumpLogStart = start
        jumpLogNoteBefore = MkvJump.last
    }

    /**
     * The first frame after a break in the frames ([JumpFrameCheck]), handed over to be shown at [shownAt]: the jump's
     * line for the log when it's that jump's first picture ([JumpLine.own]), then its check.
     */
    private fun firstFrameAfterBreak(frameMs: Long, shownAt: Long) {
        val at = jumpLogAt
        if (at != 0L) {
            val waited = shownAt - at
            if (waited > JUMP_LOG_WINDOW_MS) {
                // So long after, it's some other break's frame (the next episode's first), not this jump's.
                jumpLogAt = 0L
            } else if (JumpLine.own(frameMs, jumpLogLandedMs, shownAt, at)) {
                jumpLogAt = 0L
                val key = JumpLine.keyMs(MkvJump.last.takeIf { it !== jumpLogNoteBefore }, jumpLogLandedMs)
                android.util.Log.i(TAG, JumpLine.text(jumpLogTargetMs, jumpLogLandedMs, frameMs, waited, key, jumpLogStart))
            }
        }
        checkFrameAfterJump(frameMs)
    }

    /**
     * The first frame after a jump came from later than where the film is (the jump landed on an index point that isn't
     * a keyframe; see [JumpFrameCheck]): the picture would hold there while the sound plays up to it. Jumping exactly to
     * that frame instead starts the sound there too, from what's already loaded.
     */
    private fun checkFrameAfterJump(frameMs: Long) {
        val p = player ?: return
        if (seeking || p.isPlayingAd) return
        val now = SystemClock.elapsedRealtime()
        // Only the first frame after a jump the viewer made, once: never in the middle of playing, where another jump
        // would only take the subtitle on screen away.
        if (!frameCheckArmed || now - jumpedAt > FRAME_CHECK_WINDOW_MS) return
        frameCheckArmed = false
        if (now - lastFrameFixAt < FRAME_FIX_GAP_MS) return
        val ahead = frameMs - p.currentPosition
        if (ahead !in FRAME_AHEAD_MIN_MS..FRAME_AHEAD_MAX_MS) return
        if (frameMs > p.bufferedPosition) return
        lastFrameFixAt = now
        android.util.Log.w(TAG, "Picture landed ${ahead} ms ahead of the sound after a jump: jumping to its frame at $frameMs")
        p.setSeekParameters(SeekParameters.EXACT)
        p.seekTo(frameMs)
        p.setSeekParameters(PlayerFactory.FILM_SEEK)
    }

    override fun onRenderedFirstFrame() {
        // The start's timing, once: from OK (or this screen's start) to this first picture.
        if (!launch.done) {
            launchMark(LaunchLog.FRAME)
            // A first link checked ahead, as the viewer rested on what OK plays: said beside the steps (never a link).
            val ahead = source?.session?.aheadNote()
            android.util.Log.i(PlaybackDiag.TAG, launch.line(listOfNotNull(launchNote.ifEmpty { null }, ahead).joinToString(" · ")))
        }
        // The first picture of a new player or video, or after a jump: the glass copies it.
        backdrop?.frameChanged()
        // A source from the add-ons started: it's the last release used, and stage 3's limit is over.
        source?.firstFrame()
    }

    override fun onCues(cueGroup: CueGroup) {
        val (pictures, text) = cueGroup.cues.partition { it.bitmap != null }
        lastPictureCues = pictures
        lastTextCues = text
        showCues()
    }

    /** Shows what changed on screen: a new subtitle, or a picture subtitle's words once they're read. */
    private fun showCues() {
        showTextCues()
        // It can have more lines, or (a picture) sit elsewhere: move it clear of the controls at once.
        if (controlsShown || seeking || notice) liftSubtitles(animate = false)
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        // Every jump, the viewer's or FreezeWatch's own: the film's time starts afresh there.
        freezeWatch.jumped()
        pictureWatch.reset()
        // The wait after a jump is the jump's, not the copy's.
        if (reason == Player.DISCONTINUITY_REASON_SEEK) jumpedAt = SystemClock.elapsedRealtime()
        if (reason == Player.DISCONTINUITY_REASON_SEEK) source?.jumped()
        // A jump of FirePlayer's own back into step isn't checked again.
        if (reason == Player.DISCONTINUITY_REASON_SEEK) frameCheckArmed = SystemClock.elapsedRealtime() - lastFrameFixAt > 1_000L
        // The log's line for this jump, once its first picture shows; where it went on from, when that's a keyframe
        // near where it was to go.
        if (reason == Player.DISCONTINUITY_REASON_SEEK) jumpLogArm(newPosition.positionMs)
        if (reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT && jumpLogAt != 0L) jumpLogLandedMs = newPosition.positionMs
        // A jump while already waiting is a new wait (the state doesn't change), so the percentage starts again.
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            restartPostPlayCount(newPosition.positionMs)
            shownPercent = 0
            percentFrom = SystemClock.elapsedRealtime()
            glassAfterSeek = true
        }
        // Going back reloads the film from there (nothing behind is kept), so what was lined up to read is stale.
        if (reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.positionMs < oldPosition.positionMs) {
            pictureText.discardAhead()
        }
    }

    /**
     * Draws the current subtitles in the chosen style. While the Subtitle style window is open
     * and the video is paused with nothing on screen, example text shows the style instead.
     */
    private fun showTextCues() {
        readPictures()
        // libass draws its own subtitles; picture subtitles are images. Example text would sit on top of them.
        val otherShowing = lastPictureCues.isNotEmpty() || libassShowing()
        // A new episode's first downloaded lines can wait a moment for auto sync to say where they go.
        val held = shownTextCues.isNotEmpty() && ::autoSync.isInitialized && autoSync.holdsCues()
        val text = if (held) emptyList() else styler.normalize(shownTextCues)
        val preview = stylePreviewing && text.isEmpty() && !otherShowing && player?.playWhenReady != true
        screenSubtitles.setCues(if (preview) styler.sample() else text)
        frameSubtitles.setCues(styler.pictures(shownPictureCues))
    }

    /**
     * Picture subtitles (Blu-ray, DVD) are drawn as text in the chosen style when the file's own styling is off,
     * using their text as read by [PictureText]; the picture itself never shows ([PictureLines]). Most are read ahead.
     * One that isn't (the reader still loading after subtitles were turned on, or after a jump) shows nothing until
     * it's read, then its text for the rest of its time. Pictures with no words in them show nothing.
     */
    private fun readPictures() {
        shownTextCues = lastTextCues
        shownPictureCues = lastPictureCues
        val language = selectedFormat(C.TRACK_TYPE_TEXT)?.language
        if (lastPictureCues.isEmpty() || styler.keepEmbedded || !pictureText.canRead(language)) {
            readingDone(read = false)
            return
        }
        shownPictureCues = emptyList()
        val texts = lastPictureCues.map { cue -> cue.bitmap?.let { pictureText.textOf(it) } }
        if (PictureLines.waiting(texts)) {
            if (readingPictures !== lastPictureCues) {
                readingDone(read = false)
                readingPictures = lastPictureCues
                readingSince = SystemClock.uptimeMillis()
                for (cue in lastPictureCues) cue.bitmap?.let { pictureText.prepare(it, language, soon = true) }
            }
        } else {
            readingDone(read = true)
        }
        val read = PictureLines.shown(texts, lastPictureCues.map { cue -> cue.line.takeIf { it != Cue.DIMEN_UNSET } })
        if (read.isEmpty()) return
        shownTextCues = if (styler.filePosition) {
            // "As in the file": each picture's words go where the picture was (bottom ones still stack at the bottom).
            lastTextCues + read.map { placedLikePicture(lastPictureCues[it], texts[it]!!) }
        } else {
            lastTextCues + Cue.Builder().setText(read.joinToString("\n") { texts[it]!! }).build()
        }
    }

    /** A line that wasn't read when it was due: how long its words took, or that its time ended first (for the log). */
    private fun readingDone(read: Boolean) {
        if (readingPictures == null) return
        val ms = SystemClock.uptimeMillis() - readingSince
        android.util.Log.i(TAG, if (read) "Picture subtitle read as text $ms ms after it was due" else "Picture subtitle's time ended unread after $ms ms")
        readingPictures = null
    }

    private fun libassShowing(): Boolean = assHandler != null && AssOverlay.isStyled(selectedFormat(C.TRACK_TYPE_TEXT))

    override fun onPlayerError(error: PlaybackException) {
        val p = player ?: return
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            p.seekToDefaultPosition()
            p.prepare()
            return
        }
        val now = SystemClock.elapsedRealtime()
        // Sound or a decoder that won't start is usually the TV still switching refresh rate, or the app
        // that opened us not having let go of it yet. The player only waits a fifth of a second for it;
        // starting again a moment later works.
        val device = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED || error.errorCode in 5000..5999
        handler.removeCallbacks(deviceRetriesBack)
        if (device) {
            if (deviceRetries == 0) firstDeviceErrorAt = now
            // Like the network retries, these stop after a while, so a failure that keeps coming back ends in an error.
            if (deviceRetries < MAX_DEVICE_RETRIES && now - firstDeviceErrorAt < DEVICE_RETRY_WINDOW_MS) {
                deviceRetries++
                // Not before a refresh-rate switch has settled, or it fails the same way.
                retryQuietly(maxOf(1_000L * deviceRetries, displaySwitchAt + DISPLAY_SETTLE_MS - now))
                return
            }
        }
        // Dropped connections and slow servers (common right after a jump) are retried quietly,
        // waiting a little longer each time, before an error is shown.
        val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        // A missing video won't come back. Other refusals are retried: IPTV servers often answer 403
        // for a few seconds after a jump, while the old connection still counts against the limit.
        // A live channel's server may answer 404 for a moment while its source restarts; that one is tried again.
        val permanent = (status == 404 || status == 410) && !p.isCurrentMediaItemLive
        // From the add-ons, a refused link (401, 403 too: expired, or made for another address) stays refused: the
        // failure table asks the add-on for a fresh one at once, instead of this link again for up to a minute.
        // Not while the skip preview loads beside the film, or just did: a refusal then is its second connection's
        // doing (a server allowing one), so the same link is tried again quietly instead.
        val refusedLink = source != null && Recovery.linkRefused(status) && !previewGuard.covers(now)
        val network = error.errorCode in 2000..2999 && error.errorCode !in NOT_RETRIED && !permanent && !refusedLink
        // The player has already tried a few times by the time an error comes, so the time counts from when the
        // viewer started waiting, not from the error.
        if (retries == 0) {
            firstErrorAt = if (waitingSince > 0) waitingSince else now
            roundStartedAt = firstErrorAt
        }
        // Quiet retries stop after a while, so a server that's down shows an error instead of a spinner forever. One
        // more try is only made if it would end inside that time, guessing it takes as long as the last one did.
        // The first error is always tried again: the wait before it may have been mostly film arriving, slowly.
        val nextRoundEndsAt = now + (now - roundStartedAt)
        if (network && retries < MAX_RETRIES && (retries == 0 || nextRoundEndsAt - firstErrorAt < RETRY_WINDOW_MS)) {
            retries++
            val step = if (status != null && status in 400..499) 3_000L else 1_000L
            if (source != null) android.util.Log.i(PlaybackDiag.TAG, "recovery error ${error.errorCode}" +
                (status?.let { " (HTTP $it)" } ?: "") + ": same link again in ${step * retries / 1000} s (try $retries of $MAX_RETRIES)")
            retryQuietly(step * retries)
            return
        }
        retries = 0
        deviceRetries = 0
        retryPending = false
        // From the add-ons: the failure table says what's next (another source, a retry, the sound on the Stick, stop).
        source?.let { s ->
            hideBuffering()
            health = health.copy(failures = health.failures + 1)
            keepHealth()
            // The picture's decoder failed: no picture here for this copy, so the next one plays, with a note. The copy's
            // doing when the decoder failed on it (4003-4005), not when one couldn't be set up (4001, 4002: the device's);
            // its format's when the decoder doesn't take that format.
            val exo = error as? ExoPlaybackException
            if (PictureWatch.decoderFailed(error.errorCode, exo?.rendererFormat?.sampleMimeType)) {
                val format = exo != null && exo.type == ExoPlaybackException.TYPE_RENDERER && exo.rendererFormatSupport != C.FORMAT_HANDLED
                noPicture("the video decoder failed (error ${error.errorCode})", copyFault = format || error.errorCode >= 4003,
                    formatWide = format)
                return
            }
            s.failed(error.errorCode, status)
            return
        }
        hideBuffering()
        // The error box needs OK, so a settings window can't be left in front of it.
        if (panel.isOpen) panel.close()
        errorText.text = errorMessage(error, status)
        // This copy didn't play: counted against it when copies are compared.
        health = health.copy(failures = health.failures + 1)
        keepHealth()
        // The number helps if the error has to be reported; the name of the code would be noise here.
        errorHint.text = "Press OK to try again  ·  Error ${error.errorCode}"
        errorBox.visibility = View.VISIBLE
        updateKeepScreenOn()
        hideControls()
        checkScreens(error, status)
    }

    /**
     * When the video wouldn't load because every screen the provider allows is in use, the error says so. The
     * provider is asked once the error is up, when the player's own connection has let go.
     */
    private fun checkScreens(error: PlaybackException, status: Int?) {
        val shown = ++errorsShown
        if (error.errorCode !in 2000..2999 || status == 404 || status == 410) return
        val uri = entries.getOrNull(player?.currentMediaItemIndex ?: startIndex)?.uri ?: return
        if (XtreamAccount.login(uri) == null) return
        val account = XtreamAccount(headersFromIntent())
        thread(name = "FirePlayerScreens", isDaemon = true) {
            val screens = account.screens(uri)?.takeIf { it.full } ?: return@thread
            handler.post {
                if (isFinishing || shown != errorsShown || errorBox.visibility != View.VISIBLE) return@post
                errorText.text = "Your account's screen limit is reached (${screens.inUse} of ${screens.allowed} in use). " +
                    "Stop watching on another device, then try again."
            }
        }
    }

    /** When playback has just been taken past a damaged stretch of the file, says so in a corner for a few seconds. */
    private fun tellDamageSkip() {
        val p = player ?: return
        if (!p.isPlaying) return
        val uri = p.currentMediaItem?.localConfiguration?.uri?.toString()
        val skip = damageSkips.reached(uri, p.currentPosition) ?: return
        val seconds = ((skip.toMs - skip.fromMs + 500) / 1000).coerceAtLeast(1)
        health = health.copy(skips = health.skips + 1)
        skipNoteTitle.text = "Skipped $seconds s"
        skipNoteDetail.text = "${formatTime(skip.fromMs, long = true)}–${formatTime(skip.toMs, long = true)} · damaged on the server"
        handler.removeCallbacks(hideSkipNote)
        skipNote.animate().cancel()
        // Under the title and clock while the controls are up, so it never sits on them.
        skipNote.translationY = if (topBar.visibility == View.VISIBLE) topBar.bottom.toFloat() else 0f
        if (skipNote.visibility != View.VISIBLE) {
            skipNote.alpha = 0f
            skipNote.visibility = View.VISIBLE
        }
        skipNote.animate().alpha(1f).setDuration(SKIP_NOTE_FADE_MS).start()
        handler.postDelayed(hideSkipNote, SKIP_NOTE_MS)
    }

    private val hideSkipNote = Runnable {
        skipNote.animate().cancel()
        skipNote.animate().alpha(0f).setDuration(SKIP_NOTE_FADE_MS).withEndAction { skipNote.visibility = View.GONE }.start()
    }

    /** Tries again after [delayMs] with the spinner up instead of an error. */
    private fun retryQuietly(delayMs: Long) {
        retryPending = true
        shownPercent = 0
        handler.removeCallbacks(showBuffering)
        buffering.visibility = View.VISIBLE
        handler.removeCallbacks(retryRunnable)
        handler.postDelayed(retryRunnable, delayMs)
    }

    /**
     * From [postPlayTick]: a film meant to be playing whose time stands still is started again, step by step (see
     * [FreezeWatch]). With the TV off, Fire OS's sound once stopped taking the film's sound, and the picture stood still
     * for half an hour with nothing said, until the viewer paused and played again.
     */
    private fun checkFreeze() {
        val p = player ?: return
        val now = SystemClock.elapsedRealtime()
        val held = filmHeld()
        val event = freezeWatch.check(
            FreezeWatch.Sample(
                playing = p.isPlaying,
                waiting = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING,
                held = held,
                positionMs = p.currentPosition,
                bufferedMs = p.bufferedPosition,
                durationMs = p.duration,
                live = p.isCurrentMediaItemLive,
                seekable = p.isCurrentMediaItemSeekable,
                switchAtMs = displaySwitchAt,
                threadSilentMs = threadBeat?.silentMs(now) ?: 0L,
            ),
        ) ?: return
        if (event is FreezeWatch.Event.Recovered) {
            val how = when (event.after) {
                FreezeWatch.Step.PAUSE_PLAY -> "pausing and playing"
                FreezeWatch.Step.JUMP -> "jumping to the same spot"
                else -> "a new player"
            }
            android.util.Log.i(TAG, "Film playing again at ${formatTime(event.positionMs, long = true)} after $how " +
                "(stuck ${event.stuckMs / 1000} s)")
            return
        }
        val act = event as FreezeWatch.Event.Act
        val at = formatTime(act.positionMs, long = true)
        val stuck = "${act.stuckMs / 1000} s"
        when (act.step) {
            FreezeWatch.Step.PAUSE_PLAY -> {
                android.util.Log.w(TAG, "Film stuck at $at for $stuck with ${act.aheadMs / 1000} s loaded ahead: pausing " +
                    "and playing again (the sound may have stopped taking it)")
                pausedForFreeze = true
                p.pause()
                handler.removeCallbacks(resumeAfterFreeze)
                handler.postDelayed(resumeAfterFreeze, FREEZE_PAUSE_MS)
            }
            FreezeWatch.Step.JUMP -> {
                android.util.Log.w(TAG, "Still stuck at $at ($stuck): jumping to the same spot, which starts the sound afresh")
                // Exactly a millisecond on: a jump to where the film already is does nothing at all, and one allowed onto a
                // keyframe could land on the very picture it stands on. Forward, so subtitles read ahead are kept.
                p.setSeekParameters(SeekParameters.EXACT)
                p.seekTo(p.currentPosition + 1)
                p.setSeekParameters(PlayerFactory.FILM_SEEK)
            }
            FreezeWatch.Step.NEW_PLAYER -> {
                val why = if (act.threadSilent) "The player hasn't answered for $stuck at $at" else "Still stuck at $at ($stuck)"
                android.util.Log.w(TAG, "$why: building a new player")
                rebuildOnRetry = true
                retryQuietly(0L)
            }
            FreezeWatch.Step.MESSAGE -> {
                android.util.Log.w(TAG, "Still stuck at $at ($stuck) after a new player: showing a message")
                showFrozen()
            }
        }
        logHdmiSound()
    }

    /** Held on purpose, or something in front of the film (Alexa, a system window): not watched. */
    private fun filmHeld(): Boolean = seeking || pausedForSwitch || pausedForFreeze || retryPending || resumeDialogShowing ||
        errorBox.visibility == View.VISIBLE || completed || isFinishing || !hasWindowFocus()

    /**
     * From [postPlayTick], for a film or episode from the add-ons: a copy whose picture this Stick doesn't show (no
     * frame while its sound plays, or none of the TV's decoders takes it: [PictureWatch]) gives way to the next copy,
     * with a note. Never judged by what the frames show; not while held, or with no surface to show the picture on.
     */
    private fun checkPicture() {
        if (source == null) return
        val p = player ?: return
        val tracks = p.currentTracks
        val counters = p.videoDecoderCounters
        counters?.ensureUpdated()
        val why = pictureWatch.check(
            playing = p.isPlaying,
            held = filmHeld() || surfaceView.holder.surface?.isValid != true,
            positionMs = p.currentPosition,
            durationMs = p.duration,
            hasVideo = tracks.containsType(C.TRACK_TYPE_VIDEO),
            decodable = tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true),
            framesShown = counters?.renderedOutputBufferCount?.toLong() ?: -1L,
        ) ?: return
        val none = why == PictureWatch.Why.NO_DECODER
        noPicture(if (none) "none of this TV's video decoders takes its picture" else "no frame while its sound played",
            copyFault = true, formatWide = none)
    }

    /**
     * The copy playing showed no picture here ([why], for the log): the next copy plays. Kept with how the copy played
     * ([CopyHealth.noPicture]: not picked by itself again) only when none of its picture showed in this play and the copy
     * is the cause ([copyFault]), not the device (a decoder that couldn't be set up) nor a picture that stopped after
     * playing; only then the note says so. [formatWide]: this TV takes no copy of its format, so they're passed over too.
     */
    private fun noPicture(why: String, copyFault: Boolean, formatWide: Boolean) {
        val s = source ?: return
        val at = formatTime(player?.currentPosition ?: 0L, long = true)
        android.util.Log.w(PlaybackDiag.TAG, "recovery no picture at $at: $why")
        healthFor(player?.currentMediaItem?.localConfiguration?.uri)
        val never = health.renderedFrames == 0L
        if (never && copyFault) health = health.copy(noPicture = health.noPicture + 1)
        keepHealth()
        s.noPicture(formatWide, said = never)
    }

    private val resumeAfterFreeze = Runnable {
        if (pausedForFreeze) {
            pausedForFreeze = false
            player?.play()
        }
    }

    /**
     * The film froze and nothing started it again: it's stopped (at once, even if the player's own thread is stuck), which
     * lets go of the sound, the decoders and the provider's connection and lets the TV sleep, and the viewer is told.
     */
    private fun showFrozen() {
        player?.stop()
        frozeOut = true
        retries = 0
        deviceRetries = 0
        retryPending = false
        hideBuffering()
        // The error box needs OK, so a settings window can't be left in front of it.
        if (panel.isOpen) panel.close()
        errorText.text = "The film froze and couldn't be started again. Fire TV's sound may have stopped working " +
            "(it can while the TV is off)."
        errorHint.text = "Press OK to try again  ·  If it keeps freezing, restart the Fire TV"
        errorBox.visibility = View.VISIBLE
        updateKeepScreenOn()
        hideControls()
    }

    /**
     * For the logs: whether Fire OS has the TV's HDMI sound output just now (none while the TV is off). Asked on a thread
     * of its own, as the sound system may be what's stuck.
     */
    private fun logHdmiSound() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val audio = getSystemService(AudioManager::class.java) ?: return
        thread(name = "FirePlayerSoundOutputs", isDaemon = true) {
            val outputs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return@thread
            val hdmi = outputs.any { it.type == AudioDeviceInfo.TYPE_HDMI }
            android.util.Log.i(TAG, "HDMI sound output while the film was stuck: " + if (hdmi) "there" else "none (the TV may be off)")
        }
    }

    private fun errorMessage(error: PlaybackException, status: Int?): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Can't reach the video. Check your connection."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> when (status) {
            404, 410 -> "This video isn't on the server any more."
            401, 403 -> "The server refused the video. Your account may be busy on another device."
            else -> "The server refused the video."
        }
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "The video file couldn't be found."
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "FirePlayer isn't allowed to open this file."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "This video file looks damaged."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> "This kind of video file isn't supported."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "This video format isn't supported on this device."
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> "The sound couldn't start. Try Surround passthrough Off in Settings."
        else -> "The video stopped playing."
    }

    private val showBuffering = Runnable {
        // Over a picture that stopped to load, the ring fades in (its alpha only) instead of popping up.
        if (buffering.visibility != View.VISIBLE) {
            buffering.alpha = 0f
            buffering.visibility = View.VISIBLE
            buffering.animate().alpha(1f).setDuration(RING_FADE_MS).start()
        }
        handler.removeCallbacks(updateBufferingInfo)
        handler.post(updateBufferingInfo)
    }

    private fun hideBuffering() {
        // Gone at once (the film plays), and whole again for wherever it's next put up without a fade.
        buffering.animate().cancel()
        buffering.alpha = 1f
        buffering.visibility = View.GONE
        bufferingInfo.visibility = View.GONE
        handler.removeCallbacks(updateBufferingInfo)
    }

    /**
     * While the film is loading before it plays, how much of the wait is done, and when the connection brings the film
     * slower than it plays, that this is why the wait is long. Nothing while it's still opening the file or retrying.
     */
    private val updateBufferingInfo = object : Runnable {
        override fun run() {
            if (buffering.visibility != View.VISIBLE) {
                bufferingInfo.visibility = View.GONE
                return
            }
            val wait = bufferWait()
            val current = !retryPending && wait != null && wait.atMs > percentFrom &&
                SystemClock.elapsedRealtime() - wait.atMs < 1_000
            if (current && wait != null) {
                // The target can grow as the connection is measured; the number shown only goes up.
                shownPercent = maxOf(shownPercent, (wait.fraction * 100).toInt().coerceAtMost(99))
                val percent = shownPercent
                bufferingInfo.text = if (wait.slowLine) "$percent%\nConnection slower than this film" else "$percent%"
            }
            bufferingInfo.visibility = if (current) View.VISIBLE else View.GONE
            handler.postDelayed(this, 250)
        }
    }

    /**
     * The server turning the film away just after the preview asked for video, or cutting the film's connection off
     * just as the preview connected, usually means it allows one connection at a time; previews then stop so the film
     * keeps it. Only the film's own link counts (not a subtitle file), and only an answer that means "no" or a
     * connection dropped at that moment (not a hiccup the film retries past).
     */
    // Auto sync waits while the picture drops frames: the film comes first.
    private val droppedFrames = object : AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            autoSync.framesDropped()
        }
    }

    private val filmLoadErrors = object : AnalyticsListener {
        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean,
        ) {
            val film = entries.getOrNull(playingIndex)?.uri ?: return
            if (loadEventInfo.dataSpec.uri != film) return
            val refused = SeekPreview.isRefusal(error) && seekPreview.requestedWithin(8_000)
            // A server that cuts the older connection off when another opens: a working film connection dropped just
            // as the preview connected. Twice, so one ordinary drop doesn't end previews.
            var cutOff = false
            if (SeekPreview.isCutOff(error) && IdleCloseDataSource.openedWithin(SeekPreview.CUT_OFF_MS)) {
                val now = SystemClock.elapsedRealtime()
                // Twice close together, not two chance drops far apart.
                if (now - lastPreviewCutOffAt > CUT_OFF_PAIR_MS) previewCutOffs = 0
                lastPreviewCutOffAt = now
                cutOff = ++previewCutOffs >= 2
            }
            if (refused || cutOff) seekPreview.serverRefused()
        }
    }

    // ---------------------------------------------------------------------
    // Views

    private fun bindViews() {
        root = findViewById(R.id.root)
        videoFrame = findViewById(R.id.video_frame)
        surfaceView = findViewById(R.id.surface_view)
        frameSubtitles = findViewById(R.id.frame_subtitles)
        screenSubtitles = findViewById(R.id.screen_subtitles)
        buffering = findViewById(R.id.buffering)
        postPlay = findViewById(R.id.post_play)
        postPlayNext = findViewById(R.id.post_play_next)
        postPlayCredits = findViewById(R.id.post_play_credits)
        postPlayGo = findViewById(R.id.post_play_go)
        skipButton = findViewById(R.id.skip_button)
        skipButton.chosen = true
        skipButton.pod = true
        skipButton.setOnClickListener { skipPart() }
        skipPod = findViewById(R.id.skip_pod)
        skipPod.pod = true
        skipPod.setOnClickListener { skipPart() }
        dimmerView = findViewById(R.id.dimmer)
        postPlayGo.countdown = { postPlayProgress() }
        postPlayIcon = postPlayGo.compoundDrawablesRelative[0]
        bufferingInfo = findViewById(R.id.buffering_info)
        scrimTop = findViewById(R.id.scrim_top)
        scrimBottom = findViewById(R.id.scrim_bottom)
        topBar = findViewById(R.id.top_bar)
        titleView = findViewById(R.id.title)
        subtitleView = findViewById(R.id.subtitle)
        clockView = findViewById(R.id.clock)
        bottomBlock = findViewById(R.id.bottom_block)
        chips = findViewById(R.id.chips)
        chipResolution = findViewById(R.id.chip_resolution)
        chipFps = findViewById(R.id.chip_fps)
        chipAudio = findViewById(R.id.chip_audio)
        chipFormat = findViewById(R.id.chip_format)
        chipPortal = findViewById(R.id.chip_portal)
        seekBubble = findViewById(R.id.seek_bubble)
        previewNote = findViewById(R.id.preview_note)
        seekPreview = SeekPreview(
            card = findViewById(R.id.preview_card),
            frame = findViewById(R.id.preview_frame),
            texture = findViewById(R.id.preview_texture),
            dim = findViewById(R.id.preview_dim),
            time = findViewById(R.id.preview_time),
            format = { formatTime(it, longTimes == true) },
            create = { allowLoading -> PlayerFactory.buildPreview(this, headersFromIntent(), allowLoading) },
            // Subtitles from where the film is now would sit under a picture of somewhere else; they step aside.
            onShowing = { showing ->
                val alpha = if (showing) 0f else 1f
                subtitlesAlpha = alpha
                screenSubtitles.animate().alpha(alpha).setDuration(150).start()
                frameSubtitles.animate().alpha(alpha).setDuration(150).start()
            },
            // Mid-skip the card shows the "+4:00"; the note waits for the jump. The screen gets the preview's one short
            // line, the log why.
            onFailed = { why ->
                android.util.Log.i(TAG, "Skip preview off for this video: $why")
                if (seeking) pendingNotice = SeekPreview.NOTE else showNotice(SeekPreview.NOTE, NOTE_MS, preview = true)
            },
            // On a TV short of memory (under 2.6 GiB) the preview's player goes 3 s after skipping stops, and a video
            // with only pictures bigger than 1080p gets no preview (see PlayerFactory.buildPreview).
            holdMs = FilmMemory.tier(this).previewHoldMs,
            upTo1080pOnly = FilmMemory.tier(this).short,
        )
        seekRow = findViewById(R.id.seek_row)
        timeElapsed = findViewById(R.id.time_elapsed)
        seekBar = findViewById(R.id.seek_bar)
        timeRemaining = findViewById(R.id.time_remaining)
        buttonsArea = findViewById(R.id.buttons_area)
        mainRow = findViewById(R.id.main_row)
        moreRow = findViewById(R.id.more_row)
        arrowDown = findViewById(R.id.arrow_down)
        arrowUp = findViewById(R.id.arrow_up)
        btnPlay = findViewById(R.id.btn_play)
        btnRestart = findViewById(R.id.btn_restart)
        btnNext = findViewById(R.id.btn_next)
        nextGroup = findViewById(R.id.next_group)
        btnEpisodes = findViewById(R.id.btn_episodes)
        episodesGroup = findViewById(R.id.episodes_group)
        btnSubs = findViewById(R.id.btn_subs)
        btnAudio = findViewById(R.id.btn_audio)
        subsLabel = findViewById(R.id.subs_label)
        subsMisfit = findViewById(R.id.subs_misfit)
        audioLabel = findViewById(R.id.audio_label)
        errorBox = findViewById(R.id.error_box)
        errorHint = findViewById(R.id.error_hint)
        skipNote = findViewById(R.id.skip_note)
        skipNoteTitle = findViewById(R.id.skip_note_title)
        skipNoteDetail = findViewById(R.id.skip_note_detail)
        errorText = findViewById(R.id.error_text)

        // Holds focus while the controls are hidden.
        focusSink = View(this).apply { isFocusable = true }
        root.addView(focusSink, 1, 1)
        focusSink.requestFocus()

        // The design uses the D-pad for frame-precise seeking, so the controls never auto-scroll.
        frameSubtitles.setApplyEmbeddedStyles(true)

        btnPlay.setOnClickListener { togglePlay() }
        btnRestart.setOnClickListener { player?.seekTo(0); player?.play() }
        btnNext.setOnClickListener {
            val s = source
            if (s != null) {
                // From Films & Shows: the next episode starts from its own sources (the same kind as this one's).
                hidePostPlay()
                s.ended(playNext = true)
            } else {
                lineUpNext(); savePosition(); player?.seekToNextMediaItem(); player?.play()
            }
        }
        btnSubs.setOnClickListener { openSubtitlesPanel(btnSubs) }
        btnAudio.setOnClickListener { openAudioPanel(btnAudio) }
        btnEpisodes.setOnClickListener { openEpisodes() }
        focusEffect(btnEpisodes, 1.08f, findViewById(R.id.episodes_label))
        episodesSheet = EpisodesSheet(this, root).apply {
            onPlay = { ep -> playEpisode(ep) }
            onClosed = { fadeSubtitles(true); showControls(btnEpisodes); restartPause() }
        }
        focusEffect(btnPlay, 1.08f)
        focusEffect(btnRestart, 1.08f, findViewById(R.id.restart_label))
        focusEffect(btnNext, 1.08f, findViewById(R.id.next_label))
        focusEffect(btnSubs, 1.04f, findViewById(R.id.subs_name))
        focusEffect(btnAudio, 1.04f, findViewById(R.id.audio_name))
        seekBar.onThumbMoved = { placeBubble() }
        timeRemaining.gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }

    /**
     * Selected buttons grow slightly, so moving around feels smooth rather than jumpy. A round button's [label] fades in
     * under it only while it's selected, and grows with it from the button's middle, so it keeps its 4dp gap below the
     * circle the way the icon row's names do (they grow with their whole item).
     */
    private fun focusEffect(button: View, scale: Float, label: View? = null) {
        button.setOnFocusChangeListener { v, hasFocus ->
            val s = if (hasFocus) scale else 1f
            // Eased, like the rest of the controls, rather than at an even pace.
            v.animate().scaleX(s).scaleY(s).setDuration(140).setInterpolator(FOCUS_EASE).start()
            if (label != null) {
                label.pivotX = v.left + v.width / 2f - label.left
                label.pivotY = v.top + v.height / 2f - label.top
                if (hasFocus) label.visibility = View.VISIBLE
                label.animate().alpha(if (hasFocus) 1f else 0f).scaleX(s).scaleY(s).setDuration(140).setInterpolator(FOCUS_EASE)
                    .withEndAction { if (!v.isFocused) label.visibility = View.INVISIBLE }
                    .start()
            }
        }
    }

    private fun buildMoreRow() {
        fun add(key: String, icon: Int, label: String, open: (View) -> Unit) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_more, moreRow, false)
            v.findViewById<ImageView>(R.id.more_icon).setImageResource(icon)
            v.contentDescription = label
            val value = v.findViewById<TextView>(R.id.more_value)
            v.setOnClickListener { open(v) }
            focusEffect(v, 1.06f)
            moreRow.addView(v)
            moreItems[key] = MoreItem(v, value) { open(v) }
        }
        // Subtitles and Audio are the main row's pills only (no second copy here).
        add("subDelay", R.drawable.ic_sub_delay, "Subtitle delay") { openSubtitleDelayPanel(it) }
        add("style", R.drawable.ic_sub_style, "Subtitle style") { openStylePanel(it) }
        add("audioDelay", R.drawable.ic_audio_delay, "Audio delay") { openAudioDelayPanel(it) }
        add("display", R.drawable.ic_display, "Display size") { openDisplayPanel(it) }
        add("dim", R.drawable.ic_dim, "Screen dimmer") { openDimPanel(it) }
        add("sleep", R.drawable.ic_sleep, "Sleep timer") { openSleepPanel(it) }
        add("settings", R.drawable.ic_settings, "Settings") { openSettingsPanel(it) }
    }

    /**
     * Once the last episode in the list is playing, asks the provider in the background which show it belongs to and
     * which episode comes after it, and adds that, so it plays at the end and Next appears. An episode named only by
     * its number gets its show's name on screen too. Nothing touches the network before the picture is up, and the
     * asking (the provider's list of shows can be megabytes) waits until the film is well ahead, see [lookUpWhenFree].
     */
    private fun findNextEpisode() {
        // The show's episodes are known already (Episodes lists them): the next one is lined up from them at once.
        entries.lastOrNull()?.let { if (lineUpFromGuide(it)) return }
        // An episode named only by its number wants its show's name on screen at once; only the next episode can wait.
        if (entries.lastOrNull()?.info?.named == false) {
            startNextEpisodeLookup()
            return
        }
        // A show found before takes two small requests, not the provider's whole list: its names go up at once.
        val last = entries.lastOrNull()
        if (last != null && findsNextEpisode && NextEpisode.rememberedShowId(this, last.uri) != null) {
            startNextEpisodeLookup()
            return
        }
        if (lookupWantedAt == 0L) lookupWantedAt = SystemClock.elapsedRealtime()
    }

    /**
     * From [postPlayTick]: starts the look-up asked for once the film has a minute loaded, or has all it needs, so the
     * download doesn't take the line from a film that has only just started. Not later than a few minutes before the
     * end card, nor after a few minutes of waiting, on a line that never gets that far ahead.
     */
    private fun lookUpWhenFree() {
        val p = player ?: return
        if (lookupWantedAt == 0L || p.playbackState != Player.STATE_READY) return
        val duration = p.duration
        val nearEnd = duration != C.TIME_UNSET && duration - p.currentPosition < maxOf(POST_PLAY_LEAD_MS, 0L) + LOOKUP_BEFORE_END_MS
        val free = p.totalBufferedDuration >= LOOKUP_AHEAD_MS || !p.isLoading || nearEnd ||
            SystemClock.elapsedRealtime() - lookupWantedAt >= LOOKUP_WAIT_MS
        if (!free) return
        lookupWantedAt = 0L
        startNextEpisodeLookup()
    }

    /**
     * Lines up the episode after [last] from the show's guide, the same list Episodes shows, without asking the
     * provider again: after an episode that played on by itself, or one picked in Episodes. False when it can't
     * (no guide for this show yet, the last episode it knows, Play next episode off, or something already after it).
     */
    private fun lineUpFromGuide(last: Entry): Boolean {
        val p = player ?: return false
        if (!prefs.playNextEpisode || !findsNextEpisode) return false
        if (entries.lastOrNull() !== last || p.mediaItemCount != entries.size || p.currentMediaItemIndex != entries.lastIndex) return false
        val g = guide ?: return false
        val here = guideEpisode(last) ?: return false
        val after = g.episodes
            .filter { it.id != here.id && (it.season > here.season || (it.season == here.season && it.number > here.number)) }
        val first = after.minWithOrNull(compareBy({ it.season }, { it.number })) ?: return false
        // The provider can list an episode more than once (two versions): playing the second one goes on to the
        // next episode's second one, when it has one too, else its first.
        val version = g.episodes.filter { it.season == here.season && it.number == here.number }.indexOfFirst { it.id == here.id }
        val next = after.filter { it.season == first.season && it.number == first.number }.getOrNull(version) ?: first
        val raw = ShowEpisodes.title(g.searchName.ifEmpty { last.info.title }, next)
        val entry = Entry(NextEpisode.episodeUri(last.uri, next.id, next.extension), raw, null, nextEpisode = true)
        attachSaved(entry, chooseOn = false)
        entries += entry
        p.addMediaItem(mediaItem(entry))
        // Found: the provider needn't be asked for this one.
        nextLookedUpFor = last.key
        lookupWantedAt = 0L
        updateTitle()
        learnRealEpisodes()
        return true
    }

    private fun startNextEpisodeLookup() {
        val p = player ?: return
        val last = entries.lastOrNull() ?: return
        // Wanted even with Play next episode off: the show's episodes are listed in Episodes, and named on screen.
        if (!findsNextEpisode || p.currentMediaItemIndex != entries.lastIndex) return
        if (nextLookedUpFor == last.key) return
        nextLookedUpFor = last.key
        val run = ++lookupRun
        lookupInFlight = true
        val finder = NextEpisode(applicationContext, headersFromIntent())
        val rawTitle = last.rawTitle
        val show = last.info.title
        thread(name = "FirePlayerNext", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            // The film shares the line meanwhile: it isn't moved to another server for arriving slower.
            val found = ServerSwitch.alongside { runCatching { finder.find(last.uri, rawTitle, show) }.getOrNull() }
            handler.post {
                // Dropped when the player was left meanwhile (it looks again on return).
                if (run != lookupRun) return@post
                lookupInFlight = false
                val playing = player ?: run { nextLookedUpFor = null; return@post }
                if (found == null) {
                    if (episodesSheet.isOpen && guide == null) {
                        episodesSheet.fail(NextEpisode.status ?: "Couldn't get this show's episodes from your provider.")
                    }
                    return@post
                }
                makeGuide(last.uri, found)
                // The look-up listed the show's episodes through the title server: its English name may be known now.
                if (last.english == null) {
                    last.englishAsked = false
                    handler.postDelayed({ if (!isFinishing) lookUpEnglishName(last) }, EPISODES_NOTED_MS)
                }
                if (!last.info.named) {
                    val before = last.info.searchQuery
                    last.showName = found.showName
                    // A subtitle search still set to the number goes by the show's name now.
                    if (findFor == last.key && findQuery == before) findQuery = last.info.searchQuery
                    updateTitle()
                }
                val next = found.next ?: return@post
                // Still the end of the list (nothing was added meanwhile), and still wanted.
                if (entries.lastOrNull()?.key != last.key || !prefs.playNextEpisode) return@post
                // Its link ends in its own file type, so the type this one came with is left out.
                val entry = Entry(next.uri, next.title, null, nextEpisode = true)
                attachSaved(entry, chooseOn = false)
                entries += entry
                playing.addMediaItem(mediaItem(entry))
                updateTitle()
                learnRealEpisodes()
            }
        }
    }

    private var chipTicks = 0

    /** Checks the end card (and a look-up waiting to start) five times a second, while the player screen is up. */
    private val postPlayTick = object : Runnable {
        override fun run() {
            lookUpWhenFree()
            updateSkip()
            updatePostPlay()
            noteWhilePlaying()
            checkLikeLast()
            source?.let { s ->
                player?.takeIf { it.duration != C.TIME_UNSET }?.let {
                    s.nearEnd(it.currentPosition, it.duration)
                    // With the next episode's sources, its Skip intro times are asked for too (once).
                    val n = s.next
                    if (n != null && !nextSkipWarmed && it.duration - it.currentPosition <= PlayRules.NEXT_LOOKUP_MS) {
                        nextSkipWarmed = true
                        warmSkipTimes(vodMeta(s.request).imdbId, n.season, n.episode, 0L)
                    }
                }
                // Stage 4: a stall that goes on is judged while it lasts (the same source reopened first, then the rules).
                s.tick(player?.totalBufferedDuration ?: 0L)
            }
            checkFreeze()
            checkPicture()
            tellDamageSkip()
            // What the film has loaded ahead running low while the skip preview loads beside it: previews stop for it.
            if (previewGuard.active) player?.let {
                val ahead = it.bufferedPosition - it.currentPosition
                if (it.isPlaying && previewGuard.bufferFell(ahead)) previewOverloaded("ran low on film")
            }
            // The pods' data rates firm up as the film loads.
            chipTicks++
            if (chipTicks % FRAME_COUNT_TICKS == 0) countFrames()
            if (controlsShown && chipTicks % CHIP_REFRESH_TICKS == 0) updateChips()
            // What's measured of the copy playing is kept as it goes, so an episode that runs into the next isn't lost.
            if (chipTicks % KEEP_QUALITY_TICKS == 0) rememberQuality()
            if (chipTicks % MEMORY_CHECK_TICKS == 0) checkMemory()
            handler.postDelayed(this, 200)
        }
    }

    /**
     * From [postPlayTick] every 10 s: Fire OS saying memory is low squeezes the film's buffer, two minutes without it
     * give a step back, and a buffer started small for want of free memory grows a step when memory has been quiet and
     * the TV has the room (see [MemoryPressure], [FilmMemory.grown]). Fire OS's own trim requests come through
     * [onTrimMemory], but may come late or not at all for the app in front.
     */
    private fun checkMemory() {
        if (player == null) return
        val memory = FilmMemory.now(this)
        val now = SystemClock.elapsedRealtime()
        if (memoryPressure.checked(memory.low, now)) {
            squeezeFilmBuffer(if (memory.low) "Fire OS says memory is low, ${memory.freeBytes shr 20} MiB free" else "no memory warning lately, ${memory.freeBytes shr 20} MiB free")
            return
        }
        val built = builtPlayer ?: return
        if (memoryPressure.mayGrow(now)) growFilmBuffer(built, memory.freeBytes, now)
        // Squeezed and coming down to its new size: what it has let go of meanwhile goes back to the TV, a good
        // piece at a time (see FilmMemory.givenBack).
        val held = built.filmBytes()
        if (FilmMemory.givenBack(memoryPressure.step, held, heldAtCollect)) {
            heldAtCollect = held
            FilmRoom.made(this, forFilm = false)
        } else if (held > heldAtCollect) {
            // Loading again: counted from the most it holds.
            heldAtCollect = held
        }
    }

    /** What the film's buffer held when its memory was last collected for a squeeze, or when it was squeezed (bytes). */
    private var heldAtCollect = 0L
    /**
     * The average rate of the source playing or being opened, in Mb/s, for the size its buffer starts with on a Fire TV
     * Stick ([FilmMemory.plan]); 0 on every other TV (never read there), and when it isn't known.
     */
    private fun copyMbpsForBuffer(): Double = if (FilmMemory.tier(this).tight) source?.rateMbps() ?: 0.0 else 0.0

    /** What this connection was measured to bring lately, in Mb/s, for a copy of [copyMbps]; 0 when not asked or not known. */
    private fun lineMbpsForBuffer(copyMbps: Double): Double =
        if (copyMbps > 0.0) app.fireplayer.vod.sources.LineRate.of(sourcePrefs, two = prefs.fasterDownloads).current() ?: 0.0 else 0.0

    /**
     * Another copy starts in the player that is there ([playInstead]): a buffer started small on a Fire TV Stick goes
     * by this copy's rate from here, not the first one's ([PlayerFactory.Built.forCopy]). [known]: the copy is the
     * source being opened, whose rate the add-ons or an earlier play may know; a copy from the film's own list isn't.
     */
    private fun bufferForCopy(known: Boolean) {
        val built = builtPlayer ?: return
        // At its TV's size (every start with enough free, every other TV): nothing to change, nothing read.
        if (built.growNeedBytes() <= 0L) return
        val copyMbps = if (known) copyMbpsForBuffer() else 0.0
        val lineMbps = lineMbpsForBuffer(copyMbps)
        val bytes = built.forCopy(copyMbps, lineMbps)
        if (bytes > 0) {
            android.util.Log.i(TAG, "Another copy, about ${Math.round(copyMbps)} Mb/s" +
                (if (lineMbps > 0.0) " on a connection bringing ${Math.round(lineMbps)}" else "") +
                ": the film's buffer is ${bytes shr 20} MiB from now, for " +
                "${FilmMemory.aheadFloorFor(copyMbps, lineMbps) / 1_000_000L} s of it ahead (of ${built.mostBytes shr 20})")
        }
    }

    /** How far [squeezeFilmBuffer] last found the buffer squeezed, to tell a step down from a step back. */
    private var squeezeTold = 0
    /** The log has said what a buffer waiting to grow waits for; said again only after it grew or a new player. */
    private var growWaitTold = false

    /**
     * Memory has been quiet: a buffer started below its TV's size takes a step up when [freeBytes] leave room for it,
     * and says so in the log; when they don't, it says once what it waits for.
     */
    private fun growFilmBuffer(built: PlayerFactory.Built, freeBytes: Long, now: Long) {
        val need = built.growNeedBytes()
        if (need <= 0L) return
        val bytes = built.grow(freeBytes)
        if (bytes > 0) {
            memoryPressure.grew(now)
            growWaitTold = false
            android.util.Log.i(TAG, "Memory quiet, ${freeBytes shr 20} MiB free (${need shr 20} needed): the film's buffer grows to " +
                "${bytes shr 20} MiB (of ${built.mostBytes shr 20})")
        } else if (!growWaitTold) {
            growWaitTold = true
            android.util.Log.i(TAG, "Memory quiet, but ${freeBytes shr 20} MiB free: the film's buffer stays at " +
                "${built.fillBytes() shr 20} MiB (of ${built.mostBytes shr 20}) until ${need shr 20} are")
        }
    }

    /** Gives the film's buffer the size [memoryPressure] calls for now; [why] is what called for it, for the log. */
    private fun squeezeFilmBuffer(why: String) {
        val built = builtPlayer ?: return
        val step = memoryPressure.step
        val down = step > squeezeTold
        squeezeTold = step
        val bytes = built.squeeze(step)
        android.util.Log.i(TAG, (if (down) "TV short of memory" else if (step > 0) "TV's memory easing" else "TV's memory back") +
            " ($why): the film's buffer now fills to ${bytes shr 20} MiB (step $step of ${FilmMemory.STEPS})")
        if (step > 0) {
            // The pictures the Episodes sheet and the details windows left in memory go too (up to 12 MB; what's on
            // screen stays, the rest comes back from disk when next shown). The pages behind only do this when Fire
            // OS asks them to trim, and a film opened from Glass Home or another app has no page behind it at all.
            app.fireplayer.ui.ImageLoader.trim()
            // What the smaller buffer lets go of as it comes down is only dropped, as those pictures are: collected
            // from the next memory check on, as it goes (checkMemory), counted from what it holds now.
            heldAtCollect = built.filmBytes()
        }
    }

    /**
     * Fire OS asking the app in front to use less memory: the film's buffer gives a quarter back when memory is running
     * low, and half when it's critical (an eighth and a quarter on a Fire TV Stick, where it goes a step at a
     * time), until two minutes go by without it (see [checkMemory], [MemoryPressure]). A paused film is let
     * go of instead when it's critical ([sleepFilm]), and a screen with no film loaded trims what it keeps when the
     * app is no longer in front ([trimWithoutFilm]).
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Spare time ends first, so the pictures' cache is back to its usual size before any trim below.
        SpareRoom.trimmed(level)
        // Not in front any more (Home pressed over a paused film, the app in the background): with no film loaded,
        // what this screen still keeps goes. Only FirePlayer's own memory: no other app is touched.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            if (player == null && !isFinishing && !isDestroyed) trimWithoutFilm()
            return
        }
        @Suppress("DEPRECATION")
        val step = when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 2
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> 1
            else -> return
        }
        // The databases' page caches (the library, the guide, TiviMate's names: a few MB in all) go first; Android
        // itself only asks them at its last level, which the app in front never gets. They fill again as read.
        android.database.sqlite.SQLiteDatabase.releaseMemory()
        // Critically short with the film paused: it has nothing to protect, and its player goes with its place kept.
        // Not one paused only just now: the viewer is likely about to play on, and the buffer gives half back instead.
        if (step == 2 && filmStill() && pausedRoom.critical(SystemClock.elapsedRealtime(), windowOpen())) {
            sleepFilm("paused, TV critically short of memory")
            return
        }
        if (memoryPressure.trimAsked(step, SystemClock.elapsedRealtime())) {
            squeezeFilmBuffer(if (step == 2) "Fire OS asked: memory is critical" else "Fire OS asked: memory is running low")
        }
    }

    /**
     * The end of an episode, Netflix-style: when a show has a next episode, a card comes up where the credits start
     * (only with times for them). Next episode counts [Prefs.autoCountdownSec] of playing and starts the next one, or,
     * with nothing next, "Exit · 10s" counts the same and leaves; set to "Until the end", both fill up until the real
     * end. Exit only comes for a film or a show's very last episode; every other episode gets Next episode (see
     * [isSeriesFinale]).
     * Watch credits / Keep watching put it away, pausing pauses a count, a jump starts it again.
     */
    private fun updatePostPlay() {
        val p = player
        val index = p?.currentMediaItemIndex ?: -1
        val next = entries.getOrNull(index + 1)
        val duration = p?.duration ?: C.TIME_UNSET
        val known = duration != C.TIME_UNSET
        val position = p?.currentPosition ?: 0L
        // Where the credits start, when this file's chapters or TheIntroDB say so; something after them (a scene, a
        // preview) means no card at all: the next episode starts when this one really ends.
        val parts = segments?.takeIf { segmentsFor?.startsWith(entries.getOrNull(index)?.key + "|") == true }
        fun inCredits(at: Long?) = at?.takeIf { known && it >= duration / 2 && it < duration - 5_000 }
        val credits = inCredits(parts?.endCardAt)
        val playsToEnd = parts?.afterCredits != null
        // Next episode when there's one to play; else Exit, but only where the credits surely run to the end (a scene
        // after them, or not knowing, means no Exit).
        // From Films & Shows the next episode isn't a video lined up after this one: it starts from its own sources.
        val vod = source
        val vodNext = vod?.next
        val nextOk = (next?.nextEpisode == true || vodNext != null) && prefs.playNextEpisode
        // An episode whose next one is still being looked for (or not looked for yet) may have one: no Exit meanwhile.
        val current = entries.getOrNull(index)
        val nextUnknown = if (vod != null) vod.isEpisode && !vod.nextKnown else current != null && prefs.playNextEpisode && findsNextEpisode &&
            (current.info.episode != null || NextEpisode.isEpisodeLink(current.uri)) &&
            (lookupInFlight || nextLookedUpFor != current.key)
        // Exit is for a film, or a show's very last episode (its final season's finale, by TMDB); any other episode
        // never gets it, even when nothing comes after it on the provider yet.
        // Without credits info the card comes the countdown's seconds before the end (20 s for "Until the end").
        val leadMs = if (prefs.autoCountdownSec > 0) prefs.autoCountdownSec * 1000L else POST_PLAY_LEAD_MS
        val fallbackAt = if (known) (duration - leadMs).coerceAtLeast(duration / 2) else null
        val exitAt = if (!nextOk && next == null && vodNext == null && !nextUnknown && current != null &&
            (!isEpisode(current) || isSeriesFinale(current) == true))
            (if (prefs.skipIntro) inCredits(parts?.exitAt) else null) ?: fallbackAt.takeIf { parts?.exitAt == null } else null
        val exit = !nextOk && exitAt != null
        // Counts the chosen seconds, then goes on by itself; "Until the end" fills up to the episode's real end.
        val auto = (nextOk || exit) && prefs.autoCountdownSec > 0
        val showAt = if (exit) exitAt!! else credits ?: fallbackAt ?: Long.MAX_VALUE
        // Going back out of the credits brings the card back when they come again.
        if (known && showAt != Long.MAX_VALUE && postPlayDismissedFor == index && position < showAt - 5_000) postPlayDismissedFor = -1
        val due = p != null && (nextOk || exit) && !sleepAtEnd && known &&
            duration > 3 * POST_PLAY_LEAD_MS && !p.isCurrentMediaItemLive && position >= showAt &&
            (exit || !playsToEnd) && postPlayDismissedFor != index && !seeking && !controlsShown && !panel.isOpen &&
            !episodesSheet.isOpen && errorBox.visibility != View.VISIBLE && !resumeDialogShowing
        if (!due || p == null || (!exit && next == null && vodNext == null)) {
            if (postPlay.visibility == View.VISIBLE) hidePostPlay()
            return
        }
        // Up for the other kind (a next episode turned up, say): it comes back as the right one.
        if (postPlay.visibility == View.VISIBLE && (postPlayExit != exit || postPlayAuto != auto)) hidePostPlay()
        if (postPlay.visibility != View.VISIBLE) {
            postPlayExit = exit
            postPlayAuto = auto
            if (exit) {
                postPlayNext.visibility = View.GONE
                postPlayCredits.text = "Keep watching"
                postPlayGo.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
            } else {
                postPlayNext.visibility = View.VISIBLE
                postPlayNext.text = "Next · " + if (next == null && vodNext != null) {
                    // The next episode's numbers and name as the show's guide (or the page) has them.
                    val e = guide?.episode(PlayerMeta.episodeId(vodNext))
                    val name = e?.name ?: vodNext.name?.takeIf { !it.startsWith("Episode ") && it != "TBA" }.orEmpty()
                    (e?.label ?: "S${vodNext.season} E${vodNext.episode}") + if (name.isNotEmpty()) " · $name" else ""
                } else {
                    guideEpisode(next!!)?.let { e -> e.label + if (e.name.isNotEmpty()) " · ${e.name}" else "" }
                        ?: next.info.subtitle ?: next.info.title
                }
                postPlayCredits.text = "Watch credits"
                postPlayGo.setCompoundDrawablesRelativeWithIntrinsicBounds(postPlayIcon, null, null, null)
                postPlayGo.text = "Next episode"
            }
            // The count starts with the card. A sure one counts the chosen seconds of playing; Next episode fills up to the real end and
            // never starts it early: the next one plays when this one ends, or when Next episode is pressed.
            postPlayFrom = position
            postPlayCountMs = if (auto) prefs.autoCountdownSec * 1000L else (duration - position).coerceAtLeast(1L)
            countShown = 0f
            countShownAt = 0L
            // Both count: Next episode and Exit fill up, by themselves to the chosen seconds, else to the real end.
            postPlayGo.counting = true
            postPlay.alpha = 0f
            postPlay.visibility = View.VISIBLE
            postPlay.animate().alpha(1f).setDuration(250).start()
            postPlayGo.requestFocus()
            preloadNext(!exit)
        }
        // The fill follows every frame by itself; this only wakes it after a pause.
        postPlayGo.invalidate()
        if (exit) {
            val left = ((postPlayFrom + postPlayCountMs - position + 999) / 1000).coerceAtLeast(0)
            val label = if (postPlayAuto) "Exit · ${left}s" else "Exit"
            if (postPlayGo.text.toString() != label) postPlayGo.text = label
            // Paused, the position stands still and so does the count.
            if (postPlayAuto && position >= postPlayFrom + postPlayCountMs && p.playWhenReady) exitAfterCredits()
        } else if (postPlayAuto && position >= postPlayFrom + postPlayCountMs && p.playWhenReady) {
            playNextEpisode()
        }
    }

    /** Whether [entry] is an episode of a show, by its name, its link or the show's guide. */
    private fun isEpisode(entry: Entry): Boolean =
        entry.info.episode != null || NextEpisode.isEpisodeLink(entry.uri) || guideEpisode(entry) != null

    // Whether the episode playing is its show's last ever, as TMDB says; null until known (or when it can't be).
    private var finaleFor: String? = null
    private var finaleKnown: Boolean? = null

    /**
     * Whether [entry] is its show's very last episode: the show has ended and this is its final season's finale. Asked of
     * TMDB once per episode, for one matched to it; null meanwhile, or when it isn't matched.
     */
    private fun isSeriesFinale(entry: Entry): Boolean? {
        // From Films & Shows: by the show's stored details (ended, and nothing listed after this episode).
        source?.takeIf { entry.storeKey != null }?.let { vod ->
            val d = vodDetails ?: return null
            return vod.request.target.episode?.let { PlayerMeta.isFinale(d, it) }
        }
        val g = guide ?: return null
        val ep = guideEpisode(entry)?.takeIf { g.tmdbId > 0 && it.match != ShowGuide.Match.NONE } ?: return null
        if (!tmdb.isConfigured) return null
        // A half-hour joined from two of TMDB's episodes ends where its last one does.
        val (endSeason, endNumber) = ep.tmdbEnd
        val key = "${entry.key}|${g.tmdbId}/$endSeason/$endNumber"
        if (key == finaleFor) return finaleKnown
        finaleFor = key
        finaleKnown = null
        val showId = g.tmdbId
        io.execute {
            val answer = runCatching { tmdb.isSeriesFinale(showId, endSeason, endNumber) }
                .onFailure { android.util.Log.w("FirePlayerEnd", "Couldn't ask TMDB about the show's end (${SafeLog.kinds(it)})") }.getOrNull()
            handler.post { if (finaleFor == key) finaleKnown = answer }
        }
        return null
    }

    /**
     * Exit, after a film's credits: watched to the end, back to where it was opened from. With a known real scene after
     * the credits still ahead (another source's than the credits', so the card came all the same), it leaves as Back
     * does: where it is, by the watched rule's first point not watched, so it stays in Continue Watching for the scene.
     */
    private fun exitAfterCredits() {
        val p = player ?: return
        hidePostPlay()
        val e = currentEnds()
        if (WatchedRule.sceneAhead(p.currentPosition, p.duration, e?.creditsAt, e?.sceneAt)) {
            finishWithResult()
            return
        }
        completed = true
        // From Films & Shows: the library marks it watched (the credits ran), once: leaving records nothing after it.
        source?.let { s -> p.duration.takeIf { it > 0 }?.let { d -> s.recordEnd(d, d, e?.creditsAt, e?.sceneAt) } }
        entries.getOrNull(p.currentMediaItemIndex)?.let {
            prefs.savePosition(it.key, 0L)
            noteWatched(it, p.currentPosition, p.duration, finished = true, live = p.isCurrentMediaItemLive)
        }
        endNoted = true
        finishWithResult()
    }

    /** A jump while the end card is up starts its count again from there. */
    private fun restartPostPlayCount(position: Long) {
        if (postPlay.visibility != View.VISIBLE) return
        val duration = player?.duration ?: return
        postPlayFrom = position
        postPlayCountMs = if (postPlayAuto) prefs.autoCountdownSec * 1000L else (duration - position).coerceAtLeast(1L)
        countShown = 0f
        countShownAt = 0L
    }

    // The count as last drawn, and when: the fill glides on its own clock between the player's position updates.
    private var countShown = 0f
    private var countShownAt = 0L

    /**
     * How far the end card's count has got. While playing, it moves at the film's own pace from where it was last
     * drawn and is pulled gently towards where the player says it is, never backwards: the player's position comes in
     * small uneven steps, which made the fill shudder. Paused, it shows the player's position exactly.
     */
    private fun postPlayProgress(): Float {
        val p = player ?: return 0f
        val actual = ((p.currentPosition - postPlayFrom).toFloat() / postPlayCountMs).coerceIn(0f, 1f)
        val now = SystemClock.uptimeMillis()
        if (!p.isPlaying || countShownAt == 0L || now - countShownAt > 500) {
            countShown = actual
        } else {
            val glided = countShown + (now - countShownAt) * p.playbackParameters.speed / postPlayCountMs
            countShown = maxOf(countShown, glided + (actual - glided) * 0.15f).coerceIn(0f, 1f)
        }
        countShownAt = now
        return countShown
    }

    /**
     * Skip intro, Skip recap or Skip credits (when something follows them), Netflix-style: a small button while that
     * part plays and the controls are down, for [SKIP_SHOWN_MS], then it slips away; OK jumps past it. For as long as
     * the part plays, the controls carry an unselected pod above the time bar, on the right, that does the same.
     * Outside the part, neither shows. Where the parts are comes from [lookUpSegments].
     */
    private fun updateSkip() {
        val p = player
        val entry = currentEntry()
        val duration = p?.duration ?: C.TIME_UNSET
        if (p != null && entry != null && duration != C.TIME_UNSET && duration > 0 && !p.isCurrentMediaItemLive) {
            lookUpSegments(entry, duration)
        }
        if (segmentsWait && skipButton.visibility != View.VISIBLE && skipPod.visibility != View.VISIBLE) takeSegments(segmentsWaiting)
        // Back before a part whose button was put away (watching it again): the button comes back with it.
        if (p != null && skipDismissed >= 0 && p.currentPosition < earliest(skipDismissed, skipDismissedFrom)) {
            skipDismissed = -1L
            skipDismissedFrom = -1L
        }
        if (p != null && skipFadedFor >= 0 && p.currentPosition < earliest(skipFadedFor, skipFadedFrom)) {
            skipFadedFor = -1L
            skipShownFor = -1L
            skipFadedFrom = -1L
        }
        val skip = if (p == null) null else segments?.skip(p.currentPosition)
        val free = skip != null && prefs.skipIntro && !seeking && !panel.isOpen && !episodesSheet.isOpen &&
            postPlay.visibility != View.VISIBLE && errorBox.visibility != View.VISIBLE && !resumeDialogShowing
        // The pod over the time bar: whenever the controls are up inside the part.
        val podShown = free && controlsShown && skip != null && p?.duration?.let { it != C.TIME_UNSET } == true
        if (podShown) {
            if (skipPod.text.toString() != skip!!.label) skipPod.text = skip.label
            if (skipPod.visibility != View.VISIBLE) {
                placeSkipPod()
                skipPod.alpha = 0f
                skipPod.visibility = View.VISIBLE
                skipPod.animate().alpha(1f).setDuration(200).start()
            }
        } else if (skipPod.visibility == View.VISIBLE) {
            if (skipPod.isFocused) seekBar.requestFocus()
            skipPod.visibility = View.GONE
        }
        if (skip != null) { skipStart = skip.start; skipTarget = skip.target }
        val now = SystemClock.uptimeMillis()
        if (skip != null && skipShownFor == skip.start && skipFadedFor != skip.start && now - skipShownAt >= SKIP_SHOWN_MS) {
            skipFadedFor = skip.start
            skipFadedFrom = -1L
            if (skipButton.visibility == View.VISIBLE) {
                // Untouched: it fades and slips down out of the way.
                skipButton.animate().alpha(0f).translationY(24 * resources.displayMetrics.density).setDuration(400)
                    .withEndAction { skipButton.visibility = View.GONE; skipButton.translationY = 0f }.start()
                focusSink.requestFocus()
            }
            return
        }
        val show = free && !controlsShown && skip!!.start != skipDismissed && skip.start != skipFadedFor
        if (!show || skip == null) {
            if (skipButton.visibility == View.VISIBLE && skipFadedFor != skip?.start) skipButton.visibility = View.GONE
            return
        }
        if (skipButton.text.toString() != skip.label) skipButton.text = skip.label
        if (skipButton.visibility != View.VISIBLE) {
            if (skipShownFor != skip.start) { skipShownFor = skip.start; skipShownAt = now }
            skipButton.animate().cancel()
            skipButton.translationY = 0f
            skipButton.alpha = 0f
            skipButton.visibility = View.VISIBLE
            skipButton.animate().alpha(1f).setDuration(250).start()
            skipButton.requestFocus()
        }
    }

    /** Lines the pod up with the chips' row, just above the time bar, at its right end. */
    private fun placeSkipPod() {
        val info = findViewById<View>(R.id.info_layer)
        val parent = skipPod.parent as View
        val a = IntArray(2).also { info.getLocationInWindow(it) }
        val b = IntArray(2).also { parent.getLocationInWindow(it) }
        val lp = skipPod.layoutParams as FrameLayout.LayoutParams
        val bottom = (parent.height - (a[1] - b[1] + info.height)).coerceAtLeast(0)
        if (lp.bottomMargin != bottom) { lp.bottomMargin = bottom; skipPod.layoutParams = lp }
    }

    private fun skipPart() {
        val p = player ?: return
        skipButton.visibility = View.GONE
        if (skipPod.isFocused) seekBar.requestFocus()
        skipPod.visibility = View.GONE
        if (skipTarget > p.currentPosition) p.seekTo(skipTarget)
    }

    /**
     * Finds where this episode's (or film's) recap, intro and credits are: the file's own chapters first (exact for
     * this file), then SkipDB, then IntroDB for what neither says (see [SkipTimes]), by the IMDb id TMDB gives for an
     * episode surely matched to it, or a film. Asked again when the episode, its match or the file's length changes;
     * an answer for anything no longer playing is dropped.
     */
    private fun lookUpSegments(entry: Entry, duration: Long, again: Boolean = false) {
        val g = guide
        // From the add-ons: the IMDb id and the season and episode handed over say which film or episode this is
        // (no name, no TMDB key and no guide needed to ask SkipDB / IntroDB), whatever else is known by now. Put right
        // by hand in Fix match: TMDB's title as fixed.
        val vod = source?.request?.takeIf { entry.storeKey != null }?.let { vodMeta(it) }
        val vodFixed = vod != null && vodFix != null
        // Not for a half-hour joined from two of TMDB's episodes: the times known are each one's alone.
        val ep = if (vod != null) null
        else guideEpisode(entry)?.takeIf { g != null && g.tmdbId > 0 && it.match == ShowGuide.Match.SURE && !it.joined }
        val film = vod == null && ep == null && entry.info.episode == null && !NextEpisode.isEpisodeLink(entry.uri)
        val want = entry.key + "|" + (vod?.let { PlayerMeta.skipKey(it) } ?: ep?.let { "${g!!.tmdbId}/${it.season}/${it.number}" }
            ?: if (film) "film" else "-") + "|" + duration / 1000
        if (want == segmentsFor && !again) return
        val fresh = want != segmentsFor
        if (fresh) {
            segmentsFor = want
            segments = null
            segmentsWaiting = null
            segmentsWait = false
            skipDismissed = -1L
            skipDismissedFrom = -1L
            skipFadedFrom = -1L
        }
        if (!prefs.skipIntro) return
        // Auto sync's confirmed offsets for these subtitles on this very file, if any (see [SyncMapping]).
        val sync = if (::autoSync.isInitialized) autoSync.mapping?.takeIf { it.filmKey == entry.key } else null
        val uri = entry.uri
        val key = entry.key
        val known = chapterSegments.containsKey(key)
        val knownChapters = chapterSegments[key]
        // A second, short connection to read the start of the file: only where previews are allowed one too.
        val readChapters = !known && prefs.seekPreviews && uri.scheme?.startsWith("http") == true &&
            uri.lastPathSegment?.endsWith(".mkv", ignoreCase = true) == true
        val online = vod != null || tmdb.isConfigured && (ep != null || film)
        if (!online && !readChapters && knownChapters == null) return
        // The first look-up is still reading the chapters: asked again once it has.
        if (again && !fresh && readChapters) { handler.postDelayed(lookUpSegmentsAgain, SEGMENTS_AGAIN_MS); return }
        val asked = ++segmentsAsked
        val headers = headersFromIntent()
        val app = applicationContext
        val showId = g?.tmdbId ?: 0
        val fixed = if (film) matchFor(entry)?.tmdbId else null
        // From the add-ons: the length to weigh IntroDB's times against is the episode's own where the show's details
        // give it (the show's usual length otherwise), or the film's.
        // (A fixed film's comes from TMDB below: the details handed over may be another film's.)
        val vodMinutes = if (vod == null || vodFixed) 0 else PlayerMeta.runtimeMinutes(vod, vodDetails)
        val tmdbReady = tmdb.isConfigured
        if (segmentWorker.isShutdown) return
        segmentWorker.execute {
            if (segmentsFor != want || segmentsAsked != asked) return@execute
            fun askDatabases(): Segments? = runCatching {
                if (vod != null) {
                    // A title the catalogue only has TMDB's id for, or one put right by hand: its IMDb id is TMDB's to
                    // give (and a fixed film's length).
                    val ids = if (SkipTimes.isImdbId(vod.imdbId)) null
                    else vod.tmdbId?.takeIf { tmdbReady }?.let { tmdb.ids(it, vod.season != null) }
                    val imdb = if (SkipTimes.isImdbId(vod.imdbId)) vod.imdbId else ids?.imdb
                    imdb?.let { SkipTimes.find(app, it, vod.season, vod.episode, duration, if (vodFixed) ids?.runtime ?: 0 else vodMinutes, sync) }
                } else if (ep != null) {
                    tmdb.ids(showId, true)?.let { SkipTimes.find(app, it.imdb, ep.season, ep.number, duration, ep.tmdbMin, sync) }
                } else {
                    // A film by its name: only one TMDB confirms, never its nearest guess (another film's times).
                    val id = fixed ?: sureFilmTmdb(entry)
                    if (id > 0) tmdb.ids(id, false)?.let { SkipTimes.find(app, it.imdb, null, null, duration, it.runtime, sync) } else null
                }
            }.onFailure { android.util.Log.w("FirePlayerSegments", "Look-up failed (${SafeLog.kinds(it)})") }.getOrNull()
            // From the add-ons the databases come first: their answers are mostly on disk by now (asked while the
            // sources were found, SkipTimes.warm), so Skip intro is ready before the file's own chapters have been read
            // over a second connection, which then take their place where they say more.
            val first = vod != null && online && readChapters && !again
            val early = if (first) askDatabases() else null
            if (early != null) handler.post {
                if (isFinishing || segmentsFor != want || segmentsAsked != asked || segments != null) return@post
                takeSegments(early)
                android.util.Log.i("FirePlayerSegments", "From ${early.from}, before the file's chapters: recap ${early.recap}, " +
                    "intro ${early.intro}, credits ${early.creditsAt}")
            }
            val chapters = if (readChapters) MkvChapters.segments(uri, headers, duration) else knownChapters
            // Only what the chapters don't say is asked for.
            val db = if (!online || (chapters?.intro != null && chapters.creditsAt != null)) null
            else if (first) early else askDatabases()
            val found = chapters?.or(db) ?: db
            handler.post {
                if (readChapters) chapterSegments[key] = chapters
                if (isFinishing || segmentsFor != want || segmentsAsked != asked) return@post
                // Asked again (auto sync's offsets changed), or the chapters came after the databases' answer: a button
                // or pod on screen stays where it is till it goes.
                if ((again || early != null) && (skipButton.visibility == View.VISIBLE || skipPod.visibility == View.VISIBLE)) {
                    segmentsWaiting = found
                    segmentsWait = true
                } else {
                    takeSegments(found)
                }
                if (found != null) android.util.Log.i("FirePlayerSegments", "From ${found.from}: recap ${found.recap}, " +
                    "intro ${found.intro}, credits ${found.creditsAt}, after ${found.afterCredits}, to end ${found.creditsToEnd}, " +
                    "scene ${found.sceneAt}")
            }
        }
    }

    /**
     * Puts a newer answer for the same episode in place. When the part playing only moved (auto sync's offsets were
     * fine-tuned or a break found before it), its button's state moves with it: one that slipped away or was put away
     * stays away, one showing isn't shown afresh.
     */
    private fun takeSegments(found: Segments?) {
        val o = segments
        if (o != null && found != null) {
            fun credits(s: Segments) = s.creditsAt?.let { c -> s.afterCredits?.let { c..it } }
            // The same part (recap, intro, credits) at a new place it still overlaps.
            val moves = listOf(o.recap to found.recap, o.intro to found.intro, credits(o) to credits(found)).mapNotNull { (a, b) ->
                if (a != null && b != null && a.first != b.first && a.first < b.last && b.first < a.last) a to b else null
            }
            fun moved(v: Long) = if (v < 0) v else moves.firstOrNull { it.first.first == v }?.second?.first ?: v
            val dismissed = moved(skipDismissed)
            if (dismissed > skipDismissed && skipDismissed >= 0) skipDismissedFrom = earliest(skipDismissed, skipDismissedFrom)
            val faded = moved(skipFadedFor)
            if (faded > skipFadedFor && skipFadedFor >= 0) skipFadedFrom = earliest(skipFadedFor, skipFadedFrom)
            skipDismissed = dismissed
            skipFadedFor = faded
            skipShownFor = moved(skipShownFor)
            moves.firstOrNull { it.first.first == skipStart }?.let { skipStart = it.second.first; skipTarget = it.second.last }
        }
        segments = found
        segmentsWaiting = null
        segmentsWait = false
    }

    /** [at], or [from] when that's set and earlier. */
    private fun earliest(at: Long, from: Long) = if (from >= 0) minOf(at, from) else at

    /**
     * Auto sync's confirmed offsets changed (more of the film matched, a break found, or none stand any more): the
     * parts are looked up again for this file, at most every [SEGMENTS_AGAIN_MS], at once when the offsets are gone.
     */
    private fun syncMappingChanged() {
        handler.removeCallbacks(lookUpSegmentsAgain)
        val wait = SEGMENTS_AGAIN_MS - (SystemClock.uptimeMillis() - segmentsAgainAt)
        if (autoSync.mapping == null || wait <= 0) lookUpSegmentsAgain() else handler.postDelayed(lookUpSegmentsAgain, wait)
    }

    private fun lookUpSegmentsAgain() {
        val p = player ?: return
        val entry = currentEntry() ?: return
        val duration = p.duration
        if (isFinishing || duration == C.TIME_UNSET || duration <= 0 || p.isCurrentMediaItemLive) return
        segmentsAgainAt = SystemClock.uptimeMillis()
        lookUpSegments(entry, duration, again = true)
    }

    /** [keepPreload]: going on to the next episode, whose loaded start would be thrown away. */
    private fun hidePostPlay(keepPreload: Boolean = false) {
        postPlay.animate().cancel()
        postPlay.visibility = View.GONE
        if (!keepPreload) preloadNext(false)
    }

    /**
     * While the Next episode card is up, the next episode's start is loaded alongside this one's credits, so it starts
     * at once when the count ends. A second connection to the provider: only where Preview while skipping allows one.
     */
    private fun preloadNext(on: Boolean) {
        val p = player ?: return
        val want = if (on && prefs.seekPreviews) ExoPlayer.PreloadConfiguration(NEXT_PRELOAD_US) else ExoPlayer.PreloadConfiguration.DEFAULT
        if (p.preloadConfiguration.targetPreloadDurationUs != want.targetPreloadDurationUs) p.preloadConfiguration = want
    }

    private fun dismissPostPlay() {
        postPlayDismissedFor = player?.currentMediaItemIndex ?: -1
        hidePostPlay()
    }

    private fun playNextEpisode() {
        val p = player ?: return
        val s = source
        if (s != null) {
            // From Films & Shows: this one counts as watched (the credits began; moving on is leaving any scene after
            // them too), recorded once: the save as the next one starts records nothing after it. The next starts from
            // its own sources, the same kind as this one's.
            hidePostPlay()
            val e = currentEnds()
            p.duration.takeIf { it > 0 }?.let { d ->
                s.recordEnd(maxOf(p.currentPosition, e?.creditsAt ?: 0L, e?.sceneAt ?: 0L).coerceAtMost(d), d, e?.creditsAt, e?.sceneAt)
            }
            s.ended(playNext = true)
            return
        }
        hidePostPlay(keepPreload = true)
        // This one was watched to the credits: next time it starts from the top.
        entries.getOrNull(p.currentMediaItemIndex)?.let {
            prefs.savePosition(it.key, 0L)
            noteWatched(it, p.currentPosition, p.duration, finished = true, live = p.isCurrentMediaItemLive)
        }
        lineUpNext()
        p.seekToNextMediaItem()
        p.play()
    }

    /** Play next episode was switched in Settings: put away the episodes found, or look for one now. */
    private fun nextEpisodeSwitched() {
        val p = player ?: return
        if (prefs.playNextEpisode) {
            // Looked up only for the show's name while it was off; this time the next episode is kept.
            nextLookedUpFor = null
            findNextEpisode()
            return
        }
        for (i in entries.lastIndex downTo p.currentMediaItemIndex + 1) {
            if (!entries[i].nextEpisode) break
            entries.removeAt(i)
            p.removeMediaItem(i)
        }
        nextLookedUpFor = null
        hidePostPlay()
        updateTitle()
    }

    private fun updateTitle() {
        val entry = entries.getOrNull(player?.currentMediaItemIndex ?: startIndex) ?: return
        val ep = guideEpisode(entry)
        val info = entry.info
        // From Films & Shows: the title and episode handed over, exactly; nothing is read out of a name.
        val vod = source?.takeIf { entry.storeKey != null }
        val vodEp = vod?.request?.target?.episode
        val line: CharSequence? = when {
            ep != null -> episodeLine(ep.label, ep.name)
            vodEp != null -> episodeLine("S${vodEp.season} E${vodEp.episode}", vodEp.name?.takeIf { !it.startsWith("Episode ") && it != "TBA" }.orEmpty())
            info.subtitle != null -> {
                // The provider's own name for the episode, until TMDB's English one is known (it may be in another
                // language): straight away without a TMDB key, or for links whose show can't be looked up.
                val own = if (tmdb.isConfigured && findsNextEpisode) "" else ShowGuide.episodeName(
                    entry.rawTitle.orEmpty(), setOf(ShowGuide.simple(info.searchQuery)),
                )
                episodeLine(info.subtitle, own)
            }
            else -> null
        }
        titleView.text = vod?.let { PlayerMeta.shownName(vodMeta(it.request).target.title) } ?: ep?.let { guide?.show } ?: filmFix(entry) ?: info.title
        subtitleView.text = line
        subtitleView.visibility = if (line != null) View.VISIBLE else View.GONE
        // Episodes: for a show's episode handed over on its own, whose provider can be asked for the rest; or an
        // episode from Films & Shows, whose show's episodes the title page stored.
        val episodes = if (vod != null) vod.isEpisode else findsNextEpisode && NextEpisode.canFind(entry.uri)
        if (!episodes && btnEpisodes.hasFocus()) btnPlay.requestFocus()
        episodesGroup.visibility = if (episodes) View.VISIBLE else View.GONE
        val hasNext = if (vod != null) vod.next != null else player?.hasNextMediaItem() == true
        // Hiding the focused Next button would send focus to the time bar; keep it on the buttons.
        if (!hasNext && btnNext.hasFocus()) btnPlay.requestFocus()
        nextGroup.visibility = if (hasNext) View.VISIBLE else View.GONE
        lookUpEnglishName(entry)
    }

    /**
     * TiviMate hands over the provider's name, which for an episode is often in another language. A film or episode
     * that comes through FirePlayer's title server (see [TitleProxy]) goes on screen under the English name it found:
     * "The Matrix (1999)", or the show's with "S1 E4" under it. An episode is known once its show's episodes were
     * listed, by TiviMate or by the next-episode look-up.
     */
    private fun lookUpEnglishName(entry: Entry) {
        // From Films & Shows the title came with its ids: its name is never looked up.
        if (entry.storeKey != null) return
        if (entry.englishAsked || entry.english != null) return
        val server = TitleProxy.serverIn(entry.uri)
        // A film on a playlist that doesn't go through the title server: TMDB is asked about its name here, as the
        // title server would, and only a name it confirms is taken.
        val direct = if (server == null && isDirectFilm(entry)) entry.info else null
        if (server == null && direct == null) return
        entry.englishAsked = true
        // TMDB may be asked (a title new to its list, a direct film): on a thread of its own, not to hold up [io].
        thread(name = "FirePlayerTitle", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            val found = runCatching {
                if (server != null) englishName(server, entry.uri) else direct?.let { verifiedFilm(it) }
            }.getOrNull() ?: return@thread
            handler.post {
                if (isFinishing) return@post
                val before = entry.info.searchQuery
                entry.english = found
                // A subtitle search still set to the old name goes by the English one now.
                if (findFor == entry.key && findQuery == before) findQuery = entry.info.searchQuery
                if (entries.getOrNull(player?.currentMediaItemIndex ?: startIndex) === entry) updateTitle()
            }
        }
    }

    /** Blocks; on [io]. ".../server/movie/USER/PASSWORD/123.mkv" or ".../series/...". */
    private fun englishName(server: String, uri: Uri): TitleInfo? {
        val parts = uri.pathSegments.drop(1)
        if (parts.size != 4) return null
        val id = parts[3].substringBeforeLast('.').toIntOrNull() ?: return null
        val book = book()
        return when (parts[0].lowercase()) {
            "movie" -> (book.title(server, TitleBook.Kind.MOVIE, id) ?: matchNow(book, server, TitleBook.Kind.MOVIE, id))
                ?.let { TitleInfo.parse(it, null) }
            "series" -> {
                val episode = book.episode(server, id) ?: return null
                val show = book.title(server, TitleBook.Kind.SHOW, episode.series)
                    ?: matchNow(book, server, TitleBook.Kind.SHOW, episode.series) ?: return null
                TitleInfo.parse(show, null).withEpisode(episode.season, episode.number)
            }
            else -> null
        }
    }

    /**
     * A title the title server has listed but not asked TMDB about yet (a big playlist takes it a while): asked about
     * now, by the same rules, and its answer kept in the title book, so what plays is matched without waiting its turn.
     * The English name TMDB confirms, or null. Blocks on TMDB.
     */
    private fun matchNow(book: TitleBook, server: String, kind: TitleBook.Kind, id: Int): String? {
        if (!tmdb.isConfigured) return null
        val waiting = book.unanswered(server, kind, id) ?: return null
        val matcher = TitleMatcher(Tmdb({ prefs.tmdbApiKey }, book.tmdbMemory))
        // TMDB not reached: left waiting, for the title server to ask.
        val named = runCatching { matcher.englishName(waiting.raw, waiting.tmdb, waiting.year, kind == TitleBook.Kind.SHOW, waiting.category) }
            .getOrElse { return null }
        book.answered(waiting, named?.title, System.currentTimeMillis() / 1000, named?.tmdb ?: 0)
        return named?.title
    }

    /** A provider's film ("…/movie/…") handed over by its own link, not matched by hand, with a TMDB key to ask with. */
    private fun isDirectFilm(entry: Entry): Boolean = tmdb.isConfigured && entry.info.episode == null &&
        entry.uri.pathSegments.any { it.equals("movie", true) } && NextEpisode.portal(entry.uri) != null && filmFix(entry) == null

    /** The film TMDB confirms for this name (see [Tmdb.verify]), under TMDB's name and year; null when it isn't sure. Blocks. */
    private fun verifiedFilm(info: TitleInfo): TitleInfo? {
        val year = YEAR_IN_NAME.find(info.title)?.groupValues?.get(1)?.toIntOrNull()
        // Confirmed before (this run of the app), or not found lately: the answer is known without asking again.
        val match = tmdb.cached(info.searchQuery, year, false)
            ?: if (tmdb.recentlyMissed(info.searchQuery, year, false)) null else tmdb.verify(info.searchQuery, year, false)
        return match?.let { TitleInfo.parse(it.label, null) }
    }

    /**
     * The TMDB id the title server confirmed for the show of an episode that comes through it, asking TMDB now if it
     * hasn't yet; 0 when it has none. Blocks.
     */
    private fun bookShowTmdb(uri: Uri, seriesId: String): Int {
        val server = TitleProxy.serverIn(uri) ?: return 0
        val id = seriesId.toIntOrNull() ?: return 0
        return runCatching {
            val book = book()
            book.about(server, TitleBook.Kind.SHOW, id)?.tmdb?.takeIf { it > 0 }
                ?: matchNow(book, server, TitleBook.Kind.SHOW, id)?.let { book.about(server, TitleBook.Kind.SHOW, id)?.tmdb }
        }.getOrNull() ?: 0
    }

    /** Blocks; on [io]. */
    private fun book(): TitleBook = titleBook ?: TitleBook(applicationContext).also { titleBook = it }

    /**
     * Which episode each one in the list really is, by the provider's numbers the title server noted when TiviMate
     * listed the show (TiviMate numbers them by their place in its list, copies and all), then lines up the next one
     * that isn't a copy. Episodes that don't come through the title server, or that it hasn't noted, stay unknown.
     */
    private fun learnRealEpisodes() {
        val asking = entries.filter { it.real == null && it.realTries < REAL_TRIES }.mapNotNull { entry ->
            entry.realTries++
            val server = TitleProxy.serverIn(entry.uri)
            val parts = entry.uri.pathSegments.drop(1)
            val id = parts.getOrNull(3)?.substringBeforeLast('.')?.toIntOrNull()
            if (server == null || parts.size != 4 || !parts[0].equals("series", true) || id == null) {
                entry.realTries = REAL_TRIES
                null
            } else Triple(entry, server, id)
        }
        if (asking.isEmpty()) return
        io.execute {
            val found = asking.mapNotNull { (entry, server, id) ->
                val episode = runCatching { book().episode(server, id) }.getOrNull() ?: return@mapNotNull null
                NextPick.Real.of(episode.series, episode.season, episode.number, entry.rawTitle)?.let { entry to it }
            }
            handler.post {
                if (isFinishing) return@post
                // The title server may still be noting the show's episodes TiviMate just listed: asked again in a while.
                if (found.size < asking.size && asking.any { it.first.realTries < REAL_TRIES }) {
                    handler.postDelayed({ if (!isFinishing) learnRealEpisodes() }, REAL_AGAIN_MS)
                }
                if (found.isEmpty()) return@post
                found.forEach { (entry, real) -> entry.real = real }
                lineUpNext()
                updateTitle()
            }
        }
    }

    /**
     * Puts the episode to play after this one right after it in the list (see [NextPick]), so Next, the end card,
     * moving on by itself and Continue Watching all go to the real next episode, not a copy of one already seen; when
     * only such copies are left, the list ends here. A list whose real numbers aren't known stays just as it came.
     */
    private fun lineUpNext() {
        val p = player
        if (p != null && p.mediaItemCount != entries.size) return
        val index = p?.currentMediaItemIndex ?: startIndex
        val now = entries.getOrNull(index) ?: return
        now.real?.let { watchedReal += it }
        val pick = NextPick.after(index, entries.map { it.real }, watchedReal)
        val changed = when {
            pick == index + 1 -> false
            pick == null -> {
                if (index + 1 < entries.size) {
                    p?.removeMediaItems(index + 1, entries.size)
                    entries.subList(index + 1, entries.size).clear()
                    true
                } else false
            }
            else -> {
                p?.moveMediaItem(pick, index + 1)
                entries.add(index + 1, entries.removeAt(pick))
                true
            }
        }
        // The end card names it by its English name and real number, once known.
        entries.getOrNull(index + 1)?.let { lookUpEnglishName(it) }
        if (!changed) return
        // An end card already up for the one that was next comes back for the new one.
        if (postPlay.visibility == View.VISIBLE) hidePostPlay()
        updateTitle()
    }

    /** The screen stays on only while the film plays or loads to play; paused, asking or showing an error, it may sleep. */
    private fun updateKeepScreenOn() {
        val p = player
        root.keepScreenOn = p != null && p.playWhenReady &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING) &&
            errorBox.visibility != View.VISIBLE && !resumeDialogShowing
    }

    private fun updatePlayButton() {
        val playing = player?.playWhenReady == true && player?.playbackState != Player.STATE_ENDED
        btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun refreshLabels() {
        val subs = trackOptions(C.TRACK_TYPE_TEXT).firstOrNull { it.selected }?.label ?: "Off"
        val audio = trackOptions(C.TRACK_TYPE_AUDIO).firstOrNull { it.selected }?.label ?: "Audio"
        subsLabel.text = subs
        audioLabel.text = audio
        // An error mark on the Subtitles pill while the file on doesn't fit the video.
        val misfit = autoSync.misfit != null
        subsMisfit.visibility = if (misfit) View.VISIBLE else View.GONE
        moreItems["subDelay"]?.value?.text = formatDelay(delays.subtitleUs)
        moreItems["style"]?.value?.text = presets.active().name
        moreItems["audioDelay"]?.value?.text = formatDelay(delays.audioUs)
        moreItems["display"]?.value?.text = DISPLAY_MODES[displayMode]
        moreItems["dim"]?.value?.text = dimmer.label()
        moreItems["sleep"]?.value?.text = sleepLabel()
        moreItems["settings"]?.value?.text = "Settings"
    }

    private fun updateChips() {
        val p = player ?: return
        // Pods turned off in Settings > Look > Info pods stay hidden.
        val hidden = prefs.hiddenChips
        fun pod(chip: TextView, key: String, text: String?) = setChip(chip, text.takeIf { key !in hidden })
        val video = selectedFormat(C.TRACK_TYPE_VIDEO)
        val audio = selectedFormat(C.TRACK_TYPE_AUDIO)
        val w = p.videoSize.width.takeIf { it > 0 } ?: video?.width ?: 0
        val h = p.videoSize.height.takeIf { it > 0 } ?: video?.height ?: 0
        pod(chipResolution, "quality", if (w > 0 && h > 0) "$w×$h" else null)
        val fps = videoFps()
        pod(chipFps, "fps", if (fps > 0) fpsLabel(fps) else null)
        // What the picture is made of and how much data it gets, and the sound's format with its channels.
        val spec = playingSpec()
        pod(chipFormat, "format", spec?.pictureLine())
        pod(chipAudio, "sound", spec?.soundLine() ?: MediaSpec.channelsLabel(audio?.channelCount ?: Format.NO_VALUE))
        // Which provider it plays from: "premium-pro2.com:8789".
        pod(chipPortal, "source", entries.getOrNull(p.currentMediaItemIndex)?.let { NextEpisode.portal(it.uri) })
    }

    private fun setChip(chip: TextView, text: String?) {
        chip.text = text
        chip.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun selectedFormat(type: Int): Format? {
        val groups = player?.currentTracks?.groups ?: return null
        for (g in groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) if (g.isTrackSelected(i)) return g.getTrackFormat(i)
        }
        return null
    }

    /** The frame rate the video says it has, or the one measured from its frames. */
    private fun videoFps(): Float {
        val declared = selectedFormat(C.TRACK_TYPE_VIDEO)?.frameRate ?: Format.NO_VALUE.toFloat()
        return if (declared > 0) declared else measuredFps
    }

    private fun fpsLabel(fps: Float): String {
        val value = FpsMeter.snap(fps)
        val text = if (abs(value - value.roundToInt()) < 0.001f) value.roundToInt().toString()
            else "%.3f".format(Locale.US, value).trimEnd('0')
        return "$text FPS"
    }

    private fun matchFrameRate() {
        // The tracks are known: the sound's wait for this decision ends (a switch below arms its own).
        if (undecidedHoldUntil != 0L) {
            if (displaySwitch.holdUntilMs == undecidedHoldUntil) displaySwitch.holdUntilMs = 0L
            undecidedHoldUntil = 0L
        }
        val p = player ?: return
        if (!prefs.matchFrameRate) return
        // Only the rate the file declares: a measured one arrives seconds into playback, too late to switch.
        val fps = selectedFormat(C.TRACK_TYPE_VIDEO)?.frameRate ?: Format.NO_VALUE.toFloat()
        if (fps <= 0) return
        rememberFps(fps)
        // Switched for it already (maybe early, from the last play): only a different rate asks again.
        if (matchedFpsForIndex == p.currentMediaItemIndex && abs(matchedFps - fps) < 0.01f) return
        matchedFpsForIndex = p.currentMediaItemIndex
        matchedFps = fps
        val wasPlaying = p.playWhenReady
        switchFor(frameRateMatcher.match(fps), wasPlaying)
    }

    /**
     * A film played before: the TV is asked for its frame rate as it opens, from what the file said last time, so the
     * TV's switch (and the film's wait for it) happens while the film loads instead of after its first part has come.
     */
    private fun switchEarly(entry: Entry, index: Int, shouldPlay: Boolean) {
        if (!prefs.matchFrameRate) return
        val key = qualityKey(entry.uri) ?: return
        val fps = qualitySeen.getFloat("fps|$key", 0f).takeIf { it > 0f } ?: return
        matchedFpsForIndex = index
        matchedFps = fps
        switchFor(frameRateMatcher.match(fps), shouldPlay)
    }

    /** The frame rate the file playing declares, kept for [switchEarly] next time. */
    private fun rememberFps(fps: Float) {
        val uri = player?.currentMediaItem?.localConfiguration?.uri ?: return
        val key = qualityKey(uri) ?: return
        if (abs(qualitySeen.getFloat("fps|$key", 0f) - fps) >= 0.001f) qualitySeen.edit().putFloat("fps|$key", fps).apply()
    }

    /**
     * The TV was asked for another mode ([switching]): the film waits for the picture if it was playing. Paused (the
     * resume question up) its sound waits all the same: a sound track set up now would be lost with the TV's sound.
     */
    private fun switchFor(switching: Boolean, wasPlaying: Boolean) {
        if (!switching) return
        displaySwitchAt = SystemClock.elapsedRealtime()
        // Already waiting on a switch: the wait now runs from this one
        if (wasPlaying || pausedForSwitch) {
            // The TV blanks for a moment while it switches; don't play through it.
            player?.pause()
            pausedForSwitch = true
        }
        waitForSwitch()
    }

    /**
     * Wait at most [SWITCH_WAIT_MAX_MS] for the mode, then for HDMI audio to return.
     * With no route events, keep [DISPLAY_SWITCH_PAUSE_MS]. Before the player's window is shown,
     * the switch only starts once it is: timed from the asking, the film started while the TV's sound was still gone, and
     * on a Fire TV Stick 4K Plus its time then stood still on the first picture, with no spinner, till a jump.
     */
    private fun waitForSwitch() {
        switchAskedAt = SystemClock.elapsedRealtime()
        modeShownAt = 0L
        handler.removeCallbacks(resumeAfterSwitch)
        displaySwitch.holdUntilMs = switchAskedAt + SWITCH_WAIT_MAX_MS + DISPLAY_SWITCH_PAUSE_MS + 1000L
        hdmiWatch.begin()
        handler.postDelayed(resumeAfterSwitch, SWITCH_POLL_MS)
    }

    private var switchAskedAt = 0L
    private var modeShownAt = 0L

    /**
     * The TV's mode changed under the film and has settled: turned on, reconnected, or Fire OS putting its own mode back
     * (once the TV came on at 59.94 Hz in the middle of a 23.976 fps film, and stayed there). If the film's rate was
     * matched and the mode no longer suits it, it's asked for again, with the usual pause. A TV that leaves the mode
     * again right after being asked may still be coming on: it's asked again once [REMATCH_AGAIN_MS] have passed, up to
     * [REMATCH_MAX] times for one video.
     */
    private fun rematchFrameRate() {
        val p = player ?: return
        val index = p.currentMediaItemIndex
        val fps = selectedFormat(C.TRACK_TYPE_VIDEO)?.frameRate ?: Format.NO_VALUE.toFloat()
        val now = SystemClock.elapsedRealtime()
        val matchOn = prefs.matchFrameRate
        val decision = FrameRateMatcher.rematch(
            nowMs = now,
            matchOn = matchOn,
            matchedThisFilm = matchedFpsForIndex == index,
            refused = refusedForIndex == index,
            fps = fps,
            suits = !matchOn || fps <= 0 || frameRateMatcher.suits(fps),
            switchAtMs = displaySwitchAt,
            askedAtMs = frameRateMatcher.askedAt,
            settleMs = DISPLAY_SETTLE_MS,
            againMs = REMATCH_AGAIN_MS,
        )
        when (decision) {
            is FrameRateMatcher.Rematch.Wait -> {
                handler.removeCallbacks(rematchLater)
                handler.postDelayed(rematchLater, decision.ms)
            }
            FrameRateMatcher.Rematch.Ask -> {
                // A TV that keeps going back, soon or late, is left alone after a few tries: no pause again and again.
                if (++rematches >= REMATCH_MAX) refusedForIndex = index
                android.util.Log.i(TAG, "The TV went to ${tvHz()} Hz while the film plays (turned on or reconnected): " +
                    "asking for ${FpsMeter.snap(fps)} fps again")
                switchFor(frameRateMatcher.match(fps, again = true), p.playWhenReady)
            }
            FrameRateMatcher.Rematch.Leave -> Unit
        }
    }

    private val rematchLater = Runnable { rematchFrameRate() }

    @Suppress("DEPRECATION")
    private fun tvHz(): String = "%.3f".format(Locale.US, windowManager.defaultDisplay?.refreshRate ?: 0f)

    /** When the sound's wait for the frame-rate decision ends at the latest (0: none). */
    private var undecidedHoldUntil = 0L

    private fun cancelSwitchWait() {
        undecidedHoldUntil = 0L
        handler.removeCallbacks(resumeAfterSwitch)
        hdmiWatch.stop()
        displaySwitch.holdUntilMs = 0L
    }

    private val resumeAfterSwitch: Runnable = Runnable {
        val now = SystemClock.elapsedRealtime()
        if (modeShownAt == 0L) {
            if (frameRateMatcher.switchPending() && now - switchAskedAt < SWITCH_WAIT_MAX_MS) {
                handler.postDelayed(resumeAfterSwitch, SWITCH_POLL_MS)
                return@Runnable
            }
            // The mode shows (or the TV won't change): its sound comes back in the next second or two, timed from here
            modeShownAt = now
            displaySwitchAt = now
        }
        val remaining = hdmiWatch.waitMs(modeShownAt, now, DISPLAY_SWITCH_PAUSE_MS)
        if (remaining > 0L) {
            handler.postDelayed(resumeAfterSwitch, minOf(remaining, SWITCH_POLL_MS))
            return@Runnable
        }
        cancelSwitchWait()
        // Only a film this wait paused plays on; one left paused (the resume question) stays so.
        val resume = pausedForSwitch
        pausedForSwitch = false
        if (resume) player?.play()
    }

    /**
     * While the TV changes refresh rate the picture is blank and VsyncFix measures again, so the glass takes no copies
     * of the film until it has settled (DISPLAY_SETTLE_MS, which outlasts the film's pause for the switch).
     */
    private fun suspendGlass() {
        val b = backdrop ?: return
        b.suspended = true
        handler.removeCallbacks(glassSettled)
        handler.postDelayed(glassSettled, DISPLAY_SETTLE_MS)
    }

    private val glassSettled = Runnable { backdrop?.suspended = false }

    private val rebuildForAss = Runnable {
        if (player != null && builtWithAss != prefs.keepAssStyling) rebuildPlayer()
    }

    // ---------------------------------------------------------------------
    // Controls

    private fun showControls(focus: View? = btnPlay) {
        controlsShown = true
        // The glass's copy of the film is asked for now, so it's there as the controls fade in.
        backdrop?.wake()
        // The sink only holds focus while everything is hidden; otherwise D-pad left could land on it.
        focusSink.isFocusable = false
        val target = shownOrNear(focus ?: btnPlay)
        // Coming back from a window opened from the icon row returns to that row.
        if (target.parent === moreRow) showMoreRow(target, animate = false) else showMainRow(focusRow = false, animate = false)
        updateOverlay()
        updateProgress()
        updateClock()
        target.requestFocus()
        scheduleHide()
    }

    private fun hideControls() {
        controlsShown = false
        moreShown = false
        moreRow.visibility = View.GONE
        mainRow.visibility = View.VISIBLE
        arrowUp.visibility = View.GONE
        arrowDown.visibility = View.VISIBLE
        focusSink.isFocusable = true
        focusSink.requestFocus()
        updateOverlay()
        handler.removeCallbacks(hideControlsRunnable)
    }

    private fun showMoreRow(focus: View = firstMoreItem(), animate: Boolean = true) {
        val changed = !moreShown
        moreShown = true
        ExtraRowFit.fit(moreRow)
        swapRows(show = moreRow, hide = mainRow, showArrow = arrowUp, hideArrow = arrowDown, up = true, animate = animate && changed)
        focus.requestFocus()
    }

    /**
     * [v], or, when it's an Extra row item no longer shown (Settings, after Simple Mode was chosen in the window it
     * opened), the item shown next to it ([ModeRules.focusAfterHiding]), so focus never lands on a hidden button.
     */
    private fun shownOrNear(v: View): View {
        if (v.parent !== moreRow || v.visibility == View.VISIBLE) return v
        val key = moreItems.entries.firstOrNull { it.value.view === v }?.key
        val near = ModeRules.focusAfterHiding(moreItems.keys.toList(), key) { moreItems[it]?.view?.visibility == View.VISIBLE }
        return near?.let { moreItems[it]?.view } ?: firstMoreItem()
    }

    /**
     * Simple / Advanced Mode, the current profile's ([Prefs.simpleMode]): the Extra row's items Simple Mode leaves out
     * (Audio delay, Settings) go, focus moving on from one that goes, and the info pods follow the mode's own choice.
     * Nothing else changes: the film, its decoder and its settings stay as they are.
     */
    private fun applyMode() {
        val simple = prefs.simpleMode
        val keys = moreItems.keys.toList()
        val shown = { key: String -> ModeRules.showsExtra(simple, live = false, key = key) }
        val moveTo = ModeRules.focusAfterHiding(keys, moreItems.entries.firstOrNull { it.value.view.hasFocus() }?.key, shown)
        for ((key, item) in moreItems) {
            val visibility = if (shown(key)) View.VISIBLE else View.GONE
            if (item.view.visibility != visibility) item.view.visibility = visibility
        }
        moveTo?.let { moreItems[it]?.view?.requestFocus() }
        ExtraRowFit.fit(moreRow)
        updateChips()
    }

    /** The extra row's first item that shows (the D-pad's way into the row). */
    private fun firstMoreItem(): View = moreItems.values.firstOrNull { it.view.visibility == View.VISIBLE }?.view ?: moreItems.values.first().view

    private fun showMainRow(focusRow: Boolean = true, animate: Boolean = true) {
        val changed = moreShown
        moreShown = false
        swapRows(show = mainRow, hide = moreRow, showArrow = arrowDown, hideArrow = arrowUp, up = false, animate = animate && changed)
        if (focusRow) btnPlay.requestFocus()
    }

    /**
     * Swaps the button row and the icon row under the arrow. Instead of a hard cut, the old row fades out while it
     * drifts the way the D-pad pointed and the new one glides in from the other side, so the change reads as one move.
     * Short enough (220 ms) that a quick second press never waits on it.
     */
    private fun swapRows(show: View, hide: View, showArrow: View, hideArrow: View, up: Boolean, animate: Boolean) {
        val shift = resources.displayMetrics.density * 14f * (if (up) -1 else 1)
        for (v in listOf(show, hide, showArrow, hideArrow)) v.animate().cancel()
        show.visibility = View.VISIBLE
        showArrow.visibility = View.VISIBLE
        if (!animate) {
            for (v in listOf(show, showArrow)) { v.alpha = 1f; v.translationY = 0f }
            for (v in listOf(hide, hideArrow)) { v.visibility = View.GONE; v.alpha = 1f; v.translationY = 0f }
            return
        }
        val ease = DecelerateInterpolator(1.6f)
        if (show.alpha >= 1f) { show.alpha = 0f; show.translationY = -shift }
        if (showArrow.alpha >= 1f) showArrow.alpha = 0f
        show.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(220).setInterpolator(ease).withLayer().start()
        showArrow.animate().alpha(1f).setStartDelay(80).setDuration(160).setInterpolator(ease).start()
        hide.animate().alpha(0f).translationY(shift).setStartDelay(0).setDuration(160).setInterpolator(ease).withLayer().withEndAction {
            hide.visibility = View.GONE; hide.alpha = 1f; hide.translationY = 0f
        }.start()
        hideArrow.animate().alpha(0f).setStartDelay(0).setDuration(100).withEndAction {
            hideArrow.visibility = View.GONE; hideArrow.alpha = 1f
        }.start()
    }

    /** Puts the classic or glass backgrounds on the controls (Settings, Look, Glass look). Padding and sizes stay. */
    private fun applyLook() {
        Glass.on = prefs.glassLook
        Glass.background(btnPlay, Glass.Kind.CIRCLE)
        Glass.background(btnRestart, Glass.Kind.CIRCLE)
        Glass.background(btnNext, Glass.Kind.CIRCLE)
        Glass.background(btnEpisodes, Glass.Kind.CIRCLE)
        Glass.background(btnSubs, Glass.Kind.PILL)
        Glass.background(btnAudio, Glass.Kind.PILL)
        for (chip in listOf(chipResolution, chipFps, chipFormat, chipAudio, chipPortal)) Glass.background(chip, Glass.Kind.CHIP)
        // The corner note looks like the pods it sits with.
        Glass.background(skipNote, Glass.Kind.CHIP)
        // Glass chips cast a shadow below them that their row would cut off; classic chips keep the row as it was.
        (chips as ViewGroup).apply {
            clipChildren = !Glass.on
            clipToPadding = !Glass.on
        }
        for (item in moreItems.values) {
            Glass.background(item.view.findViewById<View>(R.id.more_icon).parent as View, Glass.Kind.MORE_ICON)
        }
        Glass.background(errorBox, Glass.Kind.POPUP)
        // The skip pods: clear glass while unselected, like the other buttons; classic keeps Netflix's flat grey.
        for (pill in listOf(skipButton, skipPod)) {
            if (Glass.on) Glass.background(pill, Glass.Kind.PILL) else pill.background = null
            pill.glass = Glass.on
        }
        // The end card's buttons the same way, round like the other glass buttons; classic keeps Netflix's flat shape.
        for (pill in listOf(postPlayCredits, postPlayGo)) {
            if (Glass.on) Glass.background(pill, Glass.Kind.PILL) else pill.background = null
            pill.glass = Glass.on
            pill.pod = Glass.on
        }
        (findViewById<FrameLayout>(R.id.preview_card)).foreground = ContextCompat.getDrawable(this, Glass.previewEdge)
        previewNote.setBackgroundResource(Glass.previewNote)
    }

    /** Which parts of the overlay show: everything, just the time bar while seeking, or nothing. */
    private fun updateOverlay() {
        val bottomVisible = controlsShown || seeking || notice
        fade(scrimTop, controlsShown)
        fade(topBar, controlsShown)
        fade(scrimBottom, bottomVisible)
        fade(bottomBlock, bottomVisible)
        // While seeking without controls, keep the same layout so the bar doesn't move.
        buttonsArea.visibility = if (controlsShown) View.VISIBLE else View.INVISIBLE
        chips.visibility = if (controlsShown && !seeking && !notice) View.VISIBLE else View.INVISIBLE
        seekBubble.visibility = if (seeking || (notice && !previewNotice)) View.VISIBLE else View.INVISIBLE
        previewNote.visibility = if (notice && previewNotice && !seeking) View.VISIBLE else View.INVISIBLE
        handler.removeCallbacks(progressTick)
        if (bottomVisible) handler.post(progressTick)
        liftSubtitles()
    }

    private var screenLift = 0f
    private var frameLift = 0f

    /**
     * Subtitles move above the controls instead of sitting behind them, like Netflix: above the chips when
     * the controls are up, and above the time bar when only it shows and they'd overlap it.
     * Subtitles drawn by libass stay where they are: their signs can be anywhere on the picture.
     */
    private fun liftSubtitles(animate: Boolean = true) {
        val bottomVisible = controlsShown || seeking || notice
        if (bottomVisible && (bottomBlock.height == 0 || root.height == 0)) {
            // Shown for the first time: measure once it's laid out.
            bottomBlock.post { liftSubtitles() }
            return
        }
        var screen = 0f
        var frame = 0f
        if (bottomVisible) {
            val density = resources.displayMetrics.density
            // The lowest subtitles may reach: a little above the chips, or the "+4:00" card in their place.
            val card = if (seekBubble.visibility == View.VISIBLE) seekBubble
                else previewNote.takeIf { it.visibility == View.VISIBLE }
            val infoTop = if (card != null) minOf(chips.top, card.top) else chips.top
            val limit = bottomBlock.top + (chips.parent as View).top + infoTop - SUBTITLE_CLEAR_DP * density
            // With only the time bar showing, subtitles entirely below it can stay where they are.
            val floor = if (controlsShown) Float.MAX_VALUE else bottomBlock.top + seekRow.bottom + 6f * density
            val height = root.height.toFloat()
            val textBottom = height * (1f - styler.bottomFraction)
            // The rows showing now; a new subtitle is placed again as it appears (see onCues).
            val textSize = styler.textSizeFraction * height
            val textTop = textBottom - (subtitleRows(textSize) * 1.21f + 0.25f) * textSize
            screen = liftFor(textTop, textBottom, limit, floor)
            if (!libassShowing()) frame = pictureLift(limit, floor)
        }
        if (screen != screenLift) {
            screenLift = screen
            glide(screenSubtitles, -screen, animate)
        }
        if (frame != frameLift) {
            frameLift = frame
            glide(frameSubtitles, -frame, animate)
        }
    }

    /**
     * Subtitles glide to their place: eased to a stop like the rows of buttons, and moved as one picture while they
     * go (the lines aren't drawn again for every frame of it, which stuttered on a Fire TV Stick).
     */
    private fun glide(view: View, toY: Float, animate: Boolean) {
        view.animate().cancel()
        // The cancel stops a fade too: it is finished at once. Left half way, the subtitles stayed see-through after
        // the episodes sheet (alpha 0 for a whole episode, measured on the Fire TV Stick 4K Max)
        view.alpha = subtitlesAlpha
        if (!animate) {
            view.translationY = toY
            return
        }
        view.animate().translationY(toY).setStartDelay(0).setDuration(SUBTITLE_GLIDE_MS)
            .setInterpolator(DecelerateInterpolator(1.6f)).withLayer().start()
    }

    /** How many rows the subtitles showing now take on screen, wrapped the way the subtitle view wraps them. */
    private fun subtitleRows(textSize: Float): Int {
        val cues = styler.normalize(shownTextCues)
        if (cues.isEmpty()) return 0
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        paint.textSize = textSize
        paint.typeface = styler.typeface
        // Media3 keeps an eighth of the text size clear on each side.
        val inset = 2 * (textSize * 0.125f + 0.5f).toInt()
        val width = (screenSubtitles.width - screenSubtitles.paddingLeft - screenSubtitles.paddingRight - inset).coerceAtLeast(1)
        var rows = 0
        for (cue in cues) {
            // Lines the file places elsewhere (Position "As in the file") don't stack at the bottom.
            if (cue.line != Cue.DIMEN_UNSET) continue
            val text = cue.text ?: continue
            rows += if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setIncludePad(true).build().lineCount
            } else {
                @Suppress("DEPRECATION")
                StaticLayout(text, paint, width, Layout.Alignment.ALIGN_CENTER, 1f, 0f, true).lineCount
            }
        }
        return rows
    }

    /** How far something spanning [top] to [bottom] on screen must move up to clear the controls between [limit] and [floor]. */
    private fun liftFor(top: Float, bottom: Float, limit: Float, floor: Float): Float =
        if (bottom > limit && top < floor) bottom - limit else 0f

    /**
     * How far picture subtitles must move up to clear the controls, in the picture's own units.
     * Only the ones that would collide count, and nothing is pushed off the top of the screen.
     */
    private fun pictureLift(limit: Float, floor: Float): Float {
        // They're drawn in the part of the film's frame that's on screen (applyDisplayMode keeps the rest out of it).
        val w = (frameSubtitles.width - frameSubtitles.paddingLeft - frameSubtitles.paddingRight).toFloat()
        val h = (frameSubtitles.height - frameSubtitles.paddingTop - frameSubtitles.paddingBottom).toFloat()
        if (shownPictureCues.isEmpty() || w <= 0f || h <= 0f) return 0f
        val scale = videoFrame.scaleY
        val pivot = videoFrame.pivotY
        val offset = frameSubtitles.paddingTop
        fun onScreen(y: Float) = videoFrame.top + pivot + (offset + y - pivot) * scale
        var lift = 0f
        var highest = Float.MAX_VALUE
        for (cue in shownPictureCues) {
            val bitmap = cue.bitmap ?: continue
            if (cue.line == Cue.DIMEN_UNSET) continue
            // Placed the way Media3 draws them: a box at a fraction of the picture, its height given or from the image's shape.
            val boxHeight = when {
                cue.bitmapHeight != Cue.DIMEN_UNSET -> cue.bitmapHeight * h
                cue.size != Cue.DIMEN_UNSET && bitmap.width > 0 -> cue.size * w * bitmap.height / bitmap.width
                else -> continue
            }
            val anchor = cue.line * h
            val top = when (cue.lineAnchor) {
                Cue.ANCHOR_TYPE_END -> anchor - boxHeight
                Cue.ANCHOR_TYPE_MIDDLE -> anchor - boxHeight / 2f
                else -> anchor
            }
            val screenTop = onScreen(top)
            highest = minOf(highest, screenTop)
            lift = maxOf(lift, liftFor(screenTop, onScreen(top + boxHeight), limit, floor))
        }
        return lift.coerceAtMost(highest.coerceAtLeast(0f)) / scale
    }

    private fun fade(view: View, show: Boolean) {
        view.animate().cancel()
        if (show) {
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.visibility = View.VISIBLE
            }
            view.animate().alpha(1f).setDuration(160).start()
        } else if (view.visibility == View.VISIBLE) {
            view.animate().alpha(0f).setDuration(160).withEndAction { view.visibility = View.GONE }.start()
        }
    }

    private val hideControlsRunnable = Runnable {
        if (player?.isPlaying == true && !panel.isOpen) hideControls()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 5_000)
    }

    private val progressTick = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 250)
        }
    }

    /**
     * The player is on: noted every half minute for the title server, which pauses TMDB meanwhile (only while TiviMate
     * titles are on: a file's time, set off the main thread, never the settings). The message saying the player stopped
     * can be refused by Fire OS once FirePlayer is behind another app; a beat that stops coming lets the server carry on
     * regardless (see TitleService.PLAYER_GONE_MS).
     */
    private val playingBeat = object : Runnable {
        override fun run() {
            TitleService.playerBeat(this@PlayerActivity)
            handler.postDelayed(this, TitleService.BEAT_MS)
        }
    }

    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            if (sleepEndsAt > 0 && SystemClock.elapsedRealtime() >= sleepEndsAt) {
                sleepEndsAt = 0
                sleepChosenMin = 0
                player?.pause()
                finishWithResult()
                return
            }
            if (sleepEndsAt > 0) refreshLabels()
            // Tick on the minute so the clock and sleep countdown change on time.
            val toNextMinute = 60_000 - System.currentTimeMillis() % 60_000
            handler.postDelayed(this, toNextMinute.coerceIn(500, 15_000))
        }
    }

    private fun updateClock() {
        clockView.text = app.fireplayer.shell.HeaderClock.text(this, System.currentTimeMillis())
    }

    private fun updateProgress() {
        val p = player ?: return
        val duration = p.duration
        val live = p.isCurrentMediaItemLive || duration == C.TIME_UNSET
        val position = if (seeking) seekTarget() else p.currentPosition
        if (live) {
            timeElapsed.text = "LIVE"
            timeRemaining.text = ""
            seekBar.durationMs = 0
            return
        }
        seekBar.durationMs = duration
        seekBar.positionMs = p.currentPosition
        seekBar.bufferedMs = p.bufferedPosition
        seekBar.targetMs = if (seeking) position else null

        val long = duration >= 3_600_000
        fixTimeWidths(long)
        val total = formatTime(duration, long)
        val text = SpannableStringBuilder(formatTime(position, long)).append("  /  ")
        val start = text.length - 4
        text.append(total)
        text.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(this, R.color.text_muted)),
            start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        timeElapsed.text = text
        timeRemaining.text = "−" + formatTime((duration - position).coerceAtLeast(0), long)
        if (seeking || notice) positionBubble()
    }

    /** Sizes the time labels for the longest time they can show, so the bar keeps its length. */
    private fun fixTimeWidths(long: Boolean) {
        if (longTimes == long) return
        longTimes = long
        val paint = timeElapsed.paint
        val widest = "0123456789".maxByOrNull { paint.measureText(it.toString()) } ?: '0'
        val time = (if (long) "0:00:00" else "00:00").replace('0', widest)
        fun width(view: TextView, sample: String) =
            ceil(view.paint.measureText(sample)).toInt() + view.paddingLeft + view.paddingRight + 2
        timeElapsed.minWidth = width(timeElapsed, "$time  /  $time")
        timeRemaining.minWidth = width(timeRemaining, "-$time")
    }

    private fun togglePlay() {
        val p = player ?: return
        cancelSwitchWait()
        pausedForSwitch = false
        handler.removeCallbacks(resumeAfterFreeze)
        pausedForFreeze = false
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        p.playWhenReady = !p.playWhenReady
        updatePlayButton()
        watchPause()
    }

    // ---------------------------------------------------------------------
    // Seeking: presses add up into one jump, shown as a small "+4:00" card.

    private fun nudge(stepSec: Int, direction: Int, event: KeyEvent) {
        val p = player ?: return
        if (p.isCurrentMediaItemLive) return
        if (!p.isCurrentMediaItemSeekable) {
            // While a video is still loading, Media3 says "not seekable" until it knows; let the jump through.
            val timeline = p.currentTimeline
            val window = if (timeline.isEmpty) null else timeline.getWindow(p.currentMediaItemIndex, Timeline.Window())
            if (window != null && !window.isPlaceholder) {
                if (event.repeatCount == 0) showNotice("Can't skip in this video")
                return
            }
        }
        val now = event.eventTime
        if (event.repeatCount > 0 && now - lastNudgeTime < 150) return
        lastNudgeTime = now
        if (!seeking) {
            seeking = true
            seekBaseMs = p.currentPosition
            seekOffsetMs = 0
        }
        val held = now - event.downTime
        val multiplier = if (!prefs.holdSpeedUp || event.repeatCount == 0) 1 else when {
            held > 4_000 -> 6
            held > 2_000 -> 3
            held > 1_000 -> 2
            else -> 1
        }
        seekOffsetMs += direction * stepSec * 1000L * multiplier
        // Don't let the offset run past either end (the end may be unknown).
        val maxOffset = if (p.duration == C.TIME_UNSET) Long.MAX_VALUE / 4 else (p.duration - seekBaseMs - 1_000).coerceAtLeast(0)
        seekOffsetMs = seekOffsetMs.coerceIn(-seekBaseMs, maxOffset)
        clearNotice()
        val sign = if (seekOffsetMs < 0) "−" else "+"
        seekBubble.text = sign + formatTime(abs(seekOffsetMs))
        val entry = entries.getOrNull(p.currentMediaItemIndex)
        val previews = prefs.seekPreviews && entry != null && seekPreview.canPreview(entry.key)
        // On the selected time bar there's more time to keep going; OK jumps at once.
        // With the preview on, a little longer, so there's time to see where you'd land.
        val delay = when {
            seekBar.isFocused -> if (previews) 2_000L else 1_500L
            else -> if (previews) 1_400L else 900L
        }
        if (previews && entry != null) {
            // The preview loads beside the film from here to a few seconds after the jump: watched by previewGuard.
            previewGuard.started((p.bufferedPosition - p.currentPosition).coerceAtLeast(0L))
            // Video only: the preview needs no subtitles.
            val item = mediaItem(entry).buildUpon().setSubtitleConfigurations(emptyList()).build()
            seekPreview.update(entry.key, item, seekTarget(), SystemClock.uptimeMillis() + delay)
        }
        updateOverlay()
        updateProgress()
        handler.removeCallbacks(commitSeekRunnable)
        handler.postDelayed(commitSeekRunnable, delay)
        if (controlsShown) scheduleHide()
    }

    /**
     * A short message in the seek card, such as "Can't skip in this video"; [preview]: the skip preview's note, in the
     * preview's own look (previewNote) in the card's place.
     */
    private fun showNotice(text: String, durationMs: Long = 1_800, preview: Boolean = false) {
        notice = true
        previewNotice = preview
        if (preview) previewNote.text = text else seekBubble.text = text
        updateOverlay()
        positionBubble()
        handler.removeCallbacks(clearNoticeRunnable)
        handler.postDelayed(clearNoticeRunnable, durationMs)
    }

    private fun showPendingNotice() {
        val note = pendingNotice ?: return
        pendingNotice = null
        showNotice(note, NOTE_MS, preview = true)
    }

    private val clearNoticeRunnable = Runnable { clearNotice() }

    private fun clearNotice() {
        if (!notice) return
        notice = false
        handler.removeCallbacks(clearNoticeRunnable)
        updateOverlay()
    }

    private fun seekTarget(): Long = (seekBaseMs + seekOffsetMs).coerceAtLeast(0)

    private val commitSeekRunnable = Runnable { commitSeek() }

    private fun commitSeek() {
        if (!seeking) return
        // Presses that cancel out: nothing to jump to (a seek to here would still land on an earlier keyframe).
        if (seekOffsetMs == 0L) {
            cancelSeek()
            return
        }
        val p = player
        // Where the preview's picture really is (a keyframe near the target), so the film starts on what was shown.
        val landing = seekPreview.landingFor(seekTarget())
        val target = landing ?: seekTarget()
        // Past what's loaded (ahead, or further back than is kept): the film loads again from there.
        val keptMs = builtPlayer?.keptBehindMs?.invoke()?.takeIf { it > 0 }?.coerceAtMost(KEPT_BEHIND_MS) ?: KEPT_BEHIND_MS
        val reloads = p != null && (target > p.bufferedPosition || target < p.currentPosition - keptMs)
        // Before the jump: a wait after it is the jump's, not the preview's.
        previewGuard.ended(SystemClock.elapsedRealtime())
        seekPreview.hide(filmReloads = reloads)
        handler.removeCallbacks(commitSeekRunnable)
        // What was lined up to read past what's loaded is stale.
        if (target > (p?.bufferedPosition ?: 0L)) pictureText.discardAhead()
        if (p != null && landing != null) {
            // On that keyframe exactly (the time in ms can be a fraction before it), or right there if it isn't one.
            p.setSeekParameters(SeekParameters(0L, 1_000L))
            p.seekTo(landing)
            p.setSeekParameters(PlayerFactory.FILM_SEEK)
        } else {
            p?.seekTo(target)
        }
        // Landing after leaving saved (Home or the sleep timer mid-jump): onStop saves this place.
        if (p != null) leaveSave.moved()
        seeking = false
        updateOverlay()
        updateProgress()
        showPendingNotice()
    }

    private fun cancelSeek() {
        previewGuard.ended(SystemClock.elapsedRealtime())
        seekPreview.hide()
        handler.removeCallbacks(commitSeekRunnable)
        seeking = false
        updateOverlay()
        updateProgress()
        showPendingNotice()
    }

    /**
     * The film lagged ([why]) while the skip preview loaded beside it ([PreviewGuard]): previews stop for this film, with
     * the preview's short note, and nothing is held against the source.
     */
    private fun previewOverloaded(why: String) {
        val p = player ?: return
        val entry = entries.getOrNull(p.currentMediaItemIndex) ?: return
        seekPreview.overloaded(entry.key, why)
    }

    /** Keeps the "+4:00" card centred over the thumb on the time bar. */
    private fun positionBubble() {
        seekBubble.post { placeBubble() }
    }

    private fun placeBubble() {
        val layer = seekBubble.parent as View
        val x = seekRow.left + seekBar.left + seekBar.thumbX() - seekBubble.width / 2f
        seekBubble.translationX = x.coerceIn(0f, (layer.width - seekBubble.width).toFloat().coerceAtLeast(0f))
        // The preview's note over the same spot.
        val noteX = x + (seekBubble.width - previewNote.width) / 2f
        previewNote.translationX = noteX.coerceIn(0f, (layer.width - previewNote.width).toFloat().coerceAtLeast(0f))
        // The preview sits just above the "+4:00" card, over the same spot on the bar.
        val thumbX = bottomBlock.left + seekRow.left + seekBar.left + seekBar.thumbX()
        val bubbleTop = bottomBlock.top + layer.top + seekBubble.top
        val margin = 24f * resources.displayMetrics.density
        seekPreview.place(thumbX, bubbleTop - 8f * resources.displayMetrics.density, margin, root.width - margin)
    }

    // ---------------------------------------------------------------------
    // Keys

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        // Moving round with the D-pad: the glass holds still meanwhile, so the move gets the TV's full attention.
        if (event.action == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) backdrop?.holdForNavigation()
        // A key pressed over a paused film: the viewer is there, and the long pause is counted from now.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) restartPause()
        // A key pressed in the window asking about subtitles like last episode's: it stays until answered.
        if (likeLastAskOpen && event.action == KeyEvent.ACTION_DOWN) likeLastAskTouched = true
        // A small window (a list of choices, a question) open over the screen takes the keys first.
        if (FireDialog.dispatch(this, event)) return true
        if (event.action == KeyEvent.ACTION_UP) {
            if (code == KeyEvent.KEYCODE_BACK && consumeBackUp) {
                consumeBackUp = false
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        // Holding Back shouldn't close one thing after another.
        if (code == KeyEvent.KEYCODE_BACK && event.repeatCount > 0) return true
        // A film let go of while paused: any key but Back brings it back, paused. Play and OK then do what they do
        // (OK on the Play button plays); any other key has done its work by waking it.
        if (asleep && code != KeyEvent.KEYCODE_BACK) {
            if (event.repeatCount > 0) return true
            wakeFilm()
            val goesOn = code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
            if (!goesOn) return true
        }

        when (code) {
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (!panel.isOpen) nudge(prefs.ffStepSec, 1, event); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (!panel.isOpen) nudge(prefs.ffStepSec, -1, event); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (event.repeatCount == 0) {
                    cancelSwitchWait()
                    pausedForSwitch = false
                    handler.removeCallbacks(resumeAfterFreeze)
                    pausedForFreeze = false
                    when (code) {
                        KeyEvent.KEYCODE_MEDIA_PLAY -> player?.play()
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> player?.pause()
                        else -> togglePlay()
                    }
                    watchPause()
                    if (!controlsShown && !panel.isOpen) showControls()
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { lineUpNext(); savePosition(); player?.seekToNextMediaItem(); player?.play(); return true }
            // The menu button (three lines) goes straight to Settings or Subtitle style, as chosen in Settings;
            // pressed again, it closes the window.
            KeyEvent.KEYCODE_MENU -> {
                if (event.repeatCount == 0) {
                    if (panel.isOpen) {
                        panel.close()
                    } else {
                        if (seeking) commitSeek()
                        moreItems[if (prefs.menuOpensStyle) "style" else "settings"]?.open?.invoke()
                    }
                }
                return true
            }
        }

        if (episodesSheet.isOpen && !panel.isOpen) {
            if (code == KeyEvent.KEYCODE_BACK) {
                consumeBackUp = true
                episodesSheet.close()
                return true
            }
            val handled = super.dispatchKeyEvent(event)
            // Keep focus inside the sheet.
            if (episodesSheet.isOpen && !episodesSheet.hasFocus()) episodesSheet.focusSomething()
            val arrow = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
            return handled || arrow
        }

        if (panel.isOpen) {
            if (code == KeyEvent.KEYCODE_BACK) {
                consumeBackUp = true
                panel.back()
                return true
            }
            val before = currentFocus
            val handled = super.dispatchKeyEvent(event)
            // Keep focus inside the window.
            if (panel.isOpen && !panel.root.hasFocus()) {
                if (before != null && before.isAttachedToWindow) before.requestFocus() else panel.focusRow(0)
            }
            // Arrows the rows didn't use would otherwise let Android move focus out of the window.
            val arrow = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
            return handled || arrow
        }

        val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_NUMPAD_ENTER
        // OK on the error tries again, unless the controls are up and another button is chosen (Settings, Subtitles).
        if (errorBox.visibility == View.VISIBLE && isOk && (!controlsShown || currentFocus === btnPlay)) {
            // Nothing to try again with a link of a kind the player can't open: OK leaves, as Back does.
            if (cannotOpen || decoderStuck) {
                if (event.repeatCount == 0) finishWithResult()
                return true
            }
            if (frozeOut) {
                // A new player on a new thread, in case the old one is what's stuck.
                frozeOut = false
                errorBox.visibility = View.GONE
                freezeWatch.reset()
                rebuildPlayer()
                player?.play()
                return true
            }
            errorBox.visibility = View.GONE
            retries = 0
            deviceRetries = 0
            player?.prepare()
            player?.play()
            return true
        }
        if (isOk && seeking) {
            commitSeek()
            return true
        }
        if (skipButton.visibility == View.VISIBLE && !controlsShown) {
            if (isOk) {
                if (event.repeatCount == 0) skipPart()
                return true
            }
            if (code == KeyEvent.KEYCODE_BACK) {
                consumeBackUp = true
                skipDismissed = skipStart
                skipDismissedFrom = -1L
                skipButton.visibility = View.GONE
                return true
            }
        }
        if (postPlay.visibility == View.VISIBLE) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { postPlayCredits.requestFocus(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { postPlayGo.requestFocus(); return true }
                KeyEvent.KEYCODE_BACK -> {
                    consumeBackUp = true
                    dismissPostPlay()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    // The controls take over; the card comes back when they go.
                    if (event.repeatCount == 0) {
                        hidePostPlay()
                        showControls()
                    }
                    return true
                }
            }
            if (isOk) {
                if (event.repeatCount == 0) {
                    if (postPlayCredits.isFocused) dismissPostPlay() else if (postPlayExit) exitAfterCredits() else playNextEpisode()
                }
                return true
            }
        }

        if (!controlsShown) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { nudge(prefs.dpadStepSec, -1, event); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { nudge(prefs.dpadStepSec, 1, event); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.repeatCount == 0) showControls()
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    consumeBackUp = true
                    if (seeking) cancelSeek() else finishWithResult()
                    return true
                }
            }
            if (isOk) {
                if (event.repeatCount == 0) showControls()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        // Controls are showing.
        scheduleHide()
        if (skipPod.isFocused) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { seekBar.requestFocus(); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
            }
            if (isOk) {
                if (event.repeatCount == 0) skipPart()
                return true
            }
        }
        if (seekBar.isFocused) {
            // The selected time bar: left / right move along it, OK jumps, down goes back to the buttons.
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { nudge(prefs.dpadStepSec, -1, event); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { nudge(prefs.dpadStepSec, 1, event); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { if (skipPod.visibility == View.VISIBLE) skipPod.requestFocus(); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { btnPlay.requestFocus(); return true }
            }
            if (isOk) {
                if (event.repeatCount == 0) togglePlay()
                return true
            }
        }
        // The icon row under the arrow wraps around: left from the first goes to the last, right from the last to the
        // first. Only on a fresh press, so holding the D-pad stops at the end instead of spinning round.
        if (moreShown && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            val items = (0 until moreRow.childCount).map { moreRow.getChildAt(it) }.filter { it.visibility == View.VISIBLE }
            val at = items.indexOf(currentFocus)
            val left = code == KeyEvent.KEYCODE_DPAD_LEFT
            if (at >= 0 && items.size > 1 && (left && at == 0 || !left && at == items.size - 1)) {
                if (event.repeatCount == 0) (if (left) items.last() else items.first()).requestFocus()
                return true
            }
        }
        // The main row wraps round the same way: left from play goes to Audio, right from Audio back to play.
        if (!moreShown && event.repeatCount == 0 && btnAudio.visibility == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && btnPlay.hasFocus()) { btnAudio.requestFocus(); return true }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && btnAudio.hasFocus()) { btnPlay.requestFocus(); return true }
        }
        when (code) {
            KeyEvent.KEYCODE_BACK -> {
                consumeBackUp = true
                if (seeking) cancelSeek() else hideControls()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!moreShown) showMoreRow()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                when {
                    moreShown -> showMainRow()
                    player?.let { !it.isCurrentMediaItemLive && it.duration != C.TIME_UNSET } == true -> seekBar.requestFocus()
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------------
    // Settings windows

    private fun openPanel(title: String, from: View, onClosed: () -> Unit = {}, render: SidePanel.() -> Unit) {
        hideControls()
        panel.open(title, onClose = {
            screenSubtitles.setPadding(0, 0, 0, 0)
            onClosed()
            restartPause()
            // Example lines shown for a Subtitle style window (one opened from App settings, say) go with it.
            if (stylePreviewing) {
                stylePreviewing = false
                showTextCues()
            }
            showControls(from)
        }, render = render)
        // Subtitles move into the part of the screen the window doesn't cover, instead of running under it: by the
        // width open has just given it.
        subtitlesBeside(panel.root.layoutParams.width)
        focusSink.isFocusable = false
    }

    /** The subtitles kept clear of a settings window [width] wide. */
    private fun subtitlesBeside(width: Int) {
        screenSubtitles.setPadding(0, 0, width + (18 * resources.displayMetrics.density).toInt(), 0)
    }

    private fun trackOptions(type: Int): List<TrackOption> {
        val p = player ?: return emptyList()
        val preferred = if (type == C.TRACK_TYPE_TEXT) prefs.subtitleLanguage.ifEmpty { "en" } else prefs.audioLanguage
        val raw = ArrayList<TrackOption>()
        for (g in p.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i, true)) continue
                val f = g.getTrackFormat(i)
                raw += TrackOption(g, i, trackLabel(f, type), f.id?.matches(EXT_ID) == true, g.isTrackSelected(i))
            }
        }
        // English (or the chosen default language) first, then the rest in file order.
        val sorted = raw.sortedBy { o ->
            val lang = o.group.getTrackFormat(o.trackIndex).language.orEmpty()
            if (lang.startsWith(preferred)) 0 else 1
        }
        // Make repeated names distinguishable without showing codecs or sources.
        val seen = HashMap<String, Int>()
        return sorted.map { o ->
            val n = (seen[o.label] ?: 0) + 1
            seen[o.label] = n
            if (n == 1) o else TrackOption(o.group, o.trackIndex, "${o.label} $n", o.external, o.selected)
        }
    }

    private fun trackLabel(f: Format, type: Int): String {
        val lang = f.language
        val name = if (lang.isNullOrEmpty() || lang == "und" || lang == C.LANGUAGE_UNDETERMINED) {
            f.label?.let { ReferenceCues.Info.tidy(it) } ?: "Unknown"
        } else {
            Locale.forLanguageTag(lang).getDisplayLanguage(Locale.ENGLISH).ifEmpty { lang }
        }
        val extras = ArrayList<String>()
        if (f.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0) extras += "SDH"
        if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) extras += "Forced"
        if (f.roleFlags and C.ROLE_FLAG_COMMENTARY != 0) extras += "Commentary"
        if (type == C.TRACK_TYPE_TEXT && extras.isEmpty()) {
            // Labels like "Signs & Songs" help tell two English tracks apart.
            val label = f.label?.let { ReferenceCues.Info.tidy(it) }
            if (label != null && !label.equals(name, true) && label.length <= 24) {
                extras += label
            }
        }
        return if (extras.isEmpty()) name else "$name (${extras.joinToString(", ")})"
    }

    /** Track ids gain a "0:" style prefix when subtitles are added, so ignore just that prefix. */
    private fun sameId(o: TrackOption, id: String): Boolean {
        val trackId = o.group.getTrackFormat(o.trackIndex).id ?: return false
        return trackId == id || trackId.endsWith(":$id") || id.endsWith(":$trackId")
    }

    private fun hasSsaTrack(): Boolean = hasTextTrack { mime -> mime == MimeTypes.TEXT_SSA }

    private fun hasTextTrack(matches: (String?) -> Boolean): Boolean = player?.currentTracks?.groups?.any { g ->
        g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { i ->
            val f = g.getTrackFormat(i)
            matches(f.sampleMimeType) || matches(f.codecs) || matches(f.containerMimeType)
        }
    } == true

    /**
     * Whether "Keep embedded styling" changed in a way the current player can't follow: ASS/SSA switches between
     * libass and plain text, and the picture subtitles being shown are only read as text (ahead of time) by a player
     * without libass.
     */
    private fun stylingNeedsRebuild(): Boolean = prefs.keepAssStyling != builtWithAss &&
        (hasSsaTrack() || (!prefs.keepAssStyling && readablePictureTrack() != null))

    private fun selectTrack(o: TrackOption) {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(o.group.type, false)
            .setOverrideForType(TrackSelectionOverride(o.group.mediaTrackGroup, o.trackIndex))
            .build()
    }

    /** A track picked by hand: chosen now, and the same kind is picked again in the next episode. */
    private fun chooseTrack(o: TrackOption) {
        val f = o.group.getTrackFormat(o.trackIndex)
        val type = o.group.type
        trackWishes[type] = wishOf(f)
        selectTrack(o)
        // Downloaded subtitles chosen (or others instead): remembered as the ones on, last used first.
        if (type == C.TRACK_TYPE_TEXT) currentEntry()?.let { SavedSubtitles.use(this, it.key, savedFileOf(f.id)) }
        // The sound picked for a film or show is picked again when it's opened another time.
        if (type == C.TRACK_TYPE_AUDIO) currentEntry()?.let { e -> audioKey(e)?.let { rememberAudio(it, trackWishes[type]!!) } }
        // And both are put back when this film or episode is resumed (see ResumeTracks).
        currentEntry()?.let { e ->
            when {
                type == C.TRACK_TYPE_AUDIO -> keepChoice(audio = trackOf(f, e, text = false))
                type != C.TRACK_TYPE_TEXT -> Unit
                // A downloaded file, by its name; a file handed over with the video can't be put back, so isn't kept.
                o.external -> {
                    val file = savedFileOf(f.id)?.let { ResumeTracks.Subs.Downloaded(it, f.language, e.key) }
                    keepChoice(subs = file, text = true)
                }
                else -> keepChoice(subs = ResumeTracks.Subs.Embedded(trackOf(f, e, text = true)))
            }
        }
        // For as long as the player is open, that language comes first (Settings keeps the default).
        val p = player ?: return
        val language = f.language ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().apply {
            if (type == C.TRACK_TYPE_AUDIO) setPreferredAudioLanguage(language)
            if (type == C.TRACK_TYPE_TEXT) setPreferredTextLanguage(language).setPreferredTextRoleFlags(f.roleFlags)
        }.build()
    }

    /**
     * Another episode's tracks are in: the same kind of sound and subtitles as picked by hand before, by language and
     * then name ("English (Full)" over "English (Signs)"), then kind, then channels.
     */
    private fun reapplyChoices() {
        if (player?.currentTracks?.groups.isNullOrEmpty()) return
        reapplyWishes = false
        // A subtitle file carried over to another copy of the film stays the one on (unless a resume just put others back)
        val keep = keepTextId?.let { id -> trackOptions(C.TRACK_TYPE_TEXT).firstOrNull { it.external && sameId(it, id) } }
            ?.takeUnless { resumePutBack.holds(C.TRACK_TYPE_TEXT) }
        keepTextId = null
        if (keep != null && !keep.selected) selectTrack(keep)
        for ((type, wish) in trackWishes) {
            if (type == C.TRACK_TYPE_TEXT && keep != null) continue
            // Put back by a resume just now: the very track chosen last, or its closest (see ResumeTracks.PutBack).
            if (resumePutBack.holds(type)) continue
            val same = trackOptions(type).filter { it.group.getTrackFormat(it.trackIndex).language == wish.language }
            fun format(o: TrackOption) = o.group.getTrackFormat(o.trackIndex)
            // The same kind (forced or full subtitles, commentary or main sound) matters more than the name, which
            // tracks often don't have or share.
            fun kind(o: TrackOption) = format(o).roleFlags == wish.roleFlags && forcedish(format(o)) == wish.forced
            fun channels(o: TrackOption) = type != C.TRACK_TYPE_AUDIO || format(o).channelCount == wish.channels
            fun named(o: TrackOption) = wish.label != null && format(o).label == wish.label
            val pick = same.firstOrNull { named(it) && kind(it) && channels(it) }
                ?: same.firstOrNull { named(it) && kind(it) }
                ?: same.firstOrNull { kind(it) && channels(it) }
                ?: same.firstOrNull { kind(it) }
                ?: same.firstOrNull { channels(it) }
                ?: same.firstOrNull()
            if (pick != null && !pick.selected) selectTrack(pick)
        }
    }

    /** One key per film (its link's file on its provider) or show (its name), for the sound last picked for it. */
    private fun audioKey(entry: Entry): String? {
        // A film from the add-ons: by its release (never its link).
        entry.storeKey?.takeIf { entry.info.episode == null }?.let { return "film|$it" }
        val episode = entry.info.episode != null || NextEpisode.isEpisodeLink(entry.uri)
        if (episode) {
            val name = entry.info.searchQuery.trim().lowercase(Locale.ROOT)
            return if (name.isEmpty() || name == TitleInfo.NO_NAME.lowercase(Locale.ROOT)) null else "show|$name"
        }
        val file = entry.uri.lastPathSegment ?: return null
        return "film|${NextEpisode.portal(entry.uri) ?: entry.uri.authority.orEmpty()}|$file"
    }

    private fun audioMemory() = getSharedPreferences("audio_choices", MODE_PRIVATE)

    private fun rememberAudio(key: String, wish: TrackWish) {
        val sp = audioMemory()
        val value = listOf(wish.language.orEmpty(), wish.label.orEmpty(), wish.roleFlags, wish.channels, System.currentTimeMillis())
            .joinToString("\u0001")
        val editor = sp.edit().putString(key, value)
        // Only the latest few hundred titles are kept.
        val all = sp.all
        if (all.size > AUDIO_KEPT) {
            all.entries.sortedBy { (it.value as? String)?.substringAfterLast('\u0001')?.toLongOrNull() ?: 0L }
                .take(all.size - AUDIO_KEPT).forEach { editor.remove(it.key) }
        }
        editor.apply()
    }

    /** Once the tracks of a title opened again are in: the sound picked for it last time is picked again. */
    private fun recallAudio() {
        val entry = currentEntry() ?: return
        val key = audioKey(entry) ?: return
        if (key == audioRecalledFor || trackOptions(C.TRACK_TYPE_AUDIO).size < 2) return
        audioRecalledFor = key
        val parts = audioMemory().getString(key, null)?.split('\u0001') ?: return
        if (parts.size < 4 || parts[0].isEmpty()) return
        trackWishes[C.TRACK_TYPE_AUDIO] = TrackWish(
            parts[0], parts[1].ifEmpty { null }, parts[2].toIntOrNull() ?: 0, false, parts[3].toIntOrNull() ?: 0,
        )
        reapplyWishes = true
    }

    /** Subtitles turned off by hand: off, and off again when this film or episode is resumed. */
    private fun subtitlesOff() {
        keepChoice(subs = ResumeTracks.Subs.Off)
        textOff()
    }

    private fun textOff() {
        trackWishes.remove(C.TRACK_TYPE_TEXT)
        currentEntry()?.let { SavedSubtitles.use(this, it.key, null) }
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    // ---- The sound and subtitles last chosen, put back on a resume (see ResumeTracks) ----

    /**
     * A resume of a film or episode from the add-ons (as its copy left is played again): what was chosen last for it is
     * read now, off the main thread, to be put back once its tracks are in ([applyResumeTracks]). On a thread of its own,
     * not behind the sitting's start-up work on [io]: a link checked while the screen came up is handed over at once,
     * and the first copy then waits for this read ([resumeFileFor]).
     */
    private fun readResumeTracks(s: SourcePlayback) {
        resumeKept = null
        resumeRead = null
        resumePutBack.clear()
        chosenAudio = false
        chosenSubs = false
        if (!ResumeTracks.applies(s.request)) return
        val target = s.request.target
        val store = KeptTracks.of(this, playProfile)
        val read = FutureTask { runCatching { store.read(target.title.kind, target.streamId) }.getOrNull() }
        resumeRead = read
        runCatching {
            thread(name = "FirePlayerResume", isDaemon = true) {
                read.run()
                handler.post {
                    if (isFinishing || source !== s || resumeRead !== read) return@post
                    takeResumeRead(0L)
                    applyResumeTracks()
                }
            }
        }.onFailure { resumeRead = null }
    }

    /**
     * What the resume's read found ([readResumeTracks]) taken into [resumeKept], once it's in: waited for [waitMs] at
     * most (a small settings file), else left for when it comes.
     */
    private fun takeResumeRead(waitMs: Long) {
        val read = resumeRead ?: return
        if (waitMs <= 0L && !read.isDone) return
        val kept = try {
            read.get(waitMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            return
        } catch (e: Exception) {
            null
        }
        resumeRead = null
        resumeKept = kept
        // Chosen by hand in the meantime: that stays.
        dropChosen()
    }

    /**
     * Keeps the sound ([audio]) or subtitles ([subs]) just chosen by hand for this film or episode from the add-ons, for
     * its next resume; what a resume was still to put back of that kind ([resumeKept]) no longer is. [text] marks a
     * subtitle choice that can't be kept (a file handed over with the video).
     */
    private fun keepChoice(
        audio: ResumeTracks.Track? = null,
        subs: ResumeTracks.Subs? = null,
        text: Boolean = subs != null,
    ) {
        if (audio != null) chosenAudio = true
        if (text) {
            chosenSubs = true
            subsChosenFor = currentEntry()?.key
        }
        dropChosen()
        val target = source?.request?.target ?: return
        if (currentEntry()?.storeKey == null || (audio == null && subs == null)) return
        val now = System.currentTimeMillis()
        runCatching { KeptTracks.of(this, playProfile).chose(target.title.kind, target.streamId, audio, subs, now) }
    }

    /** What a resume is still to put back of a kind chosen by hand in this play isn't any more. */
    private fun dropChosen() {
        resumeKept = resumeKept?.let { k -> k.copy(audio = k.audio.takeUnless { chosenAudio }, subs = k.subs.takeUnless { chosenSubs }) }
            ?.takeIf { it.audio != null || it.subs != null }
    }

    /** A track as kept: what it's like (a subtitle named SDH counts as SDH), the copy it's on and its id in it. */
    private fun trackOf(f: Format, entry: Entry, text: Boolean): ResumeTracks.Track {
        val sdh = text && ReferenceCues.hearingImpairedLabel(f.label)
        val roles = f.roleFlags or (if (sdh) C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND else 0)
        return ResumeTracks.Track(f.language, f.label, roles, forcedish(f), f.channelCount, copyOf(entry), f.id)
    }

    /**
     * The copy [entry] is of this play's film or episode: its release ("<info hash>|<file index>") or its add-on's name,
     * never its link. Null for any other video.
     */
    private fun copyOf(entry: Entry): String? {
        val key = entry.storeKey ?: return null
        val id = source?.request?.target?.streamId ?: return null
        return key.substringAfter("vod|$id|", "").ifEmpty { null }
    }

    /**
     * A resume whose subtitles were last a downloaded file not kept for [entry]'s copy (another copy plays): it's kept
     * for this copy too, with the timing found for it on the other, and put in [entry]'s list before the player is built,
     * so it's on from the start ([applyResumeTracks] picks it). Nothing when it's gone.
     */
    private fun resumeFileFor(entry: Entry) {
        // The first copy handed over before the read was in (its link checked while the screen came up, see
        // EarlyOpen.attach): waited for, a moment at most, so the file is in the list as the player is built rather than
        // the video loaded again for it once its tracks are in.
        takeResumeRead(RESUME_READ_WAIT_MS)
        (resumeKept?.subs as? ResumeTracks.Subs.Downloaded)?.let { fileFor(entry, it) }
    }

    /** Downloaded subtitles [subs] in [entry]'s list (added, see [resumeFileFor]); their id there, null once they're gone. */
    private fun fileFor(entry: Entry, subs: ResumeTracks.Subs.Downloaded): String? {
        // Kept for this copy too, with the timing found for them on the copy they were chosen on. Also when already in
        // the list: carried over from a copy that gave way before its tracks were in (playInstead), never kept for this.
        if (SavedSubtitles.alsoFor(this, entry.key, subs.file)) {
            subs.video?.takeIf { it != entry.key }?.let { prefs.copySubtitleTiming(subs.file, it, entry.key) }
        }
        entry.subtitles.firstOrNull { c -> c.id?.let { savedFiles[it] } == subs.file }?.let { return it.id }
        val saved = SavedSubtitles.find(this, subs.file) ?: return null
        val file = File(SavedSubtitles.dir(this), saved.file)
        val config = subtitleConfig(Uri.fromFile(file), null, saved.language ?: subs.language)
        val id = config.id ?: return null
        entry.subtitles += config
        savedFiles[id] = saved.file
        return id
    }

    /**
     * Puts back the sound and subtitles chosen last time ([resumeKept]) once the tracks are in, before the film shows: on
     * the same copy, the very tracks; on another, the closest ([ResumeTracks.match]); subtitles off stay off; a downloaded
     * file comes back while it's kept, else the film's own in its language. What finds nothing keeps today's defaults.
     */
    private fun applyResumeTracks() {
        val kept = resumeKept ?: return
        val p = player ?: return
        if (p.currentTracks.groups.isEmpty()) return
        val entry = currentEntry() ?: return
        resumeKept = null
        val copy = copyOf(entry)
        var audioPicked: Format? = null
        kept.audio?.let { wish ->
            val options = trackOptions(C.TRACK_TYPE_AUDIO)
            val tracks = options.map { trackOf(formatOf(it), entry, text = false) }
            val o = options.getOrNull(ResumeTracks.match(wish, tracks, copy, audio = true)) ?: return@let
            val f = formatOf(o)
            if (!o.selected) selectTrack(o)
            trackWishes[C.TRACK_TYPE_AUDIO] = wishOf(f)
            // As when picked by hand: that language first for as long as the player is open.
            f.language?.let { lang ->
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(lang).build()
            }
            // Not put over by the sound remembered for the film or show (recallAudio), nor matched again (reapplyChoices).
            audioRecalledFor = audioKey(entry)
            resumePutBack.put(C.TRACK_TYPE_AUDIO)
            audioPicked = f
        }
        var subsPut = false
        // Subtitles chosen for it before come back: nothing like last episode's is looked for over them.
        if (kept.subs != null) subsChosenFor = entry.key
        kept.subs?.let { subs ->
            val options = trackOptions(C.TRACK_TYPE_TEXT)
            val embedded = options.filter { !it.external }
            val tracks = embedded.map { trackOf(formatOf(it), entry, text = true) }
            val pick = ResumeTracks.pickSubs(subs, tracks, copy) { name -> SavedSubtitles.find(this, name) != null }
            when (pick) {
                ResumeTracks.SubsPick.Off -> {
                    textOff()
                    subsPut = true
                }
                is ResumeTracks.SubsPick.Embedded -> embedded.getOrNull(pick.index)?.let { o ->
                    val f = formatOf(o)
                    if (!o.selected) selectTrack(o)
                    trackWishes[C.TRACK_TYPE_TEXT] = wishOf(f)
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().apply {
                        f.language?.let { setPreferredTextLanguage(it).setPreferredTextRoleFlags(f.roleFlags) }
                    }.build()
                    // The downloaded subtitles kept for this copy aren't the ones on.
                    if (SavedSubtitles.forVideo(this, entry.key).any { it.on }) SavedSubtitles.use(this, entry.key, null)
                    subsPut = true
                }
                is ResumeTracks.SubsPick.File -> {
                    val o = options.firstOrNull { it.external && savedFileOf(formatOf(it).id) == pick.name }
                    if (o != null) {
                        if (!o.selected) selectTrack(o)
                        trackWishes[C.TRACK_TYPE_TEXT] = wishOf(formatOf(o))
                        SavedSubtitles.use(this, entry.key, pick.name)
                        subsPut = true
                    } else {
                        // Not in this copy's list yet (the choice was read after the player was built): added, which
                        // loads the video again where it is, with the sound just picked; on once its tracks are in.
                        val id = (subs as? ResumeTracks.Subs.Downloaded)?.let { fileFor(entry, it) }
                        if (id != null) {
                            pendingExternalSubId = id
                            pendingAudioId = audioPicked?.id ?: selectedFormat(C.TRACK_TYPE_AUDIO)?.id
                            if (audioPicked != null) reapplyWishes = false
                            // Nor is the file matched over once it's on (held until then, see onTracksChanged).
                            resumePutBack.put(C.TRACK_TYPE_TEXT)
                            captureState()
                            p.setMediaItems(entries.map { mediaItem(it) }, p.currentMediaItemIndex, startPositionMs)
                            p.prepare()
                            return
                        }
                    }
                }
                ResumeTracks.SubsPick.Default -> Unit
            }
        }
        if (subsPut) {
            // The downloaded subtitles last on for this copy aren't put over what was put back, nor is the kind picked
            // before matched again over it (when the sound remembered for the show sets reapplyChoices off just after).
            pendingExternalSubId = null
            resumePutBack.put(C.TRACK_TYPE_TEXT)
        }
        // Matched already: the kind picked by hand before isn't matched again over it.
        if (audioPicked != null || subsPut) reapplyWishes = false
    }

    private fun formatOf(o: TrackOption): Format = o.group.getTrackFormat(o.trackIndex)

    private fun openSubtitlesPanel(from: View) = openPanel("Subtitles", from) {
        val options = trackOptions(C.TRACK_TYPE_TEXT)
        val embedded = options.filter { !it.external }
        // Downloaded ones first, last used first; then the rest.
        val order = currentEntry()?.let { e -> SavedSubtitles.forVideo(this@PlayerActivity, e.key).map { it.file } }.orEmpty()
        val other = options.filter { it.external }.sortedBy { o ->
            val at = order.indexOf(savedFileOf(o.group.getTrackFormat(o.trackIndex).id))
            if (at < 0) Int.MAX_VALUE else at
        }
        val anySelected = options.any { it.selected }
        header("In this video")
        if (embedded.isEmpty()) message("No subtitles inside this video.")
        embedded.forEach { o ->
            row(o.label, checked = o.selected) { chooseTrack(o); handler.postDelayed({ refreshLabels(); refresh() }, 150) }
        }
        row("Off", checked = !anySelected) { subtitlesOff(); handler.postDelayed({ refreshLabels(); refresh() }, 150) }
        header("Other subtitles")
        other.forEach { o ->
            // A downloaded one says which release it was made for; the one on, when it clearly isn't for this video, has
            // the red "Doesn't fit" instead, as under Subtitle delay.
            val file = savedFileOf(o.group.getTrackFormat(o.trackIndex).id)
            val misfit = o.selected && file != null && isMisfit(file)
            row(o.label, if (misfit) null else file?.let { savedRelease(it) }, checked = o.selected, badge = MISFIT_BADGE.takeIf { misfit }) {
                chooseTrack(o)
                handler.postDelayed({ refreshLabels(); refresh() }, 150)
            }
        }
        // Named as the window it opens, over this one (Back comes back here).
        row("Find subtitles") { openFindPanel() }
        spacer(6)
        stepper("Delay", { formatDelay(delays.subtitleUs) }) { dir ->
            delays.subtitleUs += dir * 100_000L
            autoSync.handOff(delays.subtitleUs)
            refreshLabels()
        }
    }

    private fun openSubtitleDelayPanel(from: View) {
        delayPanelOpen = true
        openPanel("Subtitle delay", from, onClosed = { delayPanelOpen = false }) {
            // Drawn again once the arrow is let go: a delay set by hand changes Auto sync's rows under it.
            stepper("Delay", { formatDelay(delays.subtitleUs) }, redrawOnRelease = true) { dir ->
                delays.subtitleUs += dir * 100_000L
                autoSync.handOff(delays.subtitleUs)
                refreshLabels()
            }
            // Right under Delay, in its card, as in Audio delay.
            row("Reset") {
                delays.subtitleUs = 0
                autoSync.handOff(delays.subtitleUs)
                refreshLabels()
                refresh()
            }
            renderAutoSync(this)
            // Which way to press, under the last row, as the notes in the other windows.
            message(boldArrows("Subtitles before the speech: press right (→ +)\n(shows them later)"))
            message(boldArrows("Speech before the subtitles: press left (← −)\n(shows them sooner)"))
        }
    }

    /** [text] with its arrows and + / − in bold, so they stand out in a note. */
    private fun boldArrows(text: String): CharSequence = android.text.SpannableString(text).apply {
        Regex("[←→+−]").findAll(text).forEach {
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), it.range.first, it.range.last + 1, 0)
        }
    }

    /**
     * Auto sync in the Subtitle delay window: its state as a badge, like the ones in Settings. "Processing" (gray) while
     * it looks; "Matched in 3 s" (lighter blue) once a delay it's sure of is in use and being confirmed; "Synced in 3 s"
     * (blue) once it's confirmed; "Rechecking" (lighter blue) after Check sync until it's checked; "Off", "Not synced"
     * (gray); "Doesn't fit" (red) when the file clearly isn't for this video, with why under it. Then Check sync and Undo
     * last sync. Pressing the badge's row turns it on or off: off, nothing moves the delay any more and it stays as it is.
     */
    private fun renderAutoSync(panel: SidePanel) = with(panel) {
        val downloaded = autoSync.file != null
        val (badge, style) = when {
            !prefs.autoSync -> "Off" to Rows.Badge.INACTIVE
            !downloaded -> "Off" to Rows.Badge.INACTIVE
            // Clearly not for this video: said first, whatever lining up made of it.
            autoSync.misfit != null -> MISFIT_BADGE
            else -> {
                // How far the look in hand is towards its next step ("Processing 40%"), while there is one.
                val percent = autoSync.progress.takeIf { it > 0 }?.let { " $it%" }.orEmpty()
                // In use already, being confirmed (the first delay, or the one found after a skip).
                val matched = autoSync.matchedInMs?.let { "Matched in ${AutoSync.tookText(it)}$percent" to Rows.Badge.LIGHT }
                when (autoSync.state) {
                    // How long lining up took, when it was found this time ("Synced in 14 s").
                    AutoSync.State.SYNCED -> when {
                        matched != null -> matched
                        autoSync.rechecking -> "Rechecking$percent" to Rows.Badge.LIGHT
                        else -> (autoSync.syncedInMs?.let { "Synced in ${AutoSync.tookText(it)}" } ?: "Synced") to Rows.Badge.ACTIVE
                    }
                    AutoSync.State.LISTENING -> when {
                        autoSync.rechecking -> "Rechecking$percent" to Rows.Badge.LIGHT
                        else -> matched ?: ("Processing$percent" to Rows.Badge.BUSY)
                    }
                    AutoSync.State.NOT_SYNCED -> "Not synced" to Rows.Badge.INACTIVE
                    AutoSync.State.OFF -> "Off" to Rows.Badge.INACTIVE
                }
            }
        }
        spacer(6)
        // Named as in Settings › Subtitles & audio, where its switch writes the same saved value.
        badgeRow("Auto sync subtitles", badge, style) {
            when {
                !prefs.autoSync -> { prefs.autoSync = true; autoSync.setOn(true); followSubtitle() }
                !downloaded -> {}
                autoSync.state == AutoSync.State.OFF || autoSync.state == AutoSync.State.NOT_SYNCED -> autoSync.turnOn()
                // Off: off in Settings too, the delay as it is; the sound stays ready for turning it on again.
                else -> { prefs.autoSync = false; autoSync.setOn(false) }
            }
            refresh()
        }
        if (downloaded && prefs.autoSync) {
            autoSync.misfit?.let { message(it) }
            // Its value: what the checks made as the film plays last said ("In sync 2m ago").
            row("Check sync", autoSync.checkedText) { autoSync.resync(); refresh() }.asSubRow()
            if (autoSync.undoUs != null) row("Undo last sync") { autoSync.undo(); refresh() }.asSubRow()
            syncWithRow(panel)
        }
    }

    /**
     * "Sync with": what auto sync lines up against, when the film has subtitles of its own. Auto (the best of them,
     * named), each of them with how well it matches the downloaded subtitles, or the audio only (the talking, as for a
     * film without subtitles of its own). Kept for the show.
     */
    private fun syncWithRow(panel: SidePanel) = with(panel) {
        val tracks = autoSync.tracks
        val chosen = autoSync.syncWith()
        if (tracks.isEmpty() && chosen == null) return@with
        val inUse = tracks.firstOrNull { it.info.key == autoSync.trackInUse }
        val auto = when {
            // Just the track: the row's value has room for little more, and the list says how well each matches.
            inUse != null -> "Auto · ${inUse.info.name()}"
            tracks.isNotEmpty() && autoSync.trackInUse == null && autoSync.state != AutoSync.State.LISTENING -> AUTO_AUDIO
            else -> "Auto"
        }
        val keys = listOf<String?>(null) + tracks.map { it.info.key } + AutoSync.SPEECH
        val options = listOf(auto) + tracks.map { "${it.info.name()} · ${it.strength.label}" } + "Audio only"
        // A track chosen before that this film doesn't have: shown as Auto.
        val selected = keys.indexOf(chosen).let { if (it < 0) 0 else it }
        // With Auto on, what it's using now is ticked as well: the track, or Audio only while it listens to the sound.
        val autoPick = when {
            selected != 0 -> null
            inUse != null -> keys.indexOf(inUse.info.key).takeIf { it > 0 }
            auto == AUTO_AUDIO -> keys.lastIndex
            else -> null
        }
        choice("Sync with", options, selected, alsoChecked = autoPick) { i -> autoSync.chooseSyncWith(keys[i]); refreshLabels() }.asSubRow()
    }

    /** Tells auto sync which subtitles are on: a file from Find subtitles, or anything else (left alone). */
    private fun followSubtitle() {
        if (!::autoSync.isInitialized) return
        val entry = entries.getOrNull(player?.currentMediaItemIndex ?: playingIndex)
        val id = selectedFormat(C.TRACK_TYPE_TEXT)?.id
        val config = if (id == null || entry == null) null else entry.subtitles.firstOrNull { c ->
            val cid = c.id ?: return@firstOrNull false
            id == cid || id.endsWith(":$cid")
        }
        val path = config?.uri?.takeIf { it.scheme == "file" }?.path
        val file = path?.let { File(it) }?.takeIf { it.parentFile == downloadDir() && it.isFile }
        // Which release they were made for (subtitles from the same source start from the last episode's delay).
        val saved = if (file == null || entry == null) null else SavedSubtitles.forVideo(this, entry.key).firstOrNull { it.file == file.name }
        autoSync.follow(file, entry?.key, saved?.release, saved?.language)
        // What's on now, and since when: an episode counts as watched with it after a while (LikeLast).
        val subs = entry?.let { "${it.key}|${file?.name}" }
        if (subs != likeLastSubs) {
            likeLastSubs = subs
            likeLastSubsAt = SystemClock.elapsedRealtime()
        }
        // (Only when they differ: a fresh list starts the files' checks over.)
        val others = if (file == null || entry == null) emptyList() else otherFilesFor(entry, file, saved?.language)
        if (others != autoSync.otherFiles) autoSync.otherFiles = others
    }

    // Files switched away from because another fit the talking (video key, file name): not tried again in this session.
    private val gaveWay = HashSet<Pair<String, String>>()

    /**
     * The other files downloaded for this video, to be tried against the same talking as [file] while it isn't sure:
     * the same language, most recently used first. None for a 4K film (no memory spent besides it).
     */
    private fun otherFilesFor(entry: Entry, file: File, language: String?): List<File> {
        if ((player?.videoFormat?.height ?: 0) > 1_100) return emptyList()
        return SavedSubtitles.forVideo(this, entry.key)
            .filter { it.file != file.name && (entry.key to it.file) !in gaveWay && (language == null || it.language == null || it.language == language) }
            .sortedByDescending { it.lastUsed }
            .map { File(downloadDir(), it.file) }
            .filter { it.isFile }
            .take(OtherFiles.MAX)
    }

    // Videos a file was fetched for quietly ([fetchAnotherFile]): one each per session.
    private val fetchedFor = HashSet<String>()

    /**
     * Downloads the best search result not saved yet for this video, kept but not put on, and offers it to auto sync to try
     * against the talking. Only after a search here (its results), not for a 4K film, once per video.
     */
    private fun fetchAnotherFile() {
        val entry = currentEntry() ?: return
        val file = autoSync.file ?: return
        if ((player?.videoFormat?.height ?: 0) > 1_100 || entry.key in fetchedFor) return
        // Only results Find subtitles got for this video (they stay from the last one searched until it's opened again).
        if (findFor != entry.key) return
        val saved = SavedSubtitles.forVideo(this, entry.key)
        val language = saved.firstOrNull { it.file == file.name }?.language
        // Results for another episode (the search's season or episode changed) aren't this one's.
        val ep = guideEpisode(entry)
        val next = findResults.firstOrNull { r ->
            saved.none { it.fileId == r.result.fileId } && (language == null || r.result.language == language) &&
                (ep == null || r.result.season <= 0 || (r.result.season == ep.season && r.result.number == ep.number))
        } ?: return
        // Once a video, counted only when there's a file to fetch: an ask with nothing to fetch doesn't use up the try.
        fetchedFor += entry.key
        val r = next.result
        val dir = downloadDir().apply { mkdirs() }
        io.execute {
            val got = runCatching {
                openSubtitles.download(r, dir).also { SubtitleRanker.stretch(it, next.stretch) }.let { got ->
                    val named = File(dir, "${r.fileId}-${got.name}")
                    if (got.name.startsWith("${r.fileId}-") || !got.renameTo(named)) got else named
                }
            }.getOrNull() ?: return@execute
            handler.post {
                if (isFinishing || player == null || currentEntry()?.key != entry.key) return@post
                SavedSubtitles.add(this, entry.key, got, r.language, r.release, r.fileId, on = false, uploader = r.uploader)
                val current = autoSync.file ?: return@post
                val others = otherFilesFor(entry, current, language)
                if (others != autoSync.otherFiles) autoSync.otherFiles = others
            }
        }
    }

    private fun switchToFitting(f: File, delayMs: Long) {
        if (isFinishing || player == null) return
        val entry = currentEntry() ?: return
        val s = SavedSubtitles.forVideo(this, entry.key).firstOrNull { it.file == f.name } ?: return
        autoSync.file?.let { gaveWay += entry.key to it.name }
        autoSync.startWith(f, delayMs)
        useSaved(entry, s, quietly = true)
        // Named by their release group when the file has one ("Switched to Downloaded subtitles" read oddly on the TV).
        val group = savedRelease(s.file)?.takeIf { it != "Downloaded" }
        showNotice(if (group != null) "Switched to $group subtitles: they fit the talking" else "Switched to another downloaded file: it fits the talking", 4_000)
    }

    // ---------------------------------------------------------------------
    // Subtitles like last episode's (LikeLast)

    /** The show ("tmdb:ID", auto sync's key for it) and this episode, when its guide is sure of it (not a joined one). */
    private fun likeLastEpisode(entry: Entry): Pair<String, ShowGuide.Ep>? {
        val g = guide?.takeIf { it.tmdbId > 0 } ?: return null
        val ep = guideEpisode(entry)?.takeIf { it.match == ShowGuide.Match.SURE && !it.joined } ?: return null
        return "tmdb:${g.tmdbId}" to ep
    }

    /**
     * The last episode watched of [entry]'s show, when this episode's file like its subtitles is wanted ([LikeLast.whyNot]:
     * a downloaded file was last on, lined up, in another episode). Null otherwise, and [whyNot] is told why when last
     * episode had a downloaded file.
     */
    private fun likeLastNow(entry: Entry, whyNot: ((String) -> Unit)? = null): LikeLast.Last? {
        val (show, ep) = likeLastEpisode(entry) ?: return null
        val last = LikeLast.Last.decode(prefs.likeLast(show)) ?: return null
        val why = LikeLast.whyNot(last, ep.season, ep.number) ?: return last
        // Without a downloaded file last time, there's nothing to say: that's most episodes.
        if (last.downloaded) whyNot?.invoke(why)
        return null
    }

    /**
     * Keeps for the show what this episode has on, for its next episode: a downloaded file (whether auto sync lined it
     * up, and from what delay) or not. From auto sync lining one up, and from the play tick once the subtitles on have
     * been for [LIKE_LAST_WATCHED_MS].
     */
    private fun noteLikeLast() {
        val entry = currentEntry() ?: return
        val (show, ep) = likeLastEpisode(entry) ?: return
        val file = autoSync.file
        // Only once what's on was followed for this very video: not a moment into the next one, with the last one's still.
        if (likeLastSubs != "${entry.key}|${file?.name}") return
        val saved = file?.let { f -> SavedSubtitles.forVideo(this, entry.key).firstOrNull { it.file == f.name } }
        val last = if (saved != null) {
            val start = autoSync.syncedStartMs()
            LikeLast.Last(ep.season, ep.number, true, start != null, saved.language, saved.release, saved.uploader, start ?: 0L,
                LikeLast.formatOf(saved.file))
        } else {
            LikeLast.Last.none(ep.season, ep.number)
        }
        val text = last.encode()
        if (prefs.likeLast(show) == text) return
        prefs.saveLikeLast(show, text)
        android.util.Log.i(LIKE_LAST_TAG, "like last episode's: S${ep.season} E${ep.number} kept for the show, " + when {
            saved == null -> "no downloaded subtitles"
            last.synced -> "${saved.release}, lined up at ${SyncMatcher.formatShift(last.delayMs)}"
            else -> "${saved.release}, not lined up"
        })
    }

    /**
     * At an episode's start, once its tracks and the show's guide are in (and a resume's own subtitles are back): when
     * subtitles like last episode's are wanted ([likeLastNow]), this episode's results are asked for, and the one of the
     * same kind, first in Find subtitles, is offered (Ask) or put on (Automatically). Once a video; never over subtitles
     * chosen for it.
     */
    private fun checkLikeLast() {
        val entry = currentEntry() ?: return
        if (likeLastFor == entry.key) return
        val p = player ?: return
        if (p.currentTracks.groups.isEmpty() || resumeKept != null || resumeRead != null) return
        val found = likeLastEpisode(entry)
        if (found == null) {
            // The show's guide is in, but which episode this is isn't sure: said once (nothing can be looked for).
            if (guide?.takeIf { it.tmdbId > 0 } != null && likeLastUnsureFor != entry.key) {
                likeLastUnsureFor = entry.key
                android.util.Log.i(LIKE_LAST_TAG, "like last episode's: not looked for, this episode's match on TMDB isn't sure")
            }
            return
        }
        val (show, ep) = found
        likeLastFor = entry.key
        val mode = LikeLast.Mode.of(prefs.likeLastMode)
        // Why nothing is looked for, when last episode had a downloaded file on (else there's nothing to say).
        fun stop(why: String) {
            if (LikeLast.Last.decode(prefs.likeLast(show))?.downloaded == true) android.util.Log.i(LIKE_LAST_TAG, "like last episode's: not looked for, $why")
        }
        when {
            mode == LikeLast.Mode.OFF -> return stop("it's Off in Settings")
            !openSubtitles.isConfigured -> return stop("no OpenSubtitles key in Settings")
            entry.key in likeLastDone -> return stop("done for this episode already")
            subsChosenFor == entry.key -> return stop("subtitles were chosen for this episode before")
            autoSync.file != null -> return stop("a downloaded file is on already")
        }
        val last = likeLastNow(entry) { why -> android.util.Log.i(LIKE_LAST_TAG, "like last episode's: not looked for, $why") } ?: return
        // Asked about this episode already (Not now, or no answer): not again when it's played on. Find subtitles still
        // has the file first.
        if (mode == LikeLast.Mode.ASK && prefs.likeLastAsked(show) == "${ep.season}/${ep.number}") {
            android.util.Log.i(LIKE_LAST_TAG, "like last episode's: asked about this episode before")
            return
        }
        setUpFind(entry)
        // The results in last episode's file's language (shown so in Find subtitles).
        last.language?.lowercase()?.substringBefore('-')?.takeIf { it in SEARCH_LANGUAGES }?.let { findLanguage = it }
        android.util.Log.i(LIKE_LAST_TAG, "like last episode's: looking for one like ${last.release}" +
            (last.uploader?.let { " by $it" } ?: "") + " (${mode.label.lowercase()})")
        // One may be put on in a moment: auto sync reads the film's own subtitles meanwhile, so it lines up at once.
        autoSync.expectFile(last.language)
        runSearch(entry) { found -> likeLastFound(entry, found) }
    }

    /** This episode's results are in: the one like last episode's (first, if there is one) is offered or put on. */
    private fun likeLastFound(entry: Entry, found: List<SubtitleRanker.Ranked>) {
        if (isFinishing || player == null || currentEntry()?.key != entry.key) return
        val top = found.firstOrNull()?.takeIf { it.like != null }
        if (top == null) {
            // With none at all, what the search said (it failed, or found nothing in that language); never a link.
            val why = if (found.isEmpty()) findStatus?.replace(Regex("\\S+://\\S+"), "a link") ?: "no results" else null
            // What kept each out, so a show where nothing is ever picked can be told apart.
            val each = if (why != null) "" else likeLastNow(entry)?.let { l -> likeLastEpisode(entry)?.let { (_, ep) ->
                " (${LikeLast.whyNone(found.map { it.result }, l, ep.season, ep.number)})" } }.orEmpty()
            android.util.Log.i(LIKE_LAST_TAG, "like last episode's: " +
                if (why != null) "nothing to offer: $why" else "none of the ${found.size} results is of the same kind$each")
            return
        }
        val like = top.like!!
        android.util.Log.i(LIKE_LAST_TAG, "like last episode's: ${top.result.release} (same ${like.how.name.lowercase()}: ${like.shown}), first in Find subtitles")
        // Meanwhile chosen by hand.
        if (subsChosenFor == entry.key || autoSync.file != null) return
        when (LikeLast.Mode.of(prefs.likeLastMode)) {
            LikeLast.Mode.ASK -> askLikeLast(entry, top)
            LikeLast.Mode.AUTO -> {
                likeLastDone += entry.key
                putOnLikeLast(entry, top)
            }
            LikeLast.Mode.OFF -> Unit
        }
    }

    /**
     * Puts the file like last episode's on, last episode's delay in at once: the copy kept for this video when that very
     * file was downloaded for it before (no download spent), else downloaded.
     */
    private fun putOnLikeLast(entry: Entry, top: SubtitleRanker.Ranked) {
        val saved = SavedSubtitles.forVideo(this, entry.key).firstOrNull { it.fileId == top.result.fileId }
        val file = saved?.let { File(downloadDir(), it.file) }?.takeIf { it.isFile }
        if (saved == null || file == null) {
            downloadSubtitle(top, auto = true)
            return
        }
        // Last episode's delay only for a file of the same pack (timed alike) that auto sync lined up; else found afresh.
        val delay = top.like?.let { pick -> likeLastNow(entry)?.let { LikeLast.startDelay(it, pick) } }
        delay?.let { autoSync.startWith(file, it, lastEpisode = true) }
        useSaved(entry, saved, quietly = true)
        android.util.Log.i(LIKE_LAST_TAG, "like last episode's: the copy kept for it is on" + (delay?.let { ", last episode's delay ${SyncMatcher.formatShift(it)} in" } ?: ""))
        showNotice("Subtitles like last episode's" + (top.like?.shown?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""), 3_000)
    }

    /**
     * Ask: a small window beside the film (it plays on) offers the file like last episode's, before anything is
     * downloaded: Put them on, Always (and Automatically from now on), or Not now. Untouched, it goes by itself after
     * [LIKE_LAST_ASK_MS]; the file stays first in Find subtitles. Waits a little while another window or question is up.
     */
    private fun askLikeLast(entry: Entry, top: SubtitleRanker.Ranked, tries: Int = 0) {
        if (isFinishing || player == null || currentEntry()?.key != entry.key) return
        if (subsChosenFor == entry.key || autoSync.file != null || entry.key in likeLastDone) return
        if (windowOpen() || postPlay.visibility == View.VISIBLE || errorBox.visibility == View.VISIBLE) {
            if (tries < LIKE_LAST_ASK_TRIES) handler.postDelayed({ askLikeLast(entry, top, tries + 1) }, 2_000)
            else android.util.Log.i(LIKE_LAST_TAG, "like last episode's: not asked, another window stayed up (it's first in Find subtitles)")
            return
        }
        likeLastDone += entry.key
        val like = top.like ?: return
        likeLastEpisode(entry)?.let { (show, ep) -> prefs.saveLikeLastAsked(show, "${ep.season}/${ep.number}") }
        android.util.Log.i(LIKE_LAST_TAG, "like last episode's: asked")
        if (controlsShown) hideControls()
        likeLastAskOpen = true
        likeLastAskTouched = false
        val ask = ++likeLastAsks
        panel.open("Subtitles", onClose = {
            likeLastAskOpen = false
            screenSubtitles.setPadding(0, 0, 0, 0)
            restartPause()
            if (!controlsShown) {
                focusSink.isFocusable = true
                focusSink.requestFocus()
            }
        }) {
            message("Like last episode's" + (like.shown.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""), accent = true)
            message(readableRelease(top.result.release), maxLines = 2)
            row("Put them on") {
                close()
                putOnLikeLast(entry, top)
            }
            row("Always") {
                prefs.likeLastMode = LikeLast.Mode.AUTO.key
                close()
                putOnLikeLast(entry, top)
            }
            row("Not now") {
                android.util.Log.i(LIKE_LAST_TAG, "like last episode's: not now")
                close()
            }
        }
        subtitlesBeside(panel.root.layoutParams.width)
        focusSink.isFocusable = false
        handler.postDelayed({
            if (ask == likeLastAsks && likeLastAskOpen && !likeLastAskTouched && panel.isOpen) {
                android.util.Log.i(LIKE_LAST_TAG, "like last episode's: no answer, the question went")
                panel.close()
            }
        }, LIKE_LAST_ASK_MS)
    }

    /** Where Find subtitles puts the subtitles it downloads. */
    private fun downloadDir() = SavedSubtitles.dir(this)

    private fun openAudioPanel(from: View) = openPanel("Audio", from) {
        val options = trackOptions(C.TRACK_TYPE_AUDIO)
        // Under a heading, as Subtitles' tracks are.
        header("In this video")
        options.forEach { o ->
            row(o.label, checked = o.selected) { chooseTrack(o); handler.postDelayed({ refreshLabels(); refresh() }, 150) }
        }
        if (options.size <= 1) message("No other audio tracks.")
        spacer(6)
        stepper("Delay", { formatDelay(delays.audioUs) }) { dir ->
            delays.audioUs = (delays.audioUs + dir * 50_000L).coerceIn(MIN_AUDIO_DELAY_US, MAX_AUDIO_DELAY_US)
            refreshLabels()
        }
    }

    private fun openAudioDelayPanel(from: View) = openPanel("Audio delay", from) {
        stepper("Delay", { formatDelay(delays.audioUs) }) { dir ->
            delays.audioUs = (delays.audioUs + dir * 50_000L).coerceIn(MIN_AUDIO_DELAY_US, MAX_AUDIO_DELAY_US)
            refreshLabels()
        }
        row("Reset") { delays.audioUs = 0; refreshLabels(); refresh() }
    }

    private fun openStylePanel(from: View) {
        // Changes show on the subtitles as they're made; paused, example text stands in.
        stylePreviewing = true
        showTextCues()
        openPanel("Subtitle style", from, onClosed = {
            stylePreviewing = false
            showTextCues()
        }) {
            settingsPanels.renderSubtitleStyle(
                this,
                onStyleChanged = { applySubtitleStyle(); refreshLabels() },
                onAssChanged = {
                    applySubtitleStyle()
                    // Only ASS/SSA switches between libass and plain text; other subtitles just restyle.
                    // Tracks not known yet (still loading) are checked again in onTracksChanged.
                    if (stylingNeedsRebuild()) rebuildPlayer()
                },
            )
        }
    }

    private fun openDisplayPanel(from: View) = openPanel("Display size", from) {
        DISPLAY_MODES.forEachIndexed { i, name ->
            row(name, checked = i == displayMode) {
                displayMode = i
                prefs.displayMode = i
                applyDisplayMode()
                refreshLabels()
                refresh()
            }
        }
    }

    /**
     * Screen dimmer: the presets (Default, then the customs), then the one on, with its display dimness (the film), glass
     * tint and glass dimness (the Playback glass) set with arrows. Whatever is picked or saved stays on for every video.
     * The rows are shared with full-screen Live TV ([DimmerWindow]).
     */
    private fun openDimPanel(from: View) = openPanel("Screen dimmer", from) {
        DimmerWindow.render(this, this@PlayerActivity, dimmer, applyDim = { applyDim() }, refreshLabels = { refreshLabels() })
    }

    /**
     * Darkens the film by the preset's display dimness, and gives the glass over it the preset's glass tint and glass
     * dimness (Glass look: Playback glass, [GlassShades.apply]). The glass shows a copy of the film taken from under the
     * dimmer, so it's darkened on its own.
     */
    private fun applyDim() {
        val display = dimmer.display()
        dimmerView.alpha = display / 100f
        dimmerView.visibility = if (display == 0) View.GONE else View.VISIBLE
        // Every glass shape reads it as it draws: all drawn again, once, if it changed.
        GlassShades(this).applyTo(this)
    }

    private fun openSleepPanel(from: View) = openPanel("Sleep timer", from) {
        row("Off", checked = sleepEndsAt == 0L && !sleepAtEnd) { setSleep(0); refresh() }
        listOf(15, 30, 45, 60, 90, 120).forEach { min ->
            // The time picked is ticked while it runs, as the choice is in every other window of choices.
            row("$min min", checked = sleepEndsAt > 0 && sleepChosenMin == min) { setSleep(min); refresh() }
        }
        row("End of this video", checked = sleepAtEnd) { setSleep(-1); refresh() }
        if (sleepEndsAt > 0) message("Stops in ${sleepLabel()}.")
    }

    private fun setSleep(minutes: Int) {
        sleepAtEnd = minutes < 0
        player?.pauseAtEndOfMediaItems = sleepAtEnd
        sleepEndsAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else 0L
        sleepChosenMin = if (minutes > 0) minutes else 0
        sleepRemainingMs = 0
        refreshLabels()
    }

    private fun sleepLabel(): String = when {
        sleepAtEnd -> "End"
        sleepEndsAt > 0 -> "${((sleepEndsAt - SystemClock.elapsedRealtime()) / 60_000 + 1).coerceAtLeast(1)} min"
        else -> "Off"
    }

    private fun openSettingsPanel(from: View) {
        val passthrough = prefs.passthrough
        val playNext = prefs.playNextEpisode
        val matchFps = prefs.matchFrameRate
        // Rebuild once the window closes if a playback setting changed.
        settingsOpen = true
        openPanel("Settings", from, onClosed = {
            settingsOpen = false
            if (prefs.passthrough != passthrough) rebuildPlayer()
            // No rebuild for this one: off, the film's next connection is one request; on, the next film's player has two.
            filmRanges?.enabled = prefs.fasterDownloads
            if (prefs.playNextEpisode != playNext) nextEpisodeSwitched()
            // Only when the setting itself changed: matching again would pause the film for nothing.
            if (prefs.matchFrameRate != matchFps) {
                if (prefs.matchFrameRate) {
                    matchedFpsForIndex = -1
                    refusedForIndex = -1
                    rematches = 0
                    matchFrameRate()
                } else {
                    frameRateMatcher.reset()
                }
            }
            refreshLabels()
        }) {
            // VOD FirePlayer Settings (user spec): This episode / film, then the player's own sections. Every other
            // setting is under App › App settings, as on the home screen.
            renderThisTitle()
            settingsPanels.renderPlayerVod(this)
        }
    }

    // ---------------------------------------------------------------------
    // The show's episodes (ShowGuide): names on screen, the Episodes sheet, This episode in Settings, Fix match

    private fun currentEntry(): Entry? = entries.getOrNull(player?.currentMediaItemIndex ?: startIndex)

    /** This episode in the show's guide, when the guide is this show's. */
    private fun guideEpisode(entry: Entry): ShowGuide.Ep? {
        val g = guide ?: return null
        // From Films & Shows: the episode handed over, by its season and number (never by a name or a link).
        if (entry.storeKey != null) return source?.let { PlayerMeta.episode(g, it.request) }
        if (NextEpisode.portal(entry.uri) != g.portal) return null
        return g.episode(NextEpisode.episodeId(entry.uri))
    }

    /** "S2 E3 · Bit by a Dead Bee": the numbers bright, the episode's name beside them. */
    private fun episodeLine(label: String, name: String): CharSequence = SpannableStringBuilder(label).apply {
        setSpan(ForegroundColorSpan(ContextCompat.getColor(this@PlayerActivity, R.color.text)), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (name.isNotEmpty()) append("  ·  ").append(name)
    }

    /** A film's name as put right by hand in Fix match, or null. */
    private fun filmFix(entry: Entry): String? {
        if (entry.info.episode != null || NextEpisode.isEpisodeLink(entry.uri)) return null
        val portal = NextEpisode.portal(entry.uri) ?: return null
        val id = entry.uri.lastPathSegment?.substringBeforeLast('.') ?: return null
        return matchFixes.film(portal, id)
    }

    /** The guide kept from the last time this show played, shown until the look-up makes a fresh one. */
    private fun loadSavedGuide(uri: Uri) {
        val id = NextEpisode.rememberedShowId(this, uri) ?: return
        val key = NextEpisode.showKey(uri, id) ?: return
        val app = applicationContext
        io.execute {
            val saved = ShowGuide.saved(app, key) ?: return@execute
            handler.post {
                if (isFinishing || guide != null || saved.episode(NextEpisode.episodeId(uri)) == null) return@post
                guide = saved
                updateTitle()
                entries.lastOrNull()?.let { lineUpFromGuide(it) }
            }
        }
    }

    /** The provider answered about the show: pairs its episodes with TMDB's, unless that was done already this time. */
    private fun makeGuide(uri: Uri, found: NextEpisode.Found) {
        lastFound = found
        lastFoundUri = uri
        val key = NextEpisode.showKey(uri, found.seriesId) ?: return
        val have = guide
        if (key in guidesMade && have != null && have.key == key && have.episode(NextEpisode.episodeId(uri)) != null) return
        guidesMade += key
        buildGuide(uri, found, key)
    }

    private fun buildGuide(uri: Uri, found: NextEpisode.Found, key: String, then: (() -> Unit)? = null) {
        val portal = NextEpisode.portal(uri) ?: return
        val app = applicationContext
        thread(name = "FirePlayerGuide", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            val made = runCatching { ShowGuide.build(app, key, portal, found, tmdb, matchFixes, bookShowTmdb(uri, found.seriesId)) }
                .onFailure { android.util.Log.w("FirePlayerGuide", "Couldn't make the show's guide (${SafeLog.kinds(it)})") }
                .getOrNull()
            handler.post {
                if (isFinishing || made == null) return@post
                guide = made
                updateTitle()
                entries.lastOrNull()?.let { lineUpFromGuide(it) }
                showGuideInSheet()
                noteEpisodeLength()
                if (panel.isOpen && settingsOpen) panel.refresh()
                then?.invoke()
            }
        }
    }

    /**
     * Notes how long this episode really is, for a provider that doesn't say: a season of half-hours joined from TMDB's
     * short episodes is told by it (see [JoinedEpisodes]). The first time it's known for the season, the guide is
     * made again with it.
     */
    private fun noteEpisodeLength() {
        val g = guide ?: return
        val entry = currentEntry() ?: return
        val ep = guideEpisode(entry) ?: return
        val ms = player?.duration ?: return
        if (ms <= 0 || ms == androidx.media3.common.C.TIME_UNSET) return
        if (ShowGuide.noteLength(applicationContext, g.key, ep.providerSeason, (ms / 60_000L).toInt()) && g.tmdbId > 0) rebuildFromFix()
    }

    /** Subtitles would show through the episode cards; they step aside while the sheet is up. */
    /** How see-through the subtitles should be: 0 while the episodes sheet or a skip's preview is over them. */
    private var subtitlesAlpha = 1f

    private fun fadeSubtitles(shown: Boolean) {
        val alpha = if (shown) 1f else 0f
        subtitlesAlpha = alpha
        screenSubtitles.animate().alpha(alpha).setDuration(150).start()
        frameSubtitles.animate().alpha(alpha).setDuration(150).start()
    }

    private fun openEpisodes() {
        hideControls()
        fadeSubtitles(false)
        episodesSheet.open("Looking up this show's episodes…")
        val entry = currentEntry() ?: return
        if (guideEpisode(entry) != null) {
            showGuideInSheet()
            return
        }
        if (entry.storeKey != null) {
            // From Films & Shows: the show's episodes come with its details (onVodDetails shows them as they arrive).
            val d = vodDetails
            if (d != null && d.episodes.isEmpty()) episodesSheet.fail("This show's episodes couldn't be read just now.")
            else if (d != null) episodesSheet.fail("This episode isn't in the show's list yet.")
            return
        }
        // Not known yet: asked for now, without waiting for the film to be well ahead.
        lookupWantedAt = 0L
        if (!lookupInFlight) {
            nextLookedUpFor = null
            startNextEpisodeLookup()
        }
        if (!lookupInFlight && guide == null) {
            episodesSheet.fail(NextEpisode.status ?: "Couldn't get this show's episodes from your provider.")
        }
    }

    private fun showGuideInSheet() {
        val g = guide ?: return
        if (!episodesSheet.isOpen) return
        val entry = currentEntry() ?: return
        val here = guideEpisode(entry) ?: return
        val playing = if (entry.storeKey != null) here.id else NextEpisode.episodeId(entry.uri)
        episodesSheet.show(g, playing) { ep -> watchedShare(entry, ep) }
    }

    /** How far an episode was watched (0 to 1): the one playing by the player, the others by their resume points. */
    private fun watchedShare(current: Entry, ep: ShowGuide.Ep): Float {
        val vod = source?.takeIf { current.storeKey != null }
        if (ep.id == (if (vod != null) PlayerMeta.episodeId(vod.request) else NextEpisode.episodeId(current.uri))) {
            val p = player ?: return 0f
            return if (p.duration > 0) p.currentPosition.toFloat() / p.duration else 0f
        }
        if (vod != null) {
            // From Films & Shows: the library's watched marks and resume points, by the show's id and the numbers.
            val repo = VodRepositories.get(this)
            val episode = vodEpisode(vod, ep)
            return if (repo.isEpisodeWatched(episode)) 1f else PlayerMeta.watchedShare(repo.positionOf(episode))
        }
        val pos = prefs.savedPosition(NextEpisode.episodeUri(current.uri, ep.id, ep.extension).toString())
        val length = ep.runtimeMin * 60_000L
        return if (pos > 0 && length > 0) pos.toFloat() / length else 0f
    }

    /**
     * [ep] of the show playing from Films & Shows, as the library keeps it ("tt…:2:5"): by its own numbers.
     */
    private fun vodEpisode(vod: SourcePlayback, ep: ShowGuide.Ep): app.fireplayer.vod.Episode {
        val ref = PlayerMeta.refOf(ep)
        return app.fireplayer.vod.Episode(app.fireplayer.vod.Episode.idOf(vod.request.target.title.id, ref.season, ref.episode),
            ref.season, ref.episode, ep.name)
    }

    /** Plays another episode of the show, chosen in Episodes: from where it was left, or the start. */
    private fun playEpisode(ep: ShowGuide.Ep) {
        val vod = source
        if (vod != null) {
            // From Films & Shows: a new play of that episode from its own sources, from where it stopped.
            episodesSheet.close()
            if (ep.id == PlayerMeta.episodeId(vod.request)) return
            hideControls()
            hidePostPlay()
            val start = PlayRules.startAt(VodRepositories.get(this).positionOf(vodEpisode(vod, ep)), fromBeginning = false)
            vod.playEpisode(PlayerMeta.refOf(ep), start)
            return
        }
        val p = player ?: return
        val index = p.currentMediaItemIndex
        val current = entries.getOrNull(index) ?: return
        episodesSheet.close()
        if (ep.id == NextEpisode.episodeId(current.uri)) return
        hideControls()
        savePosition()
        hidePostPlay()
        // Whatever was lined up after this one (the next episode) makes way; the look-up runs again from the new one.
        for (i in entries.lastIndex downTo index + 1) {
            entries.removeAt(i)
            p.removeMediaItem(i)
        }
        val raw = ShowEpisodes.title(guide?.searchName ?: current.info.title, ep)
        val entry = Entry(NextEpisode.episodeUri(current.uri, ep.id, ep.extension), raw, null, nextEpisode = true)
        attachSaved(entry, chooseOn = false)
        entries += entry
        p.addMediaItem(mediaItem(entry))
        nextLookedUpFor = null
        p.seekTo(entries.lastIndex, prefs.savedPosition(entry.key))
        p.play()
    }

    // Settings, This episode / This film
    private var settingsOpen = false
    private var thisTitleOpen = false
    private var thisTitleSession = -1

    /** The top of Settings: what this film or episode was matched as, and how to put it right. */
    private fun SidePanel.renderThisTitle() {
        val entry = currentEntry() ?: return
        if (thisTitleSession != session) {
            thisTitleSession = session
            thisTitleOpen = false
        }
        val vod = source?.takeIf { entry.storeKey != null }
        // Simple Mode (user spec): the details and Sources only, as rows of their own; the match and Picture & sound
        // are Advanced Mode's (left out, never changed).
        val simple = prefs.simpleMode
        if (vod != null) {
            // From Films & Shows: the film or episode came with its IMDb id (and season and number), so it is matched;
            // nothing is looked up by name. Fix match puts right what the player shows and asks about it (its name,
            // details, Skip intro and subtitles), kept for the title; the sources still come by the id.
            val ref = vod.request.target.episode
            val ep = guideEpisode(entry)
            header(if (ref != null) "This episode" else "This film")
            if (simple) {
                row(if (ref != null) "Show details" else "Film details") { openDetails(show = ref != null) }
                row("Sources", vod.session.list?.sources?.size?.let { "$it" }) { openSourcesPanel(vod) }
                return
            }
            dropdownRow(PlayerMeta.thisTitleName(vodMeta(vod.request), vodFix), "Matched", Rows.Badge.ACTIVE, thisTitleOpen) {
                thisTitleOpen = !thisTitleOpen
                refresh()
            }
            // The user's order: the matched title (its dropdown holds the source and Fix match), then details, then
            // Picture & sound.
            if (thisTitleOpen) {
                row("Source", vod.addon?.label ?: PlayerMeta.PORTAL) {}.asSubRow()
                if (tmdb.isConfigured) row("Fix match") { openFixVod(show = ref != null) }.asSubRow()
                val named = ep?.takeIf { it.name.isNotEmpty() }?.let { e -> "${e.label} · ${e.name}" }
                message(PlayerMeta.matchNote(vod.request, vodFix, named))
                if (!tmdb.isConfigured) message("Needs a TMDB API key (Statuses, below) to fix this ${if (ref != null) "show" else "film"}'s match.")
            }
            row(if (ref != null) "Show details" else "Film details") { openDetails(show = ref != null) }.asSubRow()
            row("Picture & sound") { openQuality(show = ref != null) }.asSubRow()
            // Every copy the add-ons offer, ranked for this TV: the same window as the title page's Sources.
            row("Sources", vod.session.list?.sources?.size?.let { "$it" }) { openSourcesPanel(vod) }.asSubRow()
            return
        }
        val portal = NextEpisode.portal(entry.uri)
        val episode = findsNextEpisode && NextEpisode.canFind(entry.uri)
        if (episode && simple) {
            // Simple Mode: Show details once the show is matched with TMDB; nothing while it's looked up.
            val g = guide ?: return
            if (guideEpisode(entry) == null || !tmdb.isConfigured || g.tmdbId <= 0) return
            header("This episode")
            row("Show details") { openDetails(show = true) }
        } else if (episode) {
            header("This episode")
            val g = guide
            val ep = guideEpisode(entry)
            if (g == null || ep == null) {
                row("Looking up this episode…", enabled = false) {}
                return
            }
            val (badge, style) = when {
                !tmdb.isConfigured -> "No TMDB key" to Rows.Badge.INACTIVE
                ep.match == ShowGuide.Match.SURE -> "Matched" to Rows.Badge.ACTIVE
                ep.match == ShowGuide.Match.UNSURE -> "Unsure" to Rows.Badge.INACTIVE
                else -> "Not found" to Rows.Badge.INACTIVE
            }
            dropdownRow("${g.searchName} · ${ep.label}", badge, style, thisTitleOpen) {
                thisTitleOpen = !thisTitleOpen
                refresh()
            }
            if (thisTitleOpen) episodeMatchRows(g, ep, portal)
            if (tmdb.isConfigured && g.tmdbId > 0) row("Show details") { openDetails(show = true) }.asSubRow()
            row("Picture & sound") { openQuality(show = true) }.asSubRow()
        } else if (portal != null && entry.info.episode == null && simple) {
            if (!tmdb.isConfigured) return
            header("This film")
            row("Film details") { openDetails(show = false) }
        } else if (portal != null && entry.info.episode == null) {
            header("This film")
            val fixed = filmFix(entry)
            val (badge, style) = when {
                fixed != null || entry.english != null -> "Matched" to Rows.Badge.ACTIVE
                else -> "Not matched" to Rows.Badge.INACTIVE
            }
            dropdownRow(fixed ?: entry.info.title, badge, style, thisTitleOpen) {
                thisTitleOpen = !thisTitleOpen
                refresh()
            }
            if (thisTitleOpen) {
                row("Source", portal) {}.asSubRow()
                if (tmdb.isConfigured) row("Fix match") { openFixFilm() }.asSubRow()
                if (!tmdb.isConfigured) message("Needs a TMDB API key (Statuses, below) to fix this film's name.")
            }
            if (tmdb.isConfigured) row("Film details") { openDetails(show = false) }.asSubRow()
            row("Picture & sound") { openQuality(show = false) }.asSubRow()
        }
    }

    /** Inside This episode's dropdown (a playlist's episode): its source, and how its match can be confirmed or fixed. */
    private fun SidePanel.episodeMatchRows(g: ShowGuide, ep: ShowGuide.Ep, portal: String?) {
            val why = when {
                !tmdb.isConfigured -> "Needs a TMDB API key (Statuses, below) to match episodes with TMDB's names and numbers."
                ep.why != null && ep.joined -> ep.why + " TMDB's: " + ep.parts.joinToString(" and ") { "S${it.season} E${it.number}" } + "."
                ep.why != null -> ep.why.orEmpty()
                ep.match == ShowGuide.Match.NONE -> "TMDB doesn't know this show by your provider's name. Fix match finds it."
                ep.joined -> "Two of TMDB's episodes in one: " + ep.parts.joinToString(" and ") { "S${it.season} E${it.number} · ${it.name}" } + "."
                ep.name.isNotEmpty() -> "Matched on TMDB: ${ep.label} · ${ep.name}."
                else -> "Matched on TMDB."
            }
            if (ep.match == ShowGuide.Match.UNSURE) row("Looks right") {
                matchFixes.confirm(g.key, ep.id)
                rebuildFromFix()
                refresh()
            }.asSubRow()
            if (portal != null) row("Source", portal) {}.asSubRow()
            if (tmdb.isConfigured) row("Fix match") { openFixShow() }.asSubRow()
            // Why it was matched so, under the card, so the card stays whole.
            message(why)
    }

    // Show details / Film details: TMDB's cover and story for the video they were asked for.
    private var aboutFor: String? = null
    private var about: Tmdb.About? = null
    private var aboutStatus: String? = null

    private fun openDetails(show: Boolean) {
        val entry = currentEntry() ?: return
        if (entry.storeKey != null && source != null && vodFix == null) {
            // From Films & Shows: what the title page loaded, at once (onVodDetails fills it in if it's still coming).
            // Put right by hand: TMDB's for the title as fixed, below.
            aboutFor = entry.key
            about = vodDetails?.let { PlayerMeta.about(it) }
            aboutStatus = if (about == null) LOADING else null
        } else if (aboutFor != entry.key || (about == null && aboutStatus != LOADING)) {
            aboutFor = entry.key
            about = null
            aboutStatus = LOADING
            loadAbout(entry, show)
        }
        // Over Settings, as every window opened from a row is: Back comes back to it.
        panel.openSub(if (show) "Show details" else "Film details") {
            val a = about
            if (a == null) message(aboutStatus ?: LOADING)
            else details(a, if (show) guideEpisode(entry) else null,
                if (entry.storeKey != null) source?.addon?.label ?: PlayerMeta.PORTAL else NextEpisode.portal(entry.uri))
        }
    }

    /**
     * Picture & sound: at the top, the best copy (a blue button to switch to it from here, or gray when this is it);
     * then what the copy playing is made of; then every copy the provider lists. The button is the first thing focused,
     * so the window opens at its top.
     */
    private fun openQuality(show: Boolean) {
        val entry = currentEntry() ?: return
        source?.let { s ->
            // From the add-ons: Next source (one press, at the current position) and Sources instead of copies.
            panel.openSub("Picture & sound") {
                sourceRows(s)
                pictureAndSound()
            }
            return
        }
        if (copiesFor != entry.key) loadCopies(entry, show)
        panel.openSub("Picture & sound") {
            val v = copyVerdict()
            bestButton(v)
            pictureAndSound()
            copies(show, v)
        }
    }

    /** The film's average data rate, its size over its running time, in bits a second; 0 until both are known. */
    private fun filmAverageBps(): Long {
        val p = player ?: return 0L
        val size = RedirectMemoryDataSource.fileSize(p.currentMediaItem?.localConfiguration?.uri?.toString())
        val seconds = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.div(1000) ?: 0L
        return if (size > 0 && seconds > 0) size * 8 / seconds else 0L
    }

    /** The picture and sound playing, as the file declares them, with the data rates counted as it loads. */
    private fun playingSpec(): MediaSpec? {
        val p = player ?: return null
        val video = selectedFormat(C.TRACK_TYPE_VIDEO)
        val audio = selectedFormat(C.TRACK_TYPE_AUDIO)
        if (video == null && audio == null) return null
        val link = p.currentMediaItem?.localConfiguration?.uri?.toString()
        val rates = embeddedCues.source(link)?.rates
        // What the renderer found of this film's own stream: never the next one's, read ahead in a playlist.
        val facts = PlayFacts.of(link)
        // Dolby Vision profile 7 that this TV plays as its HDR10 base layer is described, and kept, as HDR10.
        val base = MediaSpec.of(video, audio, DvBaseLayer.playedAsBase(video?.sampleMimeType, video?.codecs, DvBaseLayer.tvPlaysBase),
            facts?.decoderMime, facts?.hdr10PlusSeen == true, facts?.hdr10PlusHeld ?: 0)
        val w = p.videoSize.width.takeIf { it > 0 } ?: base.width
        val h = p.videoSize.height.takeIf { it > 0 } ?: base.height
        val videoBps = rates?.bps(video?.id) ?: 0L
        val audioBps = rates?.bps(audio?.id) ?: 0L
        val secs = if (videoBps > 0) rates?.seconds(video?.id) ?: 0L else 0L
        val size = RedirectMemoryDataSource.fileSize(link)
        return base.copy(
            width = w,
            height = h,
            fps = base.fps.takeIf { it > 0 } ?: measuredFps.takeIf { it > 0 } ?: 0f,
            videoBps = if (videoBps > 0) videoBps else base.videoBps,
            videoHow = if (videoBps > 0) MediaSpec.How.MEASURED else base.videoHow,
            audioBps = if (audioBps > 0) audioBps else base.audioBps,
            audioHow = if (audioBps > 0) MediaSpec.How.MEASURED else base.audioHow,
            sizeBytes = size,
            overallBps = filmAverageBps(),
            measuredSecs = secs,
            audioLangs = trackLanguages(C.TRACK_TYPE_AUDIO, inFileOnly = false),
            subLangs = trackLanguages(C.TRACK_TYPE_TEXT, inFileOnly = true),
        )
    }

    /** The languages of the film's tracks of [type] ("en,fr"); for subtitles only those inside the file, not ones added. */
    private fun trackLanguages(type: Int, inFileOnly: Boolean): String {
        val groups = player?.currentTracks?.groups ?: return ""
        val out = LinkedHashSet<String>()
        for (g in groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                if (inFileOnly && f.containerMimeType?.startsWith("video/") != true) continue
                CopyLanguage.code(f.language)?.let { out += it }
            }
        }
        return out.joinToString(",")
    }

    /** Film or show details: what the copy playing is made of, every number with where it came from. */
    private fun SidePanel.pictureAndSound() {
        val spec = playingSpec() ?: return
        val p = player ?: return
        header("This copy")
        val link = p.currentMediaItem?.localConfiguration?.uri?.toString()
        val rates = embeddedCues.source(link)?.rates
        fun over(id: String?): String {
            val secs = rates?.seconds(id) ?: 0
            return if (secs >= 120) "measured, ${secs / 60} min" else "measured, $secs s"
        }
        val video = selectedFormat(C.TRACK_TYPE_VIDEO)
        val audio = selectedFormat(C.TRACK_TYPE_AUDIO)
        val pairs = ArrayList<Pair<String, View>>()
        listOfNotNull(spec.videoCodec, spec.profile, spec.bitDepth.takeIf { it > 0 }?.let { "$it-bit" })
            .joinToString(" · ").ifEmpty { null }?.let { pairs += "Picture" to fact(it) }
        listOfNotNull(
            if (spec.width > 0 && spec.height > 0) "${spec.width}×${spec.height}" else null,
            spec.fps.takeIf { it > 0 }?.let { fpsLabel(it).replace(" FPS", " fps") },
        ).joinToString(" · ").ifEmpty { null }?.let { pairs += "Frame" to fact(it) }
        // On a TV that reports no HDR the Fire TV turns HDR into SDR, and HDR10+ reaches the TV only where Settings › This
        // TV says so: said, so the row doesn't claim what isn't seen.
        pairs += "Range" to fact(spec.rangeLine(hdrScreen(), prefs.hdr10PlusReaches && hdr10PlusGate?.mask == false &&
            PlayFacts.of(link)?.hdr10PlusKept != true))
        // The picture's own rate; while it's measured, the file's average stands in, said as such.
        pairs += "Data" to fact(
            if (spec.videoBps > 0) "${MediaSpec.mbps(spec.videoBps)} · " +
                (if (spec.videoHow == MediaSpec.How.MEASURED) over(video?.id) else "stated by the file")
            else app.fireplayer.player.ArrivalWords.dataMeasuring(spec.overallBps / 1_000_000.0),
        )
        if (spec.bitsPerPixel > 0) pairs += "Per pixel" to fact(String.format(Locale.US, "%.3f bits a frame", spec.bitsPerPixel))
        listOfNotNull(
            spec.audioCodec?.let { if (spec.atmos) "$it Atmos" else it },
            MediaSpec.channelsLabel(spec.channels),
            // AAC under 32 kHz is usually HE-AAC's core rate, half of what's heard: left out rather than misread.
            spec.sampleRate.takeIf { it >= 32_000 || (it > 0 && spec.audioCodec != "AAC") }?.let { "${it / 1000} kHz" },
        ).joinToString(" · ").ifEmpty { null }?.let { pairs += "Sound" to fact(it) }
        if (spec.audioBps > 0) pairs += "Sound data" to fact(
            "${MediaSpec.mbps(spec.audioBps)} · " + (if (spec.audioHow == MediaSpec.How.MEASURED) over(audio?.id) else "stated by the file"),
        )
        if (spec.sizeBytes > 0) pairs += "File" to fact(
            MediaSpec.size(spec.sizeBytes) + (if (spec.overallBps > 0) " · ${MediaSpec.mbps(spec.overallBps)} on average" else ""),
        )
        if (diag.meter.bytes > 0L) {
            // What really arrives: every connection together, over whole seconds of loading flat out, the waits between
            // requests in them (DownloadRate). The whole file comes, every sound track included: that's what it needs.
            val d = diag.download
            val need = spec.overallBps.takeIf { it > 0 } ?: (spec.videoBps + spec.audioBps)
            pairs += "Server" to fact(app.fireplayer.player.ArrivalWords.server(d.sustainedMbps, d.sustainedSeconds, need / 1_000_000.0))
                .also { it.maxLines = 3 }
        }
        droppedFact = null
        droppedLine()?.let { line ->
            // Kept, so countFrames can bring it up to date while the window is open.
            pairs += "Dropped" to fact(line).also {
                it.maxLines = 5
                droppedFact = it
            }
        }
        facts(pairs)
    }

    /**
     * Picture & sound's "Dropped": the last minute's lost frames by kind ([PlaybackDiag]: dropped by Media3 as too late,
     * the frame before shown twice, put on the refresh of the frame before, never decoded), then Media3's own count of
     * dropped frames since the film started. Null before a frame has been shown.
     */
    private fun droppedLine(): String? {
        val c = player?.videoDecoderCounters ?: return null
        c.ensureUpdated()
        val shown = c.renderedOutputBufferCount
        if (shown <= 0) return null
        return "Last minute: ${diag.tally.minuteLine()}\n" +
            "In all: ${c.droppedBufferCount} of ${String.format(Locale.US, "%,d", shown + c.droppedBufferCount)} frames dropped"
    }

    /**
     * The glass has been off screen a few seconds while a film plays on a TV short of memory: the drawing cache's unused
     * pictures go ([GraphicsTrim]). Where Android only lets go of what went unused for half a minute, it's asked again
     * that long after, if the controls and windows stayed away. With no window open, the decoded pictures kept in memory
     * go too (the Episodes sheet's stills, a details window's: up to 12 MB); shown again, they fade back in from the disk
     * cache, as after a minute paused. Freed before Fire OS asks, they don't cost the film's buffer a squeeze.
     */
    private fun trimGraphicsWhenQuiet() {
        if (!GlassLoad.smallRam(this) || player?.isPlaying != true) return
        if (!panel.isOpen && !episodesSheet.isOpen) app.fireplayer.ui.ImageLoader.trim()
        GraphicsTrim.trim(GRAPHICS_TRIM_GAP_MS)
        handler.removeCallbacks(trimStaleGraphics)
        if (GraphicsTrim.staleOnly) handler.postDelayed(trimStaleGraphics, GraphicsTrim.STALE_MS + 1_000L)
    }

    private val trimStaleGraphics = Runnable {
        if (!isFinishing && !controlsShown && !panel.isOpen && !episodesSheet.isOpen && player?.isPlaying == true) GraphicsTrim.trim()
    }

    // The glass's copies and probes when the log line was last written.
    private var glassCopiesLogged = 0
    private var glassProbesLogged = 0

    /**
     * For the FirePlayerDiag line: the glass's copies of the film and cut probes since the last line (0 with the
     * controls and windows away), and how long a stretch is kept behind where the film plays.
     */
    private fun diagNote(): String {
        val b = backdrop
        val copies = (b?.copiesAsked ?: 0) - glassCopiesLogged
        val probes = (b?.probesAsked ?: 0) - glassProbesLogged
        glassCopiesLogged = b?.copiesAsked ?: 0
        glassProbesLogged = b?.probesAsked ?: 0
        // The film's stalls so far, the wait the last one got, and how fast the film arrives against how fast it plays.
        val flow = builtPlayer?.flow?.invoke()
        val arriving = flow?.fillRate?.let { String.format(java.util.Locale.US, "%.2fx", it) } ?: "?"
        return "glass=${if (Glass.on) "on" else "off"} copies=$copies probes=$probes kept=${builtPlayer?.keptBehindMs?.invoke() ?: 0}ms" +
            " stalls=${flow?.stalls ?: 0} stallWait=${flow?.stallWaitMs ?: 0}ms arriving=$arriving"
    }

    /**
     * From [postPlayTick], once a second: the frames shown and lost since the last second ([PlaybackDiag], which also
     * writes its log line every 10 s), added to how the copy playing has played ([CopyHealth]), and Picture & sound's
     * "Dropped" brought up to date while it's open.
     */
    private fun countFrames() {
        val p = player ?: return
        diag.second(p)
        val now = SystemClock.elapsedRealtime()
        // Frames dropped while the film catches up after a jump are the jump's, and while the skip preview loads beside
        // it (or just did) the preview's: not the copy's (as with its waits).
        val jumped = now - jumpedAt < JUMP_WAIT_MS
        val guarded = jumped || previewGuard.covers(now)
        val lost = if (guarded) 0L else diag.tally.addedLost
        // The film's decoder losing frames while the preview decodes beside it (not catching up after a jump): previews
        // stop for it.
        val late = if (jumped) 0L else diag.tally.added(FrameTally.DROPPED) + diag.tally.added(FrameTally.NEVER)
        if (previewGuard.framesDropped(late)) previewOverloaded("dropped frames")
        val shown = diag.tally.addedRendered
        if (lost > 0 || shown > 0) {
            healthFor(p.currentMediaItem?.localConfiguration?.uri)
            // The decoder's share of the frames lost, kept apart for Best for this TV ([CopyHealth.lateFrames]).
            health = health.copy(droppedFrames = health.droppedFrames + lost, renderedFrames = health.renderedFrames + shown,
                lateFrames = health.lateFrames + if (guarded) 0L else late)
        }
        val v = droppedFact ?: return
        if (!v.isAttachedToWindow) droppedFact = null
        else if (panel.isOpen) droppedLine()?.let { v.text = it }
    }

    // What was measured of each copy played, kept so copies can be compared later: by provider and id, no login.
    private val qualitySeen by lazy { getSharedPreferences(QualitySeen.FILE, MODE_PRIVATE) }

    // Copies from elsewhere than a playlist (see Copies.Source), by link: what each is remembered by.
    private val copyKeys = java.util.concurrent.ConcurrentHashMap<String, String>()
    // An episode's file with no index, by link: where 1.0.360 kept what it measured of it (ReleaseKey.earlierKey), read
    // while nothing is kept under its own key yet.
    private val copyEarlier = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** What's kept of the copy at [uri] ([prefix] "h|": how it played), under its key, else where 1.0.360 kept it. */
    private fun keptOf(uri: Uri, prefix: String = ""): String? {
        val key = qualityKey(uri) ?: return null
        return qualitySeen.getString(prefix + key, null)
            ?: copyEarlier[uri.toString()]?.let { qualitySeen.getString(prefix + it, null) }
    }

    private fun qualityKey(uri: Uri): String? {
        copyKeys[uri.toString()]?.let { return it }
        return QualitySeen.providerKey(uri)
    }

    // Beside the add-ons' budget: what this connection was measured to sustain, and each film's answer when it kept buffering.
    private val sourcePrefs by lazy { getSharedPreferences(app.fireplayer.vod.sources.LineRate.FILE, MODE_PRIVATE) }

    /**
     * What a film from the add-ons is seen to arrive at, once measured over enough seconds, whatever was answered about
     * its stalls: kept for the film buffer's sizing ([lineMbpsForBuffer]), newest first, up or down
     * ([app.fireplayer.vod.sources.LineRate.seen]). "Best for this TV" doesn't weigh it: one file's server says nothing
     * of another's ([app.fireplayer.vod.sources.SourceRank]).
     */
    private fun noteLineSpeed() {
        if (source == null || !diagMade.isInitialized()) return
        val d = diag.download
        if (d.sustainedSeconds < app.fireplayer.vod.play.FilmSupply.MIN_SECONDS) return
        app.fireplayer.vod.sources.LineRate.of(sourcePrefs, two = measuredWithTwo()).seen(d.sustainedMbps)
    }

    /** Whether what is measured of this film goes with the two-connection speed ([app.fireplayer.vod.sources.LineRate.forTwo]). */
    private fun measuredWithTwo(): Boolean {
        val ranges = filmRanges
        return app.fireplayer.vod.sources.LineRate.forTwo(ranges != null, prefs.fasterDownloads, ranges?.twoNow == true)
    }

    /** Keeps what was measured of the copy playing, once its picture's data rate has been counted. */
    private fun rememberQuality() {
        noteLineSpeed()
        healthFor(player?.currentMediaItem?.localConfiguration?.uri)
        keepHealth()
        val p = player ?: return
        val uri = p.currentMediaItem?.localConfiguration?.uri ?: return
        val measured = playingSpec()?.takeIf { it.videoHow == MediaSpec.How.MEASURED } ?: return
        val key = qualityKey(uri) ?: run {
            // A copy from the add-ons whose file isn't known (its add-on gave no info hash): said once a copy.
            if (source != null && keptUnknown != uri) {
                keptUnknown = uri
                android.util.Log.i(TAG, "measured not kept: this copy's file isn't known")
            }
            return
        }
        // What this screen found of its HDR10+, kept already (keepHeld), goes with every save after it.
        val spec = hdr10PlusLatch.withHeld(measured, key, uri.toString())
        // Added to what earlier plays measured, once per play: this play's figure replaces its own last one.
        val playKey = "$key@${p.currentMediaItemIndex}"
        val before = if (keptPlay == playKey) keptBefore else keptOf(uri)?.let { MediaSpec.decode(it) }
        if (keptPlay != playKey) {
            keptPlay = playKey
            keptBefore = before
            keptAt = System.currentTimeMillis()
            keptRanks.newPlay(before?.let { app.fireplayer.vod.play.MeasuredRerank.Facts.of(it, healthBefore, keptAt) })
        }
        // The play's date, the same all through it: "✓ played" in Sources, and when it last played here.
        val now = spec.copy(playedAt = keptAt)
        if (!QualitySeen.keep(qualitySeen, key, MediaSpec.encode(MediaSpec.merged(before, now)))) return
        // What this play measured, as it's kept: this title's list ranks again when what ranking reads of the copy
        // changed (its picture's size or HDR, its sound, its exact size or rate, a starved picture, buffering here), not
        // for a save that only moves its date or a rate's decimals. Its row shows the file as measured here and moves
        // where that puts it (a starved picture under every well-fed copy), the Sources window open redraws with it
        // (focus kept on the same copy), and the same file from the other add-on joins its row (SourceMerge), so Next
        // source and Sources don't offer it again as another copy. Only this title's list: the figures are its file's.
        // The copy playing is never changed by it.
        val s = source
        val rank = s != null && keptRanks.kept(app.fireplayer.vod.play.MeasuredRerank.Facts.of(
            MediaSpec.merged(before, now), CopyHealth.decode(keptOf(uri, "h|")), System.currentTimeMillis()))
        // Said as a play first keeps its figures, and at each rank they ask for: the record's key as a fingerprint only.
        if (rank || keptSaid != playKey) {
            keptSaid = playKey
            android.util.Log.i(TAG, "measured kept: key=${app.fireplayer.vod.sources.SourceLog.fp(key)} size=${spec.sizeBytes} " +
                "video=${spec.videoBps} rerank=${if (rank) "y" else "n"}")
        }
        if (s == null || !rank) return
        (Sources.get(this) as? app.fireplayer.vod.sources.DefaultSourcesRepository)?.rerank(s.request.target)
    }

    /**
     * A play found the HDR10+ of the copy of [key] wanting ([why]: [hdr10PlusLatch]): kept with it as it's found, whatever
     * has been measured, once. The copy playing's list ranks again with it (it's HDR10 here from now on); a copy read
     * ahead (the next in a playlist) is only kept. Main thread, off the film's.
     */
    private fun keepHeld(key: String, why: Int) {
        if (!QualitySeen.keepHeld(qualitySeen, key, why)) return
        val playing = player?.currentMediaItem?.localConfiguration?.uri?.let { qualityKey(it) } == key
        val s = source
        val rank = playing && s != null && !isDestroyed && keptRanks.held(why)
        android.util.Log.i(TAG, "HDR10+ finding kept: key=${app.fireplayer.vod.sources.SourceLog.fp(key)} " +
            "why=${MediaSpec.heldWords(why)} playing=${if (playing) "y" else "n"} rerank=${if (rank) "y" else "n"}")
        if (s == null || !rank) return
        (Sources.get(this) as? app.fireplayer.vod.sources.DefaultSourcesRepository)?.rerank(s.request.target)
    }

    /** A title's name as copies of it are matched: letters and digits only, no year ("missionimpossiblefallout"). */
    private fun nameKey(title: String): String =
        title.replace(YEAR_IN_NAME, "").lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /**
     * Copies of [entry]'s title played before, on any playlist, from FirePlayer's own record of everything played: the
     * same TMDB id, or the same name (and year, when both have one); for an episode the same season and number. Blocks.
     */
    private fun playedCopies(entry: Entry, tmdbId: Int): List<Copies.Copy> {
        val title = entry.english?.title ?: entry.info.title
        val name = nameKey(title)
        val year = YEAR_IN_NAME.find(title)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val season = entry.info.season ?: 0
        val episode = entry.info.episode ?: 0
        return ContinueWatching.played(this).mapNotNull { r ->
            val same = (tmdbId > 0 && r.tmdbId == tmdbId) ||
                (name.isNotEmpty() && nameKey(r.title) == name && (year == 0 || r.year == 0 || r.year == year))
            if (!same || r.season != season || r.episode != episode) return@mapNotNull null
            val uri = Uri.parse(r.resume.uri)
            val raw = r.resume.title ?: r.title
            Copies.Copy(raw, uri, measuredQuality(uri), false, NextEpisode.portal(uri).orEmpty(),
                app.fireplayer.titles.Quality.of(raw, null))
        }
    }

    // How the copy playing has played in this play (see CopyHealth), for which link, and since when it's been playing
    // or waiting to load; what earlier plays had made of it.
    private var health = CopyHealth()
    private var healthKey: String? = null
    private var healthBefore: CopyHealth? = null
    // When this play of it began (epoch ms): the date kept with its counters.
    private var healthAt = 0L
    private var watchingSince = 0L
    private var stallSince = 0L
    private var jumpedAt = 0L
    private var readyOnce = false

    /** A new copy came on (or the same again): this play's counters start afresh, after the last one's are kept. */
    private fun healthFor(uri: Uri?): String? {
        val key = uri?.let { qualityKey(it) }
        if (key != healthKey) {
            keepHealth()
            healthKey = key
            healthBefore = uri?.takeIf { key != null }?.let { CopyHealth.decode(keptOf(it, "h|")) }
            healthAt = System.currentTimeMillis()
            health = CopyHealth()
            readyOnce = false
            stallSince = 0
            if (watchingSince > 0) watchingSince = SystemClock.elapsedRealtime()
        }
        return key
    }

    private fun noteWatching(playing: Boolean) {
        healthFor(player?.currentMediaItem?.localConfiguration?.uri)
        val now = SystemClock.elapsedRealtime()
        if (!playing && watchingSince > 0) health = health.copy(watchedMs = health.watchedMs + now - watchingSince)
        watchingSince = if (playing) now else 0
    }

    /** Waits to load once a copy has played, not after a jump or while the player tries again quietly: stalls. */
    private fun noteStall(state: Int) {
        val p = player ?: return
        healthFor(p.currentMediaItem?.localConfiguration?.uri)
        val now = SystemClock.elapsedRealtime()
        when (state) {
            // Nor while the skip preview loads beside it, or just did: that wait is the preview's.
            Player.STATE_BUFFERING ->
                if (readyOnce && p.playWhenReady && now - jumpedAt > JUMP_WAIT_MS && !retryPending && stallSince == 0L &&
                    !previewGuard.covers(now)
                ) stallSince = now
            Player.STATE_READY -> {
                readyOnce = true
                if (stallSince > 0) health = health.copy(stalls = health.stalls + 1, stallMs = health.stallMs + now - stallSince)
                stallSince = 0
            }
            else -> stallSince = 0
        }
    }

    /** This play's counters on top of earlier plays', kept for the copy. */
    private fun keepHealth() {
        val key = healthKey ?: return
        val now = SystemClock.elapsedRealtime()
        val sofar = if (watchingSince > 0) health.copy(watchedMs = health.watchedMs + now - watchingSince) else health
        if (sofar == CopyHealth()) return
        // Dated once per play (as the picture's playedAt): a play with nothing new to keep writes nothing.
        val text = CopyHealth.encode((healthBefore ?: CopyHealth()) + sofar.copy(at = healthAt))
        QualitySeen.keep(qualitySeen, "h|$key", text)
    }

    /** How the copy at [uri] has played, this play included if it's the one playing. */
    private fun healthOf(uri: Uri): CopyHealth? {
        val key = qualityKey(uri) ?: return null
        val kept = CopyHealth.decode(keptOf(uri, "h|"))
        if (key != healthKey) return kept
        val now = SystemClock.elapsedRealtime()
        val sofar = if (watchingSince > 0) health.copy(watchedMs = health.watchedMs + now - watchingSince) else health
        return (healthBefore ?: CopyHealth()) + sofar
    }

    // The play being kept, and what earlier plays had measured of it when it started.
    private var keptPlay: String? = null
    private var keptBefore: MediaSpec? = null
    private var keptAt = 0L
    // Whether this play's measured rate, and the file's size, have been ranked into its title's list (once each a play).
    private val keptRanks = app.fireplayer.vod.play.MeasuredRerank()
    // The play whose keeping the log said, and the copy whose file wasn't known (said once each).
    private var keptSaid: String? = null
    private var keptUnknown: Uri? = null

    /** What was measured of the copy at [uri] when it was played; null if it never was. Any thread. */
    private fun measuredQuality(uri: Uri): MediaSpec? = keptOf(uri)?.let { MediaSpec.decode(it) }

    // Other copies of the title playing, as the provider describes them: for this entry, while it's the one shown; and
    // the language the title was made in (TMDB's), for which sound to look for.
    private var copiesFor: String? = null
    private var copyList: List<Copies.Copy>? = null
    private var copiesStatus: String? = null
    private var copiesOriginal: String? = null

    private fun loadCopies(entry: Entry, show: Boolean) {
        val key = entry.key
        val uri = entry.uri
        val seriesId = if (show) NextEpisode.rememberedShowId(this, uri) else null
        val showTmdb = guide?.tmdbId ?: 0
        copyList = null
        copiesOriginal = null
        if (show && seriesId == null) {
            // Not known yet which show this is: asked again next time.
            copiesFor = null
            copiesStatus = "FirePlayer hasn't found this episode's show yet. Try again in a moment."
            return
        }
        copiesFor = key
        copiesStatus = LOADING
        val title = entry.english?.title ?: filmFix(entry) ?: entry.info.title
        copiesIo.execute {
            val found = runCatching {
                val finder = Copies(book(), headersFromIntent()) { measuredQuality(it) }
                // The title as it's matched here: by hand (Fix match), by the title server, or by a name TMDB confirms.
                // Its copies are every listing with that match, on every playlist, whichever playlist this one is on.
                val titleTmdb = if (show) showTmdb else runCatching { sureFilmTmdb(entry) }.getOrDefault(0)
                val listed = if (show) seriesId?.let { finder.ofEpisode(uri, it, showTmdb) }.orEmpty()
                else finder.ofFilm(uri, titleTmdb, title)
                // Copies from elsewhere than the playlists (see Copies.Source), of the same title.
                val wanted = Copies.Wanted(titleTmdb, nameOnly(title), YEAR_IN_NAME.find(title)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                    entry.info.season.takeIf { show }, entry.info.episode.takeIf { show })
                val elsewhere = Copies.sources.flatMap { source ->
                    runCatching { source.copies(wanted) }.onFailure { android.util.Log.i("FirePlayerCopies", "A source didn't answer: ${it.javaClass.simpleName}") }
                        .getOrDefault(emptyList())
                }.filter { c -> c.uri != uri && listed.none { it.uri == c.uri } }
                elsewhere.forEach { c -> c.key?.let { copyKeys[c.uri.toString()] = it } }
                // Copies played before, from any playlist, that the lists didn't bring.
                val here = qualityKey(uri)
                val listedKeys = (listed + elsewhere).mapNotNull { qualityKey(it.uri) }.toSet()
                val played = playedCopies(entry, if (show) 0 else titleTmdb)
                    .filter { c -> qualityKey(c.uri).let { it != null && it != here && it !in listedKeys } }
                    .distinctBy { qualityKey(it.uri) }
                if (listed.isEmpty() && played.isEmpty() && elsewhere.isEmpty()) emptyList()
                else (listed.ifEmpty { listOf(Copies.Copy(entry.rawTitle.orEmpty(), uri, measuredQuality(uri), true,
                    NextEpisode.portal(uri).orEmpty())) }) + elsewhere + played
            }
            // The film as found just above (a sure match, remembered: not asked for again), never TMDB's nearest guess,
            // whose language would be another film's.
            val original = if (!tmdb.isConfigured) null else runCatching {
                val id = if (show) showTmdb else sureFilmTmdb(entry)
                if (id > 0) tmdb.about(id, show)?.originalLanguage else null
            }.getOrNull()
            handler.post {
                if (isFinishing || copiesFor != key) return@post
                copyList = found.getOrNull()
                copiesOriginal = original
                copiesStatus = when {
                    found.isFailure -> "Couldn't ask the provider just now."
                    copyList.isNullOrEmpty() -> "No other copy of this title on your playlists yet. Copies are found once a title is matched on TMDB, on playlists TiviMate reaches through FirePlayer's title server."
                    else -> null
                }
                // Asked again next time, rather than kept as it went.
                if (found.isFailure) copiesFor = null
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    /** Whether the TV shows HDR, for which copy to recommend. */
    private fun hdrScreen(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
    }.getOrDefault(false)

    /** The copies of the title playing, what's known of each, and which is best: worked out once per drawing of the window. */
    private class CopyView(
        val list: List<Copies.Copy>,
        val specs: List<MediaSpec>,
        val healths: List<CopyHealth?>,
        val current: Int,
        val verdict: CopyRank.Verdict?,
        val wanted: List<String>,
        /** Per copy, how well its sound suits ([CopyLanguage.fit]) and its quality group's rank. */
        val fits: List<Int>,
        val groups: List<Int>,
    )

    private fun copyVerdict(): CopyView? {
        // Only this entry's copies: after the next episode came on with the window open, the old list isn't offered.
        val list = copyList.takeIf { copiesFor != null && copiesFor == currentEntry()?.key }
        if (list.isNullOrEmpty()) return null
        // The copy playing: measured here (with what earlier plays measured of it), unless its file states its rates.
        val playing = playingSpec()
        val playKey = player?.let { pl -> pl.currentMediaItem?.localConfiguration?.uri?.let { qualityKey(it) }?.let { "$it@${pl.currentMediaItemIndex}" } }
        val earlier = if (playKey != null && keptPlay == playKey) keptBefore
            else player?.currentMediaItem?.localConfiguration?.uri?.let { measuredQuality(it) }
        val specs = list.map { c ->
            val s = c.spec
            when {
                !c.current || playing == null -> s ?: MediaSpec()
                s != null && s.videoHow == MediaSpec.How.STATED -> s
                playing.videoHow == MediaSpec.How.MEASURED -> MediaSpec.merged(earlier, playing)
                else -> earlier ?: s ?: playing
            }
        }
        val current = list.indexOfFirst { it.current }
        val healths = list.map { healthOf(it.uri) }
        // The film's own language first (a foreign film is watched with subtitles), English (the viewer's) next;
        // subtitles in the viewer's language only tip a close call.
        val wanted = CopyLanguage.wanted(copiesOriginal, prefs.audioLanguage)
        val fits = list.mapIndexed { i, c -> CopyLanguage.fit(wanted, specs[i].audioLangs, CopyLanguage.tagIn(c.name)) }
        // Only while subtitles are on: then a copy without them in the viewer's language says so
        val subs = if (selectedFormat(C.TRACK_TYPE_TEXT) == null) emptyList()
            else specs.map { CopyLanguage.hasSubs(it.subLangs, prefs.subtitleLanguage.ifEmpty { "en" }) }
        val groups = list.map { Copies.groupRank(it.group) }
        val verdict = if (list.size > 1) {
            CopyRank.rank(specs, current, hdrScreen(), healths, fits, { CopyLanguage.levelName(wanted, it) }, subs, groups)
        } else null
        return CopyView(list, specs, healths, current, verdict, wanted, fits, groups)
    }

    /**
     * The top of Picture & sound: blue when this is the best copy; gray to switch to the best one, going on from here,
     * and while it can't be told. The only place that says which is best, with the reason under it.
     */
    private fun SidePanel.bestButton(v: CopyView?) {
        val best = v?.verdict?.best
        when {
            v == null -> actionRow(if (copiesStatus == LOADING) "Finding other copies…" else "No other copies to compare", null,
                "—", Rows.Badge.INACTIVE) {}
            best == null -> actionRow("Best copy not known yet",
                if (v.list.size > 1) "Play another copy for a minute and FirePlayer measures it." else null, "—", Rows.Badge.INACTIVE) {}
            best == v.current -> actionRow("You're on the best copy", v.verdict!!.reasons.firstOrNull()?.replaceFirstChar { it.uppercase() },
                "Best", Rows.Badge.ACTIVE) {}
            else -> actionRow("Switch to the best copy",
                (v.verdict!!.reasons + v.verdict.tradeOffs.map { "but $it" }).joinToString(" · ").replaceFirstChar { it.uppercase() },
                "Switch", Rows.Badge.INACTIVE) { playCopy(v.list[best]) }
        }
    }

    /** Every copy the provider lists of this title: picture, sound, how it has played; the best one marked "Best". */
    private fun SidePanel.copies(show: Boolean, v: CopyView?) {
        header("Copies")
        if (v == null) {
            message(copiesStatus ?: LOADING)
            return
        }
        val list = v.list
        val best = v.verdict?.best
        fun nameOf(i: Int) = list[i].name.ifBlank { currentEntry()?.info?.title ?: "Copy ${i + 1}" }
        // The one playing, the one recommended, then the others known; copies nothing is known of fold into one row. Each
        // part in the order they'd suit: the sound wanted (the film's own, then English), then the quality group.
        val suits = compareByDescending<Int> { v.fits[it] }.thenByDescending { v.groups[it] }
        val known = list.indices.filter { it == v.current || it == best || v.specs[it].videoBps > 0 || v.specs[it].overallBps > 0 || list[it].spec != null }
            .sortedWith(suits)
        val order = (listOfNotNull(v.current.takeIf { it >= 0 }, best) + known).distinct()
        val unknown = list.indices.filter { it !in order }.sortedWith(suits)
        // With copies from several playlists, each says which it's on.
        val playlists = list.map { it.playlist }.distinct()
        val shortNames = TitleStatus.shortNames(playlists).let { names -> playlists.indices.associate { playlists[it] to names[it] } }
        fun copyRow(i: Int) {
            val c = list[i]
            val sp = v.specs[i]
            val picture = listOfNotNull(
                sp.videoCodec,
                sp.bitDepth.takeIf { it > 8 }?.let { "$it-bit" },
                sp.hdr?.takeIf { it != "SDR" },
                if (sp.width > 0 && sp.height > 0) "${sp.width}×${sp.height}" else null,
                // Too little data for its frame (see CopyRank): said, with the figure.
                if (CopyRank.starved(sp, v.groups[i])) "Starved of data" + (CopyRank.perPixel(sp)?.let { " (${CopyRank.each(it)})" } ?: "") else null,
            ).joinToString(" · ")
            val langs = sp.audioLangs.split(',').mapNotNull { CopyLanguage.code(it) }.distinct()
            val sound = listOfNotNull(
                sp.soundLine(),
                langs.takeIf { it.isNotEmpty() }?.joinToString("/") { CopyLanguage.name(it) },
                v.healths[i]?.summary()?.replaceFirstChar { it.uppercase() },
            ).joinToString(" · ")
            val where = listOfNotNull(
                c.group?.let { "$it group" },
                c.source ?: if (playlists.size > 1) shortNames[c.playlist] else null,
            ).joinToString(" · ")
            val notes = listOf(where, picture, sound).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "Nothing known yet" }
            val rate = when {
                sp.videoBps > 0 -> (if (sp.videoHow == MediaSpec.How.ESTIMATED) "~" else "") + MediaSpec.mbps(sp.videoBps)
                sp.overallBps > 0 -> MediaSpec.mbps(sp.overallBps)
                else -> null
            }
            copyRow(nameOf(i), notes, rate, best = i == best && list.size > 1, playing = c.current) {
                if (!c.current) playCopy(c)
            }
        }
        order.forEach { copyRow(it) }
        if (unknown.isNotEmpty()) {
            val open = isPartOpen("moreCopies")
            dropdownRow("${unknown.size} more ${if (unknown.size == 1) "copy" else "copies"}", null, Rows.Badge.INACTIVE, open) {
                togglePart("moreCopies")
                refresh()
            }
            if (open) unknown.forEach { copyRow(it) }
        }
    }

    /** Plays another copy of this title from where this one is, in place of it. */
    private fun playCopy(copy: Copies.Copy) {
        val p = player ?: return
        val current = entries.getOrNull(p.currentMediaItemIndex) ?: return
        bufferForCopy(known = false)
        playInstead(copy.uri, current.rawTitle, null, p.currentPosition)
    }

    /**
     * Plays [uri] (another copy of this title, or another source from the add-ons with its [storeKey]) from [at], in
     * place of what plays: its subtitles, names and choices come along.
     */
    private fun playInstead(uri: Uri, rawTitle: String?, storeKey: String?, at: Long) {
        val p = player ?: return
        val index = p.currentMediaItemIndex
        val current = entries.getOrNull(index) ?: return
        panel.close()
        hideControls()
        savePosition()
        hidePostPlay()
        for (i in entries.lastIndex downTo index + 1) {
            entries.removeAt(i)
            p.removeMediaItem(i)
        }
        // The same film: its subtitles (handed over or downloaded), names and episode numbers come along.
        val entry = Entry(uri, rawTitle, null, current.subtitles.toMutableList(), nextEpisode = current.nextEpisode, storeKey = storeKey)
        entry.handedSubtitles += current.handedSubtitles
        entry.showName = current.showName
        entry.english = current.english
        entry.englishAsked = current.englishAsked
        entry.real = current.real
        attachSaved(entry, chooseOn = false)
        // A resume whose copy gave way before its tracks were in: what was chosen last is put back on this one.
        resumeFileFor(entry)
        // The same film: the subtitles and sound on now stay on, as the same kind (see reapplyChoices). Left to the new
        // copy's own tracks, its first English subtitles could be a forced or signs-only track, and the screen blank.
        val text = selectedFormat(C.TRACK_TYPE_TEXT)
        for (type in intArrayOf(C.TRACK_TYPE_TEXT, C.TRACK_TYPE_AUDIO)) selectedFormat(type)?.let { trackWishes[type] = wishOf(it) }
        keepTextId = text?.id?.takeIf { it.matches(EXT_ID) }
        // Downloaded subtitles on now come along with what's known of them (language, release) and the timing found
        // for them, so they show at once on this copy, where auto sync goes on listening and corrects them if this copy
        // is timed differently. Before, they were held back and their timing started from nothing.
        savedFileOf(keepTextId)?.let { name ->
            SavedSubtitles.forVideo(this, current.key).firstOrNull { it.file == name }?.let { s ->
                SavedSubtitles.add(this, entry.key, File(SavedSubtitles.dir(this), s.file), s.language, s.release, s.fileId, uploader = s.uploader)
            }
            prefs.copySubtitleTiming(name, current.key, entry.key)
        }
        // A delay set by hand for the old copy's own subtitles: the new copy's have timing of their own.
        if (text != null && keepTextId == null && delays.subtitleUs != 0L) {
            delays.subtitleUs = 0L
            refreshLabels()
        }
        entries += entry
        p.addMediaItem(mediaItem(entry))
        nextLookedUpFor = null
        copiesFor = null
        p.seekTo(entries.lastIndex, at)
        // After a failure the player has stopped: it loads again from here.
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    // ---------------------------------------------------------------------
    // A film or episode from the add-ons (Films & Shows step 3). The logic is SourcePlayback's; these are its hooks.

    /** Starts [request]: the loading screen while the sources are found and the link is checked, then the film. */
    private fun startSourcePlay(request: PlayRequest) {
        val repo = Sources.get(this)
        val now = SystemClock.elapsedRealtime()
        // Timed from OK on the page when that's known (this screen's start otherwise).
        launch = LaunchLog(request.pressedAt.takeIf { it in 1..now } ?: now)
        launchMark(LaunchLog.SCREEN)
        // The link check begun at OK, while this screen came up; none after a restart of the screen (a fresh one then).
        val early = PlayHandoff.takeEarly(sourceToken)
        launchNote = if (early != null) "link check began ${now - early.startedAt} ms before the screen" else ""
        val session = early?.session ?: repo.session(request)
        // The profile the session began in (taken at OK on the page, or now): the play records into its library only.
        playProfile = (session as? app.fireplayer.vod.sources.DefaultSourceSession)?.profile ?: app.fireplayer.profiles.ProfileRules.FIRST
        val library = (repo as? app.fireplayer.vod.sources.DefaultSourcesRepository)?.libraryFor(playProfile) ?: repo.library
        val s = SourcePlayback(request, session, library, MainTicker, sourceHost, early)
        source = s
        vodFix = matchFixes.vodTitle(request.target.title.id)
        buffering.visibility = View.VISIBLE
        bufferingInfo.visibility = View.GONE
        warmDecoders()
        readResumeTracks(s)
        launchMark(LaunchLog.SOURCES)
        s.start()
        // Skip intro's times are asked for now, while the sources are found: ready when the film starts (SkipTimes.warm).
        // A title put right by hand has no IMDb id here: its times are asked once it plays, by TMDB's.
        val shown = vodMeta(request)
        warmSkipTimes(shown.imdbId, shown.season, shown.episode, lastDurationOf(request))
        // What the title page loaded (stored: it comes at once, then again if a fresher copy arrives): the show's
        // episodes for the Episodes sheet and Next episode, and Film details / Show details.
        nextLookup = VodRepositories.get(this).details(request.target.title) { d, _ ->
            if (!isFinishing && source === s) onVodDetails(s, d)
        }
    }

    /**
     * Has Media3's list of the TV's decoders read on a background thread while the link is checked (about a tenth of a
     * second the first time, which the film's start then doesn't spend on the player's own thread).
     */
    private fun warmDecoders() {
        if (decodersWarmed) return
        decodersWarmed = true
        thread(name = "FirePlayerWarm", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            for (mime in WARM_MIMES) runCatching { androidx.media3.exoplayer.mediacodec.MediaCodecUtil.warmDecoderInfoCache(mime, false, false) }
        }
    }

    /** The title's details arrived for a play from Films & Shows (see [vodDetails]). */
    private fun onVodDetails(s: SourcePlayback, d: TitleDetails) {
        vodDetails = d
        val ep = s.request.target.episode
        if (ep != null && d.episodes.isNotEmpty()) {
            val now = System.currentTimeMillis()
            // The episode after this one, for Next episode and the end card.
            if (s.next == null) s.next = PlayRules.nextEpisode(d.episodes, ep, now)?.ref
            s.nextKnown = true
            vodGuide()
        }
        updateTitle()
        // Film details / Show details open on "Loading…" until this (TMDB's, for a title put right by hand).
        if (aboutFor == currentEntry()?.key && about == null && vodFix == null) {
            about = PlayerMeta.about(d)
            aboutStatus = null
        }
        if (panel.isOpen) panel.refresh()
    }

    /**
     * The show's guide from Films & Shows (This episode, Episodes, Next episode's name), from the details the title page
     * loaded.
     */
    private fun vodGuide() {
        val d = vodDetails ?: return
        PlayerMeta.guide(d, System.currentTimeMillis())?.let { g ->
            guide = g
            showGuideInSheet()
        }
    }

    /** The length the film or episode had when it last played here (the library's), 0 when it never did. */
    private fun lastDurationOf(r: PlayRequest): Long {
        val repo = VodRepositories.get(this)
        val ep = r.target.episode
        return runCatching {
            if (ep == null) repo.lastPlayed(r.target.title)?.position?.durationMs
            else repo.positionOf(app.fireplayer.vod.Episode(app.fireplayer.vod.Episode.idOf(r.target.title.id, ep.season, ep.episode), ep.season, ep.episode, ep.name ?: ""))?.durationMs
        }.getOrNull() ?: 0L
    }

    /**
     * Has Skip intro's databases asked about a film or episode before its length is known, so the answer is on disk when
     * the film starts ([SkipTimes.warm]): on the segment worker, never the main thread.
     */
    private fun warmSkipTimes(imdbId: String, season: Int?, episode: Int?, durationMs: Long) {
        if (!prefs.skipIntro || segmentWorker.isShutdown) return
        val app = applicationContext
        runCatching { segmentWorker.execute { SkipTimes.warm(app, imdbId, season, episode, durationMs) } }
    }

    /**
     * What the player shows and asks about for [r]: as put right by hand in Fix match (the title, [vodFix]), else [r]
     * itself. Made once per request and fix (Skip intro asks on every tick).
     */
    private fun vodMeta(r: PlayRequest): PlayRequest {
        val fix = vodFix ?: return r
        val made = vodMetaMade
        if (made != null && vodMetaOf === r && vodMetaFix === fix) return made
        return PlayerMeta.fixed(r, fix).also {
            vodMetaOf = r
            vodMetaFix = fix
            vodMetaMade = it
        }
    }
    private var vodMetaOf: PlayRequest? = null
    private var vodMetaFix: VodFix? = null
    private var vodMetaMade: PlayRequest? = null

    /** How the player names a film or episode from the add-ons, as a video's title is read ("Show S02E05"). */
    private fun vodRawTitle(r: PlayRequest): String = PlayerMeta.rawTitle(r)

    /** What a source's video is kept by: the film or episode and its release, never the link. */
    private fun vodKey(r: PlayRequest, ready: Opened.Ready): String {
        val rel = ready.offer.release ?: ready.source.release
        return "vod|${r.target.streamId}|" + (rel?.let { "${it.infoHash}|${it.fileIdx ?: -1}" } ?: ready.offer.addon.name.lowercase(Locale.ROOT))
    }

    private val sourceHost = object : SourcePlayback.Host {
        override fun showProgress(text: String) {
            if (isFinishing) return
            buffering.visibility = View.VISIBLE
            bufferingInfo.text = text
            bufferingInfo.visibility = View.VISIBLE
        }

        override fun startSource(ready: Opened.Ready, startMs: Long, switching: Boolean) {
            val request = source?.request ?: return
            if (isFinishing || isDestroyed) return
            launchMark(LaunchLog.LINK)
            android.util.Log.i(TAG, app.fireplayer.vod.sources.SourceLog.line(ready))
            val uri = Uri.parse(ready.link.reveal())
            // What was measured of this file is kept by its release (the link changes daily); an episode's file whose
            // index the add-on didn't give, by the episode too (a season pack's episodes share one hash). A torrent of
            // that one file (Torrentio gave it no index) goes on from what 1.0.360 kept of it. A copy whose add-on gave
            // no info hash (MediaFusion's, at times), by its own key: its words for this film or episode (CopyKey).
            val rel = ready.offer.release ?: ready.source.release
            if (rel != null) {
                val episode = request.target.episode
                copyKeys[uri.toString()] = rel.measuredKey(episode)
                val single = rel.fileIdx == null && ready.source.offers.any { o ->
                    app.fireplayer.vod.ReleaseKey.indexesEveryFile(o.addon) && (o.release ?: ready.source.release) == rel
                }
                rel.earlierKey(episode, single)?.let { copyEarlier[uri.toString()] = it }
            } else {
                ready.offer.copyKey?.let { copyKeys[uri.toString()] = it }
            }
            errorBox.visibility = View.GONE
            cannotOpen = false
            bufferingInfo.visibility = View.GONE
            val p = player
            if (switching && p != null && entries.isNotEmpty()) {
                bufferForCopy(known = true)
                playInstead(uri, vodRawTitle(request), vodKey(request, ready), startMs)
                return
            }
            if (p != null) {
                // Its buffer is this one's memory over again (see FilmMemory.plan).
                keepBudgetBytes = builtPlayer?.budgetBytes?.invoke() ?: 0
                releasePlayer()
            }
            entries.clear()
            val entry = Entry(uri, vodRawTitle(request), null, storeKey = vodKey(request, ready))
            entries += entry
            startIndex = 0
            // Explicit either way: FirePlayer's own plays never ask "Resume from?".
            startPositionMs = startMs
            attachSaved(entry, chooseOn = true)
            resumeFileFor(entry)
            // Built now, or at onStart from the memory free then (the old player's budget is kept for this moment only).
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) initPlayer() else keepBudgetBytes = 0
        }

        override fun ask(question: String, choices: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
            if (isFinishing) return
            if (panel.isOpen) panel.close()
            FireDialog.ask(this@PlayerActivity, question, choices, onDismiss = onDismiss)
        }

        override fun stopWith(message: String) {
            if (isFinishing) return
            hideBuffering()
            if (panel.isOpen) panel.close()
            player?.pause()
            // Nor does the end of a refresh-rate switch start it again behind the message.
            cancelSwitchWait()
            pausedForSwitch = false
            updateTitle()
            errorText.text = message
            errorHint.text = "Press Back for Sources"
            errorBox.visibility = View.VISIBLE
            // OK leaves too, as Back does: the title page's Sources lists the rest.
            cannotOpen = true
            updateKeepScreenOn()
            hideControls()
        }

        override fun notice(text: String) {
            if (!isFinishing) showNotice(text, NOTE_MS)
        }

        override fun positionMs(): Long = player?.currentPosition ?: startPositionMs.coerceAtLeast(0L)

        override fun retryAfter(ms: Long) {
            if (player != null) retryQuietly(ms)
        }

        override fun decodeOnDevice() {
            soundOnDevice = true
            rebuildPlayer()
            player?.play()
        }

        override fun reopen(): Boolean {
            val p = player ?: return false
            // Not while something else has the film in hand: a retry, a jump being lined up, a question, the TV switching.
            if (retryPending || seeking || pausedForSwitch || pausedForFreeze || resumeDialogShowing || isFinishing ||
                errorBox.visibility == View.VISIBLE || p.playbackState != Player.STATE_BUFFERING || !p.playWhenReady
            ) return false
            // Stopped and loaded again where it stands: a new connection to the same link. The spinner stays up over it.
            retryPending = true
            shownPercent = 0
            buffering.visibility = View.VISIBLE
            p.stop()
            p.prepare()
            retryPending = false
            return true
        }

        override fun log(text: String) {
            android.util.Log.i(PlaybackDiag.TAG, "recovery $text")
        }

        override fun whenBuffering(): app.fireplayer.vod.play.WhenBuffering =
            app.fireplayer.vod.play.WhenBuffering.named(prefs.whenBuffering)

        override fun supply(): app.fireplayer.vod.play.FilmSupply.Reading? {
            val d = diag.download
            val line = d.sustainedMbps.takeIf { it > 0.0 && d.sustainedSeconds >= app.fireplayer.vod.play.FilmSupply.MIN_SECONDS }
            val rate = builtPlayer?.flow?.invoke()?.fillRate
            return if (line == null && rate == null) null else app.fireplayer.vod.play.FilmSupply.Reading(line, rate)
        }

        override fun stallChoice(): String? {
            val key = source?.request?.target?.key ?: return null
            return sourcePrefs.getString(STALL_CHOICE + key, null)
        }

        override fun rememberStallChoice(choice: String) {
            val key = source?.request?.target?.key ?: return
            sourcePrefs.edit().putString(STALL_CHOICE + key, choice).apply()
        }

        override fun notWhole() {
            // Kept with how the copy played (CopyHealth.notWhole): not picked by itself again, and Sources says why.
            healthFor(player?.currentMediaItem?.localConfiguration?.uri)
            if (health.notWhole == 0) health = health.copy(notWhole = 1)
            keepHealth()
        }

        override fun runtimeMinutes(): Int = source?.request?.let { PlayerMeta.runtimeMinutes(it, vodDetails) } ?: 0

        override fun lineShort(mbps: Double) {
            // Two connections' combined speed is kept apart from one connection's (the film buffer reads its own).
            app.fireplayer.vod.sources.LineRate.of(sourcePrefs, two = measuredWithTwo()).short(mbps)
        }

        override fun playNext(next: PlayRequest) {
            savePosition()
            // Its link check starts now, while the next player's screen comes up.
            val now = SystemClock.elapsedRealtime()
            val launchNext = PlayHandoff.intent(this@PlayerActivity, next.copy(pressedAt = now), Sources.get(this@PlayerActivity), now)
            if (prefs.matchFrameRate) launchNext.putExtra(EXTRA_HANDOFF_MODE, frameRateMatcher.handoffMode())
            startActivity(launchNext)
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    /**
     * Picture & sound's rows for a play from the add-ons: Next source (at the current position), its note the copy it
     * plays ([app.fireplayer.vod.SourceSession.nextPick]) in the Sources window's words, and Sources.
     */
    private fun SidePanel.sourceRows(s: SourcePlayback) {
        val list = s.session.list
        val next = s.session.nextPick()
        val note = if (list == null || next == null) null else
            listOf(PlayRules.mainLine(next, film = SourcesModel.film(list), plan = list.plan), PlayRules.addonsOf(next))
                .filter { t -> t.isNotEmpty() }.joinToString(" · ")
        actionRow("Next source", note, "Next", Rows.Badge.ACTIVE) {
            panel.close()
            hideControls()
            s.nextSource()
        }
        val count = s.session.list?.sources?.size
        row("Sources", count?.let { "$it" }) { openSourcesPanel(s) }
    }

    /**
     * The Sources window over Settings or Picture & sound: OK on a row plays it at the current position (or from the
     * beginning). It knows whether the copy playing plays smoothly, and its server's speed for its Details.
     */
    private fun openSourcesPanel(s: SourcePlayback) {
        // A Continue card's resume asked only its copy's add-on: the others are asked now, not 15 s after the start.
        s.session.widen()
        val sp = sourcesPanel ?: SourcesPanel(this, panel).also { sourcesPanel = it }
        val ep = s.request.target.episode
        val title = if (ep == null) "Sources" else "Sources · S${ep.season} E${ep.episode}"
        // As Picture & sound's Server says it: what arrives against what the whole file needs.
        val server = {
            val d = diag.download
            val need = playingSpec()?.let { it.overallBps.takeIf { b -> b > 0 } ?: (it.videoBps + it.audioBps) } ?: 0L
            if (diag.meter.bytes > 0L) app.fireplayer.player.ArrivalWords.server(d.sustainedMbps, d.sustainedSeconds, need / 1_000_000.0) else null
        }
        sp.open(title, s.session.list, s.session.attempts, playingRow(s), sub = true, smooth = s.smooth, server = server,
            next = s.session::nextPick, move = { src, imax -> Sources.get(this).moveImax(s.request.target, src, imax) }) { picked, beginning ->
            panel.close()
            hideControls()
            // The copy playing (its row at the top): it plays on, unless asked to start from the beginning.
            if (picked.key == playingRow(s) && !beginning) return@open
            s.pick(picked, beginning)
        }
        s.session.setListener { sp.update(s.session.list, s.session.attempts, playingRow(s)) }
        // Which row the Playing line is (the play's list's row of the file playing) and the size it says, once an open.
        val key = playingRow(s)
        val row = s.session.list?.sources?.firstOrNull { it.key == key }
        android.util.Log.i(TAG, "sources: playing row=${app.fireplayer.vod.sources.SourceLog.fp(key)} listed=${if (row != null) "y" else "n"} " +
            "played=${if (row?.measured?.spec != null) "y" else "n"} size=${row?.let { r ->
                PlayRules.sizeWords(app.fireplayer.vod.sources.SourceRank.asPlayedHere(r.facts, r.measured)) } ?: "none"} " +
            "rows=${s.session.list?.sources?.size ?: 0}")
    }

    /** The Sources row of the copy playing: its file's row now ([app.fireplayer.vod.SourceSession.rowKey]: the same file may have merged). */
    private fun playingRow(s: SourcePlayback): String? = s.current?.let { s.session.rowKey(it) }

    /** A subtitle or sound track as a wish (see reapplyChoices): a track labelled forced or signs counts as forced. */
    private fun wishOf(f: Format) = TrackWish(f.language, f.label, f.roleFlags, forcedish(f), f.channelCount)

    private fun forcedish(f: Format) = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || ReferenceCues.forcedLabel(f.label)

    /** A downloaded or handed subtitle file that was on before a copy switch: kept on, by its id, on the new copy. */
    private var keepTextId: String? = null

    private fun loadAbout(entry: Entry, show: Boolean) {
        val key = entry.key
        val showId = guide?.tmdbId ?: 0
        val film = if (show) null else matchFor(entry)?.tmdbId
        // From Films & Shows, put right by hand in Fix match: TMDB's title as fixed.
        val fixed = vodFix?.tmdbId?.takeIf { entry.storeKey != null }
        io.execute {
            val found = runCatching {
                val id = fixed ?: if (show) showId else film ?: filmTmdbId(entry)
                if (id > 0) tmdb.about(id, show) else null
            }
            handler.post {
                if (isFinishing || aboutFor != key) return@post
                about = found.getOrNull()
                aboutStatus = when {
                    found.isFailure -> "Couldn't reach TMDB just now."
                    about == null -> "TMDB has no details for this ${if (show) "show" else "film"}. Fix match finds it."
                    else -> null
                }
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    /**
     * A film's TMDB id where FirePlayer is sure of it: as put right by hand, as the title server matched it, or as TMDB
     * confirms its name (never its nearest guess, which could bring another film's copies). 0 for none. Blocks.
     */
    private fun sureFilmTmdb(entry: Entry): Int {
        if (entry.storeKey != null) return source?.request?.tmdbId ?: 0
        matchFor(entry)?.tmdbId?.takeIf { it > 0 }?.let { return it }
        val server = TitleProxy.serverIn(entry.uri)
        val id = entry.uri.lastPathSegment?.substringBeforeLast('.')?.toIntOrNull()
        if (server != null && id != null) {
            runCatching { book().about(server, TitleBook.Kind.MOVIE, id)?.tmdb }.getOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        if (!tmdb.isConfigured) return 0
        val info = entry.info
        val year = YEAR_IN_NAME.find(info.title)?.groupValues?.get(1)?.toIntOrNull()
        tmdb.cached(info.searchQuery, year, false)?.let { return it.id }
        // Not found the last few days: not asked again every time something wants to know.
        if (tmdb.recentlyMissed(info.searchQuery, year, false)) return 0
        return tmdb.verify(info.searchQuery, year, false)?.id ?: 0
    }

    /** A title without its year: "The Matrix" of "The Matrix (1999)". */
    private fun nameOnly(title: String): String = title.replace(YEAR_IN_NAME, "").trim()

    /** Blocks; on [io]. A film's TMDB id: as the title server matched it, else as TMDB finds its name. 0 for none. */
    private fun filmTmdbId(entry: Entry): Int {
        // From Films & Shows: the id handed over, or none; its name is never searched for.
        if (entry.storeKey != null) return source?.request?.tmdbId ?: 0
        val server = TitleProxy.serverIn(entry.uri)
        val id = entry.uri.lastPathSegment?.substringBeforeLast('.')?.toIntOrNull()
        if (server != null && id != null) {
            runCatching { book().about(server, TitleBook.Kind.MOVIE, id)?.tmdb }.getOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        val info = entry.info
        val year = YEAR_IN_NAME.find(info.title)?.groupValues?.get(1)?.toIntOrNull()
        // A match TMDB confirmed before is the answer, without asking again; its nearest guess only when there's none.
        tmdb.cached(info.searchQuery, year, false)?.let { return it.id }
        return tmdb.find(info.searchQuery, year, false)?.id ?: 0
    }

    /**
     * Show or film details, laid out like Fix match: the cover with the name (its parental-rating badge beside it) and a
     * line of facts beside it, then TMDB's or IMDb's score and the source in two columns, the story, and for a show this
     * episode as a card. Its title, badge, lines, columns and story share the title page's Details window's look
     * ([DetailsLook]).
     */
    private fun SidePanel.details(a: Tmdb.About, ep: ShowGuide.Ep?, source: String?) {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun below(view: TextView, top: Int) = view.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(top) }
        }
        val facts = listOfNotNull(
            a.year,
            if (a.seasons > 0) "TV show" else "Film",
            a.runtime.takeIf { it > 0 }?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" },
            a.seasons.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" },
        ).joinToString(DetailsLook.SEP)
        val side = LinearLayout(this@PlayerActivity).apply {
            orientation = LinearLayout.VERTICAL
            // The name with the age rating's badge after it, as the Details window's title.
            addView(below(TextView(this@PlayerActivity).apply {
                DetailsLook.styleTitle(this)
                text = DetailsLook.titled(this@PlayerActivity, a.name, a.ageRating)
            }, 0))
            if (facts.isNotEmpty()) addView(below(DetailsLook.line(this@PlayerActivity, facts), 3))
            if (a.genres.isNotEmpty()) addView(below(DetailsLook.line(this@PlayerActivity, a.genres.joinToString(", ")), 1))
            if (a.tagline.isNotEmpty()) addView(below(DetailsLook.line(this@PlayerActivity, a.tagline).apply {
                setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.text))
            }, 8))
        }
        view(LinearLayout(this@PlayerActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(cover(a.poster, 84, 126, 8).apply { contentDescription = a.name }, LinearLayout.LayoutParams(dp(84), dp(126)))
            addView(side, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        }, top = 2, bottom = 8)
        // The score and the source: a muted label and its value, in columns as the Details window's facts.
        val rows = listOfNotNull(
            a.rating.takeIf { it > 0 }?.let { a.ratingFrom to String.format(Locale.ROOT, "★ %.1f", it) },
            source?.let { "Source" to it },
        )
        if (rows.isNotEmpty()) {
            view(DetailsLook.facts(this@PlayerActivity, rows, DetailsLook.labelWidth(this@PlayerActivity, rows.map { it.first }), valueLines = 2),
                top = 2, bottom = 6)
        }
        // Kept to what fits the window, so it opens at its top with the episode's card below selected (Up and Down on
        // the card glide the window when a larger font makes it longer).
        if (a.overview.isNotEmpty()) view(DetailsLook.body(this@PlayerActivity, a.overview).apply {
            maxLines = if (ep != null) 4 else 12
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, top = 2, bottom = 6)
        if (ep != null && (ep.name.isNotEmpty() || ep.overview.isNotEmpty())) {
            header("This episode")
            // Selected like any row; OK opens the episode's own window with its whole story (the card keeps its start).
            cardRow(episodeCard(ep.image, ep.label, ep.name,
                listOfNotNull(prettyDate(ep.airDate), ep.runtimeMin.takeIf { it > 0 }?.let { "${it}m" }).joinToString(DetailsLook.SEP),
                ep.overview, selectable = true), top = 2, bottom = 4) { openEpisodeDetails(ep, a.backdrop) }
        }
    }

    /**
     * Episode details, over Show details (Back comes back to its card), in the same look: the episode's picture (the
     * show's backdrop when it has none), "S2 • E10 • Name", when it aired, its length and score where known, and its whole
     * story, never cut short. A story longer than the window is read on with Up and Down.
     */
    private fun openEpisodeDetails(ep: ShowGuide.Ep, backdrop: String?) {
        panel.openSub("Episode details") {
            episodeDetails(ep, backdrop)
            scrollsWithArrows()
            // A slim bar and "↕ Scroll" while the story goes on past the window, as in the Details window.
            scrollHint()
        }
    }

    private fun SidePanel.episodeDetails(ep: ShowGuide.Ep, backdrop: String?) {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        (ep.image ?: backdrop)?.let { url ->
            // 16:9 across the window, whatever its width; its corners as the cover's in Show details.
            val picture = object : androidx.appcompat.widget.AppCompatImageView(this@PlayerActivity) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val w = View.MeasureSpec.getSize(widthMeasureSpec)
                    setMeasuredDimension(w, w * 9 / 16)
                }
            }.apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 8 * d; setColor(0x22FFFFFF) }
                clipToOutline = true
                contentDescription = ep.name.ifEmpty { ep.label }
            }
            app.fireplayer.ui.ImageLoader.load(url, picture, dp(480))
            view(picture, top = 2, bottom = 10)
        }
        val heading = android.text.SpannableStringBuilder(ep.numbers).apply {
            setSpan(android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@PlayerActivity, R.color.badge_on)), 0, length, 0)
            if (ep.name.isNotEmpty()) append(DetailsLook.SEP).append(ep.name)
        }
        // In the Details windows' title, line and story type ([DetailsLook]).
        view(TextView(this@PlayerActivity).apply {
            DetailsLook.styleTitle(this)
            text = heading
        }, top = 0, bottom = 0)
        val facts = listOfNotNull(
            prettyDate(ep.airDate),
            ep.runtimeMin.takeIf { it > 0 }?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" },
            ep.rating.takeIf { it > 0 }?.let { String.format(Locale.ROOT, "★ %.1f", it) },
        ).joinToString(DetailsLook.SEP)
        if (facts.isNotEmpty()) view(DetailsLook.line(this@PlayerActivity, facts), top = 3, bottom = 0)
        if (ep.overview.isNotEmpty()) view(DetailsLook.body(this@PlayerActivity, ep.overview), top = 10, bottom = 6)
        else message("No summary for this episode yet.")
    }

    /**
     * An episode as a card: its picture on the left; beside it "S2 E4" in blue and its name in bold, the date and
     * length, and the start of its story. Fix match and Show details use the same card. [selectable]: one that can be
     * selected ([SidePanel.cardRow]), whose words turn dark on the white selected look as a row's do.
     */
    private fun episodeCard(image: String?, label: String, name: String, meta: String, story: String, selectable: Boolean = false): View {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun font(res: Int) = androidx.core.content.res.ResourcesCompat.getFont(this, res)
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 8 * d; setColor(0x22FFFFFF) }
            clipToOutline = true
        }
        app.fireplayer.ui.ImageLoader.load(image, picture, dp(240))
        val title = android.text.SpannableStringBuilder(label).apply {
            // A selectable card's numbers take its state: a deeper blue on the white selected look.
            setSpan(if (selectable) android.text.style.TextAppearanceSpan(null, 0, 0,
                ContextCompat.getColorStateList(this@PlayerActivity, R.color.sel_episode_numbers), null)
            else android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@PlayerActivity, R.color.badge_on)), 0, length, 0)
            if (name.isNotEmpty()) {
                append(" · ")
                val start = length
                append(name)
                // A selectable card's name is the row's colour instead (set with its state, below).
                if (!selectable) setSpan(android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@PlayerActivity, R.color.text)), start - 3, length, 0)
            }
        }
        // A selectable card's words follow its state as a row's do (dark on the white selected look); the date stays
        // fainter than the rest by the rows' own measure.
        val side = (if (selectable) app.fireplayer.ui.RowLayout(this, ContextCompat.getColorStateList(this, R.color.sel_text_row))
            .apply { isDuplicateParentStateEnabled = true } else LinearLayout(this)).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@PlayerActivity).apply {
                // Before it's added, so the numbers' colour follows the card's state.
                isDuplicateParentStateEnabled = selectable
                text = title
                typeface = font(R.font.figtree_700)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (meta.isNotEmpty()) addView(TextView(this@PlayerActivity).apply {
                text = meta
                typeface = font(R.font.figtree_500)
                setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.text_muted))
                if (selectable) alpha = Rows.NOTE_ALPHA
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
            if (story.isNotEmpty()) addView(TextView(this@PlayerActivity).apply {
                text = story
                typeface = font(R.font.figtree_500)
                setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.text))
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(2f * d, 1f)
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(if (app.fireplayer.ui.Glass.on) 14 else 10).toFloat()
                setColor(ContextCompat.getColor(this@PlayerActivity,
                    if (app.fireplayer.ui.Glass.on) R.color.details_fill_glass else R.color.details_fill))
                if (app.fireplayer.ui.Glass.on) setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(this@PlayerActivity, R.color.details_rim_glass))
            }
            setPadding(dp(10), dp(10), dp(12), dp(10))
            addView(picture, LinearLayout.LayoutParams(dp(120), dp(68)))
            addView(side, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        }
    }

    /** "2009-03-29" as "Mar 29, 2009"; the text as it came when it isn't a date. */
    private fun prettyDate(iso: String): String? {
        if (iso.isBlank()) return null
        return runCatching {
            val d = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso)!!
            java.text.SimpleDateFormat("MMM d, yyyy", Locale.US).format(d)
        }.getOrDefault(iso)
    }

    /** Pairs the show again with the match just saved, from what the provider last said. */
    private fun rebuildFromFix(then: (() -> Unit)? = null) {
        val g = guide ?: return
        val found = lastFound
        val uri = lastFoundUri
        if (found != null && uri != null && NextEpisode.showKey(uri, found.seriesId) == g.key) {
            buildGuide(uri, found, g.key, then)
            return
        }
        // Shown from the copy kept last time: the provider is asked again.
        val entry = currentEntry() ?: return
        val finder = NextEpisode(applicationContext, headersFromIntent())
        thread(name = "FirePlayerNext", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            val again = runCatching { finder.find(entry.uri, entry.rawTitle, entry.info.title) }.getOrNull() ?: return@thread
            handler.post {
                if (isFinishing) return@post
                lastFound = again
                lastFoundUri = entry.uri
                NextEpisode.showKey(entry.uri, again.seriesId)?.let { buildGuide(entry.uri, again, it, then) }
            }
        }
    }

    // Fix match: the TMDB search and its results. OK on the right film or show saves it for the whole title; which
    // episode is which then goes by that show's own pairing, never by hand.
    private var fixQuery = ""
    private var fixHits: List<Tmdb.Hit> = emptyList()
    private var fixStatus: String? = null

    private fun openFixFilm() {
        val entry = currentEntry() ?: return
        fixQuery = entry.english?.searchQuery ?: entry.info.searchQuery
        openFixSearch(shows = false)
    }

    private fun openFixShow() {
        fixQuery = guide?.searchName ?: currentEntry()?.info?.searchQuery.orEmpty()
        openFixSearch(shows = true)
    }

    /**
     * Fix match for a film or show from Films & Shows: TMDB's search by its name, then OK on the right one keeps it for
     * the title ([saveVodFix]).
     */
    private fun openFixVod(show: Boolean) {
        val r = source?.request ?: return
        fixQuery = vodMeta(r).target.title.name
        openFixSearch(shows = show)
    }

    private fun openFixSearch(shows: Boolean) {
        fixHits = emptyList()
        fixStatus = "Searching…"
        runFixSearch(shows)
        val vod = currentEntry()?.storeKey != null && source != null
        // Over the window it was opened from (Back comes back to it).
        panel.openSub(if (shows) "Fix match · Find the show" else "Fix match · Find the film") {
            searchBox(fixQuery, "TMDB") {
                SidePanel.prompt(this@PlayerActivity, "Search TMDB", fixQuery) {
                    fixQuery = it.trim()
                    runFixSearch(shows)
                    refresh()
                }
            }
            fixStatus?.let { message(it) }
            // The show it's matched to now, first: OK keeps it.
            val keep = if (shows) keptShow() else null
            keep?.let { k ->
                resultRow(k.name, listOfNotNull(k.year, "Matched now").joinToString(" · "), null, selected = true,
                    poster = k.poster, withPoster = true) { saveFixMatch(k, vod) }
            }
            fixHits.filter { it.id != keep?.id }.forEach { hit ->
                resultRow(hit.name, listOfNotNull(hit.year, if (hit.show) "TV show" else "Film").joinToString(" · "), null,
                    poster = hit.poster, withPoster = true) { saveFixMatch(hit, vod) }
            }
            message("Press OK on the search box to type. FirePlayer starts it with the name " +
                if (vod) "${PlayerMeta.PORTAL} gave." else "your provider gave.")
        }
    }

    /** OK on a result: it is what this title is, saved at once. */
    private fun saveFixMatch(hit: Tmdb.Hit, vod: Boolean) {
        when {
            vod -> saveVodFix(hit)
            hit.show -> saveFixShow(hit)
            else -> saveFixFilm(hit)
        }
    }

    private fun runFixSearch(shows: Boolean) {
        val query = fixQuery
        if (query.isEmpty()) {
            fixStatus = "Type the name to search for."
            return
        }
        io.execute {
            val hits = runCatching { tmdb.search(query, shows) }
            handler.post {
                if (isFinishing || query != fixQuery) return@post
                fixHits = hits.getOrNull().orEmpty().take(8)
                fixStatus = when {
                    hits.isFailure -> hits.exceptionOrNull()?.message ?: "Couldn't reach TMDB."
                    fixHits.isEmpty() -> "Nothing on TMDB by that name."
                    else -> null
                }
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    private fun saveFixFilm(hit: Tmdb.Hit) {
        val entry = currentEntry() ?: return
        val portal = NextEpisode.portal(entry.uri) ?: return
        val id = entry.uri.lastPathSegment?.substringBeforeLast('.') ?: return
        matchFixes.setFilm(portal, id, hit.label, hit.id, hit.name, hit.year?.toIntOrNull() ?: 0)
        noteRematch(entry, episode = false)
        panel.close()
        updateTitle()
        showNotice("Saved: ${hit.label}", 2_500)
    }

    /**
     * Fix match on a playlist's show: TMDB's [hit] is the show, for every episode of it from this provider (kept by the
     * show, [MatchFixes.setShow]). The guide is made again, its episodes paired with that show as any show's are.
     */
    private fun saveFixShow(hit: Tmdb.Hit) {
        val entry = currentEntry() ?: return
        val g = guide ?: return
        matchFixes.setShow(g.key, hit.id, g.tmdbId)
        panel.close()
        showNotice("Saving the match…", 2_500)
        rebuildFromFix {
            showNotice("Saved: ${hit.label}", 2_000)
            noteRematch(entry, episode = true)
        }
    }

    /**
     * Fix match on a film or show from Films & Shows: TMDB's [hit] is what it is, for this play and every later one of
     * the title (kept by its id). Its name, Film details / Show details, Skip intro's times and the subtitles search go by
     * it from now; the sources, the library, the episodes and Next episode go on by the title's own id, as matched
     * before. The title's own TMDB match chosen again: no fix, as handed over.
     */
    private fun saveVodFix(hit: Tmdb.Hit) {
        val s = source ?: return
        val t = s.request.target.title
        val own = hit.id == s.request.tmdbId && hit.show == (t.kind == app.fireplayer.vod.Kind.SERIES)
        val fix = if (own) null else VodFix(hit.id, hit.show, hit.name, hit.year?.take(4)?.toIntOrNull() ?: 0)
        matchFixes.setVodTitle(t.id, fix)
        vodFix = fix
        // What the old match showed or found is asked again by the new one: details, the subtitles search, Skip intro.
        aboutFor = null
        about = null
        findFor = null
        panel.close()
        updateTitle()
        updateSkip()
        showNotice("Saved: ${fix?.label ?: PlayerMeta.shownName(t)}", 2_500)
    }

    /**
     * The show this title is matched to now, offered at the top of Fix match's results (OK keeps it): Films & Shows' (as
     * fixed by hand, else as handed over), or the playlist show's guide's. Null when it has no TMDB id.
     */
    private fun keptShow(): Tmdb.Hit? {
        val entry = currentEntry() ?: return null
        val s = source?.takeIf { entry.storeKey != null }
        if (s != null) {
            vodFix?.takeIf { it.show }?.let { return Tmdb.Hit(it.tmdbId, true, it.name, it.year.takeIf { y -> y > 0 }?.toString(), about?.poster) }
            val t = s.request.target.title
            val id = t.tmdbId?.takeIf { it > 0 } ?: return null
            return Tmdb.Hit(id, true, t.name, t.year?.take(4), t.poster)
        }
        val g = guide?.takeIf { it.tmdbId > 0 } ?: return null
        return Tmdb.Hit(g.tmdbId, true, g.searchName, SHOW_YEAR.matchEntire(g.show)?.groupValues?.get(2), about?.poster)
    }

    // Find subtitles (OpenSubtitles)

    private var findResults: List<SubtitleRanker.Ranked> = emptyList()
    // The result loaded last (its file id), so "Try the next one" can load the one after it.
    private var findLoaded = 0L
    // Its subtitle track, to tell whether it's still the one shown.
    private var findLoadedSubId: String? = null
    // The show's TMDB id from its guide, so the search asks for exactly that show.
    private var findTmdb = 0
    private var findStatus: String? = null
    private var findQuery: String? = null
    // The video the search is set up for, and for a show, which episode.
    private var findFor: String? = null
    private var findIsShow = false
    private var findSeason = 1
    private var findEpisode = 1
    // What TMDB made of the name, shown above the results.
    private var findMatch: String? = null
    // The language this video's results are in when not the one chosen (last episode's file's, see LikeLast).
    private var findLanguage: String? = null

    // Subtitles like last episode's (LikeLast). The video looked at last (once each), and the episodes offered one or
    // given one in this sitting (one download an episode).
    private var likeLastFor: String? = null
    private val likeLastDone = HashSet<String>()
    // The video "this episode's match isn't sure" was said for (once a video).
    private var likeLastUnsureFor: String? = null
    // The video subtitles were chosen for, by hand or by a resume: nothing like last episode's goes over them.
    private var subsChosenFor: String? = null
    // The window asking about it is open, and a key was pressed in it (then it stays till answered).
    private var likeLastAskOpen = false
    private var likeLastAskTouched = false
    // Which question it is (so one that went long ago never closes a later one), and when what's on was last kept.
    private var likeLastAsks = 0
    private var likeLastNotedAt = 0L
    // The subtitles on now (the video and the downloaded file, if any), and since when.
    private var likeLastSubs: String? = null
    private var likeLastSubsAt = 0L

    /** Find subtitles, over the Subtitles window it's opened from (Back comes back to it). */
    private fun openFindPanel() {
        val entry = entries.getOrNull(player?.currentMediaItemIndex ?: 0) ?: return
        setUpFind(entry)
        // A downloaded file may be put on: auto sync reads the film's own subtitles meanwhile, so it lines up at once.
        if (::autoSync.isInitialized) autoSync.expectFile(searchLanguage())
        renderFindPanel(entry)
    }

    /** Find subtitles set up for [entry]: its name and numbers, from the start for another video than last searched. */
    private fun setUpFind(entry: Entry) {
        if (findFor != entry.key) {
            // Another video (the next episode, say): start again from its own name and number.
            findFor = entry.key
            findLanguage = null
            findQuery = entry.info.searchQuery
            findIsShow = entry.info.episode != null || NextEpisode.isEpisodeLink(entry.uri)
            findSeason = entry.info.season ?: 1
            findEpisode = entry.info.episode ?: 1
            findResults = emptyList()
            findStatus = null
            findMatch = null
            findLoaded = 0L
            findLoadedSubId = null
            findTmdb = 0
            // From Films & Shows, put right by hand in Fix match: TMDB's film or show as fixed, by its id, at the
            // season and episode handed over.
            val fix = vodFix?.takeIf { entry.storeKey != null && source != null }
            if (fix != null) {
                findQuery = fix.name
                findIsShow = fix.show
                findTmdb = fix.tmdbId
                source?.request?.let { vodMeta(it) }?.target?.episode?.let { e ->
                    findSeason = e.season
                    findEpisode = e.episode
                }
            }
            // The show as matched for its guide: TMDB's name, numbers and id.
            val g = guide
            if (fix == null) guideEpisode(entry)?.let { e ->
                if (g != null && g.tmdbId > 0) {
                    findQuery = g.searchName
                    findIsShow = true
                    findSeason = e.season
                    findEpisode = e.number
                    findTmdb = g.tmdbId
                }
            }
        }
    }

    private fun renderFindPanel(entry: Entry) {
        panel.openSub("Find subtitles") {
            if (!openSubtitles.isConfigured) {
                message("Needs an OpenSubtitles API key (free, from opensubtitles.com).")
                // Straight to where the key is entered (Accounts & services; the player's Settings has the status), over
                // this window, so Back comes back to the search with the key in.
                row("Add the key") {
                    openSub(app.fireplayer.ui.SettingsCategory.ACCOUNTS.title) { settingsPanels.credentialsSection(this) }
                }
                return@openSub
            }
            row("Search for", findQuery) {
                SidePanel.prompt(this@PlayerActivity, "Search for", findQuery.orEmpty()) {
                    findQuery = it
                    refresh()
                }
            }
            if (findIsShow) {
                // Season and episode, side by side.
                steppers(listOf(
                    SidePanel.Step("Season", findSeason.toString()) { findSeason = (findSeason + it).coerceIn(0, 99) },
                    SidePanel.Step("Episode", findEpisode.toString()) { findEpisode = (findEpisode + it).coerceIn(0, 999) },
                ))
            }
            val languages = SEARCH_LANGUAGES
            choice("Language", languages.map { settingsPanels.languageName(it) }, languages.indexOf(searchLanguage())) {
                prefs.subtitleSearchLanguage = languages[it]
                findLanguage = null
            }
            row("Search") { runSearch(entry) }
            findMatch?.let { message(it) }
            findStatus?.let { message(it) }
            // After one was loaded: the next best, in one press, for when that one is out of time.
            val loadedAt = findResults.indexOfFirst { it.result.fileId == findLoaded }
            findResults.getOrNull(loadedAt + 1)?.takeIf { loadedAt >= 0 }?.let { next ->
                row("Try the next one", "${next.score}%") { downloadSubtitle(next) }
            }
            val shownId = selectedFormat(C.TRACK_TYPE_TEXT)?.id
            val loadedId = findLoadedSubId
            val inUse = loadedId != null && shownId != null &&
                (shownId == loadedId || shownId.endsWith(":$loadedId") || loadedId.endsWith(":$shownId"))
            // Downloaded for this video before: last used first, ready without searching again.
            val saved = SavedSubtitles.forVideo(this@PlayerActivity, entry.key)
            val shownFile = savedFileOf(shownId)
            if (saved.isNotEmpty()) {
                header("Downloaded before")
                saved.forEach { s ->
                    val on = s.file == shownFile
                    val lang = s.language?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }.orEmpty()
                    // As a search result's: how it stands, then the facts (its language) under it.
                    val notes = listOf(if (on) "In use" else usedAgo(s.lastUsed), lang).filter { it.isNotEmpty() }.joinToString("\n")
                    resultRow(readableRelease(s.release), notes, null, selected = on, badge = MISFIT_BADGE.takeIf { on && isMisfit(s.file) }) {
                        useSaved(entry, s)
                    }
                }
            }
            // The results under their heading whether or not any were downloaded before.
            if (findResults.isNotEmpty()) header("Search results")
            val savedIds = saved.mapTo(HashSet()) { it.fileId }
            findResults.filter { it.result.fileId !in savedIds }.forEach { ranked ->
                val r = ranked.result
                val lang = Locale.forLanguageTag(r.language).getDisplayLanguage(Locale.ENGLISH)
                val loaded = r.fileId == findLoaded
                // First line: why it should fit. Second: the facts (frame rate, downloads, language).
                val (why, facts) = ranked.notes.partition { n -> HIGHLIGHTS.any { n.startsWith(it) } }
                val first = listOfNotNull(
                    if (loaded) (if (inUse) "In use" else "Loaded") else null,
                    if (ranked.like != null) "Like last episode's" else if (ranked.best) "Best match" else null,
                ) + why
                val second = facts + listOfNotNull(lang.takeIf { it.isNotEmpty() })
                val notes = listOf(first, second).filter { it.isNotEmpty() }.joinToString("\n") { it.joinToString(" · ") }
                resultRow(readableRelease(r.release), notes, "${ranked.score}%", selected = loaded && inUse) {
                    downloadSubtitle(ranked)
                }
            }
        }
    }

    /** Puts a subtitle downloaded before back on screen. */
    private fun useSaved(entry: Entry, s: SavedSubtitles.Saved, quietly: Boolean = false) {
        val id = savedFiles.entries.firstOrNull { it.value == s.file }?.key
        val option = id?.let { i -> trackOptions(C.TRACK_TYPE_TEXT).firstOrNull { sameId(it, i) } }
        if (option != null) {
            chooseTrack(option)
            handler.postDelayed({ refreshLabels(); if (panel.isOpen) panel.refresh() }, 150)
        } else {
            addExternalSubtitle(Uri.fromFile(File(SavedSubtitles.dir(this), s.file)), s.language)
            pendingExternalSubId?.let { savedFiles[it] = s.file }
            SavedSubtitles.use(this, entry.key, s.file)
            keepChoice(subs = ResumeTracks.Subs.Downloaded(s.file, s.language, entry.key))
            // Switched by auto sync, not from the panel: a panel the viewer has open (another one) stays.
            if (!quietly) panel.close()
        }
    }

    /** Whether the downloaded subtitle file [file] is the one auto sync found isn't for this video ([AutoSync.misfit]). */
    private fun isMisfit(file: String): Boolean = autoSync.misfit != null && file == autoSync.file?.name

    /** "Used today", "Used yesterday", "Used 5 days ago". */
    private fun usedAgo(at: Long): String {
        val days = ((System.currentTimeMillis() - at) / 86_400_000L).toInt()
        return when {
            days <= 0 -> "Used today"
            days == 1 -> "Used yesterday"
            else -> "Used $days days ago"
        }
    }

    /**
     * The release group a downloaded subtitle was made for ("KILLERS"), shown beside it in Subtitles: read as a
     * source's is, so the end of a title ("Episode 07 - The Aftermath") or of a name ("S01E11-E12.HDTV.XviD") isn't one.
     */
    private fun savedRelease(file: String): String? {
        val entry = currentEntry() ?: return null
        val release = SavedSubtitles.forVideo(this, entry.key).firstOrNull { it.file == file }?.release ?: return null
        return Words.group(release.substringBeforeLast(".srt")) ?: "Downloaded"
    }

    /** "Breaking.Bad.S02E03.720p.BluRay.x264-DEMAND" → "Breaking Bad S02E03 720p BluRay x264-DEMAND", to wrap nicely. */
    private fun readableRelease(name: String): String =
        name.substringBeforeLast(".srt")
            .replace(Regex("(\\d)\\.(\\d)(?!\\d)"), "$1\u0000$2") // 5.1, 2.0 stay as they are
            .replace('_', ' ').replace('.', ' ').replace('\u0000', '.')
            .replace(Regex("\\s+"), " ").trim()

    /** English or Arabic: the last one chosen, else the default subtitle language when it's one of them. */
    private fun searchLanguage(): String = findLanguage
        ?: prefs.subtitleSearchLanguage.ifEmpty { prefs.subtitleLanguage }.takeIf { it in SEARCH_LANGUAGES } ?: "en"

    /** Searches for [entry]'s subtitles as Find subtitles is set up; [then] has the results (none on failure). */
    private fun runSearch(entry: Entry, then: ((List<SubtitleRanker.Ranked>) -> Unit)? = null) {
        val query = findQuery.orEmpty().trim()
        if (query.isEmpty()) {
            findStatus = "Type the name of the film or show to search for."
            if (panel.isOpen) panel.refresh()
            then?.invoke(emptyList())
            return
        }
        val language = searchLanguage()
        val show = findIsShow
        val season = findSeason.takeIf { show }
        val episode = findEpisode.takeIf { show }
        // The year tells a film from its remake, while the name is still the one the video came with.
        val year = if (query == entry.info.searchQuery) {
            YEAR_IN_TITLE.find(entry.info.title)?.groupValues?.get(1)?.toIntOrNull()
        } else null
        findStatus = "Searching…"
        findResults = emptyList()
        findMatch = null
        if (panel.isOpen) panel.refresh()
        val guideTmdb = findTmdb.takeIf { it > 0 && show && query == guide?.searchName && vodFix == null }
        // From the add-ons: the title's own TMDB id (the show's for an episode), while the search is for its name; once
        // put right by hand in Fix match, the fixed title's, while the search is for its name.
        val fixed = vodFix?.takeIf { entry.storeKey != null && query == it.name && show == it.show }
        val vodTmdb = source?.request?.tmdbId?.takeIf { vodFix == null && query == entry.info.searchQuery }
        val hashable = prefs.seekPreviews && entry.uri.scheme?.startsWith("http") == true
        val headers = headersFromIntent()
        // The release the file is: the provider's file name, else the name it came with.
        val release = listOfNotNull(entry.uri.lastPathSegment, entry.rawTitle).firstOrNull { name ->
            name.substringBeforeLast('.').any { !it.isDigit() }
        } ?: entry.rawTitle.orEmpty()
        val fps = videoFps()
        // A half-hour joined from two of TMDB's episodes: subtitles may be listed under either one's own numbers.
        val here = guideEpisode(entry)?.takeIf { show && season == it.season && episode == it.number }
        val parts = here?.parts.orEmpty()
        // The episode's name (both halves' for a joined one), to put subtitles named for it first.
        val names = if (parts.isNotEmpty()) parts.map { it.name } else listOfNotNull(here?.name?.takeIf { it.isNotEmpty() })
        // This very episode's file like last episode's goes first (in that file's language only).
        val like = if (here == null || here.joined) null else likeLastNow(entry)?.takeIf { l ->
            l.language?.lowercase()?.substringBefore('-') == language.substringBefore('-')
        }
        io.execute {
            // With a TMDB key, the search asks for the exact film or show instead of anything with that name.
            // The show as its guide matched it, else asked of TMDB by name.
            val known = fixed?.let { Tmdb.Match(it.tmdbId, query, null) } ?: guideTmdb?.let { Tmdb.Match(it, query, null) }
                ?: vodTmdb?.let { Tmdb.Match(it, query, null) }
            val match = if (known != null) Result.success(known) else if (tmdb.isConfigured) runCatching { tmdb.find(query, year, show) } else null
            val found = match?.getOrNull()
            // The file's fingerprint marks subtitles made for it; read only where a second connection is fine.
            val hash = if (hashable) MovieHash.of(entry.uri, headers) else null
            val result = runCatching {
                // A joined half-hour: asked by the provider's numbers and by each half's TMDB numbers, as the site may
                // list it either way; those named for another episode are left out.
                val asks = listOf(season to episode) + parts.map { it.season to it.number }
                asks.distinct().flatMap { (s, n) ->
                    SubtitleRanker.rank(
                        openSubtitles.search(query, language, s, n, found?.id, show, hash),
                        SubtitleRanker.Video(release, fps, s, n, names, namesMust = parts.isNotEmpty()),
                    )
                }.distinctBy { it.result.fileId }.sortedByDescending { it.score }
                    .let { SubtitleRanker.lastFirst(it, like, season, episode) }
            }
            handler.post {
                if (isFinishing || player == null) return@post
                findMatch = when {
                    known != null -> "Matched on TMDB: ${fixed?.label ?: guide?.show ?: query}."
                    match == null -> null
                    found != null -> "Matched on TMDB: ${found.label}."
                    match.isFailure -> "Couldn't ask TMDB (check its key in Settings), so the search went by name."
                    else -> "Not found on TMDB, so the search went by name."
                }
                result.onSuccess {
                    findResults = it.take(30)
                    findStatus = if (it.isNotEmpty()) null else {
                        val what = if (show) "season $season, episode $episode" else "this film"
                        "Nothing found in ${settingsPanels.languageName(language)} for $what. Check the name and numbers."
                    }
                }.onFailure { findStatus = it.message ?: "Search failed." }
                if (panel.isOpen) panel.refresh()
                then?.invoke(if (findFor == entry.key) findResults else emptyList())
            }
        }
    }

    /**
     * Downloads [ranked], keeps it and puts it on. The file like last episode's ([SubtitleRanker.Ranked.like]) starts
     * from last episode's delay. [auto]: not chosen in Find subtitles (put on at an episode's start): no window is closed,
     * a notice says what's on.
     */
    private fun downloadSubtitle(ranked: SubtitleRanker.Ranked, auto: Boolean = false) {
        val r = ranked.result
        // Last episode's delay, as it was when this was found (before this download makes it this episode's own).
        // Only for a file of the same pack (timed alike): another kind is lined up afresh.
        val lastDelay = ranked.like?.let { pick -> currentEntry()?.let { likeLastNow(it) }?.let { LikeLast.startDelay(it, pick) } }
        findStatus = "Downloading…"
        if (panel.isOpen) panel.refresh()
        if (::autoSync.isInitialized) autoSync.expectFile(r.language)
        val dir = downloadDir().apply { mkdirs() }
        val length = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        io.execute {
            val result = runCatching {
                openSubtitles.download(r, dir).also { SubtitleRanker.stretch(it, ranked.stretch) }.let { got ->
                    // Named by its OpenSubtitles file too, so two downloads with one name don't overwrite each other.
                    val named = File(dir, "${r.fileId}-${got.name}")
                    if (got.name.startsWith("${r.fileId}-") || !got.renameTo(named)) got else named
                }
            }
            val last = result.getOrNull()?.let { SubtitleRanker.lastTime(it) } ?: 0L
            handler.post {
                if (isFinishing || player == null) return@post
                result.onSuccess { file ->
                    findStatus = null
                    findLoaded = r.fileId
                    // In at once, as last episode's was lined up; auto sync checks it as the film plays.
                    lastDelay?.let { autoSync.startWith(file, it, lastEpisode = true) }
                    addExternalSubtitle(Uri.fromFile(file), r.language)
                    findLoadedSubId = pendingExternalSubId
                    // Kept for this video, to be there next time.
                    pendingExternalSubId?.let { savedFiles[it] = file.name }
                    currentEntry()?.let {
                        SavedSubtitles.add(this, it.key, file, r.language, r.release, r.fileId, uploader = r.uploader)
                        // Put back on a resume of this film or episode, as any subtitles chosen.
                        keepChoice(subs = ResumeTracks.Subs.Downloaded(file.name, r.language, it.key))
                    }
                    if (auto) {
                        android.util.Log.i(LIKE_LAST_TAG, "like last episode's: downloaded and on" + (lastDelay?.let { ", last episode's delay ${SyncMatcher.formatShift(it)} in" } ?: ""))
                        showNotice("Subtitles like last episode's" + (ranked.like?.shown?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""), 3_000)
                    } else panel.close()
                    // Made for a longer or shorter cut (extended, or with a recap): the next one may fit better.
                    if (length > 10 * 60_000L && last > 0 && (last > length + 90_000L || last < length * 7 / 10)) {
                        showNotice("These subtitles seem made for a different cut. Try the next one in Find subtitles.", 5_000)
                    }
                }.onFailure {
                    findStatus = it.message ?: "Download failed."
                    if (auto) {
                        // What the site said (a download it refused), so it isn't a mystery why none came on; never a link.
                        val why = it.message?.replace(Regex("\\S+://\\S+"), "a link")
                        android.util.Log.i(LIKE_LAST_TAG, "like last episode's: download failed (${it.javaClass.simpleName}: $why)")
                        showNotice("Couldn't download subtitles like last episode's: ${why ?: "download failed"}", 6_000)
                    }
                    if (panel.isOpen) panel.refresh()
                }
            }
        }
    }

    /** Adds a subtitle file to the current video and switches to it. */
    private fun addExternalSubtitle(uri: Uri, language: String?) {
        val p = player ?: return
        val index = p.currentMediaItemIndex
        val entry = entries.getOrNull(index) ?: return
        val config = subtitleConfig(uri, null, language)
        entry.subtitles += config
        pendingExternalSubId = config.id
        pendingAudioId = selectedFormat(C.TRACK_TYPE_AUDIO)?.id
        captureState()
        p.setMediaItems(entries.map { mediaItem(it) }, index, startPositionMs)
        p.prepare()
    }

    // ---------------------------------------------------------------------
    // Subtitle look and display size

    private fun applySubtitleStyle() {
        styler.keepEmbedded = prefs.keepAssStyling
        styler.apply(screenSubtitles, presets.active())
        updatePictureReading()
        showTextCues()
    }

    /** The picture subtitle track that's shown as text, if any: the only one worth reading ahead. */
    private fun readablePictureTrack(): Format? = selectedFormat(C.TRACK_TYPE_TEXT)?.takeIf { f ->
        isPictureFormat(f) && pictureText.canRead(f.language)
    }

    private fun isPictureFormat(f: Format): Boolean =
        listOf(f.sampleMimeType, f.codecs, f.containerMimeType).any { it in PictureText.PICTURE_FORMATS }

    private fun updatePictureReading() {
        if (!::pictureText.isInitialized) return
        val track = if (styler.keepEmbedded) null else readablePictureTrack()?.id
        // One read as text: the reader loads now. None (another track, or subtitles off): the reader and its models go.
        pictureText.showTrack(track)
    }

    /**
     * Lays the film out for the display size chosen ([PictureFit]): its frame gets the size outright, centred, so each
     * choice shows the same on every Fire TV (Zoom once scaled the view, which not every TV does for a video surface).
     */
    private fun applyDisplayMode() {
        val size = player?.videoSize
        val aspect = if (size == null || size.height == 0) 0f else size.width * size.pixelWidthHeightRatio / size.height
        val watch = barWatch
        // Fill screen and Stretch go by the picture inside any black bars saved in the file.
        watch?.wanted = PictureFit.usesBars(displayMode) && aspect > 0f
        val fit = PictureFit.size(displayMode, aspect, root.width, root.height, watch?.vertical ?: 0f, watch?.horizontal ?: 0f)
        val w = fit?.first ?: ViewGroup.LayoutParams.MATCH_PARENT
        val h = fit?.second ?: ViewGroup.LayoutParams.MATCH_PARENT
        val lp = videoFrame.layoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            videoFrame.layoutParams = lp
        }
        // Subtitles drawn on the film (picture ones, styled ASS) stay on the screen when the film is bigger than it.
        val overW = if (fit == null) 0 else ((fit.first - root.width) / 2).coerceAtLeast(0)
        val overH = if (fit == null) 0 else ((fit.second - root.height) / 2).coerceAtLeast(0)
        if (frameSubtitles.paddingLeft != overW || frameSubtitles.paddingTop != overH) {
            frameSubtitles.setPadding(overW, overH, overW, overH)
        }
    }

    // ---------------------------------------------------------------------

    companion object {
        private const val EXTRA_HANDOFF_MODE = "app.fireplayer.HANDOFF_MODE"
        /** At most this long the sound waits, before the tracks are known, for whether the TV will switch. */
        private const val UNDECIDED_HOLD_MS = 1_500L
        /** An episode played this long with the same subtitles on counts as watched with them, for the next one. */
        private const val LIKE_LAST_WATCHED_MS = 3 * 60_000L
        /** The question about subtitles like last episode's goes by itself after this, if no key was pressed. */
        private const val LIKE_LAST_ASK_MS = 15_000L
        /** How many times (2 s apart) the question waits for another window or question to go first. */
        private const val LIKE_LAST_ASK_TRIES = 15
        /** Logged with auto sync's lines (it's the same subtitles' story). */
        private const val LIKE_LAST_TAG = "AutoSync"
        /** Downloaded subtitles that aren't for this video ([AutoSync.misfit]): the same red badge wherever they're listed. */
        private val MISFIT_BADGE = "Doesn't fit" to Rows.Badge.PROBLEM
        // How far above the controls' info chips the subtitles rest while the controls are up (dp), and how long they
        // take to glide there.
        private const val SUBTITLE_CLEAR_DP = 5f
        private const val SUBTITLE_GLIDE_MS = 280L
        // The player screen opened last.
        private var shown: WeakReference<PlayerActivity>? = null
        private const val STATE_PROCESS = "fireplayer.process"
        /** Different in each run of the app: a saved state with another mark comes from a run Fire OS has closed. */
        private val PROCESS_MARK = SystemClock.elapsedRealtimeNanos()

        val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "m4v", "avi", "mov", "ts", "m2ts", "webm", "wmv", "flv", "mpg", "mpeg")
        val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "ttml", "dfxp")
        val DISPLAY_MODES = listOf("Normal", "Fill screen", "Zoom", "Stretch", "16:9", "4:3", "21:9")

        const val EXT_PREFIX = "ext"
        /** Subtitles we added ourselves ("ext3", or "1:ext3" once merged into the video). */
        val EXT_ID = Regex("^(\\d+:)?$EXT_PREFIX\\d+$")

        /** How long before the end of an episode its end card comes up, and how long it counts down. */
        // The languages the subtitle search offers.
        val SEARCH_LANGUAGES = listOf("en", "ar")
        val YEAR_IN_TITLE = Regex("""\(((?:19|20)\d{2})\)""")
        // The title server notes a show's episodes just after listing them.
        const val EPISODES_NOTED_MS = 1_500L
        // How often an episode's real numbers are asked for, and how long before asking again.
        const val REAL_TRIES = 2
        const val REAL_AGAIN_MS = 20_000L
        // How long the film waits for the TV to change refresh rate.
        const val DISPLAY_SWITCH_PAUSE_MS = 2_000L
        /** How often the TV is looked at while the film waits for its switch, and how long that wait lasts at most. */
        const val SWITCH_POLL_MS = 150L
        const val SWITCH_WAIT_MAX_MS = 3_000L
        private const val GLASS_HOME = "app.glasshome.launcher"
        private const val GLASS_HOME_WARM = "app.glasshome.launcher.action.WARM"
        /** At most this long, picture subtitles wait for the film to start before they're read. */
        const val START_HOLD_MS = 10_000L
        /** How long a film that froze is paused before it's played again (the viewer did the same, and it went on). */
        const val FREEZE_PAUSE_MS = 1_000L
        private const val TAG = "FirePlayer"
        /** Away longer than this, a player left behind closes instead of coming back (see onStart). */
        const val AWAY_CLOSES_MS = 30 * 60_000L
        /** How long the decoder list may take before the player says the decoder service is stuck. */
        private const val DECODER_STUCK_MS = 10_000L
        const val POST_PLAY_LEAD_MS = 20_000L
        /** How much of the next episode loads while the Next episode card counts. */
        const val NEXT_PRELOAD_US = 20_000_000L
        // How long the skip button waits, untouched, before it slips away.
        const val SKIP_SHOWN_MS = 8_000L
        // Looked up again for auto sync's new offsets at most this often.
        const val SEGMENTS_AGAIN_MS = 15_000L
        private const val AUDIO_KEPT = 300
        // How long a resume's first copy waits at most for what was chosen last to be read (it takes a few ms).
        private const val RESUME_READ_WAIT_MS = 250L
        private val FOCUS_EASE = DecelerateInterpolator(1.4f)
        private const val LOADING = "Loading from TMDB…"
        private val YEAR_IN_NAME = Regex("""\((\d{4})\)""")
        // "Breaking Bad (2008)": the name and the year.
        private val SHOW_YEAR = Regex("""^(.*?)\s*\((\d{4})\)$""")
        // A next-episode look-up starts with this much of the film loaded, after this long at most, and no later than
        // this long before the end card.
        const val LOOKUP_AHEAD_MS = 60_000L
        const val LOOKUP_WAIT_MS = 3 * 60_000L
        const val LOOKUP_BEFORE_END_MS = 4 * 60_000L
        // The least the film keeps behind where it is (on TVs with little memory); a jump back further loads again.
        const val KEPT_BEHIND_MS = FilmMemory.LEAST_BACK_BUFFER_MS.toLong()
        // Two film drops just after the preview connected, this close together, mean the server cuts one off.
        const val CUT_OFF_PAIR_MS = 60_000L
        const val POST_PLAY_COUNT_MS = 10_000L
        // Find subtitles: the notes that say why a result should fit, shown on their own line.
        private val HIGHLIGHTS = listOf("Made for this exact file", "Same release", "Same source")
        /** How often what's playing is noted for Continue Watching while it plays. */
        const val WATCH_NOTE_EVERY_MS = 60_000L
        /** How long a note about previews stays up. */
        const val NOTE_MS = 4_000L
        /** The loading ring's fade-in over a film that stopped to load. */
        const val RING_FADE_MS = 150L
        const val MAX_RETRIES = 4
        const val RETRY_WINDOW_MS = 75_000L
        const val MAX_DEVICE_RETRIES = 3
        const val DEVICE_RETRY_WINDOW_MS = 60_000L
        /** How long after a refresh-rate switch the TV's sound output may still be coming back. */
        const val DISPLAY_SETTLE_MS = 3_000L
        /**
         * The TV leaving the film's mode this soon after it was asked for is asked again only when this is up: a TV coming
         * on can drop its HDMI connection again a few seconds later, and Fire OS puts its own mode back each time.
         */
        const val REMATCH_AGAIN_MS = 10_000L
        /** The most times one video asks for its rate again after the TV changed mode under it. */
        const val REMATCH_MAX = 3
        /** How long the note about a damaged stretch gone past stays up, and its fade. */
        const val SKIP_NOTE_MS = 5_000L
        /** The pods are looked at again this often while the controls are up (in play ticks of 200 ms). */
        const val CHIP_REFRESH_TICKS = 15
        /** What's measured of the copy playing is kept this often (play ticks of 200 ms: 30 s). */
        const val KEEP_QUALITY_TICKS = 150
        /** A film's answer when it kept buffering ([app.fireplayer.vod.play.StallChoice]), by its title and episode. */
        const val STALL_CHOICE = "stall|"
        /** The frames shown and lost are counted this often (play ticks of 200 ms: once a second; see countFrames). */
        const val FRAME_COUNT_TICKS = 5
        /** Fire OS is asked whether memory is low this often (play ticks of 200 ms: 10 s). */
        const val MEMORY_CHECK_TICKS = 50
        /**
         * Memory let go of this soon after the player was built was let go of to make room for its film (the page
         * behind it, the episode before): what came back then counts for the film's buffer (see filmRoomMade).
         */
        const val ROOM_GAIN_MS = 10_000L
        /** The decoders' kinds looked up ahead of the film (see warmDecoders). */
        private val WARM_MIMES = listOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_H264, MimeTypes.VIDEO_DOLBY_VISION, MimeTypes.VIDEO_AV1,
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_AAC)
        @Volatile private var decodersWarmed = false
        /** The drawing cache is trimmed at most this often while a film plays (see GraphicsTrim). */
        const val GRAPHICS_TRIM_GAP_MS = 30_000L
        /** A wait to load this soon after a jump is the jump's. */
        const val JUMP_WAIT_MS = 3_000L
        // A first frame after a jump this far ahead of the sound is brought back in step; more is another film or a bad time.
        const val FRAME_AHEAD_MIN_MS = 400L
        const val FRAME_AHEAD_MAX_MS = 20_000L
        const val FRAME_FIX_GAP_MS = 4_000L
        const val FRAME_CHECK_WINDOW_MS = 8_000L
        /** A jump's first picture gets its line in the log when it shows within this of the jump. */
        const val JUMP_LOG_WINDOW_MS = 60_000L
        const val SKIP_NOTE_FADE_MS = 250L
        /** File missing, no permission and cleartext blocked won't fix themselves. */
        val NOT_RETRIED = setOf(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
        )
        const val MIN_AUDIO_DELAY_US = -2_000_000L
        const val MAX_AUDIO_DELAY_US = 450_000L

        /** [long] keeps the hours ("0:05:12") so every time on an hour-plus video has the same shape. */
        fun formatTime(ms: Long, long: Boolean = false): String {
            val total = (ms / 1000).coerceAtLeast(0)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0 || long) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }

        // Sync with: Auto, going by the sound for now.
        private const val AUTO_AUDIO = "Auto · audio"

        fun formatDelay(us: Long): String {
            val ms = us / 1000
            return if (ms == 0L) "0 ms" else (if (ms > 0) "+" else "−") + "${abs(ms)} ms"
        }
    }
}
