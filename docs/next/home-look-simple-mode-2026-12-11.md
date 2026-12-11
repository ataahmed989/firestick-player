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

(See below.)
