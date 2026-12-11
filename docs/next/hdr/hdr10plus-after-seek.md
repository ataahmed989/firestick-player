# HDR10+ after a jump: the 4K Max's HEVC decoder (11 Dec)

**Status: a fix on branch `claude/hdr10plus-seek-fix` (f97a229, test build 1.0.465), from `main` at d85c797 (release
1.0.464). Not merged: quick jumps may be slower with it, and that is left to decide (see "On the TV"). What the TV
showed was not checked: the evidence is the decoder's own log.**

## What happens today
- On the Fire TV Stick 4K Max (AFTKRT), HEVC goes to `OMX.MTK.VIDEO.DECODER.HEVC`. While a film's HDR10+ reaches it,
  the decoder logs `updateFormatChanged` once a frame (24 a second for a 23.976 film).
- A jump makes Media3 flush the decoder (`MediaCodec.flush`), as it does for any jump.
- After some flushes the decoder logs `Hdr10Plus Buffer Header is FULL` on every frame, and its `updateFormatChanged`
  lines stop. It stays that way until the decoder is released: a new film, a copy switch or leaving the player.
- Not every jump does it. Single jumps 15 s apart recovered. Three jumps about 1.3 s apart left it stuck.

Measured on 1.0.462 (the same code as 1.0.464). The film was Avatar: Fire and Ash, the 93.9 GB Remux: a profile 7 base
layer with HDR10+, which goes to the decoder as it is. The fix was tested with the same jumps:

| Jump | First picture | Sound | Decoder's HDR10+ after it |
|---|---|---|---|
| +10 s | 581 ms | +0 ms | back to 24 a second |
| −10 s | 328 ms | +0 ms | back to 24 a second |
| +10, −10, +10, about 1.3 s apart | 251, 2141, 868 ms | +0 ms | FULL 24 a second, no format updates, to the capture's end |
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
4. **On the TV.** Not checked. Nobody looked at the Samsung's HDR10+ indicator, before or after.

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
- Every run made the same jumps from the film's resume point: +10 s, −10 s, three quick jumps (+10, −10, +10, about
  1.3 s apart), then −30 s from three quick presses.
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
- Each run had one HEVC decoder throughout. It was released when the player was left.
- Over a run with six remakes, RSS plus swap went from 232 MB to 204 MB. It didn't grow.
- Android stopped background apps for memory at film starts on both builds. It stopped three more when the player
  was left after one 1.0.465 run. It never stopped FirePlayer.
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

### Not checked
- The TV's picture: whether the Samsung showed HDR10+ before or after a jump, on either build.
- Whether a decoder made afresh shows a flash or a blank frame.
- Subtitle timing after a remake. Subtitles were off, though the change doesn't touch the text renderer.

### Left to decide
The fix kept HDR10+ going after every jump tested. Quick jumps may be 0.3–1.1 s slower with it. That trade-off is not
chosen here, so the branch stays as it is: not merged.
