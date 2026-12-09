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

## Stage 1b: short looks across a break, and line starts followed only where the overlap fits

Commit f1b8f91. Two more checks, on the paths that still let wrong delays through:
- the last episode's delay (`confirmPrior`) and the loose confirm (`looselyConfirmed`) wait while line starts contradict the delay, or while the talking since fits a delay 0.25–1 s away better (`freshBestOff`);
- line starts only move the overlap's delay where the overlap there is at least 80% as good (`overlapAllows`).

Fresh held-out seeds 2001–2016 (none used for tuning; parameters frozen before the run), 2,464 runs, base 33a19a5 → now:

| Group | Wrong "sure" | Synced (of runs) | Synced median | Time wrong in the map |
|---|---|---|---|---|
| no prior, all lingers (320) | 55 → 10 | 286 → 283 | 181 → 166 s | 15,630 → 6,586 s |
| right prior, all lingers (320) | 37 → 8 | 288 → 286 | 136 → 136 s | 12,089 → 5,851 s |
| bumpers 0.4–0.6 s (1,536) | 214 → 61 | 1,416 → 1,404 | 272 → 272 s | 138,989 → 111,882 s |
| wrong priors (288) | 32 → 9 | 279 → 279 | 166 → 166 s | 10,026 → 5,536 s |
| **all (2,464)** | **338 → 88** (−74%) | 2,269 → 2,252 (−0.7%) | same or sooner | 176,734 → 129,855 s |

Held-out clear films (no blur), no prior: 37 → 0. Tuning seeds 1–8: 38 → 29 over stage 1. Tables: `bench/stage1b-heldout-*.txt`. All 122 unit tests pass.

## Stage 1c: the check after learning, and every acceptance path counted

Commits ae85492, 288cc58. The bench now also counts a wrong MOVED / TUNED (a new delay put in force) and a wrong KEPT
(the delay in use called right). That showed the periodic check moving a right delay to the early one lines staying up
pull the overlap to, after learning had got it right. `check()` now goes by line starts as learning does
(`byLineStarts`), and line starts contradict a delay only when their own best is over 250 ms from it (closer, holding
looks kept a real 3 s change waiting 20 min in sparse talk: `OffsetTrackerTest` seed 4).

Fresh held-out seeds 3001–3016 (2,464 runs; nothing tuned on them), base 33a19a5 → now:

| | Base | Now |
|---|---|---|
| wrong LEARNED | 289 | **67** |
| wrong MOVED / TUNED | 258 | **7** |
| wrong KEPT | 299 | 115 |
| time wrong in the map | 171,059 s | **80,640 s** (−53%) |
| clear films, no prior: wrong LEARNED / MOVED / KEPT | 28 / 26 / 21 | **0 / 0 / 0** |
| synced (of 2,464) | 2,247 | 2,220 (−1.2%) |
| synced median | — | same in every group but lines staying up 0.9 s (+10–15 s) |

Tables: `bench/stage1c-heldout-*.txt`. All 122 subs unit tests pass.

## Remaining risks
- Bumpers with lines staying up 0.9 s: 41 wrong LEARNED of 768, and a KEPT judged across a bumper (114 wrong KEPT, as many as base where no lines linger): a check over a stretch holding both delays can call the old one right.
- Blurred films: 7 wrong LEARNED of 160 (line starts are too unclear to help).
- Real speech onsets may lag differently from FakeFilm's (`ONSET_LATE_MS` 100 ms). Needs the TV.
- `confirmGuess` / `polish` re-fit on a different measure (frame level) than the rAt that decides them.

## Stage 2: embedded text by shared words — measured, not built

`ReferenceBench` (12 talky + 12 sparse made-up episodes; a film track in another language; how far ahead it loads set
by `REF_AHEAD_S` / `REF_SPEED`), seconds from opening to synced, median (worst), wrong delays:

| Loading | Talky | Sparse | Wrong |
|---|---|---|---|
| 4× until 90 s ahead (the Max on 1080p) | 11 s (14) | 26 s (41) | 0 |
| 2× until 5 s ahead (the 4K PGS log) | 36 s (51) | 96 s (126) | 0 |

What holds the slow case up (`BENCH_VERBOSE=1`): the right delay is the overlap's best from about 46 s at r ≈ 0.94,
and it waits for 6 lines at z ≥ 4.5 and a second stretch. The lines arrive only as the film loads. Word anchors would
need as many lines (3 anchors in each of 2 stretches), only help a track in the downloaded file's own language, and the
interval match has no wrong delays to fix. So stage 2 would add stored text and code for no measured gain: **not
built**. The +46.5 s wrong lead in the PGS log is a picture track (no words). To revisit only if the TV shows text
tracks loading a few seconds ahead *and* in the downloaded file's language.

## TV plan (Max), stage 1 only
Screening, 1 run each, up to 90 s an attempt; final, 3 runs each of what passes. About 8 + 23 = **31 minutes at most**.
1. An episode after one already synced (the last episode's delay known): applied at once, never moved away from in 90 s.
2. A new show (no delay known), much talking: a delay in use within 90 s, right by Check sync, no change after it.
3. An episode whose lines stay up long after the talking (SDH-like): no change to an early delay.
Logged per run: Matched / Synced seconds, every LEARNED / MOVED / TUNED with its note, dropped frames, the cost line.

## TV screening result (6 Dec, build 1.0.407)
See `TV-2026-12-06-stage1.md`. No wrong change on any run. The film's own track: sure in 4.2 s. Talking only (Iron Man,
the one show here without its own tracks): never sure, the last episode's delay kept, an unsure −23.8 s never shown.
Scenarios 2 and 3 as planned (talking only, no delay known; lingering lines) had no title in this library: they stay
covered offline. Final runs not done: nothing in screening gave a sync on the talking path to repeat.

## Stage 3: other downloaded files on the same heard talking

`OtherFiles` holds up to 2 other files saved for this video (same language, most recently used first; none for a
4K film) and, after each look that leaves the file in use not sure (no delay found yet, listening to the talking, not
backed off for dropped frames), matches them against the same heard stretch. One is switched to only when:

- its look passes a stricter bar than a file in use gets (sure, z ≥ 4.5, r ≥ 0.2, runner-up ≤ 0.7 r) and the file in
  use fits at most 0.6 of its overlap on that stretch;
- where its lines start agrees (line-starts check as in stage 1, and the onset match over every shift in reach within
  300 ms);
- it does so twice at the same delay (±300 ms) with ≥ 10 s of talking heard after the first look's stretch (first TV
  run, build 408: counted as talking within each look, which stays flat once the 6-minute stretches slide, so it never
  switched; fixed, `slidingStretchesStillPickTheRightFile`; bench unchanged);
- no other file fits at another delay with over 0.7 of its overlap.

A file that never beats r 0.08 over 2 min of talking is ruled out and not looked at again. The player switches to the
picked file (its track is attached already, so no re-prepare) with a notice, and its delay goes in at once as a starting
delay, kept until the talking decides (as the last episode's is). A file switched away from isn't tried again this
session. Each look's cost is logged ("other files N × M ms"). When there's no other file to try (none saved, or all ruled out)
and the file in use has had 45 s of talking without being sure, auto sync asks once per file; the player then downloads
the best search result not saved yet, kept but not put on, and offers it: only after a search in this session (its
results), with at least 10 downloads left today (as the last download said), not for a 4K film, once per video per
session.

Bench (`OtherFilesTest`, 12-min films, wrong file in use; tuning seeds 1–8, held out 201–232 run once after the bars
were fixed; 101–124 were the first held-out set, where one all-wrong run picked a file, which led to the onset check, so
they are now a regression set):

| set | all wrong | right in use | right among wrong | lines that stay up |
|---|---|---|---|---|
| 1–8 | 0/32 picked | 0/32 | 24/32 picked, 0 wrong | 21/32, 0 wrong |
| 201–232 | 0/128 | 0/128 | 96/128 (126 syncable), 0 wrong file, 0 delay off; median 45 s after the right file alone would be sure | 89 picked, 0 wrong file, 1 at 310 ms early (seed 216, lines up 0.6 s) |
| 101–124 | 0/96 | | 68/96, 0 wrong | |

So a wrong file in use gives way to the right one at about 3 min of film where it used to take 6+ min to give up and
then a manual try of the next file.

## TV check, stage 3 (6 Dec, build 1.0.409)
Iron Man S1 E5 with E6's file in use: the right file found and switched to 1 min 51 s after, sure 2 min 46 s later at
−0.4 s; no wrong switch. Build 408 never switched (sliding-stretch bug, fixed in 409). See `TV-2026-12-06-stage3.md`.

Quiet fetch (1.0.410, E11 with E3's file in use): asked after 50 s of talking, E11's file fetched 7.6 s later; it never
fit (this episode's talking matches weakly, r ≈ 0.1 for both files), so nothing was switched. Fetch-try bug fixed in
e948e88.

## One-look delays and wrong files in use (`TentativeBench`)

Asked after E11 (a wrong file's −13.1 s from one look, kept after the give-up). Dev seeds 1–8, held out 401–432 (wrong
files) and 1001–1032 (`SyncSafetyBench`), the change frozen before the held-out runs.

- One-look delay left at the give-up, right file, held out: right in 74 of 95 runs where one was left; the prior it would
  go back to is right only when the last episode's delay was. Going back to the prior would lose more than it saves, so
  it stays (no change). For a wrong file, every delay is wrong, so it makes no difference which is shown.
- Found instead: a wrong file in use is sometimes called sure. Dev 9/96 runs; held out 5/384 (1.3 %): 2 by the last
  episode's delay borne out on 9–11 lines, 3 by two overlap looks (z 4.1–5.4). Once sure, the other files aren't tried.
- Change kept: sentence starts on one look and the overlap on another are mostly the same talking, so that pair now needs
  the talking since to bear it out too, like any second look. Dev wrong files 9 → 1; held-out wrong files 5 → 5 (didn't
  carry over). Right files, held out: wrong sures 24→22 (no prior), 21→20 (right prior), 119→111 (bumps), 27→27 (wrong
  priors); synced within the window 578→570, 576→571, 2781→2730, 549→549; medians the same, a few p75s +15 s.

### Line starts must agree before a sure by the overlap (kept)

A sure delay by the overlap is kept only when where line starts meet sentence starts best, over every shift in reach,
lies within 300 ms of it (too few line starts: passes). Not on the last episode's delay's short look (it cost 4 of 58
quick keeps on `aRightPriorIsKeptAsItIsByTheShortLook` for 3 of 768 bump runs) and not on the film's own track. Tuned
on seeds 1–8 and 401–432; frozen; held out on fresh seeds 3001–3032 and 601–664.

| held out 3001–3032 | wrong sures before → after | synced before → after | synced ≤ 60 s |
|---|---|---|---|
| all, no prior (640) | 12 → 3 | 572 → 554 | 0 → 0 |
| all, right prior (640) | 12 → 2 | 572 → 552 | 106 → 106 |
| blurred (320) | 11 → 2 | 252 → 234 | 0 → 0 |
| all bumps (3072) | 82 → 69 | 2673 → 2596 | 346 → 346 |
| wrong priors (576) | 19 → 17 | 546 → 535 | 16 → 16 |

Medians unchanged or better. Runs not synced keep the one-look delay in use, right in 127 of 134 where it was left
(hard files, `TentativeBench`, held out 601–664), so the cost is the badge staying at "confirming", not wrong subtitles.

Tried and dropped: a minimum of lines before the last episode's delay is kept (no fewer false sures overall; the quick
right-prior keep slowed from 90 to 151 s median on dev seeds).

### Still open: a wrong file in use called sure

Held out 601–664: 8 of 768 wrong-file runs (1.0 %), unchanged by either change: 4 by the same best over several looks,
2 by sentence starts then the overlap, 1 by the last episode's delay, 1 by the overlap. Those are the paths made for
talking that matches loosely (music under it); closing them costs right files where that's all there is. On the TV,
both wrong files tried (E6's on E5, E3's on E11) were never called sure. Left as is; the other files and a quiet fetch
still cover a wrong file while it's not sure.

## Branch review (7 Dec)

A code review of the branch against main: 7 important, 3 nits. Fixed:
- Quiet fetch used Find subtitles' results even from another video searched earlier (a film's results have no
  episode to filter by): only this video's now.
- It asked for another file while a delay was sure, or one look's delay waited for its confirmation: not then (unless
  that wait went on for twice the talking).
- Other files were looked at on the last episode's delay's looks, which have no fit of the file in use to set against
  theirs (the in-use share always passed): only on looks that matched the file in use.
- A switched-to file's delay could stay pending and start a later follow: cleared for every file followed.
- An auto switch to a file not yet in the player reloads it (as a download by hand does) and closed any open panel: the
  panel stays now. The reload stays (a side-loaded file needs one).
- Panel words for a switched file said "the last episode"; comment and orphaned docs in `OffsetTracker` corrected.
- Other files: no line starts to go by over a whole stretch can be far too many in fast talk: the latest 150 s then.

Measured and left: a clarity bar on the line-starts check (the review's suggestion) gave back every wrong sure the check
stops (seeds 1-8: bumps 14 -> 24); confirming steady delays moved by line starts changed no bench, and that path is where
most wrong files called sure came by, so it stays unconfirmed there (in use, not saved). Benches otherwise unchanged;
all unit tests pass.

## TV check of the review's fixes (1.0.411, 6 Dec)
Done on the Max (details: TV-2026-12-06-stage3.md). E5: wrong file switched for the right one 2 min 50 s in, with the
Subtitles panel open (it stayed open and followed). E12: asked after 49 s of talking with nothing sure or waiting, and
fetched E12's own result. E6 and E12: the right file never stood out, so nothing switched and nothing was called sure.
Not seen: a switch needing a reload ("These fit the talking"). Fixed after: the switch notice's wording (8380796).

## Subtitles like last episode's (7 Dec)

When the show's last episode watched had a downloaded file that auto sync lined up, and this episode has no subtitles
of its own in that language (and none downloaded in it), this episode's file of the same kind is found: the same release
group (also between dots, Addic7ed's way), uploader, or else source (`AutoSync.sourceOf`); exact season and episode, that
language, not machine translated. It goes first in Find subtitles ("Like last episode's") and, at the start, is asked
about (Settings > Defaults > Subtitles like last episode's: Ask, the default) or put on (Automatically), with last
episode's delay in at once; auto sync checks it as usual, other files stay the backup. Not with fewer than 2 downloads
left today, nor for 4K on a TV short of memory (`GlassLoad.heavy`). Asked once an episode.

Code: `LikeLast` (the rules), `SubtitleRanker.lastFirst`, `AutoSync.startWith(…, lastEpisode)`, `onSynced`,
`syncedStartMs`; in the player `checkLikeLast`, `askLikeLast`, `noteLikeLast`; `SettingsPanels.likeLastRow`.
Stored, backward compatible: the setting `like_last`; per profile in the records `likelast|tmdb:ID` (one tab-separated
line: season, episode, downloaded, synced, language, release, uploader, delay) and `likelastasked|tmdb:ID`
("season/episode"); `kept.tsv` gains an 8th column, the uploader (older versions read 7 and ignore it; tested).

Matching, tests first: 23 tuning cases (`LikeLastTest`). Held out, run once with the rule fixed: 15 of 16 (the miss: a
group between dots before the language); a second round written before that rule: 8 of 8. All 2,691 unit tests pass.

TV check (Max, 1.0.414, Iron Man S1; log: logs/2026-12-07-like-last-ironman.log):
- E5 (its WEBRip NF file synced before, −0.4 s): after 3 min, "kept for the show … lined up at −0.4 s".
- E13 (no subtitles inside, nothing saved): E13's WEBRip NF file found in 0.5 s by its source (the file has no group,
  and no uploader was on record), first in Find subtitles marked "Like last episode's", and asked. Untouched, the
  question went after 15 s; played on, it was asked again (fixed after). Put them on: downloaded and on about 3 s later,
  −0.4 s in at once ("the last episode's delay in use straight away").
- That file never fit this video (best −10.7 s or −46.4 s, z ≤ 3.3): auto sync stayed unsure, so E13 was kept as "not
  lined up" and the next episode is offered nothing. One download used.
- The Settings row: under Defaults, after Auto sync subtitles.

Fixed after the TV check (in the branch, not in 1.0.414): asked once an episode, not again when it's played on; the
source shown as the release writes it ("WEBRip NF", was "webrip nf"). Logs: no "…line up against: " with nothing
after it; an undecided quick look told every 15 s of film (was every look: 10 lines in 60 s on E5).

Left on the TV: 1.0.414 installed (data kept); E13's WEBRip NF file saved for it (E13 back to Off and to the start,
unwatched); Iron Man's like-last note "S1 E13, not lined up" (offers nothing). E5 put back at 0:04:22 (was 0:04:24); E10,
Daredevil S3 E1 and Korra S3 E2 resumed for a moment, Korra last at 9:34, so Continue Watching is as found. Log prune
list `~! ~1000/!`, kill-all, trim-caches; left on Glass Home; log stream, socat and tailscaled stopped.

### Korra S2: nothing asked or downloaded (7 Dec, 1.0.414)
The owner's own test was pruned from the log (256 KB buffer). Run again (log: logs/2026-12-07-like-last-korra.log):
S2 E2 with its downloaded WEB-DL file, lined up against the film's own "English": "S2 E2 kept for the show … lined up
at 0.0 s". Next episode, E3: no like-last line at all. As designed: Korra's remux has its own English subtitles in every
episode ("English" text, on by itself, "English SDH", and English pictures), and `LikeLast.wanted` looks only when the
film has none in the file's language. It said nothing because that check returned quietly; now it logs "like last
episode's: not looked for, the film has its own English subtitles" (once an episode, only after a downloaded file).

Sync with, also checked on E2: English → Auto lined up in 2 s, Auto → Audio only was listening within 1 s, back to
English in 2 s. Changing it doesn't pause anything.

Auto now takes the film's own text subtitles before its pictures (`ReferenceSync.order`, `ReferenceCues.choose`), SDH
included; pictures only when there's no text, or when the text is a weak match while pictures are a strong one (text for
something else). Auto's earlier pick of pictures isn't kept: ranked again, so text is taken. A track picked by hand is
kept as it was. Segments in the log: a delay of none reads "0:00:00+0.0 s" (was "0:00:000.0 s"). 2,694 unit tests pass.

TV check of test build 1.0.415 (run 402; log: logs/2026-12-07-like-last-korra-1.0.415.log): Korra S2 E4, fresh: "like
last episode's: not looked for, the film has its own English subtitles". S2 E2 with its file: "best first: English;
English SDH; English (pictures)" (pictures last, though they had 8 cues to the text's 4; 1.0.414 put them second).
Left on the TV: 1.0.415 installed (data kept), E2 resumed for a moment, E4 not kept (under 30 s); trim-caches, then
kill-all; left on Glass Home; log stream, socat and tailscaled stopped.

Released as 1.0.417 (PR #125).

### The owner's rules, after 1.0.417 (7 Dec)
- Looked for whenever the last episode watched last had a file from Find subtitles on (and auto sync lined it up), even
  when this episode has its own subtitles in that language, or had one downloaded before. Last time the film's own
  subtitles, or none: nothing.
- No limits: not the downloads left today, not 4K (Ask is there for who wants a say).
- Off unless turned on (`like_last` unset reads Off; a choice made before is kept).
- That very file downloaded for this episode before: its kept copy goes on, no download spent.

### TV check of 1.0.418 (7 Dec, run 405)
Log: `logs/2026-12-07-like-last-1.0.418.log`. The owner's TV has Ask (picked before, kept); Korra S2, every episode with
its own English.
- E4 after E3 watched with the film's own subtitles: nothing looked for, nothing said.
- E4 with downloaded files (BluRay TENEIGHTY, then WEB-DL Krissz5435): auto sync lined neither up (this stream's
  timing jumps about 32 s after 4 min; its own English (BD) fits), so E4 was kept as not lined up.
- E5 next: "not looked for, S2 E4's file wasn't lined up".
- E2 again, its kept WEB-DL file put back on by itself: lined up at −0.5 s, kept for the show.
- E3 next: looked for, "Civil Wars (1).PROPER.WEB-DL" (same source: WEB DL) first in Find subtitles, asked; Put
  them on downloaded it with −0.5 s in at once; auto sync bore it out after 48 s.
- Not on the TV: Automatically (the same put-on as Put them on) and the kept copy reused (rare: a kept file goes back
  on by itself when the episode is played again).
- Seen, not looked into: on E2 the speech heard ahead said about −36.5 s (unsure, not used) while the film's own
  subtitles kept −0.5 s.

Before the release, the unused `LikeLast.wanted` went, its two tests folded into `whyNot`'s. Released as 1.0.420
(PR #126); the PR's CI ran the whole unit suite.

## Sync audit (7 Dec): lining up by the words, like last episode's by pack and file type

Why Korra synced slowly against its own English subtitles: only their timing was compared (minutes of lines to be
sure), after waiting for 8 cues, with last episode's +6.4 s in use meanwhile. Now `LineWords` matches the downloaded
lines to a same-language text track word for word: 3 lines at one delay over 10 s (or 5 lines) are sure.
`LineWordsFlowTest` (made-up episodes, the film's track with SDH notes, speakers, splits and joins, ±250 ms timing):
talky episodes sure 1 s after the first line (worst 5 s) loading 4× until 90 s ahead, 11 s (worst 15 s) loading 2×
until 5 s ahead; sparse 2 s (8) and 17 s (34). Never sure on another episode's file, another language, or across a
break. Held-out `LineWordsHeldOutTest` 9 of 9 on its one run. Taken up while looking (no 8-cue wait), while a track
is learning, and while going by the talking; the talking can't drop a track whose words match (a first Check sync
included); Resync twice or Speech turns the words off.

Measured, not met (film seconds; the TV loads 30-40 s ahead with the Medium buffer, so wall time is about this less
that lead at best):

| Path | First delay (median / p75) | Sure (median / p75) |
|---|---|---|
| Film track by timing (other language, pictures), slow loading, talky | 36 / 51 (worst) | same |
| Same, sparse | 96 / 126 (worst) | same |
| Speech, no prior (`SyncSafetyBench` 1-6) | 121 / 151 | 166 / 227 |
| Speech, clear talking | 106 / 121 | 136 / 166 |

Tried: looking at the talking every 5 s of film while learning (not every 15 s): 5-30 s faster, wrong delays 5 → 14
of ~800 runs. Rejected. A wrong last-episode delay doesn't slow the film-track path (measured with `ReferenceBench` rows, taken out
again for the release: they asserted nothing).

Like last episode's: the file type is kept and compared; the very release (group and source) first, then group,
uploader, source; the same type breaks ties and qualifies alone. Last episode's delay goes in only for the same pack
(group or uploader), not for a hash match or a file alike only by source or type. Held-out `LikeLastHeldOut3Test`
6 of 6 on its one run.

Cleanup from the code audit: the once-a-second look copied every cue of every track to read a count (`mostCues` now);
word looks skip when no cue loaded since (`cuesLoaded`, replacing an unused version counter); the tracks are ranked
again only once a delay is found; one filter for usable tracks; an always-on flag, a never-read counter and an unused
overload gone. Left as they are (no cost): the panel's never-shown `detail` text, test-only hooks.

## TV check (8 Dec, 1.0.421): the words on Korra

Log: `logs/2026-12-08-words-korra-1.0.421.log`.

- **The words work on the TV.** With the film's English (BD) track (its timing alone only a weak match, r≈0.3), the
  words lined it up at once: 23 lines alike at +1.2 s, sure, 0.1 s after Sync with was set to it; back on Auto, the
  words came first again: 19 lines alike at +1.3 s, sure, under a second. The Russian track's timing says +1.3 s too;
  the timing on the English track (+2.4 s) was "not clearly better" and the words' delay stayed.
- **Timing alone is instant once the film has loaded a while**: a file picked 5 min into S2 E7 was sure in 0.5 s, one
  picked 50 s into S2 E8 in 0.3 s (the Russian track, strong).
- **"S2 E6" didn't line up because the stream isn't S2 E6**: its scenes and its own English track are Book 1's
  (S1 E6; S2 E7 and E8 are S1 E7 and E8). Two S2 E6 files fit neither the film's tracks (no line alike in minutes)
  nor the talking; auto sync rightly lined nothing up, and like-last then rightly didn't look for E7. The S1 files
  (Find subtitles, season 1) lined up at once. Like-last can't help on such a stream: it looks for the season shown.
- Added for next time: the words now say what they had when nothing was alike (the film's last line against the
  file's nearest), and once when they aren't tried and why (1.0.422).

## Button audit (8 Dec, after 1.0.424)

- **Check sync, Auto sync off/on, Sync with**: one gap found. On a track the words had lined up, the timing could still
  move the delay away from what the words say (the timing is the weaker of the two there). Now the words have the
  say on that track: a move or a first delay the timing finds is held as not sure while the words loaded lately say
  otherwise (`OffsetTracker.wordsSay`), and Check sync answers from those words first (`keptByWords`). A second
  press still goes by the speech. `ReferenceSyncTest`: kept by the words; the timing alone still moves it.
- **Sync with changed**: the badge's "Synced in" now times the new choice (it kept the first one's).
- **Labels**: a track label's own brackets and underscores go ("Russian (Korra-avatar)", not "Russian
  ([Korra-avatar])"); Sync with reads "Auto · English (BD)", "English (BD) · strong"; a downloaded row no longer takes
  the end of a title ("Episode 07 - The Aftermath") for a release group. `TrackNamesTest`.
- **Audio only, first look** (`SyncSafetyBench` 1-6 unchanged: matched 121/151 s, synced 166/227 s): on clear talky
  episodes the overlap alone is sure at 60-90 s of film, yet the delay goes in at 106-121 s; on sparse ones 12 lines
  is what holds it (z above 5 from 45-90 s with 5-11 lines). Which of the tracker's checks after the overlap costs
  the 30-45 s is next, with a held-out set before any rule changes.

## After 1.0.426: the words have the last say; a file that doesn't fit says so (8 Dec)

- **Last episode's delay in, then checked by the best there is.** Auto sync with last episode's delay in still looks
  for the film's own subtitles first, and a text track in the file's language lines it up by the words within
  seconds. Two gaps closed: once another track's timing (or the talking) had borne the delay out, the words were no
  longer tried; and where the words' own track was already in use by its timing, the words only stopped further moves,
  without putting their delay in. Now the words are tried now and then in every mode until they've had their say,
  re-line it up when the delay in use is more than 0.3 s from theirs, and else count as a check that bears it out.
  Bench (`SyncSafetyBench` prior group, seeds 1-6): wrong last-episode delays on the talking alone, 0 wrong sure of
  108, synced median 166 s of film, as with none.
- **A file that clearly isn't for this video** (`LineWords.fit`): with the film's own text track in the file's
  language, over 40 of its lines worth telling apart and 4 minutes of film, at most 2 (or a tenth) alike at any one
  delay within 10 minutes: other talk. Told after two such looks a minute of film apart: "Doesn't fit" (red) on Auto
  sync subtitles with why under it, "Doesn't fit" beside the file in Subtitles, and once over the film "These
  subtitles don't seem to match this video". `MisfitTest` 8 of 8 as first written (no numbers changed);
  held-out `MisfitHeldOutTest` 9 of 9 on its one run (English-like talk, the film's own file 70-100% alike, other
  episodes, the episode before past its recap, another show: 1-2 alike).

## Doesn't fit: lines in other words count, other languages aren't judged (8 Dec)

- **TV (1.0.427, Korra Book 1 ch. 9).** The Book 2 ch. 9 file: 1 of 57, then 1 of 78 lines alike: "Doesn't fit" about
  5 minutes after it was picked (the Subtitles list, the red badge, the note, the notice). The right file: last
  episode's +6.4 s in at once, 103 of 105 lines alike, the words' −0.1 s (23 lines) sure in 0.5 s.
- **Looks.** The note under Auto sync subtitles is white; the Subtitles pill (and the More row's Subtitles) shows an
  error mark while the file doesn't fit: a disc with its "!" cut out, in the problem badge's red (darker on the
  focused pill, as the badge is on a focused row).
- **Not strict** (`LineWords.akin`, only for telling whether a file fits): the same line in other words counts. Words
  weigh by how few of the file's lines have them (ln((lines + 1) / (lines with it + 1))); two lines are akin when the
  words both have weigh 2.5 or more and 0.4 of both lines' words. "Doesn't fit" only with few alike *and* few akin at
  any one delay.
- **Never another language.** Only the film's tracks in the file's language were ever looked at; now a track whose 15
  commonest words aren't 70% in the file reads as another language (a mislabelled track or file), and lines mostly in
  scripts written without spaces (Chinese, Japanese, Thai...) aren't judged either: "not told", and no more looks.
- **Tests.** `MisfitTest` 11 of 11 (new: the film's talk with half its words others fits, another episode's in other
  words doesn't, a script without spaces isn't judged; another language now isn't judged; its made-up second
  language got its own vowels: built from the first one's syllables it shared their commonest words, as no real
  language does). Held-out `MisfitLooseHeldOutTest` 13 of 13 on its one run: half or two thirds of the words others
  fit (L3 by 66 akin), other episodes 2-3 akin, a Spanish file, Spanish against Portuguese, Japanese: not told.
  `MisfitHeldOutTest` still 9 of 9. A look on a busy wrong file: 59 ms (desktop JVM); looks stop once told.
- **Known limit, left as is:** a file whose first minutes are alike (the episode before's last scene played again at
  the start) can read as fitting at the first look, and looks stop there. Telling it would make the rule stricter.

## TV check (8 Dec, 1.0.428): the mark, and Arabic against the film's English

- **Doesn't fit.** Korra's Book 1 ch. 11 copy (listed as S2 E11), the S02E11 BluRay English file picked: look 1 at
  3 min 50 s, 0 of the film's 52 lines alike, 1 akin; look 2, 0 of 65, 1 akin: "Doesn't fit" 4 min 43 s after the
  pick. The Subtitles pill: "English" with the mark, soft red, the darker red while focused; the More row's Subtitles
  the same; the note white under the red "Doesn't fit" badge; "Doesn't fit" beside the file in Subtitles.
- **Arabic** (the best match, S01E11-E12 HDTV XviD, 20 minutes in): "made for a different cut" said at once (the file
  is the two-part finale as aired). Auto sync with Auto chose English (BD) (strong, r=0.55; Russian r=0.77): +13.9 s,
  first delay and sure 4.4 s after the pick ("sure on two stretches at once"). Not judged for fit (no Arabic track in
  the film); the words found nothing alike in English, as they can't.

## Downloaded subtitles: one look wherever they're listed (8 Dec)

- "Doesn't fit" is the same red badge in all three windows: Subtitle delay (Auto sync subtitles), Subtitles (beside the
  file on, in place of its release group), Find subtitles (Downloaded before, the file in use). It was plain text in
  the Subtitles list (blue while on).
- Downloaded before's notes are laid out as a search result's: how it stands ("In use", "Used today"), then the facts
  (its language) under it.
- The notice over the film is worded as the badge, with what to do, as the different-cut one: "These subtitles don't
  seem to fit this video. Try another one in Find subtitles." (5 s); the note under Auto sync ends the same way.
- "Matched on TMDB: …" ends with a full stop, as the window's other notes do.
- The release group beside a downloaded file in Subtitles is read as a source's is (`Words.group`): a file named for
  two episodes ("…S01E11-E12.HDTV.XviD") showed "E12.HDTV.XviD", the text after its last dash; it now shows
  "Downloaded". The end of an episode range ("-E12") isn't taken for a group anywhere.
- TV check (1.0.429, Korra's Book 1 E11 copy with Book 2's E11 English file on): the red badge beside it in Subtitles and in Downloaded
  before (two-line notes "In use" / "English"), the notice 2 min 17 s after the pick, "Matched on TMDB: The Legend of
  Korra (2012)."

## Bumpers and Rechecking (8 Dec)

The owner: a downloaded file lined up by the film's own subtitles in its language goes out after a long bumper where an
ad would go (the file is for the cut without them), played through or after a skip past a couple; Rechecking seemed to
get stuck.

Measured first (`BumperBench`, `BUMPER_BENCH=1`): made-up episodes with bumpers of 12 s to 2½ min spliced in where the
ads went, the file made for the cut without them, against the film's own subtitles in the file's language (words), in
another language (their timing only), and with a clip of the episode in the longer bumpers ("coming up"). Before: after
a skip past two bumpers 5 of 20 never right within 3 min; Rechecking up to 362 s (it only went at 6 min); played
through, right up to 109 s after the bumper ended; 29-41 lines played at a wrong delay on the timing alone.

Fixed:
- **The words follow along** (`OffsetTracker.followWords`): on a file lined up by the words, the film's lines loaded
  in the last 45 s are matched as they load. Sure of another delay: put in at once, from where the film stops fitting
  the delay before (never before the last line the words found at it). After a skip, sure of the delay in use: the
  check ends. Bumpers add up, so the words look 10 min either way of the delay in use (was 3).
- **Check sync** on such a file goes by the film's lines from 20 s before where it was pressed to 60 s after (kept,
  or the right delay put in at once), then by those loaded lately.
- **A skip's reach.** After a skip onto film not heard, the film's own subtitles' timing looks 10 min either way until
  it finds the delay there: two long bumpers skipped put it out of the 3 minutes' reach.
- **Where a skipped stretch changes.** The change found after a skip past film never heard leaves that stretch open,
  placed once it's heard, as the change before it was. Placing it needs both sides borne out: on the film's own
  subtitles, 3 lines and 5 s of talking, and the delay must stand out among all in reach (r ≥ 0.3, z ≥ 3): lines
  running nearly back to back overlap well at many delays. (Not on the talking: kept as tuned.)
- **Stretches with no line** (the film's own subtitles only): one of 8 s or more that ends 5 s or more after the file's
  next line would have started is a bumper: looked at at once, and the delays it implies (the film's first or second
  line after it is the file's next line or the one after) are tried first.
- **Rechecking always ends.** After a skip, when nothing keeps or moves the delay within 2 min (was 6), the badge goes
  back, checked in the loop as well (it was only checked when a look decided something); when the source changes
  mid-check (another track, or the talking), the old check's badge goes. Check sync's own Rechecking goes after 3 min
  with "Nothing found to change here." The looks carry on either way.

After (tuning seeds 1-10, 20 episodes each; `docs/next/subsync/bench/bumpers-tuning.txt`):

| | words | timing only | with clips |
|---|---|---|---|
| played through: right after the bumper ends | median −66 s, worst −33 s (before it ends) | median −48 s, worst 33 s | worst −26 s |
| skip past two bumpers: right after | median 5 s, worst 15 s | median 15 s, worst 30 s | worst 15 s |
| Rechecking after that skip | median 2 s, worst 12 s | median 12 s, worst 27 s | |
| back before a bumper: right after | median 6 s, worst 12 s | median 20 s, worst 30 s | |
| Check sync just after a bumper | 0 s | 0 s | |
| never right within 3 min | 0 | 0 (was 4) | 0 |
| lines played at a wrong delay | 2 | 3 (was 29-41) | 5 |

Held out, run once (seeds 101-110; clips 201-210): words through worst −33 s, skip worst 10 s, Rechecking 7 s, 0 lines
wrong; timing only through worst −9 s, skip worst 45 s, Rechecking 42 s, 1 line wrong; clips through −21 s, skip 16 s.
`BumperTest` (seeds 301-324, not tuned on): 3 of 3. The talking's path is unchanged (`SyncSafetyBench`'s cases don't
reach any of it).

## Download limit (8 Dec)

The count of downloads left that OpenSubtitles sends back with each download isn't what it allows: it said none were
left while downloads still worked. It's no longer shown in Find subtitles nor gone by (fetching another file to check
against stopped below 10 left). Only a download the site refuses stops one, with what the site said (and "Signing in to
OpenSubtitles failed, so the smaller limit applies." when that's why). An error never carries the file's link.

## Like last episode's: why it didn't ask or download (8 Dec)

- It was only looked for when auto sync had lined last episode's file up. A file auto sync never lined up (a bumper put
  it out and it stayed unsure, auto sync off, a file that doesn't fit) left the next episode with nothing, said only
  in the log. Now any downloaded file last on is enough, as the owner asked; last episode's delay goes in at once only
  when auto sync lined it up and the new file is of the same pack (`LikeLast.startDelay`); else it's found afresh.
  Either way auto sync checks it as the film plays, by the words first where the film has its own subtitles in the
  file's language.
- Every stop is said in the log once an episode: Off in Settings, no OpenSubtitles key, this episode's TMDB match not
  sure, subtitles chosen already, the question not shown (another window stayed up).
- A download that fails says why over the film ("Couldn't download subtitles like last episode's: …"), not only in
  the log.
- Tests: `LikeLastTest` (looked for after a downloaded file lined up or not; last episode's delay only from one lined
  up and of the same pack).

## Auto sync review (8 Dec): every way a badge or a check could stay

An independent read of `AutoSync` for states that never end, found and fixed:
- **Check sync in one episode counted as the second press in the next** (`lastResyncAt` outlived the file): a single
  press in the next episode within 10 minutes turned the words off and let the talking decide. Now each file starts
  with its own first press.
- **Listening stopped with delays known** (the sound couldn't be decoded, say an ad encoded otherwise, or the tracker
  failed): a skip's or Check sync's "Rechecking" stayed, and nothing listened for the rest of the film. Now the badge
  goes back with why; with delays known, the film's own subtitles take over if they can, else listening goes on with
  what was found in use (another kind of sound gets a decoder of its own), so later breaks are still put right.
- **A skip's badge** also ends on the main thread a little after 2 minutes, whatever the listening does (it could be
  backing off while frames drop).
- **Check sync's look afresh** (nothing lined up yet) that found nothing in minutes went on looking with "Rechecking"
  up all along: now it says it's still looking.
- **Check sync pressed where an earlier skip landed** was taken for that skip's check (its 3-minute end didn't apply).
- **Sync with changed while the file's lines were still being read**: the read was dropped and syncing never started.
  Now they're read again first.
- **A track chosen for the show that this episode doesn't have**: ranking fell back to the best track, but the words
  still only looked at the chosen one, so last episode's delay was checked by timing only. Now the words go by this
  episode's own text tracks.
- **Another file to check against** was asked for once a sitting; now once a film.
- **A Check sync request for a job just started** could be dropped by the job before it (now kept for its own job).

## Audio only: where its time goes (8 Dec)

Profiled on `SyncSafetyBench`'s films (seeds 1-6, talky and sparse, clear and blurred talking, no prior; film seconds,
medians): 30 s of talking heard by 53 s; the first look at 60 s; the first delay (matched) at 121 s; synced at 166 s.
Clear talky films: matched at 75 s, synced at 90-121 s; clear sparse: 121 s and 151-166 s; blurred talking (a third
missed): 75-333 s, some never. Before matching, 249 of 300 looks were simply not sure yet: the time goes on hearing
enough talking to be sure, not on waiting for a look (the first comes within 7 s of the talking needed) or on the
checks after a match. Looking more often was tried before (every 5 s: 5-30 s sooner, wrong delays 5 → 14 of ~800) and
rejected; nothing here was changed. On the TV the sound is heard ahead of the picture by what the buffer has loaded
(37 s on the Max with the Medium buffer), so wall time is about that much less than film time: clear talking matched
in ~40 s and synced in ~55-85 s, sparse talking ~85 s and ~2 min.

## TV check (8 Dec, 1.0.431): like last episode's, skips, Check sync

Log: `logs/2026-12-08-x-men-1.0.431.log`.
- **Legion of Super Heroes S1 E8** (like last episode's: Automatically): "looking for one like Legion Of Super Heroes -
  S01e07 - Brain Drain by Anonymous", then "none of the 3 results is of the same kind". That name has no group and no
  source, the uploader is anonymous (no uploader), so only the file type was left, and neither last time's name nor
  the results' said one: a type not said was no likeness. On OpenSubtitles they're SRTs, so now a file whose name
  doesn't say its type is taken for an SRT (`LikeLast.pick`); the owner's rule is the same file type or the same
  pack. Its delay still only goes with the same pack (group or uploader). When none is of the same kind the log now
  says what kept each out (`LikeLast.whyNone`: last time's type and uploader; each result's type, uploader, episode or
  language).
  - Held out, written before the rule (`LikeLastHeldOut4Test`): 5 of 5 (two files for this episode not saying their
    type after an SRT; an older record with no type; one not saying beside an .ass; after an .ass, none; the pack not
    saying, picked by its group with the delay).
  - Four older held-out cases (H5, H6, R3, R6), written when a type not said was no likeness, now pick this episode's
    file by its type alone, without last episode's delay; what they were about (nothing of the pack, a title's word
    taken for a group, last episode's own file) is checked by how it was picked. The tuning set's five "nothing to go
    by" checks are the same now.
- **X-Men: Evolution S1 E2** (after E1 with a CRFW file): the same group's file found 0.6 s into the look (2 s after
  the episode began), downloaded and on with last episode's delay (0.0 s) 2.8 s into it; borne out by the words against the film's English text
  track 6.5 s after it was chosen; the record moved on to E2. Twelve skips of 10 s within heard film: kept, no badge
  stuck. Check sync at 14:58: kept by the words at once ("In sync now").
- The listening cost over 5 minutes: 6% of one core, matching 143 ms a look (worst 238 ms), nothing dropped.
- The TV connection timed out after this (the tunnel's limit); the Subtitle delay window may have been left open.

## TV check (8 Dec, 1.0.432): Legion, like last episode's by file type

Log: `logs/2026-12-08-legion-1.0.432.log`. The first Legion try (1.0.431) had played a wrong copy of E8 (a 4 GB file
of a Supergirl film, the owner said); E1 and E2 here played the right ones (about 900 MB, 22 minutes), borne out by
the film's own English subtitles matching the downloaded files word for word.
- **Like last episode's, Automatically:** E1 (after E7's file by Anonymous) and E2 (after E1's): this episode's SRT
  found by its type, downloaded and on, 2 s after the look began.
- **E1, the film's English text track:** lined up by the words at −0.6 s 2.3 s after the file was chosen. The file's
  timing changes along the film (ad breaks cut otherwise): −2.4 s from 2:21, −1.9 s from 3:42, −2.6 s from 7:07,
  −4.6 s from 8:39, most found by the film's subtitles read ahead before the playhead got there. Thirty quick 10 s
  skips (to 9:17): no badge stuck. Check sync at 10:40: kept by the words (11 lines alike) at once.
- **E2, Sync with: Speech (set by the owner):** lined up by the talking at −3.1 s 55 s after the file was chosen,
  sure on that look (the audio-only targets: matched within 45-60 s, synced within 2 minutes).
- Found and fixed after: a file whose name says nothing of how it's timed ("Legion of Super Heroes - S01 E01 - Man of
  Tomorrow") took the show's start delay from another such file (E1 started at E7's −5.2 s till the words put it
  right): such a file now starts without it (`AutoSync.startSource`), as like last episode's carries a delay only
  with the same group or uploader. And Check sync's row kept saying "Adjusted now" for a change made before it was
  pressed when its own check kept the delay; it now says "In sync now".

## Resource audit (9 Dec, 1.0.436): what auto sync runs and keeps

Stable commit: `fada86f` on `claude/gallant-faraday-cpdxff` (TV test build 1.0.436, run 48194402636; 2766 unit tests
pass). Baseline: 1.0.435 (main `34279b3`). Both on the same Max and TV, The Odyssey (2026): 4K Dolby Vision 8 with
HDR10+, DTS 5.1, 45 embedded subtitle tracks, 97.9 GB, about 74 Mb/s. Log: `logs/2026-12-09-odyssey-audit-1.0.436.log`.
- **No downloaded subtitles (the film's own or none on):** nothing is read, copied or kept now. The film's subtitles
  aren't read as it loads (`EmbeddedCues.collect`), its sound isn't copied ahead, and the listening thread waits till
  woken (`IdleWait`) instead of waking every 500 ms. When a downloaded file goes off, everything is let go: the cues,
  the words, what was heard (`SpeechTimeline.release`) and the trackers.
  - Measured: embedded English on from the start, there's no listening thread at all. After switching off a synced
    file, "let go of 5414 cues" and "let go of all heard of the film (5 min)" were logged within 2 s. Over 86 s the
    thread then used 0.00% of a core with 0 wake-ups. 1.0.435: 0.03% with 1.86 wake-ups a second, and it kept the
    sound copied ahead (up to 4 MB) plus every track's cues and words.
  - The film's subtitles are still read while a downloaded file may come on (`AutoSync.expectFile`, up to 2 min):
    like last episode's looking, Find subtitles open, or a download running. So those files still line up at once.
- **Downloaded file on:** words are kept only for the film's text tracks in the file's language (the only ones ever
  matched word for word). The cue timings are kept in two sorted arrays, not a tree map. For a full film (45 tracks ×
  2100 cues) the store is 3.7 MB instead of 20.9 MB (JVM measure).
  - The words follow now looks again only when its own track has new lines.
- **Light once synced:** lined up by the words, borne out by the talking, with nothing to fine-tune. The talking then
  checks the delay every 5 min as the film plays, instead of decoding the sound a second time ahead, all along
  (`checkAheadAllAlong`). The words keep following the delay; nothing else changes.
- **The Odyssey, downloaded English picked mid-film from the Subtitles window:**
  - Lined up by the words, sure, 24 s after the pick (target 30–60 s). 1.0.435 did it at once, because it had kept
    the cues from the start.
  - The talking agreed 3 min 51 s after the pick; light from then.
  - The 5 min check agreed (−0.1 s against 0.0 s in use).
- **Cost:**
  - Listening thread over 5 min once light: 4.31% of a core, no sound decoded ahead. 1.0.435 synced: 7.34–7.56%,
    of it 6.7–6.8% decoding DTS ahead.
  - Whole player: 70.7% against 65.8–70.3%.
  - Memory once synced (the app's own 10 s lines): Java 180–184 MB against 177–189 MB, PSS 258–261 MB against
    248–260 MB. The film buffer is 112 MiB in both.
- **Dropped frames:** none in either build except in the five 10 s windows where I ran `dumpsys meminfo`. That forces
  an explicit collection in the app (about 0.2 s) and dropped 1–2 frames each time. A controlled run at 19:47:37
  showed it. Read memory from the app's own diag line instead.
- Trade-off: a file picked mid-film for the first time from the Subtitles window (not through Find subtitles) lines
  up from the film's subtitles loaded after the pick (24 s here), not at once. A file with a saved or hand-set delay
  starts with it, as before.

## Next exact step
Nothing open from the TV for auto sync. The two fixes after 1.0.432 (`SyncFlowTest`) and the resource audit
(`fada86f`) go with the next release, when the owner says.
