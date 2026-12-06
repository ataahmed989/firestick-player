# Next usage week

## State on 4 December 2026
- Released: 1.0.399. On the Max: test build 1.0.402 (branch head e2649c6), not released.
- 1.0.402 vs 1.0.399:
  - auto sync's experimental shortcut removed again;
  - Check sync no longer trusts the last episode's delay;
  - "sync timing" log lines;
  - a "gave up, by the numbers" log line.
- TV test on the Max, Iron Man: Armored Adventures S1 E5 and E6:
  - 0 dropped frames;
  - the user confirmed the subtitles were in time.
- Release 1.0.402 as it is: PR, CI, squash merge, check the release by its tag.

## Ideas, best first
0. **Make the 5-6 minute sync wait shorter: this is the priority.**
   - The user waits 5-6 minutes for a sync. That wait is the problem to fix.
   - In the E5 test each wrong file took 6 minutes to give up.
   - Even the right file took 2.5 min to an estimate and 3.5 min to sure.
   - Plan:
     - Fetch the top 3-5 OpenSubtitles matches up front and score them all against the same audio at once, so a wrong file is ruled out within the first minute or two.
     - Then cut the time to sure on the right file. Measure it on the TV first; the bars must not be loosened blindly.
1. **Auto sync tries the next subtitle file by itself** (the step before 0, if 0 is too big).
   - When a downloaded OpenSubtitles file gives up (no match at any delay within 60 s or any speed), quietly download the next best match and try it. Do not make the viewer pick again.
   - On E5 the first two files did not fit that copy of the episode. Only the third one synced: estimate at 2.5 min, sure at 3.5 min.
   - The "gave up, by the numbers" line tells a file that does not fit (nothing stands out, best at the search's edge) from one that has too little talking.
2. **Turn off the TiviMate title service on the Max.** The user does not use TiviMate through FirePlayer. It runs as a second process all the time, including during films. Possibly make Off the default.
3. **Work through the repo sweep** (sweep-2026-12-04.md in this folder):
   - copy notes wiped at 400 entries;
   - two logs that can show the provider's address;
   - Glass Home preferring app.fireplayer.next;
   - new episodes showing up late;
   - wallpaper at half size;
   - picture loader gaps.
   - Already answered by the user:
     - picking a downloaded subtitle reloading the film is fine;
     - they do not use TiviMate through the title service.
4. **Saved delays are per subtitle release.** E5 synced at +0.3 s with one release. E6's file came from another release, so E6 started from that release's −0.4 s, which was also right. Leave it unless it causes trouble.

5. **Syncing against the film's own subtitles takes 2 minutes.**
   - Measured on 6 December: synced at +1.5 s after 1 min 58 s.
   - The film's English track was image subtitles (PGS), so there are no words to compare, only when each line appears and disappears.
   - Its lines are only seen as the film plays them: 23 lines in 2 minutes.
   - For the first 45 s a wrong +46.5 s fitted those few lines about as well, so it rightly waited.
   - Fixes:
     - read the embedded lines from the part of the film already loaded ahead (30-100+ s) instead of at playing speed;
     - for text subtitles in the film (SRT/ASS), match the words themselves, which takes a few lines, so seconds.
