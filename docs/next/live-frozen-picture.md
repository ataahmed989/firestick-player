# Live TV: frozen picture while the sound plays on (proposal, not implemented)

Status: proposal only. No code has changed. This branch (`claude/live-freeze-proposal`) starts from main d85c797, the
1.0.464 code. It is separate from the HDR10+ (`claude/hdr10plus-seek-fix`) and R8 (`claude/r8-experiment`) branches.

## What happened on 10 Dec, 7:58 to 8:02 PM (1.0.464 release installed)

One channel's stream hung the TV's hardware H.264 decoder (`OMX.MTK.VIDEO.DECODER.AVC`). The table uses TV time.
Times come from the saved log (19:58:00 to 20:00:04) and, after that, from FirePlayer's own lines read at the time.

| Time | FirePlayer | Decoder driver (VPUD) / codec |
|---|---|---|
| 19:58:02.1 | Channel shown in 2,154 ms | |
| 19:58:04.8 | `ERROR_CODE_DECODING_FAILED; try 1 in 300 ms`, then playing again after 2,046 ms | `DECODE ERROR FATAL`, ACodec `ERROR(0x80001005)` |
| 19:58:09.4 | `ERROR_CODE_DECODING_FAILED; try 2 in 2000 ms`, then playing again after 3,724 ms | `DECODE ERROR FATAL`, ACodec `ERROR(0x80001005)` |
| 19:58:15.6 | | `un-support type of NAL (30)` |
| 19:58:17.7 | nothing (no error reached the app) | `pVdec_H264_InstanceHead is null`, `Cannot get param … GET_PICTURE_INFO` (30 lines), then silence: no codec or driver line until 19:58:44 |
| 19:58:44.0 | `the picture stopped (no new frames for 20 s); opening it again on a new player` | |
| 19:58:45.9 | Channel shown in 1,812 ms | |
| 20:00:08.1 | `the picture stopped again; trying again every 30 s` (quick reopen already used) | |
| 20:00:39.7 | `playing again after 31,574 ms (5 tries)` | |
| 20:01:28.1 | `the picture stopped again; trying again every 30 s` | |
| 20:01:59.6 | `playing again after 31,497 ms (5 tries)` | |

The picture was frozen for about 28 s, 52 s and 52 s. Each new player showed the picture again in under 2 s.

Before and after, the driver rejected a NAL unit every 2 to 4 s, with a different type number each time (0 to 30).
That looks like damaged video data from the provider, not one odd kind of data. The memory was fine then.

Why it took so long:
- The watchdog wants 20 s without a frame and looks every 4 s. So it speaks 20 to 28 s after the last frame, or
  later within 30 s of a jump in position (`HOLD_MS`). Here it spoke 26 s after the decoder failed.
- After the channel's one quick reopen, a stopped picture goes to the slow lane. The slow lane stops the player, which
  stops the sound too. It then shows "This channel isn't sending a picture right now" and waits 30 s. That lane was
  made for servers that stop sending. Here the server was still sending; the decoder was stuck.

## Three different failures

| | Provider starvation | Decode failure | Stuck decoder or renderer |
|---|---|---|---|
| What happens | Nothing (or too little) arrives | The decoder reports an error | The decoder stops giving frames and reports nothing |
| What the player shows | `STATE_BUFFERING`; the clock stops; sound stops too | `PlaybackException` `ERROR_CODE_DECODING_FAILED` | `READY` and playing; the clock moves; sound plays; the video counters stand still |
| Data ahead | Runs down to 0 | Any | Stays above 0 (video keeps arriving but isn't used) |
| Handled today by | The stall check: nothing arriving for 12 s → reconnect. Media3's own load retries (`LOAD_RETRY_MS`). Waits before the first frame (`WAITING_SERVER` / `WAITING_PICTURE`) | `LiveReconnect`: one try after 300 ms, then 1, 2, 4, 8 s, then every 30 s (19:58:04 and 19:58:09 above, back in 2.0 s and 3.7 s) | `LivePictureWatch` `FROZEN`: 20 s without a frame (30 s after a jump), one quick reopen, then the 30 s slow lane |
| Changes in this proposal | None | None | Caught sooner, and reopened without the slow lane while a small budget lasts |

A blocked player thread is a fourth case. There, the clock and sound stop as well, and the existing `BLOCKED` /
`letGoBlocked` path handles it. The new rule never fires then, because it needs the clock to move.

## Proposed rule: stuck decoder

It is checked on the existing look every 4 s, on the main thread. It reads the player's position, its buffered
duration and the video decoder counters that the look already reads. There is no per-frame work and nothing new on the
playback thread.

The rule fires when all of these hold on every look across 8 s (three looks in a row):
1. The picture was moving on this stream: at least `MEANINGFUL_FRAMES` (25) frames since it opened or last changed
   mode.
2. The mode is `VISIBLE` on every look, with no mode change and no gap between looks (the existing rebase rules).
3. The player is `READY` and playing, and its position moved by at least 75% of the wall time since the last look.
   That is the sound's clock, or Media3's own clock when there is no sound.
4. At least 1 s is loaded ahead (`totalBufferedDuration`). For a TS stream over HTTP, like this channel, Media3's
   buffered position is the lower of the audio and video tracks' (checked in Media3 1.8.0's `ProgressiveMediaPeriod`).
   So video data is still arriving.
5. The video decoder gave no output: rendered, skipped and dropped counts all unchanged. A slow decoder that drops
   late frames is not stuck.
6. No error, no reconnect of ours pending, no refusal shown, no Media3 load retry (`recovering`), and the player's
   thread is answering.
7. At least 4 s have passed since a position jump or a video format change. The 30 s `HOLD_MS` stays for the existing
   `FROZEN` verdict; condition 3 already shows that playback is moving.

When it fires, the channel is reopened on a new player: the existing `reopenFresh`, through the decoder gate, with its
sound and caption picks kept. The log line carries counts only: input queued, rendered, skipped and dropped changes;
how far the clock moved; how much was loaded ahead; and the time since the last jump.

It has its own budget per channel: at most 3 reopens in 10 minutes, and the picture must have moved again (25 frames)
between them. When the budget is spent, the existing `FROZEN` path takes over unchanged: one quick reopen, then the slow
lane.

Expected effect on 10 Dec: the verdict comes when the counters at a look equal those of the look 8 s before, so 8 to
12 s after the last frame. The new picture follows about 2 s later. That is about 10 to 14 s frozen each time, against 28, 52 and 52 s. Each reopen still
breaks the sound for about 2 s, as the current quick reopen does.

## Avoiding false restarts

- **Buffering and rebuffering.** The player isn't `READY`, its clock stops and the data ahead runs down, so conditions
  3 and 4 fail. Starvation stays with the stall check and Media3's retries (condition 6).
- **Tuning (channel changes).** Condition 1 needs 25 frames on this stream first. A channel that is still starting is
  left to the existing first-picture rules (15 s). Another channel starts a new episode, with a new budget.
- **Picker transitions.** If the picker or guide covers the picture, the picture still renders and counts. If the
  picture goes out of sight long enough for its video to be turned off, the mode is `VIDEO_OFF`. If the surface goes
  away, the mode is `HIDDEN`. Neither is judged. Coming back is a mode change, so the 8 s window and condition 1 start
  again. Stage 1 below measures any pause from a surface swap. In the 7:58 freeze the viewer opened the channel guide
  during the freeze (19:58:26) and went back to full screen 3 s later; the picture stayed `VISIBLE`.
- **Multiview.** Each picture has its own watch (`MultiviewPlayer`) and would get its own budget. Muted pictures play
  at volume 0, so their clocks still move. Hidden pictures aren't judged. A picture given another channel starts
  afresh. A reopen goes through the decoder gate (`DecoderHealth`). If letting go of the stuck player times out while
  its thread lives on, new players wait; if that thread stays alive, no player is built by itself (one viewer try per
  episode). So a decoder that won't let go can't turn the rule into a loop of new players. The first Multiview session on 10 Dec, during a memory crisis, dropped 9 to 10% of frames. Dropped frames
  count as output (condition 5), so that session would not have fired.
- **Jumps, Go live, reconnects and format changes.** These need a 4 s hold (condition 7). A new decoder brings new
  counters, which start from 0, as they do now.
- **Paused, Alexa answering, video off and radio.** These are not judged, as now.
- **The case the counters can't tell apart.** A stream whose video timestamps jump ahead of the sound would hold an
  early frame while the sound plays. That looks the same as a stuck decoder. Its picture is also frozen and a reopen
  re-syncs it, so a reopen does no harm there. Still, it is a restart today's code wouldn't make. The budget limits
  it, and stage 1 below measures how often it would happen.

## Does it fix the cause?

No. It only shortens the freeze. The cause is the hardware decoder losing its instance on this channel's damaged video,
without reporting an error, plus the damaged stream itself. FirePlayer can't fix either. These would avoid the cause,
but they aren't proposed:
- **A software H.264 decoder for such channels.** It risks smoothness at 1080p50/60 on this device, which breaks the
  rule not to weaken picture quality.
- **Switching to another playlist's copy of the channel.** This changes what is played without being asked.

A lighter variant renews only the video decoder inside the renderer, as the HDR10+ branch does after a jump. That
would keep the sound playing. But releasing a decoder that has lost its driver instance may block the playback thread.
`reopenFresh` lets the old player go on a timer, off the main thread, and it brought the picture back three times out
of three. The variant could be tried later if stage 1 shows the release returns quickly.

## Validation plan (only after approval)

1. **Stage 1: log only, in a test build.** Work out the new verdict and log "would reopen (stuck decoder)" with the
   counts, but don't act. Watch normal Live TV with: channel changes, the picker and guide, Multiview with 2 to 4
   pictures, a starving or rebuffering channel, and the channel that froze. Pass: no "would reopen" outside a real
   freeze, and real freezes caught within 12 s. This also shows something unknown today: whether a stuck MTK decoder
   still takes input. Today's `FROZEN` line carries no counts.
2. **Stage 2: act**, with the budget. Unit tests come first in `LivePictureWatchTest`: buffering, tuning, each picker
   mode, a muted Multiview clock, the jump hold, dropped frames, the budget, and the fall back to `FROZEN`. Then the
   full suite and one TV test build.
3. **On the TV:** the same viewing as stage 1, plus the next real freeze.
