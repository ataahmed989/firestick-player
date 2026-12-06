# find-playback (sweep of Film playback) - saved as found

## PB-1 Auto sync on the cartoon: nothing but noise-level matches; a speed (25 vs 23.976) or out-of-reach delay is never tried
kind: improvement | effort M | benefit high | needs_tv true | confidence medium
files: subs/SyncMatcher.kt:126-140 (RANGE_MS 60 s, MIN_Z 4.5, MIN_R 0.15), :330-383 (match: one constant shift only);
 subs/OffsetTracker.kt:863-876 (learnStep gives up after LEARN_MAX_MS 6 min), :877-883 (first search = centre +-learnRange),
 :1790 (Resync range 3 min, first look only 60 s via AutoSync.kt:820), :1900 EDGE_MS 5 s; subs/SubtitleRanker.kt:83-104
 (stretch only when the site's fps label differs); PlayerActivity.kt:7766 (stretch applied at download).
evidence: BASELINE log: r fell 0.185 -> 0.094 as heard grew 105 s -> 360 s (about 1/sqrt(length), what the best of ~1200
 chance shifts does), z 2.3-3.0 (the largest of that many chance values is about 3), runner-up 0.92-0.99 of best. So there was
 NO real peak anywhere in 0+-60 s; bars (z>=4.5, r>=0.15, runner-up<=0.8) rightly refused. Best walked later as later film
 was heard (+39.0, +46.0, +55.1 = at the 55 s edge). A file timed for 25 fps on a 23.976 video needs delay = 4.1% of film
 time = +37.6 s at 15:19 rising to +52.4 s at 21:19: all three guesses lie in or within ~3 s of that band. The matcher
 slides lines by ONE constant shift; with a 4% speed gap the fit moves 1 s every 24 s of film so it smears to noise.
 The site's label said 23.976 (uploader-typed, unchecked), so the ranker's stretch stayed 1. Other causes the log can't
 rule out: true delay beyond +-60 s (first search only looks 60 s; Resync looks 180 s), or the stereo gate (CENTRE_DB 6 dB,
 SpeechDetector.kt:94) marking little of this cartoon's talking (talk 97 s of 360 s heard, 78 lines).
suggestion: (1) cheap, first: at give-up log r/z at the best of a few stretched copies and whether the best sat at the edge,
 plus talk share; or dump the 10 ms speech marks (33 KB an episode, no names) for offline replay in SyncFlowTest.
 (2) After ~2 unsure looks with >=60 s of talk, try the lines stretched by the known ratios (25/23.976, 23.976/25, 25/24,
 24/25) with the SAME sure bars and the same second-look confirmation; on success re-time the file with
 SubtitleRanker.stretch and carry on. (3) If the last unsure best is within EDGE_MS of the reach, one wider search (the
 180 s Resync reach) before giving up. All on the listening thread (one search = ~257 ms measured), one extra Lines at a time.
playback_risk: listening thread only; cap to one extra search per 15 s look; keep frame-drop back-off. More hypotheses =
 more chances of a false best: keep z>=4.5 + confirmation unchanged, never loosen bars.

## PB-2 Choosing a downloaded subtitle reloads the whole film (buffer thrown away, a stall each time)
kind: improvement | effort L | benefit medium | needs_tv true | confidence high (cause), medium (fix)
files: PlayerActivity.kt:7801-7812 (addExternalSubtitle: setMediaItems + prepare), :7757-7790 (downloadSubtitle)
evidence: BASELINE log: before the pick 38-49 s / 112 MiB loaded ahead; at the pick "rebuffer start ahead=0ms", a new
 MatroskaExtractor, "prepared +1167ms", "rebuffer end after 2969ms", and in the same 200 ms Fire OS's "memory is running
 low" (buffer stepped to 96 MiB). A 1080p remux on a good line; a 4K remux on the Stick reloads slower and from 5-7 s.
suggestion: question first (may be a known Media3 limit accepted): show downloaded files without touching the film's
 sources (a small cue feeder to the existing subtitle view on the shifted clock, as TextReplay already keeps lines), or
 at least keep the old buffer's memory counted (keepBytes) so the reload isn't sized/trimmed as a second film.
playback_risk: touches subtitle display only if done outside the player; ASS styling path must stay. Measure: rebuffer
 ms and trim lines at a pick, before/after.

## PB-3 The speech detector (and its stereo gate) has no test of its own; every sync test feeds made-up marks
kind: test-gap | effort M | benefit medium | needs_tv false (a recorded marks file needs one TV run) | confidence high
files: subs/SpeechDetector.kt:86-108 (judge: floor +2 dB/s, peak -1 dB/s, bar = max(floor+9, mid of floor and peak);
 CENTRE_DB 6 dB gate :94,:118); tests: no file under app/src/test mentions SpeechDetector, MonoDownsampler or CENTRE_DB
 (grep); FakeFilm.kt builds SpeechTimeline marks directly.
evidence: the 2,500 tests prove the tracker on synthetic marks with chosen noise; nothing checks what real stereo
 cartoon sound turns into. In judge() one loud effect lifts peakDb and it falls only 1 dB/s, so after a 30 dB bang the
 bar sits ~15 dB over the floor for many seconds: talking after action is missed. On the cartoon talk was 27% of film.
suggestion: small synthetic-audio tests (voice-band bursts over stereo music, a bang then talk, mono vs stereo) pinning
 today's behaviour; plus a debug-only dump of the marks from one TV run of the failing episode as a fixture.
playback_risk: none (tests only).

## PB-4 Privacy: the media library's own "Playback error" log prints full stack traces (server host / IP on a failed connection)
kind: bug (privacy rule) | effort S | benefit medium | needs_tv false | confidence medium
files: no call to androidx.media3.common.util.Log.setLogger / setLogStackTraces / setLogLevel anywhere under
 app/src/main (grep: none); player/PlayerFactory.kt:365-540 (film), :288 (live) build players with the default logger.
evidence: media3-exoplayer 1.8.0 ExoPlayerImplInternal logs "Playback error" with the throwable (string present in the
 class); media3-common Log only masks UnknownHostException ("UnknownHostException (no network)"), every other cause goes
 through getStackTraceString. Android's connect/timeout exceptions read "failed to connect to <host>/<ip> (port ..) from
 /<own ip>", so a film or live connection failure writes the provider's host, its IP and the TV's IP to logcat, against
 the rule the app's own lines keep (PlayerActivity.kt:2389 logs only codes). Not seen in the saved logs (no failure in them).
suggestion: once at app start, Log.setLogger with a logger that drops the throwable text (keeps tag + message + exception
 class names), or Log.setLogStackTraces(false). The app's own PlaybackDiag lines already carry the codes needed.
playback_risk: none (logging only; slightly less work on an error).

(note on PB-1: GAVE_UP is not the end: AutoSync.kt:1333-1338 calls tracker.learnAgain() and keeps looking; the baseline
 run ended because BACK was pressed. With a file at another speed it would look for the whole film and never find.)

## PB-5 Auto sync work is half-landed: the pushed commit 1af03e4 trusts "the delay in use"; the fix is only uncommitted
kind: unfinished | effort S | benefit high (avoids a wrong sync) | needs_tv true (TV.md not written yet) | confidence high
files: HEAD subs/OffsetTracker.kt:627 (`backingMs = if (reject) null else centerMs`), :790-807 (backedAtOnce -> LEARNED at
 once); HEAD subs/AutoSync.kt:416,459 (turnOn and a first Check sync both pass rejectInUse=false). Working tree (git
 status: 4 files modified, +248/-69, not committed): OffsetTracker backedOnce/backedStep (needs the next look to agree),
 AutoSync.backingOf (only a delay auto sync itself saved; none after Check sync or a hand delay), 5 new SyncFlowTest cases.
evidence: in HEAD a search that is NOT sure by itself is kept on one look when its best lies within 300 ms of whatever
 delay happens to be in use (0 by default, or the very delay the viewer asked to have checked), z>=3. The uncommitted
 code and its test names (theDelayMerelyInUseNeverBacksASearch, checkSyncAndHandDelaysBackNothing) show this was found
 and is being fixed; subsync/TV.md (the TV check) does not exist yet.
suggestion: do not merge/release 1af03e4 without the working-tree follow-up; finish it, run SyncFlowTest/OffsetTrackerTest,
 then the TV check on S1E4 as BASELINE.md plans.
playback_risk: none to playback; risk is subtitles kept at a wrong delay.

## PB-6 4K remux on the Stick (known item): two levers that add no memory
kind: improvement (question for the first) | effort S + S | benefit low-medium | needs_tv true | confidence medium
files: player/BackBufferCap.kt:33-59 (keepUs: cap halves to >=1 s only when `tight` = stalled lately), PlayerFactory.kt:738
 (stalledLately), FilmMemory.kt:26 (SMALL: back cap 24 MiB), :287-302 (held-down start: floor/EVER), perf/playback-final.md
 rows 54-57 (film PSS minus buffer 209-214 MB vs Home idle ~105; only total and graphics were recorded).
evidence: a held-down start of 76 MiB keeps 24 MiB behind (2.3 s at 84 Mb/s), leaving 52 MiB = the measured 5.0-5.2 s
 ahead. One Back press is 10 s, so at this rate it reloads anyway; the 24 MiB only serves under-2 s steps. The code
 already gives 12 MiB of it to "ahead" but only AFTER the first stall. And ~100 MB of the film's memory beyond its buffer
 has never been split by kind (Java / native / code / other), so nobody knows if some could go to the buffer.
suggestion: (a) question: use the `tight` rule from the start when the plan already knows the film is too heavy for the
 memory (StartBy.EVER/AHEAD and the cap cuts): +12 MiB = about +1.1 s ahead of 5. (b) one dumpsys meminfo split at Home
 idle and 90 s into a 4K remux, to look for memory that isn't the buffer or the decoder.
playback_risk: (a) small back steps (<2.3 s) reload sooner; same total memory. Measure: median ahead and stalls from the
 play lines on the same remux, good and throttled line, A/B. (b) one probe costs frames (seen: 2 drops), do it once.

## PB-7 After the first skip preview, a thread wakes 5 times a second for the life of the app
kind: cleanup | effort S | benefit low | needs_tv false | confidence high
files: player/IdleCloseDataSource.kt:94-112 (startWatching: scheduleWithFixedDelay 200 ms; `watcher` is never shut down,
 not when `active` empties at :70)
evidence: the executor is created on the first preview connection and nothing stops it: it keeps waking through the rest
 of the film, later films, Home and the background, looping over an empty set.
suggestion: stop it when the last source closes (or schedule one check per open source for its idle time). Measure:
 top -H for the "IdleClose" thread / wakeups at Home idle after a film with skipping.
playback_risk: none if the idle check itself is kept while a preview is open.

(order for the return: PB-1, PB-5, PB-6, PB-2, PB-4, PB-3, PB-7. Looked at and found sound, no finding: FilmMemory/MemoryPressure tiers, StallCushion, FreezeWatch, player error logging, SeekableMkv damage logs (parser errors only), periodic work in PlayerActivity, thread priorities of side work.) DONE
