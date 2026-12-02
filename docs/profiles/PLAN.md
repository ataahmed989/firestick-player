# Profiles + "What's new": plan (decided with the user, 2026-12-01)

Concepts: `picker.jpg`, `rail.jpg`, `edit-profile.jpg` in this folder.

## Profiles

### Picker
- The layout is concept 1:
  - FirePlayer logo top left;
  - "Who's watching?" centred;
  - one row of profiles, then a "Manage profiles" button;
  - no explanatory text.
- Pictures are **circles** (concept 2's shape).
- The focused picture grows a little and gets a white ring; its name turns white.
- An "Add profile" circle sits at the end.

### Profile picture (all optional)
- **Colour:** initials on one of 8 background colours.
- **Your own picture:**
  - Sent from a phone the same way fonts are today (FontImport): the TV shows an address and a QR code, and the phone uploads the image over Wi-Fi.
  - It's decoded small, centre-cropped to a square, saved as a small file in private storage (about 256-384 px) and kept on the TV only.
- **Initials:** shown on top of the picture or colour, or hidden.

### Rail
A profile entry beneath the FirePlayer logo, showing the circle and name. It opens the picker to switch profile.

### Start with a profile
- In Settings › Profiles: "Ask every time" (the default) or one chosen profile.
- With a profile chosen, FirePlayer skips the picker. Switching stays on the rail.

### What each profile has its own copy of
- Continue Watching
- resume points
- watched marks
- the copy last played per title (so a resume plays the same file)
- My List
- Home's services order and the rail's service shortcuts ("locked" services positions)
- Live TV recent channels

### Shared by all profiles
Live TV is the same for everyone:
- playlists
- favourite channels
- managed and hidden categories
- EPG

Add-ons and app settings are shared too.

### First profile
- It is the default profile and takes everything that exists before this update (Continue Watching, My List, recents, services order), so nothing is lost.
- Storage compatible both ways: the first profile keeps today's storage keys, so an older FirePlayer still reads them. New profiles use their own keys.

### Glass Home
- Its Continue Watching shows one chosen FirePlayer profile, the first profile by default.
- This needs a matching Glass Home update in the separate glass-home-firetv repository: a profile choice in its settings.
- FirePlayer exposes the profile list and each profile's Continue Watching to it.

### Not now
- Trakt.
- Profile PIN.
- A later option: sync each profile's Continue Watching directly between the household's TVs on the same Wi-Fi. It would carry exact positions and the copy played, needs no account, and keeps FirePlayer's own watched rule.

## "What's new" in the update window
- A "What's new" button beside "Check for updates" in the update/App settings window.
- It shows the **last update** in a few plain lines:
  - big features and improvements, with a brief reason;
  - no technical details.
- The notes ship inside the app (a small text resource, one entry per release), so the button works offline.
- From now on, each release writes its entry as part of the release PR.

## Next steps
1. Read the current storage: PlaybackLibrary/Continue Watching, My List, the services order and rail shortcuts, Live TV recents, and the provider Glass Home reads.
2. Write a build spec with exact keys and tables per profile.
3. Build FirePlayer (picker, rail entry, Manage/Edit profile, photo upload, start-with setting, per-profile data, What's new).
4. Build the Glass Home profile choice.
5. Test on the Max (profiles, migration of existing data, Glass Home), then release both.
