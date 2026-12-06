# BEFORE baseline: OpenSubtitles audio auto-sync, FirePlayer 1.0.399 (app.fireplayer), Fire TV Stick 4K Max

Date 2026-12-04, the main profile, classic look, no settings changed. Source: stream.log (sanitized), device clock.

## Result in one line
In 5 min 16 s after the subtitle was chosen (6 min of film audio heard) the released build NEVER reached a
confident sync: no delay was ever applied, there were no 'quick look' lines, no 'sure=true' / 'kept' line, and it
ended with `gave_up ... no sure match in 6 min`. Best guesses wandered +39.0 s -> +46.0 s -> +55.1 s, all sure=false.

## Episode
- Iron Man: Armored Adventures, S1 E3 "Secrets and Lies" (22:32). Last watched was S1 E2 (in progress, 12m left);
  E3 had no progress or watched mark.
- Stream: 1080p Remux, H.264 23.976 fps, FLAC stereo 48 kHz, no subtitles inside the video.
- Subtitle: Find subtitles -> S1 E3, English -> top result "03-Secrets and Lies", labelled Best match, 80%,
  "Episode name matches - 23.976 FPS - 2k downloads".
- Subtitle chosen at device time 00:38:53.8 (T0), film position 0:15:20. Delay row showed 0 ms before the pick.

## Caveats (test conditions differ from the plan)
- The subtitle was NOT chosen right at the start of playback. Playback began 00:25:55; the pick came 13 min later
  at film position 15:20. Cause: the player's controls auto-hide after a few seconds and a screenshot takes ~6 s
  during playback, so several DPAD_RIGHT presses landed with controls hidden and each seeked +10 s (about 2.5 min of
  film skipped in total). So the sync listened to the 15:19-21:19 part of the episode, not the opening.
- Playback was stopped at about 20:31 of 22:32; FirePlayer now marks E3 as watched and the title page offers
  "Play S1 E4". The next test should use S1 E4.
- The trailing text after `| segments` in the AutoSync lines is empty in the sanitized log.
- I did not screenshot during the 5 min (nothing pressed), so "no delay applied" is from the log only.

## Timeline (T0 = 00:38:53.8 subtitle chosen; listening started 00:38:57.0 = T0+3.1 s)
| Device time | s after T0 | s of listening (wall) | film audio heard | Event (sanitized log) |
|---|---|---|---|---|
| 00:38:55.66 | 1.8 | - | - | `rebuffer start pos=920s ahead=0ms` (player re-prepares for the subtitle) |
| 00:38:56.93 | 3.1 | 0 | - | `AutoSync: no subtitles of the film's own to line up against` |
| 00:38:56.98 | 3.1 | 0 | 0 s | `AutoSync: listening ahead from 0:15:41: audio/flac 2 ch 48000 Hz, heard to 0:15:41, playing 0:15:20` |
| 00:38:58.63 | 4.8 | 1.7 | - | `rebuffer end after 2969ms` / `recovery playing again after a 2 s stall` |
| 00:40:02.88 | 69.0 | 65.9 | 105 s | `ahead (playing 0:16:23): not_sure +39.0 s | heard 0:15:19-0:17:04 | best delay=38990ms sure=false r=0.185 next=0.184 z=2.8 talk=34s lines=34` (first estimate of any kind) |
| 00:40:15.04 | 81.2 | 78.1 | 120 s | `not_sure +46.0 s | heard 0:15:19-0:17:19 | best delay=45950ms sure=false r=0.155 next=0.131 z=2.6 talk=38s lines=37` |
| 00:40:56.25 | 122.4 | 119.3 | 150 s | `not_sure +46.0 s | best delay=45950ms sure=false r=0.142 next=0.130 z=2.6 talk=46s lines=46` |
| 00:41:01.06 | 127.2 | 124.1 | 165 s | `not_sure +46.0 s | best delay=45950ms sure=false r=0.166 next=0.138 z=2.7 talk=51s lines=49` |
| 00:41:37.99 | 164.2 | 161.0 | 195 s | `not_sure +46.0 s | best delay=45950ms sure=false r=0.162 next=0.133 z=2.9 talk=56s lines=50` |
| 00:42:06.22 | 192.4 | 189.2 | 225 s | `not_sure +46.0 s | best delay=45960ms sure=false r=0.154 next=0.119 z=2.9 talk=66s lines=54` |
| 00:42:19.68 | 205.8 | 202.7 | 240 s | `not_sure +46.0 s | best delay=45960ms sure=false r=0.151 next=0.114 z=3.0 talk=71s lines=57` |
| 00:42:59.38 | 245.5 | 242.4 | 270 s | `not_sure +46.0 s | best delay=45960ms sure=false r=0.133 next=0.108 z=2.8 talk=76s lines=60` |
| 00:43:39.94 | 286.1 | 283.0 | 315 s | `not_sure +46.0 s | best delay=45960ms sure=false r=0.122 next=0.100 z=2.8 talk=82s lines=65` |
| 00:43:49.91 | 296.1 | 292.9 | 330 s | `not_sure +46.0 s | best delay=46000ms sure=false r=0.116 next=0.094 z=2.7 talk=86s lines=73` |
| 00:43:57.27 | 303.4 | 300.3 | - | `cost over 300 s ... listening thread 8816 ms 2.94%, whole player 35.58%; matching 10 x 257 ms (worst 383 ms), sound pieces dropped 0, frame-drop back-offs 0, memory ~175 KB, segments 0, lining up against speech; listening ahead on: decoded 0:05:36 of film (x1.1) ... lead 37 s` |
| 00:44:01.36 | 307.5 | 304.4 | 345 s | `not_sure +55.1 s | heard 0:15:19-0:21:04 | best delay=55120ms sure=false r=0.094 next=0.091 z=2.3 talk=90s lines=78` |
| 00:44:09.95 | 316.1 | 313.0 | 360 s | `gave_up +54.8 s | heard 0:15:19-0:21:19 | best delay=54820ms sure=false r=0.094 next=0.088 z=2.4 talk=97s lines=78 | no sure match in 6 min` |
| 00:44:11 | ~317 | - | - | BACK pressed (stop), `leave stop +1335ms` at 00:44:13.97 |

## Answers
- (a) Delay first applied: never. No kept delay from the last episode was applied (no such line; Delay showed 0 ms).
- (b) 'Quick look' lines: none in this build's log. First estimate of any kind: T0+69.0 s (65.9 s of listening,
  105 s of film audio heard), +39.0 s, sure=false (undecided). It was never decided.
- (c) First 'sure=true' / 'kept': never. Confident sync time = none within 316 s; ended `gave_up`.
- (d) Changes of the best guess (none applied): +39.0 s at 69 s -> +46.0 s at 81 s (stable for 215 s) ->
  +55.1 s at 307 s -> +54.8 s at give-up. Correlation fell as it heard more (r 0.185 -> 0.094, z 2.3-3.0).
- (e) Playback after the pick: 32 play lines (pos 920 s-1221 s), dropped=0 in all, never=0, twice=0;
  same=6 in one line right after the reload. One stall: the 2969 ms rebuffer when the subtitle was chosen
  (reported as "a 2 s stall"; the play lines' own counter stays stalls=0 stallWait=0ms). Sync cost: listening thread 2.94% of a core, 0 sound pieces dropped,
  0 frame-drop back-offs. Before the pick (13 min, incl. my seeks) all 154 play lines also show dropped=0.

## End state
BACK once returned to the title page, then HOME. guard.sh: Glass Home in front, nothing playing (exit 0).
