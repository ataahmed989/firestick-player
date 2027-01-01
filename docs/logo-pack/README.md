# A logo pack for Sports

Sports shows a team's or a competition's initials until the viewer sends logos from a phone: Sports › Settings ›
Team & League Logos › Import from phone. This folder is a small example pack. Its four pictures are placeholders drawn
for it, and its teams don't exist. No real logo belongs in this project, in the app or in its releases: **only upload
logos you have permission to use.**

## What's in one

A zip with a `Logos` folder in it, at any depth. Nothing else in the zip is looked at.

```
Logos/index.json          whose logo is which picture (required)
Logos/competitions.json   what the competitions' keys mean (recommended)
Logos/marks/*.png         the pictures
```

To try this one, zip the `Logos` folder and send the zip.

### index.json

For each competition's key, its teams by the id ESPN's feed gives them, as text; `league` stands for the competition
itself:

```json
{ "epl": { "league": { "league": "epl", "id": "league", "name": "Example League", "file": "marks/ring.png" },
           "9000001": { "league": "epl", "id": "9000001", "name": "Example Hill", "file": "marks/hill.png" } } }
```

- `file` is a path beneath `Logos`. Several teams may name the same file; it's kept once. `""` means there's no logo:
  the initials show, and a logo the TV already has stays.
- `league` and `id` may be left out. If they're there they must say the same as the keys around them, or that logo
  isn't used.
- `name`, `source`, `plate`, `fallback` and any other field are for people. FirePlayer never goes by a name and never
  fetches anything a pack mentions.
- An id is a whole number with no zeros before it. The same key twice in one place spoils the pack.

### competitions.json

`[key, the feed's path, name]` for each. FirePlayer's keys: `nba` basketball/nba, `epl` soccer/eng.1, `laliga`
soccer/esp.1, `ucl` soccer/uefa.champions, `ligue1` soccer/fra.1, `bundesliga` soccer/ger.1, `mls` soccer/usa.1, `nfl`
football/nfl, `college-football` football/college-football, `college-basketball` basketball/mens-college-basketball,
`atp` tennis/atp, `nhl` hockey/nhl, `mlb` baseball/mlb, `worldcup` soccer/fifa.world, `nations` soccer/uefa.nations,
`concacaf` soccer/concacaf.nations.league, `friendlies` soccer/fifa.friendly. Where a pack gives one of these another
path, it means another competition, and none of that key's logos are used.

### The pictures

PNG, best square with a transparent background, 500 x 500 or so. At most 4096 pixels either way and 4 MB. The TV keeps
each at 224 pixels, a little more than it ever shows. One that's dark all over gets a light plate behind it by itself.

## What's refused

The zip as a whole: links in it, names that lead out of it, the same file twice, a password, more than 10,000 files or
160 MB. One logo at a time: a file that isn't a sound PNG, or that unpacks to far more than its size.
