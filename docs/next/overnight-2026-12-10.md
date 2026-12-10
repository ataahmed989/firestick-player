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
  - `ThisTvFollowTest` (8): a fake main loop covers bursts, sound routes, losses, a dark TV, resume, Custom, and a
    change during a look.
  - Four mutations were each caught by 2–6 tests: believing a disconnected reading, taking a loss at once, always
    ranking again, and no coalescing.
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
  averages 0–14 nits in the dark scenes ("Shadows" in `hdr/dv-hybrid-hdr10plus.md`).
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
- Giving the film's real values once, before the first frame (RPU level 6, or the peaks seen in an earlier play),
  could make HDR10 brighter and correct, with no change during the play.
- It needs an A/B with the owner watching. Proposed in `hdr/dv-hybrid-hdr10plus.md`; not done tonight.

## 3. On the TV

(Filled in below after the TV session.)
