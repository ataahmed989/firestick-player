# Subtitle auto sync: research so far (4–6 December 2026)

FirePlayer lines up a downloaded OpenSubtitles file with the film. It matches either the film's own subtitle track, or the talking in the audio when the film has no subtitles of its own. The user's complaint is that this takes **5–6 minutes**. This folder holds everything tried and measured so far, for a reviewer who has the whole repository.

The code is in `app/src/main/java/app/fireplayer/subs/`:
- `AutoSync.kt`: the driver;
- `OffsetTracker.kt`: the decisions;
- `SyncMatcher.kt`: the matching.

The tests are in `app/src/test/java/app/fireplayer/subs/`. `FakeFilm.kt` makes simulated films; `SyncFlowTest.kt` has the flow tests.

## Files

| File | What it is |
|---|---|
| `BASELINE.md` | Iron Man: Armored Adventures S1 E3 on 1.0.399, with a downloaded file and no delay from an earlier episode. Weak matches only (r ≤ 0.19), guesses from +39 to +55 s, never sure, gave up after 6 min, 0 dropped frames. |
| `IMPL.md` | The implementer's running notes: the "backed" shortcut, each fix after review, and the final decision. |
| `TV-2026-12-04-blocked.md` | The first TV test of the shortcut. Blocked because the TV was off, so nothing was measured. |
| `REVIEWS.md` | Short summary of both review rounds' confirmed findings, the re-check, and the A/B decision. |
| `ab/ScratchAbTest.kt` | The A/B harness: same code, shortcut off (`backingMs = null` by reflection) vs on, identical FakeFilms and seeds. Not in the app's test suite. Copy it into `app/src/test/...` to run it against c50442c. |
| `ab/case1.txt` … `caseX.txt` | Its tables: 1 blurred films, 2 clear films, 3 wrong priors, 4 held-out bumpers, X an extra set. |
| `find-playback.md`, `verify-playback.md` | From the 4 December repository sweep: the playback findings and their check. Includes why E3 failed and what to log. |
| `logs/2026-12-04-ironman-s1e5-e6.log` | AutoSync lines from the TV test of 1.0.402 on S1 E5 and E6 (sanitized). |
| `logs/2026-12-06-embedded-pgs-film.log` | AutoSync lines from a film synced against its own English picture (PGS) subtitles (sanitized). |

## What was tried

1. **The "backed" shortcut** (1af03e4 → 122e8c4 → c50442c). When the last episode's synced delay was in use, a whole-window search near it, backed by two halves, was meant to make it sure sooner. Each of three reviews found a way it could become sure at a wrong delay. Made safe, it helped little.
2. **Measured A/B** (`ab/`). Shortcut off vs on, same code:
   - sooner in 2 of 24 blurred films, identical in all 74 clear films;
   - no wrong learns by the shortcut in 240 wrong-prior runs or 336 held-out runs.
3. **Removed** (7359668). It did not meet the keep rule: sooner in at least 4 of 24, mean at least 10 s better, never later, never wrong.

What stayed (released in 1.0.404):
- Check sync clears the last episode's delay;
- the `PRIOR_KEEP_MS` tweak reverted;
- "sync timing" log lines;
- a "gave up, by the numbers" line (e2649c6), with the share of talking heard, lines covered, best and runner-up r/z, whether the best sat at the search's edge, and how six frame-rate ratios scored.

## What was measured on the TV (Fire TV Stick 4K Max)

| Case | Result |
|---|---|
| S1 E3, no earlier delay, 1.0.399 | never sure, gave up after 6 min (BASELINE.md) |
| S1 E5, 1st and 2nd downloaded files | each gave up after 6 min. The give-up line: best +55 s at the edge of ±60 s, no frame-rate ratio stood out. Most likely files for another cut. |
| S1 E5, 3rd downloaded file | estimate at 151 s, sure at 213 s, +0.3 s, confirmed by later looks |
| S1 E6, last delay −0.4 s in use at once | the full search gave up. The prior's short look confirmed −0.5 s at 434 s; later checks put the truth near −0.25 s. |
| Film with its own English picture (PGS) track | sure at 117.7 s, +1.5 s, 23 lines. A wrong +46.5 s looked best for the first 45 s. |
| Playback in all of these | 0 dropped frames. Listening thread about 2–3.4% of one core; matching 117–417 ms per look. |

The user confirmed that the E5 (third file) and E6 subtitles looked in time.

## Why it is slow

| Case | Why |
|---|---|
| Wrong downloaded files | Each takes the full 6 minutes to give up, and the viewer must pick the next one by hand. |
| The right file, matched against audio | It needs about 30 s of talking and 12 lines at z ≥ 4.5 with a clear runner-up. The audio is heard at playing speed, from where the film is, so a cartoon or a music-heavy film takes minutes. |
| The film's own picture subtitles | There are no words to compare, only on/off times. They arrive only as the film plays them. |
| The film's own text subtitles | Today only their timing is used, not their words. |

## Targets, ideas and rules

All in `../IDEAS.md`:
- targets (Matched in about 30 s, synced within 1 min);
- ideas a–e, each with how to measure it;
- the rules any change must keep;
- facts for the reviewer.

The brief for a reviewer is `ASK.md`.
