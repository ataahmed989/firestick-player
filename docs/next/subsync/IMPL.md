# Faster subtitle auto-sync: notes

## Logs
- Only one real sync run on file: plus/log1.txt (Plus, a film, 25 Nov). subsync/stream.log has no AutoSync lines yet.
- Timeline (wall clock, film 1:31:23 on, delay in use -25.6 s was right all along):
  - 01:25:12 listening ahead starts, but "heard to" is only ~3 s ahead of playing: on the Plus listening is real time.
  - 01:26:17..01:27:12 quick look every 5 s: undecided (onsets 9-22, hits 1-3 where 4-5 needed, z 1.2-3.4) until its 120 s limit.
  - 01:26:29 first search (talk=31 s, lines=9): best -45.5 s (wrong) z=4.6; lines < 12 so not sure.
  - 01:26:44 / 01:26:57 / 01:27:44: wrong bests (-45.5 s, -187 s), z 3.1-4.4, runner-up 0.94-0.96 of best.
  - 01:27:59 (166 s in; talk=62 s lines=17): best = -25.71 s = the delay in use, z=3.3, runner-up 0.99 -> not sure.
  - 01:28:29 z=3.7; 01:28:59 z=4.4 runner-up 0.80; still not sure (z < 4.5).
  - 01:29:16 (244 s): sure=true z=4.8 talk=81 s lines=27 -> "sure once"; 01:29:28 (256 s) kept.
- What held it: z >= 4.5 and runner-up <= 0.8 r among 3601 shifts; talk >= 30 s; lines >= 12; then 5 s of fresh talking, looked at on a 15 s grid.

## Where the time goes (code)
- Listening ahead is as fast as the film loads; with little loaded ahead (Plus) evidence comes in real time.
- Looks while learning: every 15 s of film (FULL_STEP_MS); confirmation of "sure once" waits for the next grid look.
- The last episode's delay (priorMs) was only tried by a short look (10 s talk z>=2.5, then 6 s fresh z>=2.5). In blurred talking that rarely stands out; the full search then ignored the prior altogether.
- toSpeech() (the film's own subtitles failing with nothing found) rebuilt the tracker without the prior.
- Baseline (FakeFilm, noise 0.2/0.3, 30% lines missed, prior right): learned after median 257 s with prior vs 257 s without (mean 248 vs 255).

## Changes
1. OffsetTracker.priorBacked: search best within 300 ms of the delay from before (last episode's, or in use at turn-on), r>=0.15, z>=3.0, talk>=30 s, lines>=12, fits latest -> "sure once"; confirmed on >=5 s fresh talking with z>=3.0 (never on one look).
2. OffsetTracker.earlyLook: one look off the 15 s grid for the first look and one per "sure once" candidate.
3. AutoSync.toSpeech keeps the prior.
4. Log lines "sync timing: ...".

## Revision after testing (what was actually kept)
- First try of change 1 ("sure once" backed by the prior, then fresh-talk z>=3) made blurred films SLOWER (median 287 s vs 252 s):
  z on 5-20 s of fresh talking is noise there, and the backed candidate displaced the steady/sentence-start paths. Dropped.
- Kept instead: OffsetTracker.backedAtOnce: whole-search best within 300 ms of the delay from before (z>=3.0, r>=0.15, talk>=30 s,
  lines>=12, fits the latest talking) AND each half of the talking (>=15 s talk, >=5 lines) has its best within +-20 s on it too
  (r>=0.15) -> learned at once. Otherwise nothing changes in the usual flow.
  Result (24 blurred films): median 212 s, mean 215 s (before: 257 / 248; no prior: 257 / 255). Wrong prior (144 runs, off 0.6-25 s): 0 wrong.
  Turned on with the right delay in use: sooner than after Resync in 6 of 12, later in 0.
- Early looks off the 15 s grid (change 2): dropped. Gain was <=10 s and only when listening in real time; it shifted the phase of
  later checks and two break-following regression tests crossed their thresholds (aBumperTheSameLengthAgainIsFollowedQuickly,
  bumpsAreFollowedBeforeTheyPlay). Not worth the risk without TV data.
- Kept: toSpeech keeps the prior; "sync timing:" log lines.

## After the review (fixes on top of 1af03e4)
The notes above describe 1af03e4; this section replaces them where they differ.
1. What may back a search: only a delay auto sync itself found and saved. The last episode's (priorMs, from prefs), or the delay
   saved as synced for these very subtitles where the film is, handed over when auto sync is TURNED ON (AutoSync.backingOf ->
   Job.backingMs -> OffsetTracker.relearn(backingMs=)). Never the delay merely in use (0, hand, stale, tentative), never after
   Check sync, never a hand delay. `backingMs = if (reject) null else centerMs` is gone.
2. The fast path is stricter and never keeps on one look:
   - priorBacked: best within 150 ms of the backing delay (was 300), r>=0.15, z>=3.0, runner-up <= 0.8 r (new), talk>=30 s, lines>=12.
   - backedOnce: each half of the talking: best within +-20 s is within 300 ms of it, r>=0.15, AND the delay stands out z>=2.0 on
     that half over the whole learn range (new) -> "sure once" (tentative, put in use, not saved).
   - backedStep: the next look (>=5 s fresh talking) must give the same delay within 100 ms with z>=3.0 and the runner-up test,
     fitting the latest talking -> LEARNED. Else the tentative is dropped and the look is treated as if it had never been.
   - Steady-look counting goes on through backed looks (nothing displaced); a waiting candidate of another kind is left alone.
3. Short look at the last episode's delay (confirmPrior): the prior itself is kept only when the fit is within 150 ms of it,
   else the fitted delay is.
4. toSpeech: the prior is dropped when the film's own subtitles were lined up against and it didn't hold ("no delay fits",
   or the talking turned the track down); kept when nothing was compared (too few lines, failed, gone).
5. Early looks off the 15 s grid: NOT in the code (item 2 of "Changes" above was dropped, see "Revision"). KDoc above methodOf fixed.

Results (same 24 blurred made-up films, right prior): learned after median 227 s (257 s without a prior), mean 232 s (255 s);
sooner in 8 of 24 (15-111 s), later in 0; kept by the backed path in 10 of 24. (1af03e4 claimed 212/215 with the unsafe rule.)
Wrong prior 0.6-25 s off, 144 runs: 0 wrong learned, 0 backed. Prior 300-500 ms off, 48 runs: 1 learned by the backed path, at
1.03 s where right is 1.3 s: the same film with no prior at all learns 1.02 s (its first minutes read that way), so it is the
film's answer, not the prior's. Limit that remains: the old short look can start out up to 300 ms off when the prior is that
close (too little talking to tell them apart); the fine-tuning puts it right later.
Another film's subtitles + saved prior, 16 runs: backed 0, never learned at the prior. In-use delay with no provenance (0, right
by chance, stale), 24 runs + Check sync 6 runs: backed 0.
Cost: the two half looks are about one more search's work, only on a look whose best is the backing delay and passes the other
tests, and only while no tentative is waiting; on the listening thread as before.
Not TV-tested yet.

## Second review (fixes on top of 122e8c4)
This section replaces "After the review" where they differ.
A. Backed fast path (OffsetTracker.backedOnce / backedStep / freshFails):
   - The backed tentative now lives BESIDE the search (backedCand), never in `candidate`: the ordinary search runs exactly as
     with no delay from before, so the fast path can only make the first delay known sooner, never later (the first cut of
     this fix, with the tentative in `candidate`, made 3 of 24 films 30-151 s later).
   - To be LEARNED, the confirming look must agree (100 ms, priorBacked, fitsLatest) AND the talking heard since the tentative
     (c.toMs..now, sharing nothing with the first look) must bear it out by itself: >= 10 s of talking, >= 3 lines, its own best
     within +-20 s is within 200 ms of the delay with r >= 0.15, and zAt >= FRESH_Z (2.0) over the learn range. Not yet: one
     more look at 20 s of talking, then dropped. After 2 tentatives dropped that way the delay backs nothing more.
   - A LEARN_RECENT_MS look sure of another delay drops the tentative; so does a break noted since, or the search itself being
     sure once of another delay. The LEARNED note says since when it had been sure once.
B. PRIOR_KEEP_MS removed: confirmPrior is back to the pre-122e8c4 rule (the prior is kept unless the fit's overlap beats it by
   GUESS_PRIOR_R). Measured on 59 right-prior short looks: prior kept as it is in 52 with the old rule, 43 with PRIOR_KEEP_MS
   (a third variant comparing 10 ms overlaps: 51). The note now says when the talking's own best was kept instead.
C. relearn() clears priorMs (and priorFloorMs): after Check sync / auto sync turned on again, a reused tracker no longer runs
   the short look at the last episode's delay. Same rule as start() and toSpeech.
D. Tests (SyncFlowTest): aDelayBackedOnceIsDroppedWhenTheTalkingSinceIsAtAnotherDelay (planted: the film changes delay by
   0.6-1.5 s right at the tentative; 32 films, kept across 0; 7 of 44 with the unfinished fresh test, and 122e8c4 has no fresh
   test at all), aBumperRightAfterTheColdOpenIsNotLearnedAcrossWithAPrior (72 runs, backed across 0),
   aPriorPlacedOnAWrongBestOfTheSearchIsNotLearned (prior put on the film's own wrong best / another film's best: looks land on
   it in 18 of 20, 3 tentatives, in use 15 s at most, never learned), aRightPriorIsKeptAsItIsByTheShortLook (B),
   checkSync... extended with a tracker that has priorMs (C), little-off test: offsets 150-500 ms, bound 300 ms from right,
   the prior itself only kept within 300 ms; wrong-prior blurred test asserts 0 backed looks of any kind; saved-delay test
   compares against reject=false/backingMs=null (fair control) and was renamed (...ItBacksTheSearchAndNeverSlowsIt).
   FakeFilm: lingerMs (lines staying up after the talking); Playback.film is a var (to change the delay mid-way).
Results, 24 blurred films, right prior: median 227 s (257 s without a prior), mean 238 s (255 s); sooner in 4 of 24 (50-166 s),
later in 0; kept by the backed path in 2 of 24. Before (122e8c4): median 227, mean 232, sooner 8 of 24, later 0, backed 10.
Saved delay handed over at turn-on, 12 films: sooner 0, later 0, kept by the backed path in 2 (at the same look the search
would have). So with the fresh-talking proof the backed path seldom decides; what is left of the speed-up is safe.
Cost: on a confirming look, one zAt and one +-20 s search over 10-20 s of talking; listening thread only.
Not TV-tested yet.

## Decision after measuring
Decision: STRIP the backed fast path (commit 7359668). Measured against the same code with backing switched off (arm A):
blurred 24 films: sooner in 2, later in 0, mean 248.9 -> 238.8 s; clear 74 films: identical; wrong priors 240 runs: wrong
learns 1 = 1, none by the backed path; held out 336 bumper runs: 37 = 37 wrong, backed path 0, 1 backed learn (right, 15 s
sooner). One small cost: a 990 ms tentative shown for 15 s (310 ms off) where A kept the prior. Gain too small for another
way to be sure; a wrong sure sync is worse than a slow one.
Removed: backedCand, backedSaid, backedOnce, backedStep, priorBacked, freshFails, backingMs/backedDrops, the BACKED_*
constants and BACKED, the steadyLook extraction (inline again), relearn(backingMs), AutoSync.backingOf / Job.backingMs /
start(backingMs), SyncMatcher.MAX_RUNNER_UP public (private again), Playback.film var (val again). Tests removed:
turnedOnWithTheDelaySaved..., theDelayMerelyInUseNeverBacksASearch, aDelayBackedOnceIsDropped...,
aBumperRightAfterTheColdOpen... (its only assert was on the backed path), sinceMs/freshZ helpers.
Kept (git diff 96ab206..7359668 -- app/src/main/java/app/fireplayer/subs has only these): relearn() clears priorMs and
priorFloorMs; priorStep's comment and its note when the talking's own best is kept (no PRIOR_KEEP_MS); toSpeech keepPrior;
listenAt, methodOf, timingLine and the 'sync timing' lines. Tests kept and moved to the ordinary paths:
aRightPriorIsNeverWrongWhereMusicBlursTheTalking (24 blurred films: learned right, never later than with no prior; median
257 s both, mean 248 vs 255 s, short look in 2 of 24), aWrongPriorIsNotTakenWhereMusicBlurs... (0 of 144),
checkSyncEndsTheShortLookAtTheLastEpisodesDelay, aPriorALittleOff... (84 of 84 learned, at most 300 ms off),
aRightPriorIsKeptAsItIsByTheShortLook (52 of 59), aPriorPlacedOnAWrongBest... (20 films, on it in 18, never learned),
anotherFilmsSubtitlesAreNotLearnedAtAPrior, theTimingLines... FakeFilm.lingerMs kept.
Still open in the ordinary path (both arms, not touched): lingering lines learned 400-900 ms early; the prior's short look
and the search learning the cold-open delay past a bumper.

Give-up diagnosis (second commit, log only): OffsetTracker.giveUpDiagnosis, carried once per give-up in
Decision.diagnosis (reset by learnAgain/relearn; not on the film's own subtitles), logged by AutoSync.handle after the
gave_up line with the look's processor ms. SyncMatcher.peaks (best + next best with r and z, 100 ms steps) and
Lines.scaled(ratio). Search range for it capped at +-60 s. Line: "gave up, by the numbers: heard N s, P% of it talking;
L lines there, on screen Q% of the time; best <shift r z>, next <shift r z>; best within 5 s of the search's edge
(<centre> +- 60 s): yes/no; lines at another speed: x25/23.976 <shift r z>, ... ; best speed: x.. | none stands out".
A speed is named only at z >= 4.5 and r >= 0.15 and above the as-is r. 25/24 and 25/23.976 are 0.1% apart: both stand out on
six minutes; the higher r is named. Cost: 27.6 ms on the desktop JVM for a 6-min window, where one SyncMatcher.match of the
same takes 13.4 ms; so about two searches, an estimated 0.2-0.4 s once on the Stick (a look there: 257 ms mean, 383 worst).
Test givingUpSaysWhyOnceAndTellsSubtitlesTimedForAnotherSpeed: 8 films with lines x 23.976/25 from 15 min in; one line per
give-up, a second only after learnAgain; ends "best speed: x25/23.976" (seed 1: as is r=0.126 z=2.9 at the edge, +56.7 s;
x25/23.976 +1.3 s r=0.551 z=7.2); another film's lines: "none stands out".
Note on the Iron Man run: the guesses +39 -> +46 -> +55 s over film 15:19-21:19 are what a 25/23.976 file would give
(drift = t x 0.041 = 38 s at 15:19, 52 s at 21:19) and the last one sat within 5 s of the +60 s edge. Not proof; the new
line will say on the next run. Not TV-tested.
