# Games in team colors, a games row on Home, and two older faults, 31 December 2026

Branch `claude/sports-art-17987431539031`, from main after the 1.0.503 release. Not released.

## 1. The two older faults

Both were in 1.0.501 and 1.0.503 (`sports-2026-12-31.md`, section 7).

- **The first film after a start could play its second-best sound.** The TV is asked for the film's refresh rate as the
  film opens, and about two seconds later its sound output is gone for a moment. A first film takes longer to read, so
  its sound was often chosen in just that moment: the TV seemed to take no TrueHD. What the TV takes is now read as the
  player is built, before another rate is asked for, and counts while the switch lasts
  (`SwitchTolerantAudioSink.DisplaySwitch`). Outside a switch nothing changed. When it matters the log says "The TV's
  sound is away while it changes its rate".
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
- **On a Fire TV:** not yet.

## 5. What it costs

Not measured yet on a Fire TV. The app's file is 20.87 MB (1.0.503: 20.85 MB).

## 6. Not known yet

- The Fire TV Stick 4K Plus: nothing here has run on it.
- Picture and sound by eye and ear.
- The channel list's fault on a real portal: it can't be brought about at will. The tests play the portal's part.
