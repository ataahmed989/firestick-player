# HDR10+ after a jump: the 4K Max's HEVC decoder (11 Dec)

**Status: unresolved, on hold.** A fix is on branch `claude/hdr10plus-seek-fix` (f97a229), from `main` at d85c797
(release 1.0.464). Test builds 1.0.465 and 1.0.468 (the fix plus a test-only switch, 4bf953c). Not merged, not
released.
- The decoder's stuck state after quick jumps is real. It isn't shown harmless: the TV's HDR10+ badge doesn't confirm
  that the per-scene metadata kept updating (see "Seen on the TV").
- The fix is on hold because its benefit to the picture isn't established, and in one set of runs it stuttered more
  right after jumps (see "The same build both ways").

## What happens today
- On the Fire TV Stick 4K Max (AFTKRT), HEVC goes to `OMX.MTK.VIDEO.DECODER.HEVC`. While a film's HDR10+ reaches it,
  the decoder logs `updateFormatChanged` once a frame (24 a second for a 23.976 film).
- A jump makes Media3 flush the decoder (`MediaCodec.flush`), as it does for any jump.
- After some flushes the decoder logs `Hdr10Plus Buffer Header is FULL` on every frame, and its `updateFormatChanged`
  lines stop. It stays that way until the decoder is released: a new film, a copy switch or leaving the player.
- Not every jump does it. Single jumps 15 s apart recovered. Three jumps 2.2–2.3 s apart left it stuck.

Measured on 1.0.462 (the same code as 1.0.464). The film was Avatar: Fire and Ash, the 93.9 GB Remux: a profile 7 base
layer with HDR10+, which goes to the decoder as it is. The fix was tested with the same jumps:

| Jump | First picture | Sound | Decoder's HDR10+ after it |
|---|---|---|---|
| +10 s | 581 ms | +0 ms | back to 24 a second |
| −10 s | 328 ms | +0 ms | back to 24 a second |
| +10, −10, +10, 2.2–2.3 s apart | 251, 2141, 868 ms | +0 ms | FULL 24 a second, no format updates, to the capture's end |
| −30 s (three presses, one jump) | 368 ms | +0 ms | still FULL on every frame |

- No frames were dropped.
- The plain HDR10 copy (89.7 GB) logged no HDR10+ lines at any jump. Its first picture came 230–627 ms after each jump.

## What FirePlayer does with HDR10+, and what it doesn't
These four are kept apart:
1. **In the file.** HDR10+ sits in the HEVC samples (SEI, T.35 user data). `Hdr10PlusWatch` reads each sample's
   payloads. `found` is set once it has seen one.
2. **Sent to the decoder.** It goes inside the sample, as it is. FirePlayer sends no HDR10+ separately (no
   `setParameters`).
   - When the TV, the setting or the film's own check says no, the payload type byte is changed (4 → 254), so the
     decoder skips it (masked).
   - A jump changes none of this. The samples after a jump go as before, from the keyframe.
3. **Taken by the decoder.** The decoder logs `updateFormatChanged` once a frame. After a stuck flush those lines stop
   and `FULL` comes once a frame instead: the decoder isn't passing HDR10+ on.
4. **On the TV.** The Samsung's badge said HDR10+ in both runs the owner watched, stuck or not ("Seen on the TV").
   A badge shows the TV took the signal as HDR10+. It doesn't confirm that the per-scene (dynamic) metadata kept
   updating once the decoder stuck. Nothing measured that.

FirePlayer's only part is that a jump flushes the decoder, which is what Media3 itself does. The samples, timing and
HDR10+ after a jump are the same however the decoder ends up.

## The fix
At a jump, the renderer releases the decoder and makes it afresh instead of flushing it. It does this only when all
three hold:
- the decoder is `OMX.MTK.VIDEO.DECODER.HEVC` and the device is AFTKRT;
- this decoder has been given at least one HDR10+ sample as it is;
- the film's HDR10+ still goes to the decoder as it is: found, not masked, gate PASS.

It uses Media3's own calls, `releaseCodec()` then `maybeInitCodecOrBypass()`: the pair Media3 uses for a decoder that
can't take a new surface. There is no new decoder management, no extra reads and no per-frame work.

Media3 still flushes in every other case:
- other decoders and devices;
- SDR, plain HDR10 and Dolby Vision decoders;
- HDR10+ masked for the TV, the setting or the film (a saved finding, or one made this play).

Kept as they were:
- the stream and its position;
- the sound, whose renderer flushes as before;
- subtitles and their delays;
- the frame pacer, which goes on as after any jump;
- VsyncFix;
- the HDR findings.

A decoder made afresh is flushed at the next jump until it has been given HDR10+. So quick jumps don't remake a
decoder that hasn't started yet.

`Hdr10PlusRenewTest` has 8 tests: decoder and device, given HDR10+ or not, masked, gate, a new decoder, quick jumps.

## On the TV
Tested on 10 Dec in the evening, with the TV idle:
- 1.0.464 and 1.0.465 played the same copy (the 93.9 GB HDR10+ Remux), two runs each.
- 1.0.466 (the R8 experiment) ran once more on that copy. It doesn't have this fix, so it flushes like 1.0.464.
- Every run made the same jumps from the film's resume point: +10 s, −10 s, three quick jumps (+10, −10, +10,
  2.2–3.4 s apart), then −30 s from three quick presses.
- Subtitles were off.

### The decoder's HDR10+
Counts per 10 s; every frame would be 240.

| Build | After the quick jumps |
|---|---|
| 1.0.464 | `FULL` 165–240 a run, no `updateFormatChanged`, until the film was left |
| 1.0.465 | No `FULL` at any jump. `updateFormatChanged` came back after every jump, up to 245 |
| 1.0.466 (no fix) | `FULL` up to 240, no `updateFormatChanged`, to the end of the capture |

Both runs with the fix were free of the stuck state. This comes from the decoder's log, not from the TV's picture.

### First picture after each jump (ms)
| Build | +10 | −10 | Quick (three) | −30 | Dropped |
|---|---|---|---|---|---|
| 1.0.464 | 1,071 | 395 | 329, 1,792, 213 | 373 | 0 |
| 1.0.464 | 1,092 | 925 | 243, 256, 1,905 | 415 | 1 |
| 1.0.465 | 972 | 485 | 1,481, 1,330, 1,264 | 487 | 0 |
| 1.0.465 | 1,091 | 687 | 1,886, 1,571, 524 | 629 | 1 |
| 1.0.466 (no fix) | 1,255 | 735 | 1,229, 1,145, 2,343 | 265 | 2 |
| 1.0.465, plain HDR10 copy (flushed) | 611 | 321 | 274, 1,921, 914 | 684 | 1 |

What the table shows:
- Every jump started with nothing loaded ahead ("rebuffer start … ahead=0ms after a jump"). Most of each time is the
  network's.
- Sound was +0 ms from the picture at every jump, on every build.
- Making the decoder afresh took 111–251 ms. All 12 jumps on the HDR10+ copy remade it.
- Three quick presses still made one jump (the −30 column).
- Single jumps showed no difference: median 658 ms made afresh (n=6), 735 ms flushed (n=9, 1.0.464 and 1.0.466).
- One 1.0.465 run also stalled once in normal play, away from any jump. The copy was arriving at 0.80× its bitrate,
  so the network caused it.

Quick jumps were slower with the fix in these runs. The samples can't say by how much:

| Quick jumps | Range | Median | Under 0.6 s |
|---|---|---|---|
| Made afresh (1.0.465) | 524–1,886 ms | 1.41 s | 1 of 6 |
| Flushed (1.0.464) | 213–1,905 ms | 0.29 s | 4 of 6 |
| Flushed (1.0.466, the same evening) | 1,145–2,343 ms | 1.23 s | 0 of 3 |
| All flushed runs on this copy | 213–2,343 ms | 1.15 s | 4 of 9 |

The median cost is between about 0.3 s (against all flushed runs) and 1.1 s (against 1.0.464 alone). One possible
cause, not shown: the new decoder sets up its 4K picture buffers again while memory is tight.

### Memory and decoders
- Each run had one active HEVC decoder at a time. Each new one was added as the one before was removed, and the last
  was released when the player was left. That rules out active decoders piling up. It doesn't rule out every memory
  effect of a remake: a short overlap while the new decoder sets up its 4K picture buffers, or memory held in Fire
  OS's media process, which FirePlayer's figures don't include. Neither was measured.
- Over a run with six remakes, FirePlayer's RSS plus swap went from 232 MB to 204 MB. It didn't grow.
- Android stopped background apps for memory at film starts on both builds. It stopped three more when the player
  was left after one 1.0.465 run. It didn't stop FirePlayer in these runs (it did once on 11 Dec; see below).
- "Activity pause timeout" when the 4K player is left shows on 1.0.464 too.

### Only the HDR10+ path
These were checked on 1.0.465 with two films:
- the 45 s gaps clip, which has 12 frames without HDR10+ at 15.0–15.5 s;
- the plain HDR10 copy.

| Case | What happened |
|---|---|
| HDR10+ masked during the play | Masked at 15 s, then six jumps. All were flushed; none made the decoder afresh. |
| Masked from the saved finding (the clip played again) | Masked from the first frame. Six jumps, all flushed. The decoder was released once, when the player was left. |
| Plain HDR10 (Dolby Vision profile 7 played as HDR10) | All jumps flushed. One decoder from start to finish. |

## The same build both ways: 1.0.468 (10–11 Dec, TV idle)
1.0.468 has the fix and a test-only switch (4bf953c, not for merge): `adb shell setprop debug.fireplayer.hdr10plusjump
flush` makes jumps flush as before; `renew`, the default, makes the decoder afresh. So both ran in one build, from the
same positions. PGS subtitles (English SDH, read as text) were on unless said otherwise. The switch was cleared when
1.0.469 went on.

### Seen on the TV
The owner watched two runs without being told which was which. Each run: +10 s, +60 s, three +60 presses 3–5 s apart,
−60 s.

| Run | Black flash | Picture after jumps | Subtitles | TV's badge | Decoder's HDR10+ |
|---|---|---|---|---|---|
| 1: made afresh | none | clean | on time | HDR10+ | on every frame |
| 2: flushed | none | clean | on time | HDR10+ | stuck (`FULL`) from the quick jumps to the end |

- The badge said HDR10+ in both runs, including while the decoder was stuck. So it doesn't tell the two states apart,
  and it doesn't confirm that per-scene metadata kept reaching the TV after the decoder stuck. Nothing else differed
  in what was seen.
- Run 2 seemed smoother to the owner. The runs weren't alike, though. Run 1 played with the buffer cut to 48 MiB (Fire
  OS called memory critical and stopped 18 apps); Run 2 had 112 MiB. Run 1's +10 s jump loaded again (3.8 s to
  playing again); Run 2's was already loaded (0.2 s). Neither run dropped or repeated a frame after a jump.

### Paired runs: made afresh, flushed, flushed, made afresh
+10 s, +60 s, three quick +60 presses, −60 s, from the same position. Each run started once the buffer had settled
(full size, 10 s or more ahead). Every jump loaded again from the network, even +10 s: nothing was loaded ahead at the
target. Times are ms from the jump: the first sample reaching the
decoder (the network), the decoder made afresh, the first picture, playing again (enough loaded to go on).

| Run | +10 s | +60 s | Three quick presses | −60 s |
|---|---|---|---|---|
| Made afresh | 350 / 183 / 690 / 1,587 | 1,353 / 202 / 1,549 / 2,662 | 3 jumps, 4–6 s apart (the TV swapping hard): made afresh in 219, 488, 602; pictures 1,546, 2,156, 2,241; playing 12,903 | 458 / 213 / 824 / 5,968 |
| Flushed | 389 / – / 564 / 5,553 | 304 / – / 567 / 1,820 | one jump: 1,119 / – / 1,295 / 4,404 | 946 / – / 1,144 / 6,121 (stuck from here) |
| Flushed (the same decoder, still stuck) | 920 / – / 1,114 / 2,165 | 374 / – / 594 / 1,887 | 3 jumps, 1.2–1.3 s apart: pictures 564, 1,230, 1,088; playing 4,412 | 240 / – / 396 / 1,177 |
| Made afresh | 2,435 / 239 / 2,679 / 4,446 | 416 / 190 / 785 / 2,354 | 3 jumps, 1.0–1.6 s apart: made afresh in 208, 137, 117; the second was passed over; pictures 693, 993; playing 5,807 | 2,079 / 206 / 2,402 / 3,217 |

What is the decoder's and what is the network's:
- Making the decoder afresh took 117–239 ms (488–602 ms while the TV swapped hard). Each time it was done before the
  jump's first sample arrived (305–2,435 ms), so the remake itself added no wait.
- First sample to first picture: median 323 ms made afresh (142–1,142, n=11), 192 ms flushed (156–310, n=10).
- Playing again took 1.2–6.1 s either way (12.9 s once, swapping): the buffer refilling from the network.

### Stutter after jumps
Frames in the first 20 s after playing again (two 10 s counts), by the player's own counts. Dropped: late frames Media3
drops. Repeated: a frame held for an extra refresh.

| Condition | Jump keys | Dropped | Repeated |
|---|---|---|---|
| Paired runs, made afresh | 8 | 5 | 13 |
| Paired runs, flushed | 8 | 0 | 3 |
| Seen runs, made afresh / flushed | 4 / 4 | 0 / 0 | 0 / 0 |
| Downloaded-subtitle runs, made afresh (11 Dec, a new process) | 8 | 1 | 0 |

- Nearly all of it came in the first 10 s; the second 10 s had at most 2 repeated.
- In the downloaded-subtitle runs, first sample to first picture was 196 ms made afresh (115–1,547, n=8): the same as
  flushed in the paired runs.
- So the paired runs' extra stutter and slower first picture after a remake didn't come back in a new process. Not
  explained. Two differences: the paired runs read PGS pictures as text right after each jump, and they ran 20–40
  minutes into a process under heavy memory pressure (the TV swapped hard during the first).

### Quick jumps
- Presses are gathered for 900 ms. Spaced 1.0–1.6 s apart, each made its own jump.
- Each jump made the decoder afresh unless the new one hadn't had HDR10+ yet: that one is flushed, as designed. Seen
  twice on 11 Dec, three presses about 1.1 s apart: made afresh, made afresh, flushed. HDR10+ stayed on every frame.
- Every remake was ready before the jump's first sample, so skipping remakes on quick jumps would have saved no time.
  Not changed.
- The film always ended at the last press's target. A jump passed over by a later one showed no picture.

### Subtitles
- PGS read as text: on time in the seen runs. After jumps, lines were late only on a position's first visit after a
  launch (208–672 ms, in runs made afresh); none went unread. Revisited positions were read at once from the reader's
  memory, both ways, so the two ways can't be told apart here.
- A downloaded English subtitle (11 Dec, made afresh at every jump): auto sync was sure of +9.4 s 4.6 s after it was
  chosen, by the film's own English text. Through four jump keys (five jumps) it kept +9.4 s; its checks after the
  jumps agreed within 0.4 s. A later periodic check tuned +9.7 s from 2:41:24 on, as it does.
- Then +300 ms by hand on the Delay stepper: +10,030 ms, from the +9,730 in use at the press. Auto sync stood aside for
  this subtitle ("set by hand"). After four more jump keys (five jumps) nothing had changed it: the Delay row still read
  +10030 ms.
- HDR10+ reached the decoder on every frame through both (226 s).
- Not seen: nobody watched the downloaded subtitle's timing on the screen.

### Fire OS stopped FirePlayer once (11 Dec, 00:13)
What happened:
- After 52 minutes in the player (one 1.0.468 process from 23:21), during the subtitle search and pick, Fire OS's
  low-memory killer stopped FirePlayer while it was in front.
- Its record says low swap and thrashing: 176 KB of 800 MB swap free, 29 MB of RAM free. FirePlayer held 259 MiB in
  RAM; its last PSS on record was 281 MiB.
- In the 8 s before, the killer stopped 11 other processes, among them the TV's keyboard, its HDMI input service and
  Tailscale. Most of their memory was already in swap, so stopping them freed little RAM. FirePlayer was then the one
  large process left.
- Nine seconds before, Fire OS's warning (74 MiB free) had stepped the film buffer down from 112 to 96 MiB.

The TV as a whole:
- Swap was spent from the start. As the film started FirePlayer read 238 of 799 MiB swap free; 13 s later the killer
  found none. 71 of its 72 stops in the capture came with swap under its 40 MB floor (the other: thrashing). They came
  in bursts all through the session, mostly Fire OS's own services, which restarted and were stopped again.
- Between Fire OS's 14 warnings, FirePlayer's free-memory readings stayed at 185–255 MiB, with no downward trend.

FirePlayer's own memory:
- Its Java memory didn't grow. After each of 127 full collections, the Java heap less the film buffer stayed at 46–52
  MB from start to stop, through 48 jumps, 30 decoder remakes, the PGS reader's loads and reads, and one exit from the
  player. From 00:09:25 the buffer was at its largest, 112 MiB.
- Nothing was retained after jumps, remakes or the reader. Allocation peaked at film starts with the reader's load
  (50–78 MB a minute) and in some jump minutes (30–60 MB a minute), made afresh or flushed alike; steady play ran
  11–17 MB a minute. In the 70 s before the stop it was 16–17 MB a minute, as in the 3 minutes before. The last jumps
  and remakes were 6.5 minutes before the stop.
- The next process (from 00:17), with a downloaded subtitle and auto sync, rested 8–10 MB higher (57–61 MB), flat for
  10 minutes. Its subtitle pick prepared the player again; that coincided with six native-memory collections in 4 s
  and a burst of the killer's stops. A coincidence in time only; no cause shown.

What caused it, and what isn't known:
- The TV ran out of swap and RAM as a whole. FirePlayer, in front, the largest process, with its buffer at its top
  size, was the last one the killer could free memory from. Nothing measured shows FirePlayer's own memory growing.
- Not measured: FirePlayer's native and graphics memory over the session, and its own swap; Fire OS's media process,
  where the decoder's buffers live; other apps' memory over the session; the killer's thrashing figure for this stop
  (its log line wasn't captured).
- So the remakes aren't shown to have caused it, and a part outside FirePlayer's figures isn't ruled out.
- Not tested: whether unchanged main (1.0.469) is stopped the same way under the same load. A lighter check on main
  is below.

### A light memory check on unchanged main (1.0.469, 11 Dec, 01:51–02:12, TV idle)
To see whether FirePlayer's memory or Fire OS's media processes' grow over a long play with jumps:
- Started as the stopped session did: a new process from Glass Home's Avatar card at 2:14:59, English SDH read as text.
- The paired-run jumps (to 2:16:00, +10 s, +60 s, three +60 s, −60 s) 1, 6, 11 and 16 minutes in. 20 minutes of
  play, 24 jumps. Main flushes the decoder at every jump; nothing here remakes it.
- Read every 60 s from Fire OS's per-process figures (`/proc`): no `dumpsys meminfo`, no forced collection.
- A stop rule was armed (a kill at oom_adj 250 or below, or the buffer cut to 48 MiB). It didn't trigger.
- It started with more room than the stopped session: 452 MiB free and 329 MiB of swap free, against 412 and 238.

| MB | Before (FirePlayer cached) | 1 min into play | Buffer at 112 MiB | Last 3 min | 1 min after leaving |
|---|---|---|---|---|---|
| FirePlayer: anon in RAM plus its swap | 72 | 218 | 231–250 | 204–206 | 57 |
| Fire OS's media processes: RAM plus swap | 24 | 28 | 28–29 | 27–28 | 23 |
| The TV's memory no counter names | 624 | 881 | 883–908 | 881–897 | 840 |

- The unnamed memory holds zram's compressed swap, graphics, and the decoder's and display's buffers. It rose about
  250 MB when 4K play began and stayed at 868–925 MB, with no trend; its peaks came in jump minutes.
- Java heap after full collections: 128–163 MB, no trend. With the buffer full, the rest was 43–51 MB, as in the
  stopped session (46–52).
- Swap traffic peaked in jump minutes: up to 322 MB in and 405 MB out in a minute.
- Fire OS stopped 3 cached apps (oom_adj 955–965) and warned once: the buffer went to 80 MiB, and was back at 112 MiB
  2.5 minutes later. In the stopped session's first 20 minutes it stopped 26 apps, down to oom_adj 500, and cut the
  buffer to 48 MiB.
- No frames dropped; 4 repeated, in 117 ten-second counts.
- The decoder's HDR10+ stuck (`FULL`) after the first round's quick jumps and stayed so to the end, as flushing does.

What it shows: under its conditions, FirePlayer's memory with its swap and the media processes' memory didn't grow
over 20 minutes and 24 jumps on main, and FirePlayer let go of it when the player was left. What it doesn't:
- It didn't test this fix's decoder remakes: main flushes the decoder at every jump.
- It didn't reproduce the earlier severe pressure. It had more swap free and far fewer kills, so whether main would be
  stopped under that load is still unknown.
- FirePlayer's native and graphics memory, and the decoder's buffers, aren't split out; they're only in the unnamed
  total.

### Sound: the 5.1 AC3 track at some starts (seen during these runs; not in the fix's code)
Avatar's starts with its 5.1 AC3 track instead of TrueHD 7.1, by build:

| Build | AC3 starts |
|---|---|
| 1.0.464, 1.0.469 (main) | 3 of 13 |
| 1.0.465, 1.0.468 (the fix) | 4 of 7 |
| 1.0.466 (R8) | 1 of 10 |

- How it happens, seen on unchanged main (1.0.469, 11 Dec, with Fire OS's HDMI lines): as the film started, the
  player switched the TV to 24 Hz. Fire OS reported no sound formats over HDMI from 01:51:57.9. The tracks were
  chosen at 01:51:58.6, inside that gap, and took AC3. The formats came back at 01:51:59.1, TrueHD among them; AC3
  stayed.
- On an older build (10 Dec), TrueHD was chosen first. In the gap (1–2.5 s) Media3 picked again and took AC3 (once
  E-AC3), and it didn't pick again when the formats came back. A start where the formats were already back chose
  TrueHD.
- Media3 picks the tracks again whenever the sound output's capabilities change (checked in 1.8.0). FirePlayer keeps
  no per-film track choice, only the preferred language. So it isn't a remembered choice.
- It is a fault already in main, not one the fix brought: issue #135. The 1.0.465 and 1.0.468 captures lacked Fire
  OS's HDMI lines, so the formats at those starts weren't seen.
- The fix changes no sound code. A change to video only can still shift when the 24 Hz switch falls against the sound
  output's start, so an effect on the odds isn't excluded: 4 of 7 against 3 of 13 is too few to tell (p ≈ 0.15).

### Not checked
- What the decoder's stuck state changes on the screen, and whether per-scene metadata keeps reaching the TV after it.
  The badge can't tell; the owner saw no difference.
- Memory a remake uses outside FirePlayer (Fire OS's media process).
- Live TV and Multiview weren't run. The change acts only when HDR10+ reaches the HEVC decoder.

### Left to decide
Unresolved, on hold. The stuck state isn't shown harmless. The fix keeps the decoder's HDR10+ after every jump.
Flushing left it stuck in the seen run and the first flushed paired run (the second carried that state throughout).
Against taking it now:
- its benefit to the picture isn't established: the badge said HDR10+ either way, and the owner saw no difference;
- in one condition, the paired runs, a remake gave a later first picture (+0.13 s median) and more stutter in the next
  10 s. A new process showed neither. Not explained.

Recommendation: keep it unmerged and unreleased until (1) the stuck state's effect on the picture is known and (2)
the paired runs' stutter is explained.

## Left on the TV by these tests: Avatar's downloaded subtitle and its delay
- On 11 Dec the tests downloaded an English subtitle for Avatar: Fire and Ash. It is listed under Other subtitles.
- Its delay was set by hand to +10,030 ms (+300 ms on the Delay stepper, from auto sync's +9,730). That turned auto
  sync off for that subtitle ("set by hand").
- Both are saved in FirePlayer; 1.0.469 kept the app's data. They were made by the tests. They are not the owner's
  preference.
- Not reset, so nothing changed without the owner knowing. The owner can set it back in the player's Subtitle delay
  window, or choose another subtitle.
- Put back before 1.0.469 went on: the subtitle in use (English SDH, the film's own PGS track) and the resume point
  (2:14:59).
