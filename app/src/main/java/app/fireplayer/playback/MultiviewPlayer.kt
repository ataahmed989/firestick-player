package app.fireplayer.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import app.fireplayer.data.Prefs
import app.fireplayer.live.ui.MultiviewRules
import app.fireplayer.player.LiveBuffer
import app.fireplayer.player.PlayerFactory
import app.fireplayer.player.ThreadBeat
import java.io.IOException

/**
 * One Multiview picture's player: its own [ExoPlayer] on its own [SurfaceView], built for a small picture. The Small
 * Live TV buffer, held to Multiview's memory step from the start ([LiveLoadControl.squeeze]); no audio focus of its
 * own and the sound always decoded (never passed through to the TV), so a picture not selected is truly silent at
 * volume 0; captions off; the video size capped to the picture's part ([MultiviewRules.maxVideo]).
 *
 * A channel that fails or is dropped is tried again by itself, as the one live player does ([LiveReconnect],
 * [LiveRefusal], a stall getting nowhere); only a picture the TV can't decode (its decoders all in use) gives up, with
 * a plain message ([error]), and lets go of its player so the other pictures keep the memory. The one live player
 * ([PlayerHost]) is left as it is: this one only exists while Multiview shows.
 *
 * Main thread only. Logs say what happened to "a picture", never a link or a name.
 */
@OptIn(UnstableApi::class)
class MultiviewPlayer(context: Context, private val onChange: () -> Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    /** The player in use ([player], always the same one) and its delayed work, dropped with it ([PlayerJobs]). */
    private val jobs = PlayerJobs<ExoPlayer>(PlayerJobs.on(main))
    /** [player]'s listener: only that player's news counts. */
    private var hook: Watch? = null
    /** [player]'s number for [PlayerHost.health]. */
    private var serial = 0L
    /** Whether [player]'s own thread still answers. */
    private var beat: ThreadBeat? = null
    private var control: LiveLoadControl? = null
    private var surface: SurfaceView? = null
    /** Whether the picture really moves ([check]); kept across rebuilds, so a new player keeps the channel's tries. */
    private val watch = LivePictureWatch()
    /** [retry] or [reopen] is posted: a recovery is under way, which the watch waits for. */
    private var retryPosted = false
    private var reopenPosted = false
    /** Media3 reported a failed load (elapsedRealtime) and is retrying it by itself. */
    private var loadErrorAt = 0L
    /** What the picture says while its channel shows no picture yet (no tracks, or no picture data); null otherwise. */
    private var note: String? = null
    private var blockedSaid = false

    /** Down to a try every 30 s for want of a picture: the screen needn't stay on for it. */
    var slowNoPicture = false
        private set

    /** The channel this picture plays (null: none, or closed). */
    var source: LiveSession.Source? = null
        private set

    private val reconnect = LiveReconnect()
    private val refusal = LiveRefusal()
    private val stallWatch = LiveStallWatch()
    private var lastState = Player.STATE_IDLE
    /** A jump the picture asked for (a new stream, a reconnect) is under way: its buffering isn't a stall. */
    private var jumping = false
    /** Between a failure and frames playing again. */
    var reconnecting = false
        private set
    /** When [reconnecting] began (elapsedRealtime), for the recovery line. */
    private var reconnectingSince = 0L
    private var waitReason: String? = null

    /** The picture gave up: what it says instead (null while all is well). */
    var error: String? = null
        private set

    private var volume = 0f
    private var memoryStep = 1
    /** Added to each wait before trying again ([MultiviewRules.retryOffsetMs]): the pictures don't all ask at once. */
    private var retryOffset = 0L
    private var maxW = 1280
    private var maxH = 720

    val playing: Boolean get() = player?.isPlaying == true
    val videoSize: VideoSize get() = player?.videoSize ?: VideoSize.UNKNOWN

    /** Waiting with nothing playing: the buffering symbol's question. */
    val waiting: Boolean
        get() {
            val p = player ?: return source != null && error == null && reconnecting
            return source != null && error == null && (!p.isPlaying || (reconnecting && watch.owed)) &&
                (p.playbackState == Player.STATE_BUFFERING || reconnecting || refusal.shown)
        }

    /** Under the buffering symbol once due: the provider's refusal, the slow tries' reason, a wait, or reconnecting. */
    val waitText: String get() = refusal.message() ?: waitReason ?: note ?: "Reconnecting…"
    /** The text is said at once: the provider's refusal, or a wait for the channel's server or picture. */
    val textNow: Boolean get() = refusal.shown || (note != null && !reconnecting)

    /**
     * Plays [source] on [view], in place of whatever this picture played. Waits while pictures are still being let go
     * of ([PlayerHost.retiring]), and asks [PlayerHost.health] before a player is built. [byViewer]: the viewer picked
     * the channel (their one try while the decoder is stuck). [keepTries]: a reconnect, which keeps counting its tries.
     *
     * While it waits, [source] is already the channel wanted: a player still playing another goes at once (its release
     * queued with the others), so nothing of it can open that channel again, and a later open for another channel
     * drops this one.
     */
    fun open(source: LiveSession.Source, view: SurfaceView, byViewer: Boolean = false, keepTries: Boolean = false) {
        dropReopen()
        if (PlayerHost.retiring.busy) {
            if (jobs.owner != null && this.source?.key != source.key) retireLater()
            this.source = source
            PlayerHost.retiring.deferred(this, { this.source === source }) { open(source, view, byViewer, keepTries) }
            return
        }
        this.source = source
        attach(view)
        if (!keepTries) {
            reconnect.reset()
            refusal.opened()
            reconnecting = false
            waitReason = null
            slowNoPicture = false
        }
        error = null
        note = null
        val now = SystemClock.elapsedRealtime()
        // The viewer's one try while the decoder is stuck goes to a new player: only one built since can end it.
        // Nor a player whose thread is blocked: a new stream on it would wait with it for good.
        if (!jobs.holds(source.headers) || PlayerHost.health.viewerTryDue(now, byViewer) ||
            LivePictureWatch.threadBlocked(beat?.silentMs(now) ?: 0L)) jobs.close(::retireNow)
        val g = PlayerHost.health.mayOpen(now, byViewer)
        if (g != DecoderHealth.Gate.Open) {
            hold(g)
            return
        }
        val p = try {
            playerFor(source.headers)
        } catch (e: RuntimeException) {
            // The class only: a failure's own text can hold the stream's address.
            Log.w(TAG, "Multiview: a picture's player couldn't be made (${e.javaClass.simpleName})")
            error = MultiviewRules.CANT_PLAY
            onChange()
            return
        }
        retryPosted = false
        watch.channel(source.key)
        jumping = true
        lastState = Player.STATE_IDLE
        control?.let { it.newStream(); it.squeeze(memoryStep) }
        val prefs = Prefs(app)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(prefs.audioLanguage.ifEmpty { null })
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setMaxVideoSize(maxW, maxH)
            .build()
        p.setMediaItem(PlayerHost.liveMediaItem(source))
        p.prepare()
        p.playWhenReady = true
        startJump()
        onChange()
    }

    /** A jump the picture asked for (a new stream, a reconnect): not a stall, and the watch's first-picture window again. */
    private fun startJump() {
        jumping = true
        blockedSaid = false
        val c = jobs.owner?.videoDecoderCounters?.also { it.ensureUpdated() }
        watch.opened(SystemClock.elapsedRealtime(), c, c?.queuedInputBufferCount ?: 0)
    }

    /** Shows the picture on [view] (a picture keeps its view; set again after the view was made anew). */
    fun attach(view: SurfaceView) {
        if (surface === view) return
        surface?.let { player?.clearVideoSurfaceView(it) }
        surface = view
        player?.setVideoSurfaceView(view)
    }

    /** A let-go player captured for its release ([letGo]), which the caller runs exactly once. */
    class Retired(val p: ExoPlayer, val serial: Long)

    /**
     * The stream stops and the channel is forgotten; the player is handed over, still to be released (null: there was
     * none), its news and pending work already cut off and its sound off. [clearSurface]: the picture is let go of now
     * (not when its thread may be blocked). The view is kept: [open] shows on it again.
     */
    fun retire(clearSurface: Boolean): Retired? {
        PlayerHost.retiring.cancel(this)
        dropReopen()
        var out: Retired? = null
        jobs.close { old ->
            detach(old, clearSurface)
            out = Retired(old, serial)
        }
        player = null
        control = null
        lastState = Player.STATE_IDLE
        jumping = false
        source = null
        error = null
        reconnecting = false
        waitReason = null
        note = null
        retryPosted = false
        loadErrorAt = 0L
        slowNoPicture = false
        reconnect.reset()
        refusal.opened()
        return out
    }

    /**
     * A let-go player's thread may be blocked: its surface is left alone. Its thread is asked once more right now (it
     * may have blocked since it last answered); asked only right before the player is let go of.
     */
    fun suspect(now: Long): Boolean = PlayerHost.health.suspect(now) ||
        beat?.let { it.silentMs(now) >= SUSPECT_SILENT_MS || !it.answers(PlayerHost.PROBE_MS) } == true

    /**
     * The screen is about to go (onPause: Android takes the pictures' surfaces away right after, before onStop). A
     * player whose thread may be blocked ([suspect]) is let go of now, through the timed [letGo] and leaving its
     * surface alone: else Media3 takes that surface from it as it goes and waits up to 2 s on the main thread. It's
     * tried again through the decoder gate as after a timeout, unless the screen stops first ([retire] drops that).
     * A healthy player is left exactly as it is. True when it was let go of.
     */
    fun screenGoing(now: Long): Boolean {
        if (jobs.owner == null || !suspect(now)) return false
        Log.i(TAG, "Multiview: the screen is going while a picture's thread may be blocked; letting go of it first")
        jobs.close { retireNow(it, suspect = true) }
        reconnectAfter("screen going", "The channel stopped", ended = false)
        return true
    }

    /** Heard (1) or silent (0): only the selected picture is heard. */
    fun setVolume(v: Float) {
        if (volume == v) return
        volume = v
        player?.volume = v
    }

    /** How much later than the first picture this one tries again after a failure ([MultiviewRules.retryOffsetMs]). */
    fun setRetryOffset(ms: Long) {
        retryOffset = ms
    }

    /** How far the buffer is held ([MultiviewRules.memoryStep]); applied from the start and whenever it changes. */
    fun setMemoryStep(step: Int) {
        if (memoryStep == step) return
        memoryStep = step
        control?.squeeze(step)
    }

    /** The largest video this picture asks for (its part in the layout); a channel with several sizes plays the one that fits. */
    fun limitVideo(size: IntArray) {
        if (maxW == size[0] && maxH == size[1]) return
        maxW = size[0]
        maxH = size[1]
        player?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setMaxVideoSize(maxW, maxH).build() }
    }

    private fun playerFor(headers: Map<String, String>): ExoPlayer = jobs.open(headers, ::retireNow) {
        val c = LiveLoadControl(LiveBuffer.SMALL)
        c.squeeze(memoryStep)
        val p = PlayerFactory.buildLive(app, headers, passthrough = false, delays = null, buffer = LiveBuffer.SMALL, liveLoadControl = c, audioFocus = false)
        serial = PlayerHost.health.newPlayer()
        beat = ThreadBeat(p.playbackLooper)
        p.volume = volume
        val w = Watch(p)
        p.addListener(w)
        p.addAnalyticsListener(w)
        hook = w
        surface?.let { p.setVideoSurfaceView(it) }
        player = p
        control = c
        p
    }

    /** [old]'s news is cut off and its sound goes; its picture is let go of too when [clear]. */
    private fun detach(old: ExoPlayer, clear: Boolean) {
        hook?.let { old.removeListener(it); old.removeAnalyticsListener(it) }
        hook = null
        beat = null
        old.volume = 0f
        if (clear) surface?.let(old::clearVideoSurfaceView)
    }

    /**
     * [old] is let go of here and now. Released, not just stopped: a stopped player still holds its decoders. Its
     * thread still blocked after, it may hold the surface: that's made anew for the next player.
     */
    private fun retireNow(old: ExoPlayer, suspect: Boolean = suspect(SystemClock.elapsedRealtime())) {
        detach(old, !suspect)
        if (letGo(old, serial, WHO)) surface?.let(::freshSurface)
        dropped()
    }

    /**
     * The player goes now (its news, sound and pending work cut off) and is let go of in a message of its own, after
     * any earlier one ([PlayerHost.retiring]), as when a picture is removed: several pictures found frozen at the same
     * check never hold the screen for all their releases at once. The channel and its tries are kept; an [open] made
     * meanwhile waits for the release.
     */
    private fun retireLater() {
        val v = surface
        jobs.close { old ->
            detach(old, !suspect(SystemClock.elapsedRealtime()))
            val s = serial
            PlayerHost.retiring.add { if (letGo(old, s, WHO) && v != null) freshSurface(v) }
            dropped()
        }
    }

    /** The player was let go of (or is about to be): nothing of it is kept. */
    private fun dropped() {
        player = null
        control = null
        lastState = Player.STATE_IDLE
        jumping = false
        retryPosted = false
        loadErrorAt = 0L
    }

    /**
     * No player may be built now ([DecoderHealth]): waiting for a let-go player's thread, the picture shows as
     * reconnecting and asks again shortly; the decoder stuck, it says so and asks again slowly.
     */
    private fun hold(g: DecoderHealth.Gate) {
        jobs.close(::retireNow)
        val wait = if (g is DecoderHealth.Gate.Wait) {
            startReconnecting(SystemClock.elapsedRealtime())
            g.ms
        } else {
            reconnecting = false
            waitReason = null
            error = DecoderHealth.TEXT
            LiveReconnect.SLOW_MS
        }
        postReopen(wait)
        onChange()
    }

    private fun startReconnecting(now: Long) {
        if (!reconnecting) reconnectingSince = now
        reconnecting = true
    }

    private fun postReopen(wait: Long) {
        main.removeCallbacks(reopen)
        main.postDelayed(reopen, wait)
        reopenPosted = true
    }

    private fun dropReopen() {
        main.removeCallbacks(reopen)
        reopenPosted = false
    }

    /** The picture's channel opened again on a new player, when there's none to try again on (it was let go of). */
    private val reopen = Runnable {
        reopenPosted = false
        val s = source
        val v = surface
        if (s != null && v != null) open(s, v, keepTries = true)
    }

    /** Tries again after a failure or a dropped stream: back to the live edge, prepared again. */
    private val retry = Runnable {
        retryPosted = false
        val p = jobs.owner ?: return@Runnable
        if (letGoBlocked("reconnect due")) return@Runnable
        val g = PlayerHost.health.mayOpen(SystemClock.elapsedRealtime(), false)
        if (g != DecoderHealth.Gate.Open) {
            hold(g)
            return@Runnable
        }
        Log.i(TAG, "Multiview recovery: a picture reconnects (try ${reconnect.attempt})")
        if (p.playbackState == Player.STATE_READY && p.playWhenReady) return@Runnable
        startJump()
        if (p.playbackState == Player.STATE_BUFFERING) p.stop()
        p.seekToDefaultPosition()
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) p.prepare()
        p.playWhenReady = true
    }

    /** [p]'s news. Only the player in use counts: a late event from one let go of is ignored. */
    private inner class Watch(private val p: ExoPlayer) : Player.Listener, AnalyticsListener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!jobs.owns(p)) return
            for (i in 0 until events.size()) if (LiveEvents.publishes(events.get(i))) { onChange(); return }
        }

        override fun onPlayerError(e: PlaybackException) {
            if (!jobs.owns(p)) return
            if (e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT) {
                // The player's own thread didn't answer in time: never asked again, a new player (through the gate).
                Log.i(TAG, "Multiview recovery: a picture's thread didn't answer (op ${DecoderHealth.timeoutOperation(e.cause)}); a new player")
                retireLater()
                reconnectAfter("timeout", "The channel stopped", ended = false)
                return
            }
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                val g = PlayerHost.health.mayOpen(SystemClock.elapsedRealtime(), false)
                if (g != DecoderHealth.Gate.Open) {
                    hold(g)
                    return
                }
                startJump()
                p.seekToDefaultPosition()
                p.prepare()
                return
            }
            // The TV's decoders are all in use (or it can't play this picture): a couple of tries (one may only have
            // been busy a moment), then it says so, and lets go of its player.
            if (e.errorCode in PlayerHost.CANT_DECODE && reconnect.attempt >= PlayerHost.CANT_DECODE_TRIES) {
                Log.i(TAG, "Multiview: a picture gave up, no decoder for it (${e.errorCodeName})")
                jobs.cancel(retry)
                retryPosted = false
                reconnecting = false
                waitReason = null
                jobs.close(::retireNow)
                error = MultiviewRules.NO_DECODER
                onChange()
                return
            }
            val reason = when (e.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Can't reach the channel's server"
                else -> "The channel couldn't be played"
            }
            // The status number and the code's name only: an error's own text can hold the stream's address.
            val code = PlayerFactory.httpCodeOf(e)
            val notAStream = e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            refusal.failed(code, notAStream)
            reconnectAfter(if (notAStream) "channel sent no video stream" else if (code != 0) "${e.errorCodeName} $code" else e.errorCodeName, reason, ended = false,
                decoder = e.errorCode in PlayerHost.DECODER_ERRORS)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!jobs.owns(p)) return
            val now = SystemClock.elapsedRealtime()
            if (!isPlaying) {
                reconnect.notPlaying(now)
                return
            }
            reconnect.playing(now)
            refusal.playing()
            // After the watch's reopen, playing isn't enough: the picture must move ([pictureMoved]).
            if (watch.owed) return
            if (reconnecting) Log.i(TAG, "Multiview recovery: a picture plays again after ${now - reconnectingSince} ms (${reconnect.attempt} tries)")
            reconnecting = false
            waitReason = null
        }

        override fun onPlaybackSuppressionReasonChanged(reason: Int) {
            if (!jobs.owns(p)) return
            if (reason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) watch.rebase()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (!jobs.owns(p)) return
            watch.discontinuity(SystemClock.elapsedRealtime())
        }

        /** Media3 retries a failed load by itself: the watch leaves the picture alone meanwhile. */
        override fun onLoadError(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData, error: IOException, wasCanceled: Boolean) {
            if (!jobs.owns(p) || wasCanceled) return
            loadErrorAt = SystemClock.elapsedRealtime()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (!jobs.owns(p)) return
            noteStall(state)
            if (state == Player.STATE_ENDED && source != null) reconnectAfter("stream ended", "The channel stopped", ended = true)
        }
    }

    /** Ready, then buffering while meant to play, with no jump asked for: a stall, watched every few seconds. */
    private fun noteStall(state: Int) {
        val p = player ?: return
        val was = lastState
        lastState = state
        when (state) {
            Player.STATE_BUFFERING -> if (was == Player.STATE_READY && !jumping && p.playWhenReady) {
                control?.let { it.cushion.stalls++ }
                stallWatch.started(SystemClock.elapsedRealtime(), p.totalBufferedDuration)
                jobs.post(stallCheck, LiveStallWatch.CHECK_MS)
            }
            else -> {
                jumping = false
                jobs.cancel(stallCheck)
            }
        }
    }

    /** While a stall lasts: nothing arriving for a while, so the connection is opened again. */
    private val stallCheck = object : Runnable {
        override fun run() {
            val p = jobs.owner ?: return
            if (p.playbackState != Player.STATE_BUFFERING || !p.playWhenReady || source == null) return
            if (!stallWatch.stuck(SystemClock.elapsedRealtime(), p.totalBufferedDuration)) {
                jobs.post(this, LiveStallWatch.CHECK_MS)
                return
            }
            reconnectAfter("stall", "The channel stopped", ended = true)
        }
    }

    private fun reconnectAfter(what: String, reason: String, ended: Boolean, decoder: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        startReconnecting(now)
        val quick = reconnect.failed(now, ended, decoder)
        // A refused channel: one quick try, then slowly; its message stands in for the reason.
        val wait = (if (refusal.shown) refusal.waitMs() else quick) + retryOffset
        if (reconnect.slow) waitReason = "$reason\nTrying again every ${LiveReconnect.SLOW_MS / 1000} seconds"
        note = null
        Log.i(TAG, "Multiview recovery: a picture's $what; try ${reconnect.attempt} in $wait ms")
        // No player to try again on (it was let go of): the channel is opened again on a new one.
        if (jobs.post(retry, wait)) retryPosted = true else postReopen(wait)
        onChange()
    }

    /**
     * Whether this picture really moves, at [now] (Multiview's one shared check, every [LivePictureWatch.CHECK_MS]).
     * As the one live player's: a wait is said, a picture that never comes or stops is opened again once on a new
     * player, then tried every 30 s.
     */
    fun check(now: Long) {
        val p = jobs.owner ?: return
        val s = source ?: return
        if (error != null) return
        val c = p.videoDecoderCounters?.also { it.ensureUpdated() }
        val tracks = p.currentTracks
        val look = LivePictureWatch.Look(
            counters = c,
            rendered = c?.renderedOutputBufferCount ?: 0,
            skipped = c?.skippedOutputBufferCount ?: 0,
            queued = c?.queuedInputBufferCount ?: 0,
            inits = c?.decoderInitCount ?: 0,
            format = p.videoFormat,
            mode = LivePictureWatch.modeOf(p.playWhenReady, p.playbackSuppressionReason, false, p.surfaceSize.width),
            playing = p.isPlaying,
            tracksKnown = !tracks.isEmpty,
            hasVideo = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
            recovering = retryPosted || reopenPosted || refusal.shown || now - loadErrorAt < LivePictureWatch.LOAD_RETRY_MS,
            silentMs = beat?.silentMs(now) ?: 0L,
        )
        val v = watch.check(now, look)
        judged(p, s, look, v)
        if (jobs.owns(p) && watch.takeMoved()) pictureMoved()
    }

    private fun judged(p: ExoPlayer, s: LiveSession.Source, look: LivePictureWatch.Look, v: LivePictureWatch.Verdict) {
        when (v) {
            LivePictureWatch.Verdict.WAITING_SERVER, LivePictureWatch.Verdict.WAITING_PICTURE -> {
                val server = v == LivePictureWatch.Verdict.WAITING_SERVER
                // Down to the slow tries ("Trying again every 30 seconds") and still nothing: the next try is due.
                if (LivePictureWatch.triesAgain(v, reconnecting && reconnect.slow)) {
                    Log.i(TAG, "Multiview: a picture still waits for its channel (${if (server) "no tracks" else "no picture data"}); trying again in 30 s")
                    slowLane(p, "channel still sends no picture", waitReason?.substringBefore('\n') ?: LivePictureWatch.NO_PICTURE_LINE)
                    return
                }
                val text = if (server) LivePictureWatch.WAITING_SERVER else LivePictureWatch.WAITING_PICTURE
                if (text != note) {
                    Log.i(TAG, "Multiview: a picture waits for its channel (${if (server) "no tracks" else "no picture data"}) 15 s after opening")
                    note = text
                    onChange()
                }
                return
            }
            LivePictureWatch.Verdict.NO_PICTURE -> {
                val counts = "input queued ${look.queued}, decoder starts ${look.inits}"
                if (watch.takeQuick()) {
                    Log.i(TAG, "Multiview: no picture 15 s after a picture opened ($counts); opening it again on a new player")
                    reopenFresh(s)
                } else {
                    Log.i(TAG, "Multiview: no picture 15 s after a picture opened ($counts); trying again every 30 s")
                    slowLane(p, "no picture")
                }
            }
            LivePictureWatch.Verdict.FROZEN -> {
                if (watch.takeQuick()) {
                    Log.i(TAG, "Multiview recovery: a picture stopped (no new frames for 20 s); opening it again on a new player")
                    reopenFresh(s)
                } else {
                    Log.i(TAG, "Multiview recovery: a picture stopped again; trying again every 30 s")
                    slowLane(p, "picture stopped")
                }
            }
            LivePictureWatch.Verdict.BLOCKED -> if (!blockedSaid) {
                blockedSaid = true
                Log.i(TAG, "Multiview: a picture's thread hasn't answered for ${look.silentMs / 1000} s")
            }
            LivePictureWatch.Verdict.SHOWN -> Log.i(TAG, "Multiview: a picture shown in ${watch.shownAfterMs} ms")
            // A wait for Media3's own retry keeps what the picture says.
            LivePictureWatch.Verdict.NONE -> if (look.recovering) return
        }
        if (note != null) {
            note = null
            onChange()
        }
    }

    /**
     * The channel's one quick reopen, on a new player: the old one is let go of in a message of its own, and the new
     * one is built once it has been (through [open]'s waits and the decoder gate).
     */
    private fun reopenFresh(s: LiveSession.Source) {
        val v = surface ?: return
        retireLater()
        open(s, v, keepTries = true)
    }

    /** The quick reopen was used: stopped (never left frozen) and tried every 30 s on the same player. */
    private fun slowLane(p: ExoPlayer, what: String, reason: String = LivePictureWatch.NO_PICTURE_LINE) {
        if (letGoBlocked(what)) return
        p.stop()
        reconnect.toSlow()
        slowNoPicture = true
        reconnectAfter(what, reason, ended = false)
    }

    /**
     * A try on the player itself (the slow lane's, or a reconnect) would go to a thread that hasn't answered for
     * [LivePictureWatch.threadBlocked]: it would wait with that thread for good. The player is let go of instead (in a
     * message of its own, timed: [PlayerHost.health] hears how that went) and the channel opened again through the
     * decoder gate, which waits while the thread stays blocked, then says the decoder isn't responding. True when it was.
     */
    private fun letGoBlocked(what: String): Boolean {
        val silent = beat?.silentMs(SystemClock.elapsedRealtime()) ?: return false
        val s = source
        if (!LivePictureWatch.threadBlocked(silent) || s == null || surface == null) return false
        Log.i(TAG, "Multiview recovery: a picture's $what, but its thread hasn't answered for ${silent / 1000} s; letting go of it")
        reopenFresh(s)
        return true
    }

    /** The picture moved enough to call it recovered: the decoder answers, and the reconnect is over. */
    private fun pictureMoved() {
        PlayerHost.health.progressed(serial)
        slowNoPicture = false
        if (reconnecting) {
            Log.i(TAG, "Multiview recovery: a picture moves again")
            reconnecting = false
            waitReason = null
        }
        onChange()
    }

    private companion object {
        const val TAG = "FirePlayerLive"
        /** A player whose thread hasn't answered for this long is let go of without touching its surface. */
        const val SUSPECT_SILENT_MS = 1_000L
        /** Who a let-go line is about ([letGo]). */
        const val WHO = "Multiview: a picture's"
    }
}
