# Mock Stalker portal

A small Stalker (MAG / Ministra) portal for testing FirePlayer's portal playlists, on a device or from the JVM
tests. Python 3 standard library only; it binds `127.0.0.1` only and is never packaged in the APK.
The behaviour it imitates is described in `docs/stalker/BUILD-SPEC.md` §7.1.

## Run it

```sh
python3 -I tools/stalker-mock/mock_portal.py --port 8088 --fetch-ts      # first run: caches a few test segments
python3 -I tools/stalker-mock/mock_portal.py --port 8088                 # later runs reuse .cache/
```

- **Fire TV:** `adb reverse tcp:8088 tcp:8088`, then add the portal `http://127.0.0.1:8088/c/` with MAC
  `00:1A:79:00:00:01` (any MAC works).
- **Emulator:** `http://10.0.2.2:8088/c/` also works (links are built from the request's `Host`).
- Without `--fetch-ts` or `--ts-file` the streams are empty TS packets: the opens, links and counters all work, but
  there is no picture.

## What it serves

| Address | What |
|---|---|
| `/c/`, `/stalker_portal/c/` | A tiny HTML page. |
| `/server/load.php`, `/stalker_portal/server/load.php` | The API (`--path` chooses which answer; `--path portal.php` for a reseller panel). |
| `/live/<key>/<n>.ts` | A minted TS link: 403 when the key is unknown or older than 5 s at its first use. |
| `/hls/<key>/<n>/index.m3u8`, `seg-<i>.ts` | A minted HLS link: a live sliding window over the cached segments. |
| `/hls-real/…` | Where `--hls-redirect` sends HLS playlists. |
| `/direct/<n>.ts` | A direct channel (no link needed). |
| `/playlist.m3u` | The same streams as a plain M3U playlist, to compare zap times. |
| `/misc/logos/320/<n>.png` | Logos. |
| `/_ctl?…` | Runtime switches; answers the state as JSON (127.0.0.1 only). |

API actions: `stb.handshake`, `stb.get_profile`, `stb.do_auth`, `account_info.get_main_info`, `itv.get_genres`,
`itv.get_all_channels`, `itv.get_ordered_list` (14 a page), `itv.create_link`, `itv.get_epg_info`,
`itv.get_short_epg`, `epg.get_simple_data_table`, `watchdog.get_events`. Anything else answers `{"js":false}`.
A request without the `mac` cookie answers `Unauthorized request.`; a token that isn't the account's current one
answers `Authorization failed.` (HTTP 200). Each `get_profile` makes its token the account's current one, so a
second device with the same MAC signs the first out, as on Ministra.

The channel mix (`--channels N`, default 60) has link channels (`ffmpeg http://localhost/ch/<n>_`), HLS link channels
(`?extension=m3u8`), direct channels, a `cmds` array with two priorities, one unsubscribed `udp://wtf?` channel (7),
one censored channel (9, left out of pages), a genre that isn't listed (11), numbers as strings on odd channels,
relative, absolute and missing logos, and `xmltv_id` on even channels. The guide has 30-minute programmes on every
channel but each 20th, from the current one to 24 h ahead.

## Options

| Option | Effect |
|---|---|
| `--port N` | Port (default 8088). |
| `--path P` | `load.php` (default: both load.php addresses), `server/load.php`, `stalker_portal/server/load.php`, `portal.php` or `any`. |
| `--channels N` | Channel count (5000 for the performance run). |
| `--empty-all` | `get_all_channels` lists nothing, forcing paging. |
| `--repeat-pages` | `get_ordered_list` ignores `p`. |
| `--gzip` | API answers are gzip-compressed. |
| `--block` | `get_profile` answers status 1. |
| `--login u:p` | `get_profile` answers status 2 until `do_auth` succeeds with these. |
| `--require-device-ids A,B` | Other device ids are refused (status 1). |
| `--force-link-check` | The profile asks for a link for every channel, direct ones too. |
| `--watchdog S` | The profile's keep-alive interval (default 120 s). |
| `--one-connection` | `create_link` answers `limit` while a stream is open. |
| `--max-streams N` | `create_link` answers `limit` at N open streams. |
| `--slow-ms N` | Delays every API answer (not streams). |
| `--links public` | HLS channels get Apple's bipbop and Mux's public test streams. |
| `--key-ttl S` | How long a minted key is good for at its first use (default 5 s). |
| `--hls-key-every-request` | Every HLS playlist request checks the key's 5 s life: reloads after that answer 403. |
| `--hls-redirect` | HLS playlist requests answer 302 to `/hls-real/…`. |
| `--hls-master` | HLS links serve a two-variant playlist first. |
| `--cut-after S` | Each TS stream ends after S seconds. |
| `--ts-file F` | A TS file to loop. |
| `--fetch-ts [N]` | Downloads N (default 6) segments of a public HLS test stream into `.cache/` first. |
| `--bitrate-kbps N` | Stream rate when it can't be measured (default 3000). |

## Runtime switches

`curl 'http://127.0.0.1:8088/_ctl?one_connection=1&slow_ms=3000'` (several at once are fine; no query just reads
the state):

- `expire_tokens=1`: every signed-in device is signed out (its next call renews).
- `one_connection=0|1`, `max_streams=N`
- `slow_ms=N`: API answers only.
- `html_errors=0|1`: every API answer becomes a 502 HTML page.
- `block=0|1`: `get_profile` answers status 1 (with `expire_tokens=1`, signed-in devices find out at their next call).
- `epg_empty=0|1`
- `reset=1`: counters, tokens, keys and switches back to the start-up options.
- Also: `empty_all`, `repeat_pages`, `gzip`, `channels=N`, `hls_key_every_request`, `hls_redirect`, `hls_master`,
  `public_links`, `cut_after=S`.

The state shows the switches, a count per action, keep-alive pings, open streams (an HLS link counts as open for
12 s after its last playlist request), keys minted, used and never opened, and per HLS link (by mint number, never
the key) its playlist requests, refused reloads, segment requests and redirects.

## Privacy check

The mock prints action names and counts only. It appends every token, key, MAC and login it issued or saw to
`.cache/secrets.txt` (gitignored, never printed), so a log check can grep for them:

```sh
adb logcat -d --pid=$(adb shell pidof app.fireplayer.next) > /tmp/fp.log
grep -cFf tools/stalker-mock/.cache/secrets.txt /tmp/fp.log      # expect 0
grep -cE '127\.0\.0\.1:8088|load\.php|portal\.php|/ch/|/live/|/hls/|/hls-real/|stalker://|Bearer|00:1A:79' /tmp/fp.log
```

## From the JVM tests

`app/src/test/java/app/fireplayer/live/stalker/StalkerMockEndToEndTest.kt` drives the real client code (sign-in,
catalogue, paging, guide, links, HLS reloads, renewal, limits, failure switches, 5000 channels) against a running
mock. It is skipped unless `STALKER_MOCK` is set:

```sh
python3 -I tools/stalker-mock/mock_portal.py --port 8088 &
python3 -I tools/stalker-mock/mock_portal.py --port 8089 --path portal.php --login user1:pass1 \
    --require-device-ids DEV1,DEV2 &
STALKER_MOCK=http://127.0.0.1:8088 STALKER_MOCK_LOGIN=http://127.0.0.1:8089 \
    ./gradlew --no-daemon :app:testDebugUnitTest --tests '*StalkerMockEndToEnd*'
```

## Limits of the mock

- A looped TS restarts its timestamps at each loop, and the HLS window marks the loop with a discontinuity. Long
  holds on a TS channel may show a hiccup at the loop point; that is the mock, not the app.
- Programme times follow the `timezone` cookie when Python has the zone's data, else UTC.
- It is a test tool: one process, no persistence, no TLS.
