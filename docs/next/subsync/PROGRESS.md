# Auto sync: progress and checkpoint

Branch `claude/blissful-mayer-2nf8z9`. The external review used 33a19a5; this work starts from 33a19a5 (no code changes between).
Nothing here is released. Pushing this branch builds nothing: `build.yml` runs on main, on pull requests and by hand only.

## Bottlenecks and risks (from the code and the logs)

| What | Evidence | Effect |
|---|---|---|
| A confident estimate needs 30 s of talking and 12 lines at z ≥ 4.5, heard at playing speed | `SyncMatcher.MIN_SPEECH_MS`, `MIN_LINES`; S1 E5 right file 151 s / 213 s | the main reason audio sync takes 2–4 min |
| Wrong downloaded file: 6 min to give up, then it starts learning again | `LEARN_MAX_MS`; `learnAgain()`; E5 two wrong files | 12+ min before the right file is even tried |
| Lines that stay up after the talking pull the overlap's best early, while it reports "sure" | FakeFilm bench: 26 wrong "sure" in 268 runs, all 0.4–0.9 s early | wrong delay saved and carried to the next episode |
| Embedded PGS: only cue times, read as loaded; a wrong +46.5 s looked best for 45 s | PGS log | 117.7 s to sure |
| Audio cross-check during reference matching: ring full, 122 s of sound let go, 182 pieces dropped | PGS log cost line | wasted decode work; the safeguard stays, the queue doesn't grow |

Already in place: listening ahead (`AheadAudio`, `SpeechAhead`); embedded cue timing collected as loaded (`EmbeddedCues`); `ReferenceCues` keeps intervals only (text only filters out sound notes).

## Ideas a–e

| Idea | Exists | Missing | Verdict |
|---|---|---|---|
| a. separate audio read-ahead | listening ahead on the player's own loaded data | a second connection | defer: no evidence that loading is the limit; it would add bytes (interleaved video) and requests |
| b. listen where talk is dense | nothing | choosing stretches | later (stage 4): far stretches can't prove the opening delay, and cuts change it |
| c. embedded text by shared words | text is read, then dropped | bounded word anchors | stage 2: the biggest expected gain for SRT/ASS tracks |
| d. PGS read-ahead | timing is read as loaded | measure the real lead first | measure only; no new OCR |
| e. several downloaded files | one at a time | up to 3 cached files on one timeline | stage 3 |

## Plan

1. **Stage 1, wrong "sure" (this commit).** Line starts check every sure overlap look while learning.
2. **Stage 2.** Embedded text tracks: match on shared distinctive words, two separate stretches, abstain when too few.
3. **Stage 3.** Up to 3 cached downloaded files tried on the same heard timeline.
4. **Stage 4.** Measure what is still slow before anything else.

## Stage 1: line starts check the overlap

`OffsetTracker.byLineStarts`, applied to the sure-overlap path and the steady path in `learnCheck`. Within ±1.2 s of the overlap's best:
- line starts that stand out clearly, more than 250 ms away, put it right;
- line starts that meet the talking at the overlap's delay under 75% as often as at their best close by: not borne out yet;
- otherwise (they agree, or are too few): unchanged.

It only moves a delay within ±1.2 s of one the search found. It never adds a place to look.

Measured with `SyncSafetyBench` (set `SYNC_BENCH=1`; tables in `bench/`). Commit d460cc3.

| Set | Runs | Wrong "sure" before → after | Synced median before → after |
|---|---|---|---|
| tuning seeds 1–2 | 268 | 26 → 6 | about the same |
| held-out seeds 1001–1016 | 2,144 | **342 → 129** (−62%) | the same or sooner in every group |

Held-out detail (base → new), from `bench/stage1-heldout-*.txt`:

| Group | Wrong "sure" | Synced (of runs) | Mean error | Synced median |
|---|---|---|---|---|
| no prior, all lingers (320) | 46 → 8 | 297 → 290 | −106 → −40 ms | 181 → 166 s |
| right prior, all lingers (320) | 34 → 7 | 296 → 290 | −82 → −30 ms | 136 → 126 s |
| lines up 600 ms, no prior (64) | 18 → 0 | 62 → 56 | −139 → −9 ms | 212 → 181 s |
| bumpers 0.4–0.6 s (1,536) | 210 → 99 | 1,435 → 1,414 | −102 → −54 ms | 257 → 242 s |
| wrong priors 0.3 s–30 s and 0 (288) | 52 → 15 | 272 → 271 | −141 → −78 ms | 151 → 151 s |
| no lingering, no prior (64) | 0 → 1 | 63 → 63 | −30 → −35 ms | 166 → 166 s |

Not zero: 129 wrong "sure" remain in 2,144 runs. Most are bumpers learned across the break (the delay from before it) and very blurred films with lines staying up. One film without lingering lines (seed 1004, blurred, sparse) newly goes wrong at +0.7 s: a regression to look at in stage 1b. Fewer runs reach Synced in 10 minutes (about 1–2% fewer): the price of holding looks that line starts don't bear out.

Speed is unchanged: this stage is about wrong delays, not time.

Unit tests: all 121 in `app.fireplayer.subs` pass, plus `SyncFlowTest.linesStayingUpAfterTheTalkingAreNotLearnedEarly` (fails on 33a19a5, passes now). Bench on held-out seeds: TV not used yet.

A tie-break tried for the last episode's delay (`startsAllow`) was **reverted**: it kept a prior 0.5 s off on a few lines (SyncFlowTest caught it).

## Remaining risks
- Bumpers: the delay from before a break learned on talking after it (99 of 1,536 runs).
- Real speech onsets may lag differently from FakeFilm's: line starts use the existing `ONSET_LATE_MS` (100 ms), measured on real films earlier. Needs the TV.
- The guess path's re-fit (`confirmGuess`) uses a different measure (frame level) than the rAt that decides it: ±100 ms scatter.

## Next exact step
Stage 1b: the wrong learns across bumpers (`learnCheck` with `LEARN_RECENT_MS`, `fitsLatest`) and seed 1004. Re-run:
`SYNC_BENCH=1 SYNC_BENCH_SEEDS=1-2 ./gradlew --offline testDebugUnitTest --tests app.fireplayer.subs.SyncSafetyBench`
Then stage 2 (embedded text). No TV session until stage 2 passes offline.
