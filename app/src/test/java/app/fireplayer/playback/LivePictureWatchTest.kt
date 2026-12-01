package app.fireplayer.playback

import app.fireplayer.playback.LivePictureWatch.Mode
import app.fireplayer.playback.LivePictureWatch.Verdict
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePictureWatchTest {

    /** Stand-ins for a decoder's counters objects and video formats: only their identity counts. */
    private val a = Any()
    private val b = Any()
    private val f1 = Any()
    private val f2 = Any()

    private fun look(
        c: Any? = a, rendered: Int = 0, skipped: Int = 0, queued: Int = 0, inits: Int = 1, format: Any? = f1,
        mode: Mode = Mode.VISIBLE, playing: Boolean = true, tracksKnown: Boolean = true, hasVideo: Boolean = true,
        recovering: Boolean = false, silentMs: Long = 0L,
    ) = LivePictureWatch.Look(c, rendered, skipped, queued, inits, format, mode, playing, tracksKnown, hasVideo, recovering, silentMs)

    /** Looks every 4 s from [from] to [to] (both included), each made by [at]; the verdicts by time. */
    private fun run(w: LivePictureWatch, from: Long, to: Long, at: (Long) -> LivePictureWatch.Look): Map<Long, Verdict> {
        val out = LinkedHashMap<Long, Verdict>()
        var t = from
        while (t <= to) {
            out[t] = w.check(t, at(t))
            t += LivePictureWatch.CHECK_MS
        }
        return out
    }

    private fun Map<Long, Verdict>.at(v: Verdict) = filterValues { it == v }.keys.toList()

    /** A watch whose picture showed at 4 s and moved (25 frames a second) on every look up to [until]. */
    private fun movingUntil(until: Long, c: Any = a): LivePictureWatch {
        val w = LivePictureWatch()
        w.channel("a")
        w.opened(0, null, 0)
        val v = run(w, 4_000, until) { t -> look(c, rendered = (t / 40).toInt(), queued = (t / 40).toInt() + 10) }
        assertEquals(Verdict.SHOWN, v[4_000])
        return w
    }

    private fun frames(t: Long) = (t / 40).toInt()

    // ---- Before the first frame --------------------------------------------------------------------------------

    @Test fun firstFrameWithinTheWindowIsShownOnce() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        assertEquals(Verdict.NONE, w.check(4_000, look(rendered = 0, queued = 5)))
        assertEquals(Verdict.SHOWN, w.check(8_000, look(rendered = 12, queued = 30)))
        assertEquals(8_000L, w.shownAfterMs)
        val after = run(w, 12_000, 60_000) { t -> look(rendered = 12 + frames(t - 8_000), queued = 30 + frames(t)) }
        assertTrue(after.values.all { it == Verdict.NONE })
    }

    @Test fun noTracksFor15SecondsSaysWaitingAndNeverReopens() {
        val w = LivePictureWatch()
        w.channel("a")
        w.opened(0, null, 0)
        val v = run(w, 4_000, 60_000) { look(c = null, tracksKnown = false, hasVideo = false) }
        assertTrue(v.filterKeys { it < 15_000 }.values.all { it == Verdict.NONE })
        assertTrue(v.filterKeys { it >= 15_000 }.values.all { it == Verdict.WAITING_SERVER })
        assertTrue(w.takeQuick())
    }

    @Test fun tracksButNoVideoInputSaysWaitingForThePicture() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 20_000) { look(queued = 0) }
        assertEquals(listOf(16_000L, 20_000L), v.at(Verdict.WAITING_PICTURE))
        assertTrue(v.at(Verdict.NO_PICTURE).isEmpty())
    }

    @Test fun fedButNothingOutFor15SecondsIsNoPictureCountedFromFirstInput() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 44_000) { t -> look(queued = if (t < 12_000) 0 else 30) }
        assertEquals(listOf(16_000L, 20_000L, 24_000L), v.at(Verdict.WAITING_PICTURE))
        // The first at 28 s (15 s after the first input at 12 s), the next at least 15 s after it.
        assertEquals(listOf(28_000L, 44_000L), v.at(Verdict.NO_PICTURE))
    }

    @Test fun alexaBeforeTheFirstFrameRestartsTheWindow() {
        // Suppressed from 6 to 30 s (looks 8-28 s), visible from 32 s; fed from the start, nothing out.
        fun mode(t: Long) = if (t in 6_000..30_000) Mode.SUPPRESSED else Mode.VISIBLE
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 60_000) { t ->
            if (t == 32_000L) w.rebase() // the suppression ended (the glue's onPlaybackSuppressionReasonChanged)
            look(queued = 10, mode = mode(t), playing = mode(t) == Mode.VISIBLE)
        }
        assertTrue(v.filterKeys { it <= 44_000 }.values.all { it == Verdict.NONE })
        assertEquals(48_000L, v.at(Verdict.NO_PICTURE).first())
        assertTrue(v.at(Verdict.NO_PICTURE).first() >= 47_000)

        // The same, but it renders at 36 s: shown.
        val w2 = LivePictureWatch()
        w2.opened(0, null, 0)
        val v2 = run(w2, 4_000, 40_000) { t -> look(rendered = if (t >= 36_000) 30 else 0, queued = 10, mode = mode(t)) }
        assertEquals(listOf(36_000L), v2.at(Verdict.SHOWN))
    }

    // ---- Suppression, buffering, hidden, off ---------------------------------------------------------------------

    @Test fun alexaWhilePlayingNeverFreezesAndRebaselinesOnResume() {
        // Moving until 100 s; Alexa answers from 104 to 136 s (even if it still claimed to play); back at 140 s with
        // the same frame until 156 s (catching up from its buffer), then moving again.
        val w = movingUntil(100_000)
        val v = run(w, 104_000, 300_000) { t ->
            val suppressed = t in 104_000..136_000
            if (t == 140_000L) w.rebase()
            look(rendered = if (t <= 156_000) frames(100_000) else frames(t), mode = if (suppressed) Mode.SUPPRESSED else Mode.VISIBLE)
        }
        assertTrue(v.at(Verdict.FROZEN).isEmpty())

        // Control: visible and playing throughout with the same frame: frozen at its 20 s look.
        val c = movingUntil(100_000)
        val vc = run(c, 104_000, 136_000) { look(rendered = frames(100_000)) }
        assertEquals(listOf(120_000L), vc.at(Verdict.FROZEN))
    }

    @Test fun everySuppressionReasonPausesTheWatch() {
        for (reason in 1..4) assertEquals(Mode.SUPPRESSED, LivePictureWatch.modeOf(true, reason, false, 1920))
        assertEquals(Mode.SUPPRESSED, LivePictureWatch.modeOf(true, Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS, false, 1920))
        assertEquals(Mode.HIDDEN, LivePictureWatch.modeOf(true, 0, false, 0))
        assertEquals(Mode.HIDDEN, LivePictureWatch.modeOf(true, 0, false, -1))
        assertEquals(Mode.VIDEO_OFF, LivePictureWatch.modeOf(true, 0, true, 1920))
        assertEquals(Mode.OFF, LivePictureWatch.modeOf(false, 1, true, 0))
        assertEquals(Mode.VISIBLE, LivePictureWatch.modeOf(true, Player.PLAYBACK_SUPPRESSION_REASON_NONE, false, 1920))
    }

    @Test fun bufferingStallIsNeverFrozen() {
        val w = movingUntil(20_000)
        // Buffering (not playing) from 24 to 84 s with the same frame.
        val stall = run(w, 24_000, 84_000) { look(rendered = frames(20_000), playing = false) }
        assertTrue(stall.values.all { it == Verdict.NONE })
        // It plays on (from between 84 and 88 s) but the frame stays: frozen 20 s after the last look it wasn't playing.
        val after = run(w, 88_000, 120_000) { look(rendered = frames(20_000)) }
        assertEquals(listOf(104_000L), after.at(Verdict.FROZEN))
    }

    @Test fun hiddenSurfaceNeverRaisesAVerdictButCountsDecoderOutput() {
        val w = movingUntil(20_000)
        // Hidden from 24 to 140 s: nothing rendered; the decoder's output, skipped, rises until 80 s, then stops.
        val v = run(w, 24_000, 140_000) { t ->
            look(rendered = frames(20_000), skipped = frames(minOf(t, 80_000)), mode = Mode.HIDDEN)
        }
        assertTrue(v.values.all { it == Verdict.NONE })
        assertEquals(80_000L, w.lastProgressAt)
    }

    @Test fun backFromHiddenStartsAFreshWindow() {
        val w = movingUntil(20_000)
        run(w, 24_000, 296_000) { look(rendered = frames(20_000), mode = Mode.HIDDEN) }
        // Shown again at 300 s, the same frame: no freeze judged before 20 s have passed since.
        val v = run(w, 300_000, 340_000) { look(rendered = frames(20_000)) }
        assertEquals(320_000L, v.at(Verdict.FROZEN).first())
    }

    @Test fun videoOffIsNeverJudged() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 300_000) { look(queued = 50, mode = Mode.VIDEO_OFF) }
        assertTrue(v.values.all { it == Verdict.NONE })
        // Opened again with video on: the usual rules.
        w.opened(300_000, a, 50)
        val v2 = run(w, 304_000, 320_000) { look(queued = 90) }
        assertEquals(listOf(320_000L), v2.at(Verdict.NO_PICTURE))
    }

    @Test fun radioIsNeverJudged() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 600_000) { look(c = null, hasVideo = false, playing = true) }
        assertTrue(v.values.all { it == Verdict.NONE })
    }

    // ---- Frozen ------------------------------------------------------------------------------------------------

    @Test fun frozenOutputWhilePlayingIsFrozenOnce() {
        // The 27 Nov case: playing, said to be fine, the same frame (5400) for good.
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        run(w, 4_000, 40_000) { t -> look(rendered = (t * 5_400 / 40_000).toInt(), queued = 6_000) }
        val stuck = look(rendered = 5_400, queued = 6_000)
        val first = run(w, 44_000, 56_000) { stuck } // up to 16 s
        assertTrue(first.values.all { it == Verdict.NONE })
        assertEquals(Verdict.NONE, w.check(59_900, stuck)) // 19.9 s
        assertEquals(Verdict.FROZEN, w.check(60_000, stuck))
        val next = run(w, 64_000, 76_000) { stuck } + (79_900L to w.check(79_900, stuck))
        assertTrue(next.values.all { it == Verdict.NONE })
        assertEquals(Verdict.FROZEN, w.check(80_000, stuck))
    }

    @Test fun droppedAndFlushSkippedOutputDoNotCountWhenVisible() {
        // Dropped buffers aren't an input at all; skipped output rises by 40 a look while nothing is rendered.
        val w = movingUntil(20_000)
        val v = run(w, 24_000, 44_000) { t -> look(rendered = frames(20_000), skipped = ((t - 20_000) / 100).toInt()) }
        assertEquals(listOf(40_000L), v.at(Verdict.FROZEN))
    }

    @Test fun seekFlushSkipsDoNotCountAndDiscontinuityHolds30s() {
        val w = movingUntil(100_000)
        w.discontinuity(100_000)
        val v = run(w, 104_000, 140_000) { t -> look(rendered = frames(100_000), skipped = ((t - 100_000) / 100).toInt()) }
        assertEquals(listOf(132_000L), v.at(Verdict.FROZEN))
    }

    @Test fun videoFormatChangeHoldsFrozenFor30s() {
        val w = movingUntil(196_000)
        // At 200 s the video's format changes (and it moved up to then); the same frame after.
        assertEquals(Verdict.NONE, w.check(200_000, look(rendered = frames(200_000), format = f2)))
        val v = run(w, 204_000, 240_000) { look(rendered = frames(200_000), format = f2) }
        assertEquals(listOf(232_000L), v.at(Verdict.FROZEN))
    }

    @Test fun timestampJumpOfTenSecondsIsNotFrozen() {
        val w = movingUntil(20_000)
        // A jump of 10.4 s in the stream's timestamps: the frame holds that long, then it moves again.
        val v = run(w, 24_000, 120_000) { t -> look(rendered = if (t < 30_400) frames(20_000) else frames(t - 10_400)) }
        assertTrue(v.at(Verdict.FROZEN).isEmpty())
    }

    @Test fun aGapBetweenLooksRebaselines() {
        val w = movingUntil(4_000)
        // No looks from 4 to 60 s (the screen was busy): nothing judged on the gap itself.
        assertEquals(Verdict.NONE, w.check(60_000, look(rendered = frames(4_000))))
        val v = run(w, 64_000, 84_000) { look(rendered = frames(4_000)) }
        assertEquals(listOf(80_000L), v.at(Verdict.FROZEN))
    }

    // ---- Counters belong to one decoder ------------------------------------------------------------------------

    @Test fun newCountersObjectStartsFromZero() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        assertEquals(Verdict.SHOWN, w.check(4_000, look(c = a, rendered = 1_000)))
        w.check(8_000, look(c = a, rendered = 2_000))
        // A new decoder's counters at 5: progress, though 5 is far below the old 2000.
        assertEquals(Verdict.NONE, w.check(12_000, look(c = b, rendered = 5)))
        assertEquals(12_000L, w.lastProgressAt)
        assertEquals(12_000L, w.countersSeenAt)
    }

    @Test fun aResetDoesNotHideAFreeze() {
        val w = movingUntil(40_000)
        // At 44 s the counters are a new object at 0, and stay there while playing.
        val v = run(w, 44_000, 80_000) { look(c = b, rendered = 0) }
        val frozen = v.at(Verdict.FROZEN)
        assertEquals(60_000L, frozen.first())
        assertTrue(frozen.first() - 44_000 <= 20_000)
    }

    @Test fun reusedDecoderWithZeroInitsCountsAsWorking() {
        // The decoder was reused for this channel (no new start: inits 0); its frames from the last channel don't count.
        val w = LivePictureWatch()
        w.opened(0, a, 50)
        assertEquals(Verdict.NONE, w.check(4_000, look(c = a, rendered = 1_000, queued = 60, inits = 0)))
        assertEquals(Verdict.SHOWN, w.check(8_000, look(c = a, rendered = 1_030, queued = 90, inits = 0)))

        // Input queued with no output, no decoder start: no picture all the same.
        val n = LivePictureWatch()
        n.opened(0, null, 0)
        val v = run(n, 4_000, 20_000) { look(c = b, rendered = 0, queued = 80, inits = 0) }
        assertEquals(listOf(20_000L), v.at(Verdict.NO_PICTURE))

        // Decoder starts never change a verdict.
        for (inits in listOf(0, 1, 7)) {
            val x = LivePictureWatch()
            x.opened(0, null, 0)
            assertEquals(v, run(x, 4_000, 20_000) { look(c = b, rendered = 0, queued = 80, inits = inits) })
        }
    }

    @Test fun initCountsOfDifferentPlayersAreNeverCompared() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val first = run(w, 4_000, 8_000) { t -> look(c = a, rendered = frames(t), inits = 3) }
        // A new player: its decoder has started once (1 < 3); its counters start from 0.
        w.opened(10_000, null, 0)
        val second = run(w, 12_000, 40_000) { t -> look(c = b, rendered = frames(t - 10_000), inits = 1) }
        assertTrue((first.values + second.values).all { it == Verdict.SHOWN || it == Verdict.NONE })
        assertEquals(listOf(4_000L), first.at(Verdict.SHOWN))
        assertEquals(listOf(12_000L), second.at(Verdict.SHOWN))
        assertEquals(12_000L, w.countersSeenAt)
    }

    // ---- The player's thread -----------------------------------------------------------------------------------

    @Test fun threadSilenceIsBlockedUntilTheWindowEnds() {
        // Nothing fed; the thread silent from 8 s on.
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 16_000) { t -> look(c = null, tracksKnown = false, silentMs = if (t >= 8_000) t - 4_000 else 0) }
        assertEquals(listOf(8_000L, 12_000L), v.at(Verdict.BLOCKED))
        assertEquals(16_000L, v.at(Verdict.NO_PICTURE).first())

        // It answers again at 12 s: the window isn't restarted (fed from 4 s, nothing out), so the verdict comes 15 s
        // after the first input, as if it had never been silent.
        val x = LivePictureWatch()
        x.opened(0, null, 0)
        val vx = run(x, 4_000, 40_000) { t -> look(queued = 20, silentMs = if (t == 8_000L) 4_000 else 0) }
        assertEquals(listOf(8_000L), vx.at(Verdict.BLOCKED))
        assertEquals(20_000L, vx.at(Verdict.NO_PICTURE).first())
    }

    @Test fun aThreadThatKeepsFallingSilentStillGetsAVerdict() {
        // Fed from the start, nothing out; the thread blocks for 4-6 s in each call, silent on every other look.
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 40_000) { t -> look(queued = 20, silentMs = if ((t / 4_000) % 2 == 0L) 4_000 else 0) }
        assertEquals(8_000L, v.at(Verdict.BLOCKED).first())
        // Silent when the window ends (15 s): no picture, as for a thread silent throughout (D13).
        assertEquals(16_000L, v.at(Verdict.NO_PICTURE).first())

        // After its first frame: the same frame from 20 s, silent on every other look: frozen 20 s on.
        val f = movingUntil(20_000)
        val vf = run(f, 24_000, 60_000) { t -> look(rendered = frames(20_000), silentMs = if ((t / 4_000) % 2 == 0L) 4_000 else 0) }
        assertEquals(40_000L, vf.at(Verdict.FROZEN).first())
    }

    @Test fun aBlockedThreadAfterFramesStillFreezes() {
        val w = movingUntil(20_000)
        val v = run(w, 24_000, 40_000) { t -> look(rendered = frames(20_000), silentMs = t - 20_000) }
        assertEquals(listOf(24_000L, 28_000L, 32_000L, 36_000L), v.at(Verdict.BLOCKED))
        assertEquals(listOf(40_000L), v.at(Verdict.FROZEN))
    }

    @Test fun onlyAThreadSilentForTheWindowsThresholdCountsAsBlocked() {
        assertFalse(LivePictureWatch.threadBlocked(0L))
        assertFalse(LivePictureWatch.threadBlocked(LivePictureWatch.SILENT_MS - 1))
        assertTrue(LivePictureWatch.threadBlocked(LivePictureWatch.SILENT_MS))
        assertTrue(LivePictureWatch.threadBlocked(167_000L))
    }

    @Test fun aSecondFreezeOnABlockedThreadLetsGoInsteadOfTheSlowLane() {
        // The quick reopen already used, then the thread blocks for good at 20 s (the bench's "block"): the freeze
        // can't go to the slow lane on that player, every try there would wait with its thread.
        val w = movingUntil(20_000)
        assertTrue(w.takeQuick())
        val v = run(w, 24_000, 40_000) { t -> look(rendered = frames(20_000), silentMs = t - 20_000) }
        assertEquals(listOf(40_000L), v.at(Verdict.FROZEN))
        assertFalse(w.takeQuick())
        assertTrue(LivePictureWatch.threadBlocked(40_000L - 20_000L))
        // Each later try sees the thread still silent: let go of, never prepared again.
        assertTrue(LivePictureWatch.threadBlocked(70_000L - 20_000L))

        // The same second freeze with a thread that answers (a channel sending nothing): its slow lane, same player.
        val h = movingUntil(20_000)
        assertTrue(h.takeQuick())
        val vh = run(h, 24_000, 40_000) { look(rendered = frames(20_000), silentMs = 0L) }
        assertEquals(listOf(40_000L), vh.at(Verdict.FROZEN))
        assertFalse(h.takeQuick())
        assertFalse(LivePictureWatch.threadBlocked(0L))
    }

    @Test fun noPictureAfterTheQuickReopenWithABlockedThreadLetsGo() {
        // Nothing out after the reopen, the thread silent from 4 s: NO_PICTURE at the window's end (D13), and the
        // slow lane is not taken on that player.
        val w = LivePictureWatch()
        w.channel("a")
        assertTrue(w.takeQuick())
        w.opened(0, null, 0)
        var silentAtVerdict = 0L
        val v = run(w, 4_000, 16_000) { t -> look(queued = 20, silentMs = t - 4_000).also { if (t == 16_000L) silentAtVerdict = it.silentMs } }
        assertEquals(listOf(16_000L), v.at(Verdict.NO_PICTURE))
        assertFalse(w.takeQuick())
        assertTrue(LivePictureWatch.threadBlocked(silentAtVerdict))
    }

    // ---- Recovery: never alongside another, one quick reopen per channel -----------------------------------------

    @Test fun noVerdictWhileARetryIsPendingOrRefused() {
        val w = LivePictureWatch()
        w.opened(0, null, 0)
        val v = run(w, 4_000, 44_000) { t -> look(queued = 30, recovering = t < 44_000) }
        assertTrue(v.filterKeys { it < 44_000 }.values.all { it == Verdict.NONE })
        assertEquals(Verdict.NO_PICTURE, v[44_000])

        val f = movingUntil(20_000)
        val vf = run(f, 24_000, 48_000) { t -> look(rendered = frames(20_000), recovering = t < 48_000) }
        assertTrue(vf.filterKeys { it < 48_000 }.values.all { it == Verdict.NONE })
        assertEquals(Verdict.FROZEN, vf[48_000])
    }

    @Test fun oneQuickReopenPerChannelEpisode() {
        val w = LivePictureWatch()
        w.channel("a")
        assertTrue(w.takeQuick())
        assertTrue(w.owed)
        assertFalse(w.takeQuick())
        w.channel("a")
        assertFalse(w.takeQuick())
        // The new player built for the reopen keeps it used.
        w.opened(1_000, null, 0)
        assertFalse(w.takeQuick())
        assertTrue(w.owed)
    }

    @Test fun anotherChannelStartsANewEpisode() {
        val w = LivePictureWatch()
        w.channel("a")
        assertTrue(w.takeQuick())
        w.channel("b")
        assertFalse(w.owed)
        assertTrue(w.takeQuick())
    }

    @Test fun steadyFramesGiveTheAllowanceBack() {
        val w = LivePictureWatch()
        w.channel("a")
        assertTrue(w.takeQuick())
        w.opened(0, null, 0)
        var r = 0
        // Moving on every look for 60 s, then a look without: still used.
        var t = 4_000L
        while (t <= 64_000) { r += 100; w.check(t, look(rendered = r)); t += 4_000 }
        w.check(68_000, look(rendered = r))
        assertFalse(w.takeQuick())
        // Moving on every look from 72 s: not yet 2 minutes on at 188 s, back at 192 s.
        t = 72_000L
        while (t <= 188_000) { r += 100; w.check(t, look(rendered = r)); t += 4_000 }
        assertFalse(w.takeQuick())
        r += 100
        w.check(192_000, look(rendered = r))
        assertTrue(w.takeQuick())
    }

    @Test fun aChannelThatStopsSoonAfterEachReopenGetsOneNewPlayer() {
        // Plays 12 s after each open, then stops: the quick reopen (a new player) once, then the slow tries only.
        val w = LivePictureWatch()
        w.channel("a")
        val quick = ArrayList<Boolean>()
        var t = 0L
        repeat(10) {
            val c = Any()
            w.opened(t, null, 0)
            val v = run(w, t + 4_000, t + 40_000) { at -> look(c = c, rendered = if (at <= t + 12_000) frames(at - t) else frames(12_000)) }
            assertEquals(listOf(t + 32_000), v.at(Verdict.FROZEN))
            quick += w.takeQuick()
            t += 40_000
        }
        assertEquals(1, quick.count { it })
    }

    @Test fun movingNeedsMeaningfulFramesNotReadiness() {
        val w = LivePictureWatch()
        w.channel("a")
        assertTrue(w.takeQuick())
        w.opened(0, null, 0)
        // Ready and playing, the first frame shown: not moving yet.
        assertEquals(Verdict.SHOWN, w.check(4_000, look(rendered = 10)))
        assertFalse(w.takeMoved())
        assertTrue(w.owed)
        w.check(8_000, look(rendered = 24))
        assertFalse(w.takeMoved())
        w.check(12_000, look(rendered = 25))
        assertTrue(w.takeMoved())
        assertFalse(w.owed)
        assertFalse(w.takeMoved())
        w.check(16_000, look(rendered = 500))
        assertFalse(w.takeMoved())
        // Once per open.
        w.opened(20_000, null, 0)
        w.check(24_000, look(c = b, rendered = 30))
        assertTrue(w.takeMoved())
    }

    @Test fun repeatedFreezesNeverSilenceTheWatch() {
        val w = LivePictureWatch()
        w.channel("a")
        val quick = ArrayList<Boolean>()
        var t = 0L
        repeat(5) { i ->
            // Opened (the reopen, then each slow try), a few frames, then the same frame.
            val c = Any()
            w.opened(t, null, 0)
            val v = run(w, t + 4_000, t + 40_000) { at -> look(c = c, rendered = if (at <= t + 8_000) frames(at - t) else frames(8_000)) }
            assertEquals("freeze ${i + 1}", listOf(t + 28_000), v.at(Verdict.FROZEN))
            quick += w.takeQuick()
            t += 60_000
        }
        assertEquals(listOf(true, false, false, false, false), quick)
        // Plays steadily again: the allowance is back after two minutes of it.
        w.opened(t, null, 0)
        run(w, t + 4_000, t + 120_000) { at -> look(c = a, rendered = frames(at - t)) }
        assertFalse(w.takeQuick())
        run(w, t + 124_000, t + 128_000) { at -> look(c = a, rendered = frames(at - t)) }
        assertTrue(w.takeQuick())
    }

    // ---- Across jumps of the same channel --------------------------------------------------------------------------

    @Test fun aFreezeIsNotHiddenByTheChannelDroppingEvery16Seconds() {
        // Shown and moving until 20 s; then the same frame while it says it plays, and the next connection takes over
        // (a new open of the same channel) every 16 s, each starting the usual windows again.
        val w = movingUntil(20_000)
        val v = LinkedHashMap<Long, Verdict>()
        var t = 24_000L
        while (t <= 120_000) {
            if (t % 16_000 == 0L) w.opened(t, a, 100)
            v[t] = w.check(t, look(rendered = frames(20_000), queued = 100 + (t / 40).toInt()))
            t += 4_000
        }
        // Meant to move since 20 s: frozen once 35 s of it have added up, again 35 s on.
        assertEquals(listOf(56_000L, 92_000L), v.at(Verdict.FROZEN))
    }

    @Test fun aReconnectThatOnlyWaitsForDataNeverAddsUp() {
        // Dropped every 16 s, buffering (not playing) until the next drop, nothing fed: only waiting, never a verdict.
        val w = movingUntil(20_000)
        val v = LinkedHashMap<Long, Verdict>()
        var t = 24_000L
        while (t <= 200_000) {
            if (t % 16_000 == 0L) w.opened(t, a, 100)
            v[t] = w.check(t, look(rendered = frames(20_000), queued = 100, playing = false, recovering = t % 16_000 == 0L))
            t += 4_000
        }
        assertTrue(v.at(Verdict.FROZEN).isEmpty())
        assertTrue(v.at(Verdict.NO_PICTURE).isEmpty())
    }

    @Test fun aHealthyChannelThatDropsOftenIsNeverJudged() {
        val w = movingUntil(20_000)
        var t = 24_000L
        while (t <= 300_000) {
            if (t % 16_000 == 0L) w.opened(t, a, 0)
            assertTrue(w.check(t, look(rendered = frames(t))) in setOf(Verdict.NONE, Verdict.SHOWN))
            t += 4_000
        }
    }

    @Test fun mediasOwnRetryWindowCoversATryThatHangsUntilItsTimeout() {
        // Media3 waits up to 5 s between its tries, and a try can hang until the 10 s connect or read timeout.
        assertTrue(LivePictureWatch.LOAD_RETRY_MS >= 5_000 + 10_000)
        // Two errors 15 s apart (a try that hung until its timeout): the watch still waits at every look between.
        val errorAt = 5_000L
        for (now in 5_000L..20_000L step 1_000) assertTrue(now - errorAt < LivePictureWatch.LOAD_RETRY_MS)
    }

    @Test fun aWaitDuringTheSlowTriesIsTheNextTry() {
        // After the slow lane's try, a stream with tracks but no picture data says it waits on every look from 15 s.
        val w = LivePictureWatch()
        w.channel("a")
        w.opened(0, null, 0)
        val v = run(w, 4_000, 60_000) { look(queued = 0, playing = false) }
        val waits = v.at(Verdict.WAITING_PICTURE)
        assertEquals(16_000L, waits.first())
        // Down to the slow tries: the first wait is the next try; before them it's text only.
        assertTrue(LivePictureWatch.triesAgain(Verdict.WAITING_PICTURE, slow = true))
        assertTrue(LivePictureWatch.triesAgain(Verdict.WAITING_SERVER, slow = true))
        assertFalse(LivePictureWatch.triesAgain(Verdict.WAITING_PICTURE, slow = false))
        for (other in Verdict.values().filter { it != Verdict.WAITING_PICTURE && it != Verdict.WAITING_SERVER }) {
            assertFalse(LivePictureWatch.triesAgain(other, slow = true))
        }
    }

    @Test fun textsArePlainAndShort() {
        val lines = listOf(LivePictureWatch.WAITING_SERVER, LivePictureWatch.WAITING_PICTURE, LivePictureWatch.NO_PICTURE_LINE,
            "${LivePictureWatch.NO_PICTURE_LINE}\nTrying again every ${LiveReconnect.SLOW_MS / 1000} seconds").flatMap { it.lines() }
        for (line in lines) {
            assertTrue(line, line.length <= 48)
            assertTrue(line, line.isNotBlank())
            assertFalse(line, Regex("[%{}$@<>]|://|null").containsMatchIn(line))
        }
        assertEquals(46, LivePictureWatch.NO_PICTURE_LINE.length)
    }
}
