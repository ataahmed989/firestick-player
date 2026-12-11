# Home look and Simple / Advanced Mode (overnight build, 11 Dec 2026)

Branch `claude/home-look-simple-mode`, from `main` 62aa224 (v1.0.471). Phase 1 (the look, both modes) and Phase 2
(Simple / Advanced Mode) are separate commits. Nothing here touches playback, buffers, Live TV recovery or pacing,
audio, VsyncFix, multiview, HDR10+, downloads, subtitle auto-sync or the memory-release paths.

## Phase 1: the look

### Focus: Icy Mist + Sky Rim

Every white-fill, blue-rim focus state now uses one look: a pale, frosted ice-blue fill under dark words and icons,
ringed in sky blue. That covers buttons, the players' controls, rows, the guide, Live TV's lists and the **widened**
rail. The collapsed rail keeps its white pill. Exact colours weren't given, so these are restrained steps from the
existing palette:

| Token | Value | Where it comes from |
|---|---|---|
| `focus_fill` (Icy Mist) | `#DFEBFA` | Between `badge_light_text` (`#E4EFFF`) and a frosted grey. |
| `focus_rim` (Sky Rim) | `#5AACF7` | The accent `#3D8BFF`, lightened and turned a little towards cyan. |
| Glass focus body | `#EEF5FF` → `#DFEBFA` → `#CCDDF4` | The same mist as a gentle top-to-bottom gradient, inside the sky ring. |
| `white_fill` | `#F4F2EE` | The white it replaced. Kept for the seek bubble and the collapsed rail, which aren't this kind of selection. |

The rail blends white into mist as it widens, and the sky ring fades in with the width, so the existing animation
carries the change with no extra loop. The labels and icons turn dark from halfway. Selected (not focused) states keep
the accent blue. The guide, Live TV's lists and Episodes' season pill draw the rim with their existing paint calls.

### Borderless full-bleed banner and clock pill

- Home, Movies and TV Shows have a borderless banner: no card surface or outline in either look. The picture runs to
  the right edge and melts into the page through eased edges on its left, bottom and (beside Live TV) right. These are
  masks on the picture's existing shader, so the picture's size and decode are unchanged. The bottom band that sat
  behind the buttons is gone; the picture's own eased edge does that job.
- The clock and date are a floating pill at the top right of every page: glass chip in the glass look, dark matte in
  the classic look. Sub-pages (My List, service and studio pages) keep their name or logo at the top left. The pill
  hides under a title page and under Search's live picture.

### Info pods and buttons

- The facts under the title, on the banners and on Movie and TV Show title pages, are rounded info pods, one fact
  each. The rating's star is a small drawing in the words' colour, not the yellow emoji. A title page's callout
  is the last pod.
- **Glass:** the pods use the glass chip, an existing preset.
- **Classic:** the pods and the pages' buttons (banner and title page pills and circles) are dark translucent matte,
  `#B3141820`, with a hairline rim of white at 18%. Selected, they take the Icy Mist focus. The players' controls keep
  their own resting look. The spec kept the fullscreen playback designs unchanged, so they only took the new focus.
- Shapes: pills, circles and pods are all capsules (round ends, radius half the height), so Resume, Play from
  beginning, Sources · N and the pods line up. `+ My List` and `••• Details` stay circles.

### Live TV on Home (Settings › Picture-in-picture)

A new first row, on by default (as Home always was). It only changes how things are shown; who owns playback is
unchanged:

- **On:** as before. Recent channels, or the live picture after leaving Live TV, sit at the right of Home's banner.
  The banner's picture fades out on its right too.
- **Off:** neither shows. Home lays out like Movies, and its banner uses the same decode size Movies' banner already
  uses. Leaving Live TV for Home stops the channel, so no decoder plays for Home alone. Search still gets the live
  picture (Keep live TV playing on Home and Search governs that).
- Turning it off while the picture plays on Home stops that picture only. A channel playing on Live TV itself, or in
  Search's corner, is left alone. Opening Home or turning it on never starts a channel. Recent channels are still on
  Live TV, as Channel History.
- When the setting changes, Home's pages are made again where the viewer was (`PagePlace`: the row, and each row's
  chosen card).

### Search and App Settings

Two columns of the settings groups, with the Search bar centred on one line above them. The D-pad order is
deterministic (see below).

### The players' Extra row (Down ▾)

- VOD: Subtitles and Audio are no longer repeated in the Extra row. They're the main row's.
- Live TV: Audio stays in the Extra row (the main row has Captions).
- Sizes, order and rules are unchanged. The row is centred, with more room between items (each item centred in a slot
  of up to 116 dp). Live TV's nine items in Advanced Mode already fill the row.

### A trade-off left as it was (needs your call)

"Headers pinned at the top on all pages" (Live TV on Home on), and "banners pinned on streaming service pages" (off),
can't both hold with the poster rows and live picture unchanged in size:

- A labelled poster row is about 316 dp tall.
- A pinned 228 dp banner under the 44 dp top bar leaves 252 dp.

So a pinned banner would cut every poster row. I kept today's behaviour:

- Home, Movies, TV Shows and the service pages scroll their banner with the page, whether or not Continue Watching
  is empty.
- My List keeps its pinned banner.
- The clock pill and the sub-pages' names stay put at the top.

Pinning more would need smaller poster rows or a shorter banner. Both are outside "keep unchanged".

## Phase 2: Simple / Advanced Mode

### Where it is, and what it changes

- **Where:** the first row under App's header: in Settings › App and in both players' menus. It reads Simple or
  Advanced. It's in the players' menus too, so a viewer can switch back from a film or a channel.
- **Per profile:** each profile has its own mode (key `simple_mode`, per profile). Every profile, new or already there,
  starts in Simple.
- **Nothing reset:** the mode only trims what's shown. No other setting is read, reset or written by it: playback,
  audio, subtitles, ranking, appearance and Custom TV keep their saved values.
- **Switching:** the rows, the pods and the Settings tab follow at once. The film or channel plays on: no restart and
  no decoder rebuild. The VOD menu's rebuild on close follows only a passthrough change, which the switch doesn't make.

### Info pods

- Simple Mode keeps its own choice (`chips_hidden_simple`). All five pods are hidden until changed in Settings › Look.
- Advanced Mode keeps the key every earlier version used (`chips_hidden`), so nobody's Advanced choice changes.
- Switching modes resets neither. Like the existing choice, both are app-wide, not per profile.

### What Simple Mode shows

- **Title page:** the technical stream line (which source Play would start, and how it's made) is left out. Its height
  stays, so nothing moves. Sources · N stays, and so do the wait strip and why the last play stopped.
- **VOD player:**
  - Main row: unchanged (it already was the six).
  - Extra row: Subtitle delay, Subtitle style, Display size, Screen dimmer, Sleep timer. Audio delay and Settings are
    hidden.
  - Menu, in its own order: This episode's Show details (Film details for a film) and Sources; Look's Glass look (and
    Glass refresh while it's on); Defaults' Subtitle language and Audio language; Play next episode; Statuses'
    Services and font; then App (the mode, Check for updates, What's new, Search and App Settings).
- **Live TV player:**
  - Main row: unchanged.
  - Extra row: Multiview, Audio, Subtitle style, Display size, Screen dimmer, Sleep timer. External PiP, Audio delay
    and Settings are hidden.
  - Menu: Search, Playlists & EPG, Remote's Channel ▲▼ and Previous channel, Glass look and refresh, Subtitle and
    Audio language, Live TV buffer, then App.
- **Settings tab and Search and App Settings:** the same as Advanced Mode, except TiviMate titles (in both) and Open a
  link (in the Settings tab; the drawer never listed it) are left out. Their settings keep working as set, and
  switching to Advanced lists them again at once. The tab is rebuilt in place, on the same row.
- **Focus:** if the Extra row item being hidden has focus, focus moves to the next item shown to its right, else its
  left. Coming back from a window whose button was hidden (Settings) lands on that neighbour.

### How I read the spec

- **"Settings Search":** the app has no search of its own over settings. The Search bubble in Search and App Settings
  opens title search. So I took Settings Search to be that drawer's list of groups, and Simple Mode trims it as above.
- **Item names:** "Subtitle & Audio language", "Glass look & refresh", "Check for updates & What's new" and "Channel ▲▼
  & Previous channel" are each a pair of existing rows, kept as they were.
- **Playlist episodes:** a playlist episode shows Show details once the show is matched with TMDB. It has no
  Sources window, so that row isn't there. A portal film shows Film details when TMDB is set up.

## Checks and measurements

### Tests and builds

- Phase 1 was tested on its own first (the UI, VOD, Live UI and shell suites, 1,523 tests). Its one failure,
  `VodSizesTest` (the banner's words block had grown), was fixed by the 4 dp gaps above.
- Full suite after Phase 2: 288 suites, 3,027 tests, 0 failures, 21 skipped.
- Test build 1.0.472 (CI run 459, `ba235b6`): release-signed, the same signer as the releases. Installed over 1.0.469
  at 05:34 with the TV idle.
- One fix followed (below), with its own test, then one follow-up build, 1.0.473.

### On the TV (1.0.472; classic look unless it says Glass)

| Check | Result |
|---|---|
| Home: full-bleed banner, pods, matte Watch now and Details, clock pill top right, Recent channels at the banner's right with no LIVE badge or mute icon | Pass |
| Focus: Details, the players' buttons and the widened rail in Icy Mist; the collapsed rail and the Continue card's white ring unchanged | Pass |
| FirePlayer opened with Live TV on Home on: Recent channels, no channel started, no sound | Pass |
| Live TV on Home off: no picture or Recent channels; the banner scrolls away with the rows on Home and Movies, and comes back with focus on the same card; My List keeps its banner; the clock stays | Pass |
| Turned back on: Recent channels back, nothing started (no channel in FirePlayer's log) | Pass |
| Title pages (a show and a film, Simple): pods with a white ★, Play in Icy Mist, Sources · N pod, round + and •••, no stream line | Pass |
| Search and App Settings: Search centred on top; 7 and 7 in Simple, 8 and 7 in Advanced (TiviMate titles back at once); Down from the last row goes to Search, Up from Search to the last row | Pass |
| Settings tab: 14 rows in Simple (no TiviMate titles, no Open a link), 16 in Advanced; a switch in Settings › App rebuilds it in place, focus kept on App | Pass after the fix below |
| VOD player (Avatar: Fire and Ash, 4K HDR10+, TrueHD 7.1): Simple's main row and five centred Extra items; Advanced's seven with Audio delay and Settings; pods 0 of 5 in Simple, back in Advanced as they were; the menu trimmed to its eight in Simple | Pass |
| Mode switched while the film played: menu trimmed at once, focus kept, no restart or decoder rebuild, position carried on. Dropped frames: 0 in each 10 s report, 3 in the minute I was moving through the menu | Pass |
| Live TV player: Simple's main row (Play/Pause and Go live only where their rules show them) and six centred Extra items with Audio; the menu trimmed to its eight, in order | Pass |
| Multiview: opened with 2 pictures; one picture's decoding error recovered by itself in 2.4 s; closing gave one channel back in 2.2 s | Pass |
| Glass on: Home, two title pages, the drawer, Settings and the Live player's rows rest in the Glass presets with Icy Mist on focus; pods and buttons are capsules of one radius. Turned back off, as it was | Pass |
| The other profile: opened in Simple (no TiviMate titles, Info pods 0 of 5); no Continue Watching, so focus starts on its first row and the banner's words fade under the lifted page, as before. Switched back | Pass |

Notes:

- Multiview's second picture has to come from another playlist while the first playlist's one connection is in use.
  1.0.466 does the same. My walk script stopped at "no Multiview picker" on both builds. That check is out of date
  (the picker is now the channel list), not a fault.
- The VOD controls hide after 5 s. My focus check takes about 3 s per UI dump, so they had sometimes hidden before a
  check. It looked like OK not showing them. With quick screenshots, they showed and stayed as they should.

### Found and fixed

- **The mode switched in the VOD player's menu didn't reach Home's Settings tab.** Back on Home, Simple Mode still
  listed TiviMate titles and Open a link, until something else rebuilt the tab. Home's Live TV controls were behind
  in the same way.
- **Fix:** Home applies the mode when it comes back from the player, only if it changed (`ModeRules.needsReapply`,
  with a test). Full suite: 3,028 tests, 0 failures.

### Measurements: 1.0.472 against 1.0.469, two walks each, same morning

The same walk as the R8 report: cold start, Home, the title page five times with Sources once, 60 s of Avatar from
2:15:00, back.

| | 1.0.469, a | 1.0.469, b | 1.0.472, a | 1.0.472, b |
|---|---|---|---|---|
| Cold start, TotalTime (ms) | 1,119 | 892 | 1,062 | 781 |
| PSS at Home (MB) | 124.5 | 145.2 | 112.1 | 112.0 |
| PSS, title page first open | 190.3 | 199.9 | 189.5 | 193.7 |
| PSS, title page after Sources | 167.1 | 185.3 | 148.4 | 151.0 |
| PSS at Home after four title pages | 192.6 | 211.9 | 175.6 | 175.1 |
| PSS at Home at the end | 171.2 | 153.4 | 159.9 | 141.5 |
| Janky frames, title page opens 1–5 | 23/32, 1/18, 2/18, 2/18, 1/18 | 27/32, 1/18, 17/19, 1/18, 1/18 | 7/27, 1/18, 9/18, 2/18, 2/19 | 23/32, 2/18, 17/19, 1/18, 1/18 |
| Film: first picture (ms) | 3,678 | 2,486 | 3,233 | 2,351 |
| Dropped frames in 60 s of 4K | 0 | 0 | 0 | 0 |
| Leaving the player (ms) | 1,506 | 1,276 | 1,290 | 1,267 |

- 1.0.469 has no R8 and 1.0.472 has, so the lower PSS is mostly R8's (code PSS 12.7–22.1 MB against 20.6–33.2). Against
  1.0.466, R8's own build (10 Dec walks in `r8-experiment.md`), 1.0.472 is within its range: Home 112 against
  108.5–118.3 MB, after four title pages 175 against 180–184 MB.
- The film buffer, its cut for low memory and what was loaded ahead behaved as in the baseline. These parts are
  unchanged.
- Live TV: a channel shown in 2,593 ms (1.0.469: 2,453 ms), with 49 threads at Home, 59 in the guide and full screen
  (1.0.469: 50, 60, 60). A "picture stopped" and a decoding failure were each recovered. The same streams' older logs
  show the same recoveries, so they aren't new.
- **Graphics memory, first title page.** In the walks, Graphics grew by about 16 MB at the first title page on 1.0.472.
  Older builds grew by that much later, at Sources. To check, I did two more cold starts on 1.0.472: Home, hold menu,
  title page, back.
  - Skia's GPU caches grew the same in both: 18.6–18.7 MB at Home, then 22.6–22.8 MB on the title page (its
    pictures), and 25.5–25.6 MB back at Home.
  - The ~16 MB block outside them was already there at Home in one cold start (Graphics 47.8 → 53.1 MB on the
    title page). In the other it came at the title page (32.2 → 54.3 MB).
  - So it's a block of graphics buffers whose timing varies from one start to the next, not something the new design
    keeps. After four title pages, Graphics was 71.4 and 68.5 MB against 77.0 (1.0.469) and 68.4 (1.0.466).

### Not tested

- Startup and the walk with Glass on: Glass was only checked by eye.
- External PiP, and Live TV's Advanced menu in Glass.
- Kids-profile limits beyond what the other profile showed.
- Movies and TV Shows for a profile without Continue Watching.
- HDR10+ fallback, downloads, subtitle auto-sync and Live TV recovery weren't changed, so they weren't tested beyond
  the playback above.

## Design round (test build 1.0.474)

Your list after 1.0.472, items 1–9 (6 was replaced by 7), in six commits on this branch, `6f28f8f` to `9b196dd`. Test build 1.0.474 (CI run 461, `9b196dd`), release-signed, installed over 1.0.472 with the TV idle and
data kept. 1.0.473 was never installed.

| Item | What changed |
|---|---|
| 1 | The settings drawer (Search and App Settings) is one column again, as before. |
| 2 | Focus as the Icy Mist + Sky Rim photo. |
| 3 | The banner's picture is a full-bleed hero, as in the concept art: from the screen's top, behind the rows, at the title page's size (960 × 540 px). Its own fade is baked in: dim behind the words, whole past them, gone before the first row. It scrolls up with the banner. Without Home's window it sits where the title page's backdrop does, so it stays put when Details opens. |
| 4 | Banner pods are rounded boxes; the parental rating is the details window's badge. |
| 5 | With the live picture, the hero is centred on the screen (beside Recent channels, its middle moves 80 dp left). The window keeps its size, 405 × 228 dp, and the hero leaves its place clear with the same rounded corners. |
| 7 | Page buttons and pods take the rail's glass (Settings › Look › Rail, cards & header), which gets a third row, Gray (default 70%), for the concept's gray glass. |
| 8 | Title page, both looks: pods, details and buttons laid out as the concept. Resume is a rounded box with its progress. The story is three lines, mostly behind the gradient. Sources is kept. |
| 9 | The classic look's background and gradient are a darker charcoal than the rail and buttons. |

Trade-offs:

- Memory: each hero picture is 2.07 MB. The banner's was 1.48 MB on Home with Live TV on Home On, and 2.05 MB on
  Movies and TV Shows. At most about three are held, during a rotation's crossfade.
- The hero is let go while the page is hidden or the player is in front, so it does no work during playback.

### On the TV (1.0.474)

Settings as found: Live TV on Home Off, Keep live TV playing On, Start with sound On, Glass Off, Simple Mode. Each was
put back after its check.

| Check | Result |
|---|---|
| Home without the window: the hero full-bleed, the words on its dark side, the rating badge in the pods | Pass |
| Home with Recent channels (Live TV on Home turned On for the check): the hero's middle between the words and the window; it runs behind the window's dark panel and is gone by Continue Watching | Pass |
| Home with the live picture: the hero centred; the window 405 dp wide as before; its corners rounded; nothing of the hero inside it (the black bands in it are the channel's own) | Pass |
| Movies: the hero at the title page's place, the pods with the rating badge | Pass |
| Title page, classic (The Odyssey): backdrop where the hero was; pods; story three lines ending "…"; Resume a rounded box in Icy Mist with its progress; Play from beginning; Sources; + and ••• | Pass |
| Glass on: Home and a title page (Avatar: Fire and Ash: three-line story, ✓ Watched pod) | Pass |
| Glass on, Settings › Look: Rail, cards & header shows Tint, Charcoal and Gray | Pass, but its name was cut to "Rail, cards & hea…" (fixed after the build, below) |
| The VOD player's menu: one column (This film, Look, Defaults, Playback, Statuses, App) | Pass |
| Mode switched to Advanced in the player's menu: Home's Settings tab listed TiviMate titles and Open a link on return; switched back to Simple from the tab, they left at once | Pass |

Frame timings (gfxinfo):

- Moving along Movies' row while the hero crossfades: 72–75 frames each time, 0 janky, 90th percentile 9–10 ms.
- Opening a title page from the hero: 29 frames, 1 janky. Movies at rest: 1 frame in 25 s.
- Closing the live picture's window: 2 of 28 janky (50th percentile 9 ms). The first close, right after my
  screenshots, had 26 of 27.
- Arriving on Home from Live TV with the picture: 68 of 75 janky (50th percentile 18 ms; GPU 18.5 ms). There's no
  baseline for this motion; it moves the full-screen picture into the window and the hero with it.

### Measurements: 1.0.474 against 1.0.472

The same walk as above.

| | 1.0.472, a | 1.0.472, b | 1.0.474, a | 1.0.474, b | 1.0.474, c |
|---|---|---|---|---|---|
| Cold start, TotalTime (ms) | 1,062 | 781 | 988 | 770 | 640 |
| PSS at Home (MB) | 112.1 | 112.0 | 99.1 | 93.5 | 107.8 |
| PSS, title page first open | 189.5 | 193.7 | 184.6 | 181.2 | 174.5 |
| PSS, title page after Sources | 148.4 | 151.0 | 142.4 | 138.8 | 138.9 |
| PSS at Home after four title pages | 175.6 | 175.1 | 176.7 | 172.3 | 175.1 |
| PSS at Home at the end | 159.9 | 141.5 | 139.7 | 139.9 | 140.2 |
| Janky frames, title page opens 1–5 | 7/27, 1/18, 9/18, 2/18, 2/19 | 23/32, 2/18, 17/19, 1/18, 1/18 | 2/38, 18/19, 1/18, 2/18, 1/18 | 5/32, 2/19, 16/19, 10/18, 1/18 | 26/33, 1/18, 2/19, 2/18, 2/19 |
| Film: first picture (ms) | 3,233 | 2,351 | 3,706 | 2,436 | 2,409 |
| Dropped frames in 60 s of 4K | 0 | 0 | 0 | 4 | 0 |
| Leaving the player (ms) | 1,290 | 1,267 | 1,789 | 1,339 | 1,455 |

- Graphics at Home: 31.0 and 31.1 MB in walks a and b (1.0.472: 32.3). In walk c it was 48.2 MB: the ~16 MB block
  of graphics buffers came before Home that time instead of at the first title page, as on 1.0.472 (above). That is
  also why walk c's PSS at Home is higher.
- **The 4 dropped frames (walk b)** all fell in one 10 s report. In those same seconds the system's low-memory killer
  stopped 7 background apps ("swap is low"), and the film buffer stepped down from 77.0 to 57.8 MB (its existing
  low-memory rule). Every other 10 s report was 0. Home's hero is let go while the player is in front, so it isn't
  the cause. A third walk (c) had 0 in every report; its film buffer stayed at 77.0 MB.
- Live TV walk: threads 51 at Home, 62 in the guide and full screen, 56 back on Home (1.0.472: 49, 59, 59). No
  recoveries or errors.

### Found after the build, fixed

- **Settings › Look (Glass on): "Rail, cards & header" was cut to "Rail, cards & hea…"** beside its three values
  ("40% · 80% · 70%"). It had two values before item 7. The values now carry one % at the end ("40 · 80 · 70%"),
  for every glass, which leaves the name room. Measured with the app's font against the row's width on the TV (about
  473 px, ±4): before, most values cut the name; now only values with at least two of the three at 100% could, by a
  few pixels. Tests updated first. It reaches the TV with the next build.

- **Added after the build:** each profile's Edit profile (Settings › Profiles › Manage profiles) has a Simple / Advanced
  Mode row: the same per-profile setting and row as Settings › App's.

### Not tested on 1.0.474

- The label fix (not in a build yet).
- Startup and the walk with Glass on.
- The other profile and a profile without Continue Watching.

## Second design batch (2026-12-11, test build 1.0.477)

The user's list, as built (tests first; nothing tested on the TV yet). Build 1.0.476 (run #463) stopped at the unit
tests: one test still pinned the banner's name at 28 sp; it now pins 34 sp, and 1.0.477 is the same code.

1. **Matte controls.** The banner's Watch now, Details and pods, the clock, Recent channels, and Search's Movies /
   TV Shows / Live TV pills and its bin rest on the collapsed rail's matte, so the banner's picture no longer shows
   through them.
   - Classic: the rail's own fill, solid (`matte_solid`, #10131A), with each control's outline as before.
   - Glass: the rail's tint over the wallpaper's blurred picture where the control is (`Glass.matte`). That picture is
     the one the glass already makes when the wallpaper loads, so nothing new is blurred, copied or kept: each control
     draws one more rounded rectangle when it is redrawn.
   - Focused, each looks as before: the matte fades out as the focus look fades in.
   - The title page's pods and buttons are unchanged (they weren't in the list).
2. **Banners on the other pages.** My List, the streaming-service pages and the Disney+ studio pages have Home's
   full-bleed banner and shade. A service's or studio's logo stays at the top left, inside the shade's strongest part.
3. **The fade by the rail.** The banner's shade fades in across its left edge: none where the page's background meets
   it, full strength 24 dp in, where the title, pods and story start (`VodSizes.headerShadeRamp`). Both looks, every
   banner. The title page's picture has its own baked fade and no separate shade, so it is unchanged.
4. **Page names** are gone from Home, Movies, TV Shows, My List, Search and Settings. Service and studio logos stay;
   See all keeps its own name.
5. **The live picture** carries on top right on every page but Live TV, in the same place however far the page
   scrolls (the rows are drawn around it).
   - Search and Settings have it where Search always had it. Settings' two columns are 232 dp (240 before), so they
     end clear of it.
   - Opening a title page closes it. My List's rows start lower (288 dp) while it shows.
   - Recent channels shows on Home, Movies and TV Shows only. The settings are now "Recent channels on Home, Movies
     and TV Shows" and "Keep live TV playing on other pages". Close focuses Recent channels' first channel there.
   - Every banner's picture centres beside the live picture, as Home's does.
6. **Focus** starts on Watch now on the banner-first pages (Hulu, Netflix, Prime Video, HBO Max, Apple TV and every
   studio page). Disney+'s own page still starts on its rows.
7. **Larger title logos.** The title's box is 66 dp tall (52 before); logos up to 220 dp wide on Home and 300 dp on
   the wider banners (205 and 240 before); a name without a logo 34 sp (28 before). A logo kept in memory is up to
   about 309 KB (about 195 KB before). The words still end above the buttons; they stay whole under a page lift of up
   to 26.8 dp (40.8 before). Rows that lift the page further (a first row of posters with its titles) already faded
   them.

## Third batch (2026-12-11): banners under the live picture, artwork clarity

1. **Banners under the live picture.** Pages without a Continue Watching row right under the banner (My List, the
   service pages and the Disney+ studio pages) keep the banner's whole width when the live picture comes
   (`PipRules.banner`: `UNDER`). The picture's 405 x 228 dp window lies over the banner's right part, where it is on
   every page, and stays there as the page scrolls.
   - The words, logo and pods are laid out as without the picture: nothing narrows, shrinks or fades. The words' column
     ends 13 dp left of the window.
   - The dots move left of the window (`VodSizes.pipOverDotsX`), clear of the buttons.
   - The hero's middle moves to the screen's centre, as before, and the hero is tinted to the shade's colour towards
     the window (`VodSizes.pipOverShade`). The tint starts 48 dp left of the window's edge and is whole 48 dp inside it,
     at the shade's own strength. It is drawn in the picture's own shader pass (`SRC_ATOP`), so it follows the picture's
     baked fades and never ends in a line; nothing more is drawn or kept.
   - Closing the picture runs the same motion backwards: the hero slides back right, the tint slides out past the right
     edge and the dots go back to the centre. Nothing is laid out again.
   - The banner's shading round the words now leaves the window's place clear (`HoleCut`, shared with the hero's
     picture), so it never darkens the live picture. That also holds on Home, Movies and TV Shows while their banner
     narrows.
   - My List's rows still start under the window (288 dp) while it shows, so no poster is cut by it.
   - Home, Movies and TV Shows are unchanged: their banner narrows beside the window.

2. **Artwork clarity** (the hero and the title page's backdrop).
   - Checked first:
     - metahub's `background/medium` is 1920 x 1080 for all 8 sampled titles (466-972 KB). Its `large` is the same
       file, and `small` is 480 x 270.
     - TMDB's `w1280` is 1280 x 720.
     - Both were decoded to 960 x 540 ARGB (2.07 MB). The 1920 sources were halved while read.
     - Both are drawn over a 1920 x 1080 px frame, so twice their size.
     - Only the frame's top 60% is ever seen: both bottom fades have cleared there.
   - Now only that top band is decoded, 1280 px across: 1280 x 432 ARGB, 2.21 MB (7% more), drawn 1.5 times its size.
     - The same files are asked for. No original or 4K picture is requested.
     - `ImageFit.band` reads only the band's rows (`BitmapRegionDecoder`). A 1920 x 1080 source's 1920 x 648 is read at
       full size, about 5 MB for a moment, then scaled down. A whole read is the fallback.
     - The fades are baked as shares of the band (`VodSizes.inBand`). The hero's and the title page's frames are the
       band's shape.
     - The preview is the same band at 320 x 108.
   - On the desktop, simulated with the 8 backdrops and the TV's bilinear scaling over the hero's visible area:
     - fine detail against the source went from 0.28 to 0.39;
     - PSNR went from 33.4 to 35.7 dB;
     - 1:1 crops are visibly sharper.
   - Unchanged:
     - posters and every size on screen;
     - the cache budgets;
     - the release paths: `ImageLoader.trim`/`trimLarger`, SpareRoom's `dropSpareKept`, and the hero dropping a
       picture once the next has faded in;
     - player buffers.
   - Checked on the TV (below): clearly sharper, so the larger decode stays.

### On the TV (1.0.478 against 1.0.474)

1.0.478 is the design batch (1.0.477) with both items above. It was installed over 1.0.474 with its data kept.

- **Banners under the live picture**
  - My List, Hulu and Disney+ keep the full-width banner under the window. The art sits centred between the words and
    the window, with the tint towards it. The dots sit left of the window.
  - Movies, TV Shows and Home still narrow beside the window.
  - Closing the picture on Hulu: focus goes to Details, and the banner slides back to full width with no tint.
  - Frame timing of that close (`gfxinfo framestats`):
    - The press itself is one long frame: 142 ms on Hulu and 70 ms on Movies (the old narrowing). That frame is where
      the live picture is stopped, the same step on both pages.
    - The slide then gets a new frame on every vsync for about 0.25 s, on both pages. Hulu's frames take longer to
      draw (about 41 ms from vsync to done, against 25 ms on Movies), but none is skipped.
  - The live channel used kept losing its picture ("This channel isn't sending a picture right now"). The log shows the
    provider ending its stream after 1 s and FirePlayer's own retry picking it up. That is the provider, not this
    build: neither item touches the live player.
- **Artwork clarity**
  - Sharpness: the same part of Avatar's title-page backdrop, captured from the TV, has about 70% more fine detail
    (mean absolute Laplacian 2.93 against 4.98). It is plainly sharper at 2x zoom.
  - Graphics memory: each hero or backdrop texture is 2.21 MB instead of 2.07 MB. In the GPU's cache, each new hero
    picture added about 2.5-2.7 MB of image textures, against 2.4-2.5 MB before. A crossfade holds two, so its peak
    is about 0.3 MB higher.
  - Hero sweep (5 cards right, then 5 left, 3 s each, after one warm-up run): 5 of 723 frames janky, against 0 of 741.
    The 90th and 95th percentiles are 9 and 10 ms on both builds. The first run straight after install had 73 janky
    frames, which was JIT warm-up (the cold start before it spent 0.67 s in the JIT pool).
- **Walks** (the same script as 1.0.474's three this morning: cold start, the title page five times with Sources once,
  then the 4K film)
  - The look wasn't the same: this morning's 1.0.474 walks ran in Classic, but by the afternoon Glass had been
    switched on at the TV. Two 1.0.478 walks ran in Glass. For a like-for-like check, a third ran in Classic, and Glass
    was switched back on after it.
  - Cold start: 1,199 and 899 ms in Glass and 687 ms in Classic, against 988, 770 and 640 ms. Older builds took
    892-1,119 ms.
  - Title pages: janky frames over the four repeat opens were 26, 7 (Glass) and 23 (Classic) of about 75, against 22,
    29 and 7. The first open varies the most on both builds (29, 21 and 3, against 2, 5 and 26).
  - Graphics after four title pages: 75.9 MB in Classic against 73.1-73.6 MB; 86.9-87.1 MB in Glass. Back at Home
    after the film: 58.8 MB in Classic against 53.9-54.1 MB; 64.7-65.1 MB in Glass.
  - Starting the film, in Classic: 343 MiB free, so the film buffer started at 77 MiB, as on 1.0.474 (345-362 MiB
    free, 77 MiB).
  - In Glass, the two starts had 316 and 322 MiB free, so the film buffer started at 64 MiB, "the least a film starts
    with". Same build, same afternoon, so the difference is the Glass look's own memory: its drawings (95) and its
    wallpaper are still held when the buffer is sized, and film mode lets them go about 0.2 s later. That order isn't
    new and wasn't changed here. Moving that release before the buffer is sized would change a memory-release path, so
    it waits for your call.
  - Release for playback: the pages' pictures and the pictures decoded ahead were let go at every start (in Glass, its
    drawings too), as on 1.0.474. 15 MiB came back for the film in Classic and 27-33 MiB in Glass, against 22-40 MiB.
- **The TV set was off** during the walks. FirePlayer couldn't read the TV, and the film never moved ("Still stuck",
  "HDMI sound output: none (the TV may be off)"). Its existing recovery jumped to the same spot, then built a new
  player, then showed its message. So 4K playback (dropped frames, what's loaded ahead, time to the first picture) and
  Live TV playback weren't compared.

## Fourth batch (2026-12-11): the banner's glass, the picture's corners, My List's titles, service banners

1. **Glass on the banner's buttons, pods, clock and Recent channels.** In the glass look, Watch now and Details, the
   facts' pods, the clock pill and Recent channels' window are now the rail's glass over whatever is behind them (the
   hero and its gradients), as the rail, the cards and the header are. Rail, cards & header's settings apply to them.
   - In the classic look they stay solid, in the rail's fill, as before.
   - The matte surfaces of the second batch (the rail's tint over the wallpaper's blurred picture) are gone from these
     four. Only Search's kind pills and bin keep them.
   - Nothing new is drawn: each is the rail's calm glass (`Glass.drawable`), one tinted rounded box.
2. **The live picture's corners.** They are now 12 dp, the main buttons' corners, instead of 22 dp (`PipBox.SHAPE`).
   - This holds on every page and for App Settings' picture.
   - The wallpaper's and the hero's holes, the glass outline and the rows' cut all use the same radius.
   - While the page scrolls, the rows are drawn round the picture's rounded shape (`clipOutPath`). Before, they stopped
     at a straight line at its left edge, so the page's ground showed in the corners beside the picture.
3. **My List.**
   - The chosen poster's title now shows under it, as on every other page.
   - The rows start at 211 dp, so the chosen row and its title show whole, with or without the live picture. They
     started at 246 dp, or at 288 dp under the picture.
   - The banner (186 dp) and its words are unchanged. The words end at least 12 dp above the rows.
   - With the picture on, the rows pass under its window and are drawn round it (the same cut as item 2).
4. **The service and Disney+ studio pages keep their banner's title.** This covers Hulu, Netflix, Prime Video, HBO Max,
   Apple TV and the Disney+ studio pages, but not Disney+'s own page.
   - Focus on the first row still lifts the page 77 dp.
   - The title logo now stays whole and still on the screen, 6 dp under the cut, in the room above Watch now and
     Details (`VodSizes.headerTitleShift`).
   - The facts and story fade out over about 13 dp of the lift, from where the words begin to move. They are gone
     before the title comes down to them (`VodSizes.headerDetailsAlpha`). They fade as one group, with no offscreen
     layer.
   - Only translations and alphas change; nothing is laid out again.
   - Every other page's banner is unchanged: its words fade out together, as before.
5. **A lighter cut round the picture (test build 1.0.480).** On the TV, 1.0.479's first scroll on Home under the live
   picture made the graphics chip take about 1 ms more a frame than 1.0.478, which put it at the 16.7 ms frame time
   (see below). 1.0.479 clipped nearly all the rows with the picture's rounded shape. The rows are drawn in pieces:
   - left of the picture the whole height, and below it the rest of the width, are plain rectangles again, as in
     1.0.478. The graphics chip clips those for free;
   - only two thin bands across the picture's columns, 12 dp tall at its corners (`VodSizes.pipLowBandTop`,
     `pipHighBandBottom`), take its rounded shape. That is about 2% of the screen instead of nearly all of it;
   - the rows still meet the rounded corners exactly as in 1.0.479. A test checks every spot of the screen for five
     places of the picture: each spot is drawn once or not at all, as the rounded cut wants.

### On the TV (1.0.479 and 1.0.480 against 1.0.478, glass look, live picture on)

Each build was installed over the one before, with data kept.

- **Cold start**, one each: 1,229 ms (1.0.479) and 1,340 ms (1.0.480). Earlier glass cold starts took 1,199 and 899 ms,
  so the spread is about 400 ms. Graphics caches at Home after the start were 23.3 and 23.1 MB.
- **Glass on the banner** (1.0.479): the clock pill shows the hero through it, (173, 173, 172) inside against
  (233, 229, 220) behind; so does Details, (85, 89, 93) against (85, 89, 89).
- **Screens:** the picture's corners meet the rows on Home and My List, with no ground showing. Hulu's shorter banner
  keeps the title above Watch now. My List's chosen poster and its title show whole. 1.0.480 looks the same as 1.0.479.

Home, Down from Continue Watching with the picture up (120 to 145 frames; medians in ms, 90th percentile after "/"):

| Run | Janky | Total | Render | Graphics chip |
|---|---|---|---|---|
| 1.0.478, its one run (long-running app) | 16 of 138 | 6.2 | 3.3 | 14.5 / 15.5 |
| 1.0.479, walk 1, just installed | 89 of 135 | 22.6 | 15.0 | 15.9 |
| 1.0.479, walk 2 | | 22.7 | 15.1 | 15.9 |
| 1.0.479, after 2 to 3 minutes of rest (2 runs) | | 22.8, 22.4 | 15.0, 15.5 | 15.8 / 17.1, 16.0 / 16.8 |
| 1.0.479, at once again (2 runs) | | 6.5, 5.9 | 3.3, 3.3 | 15.3 / 16.7, 15.8 / 16.7 |
| 1.0.480, walk 1, just installed | 102 of 136 | 22.6 | 15.5 | 14.8 / 15.6 |
| 1.0.480, walk 2 | 1 of 145 | 6.3 | 3.3 | 14.4 / 15.6 |
| 1.0.480, walk 3 (the picture was stuck by then) | 115 of 144 | 22.0 | 15.6 | 15.3 / 15.9 |

- The graphics chip's time a frame is back at 1.0.478's level with 1.0.480. With 1.0.479 it sat at the frame time.
- A slow render here is the render thread waiting for a free buffer: 12 ms of 15 in 1.0.479's measured runs. Some first
  scrolls still wait with 1.0.480 (walks 1 and 3). 1.0.478 has one run, which didn't wait, so whether it waits in the
  same conditions isn't known. The cause is not found.
- Home's second Down: 0 or 1 janky frames on both builds.
- Hulu, Down to the first row (the banner shortening): 4 of 36 janky on 1.0.480's walk 1 (10.3 ms), against 29 of 37
  on 1.0.478 (26.4 ms) and 24.6 ms on 1.0.479's walk 1. Back up: 0 janky.
- My List, Right along the row: 72 of 73 janky on 1.0.480's walk 1, just installed, against 64 of 72 on 1.0.479's
  walk 1. 1.0.479's walk 2 was smooth (9.3 ms). 1.0.480's walk 2 stopped before My List, on a key press that wasn't
  mine. Its walk 3 (61 of 72) ran with the picture stuck.
- Graphics caches went up to 85.5 MB in 1.0.480's walk 3, against 75 MB in 1.0.479's walk 2. 1.0.478's long-running
  app held 157 MB. These aren't comparable, because the app's age differs.
- No crash or freeze report (ANR) from FirePlayer in either build.

**The live picture stuck (6:34 to 6:44 PM).** It wasn't caused by these changes: nothing in this branch changes the live
player.
- The channel's provider kept ending the stream. FirePlayer reconnected 27 times in about 17 minutes, 4 times in the
  last 30 s.
- The hardware H.264 decoder then dropped about 20 frames a second. The picture stood still: on a solid red frame
  from about 6:34, then a solid green one from about 6:40.
- It is the stuck-decoder case of 10 Dec (`docs/next/live-frozen-picture.md` on `claude/live-freeze-proposal`). That
  proposal is still not implemented. I closed the picture at the owner's request.

Not tested on 1.0.480:
- Home after a rest, and My List with the app already running: the picture was stuck.
- The classic look on the TV: its code didn't change, and unit tests cover it.
- 4K film playback and full-screen Live TV: no playback code changed.
