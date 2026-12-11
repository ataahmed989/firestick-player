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
(pending)
