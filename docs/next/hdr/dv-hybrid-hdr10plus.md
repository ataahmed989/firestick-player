# Dolby Vision 8.1 + HDR10+ hybrids: HDR10+ with Dolby Vision hidden (experiment)

**Status, 9 Dec (night): built as Settings › This TV › HDR10+: Auto, on by default, on `claude/blissful-mayer-2nf8z9`
(not released; test build 1.0.439 from 8c8c7b2 checked on the TV, below). The owner's rules, and what does each:**
- **A TV with Dolby Vision plays Dolby Vision.** Unchanged: a Dolby Vision decoder gets the track; nothing below runs.
- **A TV with HDR10+ and no Dolby Vision:** a copy's HDR10+ goes to the TV, a Dolby Vision 8.1 hybrid's too
  (`Hdr10PlusWatch.addedToDv`: profile 8 with an HDR10 base layer; 8.2, 8.4 or an unread base layer stay masked as
  HYBRID). The RPU is left as it is: Stage 1 showed hiding it changes nothing on the TV.
- **Fallback at the first frame without HDR10+** (or a broken message): masked from that frame to the film's end, never
  back (`GAPS`, `MALFORMED`, as before). A first HDR10+ after frames without any is never sent. The TV may switch once,
  on that first play only.
- **Saved with the copy, used at the next launch:** the finding is kept with the copy's measured facts
  (`MediaSpec.hdr10PlusHeld`), like the frame rate the TV switches to early (`switchEarly`). The next play reads it once
  per stream (`Hdr10PlusLatch.heldBefore`: the screen's own finding first, then the copy's record by the stream's own
  link) and masks from the first frame: the TV never switches.
- **Labels and ranking follow:** a copy found with gaps reads and ranks as HDR10 (`SourceRank.asPlayedHere`), and the
  open list ranks again once when a play finds it (`MeasuredRerank`), so another copy can become Best. A record kept by
  1.0.437 and earlier as HYBRID for an 8.1 copy no longer holds (`MediaSpec.heldRead`): HDR10+ until a play says
  otherwise.
- **No extra work per frame:** the same few bytes before the picture are read as before; once masked for the film the
  message's numbers are no longer read, only counted. The test switch (`HybridSwitch`) is gone.

## 8c8c7b2 (1.0.439): whose a finding is, held for the screen, kept at once
**What changed (unit-tested, `Hdr10PlusHeldTest` and the HDR/saving tests; full suite 2,781 tests, 0 failed, 21 skipped; the same in the CI build):**
- **Whose it is.** Each stream's facts carry its link, copy key, video track and a start number (`PlayFacts.Stream`,
  told by `Hdr10PlusStreams`). A playlist's next item, read ahead a while before it's shown, never lends its HDR10+ to
  the item on screen, and a late word from an earlier start (an old player letting go) never replaces a newer one's.
  Picture & sound and the play's saves read the stream on screen by its own link (`PlayFacts.of`).
- **Kept at once.** A frame without HDR10+, or a broken message, is written to the copy's record as it's found,
  whatever has been measured (`QualitySeen.keepHeld`, posted off the playback thread, once a finding). The open list
  ranks again with it when it's the copy playing (`MeasuredRerank.held`).
- **Held for the screen.** The player screen keeps what it found by copy and video track (`Hdr10PlusLatch`): a seek, a
  new decoder, the renderer enabled again or the player built again (paused, Home and back) start it masked, even
  before the write lands. Another track of the copy, and other copies, are looked at afresh.
- **Never taken back.** Every later save carries the screen's finding (`Hdr10PlusLatch.withHeld`), and
  `MediaSpec.merged` keeps what either record knows: a finding kept with nothing measured, or a save counted over no
  film yet, no longer replaces a whole record. A Dolby Vision decoder's play keeps the finding as evidence; only
  ranking and labels ignore it there (`SourceRank.asPlayedHere`).
- **No lasting key, no made-up key.** A copy without one (an M3U or another app's link, an add-on copy with no file
  known) is held for the screen only; the log says "held for this play only … later plays can't be told".
- **quality_seen** is written one copy at a time: the whole-store clear at 400 keys and the per-save `.all.size` are
  gone. Since 1.0.441 a daily retention pass trims it (below).

**On the TV: 1.0.439 (8c8c7b2), 23:49–00:13 TV time, right after the 1.0.438 checks below, nobody watching.**
Installed over 1.0.438 with its data kept. The gap clip is made for the test: 45 s of 1080p 23.976 HEVC in PQ, HDR10+ on every frame but frames
360–371 (15.0 s). It was served from the test computer through adb's reverse port, under a lasting-key name
(`…/990001.mkv`) and a keyless one. Never played before, so its first play is a genuine first play. Avatar's saved
result and the app's data were left alone.
| Check | Result (1.0.439 / 8c8c7b2) |
|---|---|
| Gap clip, lasting key, first play | HDR10+ sent as it is: hdr-type 5, x_ray 2. At 15.0 s: "isn't on every frame: masked from here". 9 ms later, "HDR10+ finding kept: … why=not on every frame playing=y" (the first write, made before any bitrate was measured). After that, hdr-type 1, x_ray 1 (this clip's container has no static metadata; Avatar masked reads 2/3). SurfaceFlinger still lists HDR10+ on the layer (types 4): the last metadata the decoder gave. 0 dropped |
| Same clip, played again | "wasn't on every frame when it played before: masked for the whole film" before the first picture; hdr-type 1, x_ray 1, SF types 0 from the start |
| Gap clip without a lasting key | "held for this play only … later plays can't be told"; nothing written. A second play starts with HDR10+ again (hdr-type 5) and falls back at 15 s again |
| … seek back before the gap (frames with HDR10+) | still masked: hdr-type 1 |
| … paused, Home, back: the player built again in the same screen at 24.3 s and 20.7 s | "masked for the whole film" from the screen's latch alone (nothing saved for this copy); hdr-type 1 paused and playing on. Home while playing ends the film, by design |
| Avatar 64.5 GB (gaps saved by Stage 1), from Sources | listed "4K · HDR10 · Encode · 64.5 GB · ✓ played Dec 8", below the 93.9 GB HDR10+ Remux (Best); "masked for the whole film" at the first picture; hdr-type 2, x_ray 3, SF types 3; 0 dropped in 4 × 10 s; link +1141, first picture +5556 ms |
| Plain HDR10+ control: Avatar 93.9 GB Remux (P7 base + HDR10+), from Sources | "goes to the decoder as it is"; hdr-type 5, x_ray 2, SF types 7; 0 dropped in 9 × 10 s; link +398, first picture +3855 ms |
| Its steady 66 s | all threads 64.3% of a core: loader 23.5%, playback thread 15.7% (1.0.438: 16.4%), second request 11.8%, codec loops 3.4/3.3%. RSS 246 → 244 MB, MemAvailable 225 → 246 MB |
| Continue Watching launch (The Odyssey, the second card, OK 2 s after focusing it) | screen +277 ms; link +4002, player +4029, first picture +6039 ms. Its sources weren't held ("no list held: nothing checked ahead"); 1.0.438, first card, checked ahead: link +1307, picture +4101. hdr-type 5, 0 dropped |
| Leaving (Back from 3 films, and 6 clip ends or Backs) | FirePlayer's part: place saved 1–7 ms, TV's refresh rate 0–5 ms, player stopped 1–2 ms; player let go 3–25 ms. Stop came +848 to +1281 ms after Back. One "Activity pause timeout" (Avatar 64.5 GB): at that moment Fire OS's UI thread spent 444 ms on the display change ("Slow dispatch … DisplayListenerDelegate"), and the mode changed back to 60 Hz 55 ms later. The TV's refresh-rate switch holds the pause, not FirePlayer's main thread |
| Memory after leaving | Avatar: RSS 244 MB playing → 108 MB 6 s and 30 s after (MemAvailable 619/613 MB). The Odyssey: 234 → 126 MB (629/609 MB). 1.0.438 (The Odyssey): 299 → 159 → 152 MB |
| Collections on leaving | two each time, 65–287 ms each, counted from the ask. 2.1 and 2.4 s once each when the whole app went to the background (Home), on Fire OS's background CPU; nothing on screen waits for them |
| Reclaimed memory reaches the film buffer | yes: "12 MiB back for the film", "14 MiB back" at a film start. During Avatar 64.5 GB, Fire OS called memory low, then critical: buffer 64 → 54 → 48 MiB, as designed |
| Title page (The Odyssey, banner Details, 50 s after a film) | first open: 43 frames, 17 janky (39.5%), p50 6 / p95 38 / p99 46 ms. Opened again: 18 frames, 1 janky (5.6%) |
| Sources (Avatar, 846): open, then 48 rows down | open: 7 frames, 6 janky (p50 19, p95 200 ms); again: 14 frames, 12 janky (p50 24, p95 81 ms). Scrolling: 785 frames, 11 janky (1.4%, p99 17 ms) |

**Not seen on the TV (unit tests only):**
- A playlist's next item read ahead in an episode's last minutes.
- A track change or a new decoder in mid-play. Only a seek and the whole player built again were seen.
- A Dolby Vision decoder keeping the finding while ignoring it. The Max has none for these copies.
- Whether the TV itself still shows HDR10+ after a mid-play fallback. The decoder and the picture engine say HDR10
  (hdr-type 5 → 1, x_ray 2 → 1), while SurfaceFlinger keeps listing the last HDR10+ on the layer. The HDMI status is
  closed to adb; the TV's own info banner would tell.

**Remaining limitations:**
- **Finding scope:** the saved finding is per copy, while the screen's latch is per copy and video track.
- **Keyless copies:** a copy without a lasting key (an M3U or another app's link, an add-on copy with no file known) is
  held for the play only. Its next play may switch once more.
- **Pause timeout on leaving a 4K film:** this is Fire OS's refresh-rate switch. Asking for it later was measured
  worse before (1.4 s later, and everything ran at 24 fps meanwhile), so it is unchanged.
- **Long source lists:** opening one (800+ rows) drops most of its first ~10 frames; scrolling is smooth.
- **First title page after a film:** it rebuilds what the film let go of, and its first frames jank (39.5%, then 5.6%).
- **Continue Watching:** a card whose sources aren't held gets no ahead check, so OK waits for the link (+4.0 s here).
- **quality_seen** is trimmed by the daily retention pass below (since 1.0.441).

## Retention (since 1.0.441, OK'd 9 Dec)
- **Before (8c8c7b2 to 1.0.440):** quality_seen kept everything; each copy's three entries (its record, `h|` how it
  played, `fps|` its frame rate) are written one at a time. Saved subtitles: a file unused for 30 days was deleted at
  every player start, whether or not its title was in Continue Watching.
- **Now, one pass for both stores** (`Retention`, the rules, pure and unit-tested; `RetentionPass`, the work):
  - **When:** at most once a day, after a film is left (the player screen finishing), on a lowest-priority background
    thread, and not while a film is open again by then. Never at app start, on the main thread, or while a film
    plays. Cost: one read of each store, already in memory by then, the profiles' Continue Watching lists read once
    (read-only), and one batched write. The log says only how many entries and files went.
  - **Never deleted:** every profile's Continue Watching items (the copy each was last played from, by release key or
    add-on copy key; a provider link's own key) and the copies in the player's list as it closes (the one just
    played, the queued episodes).
  - **quality_seen:** a copy's three entries go together. A copy not played for 365 days goes (by its record's
    `playedAt` or its how-it-played date; undated records count as old). Past 1,000 copies, the oldest unprotected go
    until 800 remain. 1,000 copies is about 0.4 MB on disk and about 1 MB in memory once read; that's a year of
    three episodes a day.
  - **Saved subtitles:** 30 days after last use as before, except that a Continue Watching title's subtitles (any
    profile) stay while the title is in Continue Watching. Past 300 files, the oldest-used unprotected go first.
    Pruning moved from player start to the same daily pass.

## 1.0.438 on the TV (9 Dec, 22:33–22:45, nobody watching)
| Check | Result |
|---|---|
| The Odyssey 90.5 GB (8.1), resumed from Continue Watching | "goes to the decoder as it is"; hdr-type 5, x_ray 2, SF types 7 (HDR10+, as Prime Video's); 0 dropped |
| The Odyssey's Sources | the played 8.1 copies (97.9, 92.7, 90.7, 90.5 GB), HDR before, now HDR10+; Best: the 97.9 GB copy "ahead of the 95.5 GB Remux (no HDR10+)" |
| Avatar 64.5 GB (GAPS kept by Stage 1), resumed | "wasn't on every frame when it played before: masked for the whole film" at the first frame; hdr-type 2, x_ray 3, SF types 3 (HDR10 from the start, no HDR10+ frame); 0 dropped; Sources: HDR10, the 93.9 GB HDR10+ Remux Best |
| Launch, warm, from Continue Watching (The Odyssey) | first picture +2.2 s after OK (link checked ahead, player +278 ms); 1.0.437: +2.4 to +5.8 s |
| Playback thread, a steady minute | 9.5% of a core with HDR10+ to the TV; the audited build (masked) 10.1–10.5%; RPU hidden (Stage 1, mode 2) 18.2% |

Not seen on the TV: a first play that falls back mid-film (no unplayed gappy hybrid was at hand); it is the GAPS rule
Stage 1 already saw find Avatar's gaps, and the list's ranking again is a unit test (`MeasuredRerank`).

**More of 1.0.438 (8e85e61), 9 Dec 22:47–23:41 TV time.** The owner watched from 22:50 to 23:30; only logs and `/proc`
were read then.
| Check | Result (1.0.438 / 8e85e61) |
|---|---|
| Plain HDR10+ control: Avatar 93.9 GB HDR10+ Remux (P7 base layer + HDR10+), watched | HDR10+ on every frame, sent as it is; hdr-type 5, x_ray 2, SF types 7; video layer 3840×2160 on the overlay (DEVICE), TV mode 3840×2160 @ 23.976, 10-bit; 240–241 frames shown each 10 s, 0 dropped |
| Its steady 70 s (22:59:33–23:00:48) | all threads 58.9% of a core: loader 19.6%, playback thread 16.4% (P7's Dolby Vision units hidden each frame), second request 8.7%, codec loops ~3.3% each |
| Its memory | RSS 244 → 224 MB, swap 67 → 70 MB; system MemAvailable 218 → 203 MB, swap full. Fire OS "memory critical" now and then: buffer 112 → 48–80 MiB, back to 112 within minutes |
| Launch, warm, Continue Watching (The Odyssey), 23:36 | screen shown +306 ms; link +1307, player +1339, first picture +4101 ms (link check slower than the +2.2 s run above); hdr-type 5 |
| Leaving playback (Back) | stop +1087, +1698, +1900 ms after Back (three leaves). Two of them logged "Activity pause timeout": the main thread was held about 0.8 s right after Back. Player let go in 6–29 ms |
| Memory after leaving (The Odyssey) | RSS 299 MB playing → 159 MB 6 s after → 152 MB 31 s after; MemAvailable 241 → 630 → 634 MB |
| Collections on leaving | two each time, the second right after the first (9–56 ms of its own: 274+157, 402+385, 1039+1123 ms as logged, each counted from the ask) |
| Title page (Dexter: Resurrection) | 69 frames, 3 janky (4.3%), p50 5 / p95 11 / p99 44 ms |
| Sources (243 rows): open, then 12 rows down | open: 11 frames, 9 janky (p50 17, p95 69 ms); scrolling: 205 frames, 0 janky (p99 9 ms) |
| Reclaimed memory reaches the film buffer | yes: "39 MiB back for the film … buffer now 69 MiB", "55 MiB back" at two film starts (22:39, 22:40) |

## What happens today (audited build)
- **Setup:**
  - The Fire TV Stick 4K Max (AFTKRT, Fire OS 8, Android 11) is connected to a TV that reports HDR10, HLG and HDR10+,
    with no Dolby Vision.
  - The HWC as SurfaceFlinger lists it: `hdr10plus=true hdr10=true hlg=true dv=false`.
- **What a profile 8 track gets:**
  - Media3 gives it to the HEVC decoder as it is, with its RPU (NAL 62) untouched (`PacedVideoRenderer.dvOnHevc`).
  - Its HDR10+ is masked for the whole film (`Hdr10PlusWatch.HYBRID`, since `ed394ac`). That came after a Samsung TV
    flashed black, the sound playing on, with a profile 8 copy carrying added HDR10+.
  - The TV gets HDR10, with static metadata from the track or its SEI (`DvBaseLayer.hevcHdr10`).
- **The Odyssey (2026), both cached copies (97.9 GB and 90.5 GB):**
  - `dvhe.08.06`, with HDR10+ on every frame (1536 of 1536 a minute), masked as HYBRID.
  - Picture & sound: "HDR10+ in the file, not used · TV gets HDR10 (Dolby Vision profile 8 file)".
- **The system's view, not the app's:**
  - SurfaceFlinger's video layer: `dataspace=BT2020_ITU_PQ`, `hdr metadata types=3` (SMPTE 2086 + CTA-861.3).
    HDR10+ would add 4.
  - `vendor.vdecomx.hdr-type=2`.
  - The HDMI transmitter's own status (`/sys/class/hdmitx/hdmitx/hdmi_hdr_status`) is closed to adb by SELinux.

## From the owner (9 Dec) and the calibration so far
- **The film that flashed:** Avatar: Fire and Ash, the 64.5 GB copy (Dolby Vision 8 + HDR10+ hybrid), on the Max,
  27 Nov.
  - Black with the sound playing on, once the TV reported HDR10+ and the decoder got the HDR10+. Masked, it played
    steadily.
  - Likely cause found then: HDR10+ on some frames but not others, so the TV re-synced between HDR10+ and HDR10.
  - Fixed by `ed394ac` (1.0.372, #111). A hybrid's gaps are counted in the minute lines ("… without"), but no longer
    held as GAPS, because HYBRID comes first.
- **A plain HDR10+ control:** the same film's "4K · HDR10+ · WEB · 46.8 GB" copy. On 1.0.372 HDR10+ reached the TV
  from FirePlayer, with no flashes (the owner).
- **Prime Video playing HDR10+, the Samsung's own badge reading HDR10+ (the owner):**
  - The decoder said `hdrType = 5` (MediaCodecLogger `updateFormatChanged`, and `vendor.vdecomx.hdr-type=5`), with
    `vendor.omx.x_ray.hdr=2`.
  - It plays tunnelled (a sideband stream), so SurfaceFlinger shows no metadata for it.
- **FirePlayer, the Odyssey hybrid masked (HDR10):** `vendor.vdecomx.hdr-type=2`, `x_ray.hdr=3`, and SurfaceFlinger
  `types=3`.
- **Still to calibrate FirePlayer's own path:** the WEB HDR10+ copy, about 2 min. It should read `hdr-type=5` and, as
  FirePlayer doesn't tunnel, SurfaceFlinger `types=7`.
- **What this means for the experiment:** if the flashing came from gaps, hiding the RPU can't cure a film whose
  HDR10+ has gaps. The A/B therefore needs three ways on a gap-free hybrid (The Odyssey: 1536 of 1536 frames a minute):
  - today's path (masked);
  - HDR10+ passed with the RPU kept, as before `ed394ac`;
  - HDR10+ passed with the RPU hidden.

  If the second is already steady, hiding the RPU isn't what decides it. Avatar's hybrid is the test for gaps.

## Stage 1 results (9 Dec, 1.0.437, the owner at the TV)
- **Calibration** (switch off), what the Max reports against the Samsung's own badge:
  - Avatar: Fire and Ash, the 93.9 GB HDR10+ Remux (no Dolby Vision): badge HDR10+. `vendor.vdecomx.hdr-type=5`,
    `vendor.omx.x_ray.hdr=2`, SurfaceFlinger `hdr metadata types=7`; the decoder logs `updateFormatChanged … hdrType = 5`
    on every frame. The same signals as Prime Video's HDR10+.
  - Avatar's "4K · HDR10+ · WEB · 46.8 GB" copy turned out to be a hybrid too (`dvhe.08.06`, HDR10+ on every frame),
    so masked as HYBRID: badge HDR. `hdr-type=2`, `x_ray.hdr=3`, `types=3`.
- **The Odyssey, 90.5 GB copy** (`dvhe.08.06`, HDR10+ on 1536 of 1536 frames a minute), around 2:14–2:20:

  | | Today (switch off) | 1: HDR10+ passed, RPU kept | 2: HDR10+ passed, RPU hidden |
  |---|---|---|---|
  | Max reports | `hdr-type=2`, `types=3` (HDR10) | `hdr-type=5`, `types=7` | `hdr-type=5`, `types=7` |
  | TV badge (owner) | HDR | not stated | HDR10+ |
  | Flashes (owner) | none | none (~5 min) | none (~8 min, plus paused comparisons) |
  | Dropped frames | 0 | 0 | 0 (1 around a rewind) |

  - Hiding the RPU made no difference that could be seen or measured: 1 was as steady as 2.
- **The copy that flashed in November: Avatar's 64.5 GB hybrid** (`dvhe.08.06`):
  - HDR10+ on only 17–24 frames of about 1,600 a minute, new values on each (written only where it changes). The
    owner doubted the gaps explanation; these counts confirm it. Passed as it is, the TV would switch between HDR10+
    and HDR10 every few seconds.
  - Switch off: masked as HYBRID, badge HDR, no flashes.
  - Switch at 2: the first frame's HDR10+ reached the decoder; 66 ms later a frame without it set GAPS, masked to the
    film's end. The decoder reported `hdrType = 5` once and nothing since; SurfaceFlinger kept `types=7`, but
    `hdr-type` and `x_ray.hdr` went to 1. Badge HDR, no flashes (owner). The existing gap rule keeps it steady.
  - The play saved GAPS for that copy instead of HYBRID: both are held, so it ranks the same, and the next normal play
    saves HYBRID again.
- **Shadows** (owner: Samsung Shadow Detail raised to 3 of 4 to see into the dark scenes):
  - Not the Max: the video layer goes to the HWC as it is, in every mode. `BT2020_ITU_PQ`, limited range, identity
    colour transform, device composition, 10-bit (`x_ray.colordep=1`).
  - Mostly the film: its own HDR10+ statistics over 80 logged minutes give scene peaks (maxscl) of 99–181 nits a
    minute; the tavern scenes average 0–14 nits. That's very dim for HDR, which is absolute and graded for a dark room.
  - What FirePlayer adds: the file states no static metadata (neither the track nor the hvcC SEI), so the decoder is
    given generic values: 1000 nits mastering, MaxCLL 1000, MaxFALL 400. In HDR10 a Samsung may tone-map for 1000-nit
    highlights that never come. With HDR10+ the TV gets the real scene peaks.
  - The owner, comparing the TV with a screenshot of mode 1: "it looks good compared to the screenshot".
  - Follow-up, separate from this experiment: send the film's real values (its RPU's level 6 carries MaxCLL, MaxFALL
    and the mastering range, or keep the peaks seen in an earlier play with the copy). Then check on the TV whether
    HDR10 gets brighter at the same frame.
- **Not measured yet:** the video thread's time with the RPU hidden at a steady state (the only reading was taken while
  the buffer filled); the off/on/off run on a high-rate scene.

### What it means
- On this Max and TV, a gap-free 8.1 hybrid's HDR10+ reaches the TV (badge HDR10+) and plays steadily, with the RPU
  kept or hidden.
- The November flashing came from that copy's gaps, not from it being a hybrid. The gap rule already handles that;
  HYBRID (`ed394ac`) also takes HDR10+ from gap-free hybrids.
- **Recommendation: limited Auto, Off by default.** Let a verified gap-free 8.1 hybrid's HDR10+ through, leaving the
  RPU as it is today. That's the switch's mode 1: the smallest change, with nothing per frame, as the RPU reaches the
  HEVC decoder today anyway. Hiding the RPU (mode 2) adds a whole-sample search per frame for no benefit seen here.
  Drop it unless another decoder is shown to need it.
- **What Stage 2 needs first:**
  - A saved fact that a hybrid's HDR10+ was on every frame in an earlier play. HYBRID hides that today, though the
    counts are kept.
  - Only such copies eligible, so even one first frame of a gappy copy never reaches the decoder.
  - Picture & sound and the ranking to name the path taken without changing the copy's own facts.

## Smallest change (Stage 2, only once Stage 1 shows the benefit)
*Written before Stage 1. Its results keep the RPU as it is: the `hideDolbyVision` step below is dropped.*

- **Eligibility, decided once per decoder** (in `onCodecInitialized`, before its first sample; no probing). All of
  these must hold:
  - Dolby Vision profile 8 with the record's base signal HDR10 (`recordSignal == SIGNAL_HDR10`, 8.1).
  - On the HEVC decoder (Media3's own way back on a TV without Dolby Vision).
  - The gate is PASS: the TV reports HDR10+ and "HDR10+ reaches this TV" is on.
  - An on-demand film: not Live TV or multiview.
  - Not encrypted.
  - The copy's saved facts already say profile 8, signal 8.1, HDR10+ seen and HYBRID held. So only a copy verified
    by an earlier play qualifies.
  - The setting is Auto.
  - No fallback latch for this source, device and display.
- **Excluded:** profile 5; 8.2 and 8.4; an unknown signal; native Dolby Vision decoding; plain HDR10 and HDR10+ films;
  profile 7 (its base-layer path is unchanged).
- **On the eligible path, in the existing pre-decoder hook (`onQueueInputBuffer`):**
  - `DvBaseLayer.hideDolbyVision(data)` turns the RPU's NAL type to reserved 47, in place. It is the same 8-byte
    stride search profile 7 already uses: nothing allocated, synchronous.
  - Then `Hdr10PlusWatch.sample(…, hybrid = false)`, so the film's HDR10+ goes to the decoder. Its MALFORMED and GAPS
    rules still apply.
  - Picture data, parameter sets, SEI, static metadata and timestamps are untouched.
- **State:** CURRENT → EXPERIMENTAL → CURRENT_LATCHED. One fallback a session, never retried.
  - The latch is held outside the renderer and set before the player is rebuilt.
  - Callbacks from an older player generation are ignored.
  - The failure record is bounded, per source, device and display.
- **What triggers the fallback:** only failures attributable to the path, such as a decoder error while it is on.
  Never network stalls, pause, seek, buffering or a single dropped frame.
  - A TV flashing can't be seen from the Max. That's why Stage 1 must show there are none.
- **Setting:** Settings › This TV, "Dolby Vision + HDR10+ files: HDR10+": Off (the default) or Auto. Off is today's
  path exactly.
- **Facts:** the copy's facts stay the file's own (HYBRID). The path taken is a separate play fact.

## Stage 1: the proof, before any runtime change
*Done on 9 Dec in the app, on a test build with a hidden switch, instead of with cut samples (see "Stage 1 results").*

1. **Files:**
   - A known hybrid: The Odyssey (either copy above).
   - The film that flashed (not named in the repo): the owner is to say which.
2. **Samples, no re-encode:**
   - About 3 minutes of each, as they are.
   - The same with the RPU removed (`ffmpeg -c copy -bsf:v filter_units=remove_types=62`, or `dovi_tool remove`).
   - Checked: HDR10+ on every frame and the same values (`hdr10plus_tool extract`); MDCV and CLL the same; the same
     frame count and timestamps.
   - Blocked: excerpts can only be cut from the stream links, which are never handled here. The owner can provide the
     excerpts, or allow the same A/B inside the app on a test build only: a hidden switch, Off by default, never
     released.
3. **On the same Max and TV settings, each played twice:**
   - Does the TV itself show HDR10+? This is the TV's own indicator, which only a person can see.
   - The source-side check alongside: SurfaceFlinger `hdr metadata types` going from 3 to 7. It needs one calibration
     play of a plain HDR10+ film first. None was reachable without searching the catalogue: both Odyssey copies are
     hybrids.
   - Watching for flashes for 5 minutes, in the stretch that flashed before.
4. **Stop and report** if the TV doesn't show HDR10+, or if it still flashes with the RPU hidden.

## TV plan (once Stage 1 passes), minutes and tolerances
- **Screening, about 15 min:** good hybrid, flashing hybrid, plain HDR10+ control, profile 7 control, and a forced
  failure (the fallback once, then latched).
- **Off/on/off on one high-rate scene, about 10 min:** about 77 Mb/s plus a heavier peak, the same position each time.
- **Then:** a controlled source (about 5 min), and one real streamed play (about 10 min).
- **Total about 40 min; a person watching for about 25 of them.**
- **Tolerances against the audited build, same scene and conditions:**
  - Dropped frames: 0 more per 10 min. Measure from the app's own 10 s lines, never `dumpsys meminfo`, which forces a
    collection and drops 1–2 frames.
  - No new stalls.
  - Start-up and seek: within +10% or +200 ms.
  - The film buffer target unchanged (112 MiB, never lower).
  - Java heap and PSS within ±5 MB after 10 min, with no upward trend.
  - Video thread processor time within +1% of a core.
  - The fallback's interruption under 1.5 s, and it stays on the current path for the rest of the session.
