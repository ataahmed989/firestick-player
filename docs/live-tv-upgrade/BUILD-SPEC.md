# Live TV + Multiview upgrade: BUILD SPEC

**Base:** branch `claude/blissful-mayer-2nf8z9` at 931d226. That is release 1.0.374, plus the saved plan docs, plus main's
Live TV control changes. Every `file:line` below is at 931d226.

**Precedence:** CORRECTIONS.md > this file > SPEC.md > plan-and-reviews.json. Where this file is silent, SPEC.md applies
unchanged.

**Paths:**
- `pb/` = `app/src/main/java/app/fireplayer/playback/`
- `ui/` = `app/src/main/java/app/fireplayer/live/ui/`
- `t/pb/` = `app/src/test/java/app/fireplayer/playback/`
- `t/ui/` = `app/src/test/java/app/fireplayer/live/ui/`
- `HomeActivity.kt`, `LivePage.kt` etc. are named by file; each name is unique in the tree.

The SPEC.md ground rules (SPEC.md:9-23) apply to every stage:
- lean;
- pure classes with JUnit4 tests;
- private logs;
- plain text;
- commit trailers;
- never push.

---

## 0. Decisions log

| # | Decision | Why / source |
|---|---|---|
| D1 | **Precedence.** When two analyses disagree, the resolution here is final. | Task |
| D2 | **One watchdog clock.** These use `SystemClock.elapsedRealtime()` only: LivePictureWatch, ThreadBeat, DecoderHealth, LiveOffScreen, chain played/grace times, pause, stall and reconnect. `LiveTiming` stays on uptime because its `pressedAt` is `KeyEvent.eventTime` (PlayerHost.kt:118, 176-180; LiveTiming.kt:8). Its values are never compared with the others. This overrides the optimisation analysis's uptime `LiveOffScreen`. | C4 |
| D3 | **Per-player delayed work goes through `PlayerJobs`.** Each piece of work is posted with a Handler token that is the player instance. Every listener is one `Watch(p)` per player, guarded by `jobs.owns(p)`. There are no generation counters. | C2 |
| D4 | **Work that has no player** (gate polls, the timeout reconnect, the gated re-ask) uses a single `reopen` Runnable per wrapper. It is posted on `main` and cancelled explicitly, because `jobs.post` refuses work when there is no owner. | Analysis conflict C2/C3 |
| D5 | **One release step, `letGo`, for every live release.** It is timed, has a Media3 timeout witness, and reports to DecoderHealth. Detaching is always synchronous: listener out, then the surface clear unless suspect. Only the release in Multiview leave/suspend is posted, through `Retiring`. Single view releases synchronously, as SPEC:58 asks only for Multiview. | C1, C2, C3 |
| D6 | **Multiview leave/suspend returns the logical lease synchronously.** Physical opens (full screen and pictures) wait for `Retiring` to drain. An open the viewer has superseded is dropped, but the old releases still finish. The film path flushes the queue. | C1 |
| D7 | **The open order is the same at every open:** Retiring deferral, then the try resets (unless `keepTries`), then let go of a player that won't be reused, then `health.mayOpen`, then build or reuse. | C1+C3+C5 |
| D8 | **DecoderHealth.** A release counts as timed out only when Media3's witness reports TIMEOUT_OPERATION_RELEASE, or when it took at least `ExoPlayer.DEFAULT_RELEASE_TIMEOUT_MS` (500). Even then it is registered only while the retiring playback thread is alive. Such a thread is *suspect* (gate state WAIT). It becomes **STUCK** when it is still alive 5 s after the timed-out release. There is exactly one viewer try per STUCK episode, and it is never refilled. The episode clears only when every registered thread has ended, or when a player built after the episode mark shows meaningful frame progress. | C3, C5 |
| D9 | **ERROR_CODE_TIMEOUT is never retried on the same player.** It lets go of that player and reopens on a new player through the gate. On its own it does not change DecoderHealth. | C3, SPEC:83 |
| D10 | **STUCK is shown only through `Status.error` and `MultiviewPlayer.error`**, using `DecoderHealth.TEXT`. There is no new Status field and no BusyOverlay mode. | C3 |
| D11 | **One quick-reopen allowance per channel episode**, held in `LivePictureWatch` (`channel`, `takeQuick`, `owed`). The C3 analysis's separate `PictureRetry` is folded in. The allowance comes back after `LiveReconnect.STEADY_MS` (10 s) of continuous progress, or when the channel changes. Rebuilding a player keeps it used. | C5 |
| D12 | **Recovery means MOVING:** the mode's progress metric has advanced by at least 25 frames since the open. READY, isPlaying and `onRenderedFirstFrame` never count as recovery. MOVING is also the only input to `health.progressed(serial)`. | C5 |
| D13 | **Thread silence (BLOCKED) gives no verdict before a window ends.** At the end of the 15 s first-picture window, a thread silent for at least 3 s gives NO_PICTURE even if no input was fed. This resolves the C4 analysis's "BLOCKED forever" against SPEC:84-85, which requires the decoder message with exactly one blocked player after a restart. After the first frame, FROZEN runs as usual. | Conflict resolution |
| D14 | **WAITING (no tracks, or tracks but no data) is text only.** Media3's own load retries keep running. The watch takes no action while our retry or reopen is pending, a refusal is shown, or Media3 reported a load error in the last 8 s (its own retry is under way: `LiveErrorPolicy` = 3 retries, PlayerFactory.kt:340-344). | C4 |
| D15 | **What happens once the quick reopen is used.** NO_PICTURE and FROZEN both fall to the existing slow lane on the same player (`stop`, `toSlow`, `reconnectAfter`, "Trying again every 30 seconds"); a frozen picture is never left as it is (the 27 Nov incident). | C4, C5 (CORRECTIONS 5) |
| D16 | **The 60 s hidden-video health gate** needs two things: `watch.lastProgressAt` within 10 s, and `!health.suspect(now)`. `lastProgressAt` counts rendered frames when visible, rendered plus skipped output when hidden, and never dropped buffers. This overrides the optimisation analysis's "rendered+skipped+dropped". | C4, C6 |
| D17 | **publish-churn.** Publishing is filtered per event type, and only CUES and METADATA are quiet. A change of input format publishes once. The track lists are cached by Tracks identity in `SameInstance`, cleared inside `retire()`, which covers both swap and close. | C6 |
| D18 | **steady-multiview-redraws needs no code.** Every refresh sink is already change-guarded. It is replaced by a device check, plus two one-line guards that are added only on evidence. | C6 |
| D19 | **mv-gpu-memory is two commits in Stage L:** A (corners) and B (trim). The one-line close-trim call in `Multiview.closeAll` is added in E3, because Multiview.kt is engine-owned. | C6 |
| D20 | **Stage L is merged into the engine branch before E1.9**, which is E1's only edit to MultiviewBoard.kt. | Ownership |
| D21 | **D-pad.** Up/Down prefer pictures that overlap horizontally. The pure `MultiviewModel` remembers which picture the viewer came down from. There is no TIE tolerance: strict `<` keeps the earlier stop on ties. | SPEC:34-40 |
| D22 | **The Add button's corners are 8 dp** (MV_RADIUS). SPEC:28-29 wins over the plan's panel radius. | SPEC |
| D23 | **chain take-over start rule.** It must run *before* `inner.shouldStartPlayback`, which already demands the after-stall buffer when rebuffering (LiveLoadControl.kt:156). | C7, code fact |
| D24 | **ERROR_CODE_DECODING_FAILED is not in CANT_DECODE** (PlayerHost.kt:866-871). It gets its own one quick first try (300 ms) per steady period. CANT_DECODE and CANT_DECODE_TRIES are untouched. | SPEC:145-148 |
| D25 | **Suspect rule for skipping the surface clear** (SPEC:52-54 kept): the player's ThreadBeat has been silent for at least 1 s now, or `health.suspect(now)`. One ThreadBeat is made per player in E1 and reused by picture-watch in E2. | SPEC, C1 |
| D26 | **The bench build (test-only fault injection and A/B toggles) is never merged.** Build it locally, signed with the release key; a self-guard is the fallback. | C8 |
| D27 | **Watch texts are 48 characters or fewer per line.** The no-picture line is 46. The C4 analysis's limit of 40 is corrected. | Fact |
| D28 | **Chain-on-close is the last commit, on its own,** with a numeric acceptance gate. There is no switch in shipped code. | C7 |

**Amended after the adversarial review (2026-12-01; these win over the rows above):**
- D11: the quick reopen comes back after `LivePictureWatch.QUICK_BACK_MS` (2 min) of frames on every look, not 10 s, so a channel that stops soon after each reopen isn't given a new player every half minute (CORRECTIONS 5).
- D13 / rule 2: the thread answering again no longer restarts the window; its silent time counts, so a thread that keeps falling silent still gets a verdict.
- D14: Media3's own retry is waited for `LOAD_RETRY_MS` = 18 s after a load error (5 s retry wait + 10 s connect/read timeout + margin), not 8 s.
- D15: a WAITING verdict while the channel is already down to its slow tries is the next 30 s try (`LivePictureWatch.triesAgain`).
- New: a long count (`LONG_MS` = 35 s) of time meant to move without a frame, kept across reopens and take-overs of the same channel, gives FROZEN/NO_PICTURE, so frequent drops can't hide a freeze.
- D25: the suspect check also asks the player's thread once right before the let-go (`ThreadBeat.answers`, 100 ms at most). A let-go player whose thread stays blocked gets its surface made anew before the next player uses it (`freshSurface`); the viewer's stuck-episode try always builds a new player (`DecoderHealth.viewerTryDue`).
- E1.6/E2.3: Multiview's automatic reopens (quick reopen, ERROR_CODE_TIMEOUT) let go of the old player through `Retiring`; an open that waits for `Retiring` already names its channel (`source`) and lets go of a player still playing another.
- After the Max bench run (lead's decisions, 2026-12-01):
  - NO_PICTURE's 15 s window counts from the first input seen, not from the open, so with a slow provider it fires about 20-24 s after the open (bench: 24.0 s and 20.0 s against SPEC's 15-19 s). **Accepted.**
  - D11 again: `QUICK_BACK_MS` stays 120 s of steady frames before the quick reopen comes back (bench: slow lane at 29 s steady, quick reopen at 130 s). **Accepted**, per CORRECTIONS 5; the §8 table's "after 10 s steady" is superseded.
  - D15: the slow lane stays on the same player only while that player's thread answers. When a slow-lane try or a reconnect would act on a player whose thread has been silent at least `SILENT_MS` (3 s, `LivePictureWatch.threadBlocked`), that player is let go of through the timed `letGo` instead (DecoderHealth gets the timeout witness and the thread state), and the channel opens again through `health.mayOpen` (WAIT, then the decoder text through `Status.error`; the viewer's one try per episode). A new stream (a channel change) is never put on such a player either. The same applies to Multiview's pictures. (Bench: "block" after the quick reopen was used retried on the blocked player for 2 min 47 s.)
  - D25 on the way out: when the activity pauses (Fire TV HOME), before Android takes the surfaces away, a live player or Multiview picture that is suspect now (ThreadBeat silent at least 1 s, no answer to the 100 ms probe, or `health.suspect`) is let go of through the timed `letGo` without its surface clear and retried through the gate as after a timeout (onStop drops that). The main thread then waits at most the probe and the 500 ms release timeout, not Media3's 2000 ms surface detach. Healthy players keep today's order. A thread that blocks only on the surface detach itself (bench `set-output-block` alone) gives no sign beforehand and still costs the 2 s.

## 1. SPEC.md statements superseded or amended

| SPEC.md | Statement | Now |
|---|---|---|
| 49-51 | "remove listener BEFORE release(), cancel pending retry/stall runnables" | **Replaced** by a structural rule. All per-player delayed work goes through `PlayerJobs`. `jobs.open` and `jobs.close` drop it before any `retire()`. `owner` is null during the let-go. `retire()` removes `Watch` (both listener kinds) **before the surface clear**. |
| 52-54 | Skip the clear when SUSPECT (ThreadBeat ≥1 s, DecoderHealth suspect/stuck) | **Kept.** `suspect(now)` is now "a registered timed-out retiring thread is still alive" (D8). |
| 55 | Media3 timeouts unchanged (2000 / 500 ms) | **Kept.** |
| 56-57 | "if release took >= ~450 ms … releaseTimedOut(thread)" | **Superseded** by D8: the witness or at least 500 ms, AND the thread is alive. |
| 58 | "Multiview close/suspend: release pictures one per main-loop message" | **Replaced** by the Retiring ownership mechanism (D5, D6, E1.6-E1.9). |
| 59 | stray retry on playerFor swap | Covered by PlayerJobs. |
| 65 | SUSPECT on "an ERROR_CODE_TIMEOUT coming from a surface detach/attach" | **Superseded.** A detach timeout only lets go of that player (D9). |
| 66-71 | STUCK on: initCount unchanged while ThreadBeat silent ≥3 s; "SUSPECT followed by the next fresh player's decoder not starting"; the DECODER verdict | **All superseded** by D8. "Two fresh players in a row" is never STUCK; it stays channel-local. |
| 72-73 | thread silence after frames → neutral handling | **Amended** by D13: no verdict before the window ends. After that the normal verdict applies, and the let-go's outcome decides health. |
| 74-76 | while STUCK, no automatic builds; message in Status.error | **Kept, widened.** Every open and re-prepare passes `health.mayOpen`, including during WAIT. |
| 77-79 | viewer: one build per episode "only when no earlier stuck-era thread alive, or 30 s have passed"; togglePause/goLive one retry | **Superseded.** Exactly one viewer try per episode, never refilled. The togglePause/goLive special case is removed, because OK and channel change already re-tune through `Status.error` (LivePage.kt:306, 1441). |
| 80-82 | clear when "a decoder initialised AFTER the mark renders a first frame (decoderInitCount/init time)"; "~5 s self-check" | **Superseded.** Clears only on MOVING from a serial greater than the mark, or when all registered threads have ended (checked lazily). There is no timer. |
| 87-88 | test list | Replaced by `DecoderHealthTest` (E1). |
| 93-97 | watch inputs: "rendered + skipped + dropped", "LiveTiming has the marks" | **Superseded.** Visible pictures count rendered frames; hidden ones count rendered + skipped output; dropped buffers never count. The watch keeps its own elapsedRealtime marks (D2, D16). |
| 99-102 | NO_PICTURE / DECODER verdict; "two fresh players in a row" | **Superseded.** There is no DECODER verdict. NO_PICTURE leads to one quick reopen per channel episode, then the slow lane (D11, D15). |
| 103-105 | FROZEN: "READY + playWhenReady"; "DecoderHealth marked SUSPECT" | **Superseded.** It requires isPlaying, is paused while suppressed, hidden, video-off or buffering, and leaves health to the let-go's outcome. |
| 106-107 | "sparse/audio-only per channel for the life of the process" set | **Deleted.** Radio is judged per stream from its tracks (NO_VIDEO). |
| 111 | Multiview keepScreenOn | Kept, as `any { !limited && error == null && !slowNoPicture }`. |
| 119 | "LiveTiming startJump" | Becomes `startJump()` (E2) plus a new `LiveTiming.back()` (E3). |
| 121 | "one quick silent retry before LiveRefusal speaks" | This is existing behaviour (LiveRefusal.kt:41-50, 62), pinned by a test. No new code. |
| 122 | keep last videoSize/Format while off | "…until the returned video's size is known". |
| 124-125 | closeStream, parkPaused and stop drop the off-screen timer | Happens automatically through `jobs.post`. `openStream` always re-enables VIDEO. |
| 133-135 | "New pictures stay INVISIBLE…" | Kept (L1). `hold()` (E1.9) also removes held pictures from that list. |
| 138-143 | mv-gpu-memory "10 layout toggles" | Two commits. Uses the 2×10 identical-cycle protocol (§8). |
| 147 | DECODER_ERRORS quick retry | Kept. Note D24. |
| 156-158 | publish-churn "clear on playerFor and closeStream" | One line in `retire()`, plus a publish on format change (D17). |
| 174-179 | "UI drew ~6 frames/s although nothing changes … stop needless redraws" | **Premise replaced.** Those frames are the reconnect spinner. No code; a device check instead (D18). |
| 188-194 | chain "startJump on transition or once queued" | **Replaced** by a bounded take-over grace (E4). |
| 196-200 | device checks | Replaced by §8. |

Nothing else in SPEC.md is removed. The following stay exactly as decided:
- the user's layout choices (SPEC:26-31);
- the lead decisions (SPEC:34-44): mv-silent-audio dropped, ENDED_FIRST_MS 150, a 60 s off-screen delay, and chain built last;
- the item list.

---

## 2. Cross-stage contracts (shared by every stage)

### 2.1 Invariants
1. **Who owns the player.** `player === jobs.owner` everywhere in both wrappers, except inside `retire()` and the `build` lambda.
2. **Posting delayed work.**
   - Inside the two wrappers, the only way to post per-player delayed work is `jobs.post(job, ms)`.
   - The only main-thread Runnables that are not per-player:
     - `reopen` (PlayerHost and MultiviewPlayer);
     - Multiview's shared `pictureCheck`.
   - Each of these is cancelled explicitly where stated.
3. **Order when a player retires:**
   1. listener out (`Watch`, both kinds);
   2. `volume = 0` (Multiview only);
   3. clear the surface unless suspect;
   4. then the release (`letGo`), synchronously or in one Retiring job.
4. **Timers.** No new timer runs while no channel or Multiview is open. Nothing runs per frame. Every new log line is a fixed literal plus numbers or codes.
5. **One clock.** Everything compared against the watch uses elapsedRealtime (D2).
6. **Fresh-link seam (lead's note, nothing built now).** `PlayerHost.liveMediaItem(source)` (PlayerHost.kt:885) stays the
   only place a link becomes a MediaItem, and every new reopen (the `reopen` Runnable, the watch's quick reopen, the
   chain's queued copy) calls it at that moment. Add no cache of a MediaItem or link, so a later portal playlist can
   hand reconnects a fresh link there.

### 2.2 New pure classes (signatures to implement exactly)

**`pb/PlayerJobs.kt`** (E1)
```kotlin
class PlayerJobs<P : Any>(private val queue: Queue) {
    interface Queue { fun post(job: Runnable, owner: Any, delayMs: Long); fun cancel(job: Runnable); fun cancelAll(owner: Any) }
    var owner: P? ; private set
    fun holds(key: Any): Boolean            // owner != null && this.key == key
    fun open(key: Any, retire: (P) -> Unit, build: () -> P): P
    fun close(retire: (P) -> Unit)          // no owner: does nothing
    fun post(job: Runnable, delayMs: Long): Boolean   // false and nothing posted when owner == null
    fun cancel(job: Runnable)
    fun owns(p: Any?): Boolean              // p != null && p === owner (identity)
    companion object { fun on(h: Handler): Queue }    // postAtTime(job, owner, uptime+delay) / removeCallbacks / removeCallbacksAndMessages(owner)
}
```

`open(key, retire, build)` runs in this order:
1. `old = owner`; then `drop()`, which is `cancelAll(old)` and `owner = null`.
2. If `old != null` and `key == this.key`, set `owner = old` and return it. This is the reuse case: the old player's work has still been dropped.
3. Otherwise, if `old != null`: `this.key = null`, then `retire(old)`.
4. Build: `p = build()`, `this.key = key`, `owner = p`.

Other rules:
- `cancelAll` is never called with a null token.
- `post` does `queue.cancel(job)` before `queue.post`. This keeps today's remove-then-post dedupe.

**`pb/Retiring.kt`** (E1). Process-wide: `PlayerHost.retiring` (lazy, main Handler), declared next to `budget` (PlayerHost.kt:877).
```kotlin
class Retiring(private val post: (Runnable) -> Unit) {
    val busy: Boolean                         // pending > 0
    fun add(work: () -> Unit)                 // pending++, post a Job at once (FIFO)
    fun deferred(owner: Any, wanted: () -> Boolean, again: () -> Unit): Boolean  // idle: false. busy: waiting[owner] = {if (wanted()) again()}; true
    fun cancel(owner: Any)
    fun flush()                               // run every not-done job now, in order
}
```
How a Job runs:
- If it is already done, return. Otherwise set `done`, remove it from the queue and do `pending--`.
- Then `try { work() } finally { if (pending == 0) drained() }`.
- `drained()` copies `waiting`, clears it, and runs the copies in registration order.
- The waiting map is a `LinkedHashMap`, so the latest registration for an owner wins.

**`pb/DecoderHealth.kt`** (E1). Process-wide: `PlayerHost.health` in the companion.
```kotlin
class DecoderHealth(private val say: (String) -> Unit = {}) {
    sealed class Gate { object Open : Gate(); class Wait(val ms: Long) : Gate(); object Stuck : Gate() }
    fun newPlayer(): Long                                        // ++serial
    fun retired(player: Long, timedOut: Boolean, now: Long, alive: () -> Boolean)
    fun mayOpen(now: Long, byViewer: Boolean): Gate
    fun progressed(player: Long): Boolean
    fun suspect(now: Long): Boolean                               // after settle: retiring list not empty
    fun isStuck(now: Long): Boolean
    companion object {
        const val CONFIRM_MS = 5_000L; const val POLL_MS = 500L
        const val TEXT = "The TV's video decoder isn't responding.\nRestart the Fire TV: hold Select and Play/Pause for 5 seconds."
        fun timeoutOperation(cause: Throwable?): Int              // (cause as? ExoTimeoutException)?.timeoutOperation ?: -1
    }
}
```

State:
- `retiring: MutableList<Entry(player, since, alive)>`
- `episode`, `mark`, `viewerTried`, `stuck`

`retired()`:
- Ignores the release unless `timedOut && alive()`.
- An entry added to an empty list starts a new episode: `episode++`, `mark = serial`, `viewerTried = false`, `stuck = false`.

`settle(now)`:
- Drops entries whose `!alive()`.
- If the list is now empty: `stuck = false`, and say "Live: the blocked player threads ended; new players allowed again", but only if something was held.
- Otherwise, if not stuck and some entry is at least CONFIRM_MS old: `stuck = true`, and say once per episode "Live: a let-go player's thread is still blocked after 5 s (thread state X); the TV's video decoder isn't responding".

`mayOpen(now, byViewer)`:
- Settles first.
- Empty list: Open.
- Not stuck: `Wait(min(POLL_MS, earliestDeadline - now).coerceAtLeast(1))`.
- Stuck, with `byViewer && !viewerTried`: set `viewerTried`, return Open.
- Otherwise: Stuck.

`progressed(p)`:
- If the list is not empty and `p > mark`: clear the list, set `stuck = false`, say "Live: a new player's picture is moving; the decoder answers again", and return true.
- Otherwise return false.

**`pb/LetGo.kt`** (E1, glue, not pure)
```kotlin
internal fun letGo(p: ExoPlayer, serial: Long, who: String /* "Live" | "Multiview: a picture's" */)
```
Steps:
1. Capture `val thread = p.playbackLooper.thread`.
2. Add a `ReleaseWitness : Player.Listener`. It sets `timedOut = true` when `DecoderHealth.timeoutOperation(e.cause) == ExoTimeoutException.TIMEOUT_OPERATION_RELEASE`.
3. Time the release: `t0 = elapsedRealtime`, then `p.release()`, then `took`.
4. `timedOut = witness.timedOut || took >= ExoPlayer.DEFAULT_RELEASE_TIMEOUT_MS`. Keep both halves: Media3 1.8.0
   sends the release timeout as `onPlayerError(ExoPlaybackException(cause ExoTimeoutException(1)), 1003)` through
   `ListenerSet.sendEvent` and then calls `listeners.release()` at once (ExoPlayerImpl.release, `lambda$release$6`).
   When `letGo` runs inside one of that same player's callbacks (the TIMEOUT branch, the give-up path), the event
   is only queued behind the running flush and is dropped by the release, so the witness misses it; the 500 ms
   wait (`ExoPlayerImplInternal.release` waits `releaseTimeoutMs`, unchanged at 500) is then the evidence.
5. `PlayerHost.health.retired(serial, timedOut, now, thread::isAlive)`. The thread is the player's own
   HandlerThread (no shared playback looper is set in PlayerFactory.buildLive), quit by `releaseInternal` only once
   the release really finished, so `isAlive` is the "retiring thread's state" CORRECTIONS 3 asks for.

Logging:
- Timed out: "$who player took N ms to let go (Media3's release timed out|was slow); new players wait for its thread".
- 250 ≤ took < 500: "$who player took N ms to let go", with no state change.

**`pb/LivePictureWatch.kt`** (E2)
```kotlin
class LivePictureWatch {
    enum class Mode { OFF, SUPPRESSED, VIDEO_OFF, HIDDEN, VISIBLE }
    enum class Verdict { NONE, SHOWN, WAITING_SERVER, WAITING_PICTURE, NO_PICTURE, FROZEN, BLOCKED }
    class Look(val counters: Any?, val rendered: Int, val skipped: Int, val queued: Int, val inits: Int,
               val format: Any?, val mode: Mode, val playing: Boolean, val tracksKnown: Boolean,
               val hasVideo: Boolean, val recovering: Boolean, val silentMs: Long)
    fun channel(key: String)                       // new episode only when key differs
    fun opened(now: Long, counters: Any?, queued: Int)
    fun discontinuity(now: Long)
    fun rebase()                                   // next check re-baselines and restarts windows
    fun check(now: Long, look: Look): Verdict
    fun takeMoved(): Boolean                       // true exactly once per opened(), on MOVING
    fun takeQuick(): Boolean                       // one quick reopen per channel episode
    val owed: Boolean                              // quick taken, no MOVING since
    val lastProgressAt: Long                       // elapsedRealtime; NONE before any
    val shownAfterMs: Long
    val countersSeenAt: Long
    companion object {
        fun modeOf(playWhenReady: Boolean, suppression: Int, videoOff: Boolean, surfaceWidth: Int): Mode
        const val CHECK_MS = 4_000L; const val FIRST_MS = 15_000L; const val FROZEN_MS = 20_000L
        const val HOLD_MS = 30_000L; const val GAP_MS = 8_000L; const val SILENT_MS = 3_000L
        const val MEANINGFUL_FRAMES = 25; val STEADY_MS = LiveReconnect.STEADY_MS
        const val WAITING_SERVER = "Waiting for the channel's server"
        const val WAITING_PICTURE = "Waiting for the channel's picture"
        const val NO_PICTURE_LINE = "This channel isn't sending a picture right now"
    }
}
```

**`modeOf`**, first match wins:
1. `!playWhenReady` → OFF.
2. `suppression != PLAYBACK_SUPPRESSION_REASON_NONE` → SUPPRESSED.
3. `videoOff` → VIDEO_OFF.
4. `surfaceWidth <= 0` → HIDDEN (Size.UNKNOWN is -1).
5. Otherwise → VISIBLE.

**`check(now, look)` rules**, in order:
1. **Effective mode.** If VISIBLE, tracks are known and there is no video: the mode is NO_VIDEO (internal).
2. **Re-baseline and restart the windows** when any of these hold: the effective mode changed; `now - lastLook > GAP_MS`; `rebase()` was asked; or the thread's silence just ended. Restarting means the first-picture window if not yet shown, otherwise the freeze window.
3. **Progress metric.** VISIBLE: `rendered`. HIDDEN: `rendered + skipped`. Any other mode: no progress.
4. **Counters.**
   - A counters object not seen before (identity `!==`) has baseline 0. Values are never compared across objects.
   - `progress = metric - baseline`. If it is above 0: `lastProgressAt = now`, `baseline = metric`, add it to `framesSinceOpen`.
5. **MOVING.** `framesSinceOpen >= MEANINGFUL_FRAMES`, once per `opened()`. It makes `takeMoved()` true and sets `owed = false`.
6. **STEADY.** Progress on every look for at least STEADY_MS gives the allowance back (`quickUsed = false`). A look with no progress resets the run.
7. **Recovering.** If `look.recovering`, return NONE (baselines still update).
8. **Fed.** "Fed" means `queued` is above the queued count captured at `opened()` in the same counters, or above 0 in a new object. `fedAt` is the first fed look.
9. **Thread silent.** While `silentMs >= SILENT_MS` and the window has not ended: return BLOCKED.
10. **OFF, SUPPRESSED, VIDEO_OFF, NO_VIDEO, HIDDEN.** Only NONE, or SHOWN on the first progress.
11. **Before the first frame** (not shown):
    - Progress gives SHOWN (`shownAfterMs = now - openedAt`).
    - Otherwise, once `now - winAt >= FIRST_MS`, the first of these that applies:
      1. Silent for at least SILENT_MS: NO_PICTURE.
      2. Tracks unknown: WAITING_SERVER.
      3. Not fed: WAITING_PICTURE.
      4. `now - max(winAt, fedAt) >= FIRST_MS`: NO_PICTURE.
      5. Otherwise: WAITING_PICTURE.
    - NO_PICTURE restarts the window (`winAt = fedAt = now`).
12. **After the first frame** (shown), VISIBLE only:
    - A change of `format` identity sets `holdUntil = now + HOLD_MS` and `stillSince = now`.
    - While `!playing`, `stillSince = now`.
    - While playing, progress sets `stillSince = now`.
    - FROZEN is returned once, when `now - stillSince >= FROZEN_MS && now >= holdUntil`. Then `stillSince = now`.

`opened()` resets the window, `shown`, `fedAt`, the baselines (counters identity and queued), `framesSinceOpen`, `holdUntil` and the silence state. `discontinuity(now)` sets `holdUntil = now + HOLD_MS` and `stillSince = now`.

---

## 3. Stage L: layout (separate worktree, own branch)

**Owned files:** these only, and nothing else.
- `ui/MultiviewRules.kt`
- `ui/MultiviewBoard.kt`
- `ui/LiveWidths.kt` (MV_GAP and MV_RADIUS, plus the MV_ADD comment)
- `t/ui/MultiviewRulesTest.kt`

**Commits:** L1 mv-layout, L2 corners (A), L3 graphics trim (B). Each one is revertible on its own.

### L1 mv-layout
1. In LiveWidths.kt:
   - :90 `MV_GAP 8f → 6f`.
   - :110 `MV_RADIUS 12f → 8f`, with its KDoc. MINI_RADIUS is unchanged.
   - Update the MV_ADD comment (:96-99) to read "half-size Add button beside the bottom picture".
2. In `MultiviewLayout.of` (MultiviewRules.kt:44-51), for `count == 3 && featured == null`:
   - `tiles = [cells[0], cells[1], Box((w - cw)/2, cells[2].top, cw, ch)]`.
   - `add = if (hasAdd(3, null, most)) addBeside(tiles[2], w, gap) else null`.
   - Four pictures, two pictures and the large layout keep their maths (:53-96); only the gap changes.
3. Add a new private `addBeside(b, w, gap)`:
   - `aw = min(ADD_SCALE*b.width, w - gap - (b.right + gap))`;
   - `ah = aw/ASPECT`;
   - returns `Box(b.right + gap, b.top + (b.height - ah)/2, aw, ah)`;
   - `private const val ADD_SCALE = 0.5f`.
4. D-pad (D21), MultiviewLayout.move (MultiviewRules.kt:103-122):
   - Add a parameter `pictures: Int = stops.size`. Stops at index `>= pictures` are the Add cell.
   - Add a parameter `prefer: Int? = null`.
   - For UP and DOWN: if any candidate picture (index `< pictures`, ahead > 1) overlaps `from` horizontally (the intervals intersect by more than 1 dp), only those candidates are scored.
   - For UP: if `prefer` is among the overlapping candidates, return `prefer`.
   - Keep strict `<` (:119). Do **not** add the plan's TIE.
5. `MultiviewModel` (MultiviewRules.kt:235-309):
   - Add `private var cameDownFrom: Int? = null`.
   - In `move` (:279-285), call `MultiviewLayout.move(layout.stops, selected, dir, pictures = count, prefer = cameDownFrom.takeIf { dir == UP })`.
   - After a DOWN move that lands on a picture from a picture, set `cameDownFrom = old selected`.
   - Any other move, `add`, `remove`, `ok`, `clear` or `limitTo` sets it to null.
6. MultiviewBoard, new pictures:
   - Add `private val appearing = ArrayList<Picture>()`.
   - In `place` (:275-326), when `anyMoving`, pictures that are new (`laid.isEmpty` or INVISIBLE) are not `settle()`d. They go into `appearing` and stay INVISIBLE.
   - Settle `appearing` in `moveEnd` (:329-337) and in `finishMotion` (:393-399, which suspend and close call).
   - At the start of the next `place()`, settle any left over and then clear the list.
7. Add cell corners at 8 dp (D22). AddCell (:175-204) draws its ring with `radius` (MV_RADIUS), not `panelRadius` (:215). Clip its glass to `radius`:
   - preferred: an `outlineProvider` round rect with `clipToOutline = true`, set once per size;
   - fallback: if the hairline looks wrong in a screenshot, use `Glass.Kind.ROW`. Record which was used.
8. Update the KDoc at MultiviewRules.kt:9-13, :24 and :37, and MultiviewBoard.kt:30-36 and :174 ("the Add button beside the bottom picture").

**Tests (MultiviewRulesTest)**, all measured on a 960×540 dp board with gap 6:
- `twoPicturesSitSideBySideInTheMiddle` (rewrite :41-47): boxes (6, 137.53125, 471, 264.9375) and (483, 137.53125, 471, 264.9375).
- `threePicturesCentreTheBottomOneWithASmallAddBesideIt` (replaces :49-59):
  - tiles (13,6), (483,6) and (248,273), each 464×261;
  - add Box(718, 338.25, 232, 130.5);
  - `add.width <= tiles[2].width/2 + 0.01`;
  - `add.left >= tiles[2].right + 6`;
  - `add.centerY == tiles[2].centerY`;
  - `tiles[2].centerX == 480`.
- `upToThreeCentresTheBottomPictureWithoutAdd`: most = 3. Same tiles; `add == null`.
- `fourPicturesFillTheGrid` (:61-66): (13,6), (483,6), (13,273), (483,273), each 464×261.
- `theLargePictureSitsOnTop…` (:68-88):
  - large Box(172, 6, 616, 346.5);
  - small boxes at x 6, 324 and 642, y 358.5, 312×175.5;
  - with 3 pictures: x 165 and 483.
- `theDpadInTheThreeLayout` (new). Indices: 0 top-left, 1 top-right, 2 bottom, 3 Add.
  - `move(1,DOWN) == 2`, `move(0,DOWN) == 2`, `move(2,RIGHT) == 3`, `move(3,LEFT) == 2`;
  - `move(3,UP) == 1`, `move(2,LEFT) == 0`, `move(2,UP) == 0` with no `prefer`.
- `upFromTheBottomGoesBackWhereTheViewerCameFrom` (MultiviewModel):
  - from 1, DOWN then UP gives selected 1;
  - from 0, DOWN then UP gives 0;
  - DOWN, then RIGHT to Add, then LEFT, then UP gives 0 (the memory was cleared).
- `downFromTheLargePictureLandsOnTheSmallOneUnderIt` (:117): with 2 small, it lands on the first small; with 3 small, on the middle one.
- `theFourGridDpad`: Down from 1 gives 3; Up from 2 gives 0.
- `assertSane` (:26-39) still passes for counts 1-4, both modes, with Add.
- Keep the existing maxVideo assertions (:225-235); mv-polish part 3 is dropped.

**Acceptance for L1:**
- `./gradlew :app:compileDebugKotlin` passes, and so does `--tests 'app.fireplayer.live.ui.MultiviewRulesTest'`.
- The pinned 3→4 move overlap is fixed: the new 4th picture stays INVISIBLE until the move ends.

### L2 corners (A)
In Picture (MultiviewBoard.kt:47-172):
- Add fields `box = RectF()`, `square = FloatArray(8)` and `round = FloatArray(8) { radius }`.
- `onSizeChanged` (:152-158) sets `box`, and builds the even-odd `corners` Path only when `SDK_INT < 29`.
- `dispatchDraw` (:160-166) calls `canvas.drawDoubleRoundRect(box, square, box, round, cornerPaint)` on API 29+, and keeps `drawPath` below that.
- Nothing is allocated per frame.

No unit test; this is verified on the device (§8 P3).

### L3 graphics trim (B)
In MultiviewBoard:
- Add `private val trimStale = Runnable { GraphicsTrim.trim() }`.
- Add `fun trimSoon()`:
  - `if (!GlassLoad.smallRam(context)) return`;
  - `removeCallbacks(trimStale)`;
  - `if (GraphicsTrim.staleOnly) postDelayed(trimStale, GraphicsTrim.STALE_MS + 1_000L) else GraphicsTrim.trim(10_000L)`.
- Uses GraphicsTrim.kt:26, 31 and 37, and GlassLoad.kt:89.
- Call it at the end of `moveEnd` (:329-337).
- `removeCallbacks(trimStale)` is the first line of `place()` (:275).
- The call from `Multiview.closeAll` is E3's (D19).

**Bench-only** (§8.3, never committed to the branch): companion toggles `@JvmField var exactCorners = true` and `trimAfterMoves = true`, for the A/B.

**Acceptance for Stage L:**
- compile, plus MultiviewRulesTest;
- three commits;
- no file outside the owned list touched.

---

## 4. Stage E1: safe cleanup, stale callbacks, decoder health (C1, C2, C3, C5 engine parts)

**Owned files:**
- new: `pb/PlayerJobs.kt`, `pb/Retiring.kt`, `pb/DecoderHealth.kt`, `pb/LetGo.kt`;
- `pb/PlayerHost.kt`, `pb/MultiviewPlayer.kt`, `ui/Multiview.kt`;
- `ui/MultiviewBoard.kt`, only at E1.9 after the Stage L merge (D20): `hold`, `held`, `give` and the KDoc at :46;
- `ui/LivePage.kt`, only the `byViewer` lines 1452, 1461 and 1527;
- `HomeActivity.kt`, only line 225;
- tests: `t/pb/PlayerJobsTest.kt`, `RetiringTest.kt`, `DecoderHealthTest.kt` and `MultiviewOwnershipTest.kt`.

**Suggested commits:**
- E1a: pure classes and tests (E1.1-E1.3).
- E1b: PlayerJobs and Watch wiring (E1.4-E1.5).
- E1c: letGo and the health gate (E1.6-E1.7).
- E1d: Multiview ownership (E1.8-E1.10).

### Steps
**E1.1 Write `PlayerJobs`** (§2.2).

**E1.2 Write `Retiring`** (§2.2). In the PlayerHost companion (PlayerHost.kt:877):
- `val retiring by lazy { val h = Handler(Looper.getMainLooper()); Retiring { h.post(it) } }`
- `val health = DecoderHealth { Log.i(TAG, it) }`

**E1.3 Write `DecoderHealth`** (§2.2) and `LetGo` (§2.2).

**E1.4 PlayerHost: per-player work and listeners (C2)**
1. Fields:
   - add `jobs = PlayerJobs<ExoPlayer>(PlayerJobs.on(main))` (after :88), `hook: Watch?` (not `watch`: E2's `watch` is the LivePictureWatch), `serial = 0L` and `beat: ThreadBeat?`;
   - delete `builtHeaders` (:91, :554, :596). The key is `headers to buffer`; keep `builtBuffer`, because `bufferChanged` reads it at :390.
2. Listener:
   - `playerListener` (:620-722) becomes `private inner class Watch(private val p: ExoPlayer) : Player.Listener, AnalyticsListener`.
   - Move in `onBandwidthEstimate` (:725-727) and `onVideoDecoderInitialized` (:730-732), then delete `bandwidth` (:724-733).
   - The first line of every callback is `if (!jobs.owns(p)) return`.
   - Replace `val p = player ?: return` (:624, :648) with the guard, and delete :719.
   - Override only `Player.Listener.onEvents(Player, Player.Events)`.
3. `private fun retire(old: ExoPlayer)`:
   - `hook?.let { old.removeListener(it); old.removeAnalyticsListener(it) }; hook = null`;
   - `val suspect = (beat?.silentMs(now) ?: 0) >= 1_000 || health.suspect(now)`; `beat = null`;
   - `if (!suspect) surface?.let { old.clearVideoSurfaceView(it) }`;
   - `letGo(old, serial, "Live: a")`;
   - `player = null; control = null; builtBuffer = null; stalledAt = 0L`.
4. `playerFor(headers)` (:573-599) becomes `jobs.open(headers to buffer, ::retire) { … }`. The build lambda is the body of :585-597, plus:
   - `serial = health.newPlayer()`;
   - `beat = ThreadBeat(p.playbackLooper)`;
   - `val w = Watch(p); p.addAnalyticsListener(w); p.addListener(w); hook = w`.
   It replaces :589 and :592, and sets `player = p` inside.
5. `closeStream` (:543-570):
   - Replace :544-552 with `jobs.close(::retire)`.
   - Add `main.removeCallbacks(reopen); retiring.cancel(this)`.
   - Delete :568. Keep the other resets.
6. `openStream`: delete :503, :515 and :525. `jobs.open` drops every pending job of the current player, even on reuse.
7. Posting:
   - `watchPause`: :323 → `jobs.cancel(parkPaused)`, :326 → `jobs.post(parkPaused, PausedRoom.LIVE_MS)`.
   - `noteStall`: :754-755 → `jobs.post(stallCheck, CHECK_MS)`; :759 and :768 → `jobs.cancel(stallCheck)`.
   - `stallCheck`: :790 → `jobs.post(this, …)`.
   - `reconnectAfter`: :814-815 → `jobs.post(retry, wait)`.
   - Give-up path: :668 → `jobs.cancel(retry)`.
   - `retry` (:605) and `stallCheck` (:787) read `jobs.owner`.
   - `warm()` (:197-199) is unchanged here (see E1.7).

**E1.5 MultiviewPlayer: the same pattern (C2)**
1. Fields:
   - add `jobs` (key = headers), `hook`, `serial` and `beat` (after :37);
   - delete `builtHeaders` (:39, :177, :191).
2. Listener: `listener` (:208-258) becomes `inner class Watch(p) : Player.Listener, AnalyticsListener` (the analytics half only for E2's `onLoadError`), added with both `addListener` and `addAnalyticsListener`, with the guard in `onEvents` (:209), `onPlayerError` (:211-212), `onIsPlayingChanged` (:242) and `onPlaybackStateChanged` (:254-256, where `player != null` becomes the guard).
3. Detach and retire:
   - `private fun detach(old, clear: Boolean)`: `hook?.let { old.removeListener(it); old.removeAnalyticsListener(it) }; hook = null; beat = null; old.volume = 0f; if (clear) surface?.let(old::clearVideoSurfaceView)`.
   - `private fun retireNow(old)`: `detach(old, !suspect(now)); letGo(old, serial, "Multiview: a picture's"); player = null; control = null; lastState = IDLE; jumping = false`.
4. `playerFor` (:166-179) becomes `jobs.open(headers, ::retireNow) { … }`. The body is :169-177, with `Watch(p)` in place of :173, plus `serial` and `beat`.
5. `releasePlayer()` (:181-194) becomes `jobs.close(::retireNow)`. That covers the give-up path at :226 and the build-failure catch at :93-101.
6. Delete :86-87. Posting:
   - :223 → `jobs.cancel(retry)`;
   - :269-270 → `jobs.post(stallCheck, CHECK_MS)`, :274 → `jobs.cancel`, :285 → `jobs.post(this, …)`;
   - :300-301 → `jobs.post(retry, wait)`.
   `retry` (:198) and `stallCheck` (:282) read `jobs.owner`.
7. Add `fun suspect(now) = (beat?.silentMs(now) ?: 0) >= 1_000 || PlayerHost.health.suspect(now)`.

**E1.6 MultiviewPlayer: retire instead of close/release (C1)**
1. Delete `close()` (:126-136) and `release()` (:139-142). In their place:
   ```kotlin
   class Retired(val p: ExoPlayer, val serial: Long)
   fun retire(clearSurface: Boolean): Retired? {
       PlayerHost.retiring.cancel(this); main.removeCallbacks(reopen)
       var out: Retired? = null
       jobs.close { old -> detach(old, clearSurface); out = Retired(old, serial) }
       player = null; control = null; lastState = IDLE; jumping = false
       source = null; error = null; reconnecting = false; waitReason = null; reconnect.reset(); refusal.opened()
       return out            // `surface` is kept (resume re-attaches in playerFor)
   }
   ```
2. The first line of `open` (:83) is:
   `if (PlayerHost.retiring.deferred(this, { true }) { open(source, view, byViewer, keepTries) }) return`.

**E1.7 The health gate at every open (C3, C5), in PlayerHost**
1. Add `private var viewerOpen = false`.
   - `tune(source, pressedAt, byViewer = true)` (:179-190) sets it around `session.tune` (:181) and the `streamDead` branch (:184), and clears it at :187.
   - `engine.open` (:140) passes `viewerOpen`.
2. Change the signature to `openStream(source, byViewer = viewerOpen, fresh = false, keepTries = false)`. The order (D7) is:
   ```
   main.removeCallbacks(reopen)
   val at = pressedAt
   if (retiring.deferred(this, { session.playingKey != null && session.source == source })
         { pressedAt = at; openStream(source, byViewer, fresh, keepTries); pressedAt = 0L; publish() }) return
   pickAgain line (:505); if (!keepTries) { reconnect.reset(); refusal.opened(); reconnecting = false; waitReason = null }  // :506-509
   error = null; paused/behind/parked resets (:510-514); delays (:516-519)
   val key = headers to LivePrefs(app).liveBuffer
   if (fresh || !jobs.holds(key)) jobs.close(::retire)
   when (val g = health.mayOpen(elapsedRealtime(), byViewer)) { Gate.Open -> Unit; else -> { hold(g); return } }
   val before = player; val p = playerFor(source.headers) … (rest of :522-540 unchanged)
   ```
   Equality (data class) is used rather than identity, because the streamDead path at :182-186 passes an equal copy.
3. Add `reopen`:
   ```kotlin
   private val reopen = Runnable {
       val s = session.source
       if (s != null && session.playingKey != null) openStream(s, byViewer = false, keepTries = true)
   }
   ```
4. Add `hold(g)`:
   - `jobs.close(::retire); timing.clear()`. The session, lease and channel are kept.
   - Wait: `reconnecting = true` (set `reconnectingSince` if it was false), `error = null`, post `reopen` after `g.ms`.
   - Stuck: `reconnecting = false; waitReason = null; error = DecoderHealth.TEXT`, post `reopen` after `LiveReconnect.SLOW_MS`.
   - Then `publish()`.
5. `retry` (:604-618): after it reads `jobs.owner`, `mayOpen(now, false)`. If not Open, `hold(g)` and return.
6. The behind-window branch (:649-656) uses the same check before `seekToDefaultPosition`/`prepare`.
7. `warm()` (:197-199): add `&& !health.suspect(now)`.
8. ERROR_CODE_TIMEOUT. This is the first branch of `Watch.onPlayerError`, before :649:
   ```
   if (e.errorCode == ERROR_CODE_TIMEOUT) {
     Log.i(TAG, "Live recovery: the player's thread didn't answer (op ${DecoderHealth.timeoutOperation(e.cause)}); a new player")
     jobs.close(::retire)
     reconnectAfter("timeout", "The channel stopped", ended = false)   // posts reopen when owner == null (step 9)
     return }
   ```
9. `reconnectAfter` (:803-816) posts with `jobs.post(retry, wait)`. If that returns false (no player), it does `main.removeCallbacks(reopen); main.postDelayed(reopen, wait)`.
10. Who passes `byViewer`:
    - `carryOnParked` (:355) and `goLive` (:376) pass `true`.
    - `bufferChanged` (:396) passes `false`.
    - The `session.resume` paths (onScreenStarted :220-225, letGoForUpdate/backAfterUpdate) get `false` through `viewerOpen = false`.
11. LivePage:
    - `tune(…, byViewer: Boolean = true)` (LivePage.kt:1452) passes it to `player.tune` (:1461);
    - `resumeLast` (:1527) passes `byViewer = false`.
12. `stop()` (:243-249): `if (player != null) closeStream()` stays. The deferred open's predicate covers `player == null`.

In MultiviewPlayer the same gate applies:
- `open(source, view, byViewer = false, keepTries = false)` follows E1.6's deferral, then:
  - `this.source = source; attach(view)`;
  - the try resets unless `keepTries` (:88-91);
  - `error = null`;
  - `if (!jobs.holds(source.headers)) jobs.close(::retireNow)`;
  - the gate: if not Open, `hold(g)` and return;
  - then `playerFor`.
- Add `reopen = Runnable { val s = source; val v = surface; if (s != null && v != null) open(s, v, keepTries = true) }`.
- `hold(g)`:
  - `jobs.close(::retireNow)`;
  - Wait: `reconnecting = true`;
  - Stuck: `error = DecoderHealth.TEXT`;
  - post `reopen` (`g.ms` or `SLOW_MS`), then `onChange()`.
- The gate also runs in `retry` (:197-206) and the behind-window branch (:213-218).
- The ERROR_CODE_TIMEOUT branch goes first in `onPlayerError` (:211): `jobs.close(::retireNow)` then `reconnectAfter`.
- `reconnectAfter` falls back to `reopen` when `jobs.post` returns false.

**E1.8 HomeActivity.** In the stopLive hook (HomeActivity.kt:225), add `PlayerHost.retiring.flush()` right after `live.endMultiview()`.

**E1.9 MultiviewBoard** (only after Stage L is merged, D20)
- Picture gets `internal var held = false`.
- Add `fun hold(p, hide: Boolean)`:
  - `p.held = true; p.moving = false; p.clear(); resetTransform(p)`;
  - `if (hide) p.visibility = GONE`;
  - `movingNow.remove(p); appearing.remove(p)`.
  - `inUse` stays true, so `take()` (:243-254) never picks it.
- `give` (:257-263) also sets `held = false`.
- Add `val holdsVisible get() = pictures.any { it.held && it.visibility == VISIBLE }`.
- The KDoc at :46 becomes "at most MOST more while released pictures are still held".

**E1.10 Multiview** (C1, C3)
1. Add `private fun retire(tile, give: Boolean)`:
   ```
   val suspect = tile.player.suspect(now)
   val r = tile.player.retire(clearSurface = !suspect)
   if (give) board?.hold(tile.picture, hide = !suspect)
   val pic = tile.picture
   if (r != null && suspect && !running) { letGo(r.p, r.serial, "Multiview: a picture's"); if (give) board?.give(pic); return }
   PlayerHost.retiring.add { r?.let { letGo(it.p, it.serial, "Multiview: a picture's") }; if (give) board?.give(pic) }
   ```
   A job is added even when `r == null` and `give` is set. FIFO order then returns the view only after any earlier job that holds it.
2. `dropTile` (:280-285): `if (tile.gone) return; tile.gone = true; retire(tile, give = true); leases.drop(tile.id)`.
3. `suspend` (:219-224): `retire(tile, give = false)` in place of `tile.player.close()` (:220).
4. `closeAll` (:198-202):
   - `finishMotion(); keepScreenOn = false`.
   - If `board.holdsVisible`: `PlayerHost.retiring.deferred(board, { !isOpen }) { board.visibility = GONE }`.
   - Otherwise set GONE as today.
   `enterWith` (:162) sets it VISIBLE again.
5. Leases stay synchronous and unchanged (:193, :224, :283; MultiviewLeases.kt unchanged).
6. STUCK refusals:
   - `begin` (:140) and `addPicture` (:300), while `PlayerHost.health.isStuck(now)`: `callbacks.notice(DecoderHealth.TEXT)` and return. No viewer try is used.
   - `changePicture` (:338) calls `open(…, byViewer = true)`.
7. `refresh` (:345-357) sets `board?.keepScreenOn = running && model.tiles.any { !it.limited && it.player.error == null }`. The existing set points :163 and :236 use the same expression.

### E1 unit tests
`t/pb/PlayerJobsTest.kt`. Fakes:
- `FakeQueue`: a manual clock; `cancelAll` matches the token by identity.
- `FakePlayer`: records stop, seek and prepare.

Tests:
- `aQueuedRetryNeverActsAfterAChannelChangeOnTheSamePlayer`: open(h1 to MEDIUM) builds A; post a retry at 1000 ms; open(h1 to MEDIUM) again; advance 60 s. **Expect:** build ran once; retire never ran; owner is A; the retry never ran; A recorded nothing; nothing is pending.
- `aQueuedRetryNeverActsOnThePlayerBuiltForOtherHeaders`: open(h1) builds A; post a retry; open(h2) builds B; advance 60 s. **Expect:** A was retired once, before B's build (ordered log); owner is B; the retry never ran; B recorded nothing.
- `aQueuedRetryNeverActsOnThePlayerBuiltForANewBufferSetting`: open(h1 to MEDIUM), then open(h1 to LARGE). **Expect:** A retired once; `owns(A)` false; `owns(B)` true; the retry never ran.
- `nothingIsInUseWhileTheOldPlayerIsLetGo`: inside the retire callback for A, call `post(retry)` and `owns(A)`. **Expect:** both false; queue empty; afterwards owner is B and nothing is pending.
- `lateEventsFromAnOldPlayerAreRefusedAfterEachKindOfChange`: for the same key, other headers and other buffer, `if (owns(old)) { state++; post(retry,0) }`; two FakePlayers that are equal but not identical. **Expect:** refused after a header or buffer change; an equal-but-different instance is refused; the reused player is accepted.
- `closeDropsAllWorkAndLetsGoOnce`: post retry, stall and park jobs; close twice; open(k1). **Expect:** retired once; nothing pending; the second close does nothing; the next open builds a fresh player.
- `aRepostedJobReplacesItsPendingCopy`: post at 1000, then at 2000; advance 1500, then 1000. **Expect:** it runs once, at about 2000.
- `aSelfRepostingStallCheckStopsWithItsPlayer`: a job that re-posts itself every 4 s runs twice; then open(k2); advance 20 s. **Expect:** no more runs; nothing pending.
- `aFailedBuildLeavesNothingInUse`: the build throws. **Expect:** A was retired once; owner is null; post returns false; the next open builds fresh.
- `onePlayersWorkIsNeverCancelledByAnothers`: two PlayerJobs on one queue; the first closes. **Expect:** the second's retry still runs.

`t/pb/RetiringTest.kt`:
- `eachPlayerIsLetGoOfInItsOwnMessage`: add 3 jobs, then deliver the messages one at a time. **Expect:** nothing runs on add; 3 messages are posted; each delivery runs one job, in order; `busy` until the third.
- `aPlayerIsReleasedExactlyOnce`: add 2; flush; deliver both, one of them twice. **Expect:** each job's count is 1; waiting opens ran once, at the flush.
- `anOpenWaitsForEveryEarlierRelease`: idle `deferred` returns false and posts nothing; busy returns true; the open runs once, in the same message as the last job.
- `anObsoleteOpenIsDroppedButCleanupCompletes`: A defers s1 then s2; B defers then cancels; C defers with `wanted = false`. **Expect:** only s2 opens; both releases ran once; registration order is kept.

`t/pb/MultiviewOwnershipTest.kt`. Harness: a real ConnectionBudget, MultiviewLeases and Retiring, plus a fake picture player whose `retire()` and deferred `open()` mirror E1.6/E1.7 and count physical connections.
- `closeThenImmediateReopen`: allowance 2; close 2 tiles, then enter with tiles 3 and 4. **Expect:** `budget.free == 2` before the drain; `take(3)` and `take(4)` succeed; no open before both releases; the connection peak is at most 2; each release happens once.
- `suspendThenImmediateResume`, plus a variant suspend → resume → suspend → drain → resume. **Expect:** never limited; opens only after the releases; the peak is at most the allowance; in the variant, nothing opens at the drain and the second resume opens at once; every release happens once.
- `closeToFullScreen`: a real LiveSession with a fake Engine mirroring openStream's gate lines; allowance 3 with 3 pictures; closeAll then `tune(src)`. Variants: (a) nothing else, (b) `tune(other)`, (c) `stop()`. **Expect:** `tune` returns Started; nothing opens before the last release; at the drain, (a) src opens once, (b) only other opens, (c) nothing opens; `inUse` is 1, 1 and 0.
- `repeatedCloseCalls`: closeAll twice; remove(tile) then closeAll. **Expect:** jobs = players; each releases once; leases dropped once; each view is given back once, and only after its release.

`t/pb/DecoderHealthTest.kt`:
- `aFastReleaseLeavesTheGateOpen`: `retired(1, false, 0, {true})`. **Expect:** `mayOpen` Open; `suspect` false.
- `aTimedOutReleaseWhoseThreadAlreadyEndedIsIgnored`: alive = false. **Expect:** Open; the episode stays 0.
- `aSlowReleaseIsOnlySuspectUntilItsThreadEnds`: at 100, Wait (≤500) and suspect; after the thread ends, at 900, Open; never stuck.
- `stuckOnlyOnceTheRetiredThreadOutlivesFiveSeconds`: Wait(1) at 4999; Stuck at 5000; exactly one "still blocked" line.
- `oneViewerTryPerStuckEpisode`: stuck at 5000. **Expect:** viewer gets Open at 5001; then Stuck at 5002, 35002 and 600000; non-viewer is always Stuck.
- `aViewerPressWhileWaitingKeepsTheTry`: a viewer during Wait at 1000 gets Wait; the first viewer call at 5001 gets Open.
- `theViewersTryThatBlocksJoinsTheSameEpisode`: Open, then `newPlayer() = 3`, then `retired(3, true, alive)`. **Expect:** the episode is unchanged; viewer gets Stuck.
- `tenPressesWhileStuckBuildAtMostOne`: a fake opener builds only on Open; 10 viewer calls. **Expect:** builds ≤ 1.
- `oneEndedThreadDoesNotClearAnotherBlockedPlayer`: two alive; one ends. **Expect:** still stuck; when both have ended, Open; the next timed-out retirement starts episode 2 with `viewerTried` false.
- `progressFromAPlayerBuiltBeforeTheEpisodeNeverClearsIt`: `progressed(1)` is false; after the viewer's player 3 is built, `progressed(3)` is true and gives Open, even though player 2 is alive.
- `aLateReportFromAnOlderEpisodeDoesNotClearANewerOne`: in episode 2 (mark ≥ 4), `progressed(3)` is false.
- `waitNeverPassesTheConfirmDeadline`: retired at 0, poll at 4800 → `Wait.ms == 200`.
- `timeoutOperationReadsMedia3sOwnEvidence`: ExoTimeoutException(1) → RELEASE; (3) → DETACH_SURFACE; IOException → -1; null → -1.
- `textIsTwoPlainLines`: exactly 2 lines; no `://` and no `@`.

The existing `MultiviewLeasesTest` and `LiveSessionTest` stay unchanged and must still pass.

### E1 acceptance
1. `./gradlew :app:compileDebugKotlin`, plus the four new test classes, `MultiviewLeasesTest` and `LiveSessionTest`, all pass.
2. Grep in PlayerHost.kt and MultiviewPlayer.kt:
   - `main.removeCallbacks(retry|stallCheck|parkPaused)` matches nothing;
   - `main.postDelayed` is used only for `reopen`;
   - `release()` is called only in LetGo.kt.
3. No `ExoPlayer` field remains reachable from a posted cleanup except through its captured `Retired`.
4. Log lines carry no names (§7.10 grep).

---

## 5. Stage E2: picture watchdog (C4, plus the C5 parts)

**Owned files:**
- new `pb/LivePictureWatch.kt`;
- `pb/PlayerHost.kt`, `pb/MultiviewPlayer.kt`, `ui/Multiview.kt`;
- `pb/LiveReconnect.kt` (`toSlow`);
- `pb/LiveTiming.kt` (one KDoc line at :8: "never compared with the picture watch's times (elapsedRealtime)");
- `HomeActivity.kt`, lines 1456 and 1482 only;
- tests: `t/pb/LivePictureWatchTest.kt`, `t/pb/LiveReconnectTest.kt`.

### Steps
**E2.1** Write `LivePictureWatch` (§2.2). In LiveReconnect add `fun toSlow() { if (attempt < quickMs.size) attempt = quickMs.size }` (LiveReconnect.kt, next to `failed` at :25-34).

**E2.2 PlayerHost glue**
1. Fields:
   - `private val watch = LivePictureWatch()` (one per host; it survives rebuilds);
   - `private var retryPosted = false`. Set it where `retry` is posted. Clear it as the first line of `retry` and in `retire()`.
   - `private var pictureNote: String? = null`.
   - `private var loadErrorAt = 0L` (elapsedRealtime; reset in `retire()`).
2. Add `private fun startJump() { jumping = true; val c = jobs.owner?.videoDecoderCounters?.also { it.ensureUpdated() }; watch.opened(elapsedRealtime(), c, c?.queuedInputBufferCount ?: 0) }`.
   It replaces the bare `jumping = true` at :372 (goLive), :612 (retry) and :652 (behind window). At :527 (openStream) it moves to after `p.prepare()` (:539).
3. `openStream`: call `watch.channel(source.key)` before the gate. Set `pictureNote = null`. After :540, `jobs.post(pictureCheck, CHECK_MS)`.
4. `watchPause` (:322-327): when `!paused && player != null`, `jobs.post(pictureCheck, CHECK_MS)`.
5. `Watch`:
   - add `override fun onPositionDiscontinuity(old, new, reason) { if (!jobs.owns(p)) return; watch.discontinuity(elapsedRealtime()) }`;
   - in `onPlaybackSuppressionReasonChanged` (:703-711), call `watch.rebase()` when the reason returns to NONE;
   - add `override fun onLoadError(eventTime, info, data, error, wasCanceled) { if (!jobs.owns(p) || wasCanceled) return; loadErrorAt = elapsedRealtime() }` (AnalyticsListener): Media3 is retrying the load itself (D14).
6. `pictureCheck` (`jobs.post` only):
   - Stop (don't re-post) when `session.playingKey == null || paused || error != null`.
   - Build the Look from `p.videoDecoderCounters` after `ensureUpdated()`:
     - `modeOf(p.playWhenReady, p.playbackSuppressionReason, offScreenOff /* false until E3 */, p.surfaceSize.width)`;
     - `p.isPlaying`;
     - `!p.currentTracks.isEmpty`;
     - `p.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)`;
     - `recovering = retryPosted || refusal.shown || reopenPosted || now - loadErrorAt < LOAD_RETRY_MS` (reopenPosted is set and cleared beside `reopen`; `LOAD_RETRY_MS = 8_000`, longer than Media3's longest retry wait of 5 s, so the watch never reconnects while Media3 does);
     - `beat?.silentMs(now) ?: 0`.
   - Act on the verdict (step 7). Then `if (watch.takeMoved()) pictureMoved()`. Then re-post.
7. Verdict actions:
   - SHOWN: nothing more. The timing line still comes from `onRenderedFirstFrame` (:699-701).
   - WAITING_SERVER / WAITING_PICTURE:
     - `pictureNote = text`, publishing only on change;
     - log once per window: "Live: waiting for the channel (no tracks|no picture data) 15 s after opening".
   - NO_PICTURE:
     - If `watch.takeQuick()`: log "Live: no picture 15 s after opening (input queued N, decoder starts M); opening it again on a new player", then `openStream(source, byViewer = false, fresh = true, keepTries = true)`.
     - Otherwise: log "…; trying again every 30 s", then `p.stop(); reconnect.toSlow(); reconnectAfter("no picture", LivePictureWatch.NO_PICTURE_LINE, ended = false)`. This produces waitReason "…\nTrying again every 30 seconds" (:812).
   - FROZEN:
     - If `takeQuick()`: log "Live recovery: the picture stopped (no new frames for 20 s); opening it again on a new player", then the same fresh reopen.
     - Otherwise (the quick reopen already failed in this episode, CORRECTIONS 5): log "Live recovery: the picture stopped again; trying again every 30 s", then the same slow lane as NO_PICTURE (`p.stop(); reconnect.toSlow(); reconnectAfter("picture stopped", LivePictureWatch.NO_PICTURE_LINE, ended = false)`). `p.stop()` must come before `toSlow()`: its synchronous `onIsPlayingChanged(false)` runs `LiveReconnect.settle`, which would otherwise zero `attempt` after a steady run (LiveReconnect.kt:50-53).
   - BLOCKED: log once per open "Live: the player's thread hasn't answered for N s". No action.
   - Every verdict other than WAITING clears `pictureNote`.
8. `pictureMoved()`:
   - `health.progressed(serial)`;
   - if `reconnecting`: log "Live recovery: picture back after N ms", then `reconnecting = false; waitReason = null`;
   - `publish()`.
9. `onIsPlayingChanged` (:692-696): skip clearing reconnecting and waitReason while `watch.owed`.
10. `status()` (:823-842):
    - `playing = p?.isPlaying == true && !watch.owed`;
    - `waiting = waitReason ?: pictureNote.takeIf { !reconnecting }`.
11. `reconnectAfter` and `openStream` clear `pictureNote`.

**E2.3 MultiviewPlayer glue.** Same watch and fields. `startJump()` replaces :102, :201 and :214.
- `watch.channel(source.key)` and `watch.opened()` run only on an `open()` that actually builds or prepares, never on a deferred one.
- `loadErrorAt` and `onLoadError` as in E2.2 (on the analytics half of its `Watch`, E1.5).
- Add `fun check(now)`: the same Look and actions, scoped to "a picture". The quick reopen is `jobs.close(::retireNow); open(source!!, surface!!, keepTries = true)`.
- The slow lane (NO_PICTURE or FROZEN after the quick reopen) sets `slowNoPicture = true`. It is cleared on MOVING and when a different channel is opened.
- SHOWN logs "Multiview: a picture shown in N ms".
- Add `note` (the WAITING text):
  - `waitText = refusal.message() ?: waitReason ?: note ?: "Reconnecting…"` (:79);
  - `val textNow = refusal.shown || (note != null && !reconnecting)`;
  - `waiting` (:71-76) is also true while `reconnecting && watch.owed`.

**E2.4 Multiview**
- `pictureCheck` is one shared Runnable on `main` (:99). It checks `for (t in model.tiles) if (!t.gone && !t.limited) t.player.check(now)` with one shared `now`, and re-posts while `isOpen && running`.
- It is posted in `enterWith` after the two `addTile` calls (:167-169, when running) and in `resume` (:233-240).
- It is removed in `closeAll` (:186-206) and `suspend` (:209-230).
- `refresh` (:356) passes `p.textNow` in place of `p.refused`.
- keepScreenOn becomes `any { !limited && error == null && !player.slowNoPicture }`.

**E2.5 HomeActivity**
- :1456 `status.waiting == null` becomes `(status.waiting == null || !status.reconnecting)`.
- :1482 `refused = refused != null` becomes `refused = refused != null || (status.waiting != null && !status.reconnecting)`.

### E2 unit tests
All in `t/pb/LivePictureWatchTest.kt`. Looks are taken every 4 s unless stated.
- `firstFrameWithinTheWindowIsShownOnce`: rendered 0 at 4 s, 12 at 8 s. **Expect:** SHOWN at 8 s with `shownAfterMs` 8000; NONE after; never NO_PICTURE.
- `noTracksFor15SecondsSaysWaitingAndNeverReopens`: tracks unknown up to 60 s. **Expect:** NONE before 15 s, then WAITING_SERVER; `takeQuick()` is still true afterwards.
- `tracksButNoVideoInputSaysWaitingForThePicture`: queued 0 for 20 s. **Expect:** WAITING_PICTURE, never NO_PICTURE.
- `fedButNothingOutFor15SecondsIsNoPictureCountedFromFirstInput`: fed at 12 s. **Expect:** WAITING at 16 s, NO_PICTURE at 28 s, the next one at least 15 s later.
- `alexaBeforeTheFirstFrameRestartsTheWindow`: SUPPRESSED from 6 to 30 s, VISIBLE from 32 s. **Expect:** NONE through 44 s, NO_PICTURE no earlier than 47 s; SHOWN if it renders at 36 s.
- `alexaWhilePlayingNeverFreezesAndRebaselinesOnResume`: suppressed 40 s with rendered static; visible again with rendered static until 156 s. **Expect:** no FROZEN. A control run that is VISIBLE and playing gets FROZEN at its 20 s look.
- `everySuppressionReasonPausesTheWatch`: `modeOf` for reasons 1-4 gives SUPPRESSED; width 0 or -1 gives HIDDEN; videoOff gives VIDEO_OFF; `playWhenReady` false gives OFF.
- `bufferingStallIsNeverFrozen`: not playing for 60 s. **Expect:** no verdict; FROZEN only 20 s after playback resumes with static frames.
- `frozenOutputWhilePlayingIsFrozenOnce`: the real frozen-output case, rendered stuck at 5400. **Expect:** NONE at 16 s (and at the 19.9 s boundary); FROZEN at the first look at or after 20 s; then NONE for another 20 s.
- `droppedAndFlushSkippedOutputDoNotCountWhenVisible`: skipped +40 per look and dropped rising. **Expect:** FROZEN at 20 s.
- `seekFlushSkipsDoNotCountAndDiscontinuityHolds30s`: `discontinuity(100 s)`. **Expect:** no FROZEN before 130 s; FROZEN at the first look at or after 130 s.
- `videoFormatChangeHoldsFrozenFor30s`: format identity changes at 200 s. **Expect:** no FROZEN before 230 s.
- `timestampJumpOfTenSecondsIsNotFrozen`: static 10.4 s, then moving. **Expect:** never FROZEN.
- `newCountersObjectStartsFromZero`: A at 2000, then B at 5. **Expect:** counted as progress.
- `aResetDoesNotHideAFreeze`: B stays at 0 while playing. **Expect:** FROZEN about 20 s after B appeared.
- `reusedDecoderWithZeroInitsCountsAsWorking`: inits 0, rendered 30 gives SHOWN; inits 0, queued 80, rendered 0 gives NO_PICTURE; inits never change a verdict.
- `initCountsOfDifferentPlayersAreNeverCompared`: inits 3, then a new object with inits 1, both moving. **Expect:** only SHOWN; `countersSeenAt` is the second object's first look.
- `radioIsNeverJudged`: video not selected, 10 minutes. **Expect:** only NONE, and no WAITING once tracks are known.
- `hiddenSurfaceNeverRaisesAVerdictButCountsDecoderOutput`: HIDDEN for 120 s, skipped rising, then everything static. **Expect:** only NONE; `lastProgressAt` follows the skipped rise.
- `backFromHiddenStartsAFreshWindow`: VISIBLE from 300 s with static frames. **Expect:** FROZEN no earlier than 320 s.
- `videoOffIsNeverJudged`: VIDEO_OFF for 5 minutes. **Expect:** NONE; after `opened()` the normal rules apply.
- `aGapBetweenLooksRebaselines`: no looks from 4 s to 60 s. **Expect:** no FROZEN at 60 s.
- `threadSilenceIsBlockedUntilTheWindowEnds` (D13): fed nothing, silent ≥3 s from 8 s. **Expect:** BLOCKED at 8 s and 12 s; NO_PICTURE at the first look at or after 15 s. Variant: silence ends at 12 s → a fresh window, so NO_PICTURE no earlier than 27 s.
- `aBlockedThreadAfterFramesStillFreezes`: shown, playing, silent, rendered static. **Expect:** BLOCKED before 20 s, then FROZEN.
- `noVerdictWhileARetryIsPendingOrRefused`: `recovering = true`. **Expect:** NONE; the verdict comes on the next eligible look once it is false.
- `oneQuickReopenPerChannelEpisode`: `takeQuick` gives true, then false; `channel('a')` again leaves it false; `opened()` for the same key leaves it false.
- `anotherChannelStartsANewEpisode`: `channel('b')` gives true.
- `steadyFramesGiveTheAllowanceBack`: progress on 3 looks over 8 s leaves it used; a run of 10 s or more restores it.
- `movingNeedsMeaningfulFramesNotReadiness`: 10 frames gives no MOVING; 25 frames gives MOVING once; `owed` clears.
- `repeatedFreezesNeverSilenceTheWatch`: 5 freezes. **Expect:** FROZEN every time; `takeQuick` false after the first and true after a steady run.
- `textsArePlainAndShort`: every line is 48 characters or fewer; no placeholders.

In `t/pb/LiveReconnectTest.kt`:
- `toSlowSkipsTheQuickTries`: `toSlow()` then `failed(0)` gives SLOW_MS and `slow` is true; `reset()` restores the 1 s first try.
- `toSlowDoesNotShortenAnAlreadySlowRun`: 6 failures then `toSlow()`. **Expect:** `attempt` does not decrease.

### E2 acceptance
- Compile passes, and so do LivePictureWatchTest and LiveReconnectTest, plus all E1 tests.
- No HomeActivity change beyond the 2 lines.
- `Status` gains no field.

---

## 6. Stage E3: measured optimisations, hidden-video release, remaining items, full suite

**Owned files:**
- new: `pb/LiveEvents.kt`, `pb/SameInstance.kt`, `pb/LiveOffScreen.kt`;
- `pb/PlayerHost.kt`, `pb/MultiviewPlayer.kt`, `pb/LiveTiming.kt`, `pb/LiveReconnect.kt`, `pb/LiveRefusal.kt`, `pb/LiveLoadControl.kt`;
- `HomeActivity.kt`;
- `vod/ui/VodPage.kt` (one accessor) and `shell/NavRail.kt` (one accessor);
- `ui/Multiview.kt`, `ui/MultiviewRules.kt` (`retryOffsetMs` only);
- `live/LiveSync.kt`, `live/ScopeLists.kt`, `ui/LivePage.kt` (guide lists), `ui/GuideView.kt`;
- `ui/GlassBackdrop.kt` and `live/SmartPlayOrchestrator.kt` (delete);
- tests listed below.

Each item below is its own commit.

### E3.1 publish-churn (D17)
1. Add `object LiveEvents { fun publishes(type: Int) = type != Player.EVENT_CUES && type != Player.EVENT_METADATA }`.
2. `Watch.onEvents` (formerly PlayerHost.kt:621): `for (i in 0 until events.size()) if (LiveEvents.publishes(events.get(i))) { publish(); return }`. MultiviewPlayer (formerly :209) does the same with `onChange()`.
3. `Watch.onVideoInputFormatChanged(...)` and `onAudioInputFormatChanged(...)` each publish once, behind the guard.
4. Add `class SameInstance<K : Any, V>(make: (K) -> V) { fun of(k: K): V; fun clear() }`, compared by identity. PlayerHost:
   - `trackLists = SameInstance<Tracks, Pair<List<Track>, List<Track>>> { tracksOf(it, TEXT) to tracksOf(it, AUDIO) }`;
   - `status()` :834-835 uses `trackLists.of(tracks)`;
   - `trackLists.clear()` is called in `retire()`.

### E3.2 steady-multiview-redraws (D18)
There is no code change. Every sink is already change-guarded:
- MultiviewBoard.kt:77-82, 94-101, 107-113, 116-121, 133-137, 176-181;
- BusyOverlay.kt:90-101;
- BusySigns.kt:134-153.

Add one log-only metric line to MultiviewPlayer (correction 8):
- record `reconnectingSince` in `reconnectAfter` (:292-303) when `reconnecting` goes from false to true;
- in `onIsPlayingChanged(true)` (:242-252), log "Multiview recovery: a picture plays again after N ms (k tries)".

Conditional fix, only if §8 P4 fails: `if (isShown) invalidate()` in GuideView.tick (GuideView.kt:1080-1103), and skip `showDetails` in LivePage.clockTick (LivePage.kt:2341-2347) while the guide is INVISIBLE (:1270).

### E3.3 Multiview close trim (D19)
In `Multiview.closeAll`, call `board?.trimSoon()` after `finishMotion()` (Multiview.kt:198-202).

### E3.4 60 s hidden-video release (offscreen-decoder; D2, D16)
1. Add pure `LiveOffScreen`:
   - `seen(v, now): Action {NONE, ARM, BACK}`;
   - `due(now, open, paused, parked, decoderOk, outputMovedAt): Boolean`. It is true only when all hold: unseen for at least AFTER_MS; open; not paused or parked; `decoderOk`; `now - outputMovedAt <= HEALTHY_MS`; not already off. It then sets `off`.
   - `coming(): Boolean`, true once while off;
   - `reset()`;
   - `AFTER_MS = 60_000`, `HEALTHY_MS = 10_000`. All times are elapsedRealtime.
2. PlayerHost:
   - `dropPicture` is posted with `jobs.post(dropPicture, AFTER_MS)`, so open, close, replacement, park and stop drop it automatically. Each run computes `due(now, …, decoderOk = !health.suspect(now), outputMovedAt = watch.lastProgressAt)`.
     - If false and still unseen, re-post after AFTER_MS.
     - If true:
       - capture `heldSize = p.videoSize` and `heldVideo = p.videoFormat`;
       - apply `p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()`;
       - log once "Live: picture out of sight 60 s, its video decoder let go (sound plays on)".
   - `setPictureSeen(seen)`: false arms the timer; true does `jobs.cancel(dropPicture)` and calls `pictureBack()` if off.
   - `pictureComing()`: `pictureBack()` if off; if still unseen, re-arm.
   - `pictureBack()`:
     - first the gate (CORRECTIONS 5: on plain TS the return reconnects and makes a new video decoder): if `health.mayOpen(now, byViewer = false)` is not Open, `hold(g)` and return (its `reopen` goes through `openStream`, which re-enables VIDEO);
     - `startJump()`;
     - `timing.back(uptimeMillis())`;
     - re-enable VIDEO.
   - `retire()` and `openStream` call `offScreen.reset()`. `openStream` (:533-536) always adds `.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)`, and re-arms if unseen.
   - `status()` (:831-833) keeps the last shape while video is off:
     - `video = p?.videoFormat ?: heldVideo`;
     - `videoSize = p?.videoSize?.takeIf { it != VideoSize.UNKNOWN } ?: heldSize ?: VideoSize.UNKNOWN`.
     `heldVideo` and `heldSize` are cleared in `openStream` and `retire`.
   - The watch Look uses `videoOff = offScreen.off`, which gives VIDEO_OFF.
3. LiveTiming: add `fun back(now)`, setting `openedAt = pressedAt = now` with a BACK mode. `firstFrame` then returns "Live: picture back in N ms". `opened()` clears BACK.
4. HomeActivity:
   - Add `noteSeen()`. It calls `player.setPictureSeen(v)` only when `v` changes, where `v = surface.visibility == VISIBLE && laidAt != null && !multiviewOn && (!pipOn || videoFull || (PipRules.pictureShows(pipVeiled, pipShift, canFollow) && holeNow.bottom > pipClip))`.
   - Call `noteSeen()` at the end of showPipSizing (:630), showPipShift (:656), showPipHole (:675), hideVideo (:1315) and settleVideo (:1335).
   - Call `player.pictureComing()` at the earliest return signals:
     - pipFollow (:606), when `endHole.bottom + page.pipShiftTarget() > pipClip && !pipVeiled`;
     - focusWatcher (:975), when the focused view is the rail's Live TV row;
     - the showTab LIVE branch (:887), before endPip;
     - the first line of pipToFull (:572). This covers held Back through pipBack (:703-716).
5. VodPage: add `fun pipShiftTarget(): Float = if (pipOn) -pageSpring.target else 0f`, next to VodPage.kt:2356.
6. NavRail: add `fun tabOf(v: View): Tab?` over `items` (NavRail.kt:94).

### E3.5 ended-faster (SPEC:145-148, D24)
- LiveReconnect.kt:62: `ENDED_FIRST_MS 300 → 150`.
- Change to `failed(now, ended, decoder = false)` (:25-34). When `decoder && !decoderTried`, set `decoderTried = true` and wait DECODER_FIRST_MS (300). `attempt` still counts. `decoderTried` is cleared in `reset()` and wherever the steady settle zeroes `attempt` (:51-53).
- PlayerHost companion: `internal val DECODER_ERRORS = setOf(PlaybackException.ERROR_CODE_DECODING_FAILED)`. CANT_DECODE (:866-871) and CANT_DECODE_TRIES (:872) stay unchanged.
- PlayerHost :680 and MultiviewPlayer :239 pass `decoder = e.errorCode in PlayerHost.DECODER_ERRORS`.
- Measurement line in `Watch.onLoadCompleted`. When `mediaLoadData.dataType == C.DATA_TYPE_MEDIA && trackFormat == null && eventTime.mediaPeriodId == eventTime.currentMediaPeriodId`, log "Live: the provider ended the stream with N ms loaded ahead", using `p.totalBufferedDuration`.

### E3.6 not-a-stream (SPEC:150-154)
- `LiveRefusal.failed(httpCode, notAStream = false)` (LiveRefusal.kt:41-50). When `notAStream && !played`, `streak++`; at REFUSALS_TO_SAY (:62) set `code = NOT_A_STREAM` (-1). `shown` is unchanged (`code != 0`).
- `message()` (:57): for NOT_A_STREAM, "This channel isn't sending a video stream right now\nTrying again in a moment"; otherwise the existing HTTP text.
- PlayerHost :677-680 and MultiviewPlayer :237-239 pass `notAStream = e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED`. When it applies, the log says "not a video stream" in place of the code.

### E3.7 log-privacy (SPEC:160-162)
In LiveSync.kt at :185, 223, 238, 265, 272, 314 and 327, replace `"${p.name}"` with `playlist ${p.id}`. A grep of `live/` and `playback/` at 931d226 finds no other name in a log.

### E3.8 mv-retry-stagger (SPEC:164-165)
- `MultiviewRules.retryOffsetMs(index) = (index * 250L).coerceAtMost(750L)`.
- `MultiviewPlayer.setRetryOffset(ms)` is added to the wait in `reconnectAfter` (:297).
- `Multiview.applyPlayers` (:371-379) sets it per index.

### E3.9 rebuffer log only (SPEC:185-186)
- `LiveStallWatch` (LiveLoadControl.kt:80-105) gains `refillPerS(now, bufferedMs): Float?`, which returns the rate once a stall has lasted at least 10 s.
- `stallCheck` logs "Live rebuffer: refill X s per s over 10 s" once per stall.
- No behaviour changes.

### E3.10 guide-scale (SPEC:167-172)
- ScopeLists (live/ScopeLists.kt:12-71):
  - `putWithParts(key, version, list, parts: Map<K, IntRange>)` keeps the big list together with each part's range.
  - `get(key)` serves a part as `big.subList(range)` only while that union is held. Otherwise it returns null, and the playlist's list is read alone as today.
- LivePage.listFor (LivePage.kt:1084-1091): the AllPlaylists branch (:1087) builds the union and its ranges, then calls `putWithParts`.
- Row index:
  - Add `ScopeLists.rowIndex(keys): Map<K, Int>?`, which is non-null only when there are more than 5000 keys. It is built on the guide (bg) thread with the list.
  - GuideView `rowOf` (GuideView.kt:314) and the lookups at :406 and :419 use it when non-null, else `indexOf`.
  - The index is dropped with the list.

### E3.11 small-cleanups (SPEC:181-183)
1. Delete `live/SmartPlayOrchestrator.kt`. At 931d226 only that file references `SmartPlayOrchestrator`, `PlaybackSink` and `Selection` (grep).
2. No glass copy without a frame. In GlassBackdrop's copy path (GlassBackdrop.kt:835-905), after a result that is not COPY_SUCCESS, skip copies until the next first frame. If the permanent-dark rule at :623 already covers the failures seen, record "not needed" and make no change.

### E3 unit tests
- `t/pb/LiveEventsTest`:
  - `cuesAloneDoesNotPublish` (false);
  - `metadataAloneDoesNotPublish` (false);
  - `stateAndLoadingAndTracksPublish`: PLAYBACK_STATE, IS_PLAYING, IS_LOADING, TRACKS, VIDEO_SIZE, PLAYER_ERROR and TIMELINE are all true;
  - `unknownTypePublishes` (99 is true).
- `t/pb/SameInstanceTest`:
  - `sameInstanceComputesOnce`;
  - `newInstanceRecomputes`, for an equal but different instance;
  - `clearForgetsOldKey`, recomputing and keeping no reference.
- `t/pb/LiveOffScreenTest`:
  - `dropsOnlyAfterSixtySecondsUnseen`: 59999 false, 60000 true;
  - `neverDropsUnhealthyOrIntentionalStates`: paused, parked, not open, decoder not OK, or output 10001 ms ago are all false;
  - `healthyBoundaryIsTenSeconds`: 10000 true, 10001 false;
  - `backExactlyOnce`;
  - `comingWhileOnDoesNothing`;
  - `notDroppedTwice`;
  - `resetClearsOffAndTimer`;
  - `stillUnseenAfterComingRearms`.
- `t/pb/LiveTimingTest.backLogsPictureBackNotChannelShown`: `back(1000)`, then `firstFrame(2200)` gives "Live: picture back in 1200 ms"; the second call gives null; a later `opened()` logs "Channel shown".
- `t/pb/LiveReconnectTest`:
  - `aStreamThatEndedIsOpenedAgainAlmostAtOnceTheFirstTimeOnly` (existing, now expects 150);
  - `aDecodingFailureIsTriedAgainQuicklyOncePerSteadyPeriod`: 300, then the quick list; the steady reset restores it;
  - `decodingFailedIsNotACantDecodeError`: `PlaybackException.ERROR_CODE_DECODING_FAILED !in PlayerHost.CANT_DECODE`, `in DECODER_ERRORS`, and `CANT_DECODE_TRIES == 2`. These keep unlimited retries.
- `t/pb/LiveRefusalTest`:
  - `firstRefusalIsSilentAndQuick`: one 403 gives `shown` false; a second gives `shown` true with `waitMs` 5000;
  - `twoNotAStreamFailuresSayItPlainly`: shown, the not-a-stream text, waits of 1 s then 5 s;
  - `notAStreamAfterFramesIsNotCounted`;
  - `anHttp4xxAfterNotAStreamShowsItsOwnCode`: a 404 shows 404.
- `t/ui/MultiviewRulesTest.retriesAreStaggeredAtMost750msApart`: indices 0..4 give 0, 250, 500, 750, 750.
- `t/pb/LiveLoadControlTest`:
  - `refillRateIsReportedOnceAfterTenSeconds`: 0.3 s/s gives 0.3 once; under 10 s gives null;
  - existing stall tests are unchanged.
- `t/live/ScopeListsTest`:
  - `aPlaylistIsServedFromTheHeldUnionAsAView`: the same rows, and identity shared with the union backing;
  - `withoutTheUnionAPlaylistIsReadAlone`: null;
  - `partsGoWithTheUnionOnChange`: a version bump gives null;
  - `rowIndexOnlyForLongLists`: 5000 gives null; for 20000, `index[k] == keys.indexOf(k)`.

### E3 acceptance
1. Compile passes, and so do the focused tests.
2. Then the **full suite** `./gradlew :app:testDebugUnitTest` passes.
3. A grep of HomeActivity for `setPictureSeen` and `pictureComing` shows exactly the sites in E3.4.
4. `SmartPlayOrchestrator` has no references.

---

## 7. Stage E4: chain-on-close (last, own commit, own acceptance)

**Owned files:**
- new `pb/LiveChain.kt`;
- `pb/PlayerHost.kt`, `pb/LiveLoadControl.kt`;
- tests: `t/pb/LiveChainTest.kt`, `t/pb/LiveLoadControlTest.kt`;
- RESUME.md (the decision).

It is single view only. MultiviewPlayer never chains.

### Steps
1. Write pure `LiveChain`:
   - `shouldChain(progressive, mediaLoad, currentPeriod, items, playedMs, paused, decoderOk, now): Boolean`. It requires all of: progressive; mediaLoad; currentPeriod; `items == 1`; `playedMs >= 5_000`; fewer than 6 queued in the last 60 s; not paused; decoderOk.
   - `queued(now)` and `transitioned(now)`.
   - `isQueued`.
   - `inGrace(now)`: true from `queued` until `transition + 2 s`, and never past `queued + 20 s`.
   - `afterError(queued, sourceError): ENDED_PATH | NORMAL`.
   - `reset(sameChannel)`: the per-minute window is cleared only for a new channel.
2. The trigger, in `Watch.onLoadCompleted`, guarded by `owns(p)`:
   - `mediaLoadData.dataType == C.DATA_TYPE_MEDIA`;
   - `trackType == C.TRACK_TYPE_UNKNOWN`;
   - `trackFormat == null`;
   - `eventTime.mediaPeriodId != null && == eventTime.currentMediaPeriodId`;
   - `!p.isCurrentMediaItemDynamic`;
   - `kind` is not HLS or DASH;
   - `p.mediaItemCount == 1`;
   - played time measured on elapsedRealtime since the item's first READY;
   - `!paused && p.playWhenReady`;
   - `!health.suspect(now)`.

   When it fires:
   - snapshot the sound and captions, as `bufferChanged` does (:392-394);
   - `p.addMediaItem(liveMediaItem(source))`;
   - `chain.queued(now)`;
   - `control.cushion.takeOver = true`;
   - log "Live: the provider ended the stream (N ms loaded ahead); the next connection is queued". This replaces the E3.5 line for that event.
3. Bounded queue:
   - `Watch.onMediaItemTransition(reason AUTO)`:
     - `p.removeMediaItem(0)`;
     - `chain.transitioned(now)`;
     - copy the snapshot into `pickAgainKey`, `pickAgainAudio` and `pickAgainCaption`. `onTracksChanged` (:623-628) re-picks them.
   - `dropQueued(p)` removes the items after `currentMediaItemIndex`, then those before it. It is called first in `reconnectAfter` (:803-816) and in `retry` (:604-618).
   - `openStream`'s `setMediaItem` (:538) replaces both items. It also calls `chain.reset(sameChannel = source.key == lastKey)` and clears `takeOver`.
   - `retire()` resets the chain.
4. A failed next connection. This branch is in `Watch.onPlayerError`, after the TIMEOUT branch: if `chain.isQueued && p.mediaItemCount > 1 && e.type == TYPE_SOURCE`, then:
   - `dropQueued(p)`;
   - log "Live: the next connection failed (CODE[ http])";
   - `reconnectAfter("stream ended", "The channel stopped", ended = true)`;
   - return.
   It never calls `refusal.failed`.
5. Grace:
   - `noteStall`'s BUFFERING branch (:747-756), while `chain.inGrace(now)`: skip only `stalls++` and the log line. Keep `stallWatch.started` and the stallCheck post, so a dead next item is reconnected at LIMIT_MS (12 s).
   - At the first READY after the transition: clear `takeOver` and log "Live: the next connection took over after W ms waiting".
6. LiveCushion (LiveLoadControl.kt:29, 122):
   - add `startUs` (from `buffer.startMs`) and `@Volatile var takeOver = false`;
   - add pure `startNeedUs(rebuffering, takeOver, target)`.
   - In `shouldStartPlayback` (:155-161), insert **before** :156 (so `buffered`, today computed at :158, moves up with it): `if (cushion.takeOver && parameters.rebuffering) return Util.getPlayoutDurationForMediaDuration(parameters.bufferedDurationUs, parameters.playbackSpeed) >= cushion.startUs` (D23).
7. Decoder record. From the transition until the first READY plus 2 s, record:
   - the first video and audio `DecoderReuseEvaluation` (result and `discardReasons`);
   - the video `decoderInitCount` and `decoderReleaseCount` deltas, after `ensureUpdated`;
   - the `onAudioTrackInitialized` count.
   Log one line: "Live: take-over decoders: video kept|flushed|reconfigured|made again (reasons 0x..), inits +n; sound …, new AudioTrack n".

### E4 unit tests
`LiveChainTest`:
- `onlyProgressiveMediaLoadOfPlayingPeriod`;
- `queueBoundedToTwo`;
- `playedThreshold` (4999 false, 5000 true);
- `sixPerMinuteThenWindowSlides`;
- `pausedOrUnhealthyDecoderNeverChains`;
- `graceIsBounded`: queued at 0 and transitioned at 3000 gives true at 4999 and false at 5001; with no transition, false at 20001;
- `sourceErrorWhileQueuedEndsLikeEnded`: ENDED_PATH, NORMAL, NORMAL;
- `resetClearsQueueAndGraceButNewChannelClearsWindow`.

`LiveLoadControlTest`:
- `takeOverRebufferNeedsOnlyStartBuffer`: 1.5 s during a take-over, against `afterStallNeedUs` without one; not rebuffering uses the inner rule.

### E4 acceptance
**Code:**
- Compile passes, the focused tests pass, then the full suite passes.

**Keep the commit only if the Max A/B (§8 P11) passes all of these:**
- the total interrupted seconds over the chain blocks are lower than over the matching plain blocks (CORRECTIONS 7), and the median interrupted ms per provider close is at least 30 % lower;
- no 15-minute block is worse;
- no refusal or "isn't available" message caused by a next connection;
- at most 1 provider connection per channel in every 1 s sample;
- settled PSS within +10 MB;
- 0 false watchdog actions;
- the decoder record is reported.

Otherwise `git revert` the commit; the E3.5 measurement line stays. Record the decision in RESUME.md.

---

## 8. Merge and verification (C8)

### 8.1 Order
1. **M0.** Merge Stage L into the engine branch before E1.9 (D20). Run compile and MultiviewRulesTest.
2. **M1.** After E4, on the combined code:
   - `./gradlew :app:compileDebugKotlin`;
   - the full `./gradlew :app:testDebugUnitTest`;
   - `./gradlew :app:assembleRelease`.
   CI repeats both on the PR (build.yml:26-29; artifact `FirePlayer-<run+13>` at :30-35; a release only on main, :36-43).
3. **M2.** Adversarial review: lifecycle, lean, conformance to this file, privacy and text. Fix what it finds, then run the full suite again.
4. **M3.** The lead pushes and opens the PR. Install the CI artifact on the **Max only**, never the Plus.

### 8.2 Focused test set (run per stage, all of it at the end)
- Stage L / layout: MultiviewRulesTest.
- E1: PlayerJobsTest, RetiringTest, MultiviewOwnershipTest, DecoderHealthTest.
- E2: LivePictureWatchTest.
- E3 and E4: LiveReconnectTest, LiveRefusalTest, LiveEventsTest, SameInstanceTest, LiveOffScreenTest, LiveTimingTest, LiveChainTest, LiveLoadControlTest, ScopeListsTest.
- Unchanged suites that must still pass: LiveSessionTest, MultiviewLeasesTest.

### 8.3 Test-only bench build (never merged)
**Where it lives.** A local-only branch in a separate worktree, never pushed. Build it with `BUILD_NUMBER=<number of the PR artifact installed on the Max> ./gradlew :app:assembleRelease`. That gives the same release key as CI (app/build.gradle.kts:24-32, 45-48). Reinstall it with `install -r`; the next CI artifact installs over it.

**Fallback.** Push one commit titled "TEST ONLY - bench, revert before merge" that contains a guard in app/build.gradle.kts: `throw GradleException` when `GITHUB_REF == refs/heads/main`. Then:
1. push its `git revert`;
2. install the revert's artifact last;
3. edit the squash message.

The debug `.next` app (build.gradle.kts:49-55) has no playlists, so it can't be used.

**`FaultBench.kt` (pb/).** A receiver for action `app.fireplayer.BENCH`, registered while PlayerHost exists. Its faults:
- `late-events`: 300 ms after a replacement, invoke the old player's `Watch` with ENDED, an IO error, isPlaying, a first frame, decoder init and loadCompleted. Expect all of them to be refused.
- `queued-retry` (and an `mv-` twin): a real IO error queues a retry; 200 ms later, reopen with an extra dummy header. Expect no stale try line.
- `release-delay`: Retiring jobs are posted 2 s late.
- `suspect-force`: the suspect rule is forced true.
- `block N`: a PlayerMessage on the playback looper waits on a latch for up to N s.
- `block-next-open N`: the block goes in right after `prepare()`.
- `unblock`: releases the latch.
- `set-output-block`: the video renderer holds set-output for 3 s once.
- `freeze-video` / `no-picture`: a ForwardingRenderer around the video renderer returns early from `render()` while armed. The thread stays healthy.
- `focus-loss N`: a transient focus request in the app.
- `refuse-next CODE` / `delay-next MS` / `silent-server`: an HTTP factory wrapper in `buildLive` that fails, delays, or accepts and sends nothing.
- `format-next`: the same wrapper serves the next connection of the playing channel from another channel of the same playlist with a different picture size and sound format (a stream format change at the take-over).

It also carries the toggles `chainOn`, `exactCorners` and `trimAfterMoves`. Final metrics always come from the clean build.

### 8.4 Max protocol (clean build unless marked bench)
**P0 Conditions.** The same Max and Fire OS build (record `ro.build.version.incremental`), with matching:
- the display mode and network;
- the Live TV buffer setting, Multiview grid, Glass and Look settings;
- the baseline channels, identified by internal key in private notes only;
- the screensaver timeout.

Before each block, force-stop and cold-start the app, and mute once. 1.0.374 can't be reinstalled, so "before" is RESUME.md's baseline. Any claim not measured is marked **UNVERIFIED**.

**P1 Lean baseline.** Fail if any figure is worse by more than 10 % or 10 MB.

| Measure | Baseline (1.0.374) |
|---|---|
| Cold start ×3 | 1193 / 767 / 772 ms |
| Home | 132 MB PSS, 40 MB graphics, 0 % CPU idle |
| One channel full screen | 163 MB PSS, 17 MB graphics, 28-30 % CPU |
| Fresh 3-picture Multiview after 3 min | 253 MB PSS, 117 MB graphics, 65 % CPU |
| Zap ×8 | 1.4-4.4 s |
| Multiview open | 3.2-3.7 s |
| Add a picture | 4.2 s |
| Close on the main thread | 200-450 ms |

**P2 Layout and D-pad.**
- Screenshots of 2, 3, 4 and large; the Add button is 8 dp.
- Every move from §3 L1 tests.
- 3→4 with no overlap.
- Sound-follow is instant.

**P3 Repeated identical layout cycles** (bench, 4 variants: Path or exact corners, no-trim or trim; fresh process each).
- One cycle: three pictures, OK, wait 3 s, OK, wait 3 s.
- Sample at cycles 0, 5 and 10, then +35 s and +120 s, then at 15 and 20, then +35 s:
  - meminfo: PSS, GL mtrack, EGL mtrack, Gfx dev;
  - gfxinfo: GPU, Scratch, Texture;
  - SurfaceFlinger layer count.
- **"Stabilises"** means: from cycle 10 to 20 it grows ≤ 2 MB, and the +35 s value is within +10 MB of cycle 0.
- Corners: screencap pixels more than 1 px outside the arc are black.
- Jank % and p90 over 10 moves are no worse than with the Path.
- Remote latency stays within the baseline's 207-225 ms.
- Keep or revert A and B separately.

**P4 Steady redraws.** 3 pictures, 60 s with no recovery line: at most 4 frames. Over 10 minutes, frames per reconnect should be about the spinner's seconds × 60. If this fails, apply the E3.2 guards.

**P5 30-min three-picture endurance.** Record:
- PSS and graphics every 90 s;
- CPU at 5, 15 and 30 min;
- total interrupted s (the sum of "plays again after N ms");
- reconnects per hour;
- remote_perf lines;
- false NO_PICTURE / FROZEN = 0;
- keepScreenOn behaviour.

**P6 Four-picture smoke test, 5 min,** within the allowance. Check:
- all four show;
- no software decoder;
- no NO_DECODER;
- CPU and PSS;
- close time on the main thread.

**P7 Close/resume ownership.**
- 3 pictures, then Back: 3 `Release` lines at separate timestamps, then exactly one `Init`; no limit notice.
- Close, then pick a different channel within 1 s: only that channel's Init.
- Home and back within 1 s.
- 10 open/close cycles: the SurfaceView count and meminfo settle.
- Start a film with Multiview open: the Releases come before the film's Init.

**P8 Stale callbacks.**
- A zap while a retry is pending, three ways: same playlist, different headers, and a buffer change. No stale "try N" line, and no Reconnecting.
- Multiview: change, remove, suspend and close while a picture is retrying.

**P9 Healthy picture-watch.**
- Alexa: 5 long questions, plus a zap followed by Alexa.
- 20 zaps.
- Home PiP hidden for 3 min.
- Pause 5 min (TS and HLS).
- Radio for 10 min.
- 30 min single view plus 30 min Multiview.

Every run must show 0 watchdog verdict lines.

**P10 Hidden-picture release and one-connection playlist.**
- Out of sight for 70 s: one log line; MtkOmxVdecDecod threads go to 0; the sound continues; CPU drops.
- Return by each of the four signals: "picture back" in about 1-1.5 s, sound gap about 1 s, no 16:9 jump, captions and audio track kept.
- Count the reconnects caused by focus passing over the Live TV tab.
- `/proc/net/tcp*` sampled each second: never more than 1 provider connection.
- Bench `refuse-next 403`: once is silent; twice gives the message.

**P11 Chain A/B** (bench `chainOn`, ABAB in 15-min blocks on a channel that drops often).
- Measure interrupted ms per close.
- With an item queued, check: pause, Go live, a buffer change, captions, non-default audio, a zap, entering Multiview, `delay-next 4000` (reconnects by 12 s), `refuse-next` ("stream ended; try 1") and `format-next` (the picture refits once, the chosen sound and captions are kept, the decoder record shows what Media3 actually did).
- Apply the E4 gate.

**P12 Controlled failures** (bench only; healthy playback verifies none of these).

| Bench fault | Expected result |
|---|---|
| `late-events` | No recovery line and no status change |
| `queued-retry` | No stale reconnect |
| `release-delay` with the P7 scenarios | Exactly one Release per Init; no picture comes back |
| `suspect-force` | Pictures stay on black until released; no 2 s skip |
| `set-output-block` while zapping or pressing Home | "thread didn't answer (surface)", a new player, no decoder text |
| `block 3` on close | A timed-out release; the next channel waits with the spinner and opens by itself in about 3.5 s; no decoder text |
| `block 10` | Decoder text at about 5.5 s; the screen may sleep; the channel reopens at the next 30 s poll after the thread ends |
| `block` forever, then 5× OK and 5× Channel Up/Down plus leave/return over 2 min | Exactly one extra `Init` for the episode; no ANR; at most about 0.5 s main-thread stall per release |
| Multiview with one picture blocked | Only that picture shows the text; Add and Multiview refuse; Change builds one player |
| `block-next-open 120` after a force-stop and auto-resume | The decoder text within about 20 s with exactly one blocked player (D13); `unblock` clears it |
| `freeze-video` | FROZEN in about 20-24 s and one reopen; a second freeze in the same episode goes to the slow lane ("isn't sending a picture… every 30 seconds"), no second new player; the allowance returns after 10 s steady |
| `no-picture` | NO_PICTURE in about 15-19 s, one reopen, then "isn't sending a picture… every 30 seconds"; no decoder text |
| `silent-server` | "Waiting for the channel's server" at about 15-19 s, no watchdog reconnect, then Media3's recovery line |
| `focus-loss 8` | No judgement; a fresh baseline after |

**P13 Record.** Update RESUME.md with:
- the final commit;
- the stages completed;
- test totals (focused and full);
- the bench and clean artifact numbers;
- every P1-P12 metric against the baseline, at least: settled PSS and graphics memory, remote response, startup (cold start, zap, Multiview open) and reconnect delays, total interrupted seconds, and false watchdog actions (CORRECTIONS 8);
- the corners, trim and chain keep-or-revert decisions;
- open checks, with anything unmeasured marked UNVERIFIED.

---

## 9. Open risks

1. **Sound-path blocks look like decoder blocks.** A playback thread blocked by Fire OS's stuck sound output (FreezeWatch.kt:5-18) gives the same evidence as a blocked decoder. After 5 s it shows the decoder text. Mitigations: the one viewer try, and the reopen after the thread ends. Softening the text is the user's call.
2. **Strict STUCK.** While STUCK, a healthy Multiview picture whose stream drops is not reconnected (C5, every reopen is gated). A STUCK episode whose threads never end, and whose one viewer try lands on a channel with no picture, stays until a Fire TV restart.
3. **Connections can outlive release.** The logical lease plus the physical gate assume `release()` closes the socket. A loader blocked in a read can linger until the 10 s read timeout (PlayerFactory.kt:307-308), as it does today.
4. **The spinner disappears briefly.** Full screen shows no spinner during the Retiring wait: 150-450 ms when healthy, up to 500 ms per suspect picture.
5. **Suspect clear quality.** Healthy clears are still synchronous. A stuck decoder that is not flagged suspect could still hit the 2000 ms detach. The quality of D25 matters.
6. **FROZEN quick reopen.** It still releases a decoder that produces nothing (the 21:04 risk). It is bounded to once per episode and timed, and the gate follows it. A second freeze takes the slow lane (D15): the sound stops too until the 30 s retry plays again.
7. **Return reconnects on TS.** A hidden-picture return on plain TS always reconnects: about 1 s of picture and sound. Focus merely passing over the Live TV tab triggers it too. Measure in P10 and narrow it only if it annoys.
8. **Chain unknowns.**
   - Decoder reuse at the take-over is unknown (MTK may re-initialise). The record decides.
   - A provider that still counts the closed connection may refuse the next one; that falls to today's ENDED path.
   - The last decoder-held frames may be cut.
9. **Status.waiting has a new meaning.** It now also carries the waiting note while not reconnecting. HomeActivity is its only reader at 931d226.
10. **Test coverage limits.** Plain JUnit has no Robolectric, so the Handler glue, the Watch wiring, surface lifetime and Media3 ordering are covered only by review and the P7, P8 and P12 bench runs.
11. **The view pool can grow.** On close followed by an immediate reopen, held pictures plus new ones can exceed four: up to 8 briefly. They are GONE views and stay in `pictures`.
12. **GlassBackdrop item may be a no-op.** E3.11 part 2 may turn out unnecessary if the rule at :623 already covers it; record "not needed" in that case.
13. **Add-cell corners need a visual check.** The outline clip on the glass PANEL (L1 step 7) must be confirmed by screenshot; `Glass.Kind.ROW` is the fallback.
14. **The ThreadBeat half of the suspect rule is inert until E2.** `ThreadBeat.silentMs` (ThreadBeat.kt:21-28) only measures a note that was already sent. Until E2's 4 s tick keeps notes flowing, a retire's first call just sends a note and returns 0. After E2 it detects a silence of at least 1 s only when the last tick's note is still unanswered. `health.suspect` carries the rule meanwhile.
15. **A skipped surface clear leaves the old codec on the Surface.** When a suspect player is let go without `clearVideoSurfaceView` and its release times out, its codec may still hold the single view's Surface. The gate keeps new players off until the thread ends, but the one viewer try while STUCK can then fail with a decoder-init error (CANT_DECODE text) instead of playing. Multiview avoids this because held pictures keep their own views until `give`.
