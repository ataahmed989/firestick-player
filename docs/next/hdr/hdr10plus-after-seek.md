# HDR10+ after a jump: the 4K Max's HEVC decoder (11 Dec)

**Status: a fix on branch `claude/hdr10plus-seek-fix` (f97a229, test build 1.0.465), from `main` at d85c797 (release
1.0.464). Not merged. What the TV showed was not checked: the evidence is the decoder's own log.**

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
(pending)
