# Sports: the viewer's own logos, new game cards, its shortcut and its settings; Search's side. 1 January 2027

Branch `claude/sports-logos-179875907630135`, from main after the 1.0.505 release.

## 1. Sports' shortcut on the rail

- **With its card among Home's streaming services** Sports is one of them on the rail (`Shortcut`, `Services`): opened,
  it's the page opened last; it can be pinned to the first or the second shortcut, from its card (hold OK), from its
  settings, or under Settings › Rows › Service shortcuts. "Show streaming services on rail" off hides it too.
- **Without the card** it keeps the first shortcut, in place of what's pinned there. That one comes back with the card,
  and both windows say so. It's there even with the services switched off the rail: there'd be no other way to it.
- The pin that 1.0.503 and 1.0.505 kept in a setting of its own moves in with the others the first time it's read.

## 2. Logos sent from a phone

Settings › Sports › Team & League Logos › Import from phone; the same step ends the first visit's choosing, with Skip.

- **Which logo shows** (`LogoStore.Index.mark`): one the viewer sent for just that team or competition, else the
  imported pack's, else its letters. The feed's own pictures aren't shown any more: whether an app may show and keep
  them was never settled. The names stay beside or under every logo.
- **A pack** is a zip with `Logos/index.json` and its pictures; the format and a small made-up example are in
  `docs/logo-pack`. It joins what's there: the same logo again changes nothing, another one replaces it. Logos sent one
  at a time stay. A logo belongs to a competition's key and the feed's team id, never to a name or a file's name. No
  address in a pack is ever asked.
- **The window** (`PhoneWindow`, `PhoneImport`, `LogoImport`) is the fonts' and pictures' one. A file too large for
  them comes through `PhoneStream`: it shares `PhoneUpload`'s place, so there's one open address at a time, port 8765
  or the next free one up to 8769. Each window has a new key, which the code's link carries and every request must; the
  typed address asks for a six-digit number instead, five tries. The link ends with the window, with a received file,
  after ten minutes unused, and when the app is left or the profile changes.
- **Into the TV:** the file goes straight to the app's own storage in pieces of 64 KB, never whole in memory. Free space
  is asked before the phone sends: twice the file and 100 MB more. Then each picture is read, checked and put aside by
  itself, under the name of what's in it, so one that many share is kept once. One larger than 224 px is made smaller
  first, smoothly: that's twice a game card's, and a little more than the banner's. The zip goes before the review.
- **The review** says how many are new, replaced, the same, not in the pack and no good, and the space needed. Import
  puts the pictures in place, then the list, in one move; Cancel, Back and any fault leave everything as it was. What
  an import that was cut off left behind goes with the next one.
- **Kept** in the app's no-backup folder, `sports_logos`: a list and the pictures, for all profiles. What a profile
  follows is its own as before.
- **Shown** (`LogoPictures`, `Crest`): only logos on screen are read, one at a time in the background, no larger than
  they're shown, and with all their dots counted: Android reads a PNG smaller by leaving most of them out, which broke
  up the small letters in a logo. All that's decoded takes 4 MiB at most, by the bitmaps' own bytes; what has to go is
  never one on screen, and five seconds after nothing shows a logo all of it goes. Each is unpacked into the same small
  bitmap as the last one, and one that has to go gives its memory back at once, not when Android next tidies up. Whether
  a logo needs a light plate is looked at only where it can have one. A picture's name is what's in it, so a replaced
  logo can't come from an old copy, in memory or on the disk.
- **Playback first:** taking, checking and keeping wait while Live TV is catching up (`Turns`), and run at background
  priority. Nothing of it runs when the app starts: the list is read when the first team shows, in Sports or in Home's
  row of games.

## 3. Game cards

Two layouts (`GameFace`), worked out when a card is filled and only drawn then. Home's row, search and the Sports pages
show the same ones, in two sizes.

- **Two teams** (`TeamFace`): each on its own color. A dark line leans between them, with a darker fold of each color
  along it. How the game stands hangs from the top in a tab; each score is beside its team's logo and the name under
  both; a game to come has its start on a plate in the middle. A strip at the foot says what the game is part of and
  where it's on. So no words cross the line between two colors any more, except on a dark ground of their own.
- **A tennis match** (`MatchFace`): a scoreboard. The tournament and the round on top; the two players on the halves of
  a court, the net between them; past its leaning end a column for each set, the one being played on a lighter ground,
  the ball by whoever serves. At the foot how it stands and where it's on, or the court it's played on.
- A name that's too long is written smaller, down to three quarters of its size, before it's cut. With four or five sets
  the columns are narrower and leave out a tiebreak's points: the banner has them.
- The two colors are one gradient in eight steps, as many as Android draws without making a picture for it. The shapes
  are made when a card gets another game, never while drawing, and so that Android knows them for convex ones: it draws
  any other by way of a picture, made again for every size while a card grows. The plate with the time was such a one on
  a 1080p TV, for a rounding error along its leaning edges (`Rounded`).

## 4. Search and Settings

- **Search opens on the side that fits the page it's chosen from,** on the rail and in a settings window alike
  (`SearchRules.opensOn`): Live TV's from Live TV and from Sports, whose games it finds with their channels; films and
  shows from any other page; from Search itself the side it's on. Back from Live TV's side goes to Live TV, or to Sports
  as it was left.
- **Settings › Sports** is a group of its own, on the Settings page and in the Menu button's list: what was a row under
  Rows, and the window Sports' own button opens. Home's Live & Upcoming has its switch and choices there too (they stay
  in Rows › Home). A kids profile has no Sports, so no group; the page is made again when that changes.
- The window opens at once. It waited for the channel groups before, as long as a playlist's update was being written.

## 5. Put right on the way

- In a long list, such as a league's teams, the selection could be lost when a small window over it closed just as the
  list was redrawn (`LongList`).
- A settings window with nothing to press was tinted by Android, with square corners.
- Sports said "No games in the next days" behind the window where the first sports are being chosen.
- Search chosen again from the page of a game that search had found: Back through both came to an empty films search,
  and from there never to where the first one was opened. Now the first search is back with its words, on Live TV's
  side, and then Live TV, or Sports, as it began (`SportsTrail.searched`, `VodPage.searchAgain`).

## 6. Tested

- **Unit tests:** 3,387, none failed, 21 of them skipped (3,326 in 1.0.505). New ones, all with made-up packs: whose
  logo is whose (names that several competitions share, ids that aren't ones), one picture for many, teams without one,
  a zip that is cut off, damaged, locked, full of links or of paths that lead out of it, pictures that are broken or
  unpack to far more than their size, Cancel at every point, a change that can't be written, a link that has run out,
  five wrong numbers, two phones at once, a phone that stops sending.
- **The real packs,** which are in no part of this project, through the same code on a computer: the sample (45 entries)
  has 44 logos and one team without; the full one (1,752 entries) has 1,670 logos in 1,250 pictures and 82 without. Over
  version 1 of it version 2 changes just one, the Premier League's.
- **On a simulated TV** (Android 11, 1080p; scores from a copy of the feed, playlists and streams made up), with a
  browser as the phone, in both looks:
  - the sample pack, the full pack (version 1, then 2 over it) and single logos, by the code and by the typed number;
    with a live channel playing in the corner too, which stayed where it was and played on;
  - the Premier League's tile shows the lion alone with the name once under it, at once and after a restart; replaced
    and removed logos stay so after one;
  - Cancel on the phone, and on the TV at every step; Back and the Home button in the middle of a transfer: no open
    port, no file left, and the old link no longer answers;
  - a file that's no picture, a broken zip, a zip that's no pack, too little space, no network, port 8765 taken: each
    said in plain words, on the phone and the TV, and the same window takes the next file;
  - the first visit with Skip and with an import; the shortcut's rules in nine combinations of card, pins and switch;
  - a second profile starts with its own choices, and has the same logos;
  - sixteen kinds of PNG: gray, palettes, no transparency, 16 bits a color, interlaced, 3 x 3, 224 x 10, 1100 x 700;
  - the pack removed and another one sent while its logos were on screen, and a whole league's teams run through with
    the key held down, a live channel beside it;
  - fonts and profile pictures from a phone, as before;
  - the game cards in both looks and both sizes, with logos and with letters, and with a live channel beside them: live,
    final, to come, delayed, postponed, without a time, ranked college teams, long names and notes; tennis with one to
    five sets, tiebreaks, seeds, long names, retired, walkover, a day and time, no time;
  - Search from Home, Movies, My List, a service, Settings, Live TV, each part of Sports and the Menu button's window,
    and Back from it;
  - Settings with its Sports group: every row of its window, Back at each step, Simple and Advanced Mode, a profile made
    a kids one and back.

## 7. What it costs

On the simulated TV, this branch and 1.0.505 in turns, both shrunk as a release is and compiled the same way, with the
same sports and the same made-up data. It has one processor core for everything, and its speed swings by a quarter and
more from one minute to the next, so the times only say something side by side.

- **Starting the app,** the middle of 19 cold starts, and of 12 of 1.0.505: 9.6 s and 9.3 s; the main thread worked
  8.0 s and 8.2 s. A recording of one start has 2 percent of that in Sports, and no card or logo is touched in its first
  16 seconds.
- **Scrolling** over 23 cards on Sports for 25 s, the middle of six runs, and of nine of 1.0.505: 247 frames and 269,
  half of them within 250 ms and 200 ms, nine in ten within 400 ms and 300 ms. The drawing thread worked 17.4 s and
  17.1 s, the main thread 3.7 s and 3.0 s. The missing frames match what the logos' own thread takes of the one core:
  2.3 s, where the feed's pictures took 0.5 s. Those had at least three times the room in memory, so fewer were read
  again, and came from the feed in the size they're shown in. A Fire TV has four cores, and the thread works at
  background priority there.
- **Memory** the app holds itself (Java and native), 1.0.505 and then this: on Home 41 MB and 39 to 40; after the
  scrolling 66 to 68 and 62 to 69; a little after leaving 67 to 68 and 63 to 69.
- **In memory** with a live channel in the corner: 16 logos 0.9 MB, 75 logos 3.6 MB, 83 logos just under the 4 MiB
  that's allowed, none a few seconds after Sports is left.
- **A full import** (64 MB, 1,250 pictures): the check takes about 70 s of processor time at background priority, as
  much as before the pictures were made smaller, and the logos take 26 MB on the TV, not 60.
- **The app** grows by 33 KB. No logo is in it.

## 8. What stays open

- **Not tried on a Fire TV.** How long it takes to check a full pack, whether a live channel in the corner stays as
  smooth meanwhile, and how Sports scrolls with a full pack, is to be measured there.
- **Not tried with a real phone.** The browser was Chromium with an iPhone's and an Android phone's size; Safari may
  behave differently, above all when the phone locks in the middle of a transfer.
- **Without imported logos** teams show their letters, and tennis players, where they have a tile or a page, their
  initials instead of a flag. Until now the feed's own pictures were there.
