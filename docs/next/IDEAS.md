# Next usage week

## State on 6 December 2026
- **Released:** 1.0.406.
  - Subtitle delay notes: which way to press.
  - My List rows on Movies and TV Shows hold only that page's kind.
  - Includes 1.0.404: Check sync clears the last episode's delay, plus the "sync timing" and "gave up, by the numbers" log lines.
- **Research for a reviewer:** `docs/next/subsync/`. Start with its README.md; the brief is ASK.md.

## Subtitle auto sync

### Targets
- **Matched** (a confident estimate in use) in about **30 s**.
- **Synced** (sure) in **1 minute at most**.
- Syncing against the film's own subtitles must be **faster** than syncing against audio.
- Audio that is hard to separate (cartoons, music, action) may be slower, but **1 minute is the bar** to aim for.

### Where it stands
| Case | Now |
|---|---|
| Right file vs audio | 2.5 min to Matched, 3.5 min to Synced (S1 E5) |
| Wrong downloaded file | 6 min to give up, each time |
| Last episode's delay | in use at once; confirmed after 7 min (S1 E6) |
| The film's own picture (PGS) subtitles | 1 min 58 s, 23 lines |

### Ideas, each with how to measure it

**a) Audio read-ahead**
- A second connection (a third when Faster downloads is on) reads the file ahead and keeps only the audio.
- It throws the video away, so no memory is held.
- On for normal files; limited or off for heavy 4K remuxes.
- It stops whenever playback needs the bandwidth. Playback always comes first.
- *Measure:*
  - on the Max, time to Matched and Synced on S1 E5's right file, with and without (today 151 s / 213 s);
  - the FirePlayerDiag play lines (dropped frames, stalls, buffer ahead) and loader lines (its share of the connection), on a normal file and on the Avatar 4K DV8 heavy stretch, where it must add 0 drops and 0 stalls;
  - unit tests: no read-ahead when the film's buffer is below its floor or frames are dropping.

**b) Listen where the talking is**
- Use the subtitle file to find the stretches with the most talking.
- Fetch audio only from those, for example a few 30-second pieces further into the film. Clear talking matches much faster than music or action.
- *Measure:*
  - FakeFilm with a music-heavy first 5 minutes and talky stretches later: time to Synced with and without, and wrong learns 0 on held-out seeds;
  - on the Max: the cartoon (S1 E3/E5 files) against the 1-minute bar;
  - bytes fetched per sync, from the loader lines.

**c) The film's own text subtitles (SRT/ASS): match on shared words, not word for word**
- Subtitles differ: SDH tags like [music] and speaker names, anime dub vs sub translations, different versions and line splits.
- Anchor on words both files share (names, numbers, rare words), ignoring SDH tags.
- Keep the downloaded file's own gaps and timing; only shift it.
- Should take seconds.
- *Measure:*
  - unit tests on pairs of files: plain vs SDH, dub vs sub, different line splits, a different cut. Time to sure in lines and seconds; wrong sure 0, with held-out pairs;
  - on the Max: a film with an embedded SRT track, target Synced under 30 s.

**d) The film's own picture subtitles (PGS)**
- Read their on/off times from the part of the film the player has already loaded ahead, instead of waiting for them to play.
- Today this took 1 min 58 s (23 lines).
- *Measure:*
  - on the Max, the same film as on 6 December: lines available and time to Synced (today 117.7 s);
  - log how far ahead the lines were read;
  - 0 extra drops or stalls.

**e) Wrong downloaded files**
- Test the top 3–5 OpenSubtitles matches against the same audio at once, and rule out wrong files within about a minute.
- On E5, the two wrong files cost 6 minutes each.
- *Measure:*
  - on the Max, S1 E5 with its three files: time until the right one is Matched and the wrong ones ruled out (today 12+ min, by hand);
  - the cost line (listening thread % of one core, matching ms) must stay bounded;
  - unit tests with FakeFilm and another film's lines: ruled out, never learned.

### Rules any change must keep
- The last episode's synced delay is applied at once and kept until matching finishes.
- A wrong "sure" sync is worse than a slow one. No loosening the bars without held-out tests.
- Playback always wins:
  - no main-thread work;
  - bounded CPU;
  - back off on dropped frames;
  - no extra memory during 4K films.
- Never log URLs, links, tokens, IPs or credentials.
- Code shrinking (R8) stays on hold.

### Facts for the reviewer
- The "backed" shortcut was removed: it helped only 2 of 24 test films.
- Saved delays are per subtitle release. E5 synced at +0.3 s with one release; E6's file came from another release, so it started from that release's −0.4 s, which was also right.
- The first audio search covers ±60 s.
- The "gave up, by the numbers" log line explains each give-up.
- E3 (Iron Man S1) never synced: weak match, r ≤ 0.19.
- The ordinary search can still learn 400–900 ms early when lines linger after the talking (see `subsync/REVIEWS.md`). Worth fixing.

## Other ideas
1. **Turn off the TiviMate title service on the Max.** The user doesn't use TiviMate through FirePlayer. It runs as a second process all the time, including during films. Possibly make Off the default.
2. **Work through the repo sweep** (`sweep-2026-12-04.md`):
   - copy notes wiped at 400 entries;
   - two logs that can show the provider's address;
   - Glass Home preferring app.fireplayer.next;
   - new episodes showing up late;
   - wallpaper at half size;
   - picture loader gaps.

   Already answered by the user:
   - picking a downloaded subtitle reloading the film is fine;
   - they don't use TiviMate through the title service.
