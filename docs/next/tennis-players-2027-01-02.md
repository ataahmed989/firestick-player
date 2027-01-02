# Men's tennis: players are found again, by name; a first search's games. 2 January 2027

## 1. What was wrong

- Men's tennis has no teams: who can be followed was the feed's world ranking, its first 150 players. Since the new
  season began the feed has no ranking (an answer of 200 with `"rankings":[]`, the women's too). `SportsFeed.teams` took
  that for the list, kept it for a week, and the window searched in it: "Nothing found for", whatever was typed.
- The feed still has last season's ranking on another address, but only as numbers, without names: no use.

## 2. What it does now

- **Search players asks the feed's own player search** (`Espn.search`, `SportsFeed.search`): any player, not only the
  first 150, by any part of the name, with or without accents. One question when Search is pressed, 20 players at most,
  nothing kept. Those of the list with that name show at once, the others come after them. It works without the list as
  well. The feed takes two letters or more: with one only the list is looked through.
- **An empty list is no answer** (`some`, `someTeams`), for any competition: it isn't told or kept, and one that an
  earlier version kept isn't read. What was known stays; with nothing known the window says it couldn't load them, and
  OK tries again.
- **Without a ranking** the players of the tournaments on now are listed, the seeded ones first, then whoever was on the
  list before. That's one more question, once a day at most. Players are kept for a day instead of a week, so the ranking is
  back the day after the feed has it.
- What the window lists and says is `TeamPicks`, apart from the window, with its own tests.

## 3. A first search's games

The row "Sports Events" under a Live TV search was filled before its page had been laid out, when the games were known
already: with a width of nothing it made two cards, whatever it had found, and no heading. Since 1.0.503. Until it's
laid out, the page now counts as wide as the screen (`LiveSearchView.gamesHost`).

## 4. A selection that was lost

After "Couldn't load … Try again" nothing was selected any more and the arrows did nothing: the row had become the note
"Loading…", and the long list (`LongListView.show`) went for that. It now takes the row next to a note, in every window.

## 5. Checked

- **Unit tests:** 3,400, none failed, 21 of them skipped (3,387 in 1.0.508). New ones for the feed's answers, the lists
  with and without a ranking, what an earlier version kept, the search (found, nobody, no answer, cancelled) and
  everything the window can say. The same code was also run on answers of the real feed of 2 January, which aren't in
  this project: 25 searches (accents, parts of names, names the other way round, a typo, signs, one letter) and the
  tournament page, from which it lists 25 players.
- **On a simulated TV** (Android 11, 1080p) with the real feed of that evening: the fault with 1.0.508's code, then the
  new build over it with the empty list still there. The list, a player who isn't on it, one followed and still followed
  after a restart, a slow feed, a typo, one letter, the feed out of reach with Try again, another competition's search,
  the page of Men's Tennis and of a player, and all of it with a live channel in the corner.
- **Not checked:** on a real Fire TV.
