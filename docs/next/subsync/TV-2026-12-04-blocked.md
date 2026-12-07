# TV test of 1.0.401 (122e8c4) on the Max: BLOCKED, the television is off

Date 2026-12-04, device clock. The main profile, classic look, no settings changed.

## Result in one line
1.0.401 is installed (data kept), but auto sync could NOT be tested: the television was switched off at 01:59:39,
so the Fire TV has no HDMI sound output and no film can move past 0:00. No AutoSync line was produced. Nothing
about the change is confirmed or refuted on the TV.

## What happened
| Device time | Event |
|---|---|
| 01:59:39 | The television sent CEC `<Standby>` to the stick (the user turned it off). The stick went to sleep. |
| ~01:59:45 | guard.sh: TV Asleep, Glass Home in front, nothing playing (last sound player started 00:26). |
| ~01:59:50 | The one allowed KEYCODE_WAKEUP. The television answered power status 01 (standby); it did not turn on. |
| 01:59:52-56 | HDMI sound output appeared for 4 s, then went away for good. Only "speaker" is left as an output. |
| ~02:00:30 | `adb install -r` of the CI APK: Success. versionCode 401, versionName 1.0.401 (was 399). |
| 02:01:46 | OK on the Continue Watching card "Iron Man: Armored Adventures, S1 E4" (focus read first). |
| 02:01:49 | Start: 1080p H.264 23.976, FLAC stereo; first frame +4.2 s. Position stays 0:00. |
| 02:02:00-02:03:07 | The app's own recovery: jump to the same spot, new player (twice), pause/play. Each time: `HDMI sound output while the film was stuck: none (the TV may be off)`. |
| 02:02:37 | My one OK. The pixel check read the screen as "controls shown, subtitle button focused"; it was actually the frozen-film message, so OK meant "try again". No harm, but the check was wrong. |
| 02:03:07 | Message on screen: "The film froze and couldn't be started again. Fire TV's sound may have stopped working (it can while the TV is off). Press OK to try again". |
| 02:03:4x | BACK (to FirePlayer Home), then HOME. |
| 02:04:19 | guard.sh exit 0: Glass Home in front, nothing playing. |

I did not turn the television on (it is the user's, at 2 AM) and changed no setting.

## Before / after
| | BEFORE 1.0.399 (S1 E3) | AFTER 1.0.401 (S1 E4 / E5) |
|---|---|---|
| Kept delay applied at once | none (E2 never synced) | not measured |
| First estimate | +39.0 s at 69 s, not sure | not measured |
| Quick looks | none | not measured |
| Sure / kept / gave up | gave_up after 6 min, never sure | not measured |
| Delay changes after sure | n/a | not measured |
| Dropped frames / stalls | 0 dropped; one 3 s rebuffer at the pick | not measured (film never left 0:00) |
| Cost | listening thread 2.94%, matching 10 x 257 ms | not measured |
| E5 with E4's delay carried (fast path) | n/a | not exercised |
| Accuracy screenshots | n/a | none |

## State left
- app.fireplayer 1.0.401 (401) installed, data kept. Stick awake, Glass Home in front, nothing playing.
- Continue Watching: the Iron Man card was already first before the test ("S1 E4"); it now reads "S1 E4 - 22m left"
  with an empty progress bar. Nothing was removed. E4 is still the next episode to test.
- No subtitle was chosen, so no delay or subtitle choice was saved for E4.
- stream.sh still running; stream.log holds lines 246 onward from this attempt (0 AutoSync lines).

## To finish the test
Needs the television on (HDMI sound present). Then steps 2-5 of the plan as written, starting with S1 E4.
One thing to fix in the helper first: st.sh / sub.sh mistake the frozen-film message for the subtitle button;
read a screenshot before the OK instead.
