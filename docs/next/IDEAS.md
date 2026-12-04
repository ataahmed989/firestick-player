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
1. **Auto sync tries the next subtitle file by itself.**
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
