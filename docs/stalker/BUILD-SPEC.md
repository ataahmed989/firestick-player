# Stalker portal (MAG / Ministra) playlists: build spec

**Scope.** Stalker portals become a third playlist type, beside Xtream Codes and M3U. Live TV only: no VOD, series
or catch-up. Built on branch `claude/blissful-mayer-2nf8z9` (main is release 1.0.389). Line anchors are at `cda44ef`.

**Sources.** This spec comes from three read-only maps (playlists/sync, live playback, the portal protocol) and from
re-reading the files cited here. The protocol facts come from the official Stalker Portal 4.9.35 server source and
the 5.0.3 client source, and agree with the Kodi pvr.stalker, IPTVnator, patina-iptv, stalkerhek and MacReplay
clients. Each fact is labelled:
- **V**: verified in the official source;
- **R**: consistent across the reference clients;
- **I**: inferred.

No code is copied from any client. Lumora is a reference only: its licence is noncommercial.

**Status of the earlier documents.** docs/live-tv-upgrade/RESUME.md:104-105 and CORRECTIONS.md:96-97 asked for this
update. Every rule in docs/live-tv-upgrade/BUILD-SPEC.md §2.1 still holds. Rule 6 there (the fresh-link seam at
`liveMediaItem`) is met in a different place, explained in §5.

---

## 0. Rules for every stage

1. **Storage compatible both ways.**
   - Never bump `LiveDb.VERSION`: it is 6 at `live/LiveDb.kt:784`, and there is no `onDowngrade`.
   - Add no column. The one new table is created with `CREATE TABLE IF NOT EXISTS` on first need, the same pattern as
     `recent_profile` (`LiveDb.kt:747-763`).
   - An older FirePlayer must open the database, list the playlist, and neither crash nor send portal credentials
     anywhere (§1.4).
2. **M3U and Xtream behave exactly as today.**
   - Every shared function keeps its current default behaviour byte for byte: `Http.open/text/lines`,
     `PlayerFactory.buildLive`, `LiveSync.syncEpg`'s XMLTV path, `SyncGuard` and `LiveSession`.
   - The new code paths run only for `kind == STALKER`, or for a `stalker://` URL.
3. **The live playback machinery stays untouched.**
   - No edits to PlayerHost, MultiviewPlayer, PlayerJobs, Retiring, DecoderHealth, LivePictureWatch, LiveRefusal,
     LiveReconnect, LetGo or LiveSession.
   - The only playback-side edit is one line in `PlayerFactory.buildLive` (§5).
   - BUILD-SPEC §2.1 invariants 1-5 hold unchanged.
4. **Privacy.**
   - Never log these, and never put them in an exception message or cause: the portal URL or host, the endpoint, the
     MAC, the token, the serial number or device ids, the login or password, a `cmd`, a play link, a response body.
   - Log lines are fixed literals plus numbers, codes, exception class names and the playlist's UUID, as
     `LiveSync.kt:151,185,223,238,265,272,314,327` already do.
   - The `get_profile` body is the portal's whole user row, including login, password and token
     (V, `stb.class.php:633`). It is parsed for a few fields and then dropped.
   - The placeholder URL (§5.1) carries the channel's `cmd`, which for a direct channel can hold a stream login. It is
     as secret as an Xtream stream URL: stored in `channel.url` like those, never logged.
   - **Sync path.** JDK network exceptions (`UnknownHostException`, `SocketTimeoutException`, …) can hold the host in
     their message. They pass through unchanged, so `SyncPlan.describe` (`SyncPlan.kt:267-284`) still picks the right
     status text. LiveSync logs only their class name (`LiveSync.kt:272, 327`); keep it that way.
     `org.json.JSONException` messages quote the answer, so they get the same class-name-only treatment.
   - **Playback path.** Media3 logs "Playback error" with the whole cause chain. So every throwable that leaves
     `PortalLinkDataSource` is replaced (§5.3): network and JSON exceptions, runtime exceptions, and the stream's own
     HTTP errors, for every delegate that serves a portal (placeholder opens, HLS reloads and segments). Only
     `InterruptedIOException` passes through as it is.
5. **No new dependencies.**
   - Use only `HttpURLConnection` (through `Http`), org.json, `android.util.JsonReader` and Media3 1.8.0, all already
     present.
   - Pure classes use only `java.*`, `kotlin.*` and org.json, so the JVM unit tests (`app/build.gradle.kts:67-69,
     94-96`) can run them.
   - Do not use `android.net.Uri`, `android.util.Base64` or `java.util.Base64` in them. `java.util.Base64` needs
     API 26, and minSdk is 22.
6. **Lean.**
   - Nothing new at app start.
   - No timer while no Stalker stream plays. The only timer is the keep-alive in §5.5.
   - Big answers are streamed and never held whole: the channel list and EPG can be tens of MB (R).
   - Every portal call is off the main thread.
7. **Plain user text**, in the same voice as `LiveSettings.kt`. No protocol words reach the user: never "token",
   "handshake" or "load.php".

---

## 1. Decisions (settled here)

### 1.1 Where a Stalker playlist lives (no VERSION bump)

| Data | Stored in | Notes |
|---|---|---|
| type | `playlist.kind = "stalker"` | New `PlaylistKind.STALKER("stalker")`, `LiveModels.kt:9-15`. |
| portal address | `playlist.url` | As typed, after `normalized()` (`LiveSettings.kt:483-486`). The API endpoint is found from it (§3.2). |
| MAC | `playlist.username` | Canonical `AA:BB:CC:DD:EE:FF` in upper case. This is also the self-heal marker (§1.3). |
| portal password (optional) | `playlist.password` | Used only for `do_auth`. Shown as the Set/Not set badge, like Xtream's. |
| stream format | `playlist.output` | `"auto"` (default for Stalker), `"ts"` or `"m3u8"`. Older versions read it only for Xtream. |
| viewer's XMLTV override | `playlist.epg_url` | Unchanged meaning. Blank means the portal's own guide. |
| expiry | `playlist.expires_at` | Best effort, from `account_info.get_main_info` (§3.6). |
| connection allowance | `playlist.max_connections` | **Set by the viewer** for Stalker (portals don't report it). 0 means 1. Sync never writes it for Stalker. |
| login, serial, device id, device id 2, signature (all optional) | new table `stalker_portal` | Created on the first save of any of these. Most playlists never have a row. |
| token, endpoint, watchdog interval | memory only | Never stored. The endpoint is found again in each process. That costs nothing in the usual case, because the probe *is* the sign-in handshake (§3.2). |
| play links | never stored | Minted at every open (§5). |

```sql
CREATE TABLE IF NOT EXISTS stalker_portal(
  playlist_id TEXT PRIMARY KEY, login TEXT NOT NULL DEFAULT '', serial TEXT NOT NULL DEFAULT '',
  device_id TEXT NOT NULL DEFAULT '', device_id2 TEXT NOT NULL DEFAULT '', signature TEXT NOT NULL DEFAULT ''
) WITHOUT ROWID
```

**Identity values are never derived from the MAC.**
- The first map suggested generating the serial number and device ids from the MAC (md5/sha256 conventions). This
  spec rejects that.
- Kodi and patina never generate them. Kodi sends an all-zero serial number and empty ids.
- Generating them amounts to forging a set-top box's identity.
- The portal also pins the first non-empty pair it sees (V, `stb.class.php:466-530`). A wrong guess would lock the
  account to values that belong to no device.
- So these are optional fields, left blank unless the provider issued them.

### 1.2 What a Stalker channel row holds (existing `channel` columns)

| Column | Value |
|---|---|
| `id` | The portal's channel `id` as a string. It is stable, so favourites, recents (per profile), zap group and order follow it. Never derived from `cmd`, which can change between fetches: `ch_links` are ordered by `priority, rand()` (V, `itv.class.php:1570-1600`). |
| `number` | `number`. It may arrive as a quoted string. Falls back to position + 1, as Xtream does (`LiveParsers.kt:193`). |
| `name`, `logo` | `name`. `logo` is used as given when it is an absolute URL, else resolved as `<base>/misc/logos/320/<logo>` (V, `itv.class.php:1528-1550`). |
| `group_id` | `tv_genre_id`, when it is one of the genres listed. Otherwise null, as for Xtream (`LiveParsers.kt:197`). |
| `epg_ref` | `xmltv_id` when it is non-blank. Otherwise `sp:<first 8 chars of playlist id>:<id>`. The prefix keeps one portal's synthetic refs from ever matching another playlist's through the exact-ref fallback (`LiveDb.kt:640-661`). |
| `archive_days` | `tv_archive_duration / 24` when `enable_tv_archive == 1` (Stalker counts hours). Display only, like Xtream's. |
| `url` | The **placeholder** `stalker://<playlistId>/<channelId>.<ts\|m3u8>?l=<0\|1>&c=<percent-encoded cmd>` (§5.1). |

**Rows skipped:**
- `cmd` starting with `udp://wtf`: the channel is not subscribed (V);
- duplicate ids;
- rows with no id.

**Which `cmd` goes into the placeholder.** When the row has a `cmds` array, take the entry with the lowest
`(priority, id)`, so the stored URL stays the same from one sync to the next. Otherwise take the row's `cmd`.

### 1.3 Self-heal after an older version edits the playlist

- An older version reads `"stalker"` as M3U (`LiveModels.kt:13`). If the viewer then edits that playlist there,
  `savePlaylist` writes `kind = "m3u"` (`LiveDb.kt:138`). Any save does this, including reordering the playlists
  (`LiveSettings.kt:609`) and the group settings, not only the playlist window's rows.
- No M3U playlist ever has a username:
  - `addM3u` creates it with `""` (`LiveSettings.kt:465-470`);
  - the M3U branch never edits it (`:364-378`);
  - nothing else creates playlists (grep: `LiveSettings.kt:459,469` only).
- So `PlaylistKind.read(code, username)` returns STALKER when `code == "m3u"` and `username` matches
  `^([0-9A-F]{2}:){5}[0-9A-F]{2}$`. Otherwise it returns `of(code)`.
- `LiveDb.playlistAt` (`:769-775`) calls it. The next save writes `"stalker"` back.

### 1.4 An older FirePlayer with a Stalker playlist present (accepted, nothing crashes, no data lost)

**What it shows and does:**
- It lists the playlist under "M3U playlist", with the host only. The MAC is never shown, because the M3U branch
  never shows the username.
- Its sync fetches the portal address as if it were M3U, with no cookie, MAC or token. The fetch fails with "That
  link isn't an M3U playlist" or an HTTP status (`LiveSync.kt:248-251, 270-273`). Channels, favourites, groups and
  guide are kept, and tries back off.
- It never runs the guide for this playlist. Its `epgUrl()` is null: `playlist_epg_url` stays empty, and the kind
  isn't Xtream (`LiveSync.kt:333-334`). The programme rows the new version stored still show.

**Playback in the older version:**
- Tuning fails locally. `new URL("stalker://…")` throws inside `DefaultHttpDataSource`, so no network request is made.
- The existing reconnect rules keep retrying quietly while the viewer stays on the channel.

**Residual cases:**
- An edit in the older version flips the kind; §1.3 undoes that.
- Turning "Include TV channels" off in the older version empties the channel list, as it would for any playlist. The
  next sync in the new version brings the channels back. Favourites stay; recents of channels removed meanwhile go,
  which is today's rule.
- A playlist deleted in the older version leaves an orphan `stalker_portal` row. It is swept (§2, step 5).

### 1.5 Connection limits

- Leases are per playlist, as today: `ConnectionBudget` (`LiveSession.kt:100-123`), `MultiviewLeases`, and the
  SyncGuard update lease (`SyncGuard.kt:144-147`).
- Stalker accounts usually allow one stream per MAC:
  - Flussonic temporary links send `X-Max-Sessions: 1` (V);
  - panels enforce their own limit (I).
- So `max_connections = 0` means 1, the existing default (`LiveSession.kt:106`, `MultiviewRules.kt:214`).
- The viewer can raise it in the playlist window (§6). Multiview then allows that many pictures from the portal, with
  the existing messages (`MultiviewRules.kt:217-222`).
- Portal API calls are not streams and take no lease. The sync's update lease stays exactly as today: requests go to
  the provider's own host, so manual updates let go of the channel and automatic ones wait (`SyncPlan.kt:56-64`).
- A refusal in `create_link` maps onto the HTTP codes `LiveRefusal` already speaks (§5.3):
  - `limit`: 403;
  - first refusal: quick retry after 1 s;
  - second refusal: "This channel isn't available right now / The provider answered 403", then slow retries
    (`LiveRefusal.kt:41-57, 79`).

### 1.6 Per-profile channel history

Nothing changes. Recents are keyed by `ChannelKey(playlistId, channelId)`:
- `LiveDb.kt:701-735` holds `recent` and `recent_profile`;
- they are noted on every tune at `LivePage.kt:1496-1497`;
- they are read by Channel History and the picker (`ChannelPicker.kt:105-108`).

The Stalker channel id is the portal's stable `id` (§1.2), so the keys work unchanged.

The other per-channel keys also work unchanged:
- favourites: `LiveDb.kt:671-684`;
- the zap group: `LivePage.kt:2710-2713`;
- the last channel: `LivePage.kt:2702-2704`. It is one global preference, not per profile, as today.

### 1.7 Guide (EPG)

- The guide reads only the `program` table (`LiveDb.kt:640-661`), so portal programmes are written there through the
  existing `LiveDb.replaceProgrammes` (`:292-366`). That reuses generation swap, `accept`, put-off, prune and the
  exact-ref fallback, and older versions read the rows too.
- One bulk `itv.get_epg_info` call per refresh, streamed, during sync. Ministra returns programmes with
  `time_to > now` and `time < now + (period+2) h`, so the current programme is included (V, `epg.class.php:572-617`).
  The period is 22, giving 24 h ahead.
- Portal guides are refreshed every `min(EPG update interval, 12 h)`, so the 24 h window never runs dry.
- `get_short_epg` is not used in v1. The guide has no per-channel lazy path, and adding one would change GuideView.
  It is a limitation (§10).
- If the viewer sets their own XMLTV link (`epg_url`), the existing XMLTV path is used instead, matched by
  `xmltv_id`.

---

## 2. Stage S1: model and storage

**Owned files:** `live/LiveModels.kt`, `live/LiveDb.kt`, plus a new test `app/src/test/java/app/fireplayer/live/PlaylistKindTest.kt`.

**Steps:**
1. **`LiveModels.kt:9-15`.**
   - Add `STALKER("stalker")`.
   - Keep `of()` falling back to M3U.
   - Add `fun read(code: String?, username: String?): PlaylistKind` (§1.3) with `MAC_RE` alongside it.
   - Update the `Playlist` KDoc (`:17-21`) to say what the columns mean for Stalker (§1.1 table).
2. **`LiveDb.playlistAt` (`:769-775`).** Use `kind = PlaylistKind.read(c.getString(2), c.getString(4))`.
3. **The `stalker_portal` sidecar,** next to `ensureRecentProfile` (`:747-763`):
   - `data class StalkerExtra(login, serial, deviceId, deviceId2, signature)` lives in `LiveModels.kt`. All fields
     default to `""`.
   - `fun stalkerExtra(playlistId): StalkerExtra` returns empty values when the table or row is absent. It is cached
     like `recentProfileMade` with `@Volatile stalkerMade: Boolean?`. It never creates the table on a read.
   - `fun saveStalkerExtra(playlistId, e)` runs `ensureStalker(db)`, then INSERT OR REPLACE. When every field is
     blank, it deletes the row instead.
4. **`deletePlaylist` (`:150-166`).** Inside the transaction, add
   `if (hasStalker(db)) db.delete("stalker_portal", "playlist_id = ?", arrayOf(id))`.
5. **`fun sweepStalker()`.** Run `DELETE FROM stalker_portal WHERE playlist_id NOT IN (SELECT id FROM playlist)`, only
   when the table exists, once per process. LiveSync calls it from `updateDue` beside `tidyProgrammes`
   (`LiveSync.kt:105`).
6. **`fun setMaxConnections(id, n)`.** A single `UPDATE playlist SET max_connections = ?`. Then
   `listChanges.incrementAndGet()`.
7. **`fun channelEpgRefs(playlistId): Map<String, String>`.** `SELECT id, epg_ref FROM channel WHERE playlist_id = ?
   AND epg_ref IS NOT NULL`. It maps each portal `ch_id` to the ref its programmes are stored under.

**Tests (JVM):**
- `PlaylistKind.read`:
  - `"stalker"` → STALKER;
  - `"m3u"` + MAC → STALKER;
  - `"m3u"` + `""` → M3U;
  - `"m3u"` + `"user"` → M3U;
  - `"xtream"` + MAC → XTREAM (only "m3u" heals);
  - unknown code → M3U.
- The SQL is checked on the device in S6 (no Robolectric in this project).

**Acceptance:**
- `VERSION` is still 6.
- `grep -n "onUpgrade\|VERSION" LiveDb.kt` shows no change.
- On an existing database, no table is created until a Stalker extra is saved.

---

## 3. Stage S2: protocol client (pure core plus transport)

**Owned files (all new, package `app.fireplayer.live.stalker`):**
- `StalkerProtocol.kt`: pure rules (URLs, headers, classification, MAC, cmd, placeholder, redaction).
- `JsonIn.kt`:
  - a 12-method streaming-reader interface;
  - `AndroidJsonIn(android.util.JsonReader)`.
- `StalkerParser.kt`: pure parsing (genres, channels, ordered-list pages, EPG, account), over org.json or `JsonIn`.
- `StalkerSession.kt`:
  - `StalkerSession`: sign-in, single-flight renewal, calls, `link()`, `ping()`;
  - `PortalHttp` interface;
  - `HttpPortal` production implementation over `Http.open`.
- `StalkerPortals.kt`: the process-wide registry, one session per playlist id, plus the keep-alive scheduler (§5.5).

**Also edited:** `live/LiveSync.kt`, only the `Http` object (`:406-503`), and only additively (step 1).

### 3.1 Http: an optional header and timeout parameter (additive)

- Signature: `open(url, headers: Map<String,String> = emptyMap(), connectMs: Int = 10_000, readMs: Int = 30_000)`
  (`LiveSync.kt:415`).
- Inside the redirect loop (`:419-436`), keep today's order:
  1. set the timeouts;
  2. set `User-Agent` to UA;
  3. set `Accept-Encoding: gzip`;
  4. then apply `headers` (a `User-Agent` there overrides).
- On a redirect, re-send `Cookie`, `Authorization` and `SN` only when the new host equals the first request's host
  (`SyncPlan.sameHost`, `SyncPlan.kt:176-189`). Other headers go on.
- `text()` (`:450`) and `lines()` (`:480`) pass the same optional parameters through.
- With the defaults, M3U and Xtream send exactly what they send today. A regression test pins this (§9.1 T5).

### 3.2 Endpoint discovery (in memory, once per session)

`StalkerProtocol.endpointCandidates(portalUrl)`:
1. Normalise:
   - drop the query and fragment;
   - drop a trailing `/` and `/index.html`.
2. Build the candidates, in order:
   1. the path itself, when it ends in `.php`;
   2. when the path ends in `/c`: parent + `/server/load.php`;
   3. base + `/server/load.php`;
   4. base + `/stalker_portal/server/load.php`, unless the base already contains `stalker_portal`;
   5. base + `/portal.php` (reseller panels, I).

   `load.php` is the official endpoint (V, `xpcom.common.js:386-394`). `portal.php` is not in the official source.
3. Probe each candidate with the real handshake (§3.4):
   - accept the first that answers JSON with a non-empty `js.token`;
   - `UnknownHostException`, `ConnectException` or `NoRouteToHostException` stops the whole probe, because every
     candidate is on the same host;
   - a timeout, 4xx/5xx or HTML moves on to the next candidate;
   - when none gives a token: a 5xx, 408 or 429 from any candidate is rethrown (the server's failure: a portal whose
     scripts are down answers 502 where it lives and 404 elsewhere); else, with no answer at all, the last network
     failure; else `NoEndpoint`.
4. `base` is the endpoint minus `/server/load.php` (or minus `/<file>.php`). `referer` is `base + "/c/"`.
5. Logos and relative links resolve against `base`.

### 3.3 Requests and headers (every call)

- **Query.** `<endpoint>?type=<t>&action=<a>&<params>&JsHttpRequest=1-xml`. Every value is encoded with
  `java.net.URLEncoder` (UTF-8).
- **Headers** (`StalkerProtocol.headers(cfg, token)`):
  - `User-Agent: Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3`. It stays constant, because channel links can be filtered on UA plus X-User-Agent (V, `stb.class.php:54-58`, `itv.class.php:1611-1622`).
  - `X-User-Agent: Model: MAG250; Link: WiFi`.
  - `Referer: <base>/c/`.
  - `Accept: */*`. `Accept-Encoding: gzip` comes from Http.
  - `Cookie: mac=<MAC urlencoded>; stb_lang=en; timezone=<TimeZone.getDefault().id or "UTC">`. The timezone must be a
    valid zone, or PHP throws (V, `stb.class.php:99-101`).
  - `Authorization: Bearer <token>` on every call except the handshake.
  - `SN: <serial>`, only when the viewer set a serial number (I).
- **Timeouts.**

| Call | Connect / read | Retries |
|---|---|---|
| sign-in calls, `create_link`, `get_genres`, `get_main_info`, pages | 8 s / 10 s in sync; in playback, `min(4 s / 5 s, time left of an 8 s deadline)` | In sync: 2 retries on connection reset, an empty body, 5xx, 408 or 429, after 600 ms then 1.2 s; a page that still fails is asked once more after 1 s. In playback: none. |
| `get_all_channels` | 10 s / 60 s | none (falls back to paging) |
| `get_epg_info` | 10 s / 90 s (the server runs one SQL query per channel before it answers) | none |

- **Size caps.**
  - Small answers are read through a capped reader: 2 MB, then `SyncPlan.TooLarge`.
  - `get_all_channels`: 96 MB through `CountingInputStream`.
  - `get_epg_info`: 128 MB.
  - Rows: 60 000 channels at most; paging stops after 1 000 pages.
- **Pacing.** After the first connection reset or 429 from a portal, sync calls to it are spaced at least 250 ms apart for
  the rest of the session (R). Playback calls are never paced.
- **Never called:** `stb.logout`. It blanks the account's MAC and device ids on the server (V, `stb.class.php:2290-2307`).
  A test asserts it is never called.

### 3.4 Sign-in (handshake, then get_profile), single-flight per playlist

1. **Handshake.** `type=stb&action=handshake&token=` with no Bearer. Read `js.token`, and `js.random` on 5.x.
2. **get_profile.** `type=stb&action=get_profile` with the Bearer token. The server stores that header's token as the
   account's current one (V, `stb.class.php:588`). Parameters:
   - `hd=1&ver=<Kodi's ver string, contains "Player Engine version: 0x566">`. The ver string is required (V, `:536-549`).
   - `num_banks=2&sn=<serial or empty>&stb_type=MAG250&client_type=STB&image_version=218&video_out=hdmi`.
   - `device_id=<or empty>&device_id2=<or empty>&signature=<or empty>`.
   - `auth_second_step=0&hw_version=1.7-BD-00&not_valid_token=<js.not_valid or 0>&timestamp=<epoch s>`.
3. **Status** (V, `stb.class.php:388-583`):
   - `0` or absent: OK. Keep:
     - `watchdog_timeout` (clamped to 30..300, default 120);
     - `force_ch_link_check`.

     Drop the rest of the body.
   - `2`: a login is required. If a login is saved:
     1. call `type=stb&action=do_auth&login&password&device_id&device_id2`;
     2. if `js == true`, call get_profile again with `auth_second_step=1`;
     3. otherwise the result is `LoginRejected`.

     With no login saved, the result is `LoginNeeded`.
   - `1` or anything else: `Blocked(redacted msg or block_msg)`. Examples are "device conflict" and "access denied".
4. **Single flight.** The session holds `token` and `gen` (an int, raised on every renewal) under one lock:
   - `call()` records the `gen` it used;
   - on AUTH_EXPIRED it calls `renew(usedGen)`;
   - if `gen != usedGen`, another caller already renewed, so it just retries with the current token (the IPTVnator
     retire rule);
   - otherwise it signs in again with an empty token, then retries the original request **once**.

   This matters because get_profile overwrites the server's token: every sign-in on that MAC rotates it (V). The
   sync worker, the settings thread, the main player and every Multiview picture must therefore share this one
   session. `StalkerPortals` guarantees that.
   - The first sign-in takes the same lock, so two Multiview pictures at a cold start make one handshake.
   - `signIn()` returns at once when the session already holds a token. A sync therefore does not rotate the token
     under a playing channel. A stale token is found by the first AUTH_EXPIRED answer and renewed then.
   - A caller with a deadline waits for the lock with `tryLock(deadline - now)`. When the time runs out, the result is
     the deadline outcome (§5.3). It never waits out another caller's sign-in and then starts its own request late.
5. **Renewal limiter.**
   - At most 3 renewals per 120 s per playlist. Past that, `AuthRejected`: the MAC is probably in use on another
     device, and the two would rotate each other's token forever.
   - Two consecutive AUTH_EXPIRED answers with no success in between also give `AuthRejected`.
6. **Interrupts and deadlines.**
   - `Thread.currentThread().isInterrupted` is checked before each request. When set, throw
     `InterruptedIOException("cancelled")`. Media3's Loader interrupts its thread on cancel. Use `isInterrupted`, not
     `Thread.interrupted()`: that one clears the flag, so a later check (§5.2 step 2.6) would miss the cancel.
   - A request already on the wire is not interrupted: a blocking socket ignores interrupts. It ends within its own
     timeout (at most 5 s in playback), and the check after it stops the stream from opening.
   - Every call takes `deadline: Long` (elapsedRealtime) and sets its timeouts to fit inside it.

### 3.5 Response classification (`StalkerProtocol.classify`, pure)

Strip a UTF-8 BOM and trim. Peek at most 64 bytes for streamed answers.

| Answer | Class |
|---|---|
| body `Authorization failed.` (case-insensitive, at most 64 bytes, HTTP 200) | AUTH_EXPIRED (V, `stb.class.php:118-121`) |
| HTTP 401 or 403 on an API call | AUTH_EXPIRED |
| `Access denied.` | BLOCKED (do not loop) |
| `Unauthorized request.`, `Identification failed` | CONFIG (cookie missing: a bug, or a broken portal) |
| JSON with `js.error` a non-empty string | PORTAL_ERROR(code) |
| JSON with `js === false` | UNSUPPORTED (an empty result) |
| JSON otherwise | OK |
| HTML or other non-JSON | PORTAL_ERROR("not_json"). Never AUTH_EXPIRED, never logged. |

`StalkerProtocol.redact(text)` makes portal text safe for the playlist's status line (the database and the screen,
never logs):
- strip HTML tags and entities;
- replace anything shaped like a MAC, a URL or a host with "…";
- collapse whitespace;
- cap at 160 characters.

### 3.6 Catalogue calls (used by S3)

**Genres.** `type=itv&action=get_genres` returns `js[]` of `{id, title}`.
- Skip the ids `*`, `dvb` and `pvr` (V, `itv.class.php:619-652`).
- Parse with org.json: the answer is small.

**Channels.** `type=itv&action=get_all_channels`, streamed through `JsonIn`.
- Accept `js.data[]` and `js[]`.
- Skip unknown keys with `skipValue()`. `epg` and other nested blobs can be large.
- `get_all_channels` includes censored channels (V, `itv.class.php:568-579`).

**Paging fallback.** When `get_all_channels` is UNSUPPORTED, empty or fails, page
`type=itv&action=get_ordered_list&genre=*&fav=0&sortby=number&p=1..n`.
- Never send `hd`: any truthy value filters to HD channels only (V).
- Stop on any of:
  - an empty page;
  - a page that adds no new id (some panels ignore `p`, R);
  - `total_items` reached;
  - the row cap;
  - 1 000 pages.
- A failed page is retried once.
- `get_ordered_list` leaves out locked channels (V). The fallback is slow at 14 per page; see §10.

**Account.** `type=account_info&action=get_main_info`, best effort.
- Read `end_date` or `expire_billing_date` as `yyyy-MM-dd[ HH:mm:ss]` in the cookie timezone.
- Else read `phone` when it parses as `MMMM d, yyyy, h:mm a` (I, MacReplay).
- Else 0. A failure is never fatal.

**EPG.** `type=itv&action=get_epg_info&period=22`, streamed.
- The answer is `js.data` as a map `{"<ch_id>": [ {start_timestamp, stop_timestamp, name, descr, time, time_to}… ]}`.
- Read `start_timestamp` and `stop_timestamp` as epoch seconds, × 1000.
- When they are missing, fall back to `time`/`time_to` parsed in the cookie timezone.
- `title = name`, `description = descr`, `category = null`.

**Play link.** `type=itv&action=create_link&cmd=<urlencoded cmd>&series=&forced_storage=undefined&disable_ad=0&download=0`.
Parsed by `StalkerProtocol.linkOf` (§5.2).

**Keep-alive.** `type=watchdog&action=get_events&init=<0|1>&cur_play_type=1&event_active_id=0` (§5.5).

### 3.7 `StalkerPortals` (the registry)

- `session(p: Playlist): StalkerSession` and `session(playlistId): StalkerSession?`.
  - The second form reads the playlist and its `StalkerExtra` from LiveDb on the calling (background) thread.
  - It is built lazily, once.
  - It is rebuilt when the config fingerprint changes: url, MAC, password, extra, timezone.
- `forget(playlistId)` drops the session. LiveSettings calls it on any edit to those fields and on delete.
- `init(app: Context)` is lazy and idempotent. It is called from `PortalLinkDataSource.Factory` and from LiveSync. It
  holds the application context only.

---

## 4. Stage S3: sync (channels, groups, account, guide)

**Owned files:**
- `live/LiveSync.kt`: the STALKER branches;
- `live/stalker/StalkerSync.kt` (new): the Stalker-specific read steps, so LiveSync gains about 60 lines;
- `live/stalker/StalkerParser.kt`: parsing.

### 4.1 Channels: `readChannels` gets a STALKER branch (`LiveSync.kt:197-259`, the `when` is exhaustive)

Mirror the XTREAM branch (`:198-240`) step for step:
1. `cleared(p, p.url, "p:"+id)` is unchanged at `:195`. SyncGuard needs no change: the portal requests share the
   playlist's host.
2. `val s = StalkerPortals.session(p)`, then `s.signIn(sync = true, check = guard::check)`. On failure, set a status
   and `return false`:
   - unreachable: `"Couldn't update: ${SyncPlan.describe(t)}"` (`SyncPlan.kt:266-284`);
   - no endpoint: `"Couldn't find a portal at that address"`;
   - `LoginNeeded`: `"This portal asks for a login: add it under Sign-in"`;
   - `LoginRejected`: `"Couldn't sign in: check the login and password"`;
   - `Blocked(msg)`: `"The portal refused this device: $msg"`. When there is no msg: `"The portal refused this
     device: check the MAC address with your provider"`;
   - `AuthRejected`: `"Signed out by the portal: this MAC address may be in use on another device"`.
3. `expiresAt = s.expiry()`, best effort. Then handle `includeLive == false` exactly as `:211-216` does, with
   `maxConnections = null`.
4. Read both lists, or nothing:
   1. genres;
   2. then channels, through `StalkerSync.channels(s, p, guard::check)`. It returns `ParsedPlaylist?`, with null
      meaning a failed or garbled answer, never "no channels".
5. Log `"Playlist ${p.id}: portal lists N KB in N ms, read in N ms"`.
6. Stream format when `p.output == "auto"`:
   - if any channel needs a link (`l=1`) and has no extension hint, mint **one** link (`s.link(cmd)` for the first
     such channel);
   - an `.m3u8` path or `extension=m3u8` gives `m3u8`, anything else `ts`;
   - a failure gives `ts`;
   - write the result into those channels' placeholders.

   Minting opens no stream. `"ts"` and `"m3u8"` force the format.
7. `SyncPlan.mayReplaceChannels` (`SyncPlan.kt:247`), then `guard.check()`, then `db.applySync`, then
   `db.setPlaylistStatus(id, "Updated: N channels", now, expiresAt, maxConnections = null)`.
8. `PutOff` and failure handling are the shared `catch` at `:267-276`. `guard.requestDone()` stays in `finally`.

**PutOff inside the portal calls.**
- `check` runs before each read through `CountingInputStream` (`LiveSync.kt:509`) and before each page.
- A `PutOff` thrown inside JsonReader is re-thrown as `PutOff` when `counted.putOff` is set, as `Http.lines` does
  (`:487-490`).

### 4.2 Guide: the portal EPG through the existing tables

1. **`epgUrl(p)` (`:333-334`).**

   ```kotlin
   db.epgUrlFor(p) ?: when (p.kind) {
       XTREAM -> XtreamApi(p).xmltvUrl()
       STALKER -> StalkerProtocol.epgMarker(p.url)
       M3U -> null
   }
   ```

   - `epgMarker` is `scheme://host[:port]/path` of the portal address, with no userinfo, query or fragment. It is
     stored in `epg_status.url` and never logged.
   - Every existing rule then works unchanged:
     - "has own EPG": `update()` `:82`, `updateDue` `:112, :117`, `syncEpg`'s `withoutEpg` `:287`;
     - `SyncGuard` host matching;
     - `mayReplaceGuide(..., before.url == url)`;
     - the settings "Own EPG status" row.
2. **`syncEpg` (`:282`).** As its first line:
   `if (p.kind == PlaylistKind.STALKER && p.epgUrl.isBlank()) return syncPortalEpg(p, url)`. The XMLTV path below it
   is not touched.
3. **`syncPortalEpg(p, url)`** is a sibling of `syncEpg`, using the same pieces in the same order:
   1. `refs = db.channelEpgRefs(p.id)`. If empty: `setEpgStatus(p.id, url, "No channels with EPG ids", now)`.
   2. `cleared(p, url, "e:"+id)`.
   3. `before`/`accept`, exactly as `:291-293`.
   4. `StalkerSync.epg(s, check)` opens the stream (`Http.open` with portal headers, the Bearer token, and one
      AUTH_EXPIRED renewal), wrapped in `CountingInputStream(guard::check)`.
   5. `db.replaceProgrammes(p.id, url, now - PAST_KEEP_MS, now, accept, guard::goesOn) { put -> StalkerParser.epg(AndroidJsonIn(reader), refs, now - PAST_KEEP_MS, now + FUTURE_KEEP_MS) { ref, prog -> put(ref, prog) } }`.
      - Each `epgRef` is written once: when several `ch_id`s share an `xmltv_id`, the first wins.
      - Primary-key duplicates are absorbed by `INSERT OR REPLACE` (`LiveDb.kt:314`) in any case.
   6. Log `"EPG for playlist ${p.id}: N programmes for N channels from N KB in N ms"`, then `tries.succeeded("e:"+id)`.
   7. `catch`/`finally` exactly as `:318-330`. A `js:false` or empty answer is
      `"The portal has no TV guide: add an XMLTV link under Own EPG"`, and the guide keeps what it had.
4. **Refresh interval (`updateDue`, `:117`).** Replace `epgEvery` with `epgEveryFor(it, epgEvery)`. That is
   `min(epgEvery, 12 h)` for a portal guide (STALKER with blank `epgUrl`), else `epgEvery`. Put it in `SyncPlan` as a
   pure function so it can be tested.
5. **Sweep.** `updateDue` calls `db.sweepStalker()` next to `db.tidyProgrammes` (`:105`).

**Fallback across playlists.** Portal programmes are stored under their `epg_ref`:
- `xmltv_id` refs serve an M3U playlist without its own guide by exact id, as XMLTV does today;
- `sp:` refs never match another playlist (§1.2).

---

## 5. Stage S4: the play-link seam (single view and Multiview)

**Owned files:**
- `playback/PortalLinkDataSource.kt` (new);
- `live/stalker/StalkerProtocol.kt`: `Placeholder`, `linkOf`, `needsLink`, `stripSolution`;
- `live/stalker/StalkerPortals.kt`: `link()`, keep-alive;
- `live/stalker/PortalLinks.kt` (new, pure): the HLS reload table, the open decision and the outcome-to-code
  mapping, tested by T4.

**Edited:** one line in `player/PlayerFactory.kt:314`.

### 5.1 Why the data source, not `liveMediaItem`

`PlayerHost.liveMediaItem` (`PlayerHost.kt:1342-1352`) runs on the main thread, and most reconnects never call it
again. They re-prepare the same MediaItem:
- the retry Runnable, `:840-861`;
- behind-live-window, `:917-928`;
- the hidden-picture return, `:614-624`;
- MultiviewPlayer `:382-398`;
- Media3's own three load retries (`PlayerFactory.kt:340-344`).

Every one of these, and every new open, goes through `DataSource.open()` on Media3's loader thread. So the link is
minted there:
- **Fresh link on every open and reconnect.** This covers channel change, retry, the 150 ms stream-ended reopen, stall,
  slow lane, the picture watch's quick reopen, goLive, buffer change, resume, Multiview pictures, and Media3's
  internal retries.
- **Nothing blocks the main or playback thread.** ThreadBeat watches the playback looper (`PlayerHost.kt:747`).
  LetGo times only `release()` on the main thread (`LetGo.kt:36-54`).
- **PlayerJobs, Retiring, DecoderHealth and LivePictureWatch keep their exact meaning.**
  - Before the first input, the watch only says it is waiting (`LivePictureWatch.kt:17-18`; NO_PICTURE counts from
    the first input seen, RESUME "Accepted timing changes"). So time spent minting never produces a verdict.
  - `onLoadError` still marks the watch as recovering (`PlayerHost.kt:1001-1005, 1131`).
- **BUILD-SPEC §2.1 rule 6's intent holds.** `liveMediaItem` stays the only place a URL becomes a MediaItem, and no
  MediaItem is cached. Every open of the placeholder mints a fresh link. The only link kept is the bounded HLS
  reload table in §5.2, which the live HLS reload needs.

**HLS reloads do not come back to the placeholder** (checked with javap on Media3 1.8.0):
- `ParsingLoadable.load()` parses with `StatsDataSource.getUri()`, the URI the data source says it opened.
- When the first answer is a media playlist, `DefaultHlsPlaylistTracker.onLoadCompleted` builds a single-variant
  playlist from that answer's `baseUri`, and `MediaPlaylistBundle` reloads that URL from then on.
- So `getUri()` must return the resolved link, or relative segment URLs would resolve against `stalker://`. Every
  reload then goes straight to the resolved link as an ordinary http(s) URL.
- When the first answer is a multivariant playlist, its variant URLs are resolved against the link the same way, and
  are reloaded directly too.
- §5.2 therefore recognises the reloads by URL. This replaces the earlier idea of reusing a link when the placeholder
  is reloaded, which never happens.

**The placeholder** (`StalkerProtocol.Placeholder`, pure, round-trip tested):

`stalker://<playlistId>/<urlencoded channelId>.<ts|m3u8>?l=<needsLink 0|1>&c=<urlencoded cmd>`

- It is stable across opens. So `LiveSession.tune`'s AlreadyPlaying check (`LiveSession.kt:45`) and Retiring's
  wanted-check (`PlayerHost.kt:638`) behave as today.
- The extension keeps `liveMediaItem`'s MIME choice (`:1344-1350`) and `LiveTiming.kindOf` (`:679`) working.
- `Source.headers` stays empty. So `PlayerJobs` reuses the player across playlists as today, and `warm()` still
  matches (`PlayerHost.kt:663, 739-743`; `MultiviewPlayer.kt:144-145, 276`).
- `LivePage.kt:1484` and `Multiview.kt:321-322` stay unchanged: they pass `channel.url`.
- `SyncPlan.decide` still sees "own provider while live" through `liveAccount == account`: the placeholder's host
  is the playlist UUID, so `sameHost` is never true. AUTO updates wait, and manual ones let go, as today
  (`SyncPlan.kt:56-64`).

**needsLink (stored as `l`).** A channel needs a link (`l=1`) when any of these holds:
- `use_http_tmp_link == 1`;
- `use_load_balancing == 1`;
- the profile has `force_ch_link_check`. Known only at sign-in, so it is applied at open time: `l=0` channels are
  minted anyway when the session says so;
- the cmd URL's host is exactly `localhost`;
- the path matches `^/ch/\d+`;
- the cmd has no http(s) URL after the solution token;
- neither flag key is present in the row (reseller panels, I).

Otherwise `l=0`: the cmd with its solution token stripped (`ffmpeg `, `ffrt `, `ffrt2..4 `, `auto `, `rtp `; R) is
played directly.

### 5.2 `PortalLinkDataSource` (about 150 lines)

```kotlin
class PortalLinkDataSource private constructor(
    private val plain: DataSource,   // the existing DefaultHttpDataSource (FirePlayer UA): M3U/Xtream go here untouched
    private val magFactory: DataSource.Factory, // DefaultHttpDataSource with the MAG User-Agent, same 10 s timeouts and
                                                // cross-protocol redirects; its DataSource is made on first portal use only
    private val portals: StalkerPortals,
) : DataSource {
    class Factory(context: Context, private val http: DefaultHttpDataSource.Factory) : DataSource.Factory { … }
}
```

`DefaultDataSource` creates its base source for every load, so `mag` is made lazily. An M3U or Xtream load then
costs one extra small object and nothing else. Transfer listeners added before `mag` exists are replayed onto it.

**`PlayerFactory.kt:314`** becomes
`DefaultMediaSourceFactory(DefaultDataSource.Factory(context, PortalLinkDataSource.Factory(context, http)), extractors)`.
`DefaultDataSource` hands every scheme it doesn't serve itself to its base source (checked with javap: it serves
asset/content/rtmp/udp/data/rawresource). So http(s) reaches the wrapper and goes straight to `plain`. This covers
both `PlayerHost.kt:743` and `MultiviewPlayer.kt:279`, because both call `buildLive`.

**`PortalLinks`** is pure, process-wide and held by `StalkerPortals`. It is the HLS reload table:
- `hls`: an access-ordered map of at most 16 entries. An entry is dropped after 30 min unused.
  - Key: the resolved URI string of a placeholder's HLS open, which Media3 reloads from then on (§5.1).
  - Value: `HlsLink(playlistId, cmd, current: String, mintedAt: Long, mintEachTime: Boolean)`.
- `dirs`: the directories of portal HLS links opened recently, with the playlist each plays for (at most 16, each
  dropped after 30 min unused). A directory is `scheme://host:port` (lower case) plus the link's path up to its last
  `/`. Segment and variant requests under one use the MAG UA. Not the whole host: XUI-style panels serve their portal
  and their Xtream line on the same host and port, and the line's requests (another path) must stay on `plain`.

**`open(spec)`:**
1. **Not `stalker`** (http, https and anything else).
   1. **The URI is a key in `PortalLinks.hls`** (a live reload of a portal HLS playlist):
      - `portals.noteOpen(e.playlistId)`;
      - when `e.mintEachTime`, mint first (8 s deadline) and open the new link;
      - otherwise open `e.current` with `mag`;
      - if that open answers 401, 403, 404 or 410, mint **once** and open the new link. The new link's
        post-redirect URI replaces `e.current`, and its host joins `hosts`. When the failed link was less than 30 s old, set `e.mintEachTime`: this portal's keys are
        single-use or short-lived (V, `itv.class.php:326-339`, about 5 s), so later reloads mint up front instead of
        failing first;
      - a failure of a just-minted link propagates (sanitized, §5.3).
   2. **The URI is under a directory in `PortalLinks.dirs`** (segments, variant playlists): open with `mag`,
      sanitized. A playlist (`.m3u8`/`.m3u` path) holds a keep-alive note like a reload; a segment doesn't.
   3. **Otherwise** use `plain`, and return `plain.open(spec)` unchanged. This is every M3U and Xtream request.
      While the table is empty, which is always the case when no portal HLS channel has played in this process,
      steps 1.1 and 1.2 cost one volatile read. A player built with a playlist's own headers (`buildLive` with
      non-empty headers, which no portal Source has) skips them altogether. Otherwise they cost one synchronized map lookup on Media3's loader
      thread. Nothing else changes for M3U and Xtream.
2. **`stalker`.**
   1. Parse the placeholder.
   2. `portals.noteOpen(playlistId)` (keep-alive bookkeeping, §5.5).
   3. `deadline = now + 8 s`.
   4. With `l=0` and no `force_ch_link_check`: `url = stripSolution(cmd)`. Open `mag` with `spec.withUri(url)`.
      - `force_ch_link_check` is known once a profile has been read. When the session hasn't read one in this
        process, the first direct open signs in (by the same deadline); a failed sign-in plays the command directly
        and isn't tried again by a direct open for 60 s.
      - When the direct open answers 401, 403, 404 or 410, mint once and open the new link. When the portal gives
        none, the stream's own refusal stands.
   5. Otherwise mint: `link = portals.link(playlistId, cmd, deadline)`, then open it with `spec.withUri(link)`.
      - Every placeholder open mints. These opens are only starts and reconnects, because Media3 never reloads the
        placeholder (§5.1).
      - A 4xx right after a fresh link is a real refusal and propagates.
   6. `Thread.currentThread().isInterrupted` is checked after minting and before opening the stream. A load
      cancelled meanwhile (zap) never opens a stream on a one-connection account.
   7. After a successful `.m3u8` open of a **minted** link, call
      `PortalLinks.put(mag.uri, HlsLink(playlistId, cmd, current = mag.uri, …))`. `mag.uri` is the post-redirect URI.
      Its directory joins `dirs`. A direct (`l=0`) HLS link never expires, so only its directory joins `dirs`.
3. **`getUri()`** returns the URI the delegate actually opened, after redirects. HLS segment and variant URLs are
   then resolved against the real playlist, including after a reload that minted a new link
   (`ParsingLoadable` uses `StatsDataSource.getUri()`).
4. **`read`, `getResponseHeaders`, `addTransferListener`** delegate. `addTransferListener` goes to `plain` and `mag`
   both.
5. **`close()`** closes the delegate, then calls `portals.noteClose(playlistId)` when this open called `noteOpen`.
   - A `noted` flag pairs them inside the instance, so the two always balance.
   - A failed or cancelled open clears its own note before it throws. It does not rely on Media3 calling `close()`.

**`linkOf(answer, originalCmd, base)`** (pure):
- Read `js.error` first.
- Else take `js.cmd`. When `js` is a bare string, use it (panel quirk, I).
- Strip the solution token.
- An absolute http(s) URL is taken as it is.
- `/path` resolves against `base`.
- `?q` is appended to the original cmd's URL (panel quirk, I).
- An empty result is `nothing_to_play`.

### 5.3 Failures map onto what PlayerHost already reads (no change there)

A portal refusal is a plain `HttpDataSource.InvalidResponseCodeException`. That class is `final` in Media3 1.8.0
(javap), so it cannot be subclassed. It is built by `PortalLinkDataSource.refusal(code)` with:
- `responseMessage = null`;
- `cause = null`;
- empty headers and an empty body;
- a **sanitized DataSpec**: `DataSpec(Uri.parse("stalker://portal"))`, made once.

Its message is then only "Response code: N".

`PlayerFactory.httpCodeOf` (`:347-355`) reads its code, and `LiveErrorPolicy` (`:340-344`) skips Media3's quick
retries for refusals:

| Portal outcome | Thrown | What the viewer sees (existing text and ladder) |
|---|---|---|
| `create_link` error `limit` | refusal(403) | First refusal: a quick try after 1 s (a one-connection portal still closing the last channel). Second: "This channel isn't available right now / The provider answered 403", then 5/15/30 s (`LiveRefusal.kt:61, 79`). |
| `access_denied`, Blocked | refusal(403) | same |
| `nothing_to_play`, `link_fault`, empty link | refusal(404) | same, with 404 |
| AuthRejected (renewal didn't help, or the limiter) | refusal(401) | same, with 401 |
| portal unreachable, timed out, HTML | `HttpDataSourceException(PortalIOException(kind), sanitizedSpec, ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, TYPE_OPEN)` | "Reconnecting…", then "Can't reach the channel's server" on the 1/2/4/8/30 s ladder |
| deadline passed | `ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT`, same shape | same |
| cancelled (interrupt) | `InterruptedIOException` | none: Media3 treats it as a cancellation |

**Media3's own retries come first.** Network-type failures (not refusals) are retried by Media3 three times, after
0, 1 and 2 s (`DefaultLoadErrorHandlingPolicy(3)`, `PlayerFactory.kt:340-344`), and each retry mints again. A
portal that answers after the 8 s deadline therefore reaches PlayerHost's ladder after about 35 s. An unreachable
Xtream server takes about 43 s today (four 10 s connect timeouts). Until then the picture watch only says it is
waiting, because `onLoadError` marks the watch as recovering (`PlayerHost.kt:1002-1005`). `LiveErrorPolicy` is not
changed.

**Exceptions from the stream itself** are replaced on every portal delegate: `mag.open`/`read` on a placeholder
open, an HLS reload (step 1.1) and a segment or variant on a portal host (step 1.2).
- `InvalidResponseCodeException`: replaced by `refusal(code)`. The code is kept; the message, headers (a `Location`
  can hold a key), body and DataSpec are dropped.
- Any other `HttpDataSourceException`: replaced by `HttpDataSourceException(PortalIOException(cause class
  simpleName), sanitizedSpec, reason, type)`. The `reason` (PlaybackException error code) and `type` are kept.
- Any other `IOException`, `JSONException` or `RuntimeException` from our own code: replaced by a
  `HttpDataSourceException(PortalIOException(simpleName), sanitizedSpec, ERROR_CODE_IO_UNSPECIFIED, TYPE_OPEN)`.
  A RuntimeException is never let out: Media3 would wrap it as an `UnexpectedLoaderException` whose message
  quotes the original.
- `InterruptedIOException`: passed through, so a cancel stays a cancel.

`PortalIOException(kind)` carries only that class name, has no cause, and does not fill in a stack trace.

Media3 logs "Playback error" with the whole exception chain at its default level. Without this, the portal host,
the key or the MAC in a link could reach logcat. M3U and Xtream streams (step 1.3) don't go through this wrapping,
so their behaviour, and their existing exposure of hosts in Media3's logs, is unchanged.

**Out of reach of this wrapping:** Media3's HLS playlist parser runs after `open()` returns. On a malformed playlist
its `ParserException` message can quote the offending line, for example an `#EXT-X-KEY` URI. This is the same for
M3U and Xtream today. It is listed in §10.

New log lines (fixed text):
- `"Live: portal link in N ms"`;
- `"Live: portal signed in in N ms"`;
- `"Live: portal sign-in renewed"`;
- `"Live: portal refused a link (N)"`;
- `"Live: portal unreachable (ClassName)"`.

### 5.4 Multiview, connection limits and zapping

- Multiview pictures come from `MultiviewPlayer.open` through the same `buildLive` chain, so they get the same
  behaviour.
- Every picture shares the one `StalkerSession`. No picture signs in on its own: a second sign-in rotates the token
  for all of them (V).
- Allowances follow §1.5. `Multiview.kt:164,312,390,409` and `MultiviewRules.kt:214-222` are unchanged.
- **Zapping on a one-connection portal.**
  - `LiveSession.tune` releases its own lease first (`LiveSession.kt:47`), and the old load is cancelled when the
    MediaItem changes.
  - The new open spends about one round trip minting before it connects, which gives the old connection time to close.
  - If the streamer still refuses, the 1 s first-refusal retry covers it. That is the same rule as for Xtream; no
    queued-connection logic (CORRECTIONS 7, RESUME "Decisions").

### 5.5 Keep-alive (only while a Stalker stream plays)

- One lazily created daemon `ScheduledThreadPoolExecutor(1)` in `StalkerPortals`, with `removeOnCancelPolicy = true`.
- `noteOpen(id)` increments `open[id]`. If no ping is scheduled for that session, it schedules one at
  `watchdog_timeout`.
- `noteClose(id)` decrements it and records `lastClose`.
- What counts as an open: placeholder opens (§5.2 step 2), HLS reloads found in the reload table (step 1.1) and
  playlist opens under a portal stream's directory (step 1.2: the variants of a multivariant link, and a direct HLS
  channel's reloads). Segments do not count.
- When the ping is due:
  - if `open[id] == 0 && now - lastClose > 15 s`, stop without a request;
  - else send `get_events(init = first ? 1 : 0, cur_play_type = 1)`, then reschedule.

  After the first open, an HLS channel is kept alive only by its reloads, which open and close every target duration
  (typically 2-10 s). That is why the stop allows the 15 s grace. A playlist whose target duration is over 15 s can
  miss a ping, which is harmless (§10).
- Failures are ignored and logged by class only. AUTH_EXPIRED marks the session stale, and the next call renews
  lazily. Events (reboot, cut_off, messages) are ignored, as Kodi does.
- Nothing runs while nothing Stalker plays. At most one no-op wake is pending after the last close, which fits
  BUILD-SPEC §2.1 rule 4.
- The keep-alive is not needed for sign-in on genuine Ministra (V, `watchdog.class.php`). Panels may use it for
  presence (I).

---

## 6. Stage S5: settings UI (Add playlist and the playlist window)

**Owned files:** `live/ui/LiveSettings.kt` and `ui/SidePanel.kt` (three map entries, step 7).

1. **Empty state (`LiveSettings.kt:188`).** "Add an Xtream Codes account, an M3U playlist link or a Stalker portal.
   Channels and the TV guide load from it."
2. **Add playlist (`:446-451`).** Add a third option, `"Stalker portal (MAG)" to { addStalker() }`.
3. **`addStalker()`.** Chained prompts, as `addXtream` (`:453-463`):
   1. `edit("Portal address (for example http://example.com/c/)", "", uri = true)`.
   2. `SidePanel.prompt(activity, "MAC address", "", hint = "For example 00:1A:79:12:34:56", unlearned = true)`.
      - `StalkerProtocol.normalizeMac` accepts `:`, `-`, spaces or none, in any case.
      - When the value is invalid, prompt again with the hint "That isn't a MAC address: 12 letters and digits, like
        00:1A:79:12:34:56".
      - A prefix other than `00:1A:79` is allowed, with no warning on the TV (reseller panels accept others).
   3. `create(Playlist(uuid, hostName(url), STALKER, url, mac, "", output = "auto", position = playlists.size))`.
      The existing `create()` (`:473-481`) saves, updates and opens the window. The Status row shows the result.
4. **`renderPlaylist` (`:302`).**
   - `ownName` (`:317`) becomes `when (kind) { XTREAM -> "server's"; STALKER -> "portal's"; M3U -> "playlist's" }`.
   - Turn the `if XTREAM … else` at `:331` into a `when`, so a Stalker playlist never falls into the M3U section.
   - The new STALKER section (headers in the existing style):
     - `header("Stalker portal")`:
       - `row("Portal", hostName(pl.url))`. Its prompt starts empty with the hint "Saved · type a new one to replace
         it", as "Playlist link" does (`:367-376`). A name made from the old host follows the new one.
       - `row("MAC address", StalkerProtocol.maskMac(pl.username))`, for example `00:1A:79:••:••:3F`. Never shown in
         full. The prompt starts empty, is unlearned, and is validated as in step 3.
       - `choice("Stream format", listOf("Automatic", "MPEG-TS (.ts)", "HLS (.m3u8)"), …)`: `output` = auto/ts/m3u8.
       - `row("Include TV channels", …)` and `includeVod(this)`, as the other kinds have.
     - `header("Sign-in")`:
       - `row("Login", extra.login.ifBlank { "Not set" })`;
       - `badgeRow("Password", Set/Not set)`, using the same password prompt as Xtream (`:343-345`);
       - `message("Only if your provider gave you a login for this portal.")`.
     - `header("Device identity")`:
       - `badgeRow`s for "Serial number", "Device ID", "Device ID 2" and "Signature", each Set/Not set, each prompt
         empty and unlearned. A blank entry clears the value, after a "Clear it?" `FireDialog.ask`.
       - `message("Only if your provider asks for them. Leave them empty otherwise.")`.
     - `header("Account")`:
       - "Account expires", as Xtream's (`:354`);
       - `choice("Connection allowance", listOf("1 (usual)", "2", "3", "4"), …)`, which writes through
         `db.setMaxConnections` on `io`;
       - `message("Portals don't say how many channels can play at once. Raise this only if your provider allows more.")`;
       - no "Active connections" row: `askConnections` is Xtream-only (`:284`).
   - `StalkerExtra` is loaded with the playlist's groups in `reloadThen`/`openPlaylist` on `io`, never on the main
     thread.
5. **`save()` (`:430-444`).** Add `StalkerPortals.forget(p.id)` when url, username, password or output changed. The
   existing trigger list already re-syncs for those. Extras save through `saveExtra(pl, e)`: `io { db.saveStalkerExtra }`,
   then `forget`, then `sync.update(id)`.
6. **Delete (`:394-414`).** Add `StalkerPortals.forget(pl.id)` after `db.deletePlaylist`.
7. **`SidePanel.kt:1374-1375`.** Add `"Stalker portal" to R.drawable.ic_head_tv`, `"Sign-in" to R.drawable.ic_key` and
   `"Device identity" to R.drawable.ic_key`.

**Acceptance.** Xtream and M3U windows render exactly as before. Compare screenshots of both on the emulator before
and after.

---

## 7. Stage S6: mock portal, device tests, regression and performance

**Owned files (new, never packaged in the APK):** `tools/stalker-mock/mock_portal.py` (Python 3 standard library
only) and `tools/stalker-mock/README.md`.

### 7.1 The mock portal

**Run it.**
- `python3 -I tools/stalker-mock/mock_portal.py --port 8088 [options]` (python3 is at `/usr/local/bin/python3`).
- It binds `127.0.0.1` only.
- Reach it from the Fire TV with `adb reverse tcp:8088 tcp:8088`. The portal address on the TV is then
  `http://127.0.0.1:8088/c/`.
- On the emulator, `http://10.0.2.2:8088/c/` also works.

**Serves:**
- `/c/`: a tiny HTML page.
- `/server/load.php` and `/stalker_portal/server/load.php`. `/portal.php` only with `--path portal.php`. The variant
  chosen by `--path` decides which ones answer, to test discovery.
- **`stb.handshake`.** Returns a new uppercase md5 token. With the presented token when it is current, returns the
  same token.
- **`stb.get_profile`.** Stores the Bearer token as current, like Ministra's token rotation. Status:
  - 0 normally;
  - 1 with `--block` or a device-id mismatch (`--require-device-ids A,B`);
  - 2 with `--login u:p` until `do_auth` succeeds.
- **`stb.do_auth`, `account_info.get_main_info`** (`end_date`).
- **`itv.get_genres`**, with `*` first.
- **`itv.get_all_channels`**: `js.data[]`, with `--channels N` (default 60, 5000 for performance). The mix covers:
  - `use_http_tmp_link=1` channels with `cmd "ffmpeg http://localhost/ch/<n>_"`;
  - direct channels `ffmpeg http://127.0.0.1:8088/direct/<n>.ts` with both flags 0;
  - HLS channels;
  - one `udp://wtf?` channel (not subscribed);
  - one censored channel;
  - `xmltv_id` on about half;
  - a `cmds` array with two priorities;
  - numbers as strings.

  `--empty-all` returns `[]`, to force paging.
- **`itv.get_ordered_list`**: 14 per page with `total_items`. `--repeat-pages` ignores `p`.
- **`itv.create_link`.** Mints a key valid for 5 s and returns `"ffmpeg http://127.0.0.1:8088/live/<key>/<n>.ts"` or
  `…/hls/<key>/<n>/index.m3u8`.
  - With `--links public`, HLS channels get public test streams: Apple bipbop
    `https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8` and Mux
    `https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8`.
  - Error `limit` when one-connection mode is on and a stream is open.
- **`itv.get_short_epg`, `itv.get_epg_info`** (`period`, `js.data{ch_id:[…]}`), **`epg.get_simple_data_table`.**
  Synthetic 30-min programmes with `start_timestamp`/`stop_timestamp`, on the channels that have programmes.
- **`watchdog.get_events`.** Counts pings.
- **`/live/<key>/<n>.ts`.** 403 when the key is unknown or past its TTL at first request. Otherwise streams a looped TS
  file at its bitrate.
  - The file comes from `--ts-file`, or `--fetch-ts` downloads a few segments of a public HLS test stream into
    `tools/stalker-mock/.cache/` (gitignored).
  - `--cut-after S` ends each stream after S seconds, to test the 150 ms reopen with a fresh link.
- **`/hls/<key>/<n>/index.m3u8`.** A sliding-window live playlist over the cached segments, with relative segment
  URLs `seg-<i>.ts`.
  - By default the key is checked at the first request only. Later reloads with the same key are served, like a
    session-token streamer.
  - With `--hls-key-every-request`, every playlist request checks the 5 s TTL. Reloads after that answer 403, which
    exercises the reload re-mint and `mintEachTime` (§5.2 step 1.1).
  - Segments accept any key issued in the last 60 s.
  - `--hls-redirect` answers the first request with a 302 to `/hls-real/<key>/<n>/index.m3u8`, to check that
    reloads and segments follow the post-redirect URI.
  - `--hls-master` serves a two-variant multivariant playlist first, for the variant path (§10).
  - The state counts playlist requests per key, reloads that were refused, and segment requests.
- **`/playlist.m3u`.** The same streams as plain M3U, to compare zap times.

**Answers to non-load.php requests:**
- a missing cookie gives `Unauthorized request.`;
- a wrong Bearer token gives `Authorization failed.` with HTTP 200;
- an unknown action gives `{"js":false}`;
- `--gzip` compresses answers.

**Runtime switches.** `GET /_ctl?…`, accepted from 127.0.0.1 only, returns the state as JSON:
- `expire_tokens=1`;
- `one_connection=0|1`;
- `slow_ms=N`, applied to API answers only;
- `html_errors=1`: every API answer becomes a 502 HTML page;
- `block=1`;
- `epg_empty=1`;
- `reset=1`.

The state shows counters per action, open streams, and minted and used keys.

**Logs.** The mock prints action names and counts only. It writes the tokens, keys and MAC it issued to
`.cache/secrets.txt`, so the privacy check can grep for them. That file is never printed.

### 7.2 Device test steps (debug build `app.fireplayer.next`, `app/build.gradle.kts:54`; the user's release app untouched)

**A. Add and sync.**
1. Add `http://127.0.0.1:8088/c/` with MAC `00:1A:79:00:00:01`.
2. Check:
   - the Status row shows "N channels";
   - the groups are listed;
   - the unsubscribed channel is absent;
   - logos show;
   - "Own EPG status" shows programmes;
   - the guide shows now/next on mapped channels.

**B. Play.**
- Zap TS, direct and HLS channels. Check that the mock counts one `create_link` per TS open and none for direct
  channels.
- Hold the HLS channel 3 min with the default mock. Check that `create_link` is called once, that the reloads reach
  the resolved `/hls/<key>/…` URL directly (the mock's per-key playlist count grows), and that the mock counts
  `watchdog.get_events` pings meanwhile.
- The same with `--hls-key-every-request`: playback runs on with no "Reconnecting…". After the first refused reload,
  the mock counts one `create_link` per reload and no further refused reloads (`mintEachTime`).
- `--hls-redirect`: plays; segment requests go to `/hls-real/…`.
- `--hls-master` (key at first request only): plays for 3 min with one `create_link`.
- `--hls-master` with `--hls-key-every-request`: a variant reload is refused, Media3 gives up, and the player's 1 s
  quick retry mints a fresh link and plays on. No "isn't available" message, because playing clears the streak
  (`LiveRefusal.kt:31-36`). This repeats at every key expiry. It is the accepted variant-path limitation (§10), and
  this step records how often it happens.
- Check that full screen and the mini picture work.

**C. Reconnects.**
- `--cut-after 20`: each end reopens within about 150 ms with a new key. Mock counter: one key per reopen.
- `expire_tokens=1` mid-play: the stream continues. The next zap logs "portal sign-in renewed" once and plays.
- Kill and restart the mock: "Can't reach the channel's server", then recovery at the next ladder step.
- `slow_ms=3000`: the first picture arrives about 3 s later, with no watchdog verdict.
- `slow_ms=12000`: each open gives up at its 8 s deadline, Media3 retries three times (§5.3), and the reconnect
  ladder starts after about 35 s. Meanwhile the picture watch only says it is waiting. No ANR; ThreadBeat stays quiet.
- Zap three times quickly across `l=1` channels with `slow_ms=3000`. The mock shows the cancelled loads' links
  minted but **never opened**, and only the last channel's stream open.
- `html_errors=1` during an Update: the status shows the failure, and channels and guide are kept.
- `block=1`: "The portal refused this device …".

**D. Limits and Multiview.**
- Allowance 1: a second picture from the portal shows "This playlist plays one channel at a time …".
- Allowance 2 plus `one_connection=1`: the second picture shows 403 after two refusals, and the first keeps playing.
- Allowance 2 with the mock allowing 2: both pictures play. Swap and close work. The mock shows exactly 2 open streams.
- A Multiview with an M3U picture next to a Stalker picture works.

**E. Profiles.**
- Watch 3 Stalker channels in profile A and 2 in profile B. Each profile's Channel History lists only its own.
- Favourites and the zap group survive an Update.

**F. Older version (no crash, no leak).**
1. Build the release 1.0.389 code (`git worktree add ../fp-389 a15d67f`) as a debug build with a **higher**
   `BUILD_NUMBER` than the new test build.
2. Install it over the new build that holds the Stalker playlist. That is an "upgrade" to old code, so no `-d` flag is
   needed.
3. Check:
   - the app starts;
   - Live TV lists the playlist under M3U, host only;
   - channels and guide rows show;
   - tuning shows "Reconnecting…" with **no request reaching the mock**;
   - Update fails with a status. The mock sees only a GET of `/c/` with no `mac` cookie and no `load.php` request;
   - no `FATAL` in logcat.
4. Rename the playlist and move it in the playlist order in the old version, then reinstall the new build (higher
   number). Check:
   - it is Stalker again;
   - channels, favourites and recents are intact;
   - sync works.

**G. Log privacy.**
- Run `adb logcat -d --pid=$(adb shell pidof app.fireplayer.next)`.
- Grep it for every value in `.cache/secrets.txt`, the MAC in every spelling, `127.0.0.1:8088`, `load.php`,
  `portal.php`, `/ch/`, `/live/`, `/hls/`, `/hls-real/`, `stalker://` and `Bearer`.
- Expect zero hits, including Media3's "Playback error" lines produced by the refused HLS reloads in step B and by
  step C.
- Device check of the §5.3 mapping: the log shows `"Live: portal refused a link (403)"`, and PlayerHost's
  `"… ERROR_CODE_IO_BAD_HTTP_STATUS 403"` reconnect line, for the `one_connection=1` refusal in step D.

### 7.3 Regression (existing playlists must not change)

**Unit suite.** `./gradlew --no-daemon testDebugUnitTest` (CI, `.github/workflows/build.yml:27`) must be fully green.
These must pass untouched:
- LiveParsersTest, SyncPlanTest, ScopeListsTest;
- LiveSessionTest, LiveRefusalTest, LivePictureWatchTest;
- MultiviewOwnershipTest, MultiviewLeasesTest;
- RetiringTest, PlayerJobsTest, DecoderHealthTest;
- LiveReconnectTest.

**Build.** `assembleRelease` must build.

**On the Max, with the user's real Xtream and M3U playlists:**
- Update each one. The channel counts match before and after, and so do the `Playlist <id>: … stored in` timings,
  within noise.
- Guide opening time (the existing opening log) is unchanged.
- Zap key-to-picture, 6×: within the RESUME baseline (median 3.50 s, 2.43-4.74).
- 2-picture Multiview opens and closes; on close, every player is released and nothing stays open.
- Hidden-picture return still works.
- logcat shows no new log lines for these playlists. `grep "portal"` finds nothing while only Xtream and M3U play.

### 7.4 Performance (mock with `--channels 5000 --gzip`, EPG 24 h for 5000 channels: about 240 k programmes)

| Measure | How | Target |
|---|---|---|
| Channel sync | "Playlist <id>: portal lists … read … stored" log | ≤ 15 s end to end on the Max over local Wi-Fi |
| Memory during channel sync | `dumpsys meminfo app.fireplayer.next` every 1 s | Java heap peak ≤ +40 MB over idle, back to idle ±5 MB after GC |
| EPG sync | "EPG for playlist … from N KB in N ms" | ≤ 60 s; heap ≤ +30 MB (streamed); UI stays responsive (no frames > 700 ms in `gfxinfo` while scrolling the guide meanwhile) |
| Guide open and scroll | existing opening log and `gfxinfo` | no worse than an Xtream playlist of the same size |
| Zap time | key to picture, 6× on the same mock stream, Stalker `l=1` vs `/playlist.m3u` | Stalker overhead ≤ 300 ms median (warm session); first tune after app start ≤ 600 ms extra (cold sign-in) |
| Multiview open, 2 pictures, Stalker | existing Multiview log | within 0.5 s of an M3U pair on the same mock |
| Idle | Home idle, 10 min after a Stalker channel stopped | 0 % CPU, no keep-alive requests counted by the mock |

Mark anything not measured as **UNVERIFIED** in RESUME.md, as the Live TV work did.

---

## 8. Stage order, ownership and hand-offs

| Stage | Depends on | Files (owner) |
|---|---|---|
| S1 model and storage | none | LiveModels.kt, LiveDb.kt |
| S2 protocol client | S1 | live/stalker/{StalkerProtocol, JsonIn, StalkerParser, StalkerSession, StalkerPortals}.kt; the `Http` object in LiveSync.kt |
| S3 sync | S2 | LiveSync.kt (STALKER branches, epgUrl, updateDue), live/stalker/StalkerSync.kt, SyncPlan.kt (`epgEveryFor`) |
| S4 play-link seam | S2 (runs in parallel with S3) | playback/PortalLinkDataSource.kt, live/stalker/PortalLinks.kt, PlayerFactory.kt:314, StalkerPortals keep-alive |
| S5 UI | S1, S2 (`forget`, mask, normalize) | LiveSettings.kt, SidePanel.kt |
| S6 mock and tests | S3-S5 | tools/stalker-mock/*, the test files in §9 |
| S7 review and docs | all | a review pass (correctness, privacy grep, compat), then RESUME.md for this update and a "Stalker" section in docs/stalker |

**Commits.** One per stage, each building with tests green. Commit messages end with the session's attribution lines.

---

## 9. Unit tests (JVM, JUnit 4, real org.json; no Robolectric)

Fixtures go in `app/src/test/resources/stalker/`, next to the existing `mkv/` and `vod/`:
- `handshake.json`, `profile_ok.json`, `profile_blocked.json`, `profile_login.json`;
- `genres.json`;
- `all_channels.json` (js.data form) and `all_channels_bare.json` (js[] form);
- `ordered_p1.json`, `ordered_p2.json`, `ordered_repeat.json`;
- `create_link_ok.json`, `create_link_limit.json`, `create_link_string.json`, `create_link_relative.json`;
- `epg_info.json`, `main_info.json`;
- `auth_failed.txt`, `html_502.html`.

Every fixture uses made-up hosts (`portal.test`), MACs and tokens.

**Test helpers:**
- `TreeJsonIn`: an implementation of `JsonIn` over an org.json tree (about 60 lines). It drives the streaming parsers
  in tests, because `android.util.JsonReader` is a stub on the JVM (`isReturnDefaultValues`).
- `FakePortalHttp`:
  - scripted answers per `action`, each a code, body, delay or exception;
  - it records the URL, headers and timeouts of every request.

**Test files (T1-T8):**
1. **`StalkerProtocolTest` (T1).**
   - **MAC:** `normalizeMac` (valid and invalid forms) and `maskMac`.
   - **Discovery:** `endpointCandidates` for `/c/`, `/stalker_portal/c/`, bare host, `…/portal.php` and a trailing
     `index.html`.
   - **Requests:**
     - query building, including the encoding of a cmd with spaces, `&` and `?`;
     - headers: no Bearer on the handshake, Bearer on get_profile, the Cookie format, and an SN header only when a
       serial is set.
   - **Classification and redaction:**
     - `classify` for every row of §3.5, including a BOM;
     - `redact`: HTML, a MAC, a URL, length.
   - **cmd and links:**
     - `stripSolution` for `ffmpeg `, `ffrt2 `, `auto ` and none;
     - `needsLink` for each rule;
     - the extension guess (`.m3u8`, `extension=` query, `/ch/N`);
     - `Placeholder` round trip with odd channel ids and cmds;
     - `linkOf` for object, string, relative, `?q` and each error.
   - **Other:** `epgMarker` has no userinfo or query; `PlaylistKind.read` (S1).
2. **`StalkerParserTest` (T2).**
   - **Genres:** skip `*`, `dvb`, `pvr`.
   - **Channels:**
     - both array shapes;
     - a number given as a string;
     - relative and absolute logos;
     - `xmltv_id` against the `sp:` ref, which differs for two playlist ids;
     - `udp://wtf` skipped;
     - duplicate ids skipped;
     - an unknown genre gives a null group;
     - the deterministic `cmds` pick;
     - the row cap.
   - **Paging:** stops on an empty page, on a repeated page, and at `total_items`.
   - **EPG:**
     - timestamps;
     - the fallback from time strings in a given time zone;
     - the window filter;
     - a shared `xmltv_id` written once;
     - unknown `ch_id` ignored.
   - **Expiry:** expiry formats.
3. **`StalkerSessionTest` (T3)**, using `FakePortalHttp` and a fake clock and sleeper.
   - **Discovery:** the probe order; it stops on `UnknownHostException`.
   - **Sign-in:**
     - the handshake, then get_profile with Bearer;
     - status 1 gives `Blocked` with a redacted message;
     - status 2 with a login gives `do_auth`, then get_profile with `auth_second_step=1`;
     - status 2 without one gives `LoginNeeded`.
   - **Renewal:**
     - `Authorization failed.` gives one renewal and a retry that succeeds;
     - a second consecutive failure gives `AuthRejected`;
     - **single flight:** 4 threads hit an expired token through a latch, and there is exactly one handshake;
     - **cold start:** 2 threads call `link()` on a new session at once, and there is exactly one handshake;
     - `signIn()` on a signed-in session makes no request;
     - a caller whose deadline ends while another signs in gives the deadline outcome without a request of its own;
     - a stale-gen failure after another renewal retries without signing in again;
     - the limiter: a 4th renewal within 120 s gives `AuthRejected`.
   - **Retries and deadlines:**
     - sync mode retries reset, 5xx and empty answers twice with 600/1200 ms;
     - playback mode never retries;
     - the deadline shrinks the timeouts;
     - an interrupt gives `InterruptedIOException`, and the thread's interrupt flag is still set afterwards.
       This is the `isInterrupted` rule in §3.4 step 6;
     - an interrupt raised during a scripted slow `create_link` stops before the stream open.
   - **Never:** `action=logout` is never requested in any test.
   - **Privacy:** no exception our code creates has a message or `toString()` that contains the MAC, token, host, cmd
     or link. Scan every thrown exception. Scripted JDK exceptions (for example `UnknownHostException("portal.test")`)
     pass through the sync API unchanged, by design (§0 rule 4). The playback mapping in T4 replaces them.
4. **`PortalLinksTest` (T4).** The pure policy behind the data source.
   - **Set-up:** URIs are plain strings, and an `Opener` interface fakes the stream open (it returns the URI opened
     after redirects, or throws a scripted HTTP code or `IOException`). No Media3 or `android.net.Uri` object is
     built. With `isReturnDefaultValues`, `Uri.parse` returns null on the JVM, and `DataSpec` rejects a null URI
     (javap: `checkNotNull` in its constructor). So building a Media3 exception in a JVM test would throw.
   - **Opens:** TS mints a link on every placeholder open; direct (`l=0`) never mints; `force_ch_link_check` mints even
     for `l=0`; an HLS placeholder open always mints.
   - **HLS reload table:**
     - an HLS placeholder open records the post-redirect URI as the key;
     - a reload of that key opens `current` without a mint;
     - a reload answered 403 mints once, opens the new link and replaces `current`. The next reload opens the new
       link, and the opener reports it as the URI opened;
     - a refused reload of a link under 30 s old sets `mintEachTime`, and later reloads mint up front with no failed
       request;
     - a just-minted link that fails propagates, with no second mint;
     - an unknown URI on a known host is a host match (MAG UA, no mint); an unknown host is `plain`;
     - at most 16 entries and 16 hosts; an entry or host unused for 30 min is gone;
     - a direct (`l=0`) HLS open adds its host but no entry.
   - **Error mapping (§5.3), pure:** `PortalLinks.outcomeOf(…)` gives each portal outcome its code (`limit`, blocked:
     403; no link: 404; AuthRejected: 401) or its network kind (unreachable, timeout), and
     `LiveRefusal.refuses(code)` holds for 403, 404 and 401. Turning that into `InvalidResponseCodeException` and
     `HttpDataSourceException`, and `PlayerFactory.httpCodeOf` reading it, is checked on the device (§7.2 C, G).
   - **Keep-alive bookkeeping:**
     - it schedules on the first open;
     - it pings while open;
     - it stops 15 s after the last close with no request;
     - reloads opening and closing every 6 s keep it alive;
     - a failed open balances its own note (open count back to 0).
5. **`HttpHeadersTest` (T5).** Uses the JDK's `com.sun.net.httpserver.HttpServer` on a loopback port.
   - **M3U/Xtream regression guard:** with defaults, `Http.open(url)` sets exactly `User-Agent: FirePlayer/2.0
     (Linux; Android)` and `Accept-Encoding: gzip`, as today. It sends no `Cookie`, `Authorization`, `Referer`,
     `X-User-Agent` or `SN`. The JDK's own headers (Host, Accept, Connection) are not part of the check.
     Its timeouts are still 10 s / 30 s.
   - Loopback requests bypass the session proxy (`http.nonProxyHosts` covers 127.*).
   - **Headers and redirects:**
     - extra headers are sent;
     - a cross-host redirect drops `Cookie` and `Authorization`, and a same-host one keeps them;
     - an http→https redirect is still followed (when the test server supports it; else same-scheme only).
   - **Gzip:** answers decode both with the header and when only the magic bytes mark them.
6. **`SyncPlanTest` additions (T6).** `epgEveryFor`: portal-guide clamp to 12 h; XMLTV unchanged.
7. **`StalkerLogPrivacyTest` (T7).** A source scan.
   - Read every `.kt` under `live/stalker/` and `playback/PortalLinkDataSource.kt`.
   - Every `Log.` call's argument must be literals plus identifiers from an allow-list: counts, ms, code, the
     playlist id, the class's `simpleName`.
   - Fail on identifiers such as `url`, `uri`, `spec`, `mac`, `token`, `cmd`, `link`, `endpoint`, `login`, `password`,
     `serial`, `device`, `body`, `message`, `e`/`t` (a whole exception) or `source.url`.
   - Fail on any `Log.*(…, throwable)` overload in these files.
   - Fail on any `Exception("…$…")` or `IOException("…$…")` template there, except `PortalIOException(simpleName)`.
8. **Existing suites unchanged and green (T8).**

---

## 10. Limitations (report these with the release)

**Scope.**
- Live TV only. No VOD, no series, no catch-up or archive. `archive_days` is display-only, as for Xtream.
- Radio and `dvb`/`pvr` genres are skipped.

**Portal variants.**
- Built for Stalker/Ministra `server/load.php` (4.9.x verified; 5.x from its client and third-party clients, because
  5.x's server core is encoded).
- Reseller `portal.php` panels are handled best effort: panel quirks are inferred (I).
- **Not supported:**
  - portals that bind sign-in to real MAG hardware (Ministra 5.x `hw_version_2`/prehash, `device_id2`/`signature`
    computed from the box with the token). They answer "device conflict" unless the viewer types values issued by
    the provider. Identity values are never generated (§1.1).
  - Ministra external `auth_url` sign-in, beyond `do_auth`.
  - `get_short_epg` and `get_simple_data_table`. Portals that turn off `get_epg_info` have no guide unless the viewer
    adds an XMLTV link.
  - Panels whose bulk EPG leaves out the current programme (I): the Now cell can be empty there.

**Sessions.**
- One sign-in per MAC. A real MAG box on the same MAC at the same time knocks the app's session out, and the app
  knocks the box's out (V).
- After 3 renewals in 2 min the app stops renewing. Tunes then show "This channel isn't available right now / The
  provider answered 401", and updates show "Signed out by the portal …", until the 2-minute window has passed. The
  slow retries (5/15/30 s) then sign in again by themselves.
- The keep-alive runs only while a Stalker channel plays. Portals that need presence pings while idle may drop the
  session; it is renewed on the next call.

**Streams.**
- **Connection allowance.** Portals don't report one. It defaults to 1 per playlist and is set by the viewer. Other
  devices on the same MAC are invisible, as for Xtream.
- **Stream format.** "Automatic" guesses TS or HLS once per sync from one minted link (up to 3 channels are asked
  when the portal gives no link for the first). When none comes, each channel keeps the format it was stored with
  (new channels take the most common one; TS only on a first sync). A wrong guess shows "This channel isn't sending
  a video stream right now". The viewer can set the format.
- **Link cost.** Every TS open and reconnect costs one extra portal round trip, because keys live about 5 s (V).
  Media3's internal retries can mint up to 4 links per failure.
- **HLS reloads.** Media3 reloads the resolved link, not the placeholder (§5.1).
  - A media-playlist link whose key stops working costs one refused reload and then a fresh link, with no visible
    break.
  - Portals whose keys die within 30 s then cost one `create_link` per reload (`mintEachTime`), every 2-10 s while
    the channel plays.
  - When the portal's link is a **multivariant** playlist, the variant URLs are reloaded directly and cannot be
    re-minted in place. A variant key that expires ends in the player's 1 s quick retry with a fresh link: a short
    break in the picture each time. Session-token streamers (Flussonic, most panels) don't expire per reload, so
    this needs a portal whose HLS keys are both per-request and behind a multivariant playlist.
  - The reload table holds 16 links. More than 16 portal HLS pictures at once isn't possible (Multiview shows 4).
- **HLS directories.** Requests under a portal HLS stream's directory (host, port and path) carry the MAG
  User-Agent for 30 min after their last use. Segments or variants a portal playlist lists by absolute address in
  another directory go with FirePlayer's agent. An M3U or Xtream stream is affected only if it sits in that very
  directory on the same port, which an Xtream line's own paths don't; a player built with an M3U's own headers is
  never affected.
- **Error text.** Refusals show the existing generic text with a stand-in HTTP code (403 for `limit` or blocked, 404
  for no link, 401 for a rejected sign-in), not the portal's wording.
- **Paging.** Portals without `get_all_channels` are paged 14 channels at a time, so the first sync of a large portal
  can take minutes. Locked or adult channels are then left out (V).

**Storage, privacy and older versions.**
- The MAC, password and identity values are stored in the private `live.db`, unencrypted, like the Xtream
  credentials. The manifest keeps `allowBackup="true"` (`AndroidManifest.xml:26`). Changing that would affect every
  playlist and is out of scope.
- Media3 can still log stream hosts for M3U and Xtream failures, as today. Stalker failures are sanitized (§5.3),
  except a malformed HLS playlist: Media3's parser error can quote the offending line, as it does for M3U and Xtream.
- An HLS playlist whose target duration is over 15 s can let the keep-alive lapse between reloads. It starts again at
  the next reload; nothing depends on it on genuine Ministra (§5.5).
- **Older FirePlayer versions** (§1.4) show a Stalker playlist as M3U, can't play it, and fail its update with a
  status. An edit there flips the kind, which the new version heals. Turning "Include TV channels" off there empties
  its channels until the next update in the new version.
- The heal rule relies on M3U playlists never having a username. That is true of every version to date. A future
  M3U feature that stores a username must add an explicit marker first.
