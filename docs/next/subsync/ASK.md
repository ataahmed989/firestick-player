# Ask: make subtitle auto sync fast and still never wrong

You have the whole FirePlayer repository: a Kotlin app for the Fire TV Stick 4K Max, using Media3/ExoPlayer.

Auto sync lines up a downloaded OpenSubtitles file with the film. It matches against the film's own subtitle track when there is one, otherwise against the talking in the audio. Today it often takes **2–6 minutes**, and a wrong file costs 6 minutes before it gives up.

Read first:
- `docs/next/subsync/README.md` for what was tried, measured and removed;
- `docs/next/IDEAS.md` for the targets, ideas a–e, the rules and the facts;
- `docs/next/subsync/REVIEWS.md`;
- the code in `app/src/main/java/app/fireplayer/subs/`, with tests in `app/src/test/java/app/fireplayer/subs/` (`FakeFilm.kt`, `SyncFlowTest.kt`).

## Targets

- **Matched** (a confident estimate in use) in about **30 s**.
- **Synced** (sure) in **1 minute at most**.
- Against the film's own subtitles: faster than against audio.
- Audio that is hard to separate (cartoons, music, action) may be slower, but 1 minute is the bar.

## Please give us

1. **A design that meets the targets.** Use or reject ideas a–e in IDEAS.md, with your reasons; add better ones. Name the files and classes you would change.
2. **Expected times per case**, Matched and Synced:
   - downloaded file vs audio: clear live action, a cartoon, music/action;
   - downloaded file vs the film's own text subtitles (SRT/ASS), including SDH and anime dub vs sub;
   - downloaded file vs the film's own picture subtitles (PGS);
   - a wrong downloaded file (time to rule it out);
   - the next episode, with the last episode's delay applied at once.
3. **Risks.** How each part could give a wrong "sure", hurt playback (stalls, dropped frames, memory during 4K remuxes), use the network, or break the rules below. Say how you guard against each.
4. **Unit tests with `FakeFilm`.** Name each test and what it asserts, including held-out cases not used for tuning. Cover:
   - lingering lines;
   - jumps of 0.4–0.6 s at breaks;
   - wrong files;
   - wrong priors;
   - SDH tags;
   - different line splits;
   - dub vs sub word overlap.
5. **A TV test plan on the Max.** Cover:
   - a cartoon (Iron Man: Armored Adventures S1);
   - a live-action film;
   - an anime with both a dub and a sub subtitle;
   - an SDH file;
   - a film with an embedded PGS track;
   - a film with an embedded SRT track.

   For each case, say what to measure and the pass bar. Read times from the "sync timing" and "gave up, by the numbers" log lines; read playback health from the FirePlayerDiag play lines (dropped frames, stalls, buffer ahead) and the cost line.

## Rules any change must keep

- The last episode's synced delay is applied at once and kept until matching finishes.
- A wrong "sure" sync is worse than a slow one. No loosening the bars without held-out tests.
- Playback always wins:
  - no main-thread work;
  - bounded CPU;
  - back off on dropped frames;
  - no extra memory during 4K films.
- Never log URLs, links, tokens, IPs or credentials.
- Code shrinking (R8) stays on hold.

Answer as a plan with numbers, not code.
