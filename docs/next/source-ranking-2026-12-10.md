# Source ranking and automatic picks, 10 December 2026

Branch `claude/source-ranking`, from main after the 1.0.459 release. Test build 1.0.460; not released.

## 1. One rule of what may be picked by itself

**Before:** "Best for this TV" was the first cached copy, even one that showed no picture here, which Play then
skipped; Play, the next episode, a switch and Ask / Switch / Keep each had their own filter. A copy over the viewer's
own limit was only "likely not", so Play could still pick it.

**Now:** `PlaybackSource.eligible` is the one rule, used by the Best, Play, the next episode, Next source and a switch
(`SourceRank.nextOrder`), Ask / Switch / Keep's lighter copy, and the wait for a first playable copy.
- **Never picked by itself (`TvFit.RULED_OUT`):** showed no picture here; wasn't the whole film or episode; Dolby
  Vision profile 5 on a TV without Dolby Vision (a known profile only); over the data-rate limit or the top
  resolution the viewer set in a Custom plan, by a rate measured or stated. Also, as before, not cached and cinema
  recordings.
- **Only a doubt (`TvFit.LIKELY_NOT`, last but still picked when nothing else is):** buffered here lately (the
  connection, not the file); a name saying only "DV"; an estimate over the limit ("May be over your 50 Mb/s limit");
  taller than the TV reports in Automatic.
- **Kept:** a pick by hand plays anything; exact-file Resume plays its file (also over a limit); a debrid fetch is
  still asked first, and never offered for a copy ruled out.
- **When every cached copy is ruled out** (all over a Custom plan's limit, say), Play now says so: "No cached source
  suits this TV and your limits. Choose one in Sources." It said "No cached source worked" though none was tried.

## 2. The preferred bitrate is a range

- Within ±1/12 of the preferred bitrate (55–65 Mb/s at 60, 82.5–97.5 at 90) every rate ties, so the steps after it
  decide: source kind, HDR10+, IMAX, language, sound, a smooth play here, then size. Resolution and the HDR this TV
  shows still come before the rate.
- Outside it, bands of 1/30 of the target (2 Mb/s at 60) from the range's edge; a Mb/s above counts 0.8 of one below.
- A rough rate (a season pack's share estimated, or a size over an assumed length) ties over twice the range
  (50–70 Mb/s at 60); past that it counts from the same edge as any rate, so its doubt never brings it nearer. It
  never starves a copy's resolution. A measured rate, or a stated size over a known runtime, still can.
- An unknown rate comes after copies within two bands of the range and before those further off; under a copy that
  played well at a measured rate; a pack's total only, under every copy of a known rate (as before).
- No shared historical speed and no startup probe: the bitrate as set.

## 3. What a play measured, without the TV it played on redefining the file

- **Measured over the name:** the picture's size (`heightOf`: a "2160p" that is 1920×1080 is listed and ranked as
  1080p, and moves to the 1080p kind; 3840×1600 is still 4K), the HDR its track declares (an "HDR10" that is SDR or
  HLG), Dolby Vision the name left out, and the sound track heard (codec, Atmos, channels; Details adds "measured
  here" only when it differs from the add-ons' words).
- **Dolby Vision stays Dolby Vision** whatever decoder played it here. Its profile and base layer as read (8.1 HDR10,
  8.4 HLG, 8.2 SDR: `SourceFacts.dvSignal`) are kept beside it, so a TV without Dolby Vision shows the base layer and a
  Dolby Vision TV the Dolby Vision. Before, a play on the HEVC decoder turned the file into HDR10 for good.
- **A film's file of no index whose size isn't the row's** (a collection's other film): none of its picture or sound
  is taken, as for its size before.
- Rows, Details (Picture, Sound), the Best's reason and the ranking all read the same facts (`asPlayedHere`;
  `fileHdr` for Details' "as the file is" line).

## 4. Ranking again, only when it matters

- `MeasuredRerank` compares what ranking reads of the copy (`Facts`): the picture's size and HDR, Dolby Vision, sound,
  exact size, rate to the Mb/s, a starved picture, buffered or lost frames lately, set aside. Against what was kept
  before the play and at each save since.
- Not for its date, time watched, a rate's decimals, the picture's rate drifting as the file loads, or the same
  HDR10+ finding twice. Before: once every play, whatever changed.
- Ranking again never changes the copy playing. A copy read ahead in a playlist is only kept (as before).
- A row that moves to another kind keeps focus by its copy (`LongList.standIn`, `SourcesModel.focusKey`).
- This TV (Job 1) already ranks again only when the plan changes; Custom plans and Off choices are kept.

## 5. The next episode

`SourceRank.keepOn`: the last episode's release group goes on only among copies that play as well here (as likely to
play, as cached, language as known): so at 1080p beside a 4K Best, but not when its copy buffered here. Anything less
than its release (the same add-on, the same kind) only among copies as good as the first (resolution and HDR too).

## 6. Removed

- The "Lighter 4K: your connection keeps up with it" reason: nothing has produced it since the shared speed cap went.
- Two tests of the old "rank again every play" rule, and one of the old "the nearer rate wins, even over a remux"
  rule (replaced by the new rules' tests). Other old tests changed only where the rule did: a copy set aside or over
  an explicit limit is now ruled out, a Dolby Vision file played as its base layer keeps its Dolby Vision, a rough
  estimate no longer moves a resolution, and HDR10+ now decides within the range.

## 7. Before and after

The same copies ranked by the 1.0.459 rules and by these (`RankExamplesScratch`, run on both and not kept; a TV with
HDR10, HDR10+ and HLG, no Dolby Vision, preferred bitrate 60 Mb/s). Rates are each copy's.

| Example | 1.0.459 (Best first) | Now (Best first, and why) |
|---|---|---|
| 1. WEB 64 Mb/s, Remux 56 | WEB 64, Remux 56 | **Remux 56**, WEB 64 (both in range: the source decides) |
| 2. HDR10 WEB 61, HDR10+ WEB 58 | HDR10 61, HDR10+ 58 | **HDR10+ 58**, HDR10 61 (in range: HDR10+ decides) |
| 3. 60, 69, unknown, 49, 85 | 60, unknown, 69, 49, 85 | 60, 69, unknown, 49, 85 (69 is within two bands of the range) |
| 4. Episode: 4K pack share ≈1.4 GB (≈4 Mb/s), 1080p 3.0 GB | 1080p ("less picture data") | **4K** (an estimate never moves a resolution) |
| 5. Episode, no runtime: 4K 2.0 GB, 1080p 3.0 GB | 1080p | **4K** (a size over an assumed length is rough) |
| 6. 4K that showed no picture here, 1080p that buffered | 4K (no picture) as Best | **1080p** as Best; the 4K ruled out |
| 7. Custom plan, 50 Mb/s limit; copies at 76 and 80 | 76 as Best ("likely not") | **No Best**: both ruled out; Play asks you to choose |
| 8. "4K" measured 1920×1080 here, real 4K at 40 | the "4K" | **Real 4K**; the other listed as 1080p |
| 9. "HDR10" whose track declared SDR, real HDR10 | the "HDR10" | **Real HDR10**; the other listed without HDR |
| 10. DV profile 8 played on the HEVC decoder, on a Dolby Vision TV | listed "HDR10" | listed **DV**, first by its Dolby Vision |
| 11. DV 8.2 (SDR base) played here, on this TV | no HDR | no HDR (unchanged) |

## 8. Measured on the TV (Fire TV Stick 4K Max, idle)

Before: the 1.0.459 release. After: 1.0.460. Both measured soon after their install (no background compilation yet:
the long-installed 1.0.457 started in 596–810 ms). The same walk each time: a cold start, the navigation walk
(Continue Watching, rows), a series' title page, its Sources (45 copies) and a page down, back out. Every step was
checked on screen first.

| | 1.0.459 | 1.0.460 |
|---|---|---|
| Cold start to Home (`am start -W`) | 767, 823, 848 ms | 792, 798, 823 ms |
| First start after install | 1153 ms | 1076 ms |
| CPU in the first 20 s, all threads / main | 2.84–2.94 s / 0.95–0.99 s | 2.86–2.91 s / 0.95–0.98 s |
| RSS after the start | 144–147 MB | 141–147 MB |
| Home rows, 5 down | 80 frames, none janky | 79 frames, none janky (3 runs) |
| Title page open | 42 frames, 19% janky (1 run) | 21–22 frames, 19–90% janky |
| Sources open | 17 frames, p90 150 ms, p95 300 ms | 17 frames, p90 150 ms, p95 200–250 ms |
| Sources, a page down | 130 frames, 0.8% janky, p90 9 ms | 128–129 frames, 0.8% janky, p90 9–10 ms |
| Resume of a film: link, first picture | +4.1 s, +8.2 s (1.0.457) | +4.6 s, +7.9 s |
| A replay of a copy already measured | the list ranks again (once each play) | `measured kept … rerank=n` |

- The title page's frames vary from run to run on every build (1.0.457: 33–84% janky); ranking runs on its own
  background thread (`FirePlayerSourcesRank`), not the main one.
- RSS on the title page first read 183–190 MB on 1.0.460 against 162 MB in the release's single run, but that run's
  reading was on an episode page, not the series' title page: not the same screen. Checked again the same evening with
  one walk on each build (Avatar: Fire and Ash, 4K HDR10+): a cold start; the title page from its Continue card; its
  Sources (845 copies), a page down, back; the title page opened again 3 times; 60 s of the film (no seek), back.
  `main` (1.0.461) and this branch (1.0.462) were both CI builds installed as updates just before their runs, with the
  same compile state (speed-profile, at install); 1.0.460, installed hours before, was run too. RSS, MB:

  | | main 1.0.461 (2 runs) | branch 1.0.462 (2 runs) | branch 1.0.460 (2 runs) |
  |---|---|---|---|
  | Home after a cold start | 152, 152 | 147, 182* | 153, 164 |
  | Title page, 5 s after it opens | 249, 219 | 235, 225 | 220, 221 |
  | Title page after its Sources | 178, 177 | 172, 185* | 182, 188 |
  | Home after 3 more title page visits | 191, 188 | 183, 196* | 195, 199 |
  | Back on the title page after 60 s of the film | 107, 115 | 103, 117 | 113, 119 |

  \* That run's start had the Live TV refresh working (15 s of CPU, a 31 MB Java heap at Home).
  - PSS with the Sources window just closed: Java 12.4–14.7 MB, native 59.5–61.5 MB, graphics 73.1–73.7 MB on every
    build. 1.0.460's higher totals were in code and system pages (install state), not in what the app holds.
  - Each title page visit (open, back) adds about 5 MB of RSS on every build (native and graphics: pictures and their
    textures), and the film's start lets it all go (103–119 MB after the film on every build). Whether it levels off
    after many more visits without a film wasn't run.
  - The film on every build: 0 dropped frames in 60 s, an 85 MiB film buffer, the same memory steps, and HDR10+ on
    every frame of the decoder's output.
- The series' Sources list and its Best were the same on both builds: none of its copies falls under a changed rule.
- No crash or FirePlayer error in the session's log.
- How the baseline came to be the release: the walk on the 1.0.457 test build landed on FirePlayer's own update offer
  and installed 1.0.459 (an in-place update, data kept). The walk now checks the screen before every step.

## 9. Not verified on the TV (unit tests only)

- A list ranked again while its Sources window is open: focus kept by its copy, the copy playing never changed.
- An HDR10+ fallback changing words, rank and reason once; Dolby Vision kept for another TV; a wrong name put right by
  what a play measured (no such copy was played in the session).
- A Custom plan's limits and the new "No cached source suits…" message (the TV's plan is Automatic).
- The next episode's release continuity, and a copy read ahead in a playlist (kept only, as before).

## 10. Proposal, not built: starting before every add-on answers

From a title page, Play waits until every add-on has answered (or timed out), unless OK is pressed again or a Continue
card names its add-on. It could start as soon as the Best so far is cached and in the top tier (resolution and the HDR
this TV shows), when the add-ons still looking rarely beat that. To measure first: how often the last add-on to answer
changes the Best, and how long it takes, over a week of plays (from the existing "ahead:" and start lines).
