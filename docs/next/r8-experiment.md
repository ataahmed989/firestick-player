# R8 experiment: minify and resource shrinking (11 Dec)

**Status: released on 11 Dec from branch `claude/r8-experiment`, with all four stages on as tested in 1.0.466
(4b647a0, from `main` at d85c797, release 1.0.464). Compared on the TV with 1.0.464, then with 1.0.469 (unchanged main)
in "Matched comparisons". It follows the audit in `docs/next/r8-audit-2026-12-10.md`, which is on
`claude/memory-cleanup` (574ff00), not on main.**

**No reproducible playback or memory regression was found. Each release keeps its `mapping.txt` as a release file.
See "Release" at the end for what stays uncertain.**

## Switches
Each stage has its own switch in `gradle.properties`. All four are `true` in this build. To turn one off for a single
build, pass `-Pfireplayer.r8.<stage>=false`.

| Property | When it is `false` |
|---|---|
| `fireplayer.r8.shrink` | No R8, as on main. The other three then do nothing. |
| `fireplayer.r8.optimize` | `-dontoptimize` (`app/r8/no-optimize.pro`) |
| `fireplayer.r8.obfuscate` | `-dontobfuscate` (`app/r8/no-obfuscate.pro`) |
| `fireplayer.r8.resources` | No resource shrinking |

## Rules
- Three sources are used as they ship:
  - AGP's `proguard-android-optimize.txt`;
  - the libraries' own consumer rules: Media3 and its FFmpeg extension, ML Kit, libass-android, AndroidX;
  - AAPT2's rules for every class the manifest or a layout names.
- `app/r8/rules.pro` adds only what the audit found reached by name:
  - VsyncFix: `MediaCodecVideoRenderer.videoFrameReleaseControl`, `VideoFrameReleaseControl.frameReleaseHelper`,
    `VideoFrameReleaseHelper.vsyncDurationNs` and `vsyncOffsetNs`.
  - Embedded ASS in MKV: `MatroskaExtractor.extractorOutput` and `subtitleSample`, which ass-media reads by name. It
    ships no rules of its own.
  - `-keepattributes SourceFile,LineNumberTable`, so crash traces retrace with the build's `mapping.txt`.
- One code change: the check for an old ASS overlay compared a class name string. It is now
  `is AssSubtitleView`, which R8 renames together with the class.
  - The audit suggested `AssSubtitleRender`. But ass-media's `withAssSupport` adds `AssSubtitleView`, a FrameLayout.
- No `-dontwarn` and no keep for a whole package. R8 gave no warnings.
- `app/r8/check-seeds.sh` runs in CI as the "R8 check" step. It fails the build if `seeds.txt` loses any of these:
  - the six names above;
  - FFmpeg's JNI methods (`ffmpegInitialize`, `ffmpegDecode`, `ffmpegHasDecoder`), its call back into Java
    (`growOutputBuffer`), and the `FfmpegAudioRenderer` constructor that Media3 loads by name;
  - ML Kit's three registrars;
  - libass's six JNI classes;
  - the manifest's activities, `ContinueProvider`, `TitleService` and its starter, and `FileProvider`.
  - A test with two names removed from `seeds.txt` failed the check, as it should.
- Resources reached by name: there is no `getIdentifier()` in app code. `R.raw.whats_new` and `@xml/update_paths`
  (the updater's `FileProvider`) are referenced directly, and both are in the shrunk APK.
- Media3 loads the FFmpeg renderers with `Class.forName`. R8 turned those calls into direct class references in
  the dex, so the renamed classes (`FfmpegAudioRenderer` is `c`, `ExperimentalFfmpegVideoRenderer` is `a`) still
  load, and Media3's rules keep their constructors. The TV log should still say "Loaded FfmpegAudioRenderer." and
  "Loaded FfmpegVideoRenderer." at each player build.
- FirePlayer's `SideAudioDecoder` (now `g`) declares no native methods of its own. It calls the extension's, which
  keep their names, so renaming it is safe.

## The build
| | 1.0.464 (main) | 1.0.466 (this branch) |
|---|---|---|
| Commit | d85c797 | 4b647a0 |
| Built by | the v1.0.464 release | CI run 48675383125 (#453) |
| APK | 26,475,990 bytes | 20,594,538 bytes (−22.2%) |
| DEX | 4 files, 20.77 MB (8.05 MB zipped) | 1 file, 5.07 MB (2.56 MB zipped) |
| res | 3.85 MB | 3.72 MB |
| resources.arsc | 0.71 MB | 0.46 MB |
| Native libraries and assets | | the same |

- 1.0.466's APK SHA-256 is `5adc00a064d52dce8316aaee8141cb8104959966aeeda1ad1b3d6f2674e2764e`. Package
  `app.fireplayer`, versionCode 466.
- It has the release signature: CN=FirePlayer, O=Personal, certificate SHA-256 `a92cea4b…5265`.
- Its R8 reports are in the CI artifact `FirePlayer-466-r8` (until 10 Mar 2027): `mapping.txt`, `seeds.txt`,
  `usage.txt`, `configuration.txt` and `resources.txt`.
- `configuration.txt` confirms all stages were on: no `-dontoptimize` or `-dontobfuscate`, plus
  `-allowaccessmodification`.
- In the shipped dex, all six fields keep their names in their classes. `VideoFrameReleaseControl` and
  `VideoFrameReleaseHelper` keep their class names too.
- Resource shrinking (the default safe mode) removed 321 of 2,028 entries. Only two were the app's own:
  `color/tooltip_fill` and `drawable/ic_speed`, both unreferenced. The rest were libraries' unused resources.

## On the TV
Tested on 10 Dec in the evening, with the TV idle, against 1.0.464:
- the same scripted walk;
- the same films and clips;
- Live TV and Multiview by hand.

There was one walk per build unless said, so small differences are noise. FirePlayer ran as one process from the walk's
cold start through every later test, with no crash.

### Start, memory and navigation
| | 1.0.464 | 1.0.466 |
|---|---|---|
| Cold start, TotalTime / WaitTime | 802 / 810 ms | 792 / 809 ms |
| Warm start (HOT) | 213 ms | 239 ms |
| CPU in the first 20 s, all threads / main | 3.49 / 0.94 s | 3.14 / 0.79 s |
| RSS after a cold start | 151 MB | 136 MB |
| PSS at Home (of it, code) | 127.2 MB (30.0) | 107.5 MB (14.9) |
| PSS on a title page | 203.1 MB | 175.4 MB |
| PSS on it again, after Sources | 174.4 MB | 157.7 MB |
| PSS at Home after four title pages | 199.6 MB | 181.8 MB |
| PSS on the title page after play | 124.2 MB | 124.1 MB |
| PSS at Home at the end | 140.5 MB | 142.1 MB |

- Pages were let go for a film in 488 ms (490 ms on 1.0.464).
- Leaving the player took 1,545 ms (1,712 ms).
- Jank on a title page's first open after a cold start:
  - 1.0.466: 6 of 30 frames janky.
  - 1.0.464: 3 of 32.
  - An earlier walk the same day, on a build without R8: 14 of 58.

  There was one walk each, and the number varies a lot between walks. Not settled.
- After play, 1.0.466 had more views (863 against 527), because "Spare room" came on 3 s after the film on that walk
  only. PSS was the same.

### 4K playback
The film was the 93.9 GB HDR10+ copy.

| In the walk: 60 s of play | 1.0.464 | 1.0.466 |
|---|---|---|
| Dropped frames | 2 | 0 |
| RSS | 271 MB | 240 MB |
| Swap | 43 MB | 50 MB |
| Free memory | 170 MB | 154 MB |

The jump run on the same copy is in `docs/next/hdr/hdr10plus-after-seek.md` (on `claude/hdr10plus-seek-fix`):
- Sound was +0 ms at every jump. 2 frames were dropped. There was one HEVC decoder.
- RSS went from 108 MB to 93 MB and swap from 45.5 MB to 46.9 MB.
- The buffer budget was 59.8–85.0 MB, within what 1.0.464 used that evening (57.5–112 MB across its films).
- The baseline's HDR10+ problem is still there, as expected: `FULL` on every frame after the quick jumps.

Over the whole session, Android stopped 8 background apps for memory. It didn't stop FirePlayer. On 11 Dec Fire OS did
stop FirePlayer once, on 1.0.468 (the HDR10+ test build, without R8), after 52 minutes of jumps with the whole TV out
of swap (the HDR10+ report on `claude/hdr10plus-seek-fix`). No build has been run that long under that load for
comparison.

### Live TV and Multiview
| Step | 1.0.464 | 1.0.466 |
|---|---|---|
| Home, before Live TV | 49 threads | 48 threads |
| Guide | 60 threads | 59 threads |
| Full screen | 60 threads, one AVC decoder | 59 threads, one AVC decoder |
| Multiview: first two pictures shown | 4,021 / 4,000 ms | 4,015 / 4,001 ms |
| Multiview: decoders | two AVC, then four once built up to four pictures (80 threads) | two AVC, two pictures (67 threads) |
| Back to one channel: picture shown | 1,768 ms | 1,565 ms |
| Home, after Live TV | 63 threads, one AVC decoder | 63 threads, one AVC decoder |

- In Multiview, the second channel came from another playlist. The first playlist allows one channel at a time.
- Moving the sound with Left swapped the tracks (0 dB and muted).
- Leaving logged "Multiview: closed".
- 1.0.464's Multiview had four pictures, built by hand, so that step isn't fully like-for-like.

### Reflection, JNI and fallbacks
Seen working on 1.0.466:
- **VsyncFix.** The log said "Frame callbacks every 16684 us, the TV refreshes every 41708 us (mode 3) … lined up",
  and the same for mode 11. There was no "Couldn't change Media3's frame timing".
- **FFmpeg.** "Loaded FfmpegVideoRenderer." and "Loaded FfmpegAudioRenderer." appeared at each player start.
  - An ALAC clip's sound went through FFmpeg (`audio/alac`, at 0 dB).
  - Its picture was on the AVC decoder, with no frames dropped.
- **Embedded styled ASS in MKV.** The setting was turned Off, On, then Off again:

  | Setting | Extractor | Overlay | Tracks ready |
  |---|---|---|---|
  | Off | Media3's `MatroskaExtractor` (`i2.d`, logged as "extractor d") | none | |
  | On | ass-media's `AssMatroskaExtractor` (`u6.a`, logged as "extractor a") | one `AssSubtitleView` (`b7.f`) | +2,841 ms (1.0.464: +2,883 ms) |
  | Off again | `MatroskaExtractor` | none | +11 ms |

  With the setting On, the styled lines were drawn on screen: bold and large, a sign at the top, and a blue italic
  line. The setting was left Off.
- **Picture subtitles as text (ML Kit).** Lines were read: "Picture subtitle read as text 767 ms after it was due".
  - The reader loaded in 3,728, 2,623 and 2,328 ms (1.0.464: 1,542–2,904 ms).
  - 8 lines ended unread right after film starts and jumps, against 1 on 1.0.464. The positions weren't matched; the
    matched comparison below finds no difference.
- **Sources, Settings and Continue Watching.**
  - Sources: the row and its page opened, and a copy was picked from it.
  - Settings: the page and its Playback panel.
  - FirePlayer's own Continue Watching row: the walk starts from its first card.

The log covered the whole 1.0.466 session, about 45 minutes, and included the crash, native and JNI tags. It had
none of these:
- ClassNotFound, NoClassDefFound, NoSuchField;
- VerifyError, UnsatisfiedLink, a JNI error or a crash;
- "Couldn't …" or "Text recognition unavailable".

Its only NoSuchMethodException was Android's graphics trim, which Android keeps from apps. 1.0.465, built without
R8, logs the same.

### Names in the log
R8 renames classes, so log lines that print a class name show the short name:
- "extractor d" and "extractor a" above;
- the exception's name in any "Couldn't …" line.

To turn them back, run `retrace` with the build's `mapping.txt`:
- a release: its file `FirePlayer-1.0.N-mapping.txt`, kept with the release for good;
- any other CI build: its artifact `FirePlayer-N-r8`, kept 90 days (1.0.466's is `FirePlayer-466-r8`).

## Matched comparisons with unchanged main (10–11 Dec, night, TV idle)
1.0.466 against 1.0.469: unchanged main (d85c797), built by CI with the release key and a higher versionCode, so it
could go on over the newer builds with `adb install -r`. Both were compiled at install (speed-profile) and kept the
app's data. Same film copy, same positions, same subtitle track, same walk.

### Picture subtitles as text
The film's English SDH PGS track, the same minutes, two cycles per build. Each cycle: FirePlayer stopped, then the
film resumed from Glass Home's row at 2:14:59, in a new process with the reader not yet loaded, for 75 s. Then a jump
to 2:19:59, where the running reader had read nothing yet, for 75 s.

| Build, cycle | Reader loaded | After the start: late | After the start: unread | Running reader: late / unread |
|---|---|---|---|---|
| 1.0.466 (R8), 1 | 1,459 ms | 1 (1,688 ms) | 1 (2,091 ms) | 0 / 0 |
| 1.0.466 (R8), 2 | 3,056 ms | 1 (1,478 ms) | 1 (2,072 ms) | 0 / 0 |
| 1.0.469 (main), 1 | 2,587 ms | 1 (1,617 ms) | 1 (2,100 ms) | 0 / 0 |
| 1.0.469 (main), 2 | 1,732 ms | 0 | 2 (2,095, 1,998 ms) | 0 / 0 |

- Both builds lose or delay the first one or two lines after a start. Those lines are due while the reader is still
  loading (1.5–3.1 s), and that is the same with and without R8.
- With the reader running, every line was on time on both builds.
- So it isn't an R8 regression, and nothing was changed. The earlier 8 unread lines came from where the film was
  started and jumped.

### Glass Home's Continue Watching row
Checked on 1.0.466 through the row itself, on 10 Dec:
- the row listed FirePlayer's cards, Avatar first;
- OK on Avatar resumed it at its saved point;
- after the film was left at a new point, the row showed that point.

1.0.469 behaved the same in its subtitle cycles: OK on the row's Avatar card resumed at the saved 2:14:59 each time.

### Start, memory and navigation: two walks each
The walk from "On the TV", twice per build: a cold start, Home, the title page five times (once with Sources), then
60 s of the film from 2:14:59, and back.

| | 1.0.466 (R8), a | 1.0.466 (R8), b | 1.0.469 (main), a | 1.0.469 (main), b |
|---|---|---|---|---|
| Cold start, TotalTime / WaitTime (ms) | 813 / 821 | 741 / 760 | 1,007 / 1,023 | 864 / 879 |
| CPU in the first 20 s, all / main thread (s) | 3.50 / 0.86 | 3.38 / 0.85 | 4.01 / 0.96 | 3.87 / 0.90 |
| RSS after the cold start (MB) | 135 | 139 | 162 | 161 |
| PSS at Home (of it, code) | 108.5 (17.7) | 118.3 (21.4) | 132.1 (21.9) | 143.5 (32.4) |
| PSS on the title page, first open | 182.5 | 181.3 | 138.1 | 154.9 |
| PSS on it again, after Sources | 154.9 | 159.3 | 155.6 | 172.5 |
| PSS at Home after four title pages | 180.0 | 184.2 | 182.3 | 198.4 |
| PSS on the title page after play | 133.4 | 139.7 | 151.0 | 155.7 |
| PSS at Home at the end | 152.4 | 157.5 | 167.8 | 172.5 |
| Janky frames, title page opens 1–5 | 26/32, 1/18, 2/18, 9/18, 1/18 | 5/31, 1/18, 2/18, 1/18, 1/18 | 5/31, 1/18, 2/18, 1/18, 1/18 | 5/29, 1/18, 7/19, 1/18, 1/18 |
| Film: first picture (ms) | 2,180 | 2,185 | 2,381 | 2,095 |
| Film buffer | 85 MiB, cut to 72 for low memory | 85 MiB | 85 MiB (cut to 59 just after the 60 s) | 85 MiB |
| Loaded ahead, every 10 s (s) | 4.0, 8.1, 6.8, 7.3, 6.1, 6.0 | 3.6, 8.1, 8.8, 8.9, 8.1, 8.0 | 4.0, 8.2, 8.9, 8.7, 7.6, 8.0 | 6.2, 8.4, 8.8, 8.8, 8.3, 8.0 |
| Dropped frames | 0 | 0 | 0 | 0 |
| After 60 s of play: RSS / swap / free (MB) | 207 / 55 / 176 | 235 / 43 / 176 | 239 / 52 / 171 | 253 / 41 / 170 |
| Leaving the player (ms) | 1,513 | 1,376 | 1,395 | 1,487 |
| Apps Android stopped for memory | 9 | 0 | 7 | 0 |

- **Memory: the gains held.** With R8, PSS was 14–35 MB lower at Home and 10–22 MB lower after play and at the end.
  RSS after a cold start was 22–27 MB lower and after 60 s of play 4–46 MB lower. Code PSS was 17.7–21.4 MB against
  21.9–32.4.
- **The title page's first open: higher in these walks, but temporary and not from R8.** R8 read 181–183 MB there
  against 138–155 MB. Nearly all of the difference was native memory (79–85 MB against 41–44). Every walk with the
  same steps and timing (the reading 5–7 s after the page opens, the next 14 s later on Sources, the page again 35 s
  after the first open):

  | Walks | Native, first open (MB) | RSS, first open → 14 s later (MB) | Native, the page again (MB) |
  |---|---|---|---|
  | 1.0.466 (R8): 10 Dec, a, b | 71.7, 79.1, 84.6 | 197→158, 202→153, 198→153 | 44.8, 44.6, 42.8 |
  | 1.0.464 (main), 10 Dec | 84.7 | 221→171 | 43.7 |
  | Six walks of earlier builds without R8, 10 Dec | 86.9–106.0 | 219–249 → 169–186 | 59.5–61.5 |
  | 1.0.469 (main), a, b | 44.4, 41.2 | 162→159, 166→164 | 45.0, 42.3 |

  - The high first-open reading came in 10 of 12 walks, with and without R8. The two 1.0.469 walks were the low ones.
  - It was gone by the next reading in every walk. Opened again, R8 and main read the same native memory (42.8–44.8
    against 42.3–45.0 MB). So it isn't retained.
  - Likely pictures still being decoded, or decoded ones waiting for a collection: the loader leaves pictures dropped
    from its cache to the next collection. The data can't tell these apart. Both 1.0.469 walks had a native-memory
    collection during the open and R8's didn't, but three earlier walks had one and still read high.
  - Each reading makes FirePlayer run a full collection just after the figures are taken (Android's `dumpsys
    meminfo` does this). Both builds were read at the same points, so the comparison holds. But the drop 14 s later
    follows such a collection, so these walks don't show how long the memory stays without one.
- **Memory during play: the same.** In the subtitle cycles and walks, the Java heap less the film buffer rested at
  47–51 MB on both builds.
- **Buffer: unchanged.** All four started at 85 MiB and loaded 8 s ahead. The two cuts came from Fire OS's low-memory
  signals, as on any build. R8 walk a's cut came during play, so it had less ahead (6.0 s).
- **Start: faster with R8.** Cold starts took 741–813 ms against 864–1,007 ms, with 0.4–0.6 s less CPU in the first
  20 s.
- **Title pages: not consistently worse.** A janky open came on both builds: R8 walk a's first and fourth, and main
  walk b's third. R8 walk b and main walk a had the same janky counts at every open.
- Sound: in these cycles and walks, every start on both builds chose the film's TrueHD 7.1 track. Over all of R8's
  Avatar starts, 1 of 10 took the 5.1 AC3 track (10 Dec), against 3 of 13 on main. That is a fault already in main
  (issue #135): Fire OS reports no HDMI sound formats for 1–2.5 s during the switch to 24 Hz, and a track picked
  inside that gap is AC3 or E-AC3 for the whole play.

### Not checked
- Live TV and Multiview were compared once (above), not again.
- How long the title page's first-open memory stays without a collection (each reading forces one; see above).
- A long session under heavy memory pressure, like the one in which Fire OS stopped 1.0.468. Not run on any build
  (the 20-minute run on main, under lighter pressure, is in "Release"), and not to be run toward another stop.

## Release (11 Dec)
Released on the owner's decision. A focused memory check of the existing captures found no reproducible playback or
memory regression:
- memory lower at Home, after play and at the end; the Java heap during play the same as main's;
- faster cold starts; playback, the buffer, picture subtitles as text, VsyncFix, FFmpeg and styled ASS all working;
- the one higher reading, the title page's first open, is temporary and comes without R8 too.

What stays uncertain about memory:
- Fire OS stopped FirePlayer once while it was in front: on 11 Dec, on a test build without R8 (1.0.468, the HDR10+
  jump change), after 52 minutes of jumps with the whole TV out of swap. FirePlayer's Java memory didn't grow there;
  its native and graphics memory and its own swap weren't measured, so what drove the stop isn't fully known.
- A 20-minute run on unchanged main (1.0.469) afterwards, with the same start and jumps and a reading every minute,
  showed no growth in FirePlayer's memory (with its swap) or in Fire OS's media processes, under its conditions.
- That run didn't test the HDR10+ change's decoder remakes: main flushes the decoder at a jump.
- It didn't reproduce the earlier severe pressure either. It started with more swap free (329 against 238 MiB), and
  Fire OS stopped 3 cached apps, against 26 down to oom_adj 500.
- R8 wasn't run that long. Long sessions under heavy memory pressure remain untested on any build.

Other limits:
- Live TV and Multiview were compared once.
- The AC3-at-start fault (issue #135) is in main and stays in this release.
- Crash traces and some log names need `retrace` with the build's `mapping.txt` (see "Names in the log").

Not in this release: the HDR10+ jump change (`claude/hdr10plus-seek-fix`, on hold), the Live TV frozen-picture
proposal (`claude/live-freeze-proposal`) and the pending auto sync changes.
