# HDR10 static metadata: what reaches the TV (findings, 10 Dec)

**Status: a read-only investigation. The experiment it proposed (giving each film's real values to the decoder) is
deferred by the owner: its visual benefit is unproven and the approach covers few files. Nothing was changed. These
findings don't show that correcting the values would never help; they show what is sent today and where real values
could come from.**

## What FirePlayer sends today
- Every HDR film in the logs so far is Dolby Vision based, and each gets FirePlayer's generic values
  (`DvBaseLayer.genericStaticInfo`): P3-D65, mastering 1000 / 0.0001 nits, MaxCLL 1000, MaxFALL 400.
- The copies seen:
  - Avatar: Fire and Ash: 93.9 GB profile 7 (HDR10+), 89.7 GB profile 7 (HDR10 only), 64.5 GB 8.1 (HDR10+ masked for
    gaps), 46.8 GB WEB MP4 8.1.
  - The Odyssey: 90.5 GB and 97.9 GB 8.1.
  - Harry Potter and the Prisoner of Azkaban: 78.1 GB 8.1.
- Checked on the TV: the HDR badge only. How bright the picture looks was not judged.

## Where real values could come from, and the limits found
- **The container.** MKV: MasteringMetadata, MaxCLL and MaxFALL. MP4: `mdcv` and `clli`. Media3 1.8.0:
  - MKV: it needs the complete MasteringMetadata block.
  - MKV: a missing MaxCLL or MaxFALL defaults to 1000 / 200.
  - MKV: MaxCLL and MaxFALL that come without the block are dropped.
  - MKV: the minimum luminance is rounded to 0.
  - MP4: `mdcv` and `clli` are read, and missing fields become 0.
- **In-band SEI** (137 mastering, 144 light level):
  - Test clip `gaps.mkv` carries both in-band but has no container block.
  - When FirePlayer submitted nothing for it, SurfaceFlinger showed types=0: in-band values don't reach Android's
    standard path.
  - Whether MediaTek's own path reads them can't be seen without root.
- **Dolby Vision RPU level 6** (MaxCLL, MaxFALL, mastering range) sits at the end of the first frame. First-frame byte
  offsets of the files above: 153 KB, 398 KB, 14 KB, (MP4), 9 KB and 11 KB.
  - FirePlayer's MKV head read is 64 KB, so only some files have level 6 in what is already read.
  - A hybrid's RPU likely comes from another release than its base layer, so its values may not describe that picture.
- **HDR10+ masking** changes only the payload type byte (4 → 254). SEI 137 and 144 are left as they are.

## What it would take
- An A/B on the Samsung with the owner watching: the same scene with the generic values and with the film's own.
- Only then a design. Not built.
