# Stalker portal playlists: status (2026-12-02)

**State:** built, reviewed and tested on the Max. Pushed to `claude/blissful-mayer-2nf8z9` (S1-S6 and the review fixes,
then 7989c31 with the two fixes from the Max tests). Not released.
**Tests:** 2488 unit tests pass. Of the 15 tests skipped in the latest run, 14 are mock-portal end-to-end tests that
need the mock running, and 1 needs `STALKER_MOCK_LOGIN`. With the mock running, those 14 pass and only the login test is
skipped.

## Max, debug app with the mock portal (tools/stalker-mock)
- **Pass:**
  - Sign-in: 484 ms; 299 channels in 6 groups; 13,916 programmes.
  - A fresh link on every portal-channel open; first frame 0.5-1.7 s.
  - Keep-alive only while playing.
  - One renewal after an expired token, with no loop.
  - A plain message when a channel is refused; backed-off retries.
  - A 3 s portal: 0 janky frames out of 978, no ANR.
  - Multiview at allowance 1 (a clear refusal) and at 2 (2 streams; close and reopen).
  - Separate recents per profile, shared favourites.
  - 5000 channels: sync 6.9 s; EPG 43 s for 232,701 programmes; heap +6.3 MB.
  - Compatibility both ways with the build before Stalker (self-heal).
- **Fixed after the tests (7989c31):**
  - Each profile now has its own last channel and guide position, so a switch no longer resumes and records another profile's channel.
  - Down from a text box goes to Save.
  - Neither is re-checked on the TV yet.

## Max, release build of HEAD over the user's app (real M3U/Xtream playlists)
- Same playlists, channel counts, groups, favourites, EPG and settings as the official 1.0.389.
- Playback, zap, and a 2-picture Multiview were fine; no portal code on their streams; no crash or ANR.
- The official 1.0.389 was put back (hash matches).
- The provider ends streams every 30-90 s on both builds, followed by a 2.4-5 s reconnect. That is the provider, not new.

## Limits
- Live TV only: no VOD, series or catch-up. Portal variants beyond the common Ministra/MAG API are untested on real portals.
- PiP is disabled on the Max, so it was not tested.
- Logos were not seen drawn: the mock serves 1x1 PNGs, though the stored addresses are right.
- Multiview pictures appear in about 4 s on the mock and about 8 s on the real provider, against 0.5-5.5 s in single view. There is no baseline from the official build, so whether this is new is UNVERIFIED.
- The TV's HDMI sound had dropped to an internal output during part of the mock round, which froze pictures after about 20 s. Continuous Stalker playback was therefore not verified. The sound was back for the regression round.
