# R8 experiment: minify and resource shrinking (11 Dec)

**Status: an experiment on branch `claude/r8-experiment` (4b647a0, test build 1.0.466), from `main` at d85c797 (release
1.0.464). Not merged. It follows the audit in `docs/next/r8-audit-2026-12-10.md`, which is on `claude/memory-cleanup`
(574ff00), not on main.**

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

The jump run on the same copy is in `docs/next/hdr/hdr10plus-after-seek.md`:
- Sound was +0 ms at every jump. 2 frames were dropped. There was one HEVC decoder.
- RSS went from 108 MB to 93 MB and swap from 45.5 MB to 46.9 MB.
- The buffer budget was 59.8–85.0 MB, within what 1.0.464 used that evening (57.5–112 MB across its films).
- The baseline's HDR10+ problem is still there, as expected: `FULL` on every frame after the quick jumps.

Over the whole session, Android stopped 8 background apps for memory. It never stopped FirePlayer.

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
  - 8 lines ended unread right after film starts and jumps, against 1 on 1.0.464.
  - The positions weren't matched, so this difference needs a controlled A/B before it counts either way.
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

To turn them back, run `retrace` with this build's `mapping.txt`, from the CI artifact `FirePlayer-466-r8`.

### Not checked
- **Glass Home's Continue Watching row.** On both builds, only Glass Home's apps row is on its first screen.
  - `ContinueProvider` starts with the app, and the app would crash at start if R8 had broken it. It logs only
    failures, and it logged none.
  - Glass Home actually reading it wasn't seen.
- **The ML Kit difference above.** Whether it is real isn't known.
- **Title-page jank.** There was only one walk per build.
- **A second walk on 1.0.464.** The TV won't take an older versionCode over a newer one without an uninstall.
