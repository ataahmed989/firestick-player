# Games in team colors, a games row on Home, and two older faults, 31 December 2026

Branch `claude/sports-art-17987431539031`, from main after the 1.0.503 release. Not released.

## 1. The two older faults

Both were in 1.0.501 and 1.0.503 (`sports-2026-12-31.md`, section 7).

- **The first film after a start could play its second-best sound.** The TV is asked for the film's refresh rate as the
  film opens, and about two seconds later its sound output is gone for a moment. A first film takes longer to read, so
  its sound was often chosen in just that moment: the TV seemed to take no TrueHD. Then the film's simpler track played,
  or the stick decoded the TrueHD one itself, without its Atmos. What the TV takes is now read as the player is built,
  before another rate is asked for, and counts while the switch lasts (`SwitchTolerantAudioSink.DisplaySwitch`).
  Outside a switch nothing changed. When it matters the log says "The TV's sound is away while it changes its rate".
- **A portal's channel list could be stored short.** The portal's own count now tells a list's end from one that broke
  off. An empty page long before the end is asked for again, twice at most. A list that still breaks off never takes a
  fuller one's place, the playlist's status says how many of how many came, and the update is tried again soon. The
  limit of 1,000 pages is gone; as many are read as the count needs (`StalkerParser.Paging`, `StalkerSync`,
  `SyncPlan`).

## 2. Sports: the banner and the cards in the two teams' colors

- **The banner** is drawn by the film pages' own hero (`HeaderArt`): the same part of the page, the same fades at the
  left and below. One side's color flows into the other's, the two crests stand on them with names, records and the
  score or "@", and the title, pods and place line stand where a film's do. Beside the live picture the colors stay
  left of it.
- **The cards** are split between the two colors and as large as Continue Watching's. In Live TV search they are small.
- **The colors** (`TeamColors`) come with the schedules already read: a team's and its second one. They are made even, so
  white words can be read on every one, and two sides can always be told apart: when both have the same color, one takes
  its second. A side in black, white or silver has a neutral ground. Tennis has the colors of a court.
- **What it costs:** the banner's ground is a drawing of 18 KB, made off the main thread for each game chosen and let go
  of with the page. The two larger crests are read once a choice has stood for a moment. Nothing more is asked of the
  scores feed.

## 3. Home: Live & Upcoming

- **What's in it** (`SportsRows.home`): the games of the sports chosen in Sports, those on now first, then those to come
  by their start; at most 15. Followed teams come first among the games on now. College games only with a ranked or a
  followed team, as on Sports' page. When there are more games than room the competitions take turns, so a tennis day
  can't fill the row.
- **Where:** after Streaming Services. Someone who has their own order gets it there too. OK opens the game's page, Back
  comes back to the card.
- **Settings › Rows › Home:** hide and reorder as for any row; under the rows its own part: the sports and teams (the
  same window as on Sports), games from all my sports or my teams only, live and upcoming or live only.
- **When it isn't there:** no sports chosen, nothing on or to come, a kids profile.
- **When it asks the scores feed** (`HomeGames`): 2.5 s after Home is first in front, 1 s after it is again, each
  schedule once. It goes on every minute with a game on only while the row is in sight; out of sight, on another page
  and beside a film it asks nothing. With no sports chosen not even its classes are made.
- **At a start** it shows the games to come it had the last time, from the TV's storage, and puts the live ones in front
  when they are heard. A row that would push away the one the viewer is on waits until they move.

## 4. Tested

- **Unit tests:** 3,326, none failed, 21 left out as before (1.0.503: 3,278). The new ones are offline, with made-up
  games and lists. In an earlier run beside two builds one timing test of the portal's sign-in failed; alone it passed
  six times of six, and its code isn't part of this.
- **On a simulated TV** (Android 11, 1080p; the scores feed answered from a copy of its real answers; playlists and
  streams made up), the pages in both looks, the shrunk build in Glass:
  - the banner and cards on all three tabs, on the pages of a game, a team, a player and a competition, beside the live
    picture and without it, in Live TV search; a finished game, one to come, one going on with scores of three figures;
  - Home's row: third by default and as the first row, beside the live picture, with all sports, with three followed
    teams only, live games only, tennis only, no sports (no row, and nothing asked of the feed), the feed out of reach
    (the games to come stay); a game opened from it, its channel watched, Back to the same card;
  - what the row asks of the feed: each schedule once at a start, then nothing for a minute and a half with Home left
    alone and the row out of sight.
- **On a Fire TV Stick 4K Max** (Fire OS 8, the shrunk release build, real playlists, real games going on):
  - Home as before without sports; choosing sports; the banner and cards with their scores moving on; a game's page with
    the channels that may show it; Back to the same card; Home's row in the viewer's own order of rows, a game opened
    from it, its channel full screen, the Guide on that channel's group; all of it beside the live picture; the row's
    settings; the row gone again once no sports are chosen;
  - an update of every playlist, portals among them: each list came and was stored whole;
  - **the first film's sound.** In 2 of 31 starts of 1.0.501 the sound was chosen inside the gap, the very first film
    after opening the app among them; in the others 0.1 to 1.6 s before it. (The track is called TrueHD either way:
    what matters is whether it goes to the TV as it is.) To hit the gap at will, a private copy held a film's first
    read back by 1.5 to 1.8 s. With the fix off the stick decoded the track itself and sent PCM, 3 starts of 3. With it
    on TrueHD went to the TV, 4 of 4, with no sound error until the film was closed. The picture came no later for it:
    the differences follow how far back the film had to be read from.
- **For later tests on a Fire TV:** never run `dumpsys media.audio_flinger` while a film's sound is passed through. With
  it run every second the sound output kept closing ("AudioTrack write failed: -6") and the film stumbled, with the fix
  and without it; in the starts without it that never came. Media3's own listener (`onAudioTrackInitialized`) says
  which sound goes out and disturbs nothing.

## 5. What it costs

On the Fire TV Stick 4K Max, both builds freshly installed, the same steps:

| | 1.0.503 | This, no sports chosen | This, five sports, the games row on Home |
|---|---|---|---|
| Cold start, median of 8 | 487 ms | 490 ms | not measured |
| 22 s on Home from its start: processor time | 3.22 s | 3.27 s | 3.44, 3.43 s |
| Memory on Home | 105 MB | 98 MB | 110, 101 MB |
| A walk over Home's rows: frames, late ones | 626, 41 | 626, 43 | 626, 36 and 628, 1 |
| The Sports page, a walk over its rows: frames, late ones | 774, 0 | | 996, 0 |
| The same: a frame's median time (16.7 ms is the limit) | 6.1 ms | | 9.8 ms |
| Memory on the Sports page, at once and 8 s later | 151, 147 MB | | 141, 142 MB |

- **Beside a live picture** three walks through Home's games row and others: some 417 frames of the channel each, none
  dropped.
- **On the Sports page** a frame takes longer than before, most likely for the banner: it's drawn over the whole width
  now and fades from one game to the next. Its numbers here are the private copy's, whose Sports code is the same. Right
  after sports were first chosen the page once held 180 MB; that wasn't compared.
- The app's file is 20.87 MB (1.0.503: 20.85 MB).

## 6. Not known yet

- The Fire TV Stick 4K Plus: nothing here has run on it.
- Picture and sound by eye and ear.
- The channel list's fault on a real portal: it can't be brought about at will. The tests play the portal's part.
- Seen in passing, the same in 1.0.501: after Back from a film started on Home's Continue Watching the menu opens a
  moment later instead of leaving the card highlighted. The player closes as Back goes down, and Home takes its release
  for a press of its own (`HomeActivity.dispatchKeyEvent`). Seen with keys sent over adb, not tried with a remote.
