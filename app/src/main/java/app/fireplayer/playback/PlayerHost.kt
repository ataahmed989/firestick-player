package app.fireplayer.playback

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import app.fireplayer.data.Prefs
import app.fireplayer.live.ui.LivePrefs
import app.fireplayer.player.Delays
import app.fireplayer.player.FilmRoom
import app.fireplayer.player.LiveBuffer
import app.fireplayer.player.PausedRoom
import app.fireplayer.player.PlayerFactory
import app.fireplayer.player.ThreadBeat
import java.io.IOException

/**
 * The app's in-process live player: one [ExoPlayer] for the live channel, shown on whichever [SurfaceView] the
 * screen hands it (the guide's miniature and full screen are the same surface resized, so neither switch touches
 * the stream). Lives for the process; the screen tells it when it starts and stops ([onScreenStarted] /
 * [onScreenStopped]) so no stream stays open in the background.
 *
 * A channel that fails, or that its provider drops, is tried again by itself for as long as the viewer stays on it
 * ([LiveReconnect]: after about 1, 2, 4 and 8 seconds, then every 30), the last frame staying on screen meanwhile
 * ([Status.reconnecting]); only a picture this TV can't decode gives up with a message. Each recovery is logged, and
 * so is how long each channel took to show ([LiveTiming]); never a link or a name.
 *
 * Everything here runs on the main thread; Media3 does its loading and decoding on its own playback threads.
 * VOD keeps its own player in PlayerActivity, untouched.
 */
@OptIn(UnstableApi::class)
class PlayerHost private constructor(context: Context) {

    /** What the screen shows about live playback. */
    data class Status(
        val key: String?,
        val buffering: Boolean,
        val playing: Boolean,
        /** Shown when the channel can't be played at all (a picture this TV can't decode); null while all is well. */
        val error: String?,
        val video: Format?,
        val audio: Format?,
        val videoSize: VideoSize,
        val captions: List<Track>,
        val audioTracks: List<Track>,
        /** The viewer paused the channel. */
        val paused: Boolean = false,
        /** Playing (or paused) behind the live edge: Go live is offered until it's back at live. */
        val behindLive: Boolean = false,
        /** The channel failed or was dropped and is being tried again (until frames play again). */
        val reconnecting: Boolean = false,
        /** Why, and how often it's tried, once the quick tries are used up (to show while [reconnecting]). */
        val waiting: String? = null,
        /**
         * The provider says the channel isn't there or isn't allowed ([LiveRefusal]): what to say, at once and in
         * place of "Reconnecting...", while it's tried again slowly; null otherwise.
         */
        val refused: String? = null,
    )

    data class Track(val groupIndex: Int, val trackIndex: Int, val label: String, val selected: Boolean)

    interface Listener {
        fun onLiveStatus(status: Status)
        /** The captions to show now (empty when off or between lines). */
        fun onLiveCues(cues: List<Cue>) {}
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<Listener>()
    private var player: ExoPlayer? = null
    /** The player in use ([player], always the same one) and its delayed work, dropped with it ([PlayerJobs]). */
    private val jobs = PlayerJobs<ExoPlayer>(PlayerJobs.on(main))
    /** [player]'s listener: only that player's news counts. */
    private var hook: Watch? = null
    /** [player]'s number for [health]. */
    private var serial = 0L
    /** Whether [player]'s own thread still answers (a blocked one's surface is left alone when it's let go of). */
    private var beat: ThreadBeat? = null
    /** The open under way was asked for by the viewer (a channel picked, OK): their one try while the decoder is stuck. */
    private var viewerOpen = false
    /** Whether the picture really moves ([pictureCheck]); one for the host, so a rebuilt player keeps its channel's tries. */
    private val watch = LivePictureWatch()
    /** [retry] is posted on [player]; [reopen] is posted. Either way a recovery is under way: the watch waits for it. */
    private var retryPosted = false
    private var reopenPosted = false
    /** Media3 reported a failed load (elapsedRealtime) and is retrying it by itself: the watch waits for that too. */
    private var loadErrorAt = 0L
    /** What the screen says while the channel shows no picture yet (no tracks, or no picture data); null otherwise. */
    private var pictureNote: String? = null
    /** The thread-silence line was logged for this open. */
    private var blockedSaid = false
    /** The picture out of sight a minute lets go of its video decoder, the sound playing on ([dropPicture]). */
    private val offScreen = LiveOffScreen()
    /** Whether the screen shows the picture ([setPictureSeen]); kept across streams. */
    private var pictureSeen = true
    /** The picture's shape and format when its video was let go of, still told to the screen until it's back. */
    private var heldSize: VideoSize? = null
    private var heldVideo: Format? = null
    /** The Live TV buffer [player] was built with. */
    private var builtBuffer: LiveBuffer? = null
    /** [player]'s buffer rules, for the stall wait, the memory ceiling and the log. */
    private var control: LiveLoadControl? = null
    /** The memory step Fire OS last asked for (see [LiveCushion.stepFor]); back to 0 with each new stream. */
    private var memoryStep = 0
    /** The kind of stream playing (HLS, TS...), for the log. */
    private var kind = "stream"
    /** The player's own estimate of the connection's speed (bits a second; 0 not known yet), for the log. */
    private var bitrateEstimate = 0L
    /** The last playback state seen, to tell a stall (ready, then buffering) from a start. */
    private var lastState = Player.STATE_IDLE
    /** A jump the app asked for (a new stream, Go live, a reconnect) is under way: its buffering isn't a stall. */
    private var jumping = false
    /** When the stall under way began (elapsedRealtime; 0: none). */
    private var stalledAt = 0L
    private val stallWatch = LiveStallWatch()
    /** The next connection queued behind a plain stream the provider closed ([LiveChain]); single view only. */
    private val chain = LiveChain()
    /** The channel [chain]'s minute count is for. */
    private var chainKey: String? = null
    /** The sound and captions playing when the next connection was queued, picked again once it takes over. */
    private var chainAudio: Format? = null
    private var chainCaption: Format? = null
    /** When the item playing first reached READY since its open, jump or take-over (elapsedRealtime; 0: not yet). */
    private var itemReadyAt = 0L
    /** What Media3 does with the decoders at a take-over, for one log line; null when not watching for it. */
    private var takeOverSeen: TakeOverSeen? = null
    private var surface: SurfaceView? = null
    private val reconnect = LiveReconnect()
    private val refusal = LiveRefusal()
    /** Between a failure and frames playing again. */
    private var reconnecting = false
    private var reconnectingSince = 0L
    private var waitReason: String? = null
    private var error: String? = null
    private val timing = LiveTiming()
    /** When the key that asked for the channel being opened was pressed (uptime ms; 0: not known). */
    private var pressedAt = 0L
    /** Captions the viewer turned on stay on from channel to channel (the kind chosen, CC1 or digital, first). */
    private var captionsOn = false
    private var captionsMime: String? = null
    private var cues: List<Cue> = emptyList()
    /** The captions on screen now (for a screen that starts showing them mid-line). */
    val currentCues: List<Cue> get() = cues
    /** Read by the live player's video renderer on the playback thread (see [PlayerFactory.buildLive]). */
    private val delays = Delays()
    /** The channel the audio delay was set on: another channel starts at 0 ms, as each film does. */
    private var delayKey: String? = null

    /**
     * Audio delay (full screen's Audio delay, microseconds; above zero the sound comes later), as the film player's.
     * Changes apply while playing; kept while the same channel plays, back to 0 ms on another channel.
     */
    var audioDelayUs: Long
        get() = delays.audioUs
        set(v) { delays.audioUs = v }

    private val engine = object : LiveSession.Engine {
        override fun open(source: LiveSession.Source) = openStream(source, byViewer = viewerOpen)
        override fun close() = closeStream()
    }

    val session = LiveSession(engine, budget)

    init {
        // Fire OS short of memory while a channel plays: the buffer steps down (and gives memory back) rather than the
        // app being killed. Only the levels sent to the app in front count; a stopped screen has closed its stream.
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level > ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) return
                val step = LiveCushion.stepFor(level)
                if (step <= memoryStep) return
                memoryStep = step
                val c = control ?: return
                c.squeeze(step)
                Log.i(TAG, "Live buffer: memory low (level $level), held to ${c.cushion.capBytes() shr 20} MiB, ${c.allocatedBytes shr 20} MiB loaded")
            }
            override fun onConfigurationChanged(newConfig: Configuration) {}
            @Deprecated("Deprecated in Java") override fun onLowMemory() {}
        })
    }

    val playingKey: String? get() = session.playingKey
    val currentKey: String? get() = session.source?.key

    fun addListener(l: Listener) {
        listeners += l
        l.onLiveStatus(status())
        l.onLiveCues(cues)
    }

    fun removeListener(l: Listener) { listeners -= l }

    /**
     * Plays [source] (or keeps playing it when it already is). [pressedAt] is when the key that asked for it was
     * pressed (KeyEvent.eventTime; 0 when there was none), for the log of how long the channel took to show.
     * [byViewer]: the viewer picked it (false when the app plays the channel last watched by itself).
     */
    fun tune(source: LiveSession.Source, pressedAt: Long = 0L, byViewer: Boolean = true): LiveSession.Tune {
        this.pressedAt = pressedAt
        viewerOpen = byViewer
        var result = session.tune(source)
        if (result == LiveSession.Tune.AlreadyPlaying && streamDead()) {
            // The channel is still ours (its lease is held) but the stream gave up: try it again from the start.
            openStream(source)
            result = LiveSession.Tune.Started
        }
        viewerOpen = false
        this.pressedAt = 0L
        publish()
        return result
    }

    /**
     * Live TV is opening and a channel is about to be tuned (the one last watched, once it's been read): the player
     * is built now, while that's read, rather than when the channel arrives. It holds no decoder until a stream is
     * opened, and is let go again if the screen stops, or a film starts, with nothing tuned. Not while a let-go
     * player's thread may still be blocked ([DecoderHealth]).
     */
    fun warm() {
        if (player == null && session.state == LiveSession.State.IDLE && !health.suspect(SystemClock.elapsedRealtime())) playerFor(emptyMap())
    }

    private fun streamDead(): Boolean {
        val p = player ?: return true
        return error != null || p.playbackState == Player.STATE_IDLE
    }

    /** Shows live video on [view] (the guide's surface). Safe to call again with the same view. */
    fun attach(view: SurfaceView) {
        if (surface === view) return
        surface?.let { player?.clearVideoSurfaceView(it) }
        surface = view
        player?.setVideoSurfaceView(view)
    }

    fun detach(view: SurfaceView) {
        if (surface !== view) return
        player?.clearVideoSurfaceView(view)
        surface = null
    }

    fun onScreenStarted(): Boolean {
        screenOn = true
        val resumed = session.resume()
        publish()
        return resumed
    }

    /**
     * The screen showing live stopped. [owner] is that screen's surface: when another screen has attached its own
     * surface since (a new activity instance), this stale stop is ignored rather than stopping the new one's stream.
     */
    fun onScreenStopped(owner: Any? = null) {
        if (owner != null && surface != null && owner !== surface) return
        screenOn = false
        val had = player != null
        session.suspend()
        // A player built ahead ([warm]) that never got a channel.
        if (player != null && session.state != LiveSession.State.PLAYING) closeStream()
        if (had) collect()
        publish()
    }

    /** The viewer closed live playback, or a film is starting. */
    fun stop() {
        val had = player != null
        session.stop()
        if (player != null) closeStream()
        if (had) collect()
        publish()
    }

    /**
     * The screen is about to go (onPause: Android takes its surface away right after, before onStop). A player whose
     * thread may be blocked ([suspectNow]) is let go of now, through the timed [letGo] and leaving its surface alone:
     * else Media3 takes that surface from it as it goes and waits up to 2 s on the main thread for the blocked thread.
     * It's tried again through the decoder gate as after a timeout, unless the screen stops first (which drops that).
     * A healthy player is left exactly as it is.
     */
    fun screenGoing() {
        if (jobs.owner == null || !suspectNow(SystemClock.elapsedRealtime())) return
        Log.i(TAG, "Live: the screen is going while the player's thread may be blocked; letting go of it first")
        jobs.close { retireAs(it, suspect = true) }
        reconnectAfter("screen going", "The channel stopped", ended = false)
        publish()
    }

    /**
     * A channel's player was let go of for good (stopped, not changed for another): its buffer is back with the TV
     * now, not whenever Android next collects. Not from [closeStream] itself, or every channel change would collect.
     */
    private fun collect() = FilmRoom.made(app, forFilm = false)

    // ---- Playlist and EPG updates (live/SyncGuard.kt) ---------------------------------------------------------------

    /** The live screen is started (between [onScreenStarted] and [onScreenStopped]). */
    var screenOn = false
        private set

    /**
     * An update is about to ask this channel's provider: the stream is closed and its connection lease returned, the
     * channel remembered (as when the screen stops). Returns its key, or null when nothing was playing.
     */
    fun letGoForUpdate(): String? {
        if (session.state != LiveSession.State.PLAYING) return null
        val key = session.source?.key
        session.suspend()
        publish()
        return key
    }

    /** The update is over: the remembered channel plays again, from live. True when it did. */
    fun backAfterUpdate(): Boolean {
        val back = session.resume()
        publish()
        return back
    }

    /**
     * The live picture's sound off ([muted]; its Volume on Home and Search), kept for the players built after (another
     * channel's may be a new one); Live TV's own pages always play with it on.
     */
    var muted = false
        private set

    fun setMuted(muted: Boolean) {
        this.muted = muted
        player?.volume = if (muted) 0f else 1f
    }

    /** Paused by the viewer (not by the app going to the background, which closes the stream). */
    var paused = false
        private set

    /** Behind the live edge since a pause, until Go live or a reconnect brings it back. */
    private var behind = false

    /**
     * A channel paused for long was let go of ([parkPaused]): no player, the channel still the one playing and shown
     * as paused. Play or Go live opens it again, at live.
     */
    private var parked = false
    /** When the channel was paused (elapsedRealtime). */
    private var pausedAt = 0L

    /** Pauses or carries on. A paused channel falls behind live; it keeps its place while the buffer lasts. */
    fun togglePause() {
        if (carryOnParked()) return
        val p = player ?: return
        if (session.playingKey == null) return
        paused = !paused
        if (paused) behind = true
        p.playWhenReady = !paused
        watchPause()
        publish()
    }

    /** The paused channel's clock starts or ends, from every place that pauses it or carries on. */
    private fun watchPause() {
        jobs.cancel(parkPaused)
        // Carrying on: the picture is watched again (its checks stop while paused).
        if (!paused && player != null) jobs.post(pictureCheck, LivePictureWatch.CHECK_MS)
        if (!paused || player == null) return
        pausedAt = SystemClock.elapsedRealtime()
        jobs.post(parkPaused, PausedRoom.LIVE_MS)
    }

    /**
     * Paused for [PausedRoom.LIVE_MS]: a plain stream can't be held past its buffer (it stopped arriving once that
     * was full), so the buffer (up to 64 MiB), the decoder and the connection were kept for nothing. Its player is let
     * go of; the channel stays the one playing, shown as paused, and Play opens it again at live. A channel that can
     * be wound back (a live HLS/DASH window) keeps its place and is left alone.
     */
    private val parkPaused = Runnable {
        val p = player ?: return@Runnable
        if (!paused || session.playingKey == null) return@Runnable
        val seekable = p.isCurrentMediaItemDynamic && p.isCurrentMediaItemSeekable
        if (!PausedRoom.liveSuspends(SystemClock.elapsedRealtime() - pausedAt, seekable)) return@Runnable
        val held = control?.allocatedBytes ?: 0
        closeStream()
        paused = true
        parked = true
        collect()
        Log.i(TAG, "Live: paused ${PausedRoom.LIVE_MS / 60_000} min, player let go with ${held shr 20} MiB loaded; Play opens the channel at live")
        publish()
    }

    /** Play or Go live on a parked channel: it opens again, at live. True when it was parked. */
    private fun carryOnParked(): Boolean {
        if (!parked) return false
        parked = false
        paused = false
        val source = session.source
        if (source != null && session.playingKey != null) openStream(source, byViewer = true)
        publish()
        return true
    }

    /**
     * Back to the live edge: a live HLS/DASH window seeks to its default position; a plain stream (MPEG-TS), which
     * can't seek, is opened again, which is where the provider is now.
     */
    fun goLive() {
        if (carryOnParked()) return
        val p = player ?: return
        val source = session.source ?: return
        if (session.playingKey == null) return
        paused = false
        behind = false
        if (p.isCurrentMediaItemDynamic && p.isCurrentMediaItemSeekable) {
            startJump()
            p.seekToDefaultPosition()
            p.playWhenReady = true
        } else {
            openStream(source, byViewer = true)
        }
        publish()
    }

    /**
     * Live TV buffer was changed (Settings): the channel playing opens again with the new size, one short reload that
     * keeps its sound and captions as picked, its audio delay and its connection. A channel paused, or playing behind
     * live since a pause, keeps its place; like a stopped one, it takes the new size the next time it's opened.
     */
    fun bufferChanged() {
        val source = session.source ?: return
        val p = player ?: return
        if (session.playingKey == null || paused || stillBehind(p)) return
        if (builtBuffer == LivePrefs(app).liveBuffer) return
        keepPicks(p, source)
        // Straight to the stream, not through the session: the channel's connection is already counted.
        openStream(source, byViewer = false)
        publish()
    }

    /** The sound and captions playing before Live TV buffer reopened the channel, to pick again in its new tracks. */
    private var pickAgainKey: String? = null
    private var pickAgainAudio: Format? = null
    private var pickAgainCaption: Format? = null

    /** [source] opens again on a new player: the new player's tracks are new objects, so the sound and captions [p]
     *  plays now are remembered to be found again among them (onTracksChanged). */
    private fun keepPicks(p: ExoPlayer, source: LiveSession.Source) {
        pickAgainKey = source.key
        pickAgainAudio = selectedFormat(p, C.TRACK_TYPE_AUDIO)
        pickAgainCaption = if (captionsOn) selectedFormat(p, C.TRACK_TYPE_TEXT) else null
    }

    private fun selectedFormat(p: ExoPlayer, type: Int): Format? {
        for (g in p.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) if (g.isTrackSelected(i)) return g.getTrackFormat(i)
        }
        return null
    }

    /**
     * The reopened channel's tracks: the sound and captions picked before are picked again (the same track, not just
     * the first of its kind). True when captions were picked here. Each is let go once the tracks of its kind are in.
     */
    private fun pickAgain(p: ExoPlayer, tracks: Tracks): Boolean {
        var captions = false
        val b = p.trackSelectionParameters.buildUpon()
        var changed = false
        for (type in intArrayOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)) {
            val wanted = (if (type == C.TRACK_TYPE_AUDIO) pickAgainAudio else pickAgainCaption) ?: continue
            val groups = tracks.groups.filter { it.type == type }
            if (groups.isEmpty()) continue
            if (type == C.TRACK_TYPE_AUDIO) pickAgainAudio = null else pickAgainCaption = null
            val all = groups.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
            val at = TrackMatch.best(wanted, all.map { (g, i) -> g.getTrackFormat(i) })
            val (group, index) = all.getOrNull(at) ?: continue
            if (group.isTrackSelected(index)) { if (type == C.TRACK_TYPE_TEXT) captions = true; continue }
            if (type == C.TRACK_TYPE_TEXT) {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                captions = true
            }
            b.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            changed = true
        }
        if (changed) p.trackSelectionParameters = b.build()
        return captions
    }

    /** Whether playback is still behind live: a seekable live window says by its offset; a plain stream until reopened. */
    private fun stillBehind(p: ExoPlayer): Boolean {
        if (!behind) return false
        if (!paused && p.isCurrentMediaItemLive && p.isCurrentMediaItemDynamic) {
            val offset = p.currentLiveOffset
            if (offset != C.TIME_UNSET && offset <= LIVE_EDGE_SLACK_MS) behind = false
        }
        return behind
    }

    fun selectCaption(track: Track?) {
        val p = player ?: return
        val b = p.trackSelectionParameters.buildUpon()
        if (track == null) {
            captionsOn = false
            chainCaption = null
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            setCues(emptyList())
        } else {
            val group = p.currentTracks.groups.getOrNull(track.groupIndex) ?: return
            captionsOn = true
            captionsMime = group.getTrackFormat(track.trackIndex).sampleMimeType
            // Picked while the next connection is queued: that's what it picks again.
            chainCaption = group.getTrackFormat(track.trackIndex)
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
        }
        p.trackSelectionParameters = b.build()
    }

    /** A new channel's tracks: captions that were on are turned on again there (the same kind when it has it). */
    private fun keepCaptions(p: ExoPlayer, tracks: Tracks) {
        if (!captionsOn) return
        val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (text.isEmpty() || text.any { it.isSelected }) return
        val language = Prefs(app).subtitleLanguage
        val pick = text.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
            .let { all ->
                // The same kind as before; among those, the default subtitle language first.
                val kind = all.filter { (g, i) -> g.getTrackFormat(i).sampleMimeType == captionsMime }.ifEmpty { all }
                kind.firstOrNull { (g, i) -> language.isNotEmpty() && g.getTrackFormat(i).language?.startsWith(language) == true } ?: kind.firstOrNull()
            } ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(pick.first.mediaTrackGroup, pick.second))
            .build()
    }

    private fun setCues(list: List<Cue>) {
        if (list.isEmpty() && cues.isEmpty()) return
        cues = list
        for (l in listeners.toList()) l.onLiveCues(list)
    }

    fun selectAudio(track: Track) {
        val p = player ?: return
        val group = p.currentTracks.groups.getOrNull(track.groupIndex) ?: return
        chainAudio = group.getTrackFormat(track.trackIndex)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
            .build()
    }

    // ---- The picture out of sight ---------------------------------------------------------------------------------

    /**
     * Whether the screen shows the live picture now (false: covered on Home or Search, or hidden). Out of sight
     * [LiveOffScreen.AFTER_MS], a healthy channel lets go of its video decoder while its sound plays on; seen again,
     * the video comes back at once.
     */
    fun setPictureSeen(seen: Boolean) {
        if (pictureSeen == seen) return
        pictureSeen = seen
        val action = offScreen.seen(seen, SystemClock.elapsedRealtime())
        if (seen) {
            jobs.cancel(dropPicture)
            if (action == LiveOffScreen.Action.BACK) pictureBack()
        } else if (action == LiveOffScreen.Action.ARM) {
            jobs.post(dropPicture, LiveOffScreen.AFTER_MS)
        }
    }

    /** The picture is about to be seen again (the earliest sign of it): its video comes back now if it was let go of. */
    fun pictureComing() {
        if (!offScreen.coming()) return
        pictureBack()
        // Only passing by: still out of sight, so the wait starts again.
        if (!pictureSeen) jobs.post(dropPicture, LiveOffScreen.AFTER_MS)
    }

    /** A new stream while the picture is out of sight: its wait starts (dropped with the player, as all its work). */
    private fun armOffScreen() {
        if (pictureSeen) return
        offScreen.seen(false, SystemClock.elapsedRealtime())
        jobs.post(dropPicture, LiveOffScreen.AFTER_MS)
    }

    /** Out of sight a minute: the video decoder goes if the player is healthy, else it's looked at again a minute on. */
    private val dropPicture = object : Runnable {
        override fun run() {
            val p = jobs.owner ?: return
            // Turning the video off would reopen the queued connection: looked at again once it has taken over.
            if (chain.isQueued) {
                jobs.post(this, LivePictureWatch.CHECK_MS)
                return
            }
            val now = SystemClock.elapsedRealtime()
            val due = offScreen.due(now, open = session.playingKey != null, paused = paused, parked = parked,
                decoderOk = !health.suspect(now), outputMovedAt = watch.lastProgressAt)
            if (!due) {
                if (offScreen.unseen && !offScreen.off) jobs.post(this, LiveOffScreen.AFTER_MS)
                return
            }
            heldSize = p.videoSize.takeIf { it != VideoSize.UNKNOWN }
            heldVideo = p.videoFormat
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            Log.i(TAG, "Live: picture out of sight ${LiveOffScreen.AFTER_MS / 1000} s, its video decoder let go (sound plays on)")
        }
    }

    /**
     * The video comes back. A plain stream (TS) reconnects for it and makes a new video decoder, so it asks [health]
     * first like every open: not now, and the channel opens again through the gate (with its video).
     */
    private fun pictureBack() {
        val p = jobs.owner ?: return
        val g = health.mayOpen(SystemClock.elapsedRealtime(), false)
        if (g != DecoderHealth.Gate.Open) {
            hold(g)
            return
        }
        // The video comes back by reloading the item playing; a connection queued behind it goes (it would be a second one).
        if (chain.isQueued) dropQueued(p)
        startJump()
        timing.back(SystemClock.uptimeMillis())
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build()
    }

    // ---- The stream ----------------------------------------------------------------------------------------------

    /**
     * Opens [source], on the player in use when it suits, else on a new one. Waits while Multiview's pictures are
     * still being let go of ([retiring]): the channel opens once they are, unless the viewer moved on meanwhile.
     * Every open asks [health] first; a player is built only when the decoder may be asked. [byViewer]: the viewer
     * asked for it (their one try while the decoder is stuck). [fresh]: never on the player in use. [keepTries]: a
     * reconnect, which keeps counting its tries.
     */
    private fun openStream(source: LiveSession.Source, byViewer: Boolean = viewerOpen, fresh: Boolean = false, keepTries: Boolean = false) {
        dropReopen()
        val at = pressedAt
        if (retiring.deferred(this, { session.playingKey != null && session.source == source }) {
                pressedAt = at
                openStream(source, byViewer, fresh, keepTries)
                pressedAt = 0L
                publish()
            }) return
        // Tracks to pick again are only for the same channel reopened by Live TV buffer.
        if (source.key != pickAgainKey) { pickAgainAudio = null; pickAgainCaption = null }
        if (!keepTries) {
            reconnect.reset()
            refusal.opened()
            reconnecting = false
            waitReason = null
        }
        error = null
        pictureNote = null
        // A new stream replaces any queued one; another channel starts its minute's count afresh.
        chain.reset(sameChannel = source.key == chainKey)
        chainKey = source.key
        takeOverSeen = null
        // A fresh stream starts at live.
        paused = false
        behind = false
        parked = false
        if (source.key != delayKey) {
            delayKey = source.key
            delays.audioUs = 0L
        }
        // A player that won't be reused is let go of before the decoder is asked for another.
        val key = source.headers to LivePrefs(app).liveBuffer
        val now = SystemClock.elapsedRealtime()
        // The viewer's one try while the decoder is stuck goes to a new player: only one built since can end it.
        // Nor does a player whose thread is blocked: a new stream on it would wait with it for good.
        if (fresh || !jobs.holds(key) || health.viewerTryDue(now, byViewer) ||
            LivePictureWatch.threadBlocked(beat?.silentMs(now) ?: 0L)) jobs.close(::retire)
        watch.channel(source.key)
        val g = health.mayOpen(now, byViewer)
        if (g != DecoderHealth.Gate.Open) {
            hold(g)
            return
        }
        val before = player
        val p = playerFor(source.headers)
        // Its pending work (a retry among it) was dropped with the player's other work.
        retryPosted = false
        kind = LiveTiming.kindOf(Uri.parse(source.url).lastPathSegment)
        timing.opened(SystemClock.uptimeMillis(), pressedAt, kind, before === p)
        // A new stream: no stalls counted, the memory ceiling lifted until Fire OS asks again.
        stalledAt = 0L
        jumping = true
        memoryStep = 0
        control?.let { it.newStream(); it.squeeze(0) }
        // The shared Defaults (Settings › Defaults, the same values films use): the sound in the chosen language when
        // the channel has it, and that language's captions first once captions are on.
        val prefs = Prefs(app)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(prefs.audioLanguage.ifEmpty { null })
            .setPreferredTextLanguage(prefs.subtitleLanguage.ifEmpty { null })
            // A video let go of out of sight comes with every new stream.
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            .build()
        offScreen.reset()
        heldSize = null
        heldVideo = null
        armOffScreen()
        setCues(emptyList())
        p.setMediaItem(mediaItem(source))
        p.prepare()
        p.playWhenReady = true
        startJump()
        jobs.post(pictureCheck, LivePictureWatch.CHECK_MS)
    }

    /**
     * A jump the app asked for (a new stream, Go live, a reconnect): its buffering isn't a stall, and the picture watch
     * starts its first-picture window again, from the decoder's counters as they are now.
     */
    private fun startJump() {
        jumping = true
        itemReadyAt = 0L
        rewatch()
    }

    /** The picture watch starts its first-picture window again (a jump, or the next connection taking over). */
    private fun rewatch() {
        blockedSaid = false
        val c = jobs.owner?.videoDecoderCounters?.also { it.ensureUpdated() }
        watch.opened(SystemClock.elapsedRealtime(), c, c?.queuedInputBufferCount ?: 0)
    }

    private fun closeStream() {
        // Released, not just stopped: a stopped player still holds its decoders, which the film player needs.
        jobs.close(::retire)
        dropReopen()
        retiring.cancel(this)
        jumping = false
        lastState = Player.STATE_IDLE
        timing.clear()
        reconnect.reset()
        refusal.opened()
        reconnecting = false
        waitReason = null
        pictureNote = null
        error = null
        paused = false
        behind = false
        parked = false
        setCues(emptyList())
    }

    /** The live player, built again when a channel needs other headers or the Live TV buffer was changed. */
    private fun playerFor(headers: Map<String, String>): ExoPlayer {
        val buffer = LivePrefs(app).liveBuffer
        return jobs.open(headers to buffer, ::retire) {
            val c = LiveLoadControl(buffer)
            val p = PlayerFactory.buildLive(app, headers, Prefs(app).passthrough, delays, buffer, c)
            control = c
            lastState = Player.STATE_IDLE
            serial = health.newPlayer()
            beat = ThreadBeat(p.playbackLooper)
            // Captions start off; the viewer turns them on from the Captions button (and they then stay on).
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !captionsOn).build()
            val w = Watch(p)
            p.addAnalyticsListener(w)
            p.addListener(w)
            hook = w
            surface?.let { p.setVideoSurfaceView(it) }
            if (muted) p.volume = 0f
            player = p
            builtBuffer = buffer
            p
        }
    }

    /**
     * [old] is let go of (its pending work already dropped): its news first, then the picture (unless its thread may
     * be blocked, when touching the surface could hang the screen), then the player itself ([letGo]). Its thread is
     * asked once more right now, as it may have blocked since it last answered. A let-go player whose thread stays
     * blocked may still hold the surface: it's made anew for the next player.
     */
    private fun retire(old: ExoPlayer) = retireAs(old, suspectNow(SystemClock.elapsedRealtime()))

    /** As [retire], [suspect] already known (the player's thread was just asked). */
    private fun retireAs(old: ExoPlayer, suspect: Boolean) {
        hook?.let { old.removeListener(it); old.removeAnalyticsListener(it) }
        hook = null
        beat = null
        if (!suspect) surface?.let { old.clearVideoSurfaceView(it) }
        if (letGo(old, serial, "Live: a")) surface?.let(::freshSurface)
        player = null
        control = null
        builtBuffer = null
        stalledAt = 0L
        retryPosted = false
        loadErrorAt = 0L
        // The track lists were made from this player's Tracks: none kept past it.
        trackLists.clear()
        chain.reset(sameChannel = true)
        takeOverSeen = null
        itemReadyAt = 0L
        offScreen.reset()
        heldSize = null
        heldVideo = null
    }

    /** [player]'s thread may be blocked: a let-go one still is, it has been silent 1 s, or it doesn't answer now. */
    private fun suspectNow(now: Long): Boolean =
        health.suspect(now) || beat?.let { it.silentMs(now) >= SUSPECT_SILENT_MS || !it.answers(PROBE_MS) } == true

    /**
     * No player may be built now ([DecoderHealth]): the channel stays the one playing, with no player. Waiting for a
     * let-go player's thread, it shows as reconnecting and asks again shortly; the decoder stuck, it says so and asks
     * again slowly (the viewer's OK or another channel asks at once).
     */
    private fun hold(g: DecoderHealth.Gate) {
        jobs.close(::retire)
        timing.clear()
        val wait = if (g is DecoderHealth.Gate.Wait) {
            if (!reconnecting) {
                reconnecting = true
                reconnectingSince = SystemClock.elapsedRealtime()
            }
            error = null
            g.ms
        } else {
            reconnecting = false
            waitReason = null
            error = DecoderHealth.TEXT
            LiveReconnect.SLOW_MS
        }
        postReopen(wait)
        publish()
    }

    /** The channel playing opened again on a new player, when there's none to try again on (it was let go of). */
    private val reopen = Runnable {
        reopenPosted = false
        val s = session.source
        if (s != null && session.playingKey != null) openStream(s, byViewer = false, keepTries = true)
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

    private fun mediaItem(source: LiveSession.Source): MediaItem = liveMediaItem(source)

    /** Reconnects after an error or a dropped stream: back to the live edge, prepared again. */
    private val retry = Runnable {
        retryPosted = false
        val p = jobs.owner ?: return@Runnable
        if (letGoBlocked(p, "reconnect due")) return@Runnable
        // Reconnecting acts on the item playing alone.
        dropQueued(p)
        val g = health.mayOpen(SystemClock.elapsedRealtime(), false)
        if (g != DecoderHealth.Gate.Open) {
            hold(g)
            return@Runnable
        }
        Log.i(TAG, "Live recovery: reconnecting (try ${reconnect.attempt})")
        // Reconnecting lands at the live edge: whatever was behind has recalibrated itself.
        behind = false
        paused = false
        // A stall that came back by itself while the wait ran: nothing to reconnect.
        if (p.playbackState == Player.STATE_READY && p.playWhenReady) return@Runnable
        startJump()
        // A stall that got nowhere still holds its dead connection: stopped first, so preparing opens a new one.
        if (p.playbackState == Player.STATE_BUFFERING) p.stop()
        p.seekToDefaultPosition()
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) p.prepare()
        p.playWhenReady = true
    }

    /** [p]'s news. Only the player in use counts: a late event from one let go of (or being let go of) is ignored. */
    private inner class Watch(private val p: ExoPlayer) : Player.Listener, AnalyticsListener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!jobs.owns(p)) return
            // Captions and timed metadata alone change nothing the screen is told (captions have their own path).
            for (i in 0 until events.size()) if (LiveEvents.publishes(events.get(i))) { publish(); return }
        }

        /** A new picture or sound format (no player event says so): the details shown follow it, once. */
        override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
            if (!jobs.owns(p)) return
            takeOverSeen?.input(eventTime, video = true, decoderReuseEvaluation)
            publish()
        }

        override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
            if (!jobs.owns(p)) return
            takeOverSeen?.input(eventTime, video = false, decoderReuseEvaluation)
            publish()
        }

        override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            if (jobs.owns(p)) takeOverSeen?.audioTrack(eventTime)
        }

        /**
         * The queued connection is the one playing now ([LiveChain]): the one that ended leaves the list, the sound
         * and captions picked are found again in its tracks, and its picture is watched as a new stream's.
         */
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!jobs.owns(p) || reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
            val now = SystemClock.elapsedRealtime()
            if (p.currentMediaItemIndex > 0) p.removeMediaItems(0, p.currentMediaItemIndex)
            if (!chain.isQueued) return
            chain.transitioned(now)
            // The new connection starts where the provider is now: live again.
            if (!paused) behind = false
            pickAgainKey = session.source?.key
            pickAgainAudio = chainAudio
            pickAgainCaption = chainCaption
            // Not a position jump to wait out: a new stream, whose first picture is watched for (a frozen one isn't hidden).
            rewatch()
            itemReadyAt = 0L
            if (p.playbackState == Player.STATE_READY) tookOver(p, now)
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!jobs.owns(p)) return
            if (!tracks.isEmpty) timing.tracks(SystemClock.uptimeMillis())
            // Reopened by Live TV buffer: the captions picked before, rather than the first of their kind.
            if (!pickAgain(p, tracks)) keepCaptions(p, tracks)
        }

        override fun onCues(cueGroup: CueGroup) {
            if (!jobs.owns(p)) return
            setCues(if (captionsOn) cueGroup.cues else emptyList())
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!jobs.owns(p)) return
            // Another app took the sound for good (its film or music started): the channel paused itself, and shows as
            // paused, as if the viewer had paused it. (A moment's loss, Alexa answering, doesn't come here: the player
            // waits and carries on by itself; see onPlaybackSuppressionReasonChanged.)
            // The same when the sound's way out goes (the TV or sound bar switched off or over, headphones
            // disconnected): the player pauses itself then too (setHandleAudioBecomingNoisy). That pause showed
            // nowhere: a still picture that said it was playing, and a first Play/Pause press that did nothing.
            if (!LivePause.byItself(reason)) return
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) Log.i(TAG, "Live: paused itself, the sound's output went away")
            paused = !playWhenReady
            if (paused) behind = true
            watchPause()
            publish()
        }

        override fun onPlayerError(e: PlaybackException) {
            if (!jobs.owns(p)) return
            if (e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT) {
                // The player's own thread didn't answer in time: never asked again, a new player (through the gate).
                Log.i(TAG, "Live recovery: the player's thread didn't answer (op ${DecoderHealth.timeoutOperation(e.cause)}); a new player")
                jobs.close(::retire)
                reconnectAfter("timeout", "The channel stopped", ended = false)
                return
            }
            // The queued next connection failed (refused, or no stream): as if the stream had ended, never a refusal.
            val sourceError = (e as? ExoPlaybackException)?.type == ExoPlaybackException.TYPE_SOURCE
            if (chain.afterError(chain.isQueued, sourceError) == LiveChain.After.ENDED_PATH) {
                dropQueued(p)
                val http = PlayerFactory.httpCodeOf(e)
                Log.i(TAG, "Live: the next connection failed (${e.errorCodeName}${if (http != 0) " $http" else ""})")
                reconnectAfter("stream ended", "The channel stopped", ended = true)
                return
            }
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                val g = health.mayOpen(SystemClock.elapsedRealtime(), false)
                if (g != DecoderHealth.Gate.Open) {
                    hold(g)
                    return
                }
                // Fell out of the live window (a long stall or pause): back to the live edge, silently.
                Log.i(TAG, "Live recovery: behind the live window; ${diagnosis(p)}; back to the live edge")
                startJump()
                p.seekToDefaultPosition()
                p.prepare()
                return
            }
            val reason = when (e.errorCode) {
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The channel isn't available right now"
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Can't reach the channel's server"
                in CANT_DECODE -> "This TV can't play this channel's picture"
                else -> "The channel couldn't be played"
            }
            // A picture this TV can't decode won't get better by asking again: a couple of tries (the decoder may only
            // have been busy), then it says so. Anything else is tried for as long as the viewer stays on the channel.
            if (e.errorCode in CANT_DECODE && reconnect.attempt >= CANT_DECODE_TRIES) {
                Log.i(TAG, "Live recovery: gave up after ${reconnect.attempt} tries (${e.errorCodeName})")
                jobs.cancel(retry)
                retryPosted = false
                reconnecting = false
                waitReason = null
                error = reason
                publish()
                return
            }
            // A refusal (404, 403...) is said in plain words and tried again slowly; a server or network error is
            // "Reconnecting..." as before. The status number only: an error's own text can hold the stream's address.
            val code = PlayerFactory.httpCodeOf(e)
            val notAStream = e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            refusal.failed(code, notAStream)
            // The code's name only: an error's own text can hold the stream's address.
            reconnectAfter(if (notAStream) "not a video stream" else if (code != 0) "${e.errorCodeName} $code" else e.errorCodeName, reason, ended = false,
                decoder = e.errorCode in DECODER_ERRORS)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!jobs.owns(p)) return
            val now = SystemClock.elapsedRealtime()
            if (!isPlaying) {
                reconnect.notPlaying(now)
                return
            }
            reconnect.playing(now)
            if (refusal.shown) Log.i(TAG, if (refusal.code == LiveRefusal.NOT_A_STREAM) "Live recovery: the channel that sent no video stream plays"
                else "Live recovery: the channel the provider refused (${refusal.code}) plays")
            refusal.playing()
            // After the watch's reopen, playing isn't enough: the picture must move ([pictureMoved]).
            if (reconnecting && !watch.owed) {
                Log.i(TAG, "Live recovery: playing again after ${now - reconnectingSince} ms (${reconnect.attempt} tries)")
                reconnecting = false
                waitReason = null
            }
        }

        override fun onRenderedFirstFrame() {
            if (!jobs.owns(p)) return
            timing.firstFrame(SystemClock.uptimeMillis())?.let { Log.i(TAG, it) }
        }

        override fun onPlaybackSuppressionReasonChanged(reason: Int) {
            if (!jobs.owns(p)) return
            // A moment's loss of the sound (Alexa answering): the player holds the picture and carries on from its
            // buffer afterwards, as far behind the broadcast as the answer took. Go live is offered then, as after a
            // pause (a live window that catches up counts as live again by itself, see stillBehind).
            if (reason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS && session.playingKey != null) {
                behind = true
                publish()
            }
            // Held back no more: the picture watch takes its baselines again (nothing moved meanwhile, by design).
            if (reason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) watch.rebase()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (!jobs.owns(p)) return
            watch.discontinuity(SystemClock.elapsedRealtime())
        }

        /** Media3 retries a failed load by itself: the watch leaves the channel alone meanwhile. */
        override fun onLoadError(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData, error: IOException, wasCanceled: Boolean) {
            if (!jobs.owns(p) || wasCanceled) return
            loadErrorAt = SystemClock.elapsedRealtime()
        }

        /**
         * A plain stream's one load finished: the provider closed it (an HLS/DASH piece carries its format, and is not
         * counted). How much was loaded ahead then is how long it plays on before it ends (for the log).
         */
        override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
            if (!jobs.owns(p)) return
            val mediaLoad = mediaLoadData.dataType == C.DATA_TYPE_MEDIA && mediaLoadData.trackFormat == null
            val currentPeriod = eventTime.mediaPeriodId != null && eventTime.mediaPeriodId == eventTime.currentMediaPeriodId
            if (!mediaLoad || !currentPeriod) return
            val ahead = p.totalBufferedDuration
            val now = SystemClock.elapsedRealtime()
            val source = session.source
            // Only a plain stream's own load: one connection that the provider closed, everything it sent now loaded.
            val progressive = mediaLoadData.trackType == C.TRACK_TYPE_UNKNOWN && !p.isCurrentMediaItemDynamic &&
                kind != "HLS" && kind != "DASH"
            if (source != null && session.playingKey != null && chain.shouldChain(progressive, mediaLoad, currentPeriod,
                    p.mediaItemCount, if (itemReadyAt == 0L) 0L else now - itemReadyAt, paused || !p.playWhenReady,
                    !health.suspect(now), now)) {
                queueNext(p, source, eventTime, now)
                Log.i(TAG, "Live: the provider ended the stream ($ahead ms loaded ahead); the next connection is queued")
                return
            }
            Log.i(TAG, "Live: the provider ended the stream with $ahead ms loaded ahead")
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (!jobs.owns(p)) return
            if (state == Player.STATE_READY) timing.ready(SystemClock.uptimeMillis())
            noteStall(state)
            // A live channel doesn't end: the provider dropped the stream. Reconnect, almost at once the first time
            // (what was loaded has played out), then with the same back-off as errors.
            if (state != Player.STATE_ENDED || session.playingKey == null) return
            reconnectAfter("stream ended", "The channel stopped", ended = true)
        }

        override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
            if (!jobs.owns(p)) return
            this@PlayerHost.bitrateEstimate = bitrateEstimate
        }

        /** How long the picture's decoder took to start, for the channel's timing line (once a channel, never per frame). */
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            if (!jobs.owns(p)) return
            timing.decoder(initializationDurationMs)
        }
    }

    /**
     * Ready, then buffering while meant to play, with no jump asked for: a stall. Each gets one log line, and once it
     * plays on, another; the stall wait grows on the same stream ([LiveCushion]) and a stall with nothing arriving is
     * reconnected ([stallCheck]).
     */
    private fun noteStall(state: Int) {
        val p = player ?: return
        val c = control
        val was = lastState
        lastState = state
        val now = SystemClock.elapsedRealtime()
        when (state) {
            Player.STATE_BUFFERING -> if (was == Player.STATE_READY && !jumping && p.playWhenReady && session.playingKey != null && c != null) {
                if (chain.inGrace(now)) {
                    // Waiting for the next connection to take over: not a stall, but a dead one is still reopened.
                    chain.stalled(now)
                } else {
                    c.cushion.stalls++
                    stalledAt = now
                    Log.i(TAG, "Live rebuffer ${c.cushion.stalls}: up to ${c.takePeakMs()} ms was loaded ahead before it; " +
                        "${diagnosis(p)}; ${if (p.isLoading) "loading" else "not loading"}; " +
                        "plays on at ${c.cushion.afterStallNeedUs(0) / 1000} ms loaded")
                }
                stallWatch.started(now, p.totalBufferedDuration)
                jobs.post(stallCheck, LiveStallWatch.CHECK_MS)
            }
            Player.STATE_READY -> {
                jumping = false
                jobs.cancel(stallCheck)
                if (itemReadyAt == 0L) itemReadyAt = now
                if (chain.awaitingReady) tookOver(p, now)
                if (stalledAt != 0L) {
                    Log.i(TAG, "Live rebuffer over after ${now - stalledAt} ms; ${diagnosis(p)}")
                    stalledAt = 0L
                }
                c?.takePeakMs()
            }
            else -> {
                jumping = false
                jobs.cancel(stallCheck)
                stalledAt = 0L
            }
        }
    }

    /**
     * The provider closed the plain stream playing: a second copy of the channel is queued behind it ([LiveChain]),
     * opened by Media3 while what was loaded plays out. The sound and captions playing are remembered for it.
     */
    private fun queueNext(p: ExoPlayer, source: LiveSession.Source, eventTime: AnalyticsListener.EventTime, now: Long) {
        chainAudio = selectedFormat(p, C.TRACK_TYPE_AUDIO)
        chainCaption = if (captionsOn) selectedFormat(p, C.TRACK_TYPE_TEXT) else null
        val c = p.videoDecoderCounters?.also { it.ensureUpdated() }
        takeOverSeen = TakeOverSeen(eventTime.mediaPeriodId, c, c?.decoderInitCount ?: 0, c?.decoderReleaseCount ?: 0)
        // At the moment it's queued: a link handed out now (never one kept from before).
        p.addMediaItem(liveMediaItem(source))
        chain.queued(now)
        control?.cushion?.takeOver = true
    }

    /** The next connection reached READY: the wait is over; what the decoders did is logged a moment later. */
    private fun tookOver(p: ExoPlayer, now: Long) {
        val waited = chain.tookOver(now)
        control?.cushion?.takeOver = false
        itemReadyAt = now
        Log.i(TAG, "Live: the next connection took over after $waited ms waiting")
        if (takeOverSeen != null) jobs.post(takeOverRecord, LiveChain.RECORD_MS) else jobs.cancel(takeOverRecord)
    }

    /** Only the item playing stays: a queued next connection (and the take-over under way) goes. */
    private fun dropQueued(p: ExoPlayer) {
        val i = p.currentMediaItemIndex
        val n = p.mediaItemCount
        if (i + 1 < n) p.removeMediaItems(i + 1, n)
        if (i > 0) p.removeMediaItems(0, i)
        chain.reset(sameChannel = true)
        control?.cushion?.takeOver = false
        takeOverSeen = null
        jobs.cancel(takeOverRecord)
    }

    /** A take-over's decoders, as Media3 really handled them (kept, flushed or made again): one line, counts only. */
    private val takeOverRecord = Runnable {
        val p = jobs.owner ?: return@Runnable
        val seen = takeOverSeen ?: return@Runnable
        takeOverSeen = null
        val c = p.videoDecoderCounters?.also { it.ensureUpdated() }
        // A renderer enabled again has new counters, from 0.
        val same = c != null && c === seen.counters
        val inits = (c?.decoderInitCount ?: 0) - if (same) seen.inits else 0
        val releases = (c?.decoderReleaseCount ?: 0) - if (same) seen.releases else 0
        Log.i(TAG, "Live: take-over decoders: video ${reuseOf(seen.videoSeen, seen.video)}, inits +$inits, releases +$releases; " +
            "sound ${reuseOf(seen.audioSeen, seen.audio)}, new AudioTrack ${seen.audioTracks}")
    }

    private fun reuseOf(seen: Boolean, e: DecoderReuseEvaluation?): String {
        if (!seen) return "no new format"
        if (e == null) return "made again (none to keep)"
        val what = when (e.result) {
            DecoderReuseEvaluation.REUSE_RESULT_YES_WITHOUT_RECONFIGURATION -> "kept"
            DecoderReuseEvaluation.REUSE_RESULT_YES_WITH_RECONFIGURATION -> "reconfigured"
            DecoderReuseEvaluation.REUSE_RESULT_YES_WITH_FLUSH -> "flushed"
            else -> "made again"
        }
        return "$what (reasons 0x${Integer.toHexString(e.discardReasons)})"
    }

    /**
     * What the decoders did once the next connection was read: the first new picture and sound format after the one
     * queued from ([from], the item that was playing), and the AudioTracks made for it.
     */
    private class TakeOverSeen(val from: Any?, val counters: DecoderCounters?, val inits: Int, val releases: Int) {
        var videoSeen = false
        var video: DecoderReuseEvaluation? = null
        var audioSeen = false
        var audio: DecoderReuseEvaluation? = null
        var audioTracks = 0

        fun input(t: AnalyticsListener.EventTime, video: Boolean, e: DecoderReuseEvaluation?) {
            if (t.mediaPeriodId == from) return
            if (video && !videoSeen) { videoSeen = true; this.video = e }
            if (!video && !audioSeen) { audioSeen = true; audio = e }
        }

        fun audioTrack(t: AnalyticsListener.EventTime) {
            if (t.mediaPeriodId != from) audioTracks++
        }
    }

    /** What the log needs to tell one stall from another (never the address). */
    private fun diagnosis(p: ExoPlayer): String {
        val offset = p.currentLiveOffset
        val video = p.videoFormat?.bitrate ?: Format.NO_VALUE
        return "estimate ${bitrateEstimate / 1000} kbps" +
            (if (video != Format.NO_VALUE) ", video ${video / 1000} kbps" else "") +
            ", live offset " + (if (offset == C.TIME_UNSET) "n/a" else "$offset ms") +
            ", $kind" + (if (memoryStep > 0) ", memory step $memoryStep" else "")
    }

    /** While a stall lasts, every few seconds: nothing has arrived for a while, so the connection is opened again. */
    private val stallCheck = object : Runnable {
        override fun run() {
            val p = jobs.owner ?: return
            if (p.playbackState != Player.STATE_BUFFERING || !p.playWhenReady || session.playingKey == null) return
            val now = SystemClock.elapsedRealtime()
            // How fast the stall refills, once (the log only; nothing acts on it).
            stallWatch.refillPerS(now, p.totalBufferedDuration)?.let {
                Log.i(TAG, "Live rebuffer: refill ${String.format(java.util.Locale.US, "%.2f", it)} s per s over the first ${LiveStallWatch.REFILL_AFTER_MS / 1000}+ s")
            }
            if (!stallWatch.stuck(now, p.totalBufferedDuration)) {
                jobs.post(this, LiveStallWatch.CHECK_MS)
                return
            }
            Log.i(TAG, "Live recovery: stalled with nothing arriving for ${LiveStallWatch.LIMIT_MS} ms; ${diagnosis(p)}")
            stalledAt = 0L
            reconnectAfter("stall", "The channel stopped", ended = true)
        }
    }

    /**
     * Every [LivePictureWatch.CHECK_MS] while a channel is meant to play: whether its picture really moves, from the
     * video decoder's counters. Not while paused or showing a message; dropped with the player.
     */
    private val pictureCheck = object : Runnable {
        override fun run() {
            val p = jobs.owner ?: return
            val source = session.source
            if (session.playingKey == null || source == null || paused || error != null) return
            val now = SystemClock.elapsedRealtime()
            val c = p.videoDecoderCounters?.also { it.ensureUpdated() }
            val tracks = p.currentTracks
            val look = LivePictureWatch.Look(
                counters = c,
                rendered = c?.renderedOutputBufferCount ?: 0,
                skipped = c?.skippedOutputBufferCount ?: 0,
                queued = c?.queuedInputBufferCount ?: 0,
                inits = c?.decoderInitCount ?: 0,
                format = p.videoFormat,
                mode = LivePictureWatch.modeOf(p.playWhenReady, p.playbackSuppressionReason, offScreen.off, p.surfaceSize.width),
                playing = p.isPlaying,
                tracksKnown = !tracks.isEmpty,
                hasVideo = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
                recovering = retryPosted || reopenPosted || refusal.shown || now - loadErrorAt < LivePictureWatch.LOAD_RETRY_MS,
                silentMs = beat?.silentMs(now) ?: 0L,
            )
            judged(p, source, look, watch.check(now, look))
            if (watch.takeMoved()) pictureMoved()
            // A reopen on a new player posted that player's own check.
            if (jobs.owns(p)) jobs.post(this, LivePictureWatch.CHECK_MS)
        }
    }

    /** What the watch said of [p]'s picture, acted on. Logs carry counts only. */
    private fun judged(p: ExoPlayer, source: LiveSession.Source, look: LivePictureWatch.Look, v: LivePictureWatch.Verdict) {
        when (v) {
            LivePictureWatch.Verdict.WAITING_SERVER, LivePictureWatch.Verdict.WAITING_PICTURE -> {
                val server = v == LivePictureWatch.Verdict.WAITING_SERVER
                // Down to the slow tries ("Trying again every 30 seconds") and still nothing: the next try is due.
                if (LivePictureWatch.triesAgain(v, reconnecting && reconnect.slow)) {
                    Log.i(TAG, "Live: still waiting for the channel (${if (server) "no tracks" else "no picture data"}); trying again in 30 s")
                    slowLane(p, "still no picture", waitReason?.substringBefore('\n') ?: LivePictureWatch.NO_PICTURE_LINE)
                    return
                }
                val text = if (server) LivePictureWatch.WAITING_SERVER else LivePictureWatch.WAITING_PICTURE
                if (text != pictureNote) {
                    Log.i(TAG, "Live: waiting for the channel (${if (server) "no tracks" else "no picture data"}) 15 s after opening")
                    pictureNote = text
                    publish()
                }
                return
            }
            LivePictureWatch.Verdict.NO_PICTURE -> {
                val counts = "input queued ${look.queued}, decoder starts ${look.inits}"
                if (watch.takeQuick()) {
                    Log.i(TAG, "Live: no picture 15 s after opening ($counts); opening it again on a new player")
                    reopenFresh(p, source)
                } else {
                    Log.i(TAG, "Live: no picture 15 s after opening ($counts); trying again every 30 s")
                    slowLane(p, "no picture")
                }
            }
            LivePictureWatch.Verdict.FROZEN -> {
                if (watch.takeQuick()) {
                    Log.i(TAG, "Live recovery: the picture stopped (no new frames for 20 s); opening it again on a new player")
                    reopenFresh(p, source)
                } else {
                    Log.i(TAG, "Live recovery: the picture stopped again; trying again every 30 s")
                    slowLane(p, "picture stopped")
                }
            }
            LivePictureWatch.Verdict.BLOCKED -> if (!blockedSaid) {
                blockedSaid = true
                Log.i(TAG, "Live: the player's thread hasn't answered for ${look.silentMs / 1000} s")
            }
            // A wait for Media3's own retry keeps what the screen says.
            LivePictureWatch.Verdict.NONE -> if (look.recovering) return
            LivePictureWatch.Verdict.SHOWN -> Unit
        }
        if (pictureNote != null) {
            pictureNote = null
            publish()
        }
    }

    /** The channel's one quick reopen: on a new player (through the decoder gate), its sound and captions kept. */
    private fun reopenFresh(p: ExoPlayer, source: LiveSession.Source) {
        keepPicks(p, source)
        openStream(source, byViewer = false, fresh = true, keepTries = true)
        publish()
    }

    /**
     * The quick reopen was used: stopped (never left frozen) and tried again every 30 s on the same player, saying
     * why. Stopped first: its isPlaying news settles the tries, which would otherwise undo [LiveReconnect.toSlow].
     */
    private fun slowLane(p: ExoPlayer, what: String, reason: String = LivePictureWatch.NO_PICTURE_LINE) {
        if (letGoBlocked(p, what)) return
        p.stop()
        reconnect.toSlow()
        reconnectAfter(what, reason, ended = false)
        publish()
    }

    /**
     * A try on [p] itself (the slow lane's, or a reconnect) would go to a thread that hasn't answered for
     * [LivePictureWatch.threadBlocked]: it would wait with that thread for good. [p] is let go of instead, through the
     * timed [letGo] (so [health] hears how that went), and the channel opened again through the decoder gate: that
     * waits while the thread stays blocked, then says the decoder isn't responding ([Status.error]). True when it was.
     */
    private fun letGoBlocked(p: ExoPlayer, what: String): Boolean {
        val silent = beat?.silentMs(SystemClock.elapsedRealtime()) ?: return false
        val s = session.source
        if (!LivePictureWatch.threadBlocked(silent) || s == null || session.playingKey == null) return false
        Log.i(TAG, "Live recovery: $what, but the player's thread hasn't answered for ${silent / 1000} s; letting go of it")
        reopenFresh(p, s)
        return true
    }

    /** The picture moved enough to call it recovered: the decoder answers, and the reconnect is over. */
    private fun pictureMoved() {
        health.progressed(serial)
        if (reconnecting) {
            Log.i(TAG, "Live recovery: picture back after ${SystemClock.elapsedRealtime() - reconnectingSince} ms")
            reconnecting = false
            waitReason = null
        }
        publish()
    }

    /**
     * The channel is tried again after [LiveReconnect]'s wait; the screen is told it's waiting ([Status.reconnecting],
     * published with the player's other news) and, once the quick tries are used up, why ([Status.waiting]).
     */
    private fun reconnectAfter(what: String, reason: String, ended: Boolean, decoder: Boolean = false) {
        jobs.owner?.let { dropQueued(it) }
        val now = SystemClock.elapsedRealtime()
        if (!reconnecting) {
            reconnecting = true
            reconnectingSince = now
        }
        val quick = reconnect.failed(now, ended, decoder)
        // A refused channel: one quick try, then slowly (LiveRefusal.waitMs); its message stands in for the reason.
        val wait = if (refusal.shown) refusal.waitMs() else quick
        if (reconnect.slow) waitReason = "$reason\nTrying again every ${LiveReconnect.SLOW_MS / 1000} seconds"
        pictureNote = null
        Log.i(TAG, "Live recovery: $what; try ${reconnect.attempt} in $wait ms")
        // No player to try again on (it was let go of): the channel is opened again on a new one.
        if (jobs.post(retry, wait)) retryPosted = true else postReopen(wait)
    }

    private fun publish() {
        val s = status()
        for (l in listeners.toList()) l.onLiveStatus(s)
    }

    fun status(): Status {
        val p = player
        val lists = trackLists.of(p?.currentTracks ?: Tracks.EMPTY)
        return Status(
            key = session.playingKey,
            buffering = p?.playbackState == Player.STATE_BUFFERING,
            // After the watch's reopen, playing counts once the picture moves.
            playing = p?.isPlaying == true && !watch.owed,
            error = error,
            // The video let go of out of sight: the picture's shape as it was, until the returned one's is known.
            video = p?.videoFormat ?: heldVideo,
            audio = p?.audioFormat,
            videoSize = p?.videoSize?.takeIf { it != VideoSize.UNKNOWN } ?: heldSize ?: VideoSize.UNKNOWN,
            captions = lists.first,
            audioTracks = lists.second,
            paused = paused && session.playingKey != null,
            behindLive = p != null && session.playingKey != null && stillBehind(p),
            reconnecting = reconnecting && session.playingKey != null,
            waiting = waitReason ?: pictureNote.takeIf { !reconnecting },
            refused = if (session.playingKey != null && error == null) refusal.message() else null,
        )
    }

    /** The caption and sound lists, made once per Tracks (a status is made on every publish). */
    private val trackLists = SameInstance<Tracks, Pair<List<Track>, List<Track>>> { tracksOf(it, C.TRACK_TYPE_TEXT) to tracksOf(it, C.TRACK_TYPE_AUDIO) }

    private fun tracksOf(tracks: Tracks, type: Int): List<Track> = buildList {
        tracks.groups.forEachIndexed { gi, g ->
            if (g.type != type) return@forEachIndexed
            for (ti in 0 until g.length) {
                if (!g.isTrackSupported(ti)) continue
                val f = g.getTrackFormat(ti)
                val label = f.label ?: captionName(f) ?: f.language?.let { java.util.Locale(it).displayLanguage.takeIf { d -> d.isNotBlank() } } ?: "Track ${size + 1}"
                add(Track(gi, ti, label, g.isTrackSelected(ti)))
            }
        }
    }

    /** TV closed captions found in the picture (the extractor drops the labels they were declared with). */
    private fun captionName(f: Format): String? = when (f.sampleMimeType) {
        MimeTypes.APPLICATION_CEA608, MimeTypes.APPLICATION_MP4CEA608 -> "CC" + (if (f.accessibilityChannel in 1..4) f.accessibilityChannel else 1)
        MimeTypes.APPLICATION_CEA708 -> "Digital captions"
        else -> null
    }

    companion object {
        private const val TAG = "FirePlayerLive"
        /** Errors that say this TV can't decode the channel's picture, and how often such a channel is tried again. */
        internal val CANT_DECODE = setOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        )
        internal const val CANT_DECODE_TRIES = 2
        /** A picture that failed to decode mid-stream: tried again quickly once ([LiveReconnect.DECODER_FIRST_MS]), then as any failure. */
        internal val DECODER_ERRORS = setOf(PlaybackException.ERROR_CODE_DECODING_FAILED)
        /** Within this of the live edge counts as live again (the player itself sits a few seconds back). */
        private const val LIVE_EDGE_SLACK_MS = 20_000L
        /** A player whose thread hasn't answered for this long is let go of without touching its surface. */
        private const val SUSPECT_SILENT_MS = 1_000L
        /** How long a player's thread is waited for, once, right before it's let go of (a healthy one answers in ms). */
        internal const val PROBE_MS = 100L

        /** Every stream the app opens counts here, per provider account. */
        val budget = ConnectionBudget()

        /** Multiview's pictures being let go of, one per message; new streams wait for them ([Retiring]). */
        val retiring by lazy { val h = Handler(Looper.getMainLooper()); Retiring { h.post(it) } }

        /** Whether the TV's video decoder still answers, from the players let go of ([DecoderHealth]). */
        val health = DecoderHealth { Log.i(TAG, it) }

        /**
         * A channel's stream as Media3 opens it (the live player and Multiview's pictures alike). A live window (HLS/DASH)
         * is never played faster than it arrives to close in on the live edge: Media3's default speeds up to 1.03x until
         * it sits at its target offset, eating the cushion that rides out a late segment. It still slows down (to 0.97x)
         * to back away from the edge after a stall.
         */
        fun liveMediaItem(source: LiveSession.Source): MediaItem {
            val uri = Uri.parse(source.url)
            val path = uri.lastPathSegment?.lowercase() ?: ""
            val b = MediaItem.Builder().setUri(uri).setMediaId(source.key)
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMaxPlaybackSpeed(1f).build())
            when {
                path.endsWith(".m3u8") || path.endsWith(".m3u") -> b.setMimeType(MimeTypes.APPLICATION_M3U8)
                path.endsWith(".mpd") -> b.setMimeType(MimeTypes.APPLICATION_MPD)
            }
            return b.build()
        }

        @Volatile private var instance: PlayerHost? = null

        fun get(context: Context): PlayerHost =
            instance ?: synchronized(this) { instance ?: PlayerHost(context).also { instance = it } }

        /** The host if live playback was ever used in this process. */
        fun peek(): PlayerHost? = instance
    }
}
