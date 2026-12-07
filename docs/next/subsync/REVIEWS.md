# Review rounds: confirmed findings

This is about the "backed" shortcut for auto sync. In each round, independent reviewers read the code. Each finding was checked by two more reviewers before it counted. Only confirmed findings are listed. Commits are on `claude/blissful-mayer-2nf8z9`.

## Round 1: review of 1af03e4 (the first shortcut)

1. **Any delay in use could back a search.**
   - `backingMs = if (reject) null else centerMs` took whatever delay was in use. That could be the 0 ms default, a hand nudge, a stale delay or a delay after Check sync.
   - Fix: back only on a delay auto sync itself saved. That is the last episode's `priorMs`, or the delay saved as synced for these subtitles.
2. **The shortcut learned on one look, with weak tests.**
   - `priorBacked` skipped the runner-up test and returned LEARNED at once.
   - Its two halves were only ±20 s matches with r ≥ 0.15 and no z floor.
   - Fix: keep the runner-up test, give each half a z ≥ 2 floor, and make the result tentative ("sure once") until the next look confirms it.
3. **No tests for wrong priors.** Missing: prior 0, a stale delay, a prior 300–500 ms off, another film's subtitles, and Check sync.
4. **Nits.**
   - The notes described an early look off the 15 s grid that was not in the code.
   - `toSpeech` kept the prior after the film's own subtitles disagreed.
   - A KDoc comment was misplaced.

Fixed in **122e8c4**.

## Round 2: five-lens review of 96ab206..122e8c4

The lenses were wrong sync, regressions, threads and cost, tests, and a fresh whole read. There were 13 confirmed findings, which reduce to four issues.

- **A. The confirming look was not really a second look.**
  - It reused 75–95% of the first look's talking.
  - It never tested the talking since the tentative on its own, as every other confirmation does.
  - Scenario: with a prior, a bumper shifts the timing by 0.4–1.5 s in the first minutes, and the shortcut learns the delay from before the break.
- **B. `PRIOR_KEEP_MS` (added in 122e8c4) could swap a right prior for a noisy short-look fit.** That fit was 150–300 ms off, and it was saved for the next episode.
- **C. Check sync during learning kept the old prior.** The reused tracker kept `priorMs`, so the short look still trusted the last episode's delay. This bug is older than the shortcut.
- **D. Several tests could not fail.**
  - The "never backed" tests passed no backing delay at all.
  - The wrong-prior tests seldom reached the backed checks.
  - One bound allowed the wrong prior itself.
  - One control was handicapped.

Fixed in **c50442c**. That commit also:
- gave the shortcut its own candidate slot;
- required the talking since the tentative to bear the delay out;
- reverted `PRIOR_KEEP_MS`;
- cleared the prior in `relearn()`;
- rewrote the tests.

## Re-check of c50442c

1. **The 200 ms "talking since" slack was tuned on its own test, with no margin.** Lines that stay on screen after the talking, and jumps of 0.4–0.6 s, were untested.
2. **The `BACKED_TRIES` cap was bypassed.** Only one of the drop sites counted a failed tentative.
3. **Nit:** a test comment claimed more than its check proved.

## Decision by measurement (A/B, same code, shortcut off vs on)

The full numbers are in `ab/`.

| Case | Runs | Result with the shortcut |
|---|---|---|
| Blurred films, right prior | 24 | sooner in 2, later in 0; mean 248.9 → 238.8 s, all from those 2 |
| Clear films | 74 | identical |
| Wrong priors | 240 | wrong learns 1 = 1, none by the shortcut |
| Held-out bumpers (seeds 301–304, lingering lines, ±0.4–1.0 s jumps) | 336 | 37 = 37 wrong in both arms, 0 by the shortcut |

The shortcut was **removed** in 7359668: its gain was too small for another way of being "sure". These were kept:
- Check sync clears the prior;
- the `PRIOR_KEEP_MS` revert;
- `toSpeech` `keepPrior`;
- the "sync timing" log lines;
- the rewritten tests.

e2649c6 added the "gave up, by the numbers" log line.

The final re-check found only nits:
- the "near the search's edge" check uses ±60 s even when the search went to ±180 s;
- the "this look took N ms" figure understates the diagnosis cost when listening ahead;
- the six speed copies rebuild `Lines` for the whole file to match a 6-minute window.

Released as 1.0.404.

## Problems in the ordinary path (both arms, outside the shortcut)

- With lines that stay up 900 ms after the talking, the ordinary search learns 400–900 ms early (z ≥ 4.5, sure). 8 of 32 clear films were affected, plus 30 held-out runs.
- The prior's short look learned the cold-open delay on talking just after a bumper in 7 of 336 held-out runs.
- The ordinary search learned the pre-break delay past a bumper in 6 blurred runs.

These are real risks of a wrong "sure" today, and worth fixing.
