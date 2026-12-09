# Dolby Vision 8.1 + HDR10+ hybrids: HDR10+ with Dolby Vision hidden (experiment)

**Status, 9 Dec:**
- Stage 1 hasn't started on the TV. Two things block it: samples of the real films, and a person at the TV.
- No runtime change has been made. HDR filtering stays as it is: hybrids get steady HDR10.
- This branch starts from the audited commit (`722b208`, TV build 1.0.436). Nothing here goes into the pending
  release.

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

## Smallest change (Stage 2, only once Stage 1 shows the benefit)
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
