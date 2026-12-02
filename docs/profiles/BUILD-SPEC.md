# Profiles + "What's new": build spec

Builds `PLAN.md` (same folder; concepts `picker.jpg`, `rail.jpg`, `edit-profile.jpg`). Repos and branch:
FirePlayer `/home/user/firestick-player` (package `app.fireplayer`), Glass Home `/home/user/glass-home-firetv`, both
`claude/blissful-mayer-2nf8z9`. Paths below are relative to `app/src/main/java/app/fireplayer/` (FirePlayer) or
`launcher/app/src/main/java/app/glasshome/launcher/` (Glass Home) unless written in full. Line numbers are from the
branch as read on 2026-12-02.

## 0. Rules for every stage

- **Lean.** Start-up reads nothing new: the profile list lives in the settings file `fireplayer`, which is already
  loaded (`data/Settings.kt:34-44`). Only the current profile's database is opened. Nothing runs per frame: the rail
  and picker change only on focus or on a profile change.
- **Compatible both ways.**
  - Never bump `VodDb.VERSION` (3, `vod/data/VodDb.kt:254`) or `LiveDb.VERSION` (6, `live/LiveDb.kt:726`). Neither
    class overrides `onDowngrade`, so an older FirePlayer would fail to open a bumped database.
  - The first profile writes exactly today's files, tables and keys.
  - New profiles use only new files, new suffixed keys, and one table created on first need. Older versions ignore
    all of it, and the newer version finds it again after a downgrade and upgrade.
- **No new dependencies.** zxing (QR) and org.json are already in use.
- **Logs:** never log a profile name, a picture's file name, an address, a link or a credential. Log only exception
  class names, as `history/ContinueProvider.kt:51` does.
- **Plain user text:** short words and no technical terms. The picker shows "Who's watching?" and no explanatory text.

## 1. Decisions (settled here)

| # | Question | Decision |
|---|---|---|
| D1 | Profile ids | Strings. The first profile is `"1"`. New ids come from `profiles_next_id` (starting at 2) and are **never reused**, so leftovers are never adopted by a new profile. In case the settings file lost `profiles_next_id` (a restore, a cleared file), `add` also skips any id that still has a `vod_p<id>.db` (`context.databaseList()`), a `resume_tracks_p<id>.xml` or a `profiles/<id>.jpg`. This check runs on Add only, never at start-up. |
| D2 | Most profiles | 5. The "Add profile" circle hides at 5, so one row of 6 circles fits within 960 dp. |
| D3 | First profile's name before it is edited | "Profile 1". A new profile's prompt starts empty; if it's left blank, the name is "Profile N", where N is the number of profiles. |
| D4 | Rail entry with only one profile | Always shown. It is the way to reach Add profile. |
| D5 | TiviMate/other apps' history (`continue_watching.txt`, `pos:` keys), search history (`fireplayer_search`), `last_channel`, `audio_choices`, page row layouts `vod_rows_*`, TMDB→IMDb cache | Shared by all profiles. |
| D6 | "Show streaming services on rail" (`service_shortcuts`) | Per profile, together with the other rail shortcut keys. |
| D7 | Glass Home RESUME / PLAY_EPISODE | For FirePlayer's own titles (`LibraryContinue.isLibraryId(rowId)`, `PlayerActivity.kt:775`): plays and records against the profile in the intent's extra. With no extra (an older Glass Home), it uses the **first** profile. That profile also becomes FirePlayer's current profile. TiviMate/other-app rows (the `ContinueWatching.resumeIntent` path, `:812-827`) are shared (D5): they never read the extra and never change the current profile. |
| D8 | Glass Home change notices | First profile: `items`, as today. Profile N: `profiles/<N>`. List changes: `profiles`. Old Glass Homes are never woken by other profiles. |
| D9 | Deleting a profile | Allowed for every profile except the first. Deleting the current profile switches to the first. Deleting the start-with profile resets the setting to "Ask every time". |
| D10 | Max profile name length | 20 characters, trimmed. Names need not be unique. |

## 2. Storage map (exact keys, files, tables)

`fireplayer` is the settings file (`Settings.FILE`, `data/Settings.kt:20`), reached through `Settings.of`.

| Data | First profile (`"1"`) — unchanged | Profile N |
|---|---|---|
| Profile list | `fireplayer`: `profiles` (JSON array, absent = the implicit first profile only) | same key |
| Next id | `fireplayer`: `profiles_next_id` (Int, absent = 2) | same |
| Start with | `fireplayer`: `profile_start` (absent = "Ask every time", else an id) | same |
| Current profile | `fireplayer`: `profile_current` (absent = `"1"`) | same |
| Continue Watching, resume points, watched marks, My List, copy last played | `vod.db`, tables `progress`, `episode_progress`, `watched`, `my_list`, `last_release` (`VodDb.kt:33-53`) | file `vod_p<N>.db`: same schema, VERSION 3, same class (only the name differs) |
| Sound/subtitles kept with the copy | prefs file `resume_tracks` (`vod/play/ResumeTracks.kt:335`) | prefs file `resume_tracks_p<N>` (its own file, so an old version's 300-key trim over `resume_tracks` never touches it) |
| Home's services order | `fireplayer`: `vod_services_order` (`vod/data/VodRepositories.kt:76`) | `vod_services_order@<N>` |
| Rail shortcuts | `fireplayer`: `recent_services`, `service_shortcuts`, `pinned_services` (`data/Prefs.kt:38-51`) | `recent_services@<N>`, `service_shortcuts@<N>`, `pinned_services@<N>` |
| Live TV recents | `live.db` table `recent(playlist_id, channel_id, at)` (`live/LiveDb.kt:688-705`) | `live.db` table `recent_profile(profile TEXT NOT NULL, playlist_id TEXT NOT NULL, channel_id TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(profile, playlist_id, channel_id)) WITHOUT ROWID`, created `IF NOT EXISTS` on the first use by a profile other than the first |
| Picture | none until set: `noBackupFilesDir/profiles/1.jpg` | `noBackupFilesDir/profiles/<N>.jpg` |
| TMDB→IMDb id cache | `vod.db` `tmdb_imdb` (the only IdStore) | the table is created but stays empty |
| Shared | playlists, favourites, `channel_group`, `group_pref`, `channel.blocked`, `program`, `epg_status` (`live.db`); `fireplayer_live`; add-ons; all other settings | — |

`profiles` JSON element: `{"id":"2","name":"…","color":0..7,"initials":true|false,"pic":<long, 0 = none>}`.
`pic` is the time the picture was saved; it doubles as a cache stamp. The first profile appears in the array once
anything about it is edited. Until then it is implied as `{"id":"1","name":"Profile 1","color":0,"initials":true,"pic":0}`.
Nothing is written at start-up.

Rationale for suffixes: every pass over the whole `fireplayer` file filters by a prefix that no profile key has:
`moveRecords` (`pos:`/sync/subdelay keys, `data/Settings.kt:86-119`) and `forgetPlayerMatches` (`tmdb|` keys,
`data/Prefs.kt:212-217`). Suffixed keys are therefore invisible to older versions and never swept by them.

A picture file can be missing while `pic != 0` (Android backup restores the settings but never `noBackupFilesDir`, or
the file was removed): every reader then shows the colour and initials, and the next Edit sets `pic = 0`.

---

## Stage F1: profile model, storage and switching (FirePlayer)

### Owned files
- New, package `app.fireplayer.profiles`:
  - `Profile.kt`: `data class Profile(id, name, color: Int, initials: Boolean, pic: Long)`.
  - `ProfileRules.kt`: pure.
  - `Profiles.kt`: the store.
  - `ProfileData.kt`: per-profile file names and the delete cleanup.
- Edit:
  - `vod/data/VodDb.kt`
  - `vod/data/VodRepositories.kt`
  - `vod/data/DefaultVodRepository.kt`
  - `vod/data/RowSettings.kt`
  - `vod/play/ResumeTracks.kt`
  - `vod/sources/DefaultSourcesRepository.kt`
  - `vod/sources/DefaultSourceSession.kt`
  - `data/Prefs.kt`
  - `live/LiveDb.kt`
  - `live/ui/LivePage.kt`
  - `live/ui/ChannelPicker.kt`
  - `vod/ui/RecentWindow.kt`
  - `PlayerActivity.kt` (bound profile only)
- Tests: `app/src/test/java/app/fireplayer/profiles/*`, plus edits to existing tests listed below.

### Steps
1. **`ProfileRules`** (pure, no Android):
   - `FIRST = "1"`, `MAX = 5`, `COLORS = 8`, `NAME_MAX = 20`.
   - `decode(json: String?): List<Profile>`: tolerant. Bad entries are skipped and the first profile is always
     present and listed first. Absent or garbage input gives `[implicitFirst]`.
   - `encode(list): String`.
   - `key(base, id) = if (id == FIRST) base else "$base@$id"`.
   - `vodDbName(id) = if (id == FIRST) "vod.db" else "vod_p$id.db"`.
   - `keptFile(id) = if (id == FIRST) "resume_tracks" else "resume_tracks_p$id"`.
   - `resolve(id, list)`: `id` if it is listed, else `FIRST`.
   - `cleanName(raw, count)`: trimmed, cut to 20 characters; blank gives `"Profile $count"`.
   - `nextColor(list)`: the first colour index not in use, else 0.
   - `initialsOf(name)`: delegates to `TitleRules.initials` (`vod/ui/TitleRules.kt:331`).
   - `asksAtStart(coldStart, count, start: String?, list) = coldStart && count >= 2 && resolveStart(start, list) == null`.
     `resolveStart` returns null for absent or unknown.
2. **`Profiles`** (singleton `Profiles.of(context)` over `Settings.of(context)`; constructor
   `Profiles(sp: SharedPreferences)` for tests):
   - Reads: `list()`, `current(): Profile`, `start(): String?`.
   - Writes:
     - `setCurrent(id)`: resolved first.
     - `add(name): Profile?`: null at MAX. Takes `profiles_next_id` and increments it.
     - `update(profile)`.
     - `setStart(id?)`.
     - `remove(id)`: refuses the first. Resets `profile_current` and `profile_start` if they pointed at it.
   - Every write is one `edit()…apply()` through the Durable file.
   - Listeners: `addListener((ProfileChange) -> Unit)`, called on the main thread.
   - The list is cached in a field and decoded only when `profiles` changes.
3. **`VodDb`** (`vod/data/VodDb.kt:26`): `class VodDb(context: Context, name: String = "vod.db") : SQLiteOpenHelper(context, name, null, VERSION)`.
   Nothing else changes. Do not touch `VERSION` at `:254`.
4. **`KeptTracks`** (`vod/play/ResumeTracks.kt:317-343`):
   - `PrefsStore(app, file)`.
   - `of(context)` stays and means the first profile.
   - Add `of(context, profile: String)`, backed by a small synchronized map of instances, each built with
     `ProfileRules.keptFile(profile)` and opened lazily, as today.
5. **`DefaultVodRepository`** (`vod/data/DefaultVodRepository.kt:78`):
   - Keep the `libraryStore` and `keptWithCopy` constructor parameters; they are the first profile's.
   - Add `stores: (id: String) -> Pair<LibraryStore, KeptWithCopy> = { libraryStore to keptWithCopy }` and
     `startProfile: String = ProfileRules.FIRST`, so existing tests compile unchanged.
   - Replace `val library = VodLibrary(...)` with:
     - `private val libraries = HashMap<String, VodLibrary>()` (guarded by `synchronized(libraries)`);
     - `@Volatile var profile: String = startProfile; private set`;
     - `val library: VodLibrary get() = libraryOf(profile)`;
     - `fun libraryOf(id): VodLibrary`: get or create with the same arguments as `:78`, but its store and kept tracks
       come from `stores(id)` and its change callback is `{ libraryChanged(id) }`.
   - `libraryChanged(id)` (`:564-567`):
     - always tells `anyLibraryListeners(id)` on main;
     - bumps `libraryVersion` and tells `listeners` only when `id == profile`.
   - `fun useProfile(id)`: no-op if equal; otherwise set `profile`, `libraryOf(id)` (its first read is already
     queued on io by `VodLibrary`'s init, `VodLibrary.kt:155-183`), then the same as `libraryChanged(profile)`.
   - `fun forgetProfile(id)`: removes it from the map and queues `store.close()` on `io` after its pending writes.
   - All other `library.` uses (`:131-545`) stay as they are: they now follow the active profile through the getter.
6. **`VodRepositories.create`** (`vod/data/VodRepositories.kt:34-58`):
   - `startProfile = Profiles.of(app).current().id`.
   - `stores = { id -> if (id == FIRST) db to KeptTracks.of(app) else VodDb(app, ProfileRules.vodDbName(id)) to KeptTracks.of(app, id) }`.
   - `idStore` stays the first `db`.
   - `PrefsRowStore(Settings.of(app)) { repo.profile }`: `readServices`/`writeServices` (`:68-71`) use
     `ProfileRules.key(SERVICES, profile())`.
   - Glass Home notices (`:57`): replace the single `ContinueNotice.attach` with a per-profile `ContinueNotice`,
     kept in a map, driven by `addAnyLibraryListener { id -> … }`:
     - notify `ContinueWatching.ITEMS` for FIRST;
     - notify `ContinueWatching.profileUri(id)` (`content://<authority>/profiles/<id>`) otherwise.
7. **`RowSettings`** (`vod/data/RowSettings.kt:284-296`): add `fun servicesReloaded() { services = null; changed() }`.
8. **`Prefs`** (`data/Prefs.kt:38-51`): `recentServices`, `serviceShortcuts` and `pinnedServices` use
   `ProfileRules.key("<base>", Profiles.of(context).current().id)`: the **resolved** id, never the raw
   `profile_current` string, so a stale or unknown id (a damaged `profiles` list) reads the first profile's keys, as
   the library and Live recents do. Every caller already goes through `Prefs`.
9. **Sources** (`vod/sources/DefaultSourcesRepository.kt:721`):
   - `library = ActiveRecordedLibrary(vod)`: a `PlaybackLibrary` that forwards each call to a `RecordedLibrary`
     cached per `VodLibrary` instance of `vod.library`.
   - Add `fun libraryFor(profile): PlaybackLibrary = RecordedLibrary(vod.libraryOf(profile))` (cached; the entry is
     dropped by `forgetProfile`).
   - **The session captures the profile.** `DefaultSourceSession` (`vod/sources/DefaultSourceSession.kt:42`, made by
     `session(request)`, `DefaultSourcesRepository.kt:210`, possibly early at OK on the page) takes
     `val profile = vod.profile` once at creation and keeps `private val library = repo.libraryFor(profile)`. Its
     `repo.library` uses (`:283`, `:292`, `:295`, `:508-509`: `forgetReleases`, `lastRelease`, `recordRelease`,
     `forgetRelease`) use that `library`, so the copy last played is never written into a profile switched to mid-play.
   - `PlayerActivity.startSourcePlay` (`PlayerActivity.kt:6705`): `playProfile = session.profile` (the session made
     there or taken early), and pass `repo.libraryFor(playProfile)` in place of `repo.library`, so a film's records
     never split.
   - `KeptTracks.of(this)` at `PlayerActivity.kt:5171` and `:5222` becomes `KeptTracks.of(this, playProfile)`.
10. **Live recents** (`live/LiveDb.kt:688-705`):
    - `noteRecent(key, now, profile)` and `recent(profile)`:
      - FIRST uses today's SQL on `recent`;
      - others call `ensureRecentProfile()` (a `@Volatile` flag plus `CREATE TABLE IF NOT EXISTS`), then the same SQL
        on `recent_profile` with `profile = ?`, keeping 11 per profile.
    - `deletePlaylist` (`:149`) and the sync's removed channels (`:253`) also delete from `recent_profile` when the
      table exists. `hasRecentProfile()` checks `sqlite_master` once, then caches the answer. While the settings file
      has no `profiles_next_id` (no profile was ever added), the callers pass `others = false` and the check is skipped
      altogether, so a one-profile TV runs no new query, at start-up or during a sync. Leftover rows that a skipped
      delete (or an older version's sync) leaves behind are harmless: `recent()` drops keys whose channel is gone
      (`LiveDb.kt:700-705`, `mapNotNull { channel(it) }`).
    - `deleteRecents(profile)` for profile delete.
    - Callers pass `Profiles.of(ctx).current().id`: `live/ui/LivePage.kt:1495`, `:2068`; `live/ui/ChannelPicker.kt:106`;
      `vod/ui/RecentWindow.kt:336`.
11. **`ProfileData.delete(context, id)`**: queued on the repository's `io` executor **after** the `store.close()`
    that `forgetProfile` queued there, so the database is closed with its writes done before its file goes.
    `forgetProfile` also drops the profile's `libraryFor` entry and its `KeptTracks` instance. Order: `Profiles.remove`
    (the provider then resolves the id to the first and never reopens it), `repo.forgetProfile`, then:
    1. `context.deleteDatabase(vodDbName(id))`, which also removes `-wal` and `-shm`;
    2. `getSharedPreferences(keptFile(id)).edit().clear().commit()`, then delete `shared_prefs/<file>.xml`
       (API 22 has no `deleteSharedPreferences`);
    3. remove the `@<id>` keys from `fireplayer`;
    4. `LiveDb.deleteRecents(id)`;
    5. delete `profiles/<id>.jpg`.
12. **Switching at runtime: what reloads.** Everything is triggered by a `Profiles` listener (registered by
    HomeActivity in F2 and removed in its `onDestroy`, since `Profiles` is a process singleton) or by `useProfile`.

    | Reloads | How |
    |---|---|
    | Library (one background read of 5 small tables, or none if loaded) | `useProfile` |
    | Continue Watching, My List and Next Episodes rows, See all, title pages | existing library listeners (`vod/ui/VodPage.kt:1509-1518`, `vod/ui/TitlePage.kt:353-355`) |
    | Home's services row | `rowSettings.servicesReloaded()` |
    | Rail shortcuts | `HomeActivity.showRailServices()` (`HomeActivity.kt:799-806`) |
    | Kept tracks | opened lazily on first use |
    | Live recents | nothing; they are read on each open |

    Shared caches (metadata, images, channel lists) are not touched.

### Tests (JUnit, no Robolectric; use `data/MemoryPrefs.kt`)
- `profiles/ProfileRulesTest`:
  - `decodesNothingAsTheFirstProfileOnly`
  - `decodeSkipsBadEntriesAndKeepsFirstFirst`
  - `encodeDecodeRoundTrip`
  - `firstProfileKeysAreTodays` (`vod_services_order`, `recent_services`, `vod.db`, `resume_tracks` unchanged)
  - `otherProfilesKeysAreSuffixed`
  - `unknownIdResolvesToFirst`
  - `namesAreTrimmedCutAndNeverBlank`
  - `nextColorSkipsUsedOnes`
  - `asksAtStartOnlyColdWithTwoAndNoStartProfile`
- `profiles/ProfilesTest`:
  - `addTakesNeverReusedIds` (add 2, remove 2, add gives 3)
  - `addSkipsIdsWithLeftoverFilesWhenNextIdIsLost` (a fake "exists" check says `vod_p2.db` exists: add gives 3)
  - `staleCurrentIdReadsFirstProfilesRailKeys` (`profile_current` = "7", not listed: `Prefs` reads `recent_services`)
  - `addStopsAtFive`
  - `firstCannotBeRemoved`
  - `removingCurrentFallsBackToFirst`
  - `removingStartProfileResetsToAsk`
  - `nothingIsWrittenUntilAnEdit` (a fresh `MemoryPrefs` stays empty after reads)
- `vod/data/ProfileLibrariesTest` (memory `LibraryStore` fakes as in `VodLibraryTest`):
  - `existingContinueWatchingIsTheFirstProfiles`
  - `eachProfileHasItsOwnContinueWatchingMyListWatchedAndResume`
  - `switchTellsListenersOnceAndBumpsVersion`
  - `otherProfilesChangeDoesNotTellPageListeners`
  - `anyLibraryListenerHearsEveryProfile`
  - `forgetCopyInOneProfileKeepsOthersKeptTracks`
- `vod/data/RowSettingsTest` (add): `servicesOrderIsPerProfileAndReloadsOnSwitch`.
- `data/PrefsTest` or a new one: `railShortcutsArePerProfile`.
- `vod/data/PlaybackRecordingTest` (add): `aPlayRecordsIntoTheProfileItStartedWith` (switch mid-play: progress,
  watched mark, copy last played and its put-back all land in the starting profile).

### Acceptance
- With one profile, the app's files and keys after use are byte-for-byte today's set: no `profiles*` keys, no new files.
- Profile N's data is only in the files, keys and table listed in §2.
- A switch does no work beyond the table in step 12.
- `git grep -n "VERSION = " vod/data/VodDb.kt live/LiveDb.kt` still shows 3 and 6.

---

## Stage F2: UI (FirePlayer)

### Owned files
- New:
  - `ui/ProfileCircle.kt`: CastPhoto's pattern (`vod/ui/DetailsWindow.kt:136-185`) made public. An oval clip, the
    colour or a bitmap, and initials drawn with one Paint made once.
  - `shell/ProfilePicker.kt`
  - `ui/ProfileWindows.kt`: Manage/Edit profile.
  - `ui/PhoneUpload.kt`: shared server, QR and popup.
  - `res/raw/whats_new.txt`
  - `res/drawable/ic_head_profiles.xml`: vector.
  - `res/drawable/bg_add_profile.xml`: dashed oval stroke.
- Edit:
  - `shell/NavRail.kt`
  - `HomeActivity.kt`
  - `vod/ui/VodPages.kt`
  - `vod/play/FilmMode.kt` (one public method)
  - `subs/FontImport.kt`
  - `ui/SettingsPanels.kt`
  - `ui/SettingsCategory.kt`
  - `app/src/test/java/app/fireplayer/shell/RailShapeTest.kt`
  - `app/src/test/java/app/fireplayer/ui/SettingsCategoryTest.kt`

### F2.1 Rail entry (minimal change; matches `rail.jpg`)
1. **Constants** (`shell/NavRail.kt:1012-1017`):
   - Change: `TOP_DP 22→16`, `BRAND_GAP_DP 8→4`, `TAB_DP 44→42`, `TAB_GAP_DP 6→4`.
   - Add `PROFILE_DP = 42`, `PROFILE_GAP_DP = 4`.
   - Check: 16+44+4+(42+4)+9×(42+4)+16 = 540 dp, exactly full with all 9 tabs.
   - Icons, label sizes, colours, widths, corners and the order of tabs are unchanged. Each tab's pitch goes from 50
     to 46 dp, and its white (drawn as tall as the row, `NavRail.kt:524-533`) is 2 dp shorter (42 dp). This is the
     whole change to the tabs: no other constant moves.
   - `settingsClearanceDp` (`:1025-1029`): add `PROFILE_DP + PROFILE_GAP_DP` to `underTabs`.
2. **Profile row** (insert after the brand row, `NavRail.kt:192`, before the tab loop at `:194`):
   - A `FrameLayout`-based `ProfileRow`: focusable, the same background states as `TabRow` (`:256-287`), including
     `defaultFocusHighlightEnabled = false` on API 26+ and `getFocusedRect` as wide as a tab (`:280`).
   - Contents:
     - a 28 dp `ProfileCircle`, left padding 8 dp, so its centre is 22 dp in, like the icons;
     - the name, a 16 sp semibold label with the tabs' `ColorStateList` (`:210-213`), left 47 dp, centred vertically;
     - the sub-line "Switch profile": 11 sp, the row colour at 0.65 (`Tokens.HOLD_DETAIL_SP`/`HOLD_DETAIL_ALPHA`,
       `shell/Tokens.kt:104-107`), left 47 dp, `translationY = +9 dp`, starting `INVISIBLE`.
   - Add the row to `rows` (white highlight and glow for free, `:524-541`); `rows` (`:96`) becomes
     `ArrayList<View>`, since only `isFocused`, `top` and `bottom` are read from it. Add only the name to `words`.
   - Do **not** add the row to `items`, and do not add the sub-line to `words`: `place()` rewrites the visibility of
     everything in `words` (`:499-503`). In the same `alpha != wordsAlpha` branch of `place()` (`:490-504`), give the
     sub-line the words' `alpha` and `translationX` too (one more view in a branch that already runs only while the
     rail widens or narrows), so it fades and slides with the name. The row is not added to the `Tab` enum.
   - `onFocusChanged`:
     - focused: name `translationY = -7 dp`, sub-line `VISIBLE`;
     - otherwise: 0 and `INVISIBLE`.
     - No relayout, no animation, nothing per frame. The rail is always expanded while it has focus
       (`HomeActivity.kt:1009-1011` focus watcher), so collapsed it shows the circle alone.
3. **Keys:**
   - Profile row:
     - OK → `onProfile?.invoke()`;
     - Right → `onEnterPage`;
     - Left is swallowed;
     - Down → the first visible tab;
     - Up → the last visible tab (Settings); held, it stays.
   - `step()` (`:303-307`): Up from the first visible tab goes to the profile row, including when held, since it is
     the end. Down from the last visible tab (Settings), not held, goes round to the profile row (today it goes to
     Search), so the loop is the same both ways; held, it stays, as today.
   - `addFocusables` (`:313-316`) is unchanged, so the page never lands on the profile row directly.
4. **`fun setProfile(name, initials: String?, color: Int, picture: Bitmap?)`**: updates the views only if something
   changed. HomeActivity decodes the picture once per profile change, off the main thread, with
   `inSampleSize = 4` (about 80 px). Until it arrives, the rail shows the colour and initials.

### F2.2 Picker (`picker.jpg`)
1. **`ProfilePicker(activity, tokens, profiles, onPick, onAdd, onManage, onBack)`**: a `FrameLayout`.
   - Added to `home_root` at `indexOfChild(panel)`, so SidePanel and FireDialog draw above it
     (`res/layout/activity_home.xml:8-62`).
   - Background: the app's dark surface colour at full alpha. Below it, `pages` and `captions` are set `INVISIBLE`
     while it shows.
   - Content:
     - brand mark plus "FirePlayer" top left, reusing the rail brand's drawable and size;
     - "Who's watching?" (32 sp bold), centred;
     - one centred row of 96 dp `ProfileCircle`s, 40 dp apart, each with its name underneath (18 sp, text colour,
       white when focused, 12 dp gap);
     - then a dashed "Add profile" circle with "+", hidden at 5 profiles;
     - 48 dp below, a "Manage profiles" pill (`Glass.Kind.PILL`).
   - Focus look:
     - grow `Tokens.GROW_CIRCLE` through `Tokens.focusEffect` (`shell/Tokens.kt:80-82, 161-175`);
     - a white 3 dp ring drawn like `vod/ui/CardView.kt:514-525` (`VodSizes.RING`, `RING_COLOR`).
   - No explanatory text anywhere.
   - Keys:
     - Left/Right move along the row, without wrapping;
     - Down → Manage profiles; Up → back to the last circle;
     - first focus is the current profile.
2. **At start** (`HomeActivity.onCreate`, `HomeActivity.kt:142-266`):
   - Before `rail` is set up (`:186`), work out
     `ask = ProfileRules.asksAtStart(cold, list.size, profiles.start(), list)`, where
     `cold = savedInstanceState == null && !intent.getBooleanExtra(EXTRA_SEARCH, false)`. The player's Search bubble
     (`PlayerActivity.kt:744-750`) can create HomeActivity after a Glass Home resume chose the profile: that start
     neither asks nor applies the start-with profile.
   - If not asking and `cold`, pick the profile now: the start-with profile if one is set, else the current one.
     Call `Profiles.setCurrent(it)` first (it writes nothing when it is already current), so the rail shortcuts
     (`Prefs`, read by `showRailServices()` at `:195`), Live recents and the next start all follow it, and so a
     repository not made yet starts on it (`VodRepositories.create` reads `current()`, F1 step 6) with no wasted
     library read. Then call `repo.useProfile` only if a repository already exists (`VodRepositories` made earlier
     in the process, e.g. by Glass Home's provider) and its `profile` differs. No picker view is created. With one
     profile and no start-with profile, this is one cached read and no write.
   - If asking:
     1. `rail.setSelected(HOME)`, so `onStart` at `:278` doesn't start Live TV.
     2. `setRailShown(false, 0)` (`:1557`).
     3. Skip `showRailServices()` (`:195`) and `showTab(HOME)` (`:255`).
     4. Add the picker.
   - On a pick: `Profiles.setCurrent(id)`, `useProfile`, `showRailServices()`, `showTab(HOME)`,
     `setRailShown(true, …)`, `rail.setProfile(...)`, remove the picker and drop its bitmaps, `focusPage()`.
3. **From the rail** (`onProfile`):
   - Stop the playing channel the same way leaving Live TV for another tab does, then show the picker.
   - Pick the same profile, or press Back: remove the picker and return focus to the profile row (Live TV restarts
     through the existing `showTab` path).
   - Pick another profile: the switch below.
4. **Switch** (`HomeActivity.applyProfile(id)`; also run from the `Profiles` listener when PlayerActivity switched it).
   A pick in the picker calls `Profiles.setCurrent(id)` first (persisted), and its listener runs `applyProfile`;
   `applyProfile` does nothing when `id` is the profile it applied last, so it never runs twice for one switch.
   1. `repo.useProfile(id)`
   2. `repo.rowSettings.servicesReloaded()`
   3. `showRailServices()`
   4. `vodPages.releaseAll()`: new in `vod/ui/VodPages.kt`, like `releaseHidden` (`:76-96`) but every page including
      Home's, and it clears `places`.
   5. `filmMode.forgetSnapshot()`: new public wrapper of `dropSnapshot` (`vod/play/FilmMode.kt:202`), so a return
      from a film whose Glass Home resume switched profile never shows the previous profile's Home picture
      (`FilmMode.onStart`, `:111-120`).
   6. `showTab(HOME)`
   7. `rail.setProfile(...)`
   8. `focusPage()`
5. **Back** (`dispatchKeyEvent`, `HomeActivity.kt:1579`): add a branch right after `FireDialog.dispatch` (`:1585`).
   While the picker shows, it takes all keys. Back at a cold-start picker finishes the activity; Back from a rail
   picker closes it. Menu does nothing while the picker shows.

### F2.3 Manage / Edit profile (`edit-profile.jpg`, built from SidePanel windows)
- **Manage profiles** (`SidePanel.open`, `ui/SidePanel.kt:234-283`):
  - one row per profile, through a new `iconRow` variant that takes a `View` (a 28 dp `ProfileCircle`);
  - an "Add profile" row (hidden at 5).
- **Add profile:**
  - `SidePanel.prompt` (`ui/SidePanel.kt:1376-1386`) titled "Name", then `ProfileRules.cleanName`.
  - The new profile gets `nextColor` and initials shown.
  - Then open its Edit window.
- **Edit profile** (`openSub`):
  - `pinned()` (`:125-138`) with a 96 dp circle and the name.
  - Rows:
    - "Name" (value: the name) → `prompt`.
    - "Initials" (value: "AL · Shown" or "Hidden") → `choice()` (`:1210-1229`), offering "Shown" or "Hidden".
    - "Picture": a row of 8 focusable 28 dp colour swatches, plus a ninth swatch showing the photo when `pic != 0`
      (it is the chosen one while a photo is set). This is a new public helper modelled on `buttons/sideBySide`
      (`:1113-1149`). Choosing a colour sets `color`, deletes the photo file and sets `pic = 0`. There is no separate
      "use photo" flag.
    - "Use your own picture" (value "From your phone") → `PhoneUpload`.
    - "Start with this profile" (On/Off) → `Profiles.setStart(id or null)`.
    - "Delete profile": not offered for the first profile. Asks with `FireDialog.ask(…, focus = 1)`
      (`ui/FireDialog.kt:101-108`), the question "Delete <name>? Their Continue Watching and My List go too.", answers
      "Delete" / "Keep".
- Every change: `Profiles.update` → listeners → `rail.setProfile` and the picker's circles refresh. For other
  profiles, `notifyChange(profiles)` (§F3).
- The colour palette: 8 fixed ARGB values in `ProfileRules.COLOR_VALUES`. Choose clear, distinct, mid-tone colours
  that read with white initials.

### F2.4 Phone upload of a picture
1. Pull out of `subs/FontImport.kt` into `ui/PhoneUpload.kt`:
   - the server, thread, lock and `stop` (`:109-146`);
   - `handle` (`:148-185`);
   - the popup UI (`:38-107`);
   - `localAddress` (`:288-294`);
   - `PORT 8765` and the static `running` lock (`:296-311`).
   - Parameters: `title`, `lines`, `pageHtml`/`accept`, `maxBytes`, and `save(bytes): String?` (the error text, or
     null when saved).
   - FontImport keeps its page text and behaviour and calls `PhoneUpload` with them.
   - One lock for both, so a font upload and a picture upload never collide.
2. **Picture page:**
   - `accept="image/jpeg,image/png,image/webp"`, which makes iPhones send JPEG rather than HEIC.
   - `maxBytes = 15 MB`.
   - TV popup title "Send a picture"; lines "Scan with your phone, or open:" with the address, and "Pick a photo. It's
     made small and kept on this TV."
3. **`save`**, on the server thread:
   1. write the upload to a temp file in `cacheDir`;
   2. read the bounds, then `ImageFit.sampleSize` towards 384 px (`ui/ImageLoader.kt:527-547`);
   3. apply the rotation from `ExifInterface(path)`; the `(InputStream)` form needs API 24 and minSdk is 22;
   4. centre-crop to a 320 px square with the Matrix approach of `ImageLoader.decode` (`:464-492`);
   5. JPEG quality 85 to `noBackupFilesDir/profiles/<id>.jpg.tmp`, then rename;
   6. delete the upload;
   7. `Profiles.update(pic = now)`.
   - Unreadable image: status "That picture couldn't be read. Try a JPEG or PNG."
4. No log lines. The status text shows on screen only.

### F2.5 Settings › Profiles
- `ui/SettingsCategory.kt`: add `PROFILES("Profiles", R.drawable.ic_head_profiles, listOf("Start with", "Manage profiles"))`
  just before `APP` (`:87`).
- `ui/SettingsPanels.kt` `renderCategory`:
  - "Start with" → `choice()` of "Ask every time" plus each profile name;
  - "Manage profiles" → the Manage window.
- Handle the new category in `HomeActivity.openCategory` (`HomeActivity.kt:1087`) and the
  exhaustive `when` in `SettingsPanels` (`:184-238`).
- Update `SettingsCategoryTest.kt:9-17` (order: … "TiviMate titles", "Profiles", "App") and its added-labels list.
  The icon must be unique (tested).

### F2.6 "What's new"
- `ui/SettingsPanels.appSection` (`:716-737`): a new `row("What's new")` directly under "Check for updates". It opens
  `openSub("What's new")`:
  - the title "Version ${updater.installedName}";
  - the newest entry's lines as `message`/`textBlock`;
  - `scrollsWithArrows` when the text is long.
  - The file is read on click only, never at start-up.
- `appSection` is shared by Settings › App and both player menus (`:236, :251-252, :267-268`), so all three get it.
- `ui/SettingsCategory.kt:87`: `APP` settings becomes `listOf("Check for updates", "What's new")`.
- `res/raw/whats_new.txt` format:
  - entries newest first, separated by a line `---`;
  - the first line of an entry is its heading, the rest are bullet lines `- …`.
  - It is not keyed by version, because CI sets the number at build time (`app/build.gradle.kts:14-15`).
  - Only the first entry is shown.
- First entry, exactly:
  ```
  Profiles
  - Everyone in the house can have their own profile, with their own Continue Watching, My List and watched marks.
  - Pick a colour or send your own picture from your phone.
  - Switch from the top of the menu on the left, or choose a profile to always start with in Settings › Profiles.
  - Each profile keeps its own recent channels, and its own order of streaming services on Home.
  - New: this "What's new" button, so you can see what an update brought.
  ---
  ```
- From now on, each release PR adds its entry at the top.

### Tests
- `shell/RailShapeTest` (`:409-421`):
  - the column sum now includes `PROFILE_DP + PROFILE_GAP_DP` and equals 540;
  - `settingsClearanceDp(540, MOST_TABS) >= 12`;
  - the fewer-tabs equality holds;
  - new `tabPitchShrinksByFourOnly`: (TAB_DP + TAB_GAP_DP) == 46, and icon and label constants are unchanged.
- `profiles/PickerRulesTest` (pure helpers in `ProfileRules`):
  - `addCircleHidesAtFive`
  - `firstFocusIsCurrent`
  - `pickSameProfileIsNoSwitch`
- `ui/SettingsCategoryTest`: new order, labels unique, icon unique.
- `ui/WhatsNewTest`:
  - `parsesNewestFirst`
  - `firstEntryHasHeadingAndLines`
  - `bundledFileHasNoLinksOrVersionNumbers`: reads `res/raw/whats_new.txt`, finds no `http` and no `1.0.`.
- `ui/PhoneUploadTest` (pure parts):
  - `rejectsOverMaxBytes` (413)
  - `pictureCropIsCentredSquare` (the Matrix maths)
  - `exifRotationMapping`
- `ui/SettingsWordsTest`: still passes. It has the 960×540 assumption at `:54`.

### Acceptance
- The rail looks as it does today, plus one 42 dp profile row (circle and name) under the logo, and each tab 4 dp
  closer. "Switch profile" appears only while that row is highlighted. Settings stays fully on screen with both
  service shortcuts on.
- The picker appears at cold start only with 2 or more profiles and no start-with profile. Its text is "Who's
  watching?", the names, "Add profile" and "Manage profiles" only.
- With one profile, or with a start-with profile set, start-up does no picker work.

---

## Stage F3: FirePlayer side of the Glass Home interface

### Owned files
- `history/ContinueProvider.kt`
- `history/VodContinue.kt`
- `history/ContinueWatching.kt`
- `PlayerActivity.kt` (`:773-845`)
- `vod/data/VodRepositories.kt` (notices, already F1)
- Tests in `app/src/test/java/app/fireplayer/history/`.

### Contract (additive)
| Request | Answer |
|---|---|
| `content://<pkg>.continue/profiles` | Columns `id, name, color (ARGB int), initials ("" when hidden), first (1/0), has_picture (0/1)`, in FirePlayer's order. Same `allowed()` gate (`ContinueProvider.kt:104-108`). The cursor's notification URI is `profiles`. |
| `items[?lists=all][&profile=<id>]` | As today, read from `repo.libraryOf(resolve(id))`. Adds a column `profile` (the id that answered). A missing or unknown id means the first profile. Notification URI: `items` for the first, `profiles/<id>` otherwise. |
| `items/<ID>?profile=<id>` (delete) | Removes from that profile's library. |
| `items/<ID>/episodes?profile=<id>` | That profile's positions. |
| `ACTION_RESUME` / `ACTION_PLAY_EPISODE` + optional `app.fireplayer.extra.PROFILE` | See step 4. |

Notices (D8):
- the first profile's library changes → `items`, as today;
- profile N's → `profiles/<N>`;
- add, rename, colour, picture or delete → `profiles`.

### Steps
1. **`ContinueWatching.kt`** (`:50-56`):
   - add `PROFILES = Uri.parse("content://$AUTHORITY/profiles")`, `fun profileUri(id)`, `EXTRA_PROFILE = "app.fireplayer.extra.PROFILE"`;
   - add `PARAM_PROFILE = "profile"`.
2. **`ContinueProvider`**:
   - `MATCHER` (`:116-120`): add `profiles` → `PROFILES`.
   - `query` (`:32-65`):
     - `PROFILES` → `Profiles.of(context).list()` rows. Its column set (`all`, `:40`) is the profile columns, not
       the items columns, and a projection is filtered against them as today;
     - `ITEMS` → `VodContinue.items(context, lists, columns, profile)`, with
       `profile = ProfileRules.resolve(uri.getQueryParameter(PARAM_PROFILE), list)`;
     - `setNotificationUri` uses `ITEMS` or `profileUri`.
   - `delete` (`:67-78`) and the episodes branch pass the profile.
   - `getType` gets a `PROFILES` entry.
   - No new log lines.
3. **`VodContinue`** (`:51-199`):
   - `COLUMNS += "profile"`.
   - `items`, `rows`, `lists`, `remove`, `episodes` and `request` take a `VodLibrary` (`repo.libraryOf(profile)`) in
     place of `repo.library`.
   - `remove` calls `library.removeFromContinueWatching` after a `library.inContinueWatching` check, not the repo's
     active-library methods (`:140-145`).
   - `episodes` uses `library.positionOf`.
   - The `newInContinue` flags stay shared (Settings › Rows is shared).
   - The provider never calls `useProfile`. Reads must not depend on, or change, the active profile.
4. **`PlayerActivity`** (`:773-845`): for RESUME and PLAY_EPISODE of a FirePlayer title only, inside the
   `LibraryContinue.isLibraryId(rowId)` branch (`:775`). The TiviMate/other-app branch (`:812-827`) is unchanged (D7):
   1. `id = ProfileRules.resolve(intent.getStringExtra(EXTRA_PROFILE), list)`; no extra means FIRST (D7).
   2. `Profiles.of(this).setCurrent(id)`.
   3. `VodRepositories.repository(this).useProfile(id)`.
   4. Then `VodContinue.request(this, rowId, episodeId, id)`, which uses `Sources.get(this).libraryFor(id)`
      (`:151-166`).
   - The play's `playProfile` is `id`. A HomeActivity behind it applies the switch through its `Profiles` listener.
5. **Unused libraries:** when a provider read loads a library that is neither the active one nor Glass Home's last
   asked one, keep at most 2 loaded and `forgetProfile` the oldest non-active one.

### Tests
- `history/LibraryContinueTest` / new `history/ProfileContinueTest` (repository with memory stores):
  - `noProfileParamAnswersTheFirst`
  - `unknownProfileAnswersTheFirst`
  - `profileParamAnswersThatProfilesLists`
  - `answerNamesTheProfile`
  - `removeActsOnTheNamedProfileOnly`
  - `episodesUseTheNamedProfilesPositions`
  - `readingAProfileDoesNotSwitchTheActiveOne`
  - `profilesRowsInOrderWithFirstFlagAndHiddenInitialsEmpty`
- `history/ContinueNoticeTest` (new):
  - `firstProfileChangeNotifiesItems`
  - `otherProfileChangeNotifiesItsOwnUriOnly`
  - `listChangeNotifiesProfiles`

### Acceptance
- An old Glass Home (no parameter or extra) gets exactly today's answer for the first profile, and is woken only by
  first-profile changes.
- `/profiles` returns the list without the caller's profile changing.

---

## Stage G1: Glass Home profile choice

### Owned files
- `HomeSettings.java`
- `ContinueWatching.java`
- `HomeActivity.java`
- `SettingsPanel.java`
- Tests: `launcher/app/src/test/java/app/glasshome/launcher/ContinueWatchingTest.java`, `SettingsTest.java`.

### Steps
1. **`HomeSettings`** (pattern `:38-45`):
   - `String fireplayerProfile()` on key `fireplayer_profile` (null = the first profile);
   - `setFireplayerProfile(String id)` removes the key when `id == null` or the id is the first profile.
2. **`ContinueWatching`:**
   - Constants `PROFILES_PATH = "profiles"`, `PARAM_PROFILE = "profile"`, `EXTRA_PROFILE = "app.fireplayer.extra.PROFILE"`.
   - `query(context, profile)` (`:286-320`): append `profile=<id>` only when non-null. `Lists` gets a
     `String profile` read from the optional `profile` column; absent means null, the first profile.
   - `delete(context, id, profile)` (`:410`) and `episodes(context, id, profile)` (`:427`): append the parameter only
     when non-null.
   - `resumeIntent(id, profile)` (`:470`) and `playEpisodeIntent(id, episodeId, profile)` (`:463`): put the extra only
     when non-null.
   - `static List<Profile> profiles(context)`:
     - queries `content://<pkg>.continue/profiles` on the caller's worker thread with an unstable client;
     - reads by name `id, name, first`;
     - an empty or missing `name` column means none (an old FirePlayer).
   - `Watcher.watch()` (`:497-503`):
     - watch `items` when the answered profile is null or the first;
     - otherwise watch `content://<pkg>.continue/profiles/<id>`;
     - in both cases with `notifyForDescendants = true`;
     - re-register when the answered profile changes.
     - Android also tells an observer of `profiles/<id>` when `profiles` itself is notified (a parent's notice reaches
       observers of its descendants). That is wanted: when the chosen profile is deleted, Glass Home asks again, the
       answer comes from the first profile, and the watcher moves back to `items`.
3. **`HomeActivity`:**
   - `refreshContinue` (`:1773`): `ContinueWatching.query(this, settings.fireplayerProfile())`.
   - Resume (`:1959`), remove (`:1975`), episodes (`:2224`) and play episode (`:2321`) pass `continueLists.profile`,
     the profile the cards came from. Don't re-read the setting.
4. **Settings:**
   - Keep an in-memory `fireplayerProfiles` list.
   - In `openSettings` (`:2811`): run one `runOff(worker)` query of `profiles(this)` each time Settings opens. Never at
     start-up, and never on the main thread.
   - After the `HOME ROW` toggle (`:2866`), and only when 2 or more profiles are known, add for each:
     `Option.choice("FIREPLAYER PROFILE", name, "", id, null, checked)`.
     - `checked` = the saved id, or the `first` row when the saved id is absent or not listed.
   - If the answer arrives or differs while the panel is open: `panel.setOptions(options, panel.focusedIndex())`.
   - If the saved id is no longer listed, clear the pref, but only on a real answer: `profiles(this)` returned a
     list that includes the `first` row. No answer (null: FirePlayer busy, updating or restarting) or an old
     FirePlayer's empty answer never clears it.
   - `profiles(context)` returns null when FirePlayer couldn't be asked, as `query` does (`:286-320`), and an empty
     list for an old FirePlayer, so the two are never confused.
   - `SettingsPanel.groupOf` (`:264-280`): `"FIREPLAYER PROFILE"` → heading `"FIREPLAYER"`.
5. **`onSettingChosen`** (`:3347`): add the branch for `"FIREPLAYER PROFILE"` **before** the final `else` that calls
   `setBackground` (`:3408-3414`). It does:
   1. `settings.setFireplayerProfile(first ? null : value)`;
   2. `showContinue(Lists.NONE)`, so another person's cards never linger;
   3. mark the list stale;
   4. `refreshContinue()`;
   5. `continueWatcher.watch()`.
6. Never log profile names or ids. The artwork and TMDB caches stay as they are (keyed by title).

### Tests (Robolectric, existing `FakeFirePlayer` at `ContinueWatchingTest.java:66`)
- `ContinueWatchingTest`:
  - `noProfileChosenSendsTodaysRequest` (no `profile` param, no extra)
  - `chosenProfileIsSentOnItemsDeleteEpisodesAndIntents`
  - `answerWithoutProfileColumnIsTheFirst`
  - `oldFirePlayerProfilesAnswerIsEmpty` (the items-columns cursor)
  - `watcherWatchesItemsForFirstAndProfileUriOtherwise`
- `SettingsTest`:
  - `profileSectionHiddenWithFewerThanTwo`
  - `profileSectionListsProfilesWithFirstCheckedByDefault`
  - `choosingAProfileSavesRefreshesAndDoesNotChangeBackground`
  - `choosingFirstRemovesThePref`
  - `unlistedSavedProfileFallsBackToFirst`
  - `noAnswerOrOldFirePlayerKeepsTheSavedProfile` (null and empty `profiles` answers leave the pref as it was)

### Acceptance
- With an old FirePlayer, or with one profile, Glass Home behaves and requests exactly as 1.0.47 does, and no section
  shows.
- With 2 or more profiles, the chosen profile's Continue Watching fills Home, Movies and TV Shows. Resume, Remove and
  Episodes act on that profile.

---

## Verification

1. **Unit tests per stage** (the tests named above), then the full suites:
   - FirePlayer: `./gradlew :app:testDebugUnitTest` in `/home/user/firestick-player`.
   - Glass Home: `./gradlew testDebugUnitTest` in `/home/user/glass-home-firetv/launcher`.
   - Both green, and no existing test is deleted or weakened, except the constant updates in `RailShapeTest` and
     `SettingsCategoryTest`.
2. **Release builds** of both (`assembleRelease`) with no new dependencies: `app/build.gradle.kts` and
   `launcher/app/build.gradle` dependency blocks are unchanged.
3. **Greps before PR:**
   - no `onDowngrade` added and no VERSION change;
   - no `Log.` line containing `name`, `address` or `profile` values;
   - `whats_new.txt` contains no links.
4. **Max checks** (done by the orchestrator, not in this spec's stage work):
   1. Install over the current release: existing Continue Watching, My List, watched marks, resume points and the copy
      last played are all in the first profile; Live recents and the services order are unchanged.
   2. Add a second profile: it is empty. Play a film there and stop: it appears only in that profile. Switch back: the
      first profile is unchanged. Resume plays the same copy at the same place.
   3. Rail:
      - one row under the logo;
      - "Switch profile" appears only when it is highlighted;
      - with both service shortcuts on, Settings is fully visible;
      - collapsed, it shows the circle only;
      - Up from Search reaches it, Down from it reaches Search, Up from it reaches Settings and Down from Settings
        reaches it;
      - the tabs look as before apart from sitting 4 dp closer.
   4. Picker:
      - at cold start with 2 profiles: "Who's watching?", circles, ring and grow on focus, Add profile, Manage profiles;
      - Back leaves the app;
      - Live TV doesn't start underneath.
   5. Start with a profile: the picker is skipped. "Ask every time" brings it back.
   6. Picture upload by QR from a phone (JPEG from an iPhone, PNG from Android): rotated correctly, square, shown in the
      rail and picker. A font upload still works.
   7. Per-profile services order and rail shortcuts; per-profile Live recents (Channel History and Home's Recent window).
   8. Delete the second profile: its `vod_p2.db`, `resume_tracks_p2`, `@2` keys, `recent_profile` rows and picture are
      gone. The first profile is untouched.
   9. Glass Home:
      - the profile choice appears only with 2 or more profiles, the first profile by default;
      - choosing the second shows its rows;
      - Resume, Remove and Episodes act on it, and FirePlayer opens in that profile afterwards.
   10. Compatibility:
       - new FirePlayer + Glass Home 1.0.47: it shows the first profile, and Resume plays the first profile's place;
       - Resume of a TiviMate row from Glass Home leaves FirePlayer's current profile as it was;
       - after a Glass Home resume in profile 2, the player's Search bubble opens Home in profile 2 with no picker;
       - Glass Home new + FirePlayer 1.0.374: no section, rows as before;
       - FirePlayer new → downgrade to 1.0.374 → upgrade: the old version opens `vod.db` and `live.db` and shows the
         first profile's data; after the upgrade, every profile is intact.
   11. "What's new" appears under "Check for updates" in Settings › App and in both player menus, and shows the
       Profiles entry offline.
   12. Lean: cold start time and Home memory with one profile are within noise of the previous release. Switching
       shows no jank.
