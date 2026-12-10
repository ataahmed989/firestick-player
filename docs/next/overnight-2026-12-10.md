# Overnight, 10 December 2026: This TV follows the TV by itself; HDR brightness

Branch `claude/blissful-mayer-2nf8z9` (not released).

## 1. This TV refreshes by itself

**Before:** the reading was taken once at the first launch and then only with Check again. `Hdr10PlusGate` had its
own display listener, used during a play.

**Now:**
- **One watcher for the whole app (`TvWatch`).**
  - One display listener: the gate follows it during a play, and This TV follows it always.
  - The app coming to the front.
  - Media3's own HDMI audio receiver, registered off the main thread. It reports only when the audio capabilities
    really change.
- **`ThisTvReader` follows it:**
  - A burst of events becomes one look, 2 s after the last one.
  - The look runs on the sources' background thread.
  - The result is judged by `TvRecheck`.
  - A display event re-reads the picture only. Sound keeps the last reading unless the audio route changed.
  - Coming to the front looks at most once a minute.
  - There's one look 8 s after start. The first reading is the same one as before.
- **`TvRecheck` (pure rules):**
  - Compares the capability values only (HDR types, largest picture, passthrough, profile 7), never the time.
  - **A gain is taken at once.**
  - **A loss is taken only when it reads the same again at least 4 s later.** It gives up after 3 different
    readings.
  - **No display, a disconnected TV or a 0×0 mode is unknown.** The saved reading is kept and nothing is written.
- **Nothing is written or ranked for:**
  - a frame-rate or resolution switch (the same values);
  - the TV asleep;
  - a momentary drop.
- **The lists rank again only when the effective plan changes:**
  - With a Custom plan (which includes HDR10+ Off), the viewer's choices are kept. Only the TV's own facts update
    under them (the profile-7 and HDR10+ reach).
  - Imax-first is untouched.
- **No startup work added on the main thread, no new polling loop.**
- **Tests:**
  - `TvRecheckTest` (12): includes 200 seeded flickering sequences. A loss is never taken from one reading.
  - `ThisTvFollowTest` (9): a fake main loop covers bursts, sound routes, losses, a dark TV, resume, Custom, a change
    during a look, and nothing read in the first 8 s after start (Media3's first sound report included).
  - `TvWatchFrontsTest` (4): only a return after every screen has gone counts as coming back, also when the watcher
    is made while Home is already showing.
  - Four mutations were each caught by 2–6 tests: believing a disconnected reading, taking a loss at once, always
    ranking again, and no coalescing.
  - Full unit suite: 2,960 tests, 0 failures.
- **Settings › This TV:** "FirePlayer notices a change by itself; if the reading above stays the same, Check again."

## 2. HDR brightness from HDR10+ metadata: not feasible under these constraints (no prototype built)

**What the metadata is.** These are the ST 2094-40 values in the in-band HEVC SEI, as `Hdr10PlusValues` reads them.

- **Statistics of the scene:**
  - `maxscl[3]`, `average_maxrgb` and the 9–10 `distribution_maxrgb` percentiles (17 bits each, 0.1 nit).
  - `fraction_bright_pixels`.
- **A guided tone curve for one named display:**
  - `targeted_system_display_maximum_luminance` (27 bits, nits).
  - `knee_point_x/y` (12 bits each) and up to 15 Bezier anchors (10 bits each), present when `tone_mapping_flag` is
    set.

None of these is a brightness setting. The statistics describe the picture. The curve says how to fit it into the
named display, if it doesn't already fit.

**The only candidate with a mechanism.** It applies to frames with a curve only:
- Scale the curve's output: `knee_point_y' = min(4095, round(knee_point_y × g))` and
  `anchor' = min(1023, round(anchor × g))`, kept non-decreasing.
- Use g < 1 for Dimmer and g > 1 for Brighter.
- Leave the target and every statistic as they are.

The edit would be in place, field for field at the same bit positions, so the payload's length stays the same. A
value whose new bytes would form `00 00 0x` (x ≤ 3) would need an extra escape byte, which can't be added in place, so
that value would have to be nudged.

**Why it should not be expected to work, from this TV's own numbers:**
- **The dim scenes already fit.** The Odyssey's HDR10+ names a 400-nit target. Its scene peaks are 15–181 nits and its
  averages 0–14 nits in the dark scenes ("Shadows" in `hdr/dv-hybrid-hdr10plus.md`; tonight 65–165 and 0–5). The
  Samsung reports a 500-nit peak to the Stick (`HdrCapabilities`: max 500, average 500, min 0; HDR10, HLG, HDR10+).
  - Tone mapping exists to fit a scene into what the display can show. A scene that already fits is shown as graded,
    because PQ is absolute.
  - So a TV that follows the standard shouldn't change these scenes for any curve edit.
  - A TV that does change them is doing something model-specific, which would have to be measured by eye for each
    picture mode.
- **Many HDR10+ copies carry no curve.** The Avatar remux has target 0 and no curve on any frame. There, the only
  lever is to misstate the scene's statistics:
  - a peak stated below the real one invites clipped highlights;
  - one stated above it invites a flatter, darker picture.
- **Where the TV does use the curve, a fixed gain can't preserve scene dynamics:**
  - Only the tone-mapped (bright) scenes change. Each changes by an amount set by its own curve, so scene-to-scene
    brightness changes.
  - Anchors clamp at 1023, so highlights compress or clip.
  - The knee's linear part scales the shadows, crushing them for g < 1 and lifting them for g > 1.
  - These are exactly the failures named as unacceptable.
- **The TV's response can't be seen from the Stick.** HDR10+ reaches the Samsung as an HDMI InfoFrame built by the
  Stick's driver from the SEI. Reading it needs root. The decoder's signals (`hdrType = 5`, SurfaceFlinger `types=7`)
  only show that HDR10+ is flowing, not what the picture looks like.
- **HDR10 can't be adjusted during a play:**
  - The static values (mastering range, MaxCLL, MaxFALL) are given to the decoder when it's configured. Changing them
    means rebuilding it, which is not allowed.
  - Changing them in-band during a play would change the HDMI HDR InfoFrame. That kind of mid-play signal change made
    the TV flash in November, which is the reason the gap latch exists.
  - So a fallback stays unchanged HDR10.

**What was not done:**
- No transformation, no UI row, nothing added per frame.
- HDR10+ and HDR10 bytes reach the decoder as before.
- Native Dolby Vision, profile 7, DV 8.1, unsupported bases and the gap latch are untouched.

**What does change HDR brightness reliably:**
- The TV's own HDR picture settings for that input, which act after its tone mapping and can be judged by eye. On
  Samsung models that have them: Brightness, Contrast Enhancer, ST.2084, and Shadow Detail (already 3 of 4).
- The existing Screen dimmer, for dimmer.

**A sound lead, not a control.** Copies without static metadata give the decoder generic 1000-nit values, so in HDR10
a Samsung may tone-map for highlights that never come.
- Giving the film's real values once, before the first frame (from the file itself: its container or RPU level 6),
  could make HDR10 brighter and correct, with no change during the play.
- It needs an A/B with the owner watching. Deferred (its benefit unproven, its coverage limited); the findings are in
  `hdr/hdr10-static-metadata.md`.

## 3. On the TV (10 Dec, 07:55–09:10 UTC, nobody watching: visual behaviour unverified)

**Setup:**
- Baseline: the installed release, 1.0.456. Test build: 1.0.457 (`bbee470`, CI run 444), installed over it with data
  kept.
- The Samsung had gone to standby at 2:51 am. Waking the Stick didn't turn it on, and with no HDMI sound the first
  baseline play froze at 0:00 and showed its message, as designed. Fire TV's Home key turned the Samsung on (one-touch
  play) at 3:14 am.

**Startup (cold, to Home):**
- **Time to Home** (`am start -W`): baseline 983, 789, 785 and 920 ms; test 821, 878, 786, 809 and 810 ms. The test
  build's first start after install was 1,056 ms.
- **CPU in the first 20 s:** about 3.0 s both (2.9–4.0 s); the main thread 0.96–1.03 s both.
- **RSS:** 144–155 MB both.
- Home doesn't start the sources engine in either build, so none of the new work runs at startup. It begins at a
  title's first use.

**Playback** (about 90 s each; FirePlayerDiag lines, the HDR signals and SurfaceFlinger's HWC layer; CPU over 30 s
during the buffer's fill):

| Copy | Build | First picture | Shown | Dropped | Twice / same / never | To the TV | HWC | CPU | RSS |
|---|---|---|---|---|---|---|---|---|---|
| HDR10+ remux 93.9 GB, from 0:00 | 456 | +2.07 s | 2082 | 0 | 2 / 7 / 0 | HDR10+ every frame (`hdr-type=5`) | DEVICE | 76% | 247 MB |
| | 457 | +1.37 s | 1840 | 0 | 0 / 0 / 0 | HDR10+ every frame (`5`) | DEVICE | 77% | 290 MB |
| HDR10 remux 89.7 GB | 456 | +3.43 s | 1805 | 0 | 0 / 5 / 0 | HDR10 (`1`) | DEVICE | 69% | 277 MB |
| | 457 | +8.52 s* | 1684 | 0 | 0 / 0 / 0 | HDR10 (`1`) | DEVICE | 63% | 270 MB |
| Saved gaps, 64.5 GB hybrid | 456 | +6.12 s | 1770 | 9 (early) | 3 / 2 / 0 | masked from frame 1, HDR10 (`2`) | DEVICE | 72% | 225 MB |
| | 457 | +3.21 s | 1831 | 0 | 0 / 0 / 0 | masked from frame 1, HDR10 (`2`) | DEVICE | 69% | 283 MB |
| DV 8.1 hybrid, The Odyssey | 456 | +3.23 s | 1830 | 0 | 0 / 0 / 0 | HDR10+ every frame (`5`) | DEVICE | 78% | 286 MB |
| | 457 | +5.85 s* | 1590 | 0 | 0 / 0 / 0 | HDR10+ every frame (`5`) | DEVICE | 70% | 271 MB |

- \* These starts waited on the stream's link (5.0 and 3.8 s), not on the player. The 8.52 s one was also the sources
  engine's first use in a fresh process.
- **PSS (FirePlayerDiag):** baseline 203–268 MB, test 207–275 MB, overlapping. The Java heap is 96–165 MB in both.
- **Buffers:** the budget is unchanged.
- **Brightness:** no row exists, so there's nothing to leave at Default; the HDR bytes are untouched.

**This TV following the TV** (test build; 18 checks over 25 minutes, 0 written, 0 re-ranks, 0 crashes or ANRs):
- **Start:** one check about 8 s after the engine started. It took in the film's frame-rate switch and the sound
  route too: "This TV checked (start, display, sound): the same". No frame was dropped around it.
- **Film starts and stops (frame-rate switches):** "the same" each time. Nothing was written and nothing ranked again.
- **Resume:** back after 65 s gave one check, "(back to the front): the same". Back after 10 s gave none.
- **Fire TV asleep:** "not connected, or its display couldn't be read; its last reading is kept". Awake again: "the
  same". No CEC Standby was sent.
- **Not tried on the TV:** a real change (HDR turned off at the TV's input, another TV or a receiver). It needs someone
  at the TV; the unit tests cover it.

**Title navigation** (frame stats and RSS per step):
- **Rows down:** 79 frames, 0 janky, p50 5 ms in both builds, every run.
- **Along Continue Watching and the service tiles:**
  - Baseline: one run, 578 frames, 0 janky, p50 5 ms.
  - Test build, four identical runs: p50 22, 17, 5 and 17 ms.
  - The sources engine wasn't running in any of them, so none of the new code was. The spread is the TV's (RenderThread
    draw phase about 15 ms, UI thread 0.4 ms). The baseline can't be run again without clearing the app's data
    (Android refuses a downgrade).
- **A title's details, first open** (the engine starts here):
  - Baseline: 50 frames, 2 janky, p99 85 ms, RSS 164 MB.
  - Test build: 21–23 frames, 3 janky, p99 89 ms, RSS 185–191 MB.
  - The baseline's link check took 1.2 s over the network. The test build's was cached (39 ms), so its page had
    decoded its pictures by the 4 s reading.
  - The new code holds a display listener, one audio receiver and a few fields: no pictures or buffers.

**Changed on the TV by this test (allowed):**
- Resume points and Continue Watching for Avatar: Fire and Ash and The Odyssey.
- A search for Avatar in FirePlayer's search history.

**Left:**
- 1.0.457 installed, on Glass Home.
- Background apps closed, caches trimmed, the UI dump deleted.
- The log stream, socat and tailscaled stopped.
