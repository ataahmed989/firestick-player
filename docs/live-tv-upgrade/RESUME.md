# Live TV + Multiview upgrade: status (2026-12-01)

**State:** built, tested on the Max and ready to release from PR #116 (branch `claude/blissful-mayer-2nf8z9`). The
final commit is the revert of the queued-next-connection experiment (see "Decisions after the Max tests"). The plan
documents are CORRECTIONS.md (the user's corrections, which win), BUILD-SPEC.md (the staged build spec with its
"Amended after the adversarial review" list), SPEC.md and plan-and-reviews.json.

## Stages completed
- **Layout:**
  - 3 pictures: two on top, the third centred, with a half-size Add button beside it, its corners 8 dp.
  - 4 pictures: the 2x2 grid.
  - Gap 6 dp and corners 8 dp; large-on-top unchanged except the gap.
  - Up returns to the picture you came down from.
  - New pictures stay hidden until the others finish moving.
  - Corners are drawn as one exact shape; graphics memory is trimmed after moves and on close.
- **E1, ownership and decoder health:**
  - PlayerJobs ties delayed work and listeners to their player.
  - Retiring releases Multiview players exactly once, holding their surfaces and connections until then.
  - DecoderHealth works from Media3's timeout witness and the retiring thread's state, with episodes and one viewer try per stuck episode; every open is gated.
- **E2, picture watchdog:**
  - Polls every 4 s on one monotonic clock and counts rendered frames.
  - Handles Alexa and other suppression, and hidden or video-off states; radio is exempt.
  - Gives one quick reopen per channel episode, then the slow lane.
  - A blocked thread is let go of rather than retried (fix 3edd3dd).
- **E3, the rest:**
  - Status events that change nothing are skipped, and track lists are cached.
  - The hidden live picture lets go of its video decoder after 60 s while the sound plays on.
  - A stream the provider ended reopens after 150 ms; DECODING_FAILED gets one quick try.
  - Plain text when a server sends something that isn't a video stream.
  - Playlist names are kept out of the log; Multiview retries are staggered; a rebuffer refill log line.
  - 'All playlists' lists serve each playlist's channels; long lists find rows by index.
  - SmartPlayOrchestrator is removed.
  - The player is let go before the screen's surface goes when the thread may be blocked.
- **E4, queued next connection on a closed stream:** built, measured on the Max, then **reverted**.
- **Reviews:** a four-angle review gave 16 findings, all fixed (693e347). A fix-round review found only minors.
- **Tests:** after the revert the full unit suite and assembleRelease are re-run before merging. Before the revert: 2277 tests, 0 failures. CI on PR #116 also runs the suite.

## Max results
Measured on the Fire TV Stick 4K Max, Fire OS 0033085688196, 4K 59.94 Hz, Wi-Fi 5 GHz. The test channels are given by
guide number only. "382" is release 1.0.382 measured on the same day under the same conditions. 383/384 are the PR's CI
builds.

| Measure | 382 (today) | Upgrade (383/384) |
|---|---|---|
| Cold start x3 | 876 / 579 / 597 ms | 934 / 769 / 796 ms (later singles 983-1433) — slower than 382 today, within the 1.0.374 baseline (1193/767/772); cause UNVERIFIED |
| Home idle | 119 MB PSS, 39 MB graphics, 0 % CPU | 115 MB, 40 MB, 0 % |
| Channel change, key to picture (6x) | median 4.27 s (2.35-4.68) | median 3.50 s (2.43-4.74); FirePlayer's own share 7-12 ms, the rest is the provider |
| Multiview open, 2 pictures | 4.17 / 4.91 s | 3.51 / 4.43 s; reopen 3.29 / 3.41 s |
| Multiview close to full screen | releases at +319/+629 ms, closed +712 ms, remote_perf 959 ms | releases at +258/+394 ms, closed +152 ms, remote_perf 267 ms |
| Graphics over 2x10 identical layout cycles | 44 → 178 MB, never settles (HWUI scratch textures) | 36.6 MB flat during moves, 15.0 MB settled |
| 2-picture Multiview at ~3 min | 160 MB PSS, 43 MB graphics, 48-52 % CPU | 153 MB, 37 MB, 43-53 % |
| 32 min of 2-picture playback | n/a | 0 watchdog verdicts, 0 rebuffers, 0 false watchdog actions; 65.5 s interrupted (18 provider ends on one picture, about 3.6 s each); PSS 142-151 MB, graphics 15 MB flat |
| Hidden live picture (Home, out of sight) | decoder held, app CPU about 27 % | decoder let go at 60.2 s, CPU 13-17 %, sound kept; return: picture back in 4.16 s with a sound gap of about 4.2 s (inferred; the TV was muted) |

**Corners and trim A/B** (2 pictures, 2x10 cycles; GL memory pre / cycle 10 / settled / cycle 20 / settled):

| Combination | pre | cycle 10 | settled | cycle 20 | settled | Notes |
|---|---|---|---|---|---|---|
| path, no trim | 40 | 163 | 163 | 163 | 163 | never settles |
| exact, no trim | 55 | 55 | 55 | 55 | 55 | flat |
| path + trim | 19 | 119 | 15 | 129 | 17 | settles, peaks during moves |
| exact + trim (shipped) | 37 | 37 | 15 | 37 | 15 | lowest |

Corners are identical within 1 px; jank fell from about 10 % to 2-4 %.

**Fault paths** (test-only bench build, never pushed or merged):
- Pass:
  - late events and queued retries never act on a replacement (single view and Multiview);
  - release-delay with close, channel change or HOME and back: each player released once, new players only after the releases, superseded opens dropped;
  - a blocked Multiview picture shows the decoder text alone while the other plays;
  - a blocked single-view player is let go of in 21 s, then the decoder text 5 s later, and 10 presses build exactly 1 player;
  - freeze-video gives FROZEN, one quick reopen, then the slow lane;
  - focus loss (Alexa-like) causes no false FROZEN;
  - silent server shows the waiting text without the watchdog and Media3 retrying at once;
  - a refused next connection surfaces as "stream ended; try 1".
- Improved but short of target: HOME with a blocked thread waits 0.65-0.94 s on the main thread, against the 0.7 s goal (it was 2.0 s).

## Decisions after the Max tests
- **Queued next connection (chain-on-close): reverted.**
  - In 10-minute A/Bs on a channel the provider keeps ending, it logged 16.3 s interrupted against 55.4 s off.
  - But 3 of 30 take-overs left a frozen picture until NO_PICTURE about 20 s later, and one stalled 12 s. Counting those, it was about 50.7 s against 55.4 s.
  - It also briefly held 2 connections.
  - CORRECTIONS 7 keeps it only for a clear gain.
- **Exact corners and graphics trim: kept, both on** (see the A/B table).
- **Accepted timing changes** (recorded in BUILD-SPEC's amended list):
  - NO_PICTURE counts 15 s from the first input seen, so about 20-24 s after an open on this provider.
  - The quick-reopen allowance returns after 120 s of steady play (QUICK_BACK_MS).

## Known limits and outstanding checks
- **Known limits:**
  - While a stuck episode lasts, the blocked player's connection can stay open beside the one viewer try. On the Max that meant 2 connections for 52 s on a 1-connection playlist; the provider didn't cut either.
  - A channel change within about 6 s of a block still lands on the blocked player until the thread is reported silent. The watchdog then lets it go.
  - A playback thread that is still healthy when HOME is pressed but blocks during the surface detach still waits Media3's 2 s (open risk 5).
  - Returning to a hidden picture on plain TS reconnects (about 4 s with this provider). A longer delay than 60 s is the user's call.
  - The provider's connection allowance is shared with the user's other TV, which FirePlayer can't see. With the Plus using one connection, three Multiview pictures made the provider cut streams in turn.
- **UNVERIFIED:**
  - the 4-picture 2x2 layout and the 3-to-4 motion on screen (the provider refused a 4th connection);
  - instant sound-follow (the TV was muted);
  - 30 minutes of three-picture playback within the allowance;
  - remote key-to-screen latency in Multiview (atrace stopped D-pad moves);
  - a close and Multiview reopen in under 1 s.
- **Seen, unrelated:** "Unable to start service app.fireplayer/.titles.TitleService: not found" at app start (sender not identified).

## Future (separate update)
Stalker portal playlists (portal + MAC sign-in, per-channel play links). Reconnects must be able to ask for a fresh link.
