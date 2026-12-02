#!/usr/bin/env python3
"""A mock Stalker (MAG / Ministra) portal for testing FirePlayer's portal playlists.

Python 3 standard library only. Binds 127.0.0.1 only. See README.md beside this file.

    python3 -I tools/stalker-mock/mock_portal.py --port 8088 [options]

The portal address to type in the app is http://127.0.0.1:8088/c/ (after `adb reverse tcp:8088 tcp:8088`).
Everything it prints is action names and counts. The tokens, keys and MACs it issued or saw are written to
.cache/secrets.txt (never printed), so a log privacy check can grep for them.
"""

import argparse
import hashlib
import http.server
import json
import math
import os
import re
import secrets
import socketserver
import sys
import threading
import time
import urllib.parse
import urllib.request
import zlib
from collections import Counter
from datetime import datetime, timedelta, timezone

try:
    from zoneinfo import ZoneInfo
except ImportError:  # pragma: no cover
    ZoneInfo = None

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, ".cache")

BIPBOP = "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8"
MUX = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"

# A 1x1 transparent PNG, for logos.
PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d4948445200000001000000010806000000"
    "1f15c4890000000d49444154789c6300010000050001"
    "0d0a2db40000000049454e44ae426082"
)

API_PATHS = {
    "load.php": ["/server/load.php", "/stalker_portal/server/load.php"],
    "server/load.php": ["/server/load.php"],
    "stalker_portal/server/load.php": ["/stalker_portal/server/load.php"],
    "portal.php": ["/portal.php"],
    "any": ["/server/load.php", "/stalker_portal/server/load.php", "/portal.php"],
}

UDP_N = 7          # the channel that isn't subscribed (udp://wtf)
CENSORED_N = 9     # the censored channel (left out of paged lists, as Ministra does)
ODD_GENRE_N = 11   # a channel whose genre isn't listed
GENRES = ["News", "Sports", "Movies", "Kids", "Music", "Docs"]
PAGE_ITEMS = 14
SLOT_S = 1800      # programme length
HLS_WINDOW = 5     # segments in the live playlist
HLS_ACTIVE_S = 12  # an HLS key counts as an open stream this long after its last playlist request


def log(msg):
    print("[mock] " + msg, flush=True)


# ---- Media ---------------------------------------------------------------------------------------------------------

class Media:
    """The TS the streams are made of: --ts-file, or the segments --fetch-ts cached, or empty TS packets."""

    def __init__(self, opts):
        self.segments = []   # (bytes, seconds)
        self.whole = b""
        self.kbps = opts.bitrate_kbps
        index = os.path.join(CACHE, "index.json")
        if opts.ts_file:
            with open(opts.ts_file, "rb") as f:
                self.whole = f.read()
            n = max(1, len(self.whole) // (188 * 1400))
            step = (len(self.whole) // n) // 188 * 188
            for i in range(n):
                part = self.whole[i * step:(i + 1) * step if i < n - 1 else len(self.whole)]
                self.segments.append((part, len(part) * 8 / (self.kbps * 1000)))
            self.source = "file"
        elif os.path.exists(index):
            with open(index) as f:
                meta = json.load(f)
            for s in meta["segments"]:
                with open(os.path.join(CACHE, s["file"]), "rb") as f:
                    self.segments.append((f.read(), float(s["dur"])))
            self.whole = b"".join(s[0] for s in self.segments)
            total = sum(s[1] for s in self.segments)
            if total > 0:
                self.kbps = max(200, int(len(self.whole) * 8 / total / 1000))
            self.source = "cache"
        else:
            null = bytes([0x47, 0x1F, 0xFF, 0x10]) + bytes([0xFF]) * 184
            seg = null * max(1, int(self.kbps * 1000 * 2 / 8 / 188))
            self.segments = [(seg, 2.0)] * 6
            self.whole = seg
            self.source = "empty"
        self.cycle = sum(s[1] for s in self.segments)
        self.target = max(1, math.ceil(max(s[1] for s in self.segments)))


def fetch_ts(count):
    """Downloads the first [count] segments of a public HLS test stream into .cache/."""
    os.makedirs(CACHE, exist_ok=True)
    log("fetching %d test segments" % count)

    def get(url):
        with urllib.request.urlopen(url, timeout=30) as r:
            return r.geturl(), r.read()

    at, body = get(MUX)
    text = body.decode("utf-8", "replace")
    if "#EXT-X-STREAM-INF" in text:
        lines = text.splitlines()
        variant = next(lines[i + 1] for i, l in enumerate(lines) if l.startswith("#EXT-X-STREAM-INF"))
        at, body = get(urllib.parse.urljoin(at, variant.strip()))
        text = body.decode("utf-8", "replace")
    segs, dur = [], None
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("#EXTINF:"):
            dur = float(line[8:].split(",")[0])
        elif line and not line.startswith("#") and dur is not None:
            segs.append((urllib.parse.urljoin(at, line), dur))
            dur = None
        if len(segs) >= count:
            break
    meta = {"segments": []}
    for i, (u, d) in enumerate(segs):
        _, data = get(u)
        name = "seg-%d.ts" % i
        with open(os.path.join(CACHE, name), "wb") as f:
            f.write(data)
        meta["segments"].append({"file": name, "dur": d})
    with open(os.path.join(CACHE, "index.json"), "w") as f:
        json.dump(meta, f)
    log("cached %d segments" % len(segs))


# ---- State ---------------------------------------------------------------------------------------------------------

class Key:
    def __init__(self, ordinal, n, minted):
        self.ordinal = ordinal
        self.n = n
        self.minted = minted
        self.first_use = None     # first stream or playlist request served
        self.last_playlist = None
        self.playlist = 0
        self.refused = 0
        self.segments = 0
        self.redirects = 0


class State:
    def __init__(self, opts):
        self.opts = opts
        self.lock = threading.RLock()
        self.channel_cache = {}
        self.reset()

    def reset(self):
        o = self.opts
        with self.lock:
            self.sw = {
                "one_connection": o.one_connection,
                "max_streams": o.max_streams,
                "slow_ms": o.slow_ms,
                "html_errors": False,
                "block": o.block,
                "epg_empty": False,
                "empty_all": o.empty_all,
                "repeat_pages": o.repeat_pages,
                "gzip": o.gzip,
                "channels": o.channels,
                "hls_key_every_request": o.hls_key_every_request,
                "hls_redirect": o.hls_redirect,
                "hls_master": o.hls_master,
                "public_links": o.links == "public",
                "cut_after": o.cut_after,
            }
            self.issued = set()
            self.current = {}        # mac -> token
            self.authed = set()      # macs past do_auth
            self.actions = Counter()
            self.keys = {}
            self.minted = 0
            self.open = Counter()    # "live", "direct", "m3u"
            self.opened = Counter()
            self.refused_streams = 0
            self.limit_refusals = 0
            self.pings = 0
            self.secrets_seen = set()

    def secret(self, value):
        """Remembers a value for the privacy grep (.cache/secrets.txt); never printed."""
        if not value or value in self.secrets_seen:
            return
        self.secrets_seen.add(value)
        os.makedirs(CACHE, exist_ok=True)
        with open(os.path.join(CACHE, "secrets.txt"), "a") as f:
            f.write(value + "\n")

    def open_streams(self, now):
        hls = sum(1 for k in self.keys.values()
                  if k.last_playlist is not None and now - k.last_playlist < HLS_ACTIVE_S)
        return sum(self.open.values()) + hls

    def stream_limit(self):
        if self.sw["one_connection"]:
            return 1
        return self.sw["max_streams"] or 0

    def snapshot(self):
        now = time.time()
        with self.lock:
            used = sum(1 for k in self.keys.values() if k.first_use is not None)
            return {
                "switches": dict(self.sw),
                "actions": dict(self.actions),
                "pings": self.pings,
                "streams": {
                    "open": self.open_streams(now),
                    "open_ts": dict(self.open),
                    "opened": dict(self.opened),
                    "refused": self.refused_streams,
                    "limit_refusals": self.limit_refusals,
                },
                "keys": {"minted": self.minted, "used": used, "never_opened": self.minted - used},
                "hls": {
                    "#%d" % k.ordinal: {
                        "channel": k.n, "playlist": k.playlist, "refused": k.refused,
                        "segments": k.segments, "redirects": k.redirects,
                    }
                    for k in self.keys.values() if k.playlist or k.refused or k.segments or k.redirects
                },
            }


# ---- Channels and guide --------------------------------------------------------------------------------------------

def kind_of(n):
    if n == UDP_N:
        return "udp"
    return ["cmds", "tmp", "tmp", "hls", "direct", "tmp"][n % 6]


def channel_row(n, host):
    kind = kind_of(n)
    row = {
        "id": str(n),
        "name": "Mock %d" % n,
        "number": str(n) if n % 2 else n,          # numbers as strings on half
        "tv_genre_id": "99" if n == ODD_GENRE_N else str(n % len(GENRES) + 1),
        "xmltv_id": ("mock%d.test" % n) if n % 2 == 0 else "",
        "censored": 1 if n == CENSORED_N else 0,
        "enable_tv_archive": 1 if n % 10 == 0 else 0,
        "tv_archive_duration": 72 if n % 10 == 0 else 0,
        "use_load_balancing": 0,
        "status": 1,
    }
    logo = ["%d.png" % n, "http://%s/misc/logos/320/%d.png" % (host, n), ""][n % 3]
    row["logo"] = logo
    if kind == "udp":
        row["cmd"] = "udp://wtf?"
        row["use_http_tmp_link"] = "0"
    elif kind == "tmp":
        row["cmd"] = "ffmpeg http://localhost/ch/%d_" % n
        row["use_http_tmp_link"] = "1"
    elif kind == "hls":
        row["cmd"] = "ffmpeg http://localhost/ch/%d_?extension=m3u8" % n
        row["use_http_tmp_link"] = "1"
    elif kind == "direct":
        row["cmd"] = "ffmpeg http://%s/direct/%d.ts" % (host, n)
        row["use_http_tmp_link"] = "0"
    else:  # cmds: two links with priorities; the row's own cmd is the worse one
        row["cmd"] = "ffmpeg http://localhost/ch/%db_" % n
        row["use_http_tmp_link"] = "1"
        row["cmds"] = [
            {"id": str(n * 10 + 2), "ch_id": str(n), "priority": "2",
             "url": "ffmpeg http://localhost/ch/%db_" % n, "use_http_tmp_link": "1", "use_load_balancing": "0"},
            {"id": str(n * 10 + 1), "ch_id": str(n), "priority": "1",
             "url": "ffmpeg http://localhost/ch/%d_" % n, "use_http_tmp_link": "1", "use_load_balancing": "0"},
        ]
    return row


def channel_rows(state, host):
    count = state.sw["channels"]
    key = (count, host)
    with state.lock:
        rows = state.channel_cache.get(key)
        if rows is None:
            rows = [channel_row(n, host) for n in range(1, count + 1)]
            state.channel_cache = {key: rows}
        return rows


def zone(name):
    if ZoneInfo is not None and name:
        try:
            return ZoneInfo(name)
        except Exception:
            pass
    return timezone.utc


def fmt(ts, tz):
    return datetime.fromtimestamp(ts, tz).strftime("%Y-%m-%d %H:%M:%S")


def programme(n, start, tz):
    stop = start + SLOT_S
    slot = int(start // SLOT_S)
    return {
        "id": str(slot * 10000 + n),
        "ch_id": str(n),
        "time": fmt(start, tz),
        "time_to": fmt(stop, tz),
        "duration": SLOT_S,
        "name": "Show %d on %d" % (slot % 1000, n),
        "descr": "Episode %d" % (slot % 97),
        "real_id": "%d_%d" % (n, slot),
        "start_timestamp": int(start),
        "stop_timestamp": int(stop),
        "t_time": datetime.fromtimestamp(start, tz).strftime("%H:%M"),
        "t_time_to": datetime.fromtimestamp(stop, tz).strftime("%H:%M"),
    }


def has_guide(n):
    return n % 20 != 0 and n != UDP_N


# ---- HTTP ----------------------------------------------------------------------------------------------------------

class Handler(http.server.BaseHTTPRequestHandler):
    server_version = "MockPortal/1.0"
    protocol_version = "HTTP/1.0"   # every answer ends with the connection; streams need no length

    state = None
    opts = None
    media = None

    def log_message(self, *args):
        pass  # the default would print paths, which carry keys

    # ---- plumbing

    def host(self):
        h = self.headers.get("Host") or "127.0.0.1:%d" % self.opts.port
        return h

    def wants_gzip(self):
        return self.state.sw["gzip"] and "gzip" in (self.headers.get("Accept-Encoding") or "")

    def send(self, code, body, ctype="text/javascript; charset=UTF-8", extra=None, gz=False):
        if isinstance(body, str):
            body = body.encode("utf-8")
        if gz:
            c = zlib.compressobj(6, zlib.DEFLATED, 31)
            body = c.compress(body) + c.flush()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        if gz:
            self.send_header("Content-Encoding", "gzip")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def send_stream(self, chunks, gz=False):
        """An answer of unknown length (the guide), compressed on the fly with --gzip."""
        self.send_response(200)
        self.send_header("Content-Type", "text/javascript; charset=UTF-8")
        if gz:
            self.send_header("Content-Encoding", "gzip")
        self.end_headers()
        c = zlib.compressobj(6, zlib.DEFLATED, 31) if gz else None
        buf = []
        size = 0
        try:
            for part in chunks:
                b = part.encode("utf-8")
                buf.append(b)
                size += len(b)
                if size >= 256 * 1024:
                    data = b"".join(buf)
                    self.wfile.write(c.compress(data) if c else data)
                    buf, size = [], 0
            data = b"".join(buf)
            self.wfile.write((c.compress(data) + c.flush()) if c else data)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def html(self, code, title):
        self.send(code, "<html><head><title>%d %s</title></head><body><h1>%s</h1><hr>nginx</body></html>"
                  % (code, title, title), "text/html")

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        try:
            self.route()
        except (BrokenPipeError, ConnectionResetError):
            pass

    def route(self):
        u = urllib.parse.urlsplit(self.path)
        path = u.path
        q = dict(urllib.parse.parse_qsl(u.query, keep_blank_values=True))
        if path == "/_ctl":
            return self.ctl(q)
        if path in API_PATHS[self.opts.path]:
            return self.api(q)
        if path.endswith("/load.php") or path.endswith("/portal.php"):
            return self.html(404, "Not Found")
        if re.match(r"^(/stalker_portal)?/c/?(index\.html)?$", path):
            return self.send(200, "<html><head><title>Stalker</title></head><body>mock portal</body></html>",
                             "text/html")
        if re.match(r"^(/stalker_portal)?/misc/logos/\d+/[^/]+\.png$", path):
            return self.send(200, PNG, "image/png")
        if path == "/playlist.m3u":
            return self.m3u()
        m = re.match(r"^/live/([^/]+)/(\d+)\.ts$", path)
        if m:
            return self.live(m.group(1), int(m.group(2)))
        m = re.match(r"^/direct/(\d+)\.ts$", path)
        if m:
            return self.stream("direct", int(m.group(1)))
        m = re.match(r"^/(hls|hls-real)/([^/]+)/(\d+)/(?:(v[01])/)?(index\.m3u8|seg-(\d+)\.ts)$", path)
        if m:
            return self.hls(m.group(1), m.group(2), int(m.group(3)), m.group(4), m.group(5), m.group(6))
        self.html(404, "Not Found")

    # ---- control

    def ctl(self, q):
        if self.client_address[0] != "127.0.0.1":
            return self.html(403, "Forbidden")
        st = self.state
        if q.get("reset") == "1":
            st.reset()
            log("reset")
        with st.lock:
            if q.get("expire_tokens") == "1":
                st.current.clear()
                log("tokens expired")
            for k in ("one_connection", "html_errors", "block", "epg_empty", "empty_all", "repeat_pages", "gzip",
                      "hls_key_every_request", "hls_redirect", "hls_master", "public_links"):
                if k in q:
                    st.sw[k] = q[k] == "1"
            for k in ("slow_ms", "channels", "cut_after", "max_streams"):
                if k in q:
                    st.sw[k] = max(0, int(q[k]))
        if any(k != "reset" for k in q):
            log("switches " + " ".join("%s=%s" % (k, v) for k, v in sorted(st.sw.items())))
        self.send(200, json.dumps(st.snapshot(), indent=1), "application/json")

    # ---- the API

    def api(self, q):
        st = self.state
        name = "%s.%s" % (q.get("type", ""), q.get("action", ""))
        with st.lock:
            st.actions[name] += 1
            n = st.actions[name]
            slow = st.sw["slow_ms"]
            html_errors = st.sw["html_errors"]
        log("%s (%d)" % (name, n))
        if slow:
            time.sleep(slow / 1000.0)
        if html_errors:
            return self.html(502, "Bad Gateway")
        gz = self.wants_gzip()
        cookie = {}
        for part in (self.headers.get("Cookie") or "").split(";"):
            if "=" in part:
                k, v = part.strip().split("=", 1)
                cookie[k] = urllib.parse.unquote(v)
        mac = cookie.get("mac", "")
        if not mac:
            return self.send(200, "Unauthorized request.", gz=gz)
        st.secret(mac)
        tz = zone(cookie.get("timezone"))
        auth = self.headers.get("Authorization") or ""
        bearer = auth[7:].strip() if auth.startswith("Bearer ") else ""

        def ok(js):
            return self.send(200, json.dumps({"js": js}), gz=gz)

        def refused():
            return self.send(200, "Authorization failed.", gz=gz)

        if name == "stb.handshake":
            with st.lock:
                token = bearer if bearer and st.current.get(mac) == bearer else \
                    hashlib.md5(secrets.token_bytes(16)).hexdigest().upper()
                st.issued.add(token)
            st.secret(token)
            return ok({"token": token, "random": secrets.token_hex(20), "not_valid": 0})

        if name == "stb.get_profile":
            with st.lock:
                if bearer not in st.issued:
                    return refused()
                st.current[mac] = bearer    # the token this profile came with is the account's now
                status = 0
                msg = ""
                ids = self.opts.require_device_ids
                if st.sw["block"]:
                    status, msg = 1, "Your STB %s is blocked. Call http://support.portal.test" % mac
                elif ids and (q.get("device_id", ""), q.get("device_id2", "")) != ids:
                    status, msg = 1, "Device conflict - contact your provider"
                elif self.opts.login and mac not in st.authed:
                    status = 2
            return ok({
                "id": 1, "name": "mock", "login": "", "password": "x", "token": bearer, "mac": mac,
                "status": status, "msg": msg, "block_msg": msg,
                "watchdog_timeout": self.opts.watchdog,
                "force_ch_link_check": 1 if self.opts.force_link_check else 0,
                "play_in_preview_by_ok": None, "timeslot": 60,
            })

        with st.lock:
            if not bearer or st.current.get(mac) != bearer:
                return refused()

        if name == "stb.do_auth":
            good = True
            if self.opts.login:
                good = (q.get("login", ""), q.get("password", "")) == self.opts.login
            if good:
                with st.lock:
                    st.authed.add(mac)
            return ok(good)
        if name == "account_info.get_main_info":
            end = datetime.now(tz) + timedelta(days=365)
            phone = "%s %d, %d, %d:%02d %s" % (end.strftime("%B"), end.day, end.year, (end.hour + 11) % 12 + 1,
                                                end.minute, "am" if end.hour < 12 else "pm")
            return ok({"mac": mac, "phone": phone, "end_date": end.strftime("%Y-%m-%d %H:%M:%S")})
        if name == "itv.get_genres":
            return ok([{"id": "*", "title": "All", "alias": "*", "censored": 0}] +
                      [{"id": str(i + 1), "title": g, "alias": g.lower(), "censored": 0} for i, g in enumerate(GENRES)])
        if name == "itv.get_all_channels":
            if st.sw["empty_all"]:
                return ok([])
            rows = channel_rows(st, self.host())
            return ok({"total_items": len(rows), "max_page_items": len(rows), "selected_item": 0, "cur_page": 0,
                       "data": rows})
        if name == "itv.get_ordered_list":
            rows = [r for r in channel_rows(st, self.host()) if not r["censored"]]
            p = 1 if st.sw["repeat_pages"] else max(1, int(q.get("p", "1") or "1"))
            page = rows[(p - 1) * PAGE_ITEMS:p * PAGE_ITEMS]
            return ok({"total_items": len(rows), "max_page_items": PAGE_ITEMS, "selected_item": 0, "cur_page": p,
                       "data": page})
        if name == "itv.create_link":
            return self.create_link(q.get("cmd", ""), ok)
        if name == "itv.get_epg_info":
            return self.epg_info(q, tz, gz)
        if name == "itv.get_short_epg":
            n = int(q.get("ch_id", "0") or "0")
            size = int(q.get("size", "10") or "10")
            start = (time.time() // SLOT_S) * SLOT_S
            progs = [] if st.sw["epg_empty"] or not has_guide(n) else \
                [programme(n, start + i * SLOT_S, tz) for i in range(size)]
            return ok(progs)
        if name == "epg.get_simple_data_table":
            n = int(q.get("ch_id", "0") or "0")
            day = q.get("date") or datetime.now(tz).strftime("%Y-%m-%d")
            try:
                d0 = datetime.strptime(day, "%Y-%m-%d").replace(tzinfo=tz).timestamp()
            except ValueError:
                return ok(False)
            progs = [] if st.sw["epg_empty"] or not has_guide(n) else \
                [programme(n, d0 + i * SLOT_S, tz) for i in range(48)]
            return ok({"cur_page": 1, "selected_item": 0, "total_items": len(progs), "max_page_items": 48,
                       "data": progs})
        if name == "watchdog.get_events":
            with st.lock:
                st.pings += 1
            return ok({"data": {"msgs": 0, "id": 0, "event": "", "need_confirm": 0, "msg": "",
                                "reboot_after_ok": 0, "auto_hide_timeout": 0, "send_time": "",
                                "additional_services_on": "1", "updated": {"anec": 0, "vclub": 0}}})
        return ok(False)

    def create_link(self, cmd, ok):
        st = self.state
        m = re.search(r"/ch/(\d+)(b?)_", cmd) or re.search(r"/direct/(\d+)\.ts", cmd)
        if not m:
            return ok({"id": 0, "cmd": "", "error": "nothing_to_play"})
        n = int(m.group(1))
        hls = "extension=m3u8" in cmd
        now = time.time()
        with st.lock:
            limit = st.stream_limit()
            if limit and st.open_streams(now) >= limit:
                st.limit_refusals += 1
                log("create_link refused: limit (%d)" % st.limit_refusals)
                return ok({"id": n, "cmd": "", "streamer_id": 0, "link_id": 0, "load": 0, "error": "limit"})
            if "/direct/" in cmd:
                return ok({"id": n, "cmd": cmd, "error": ""})
            if hls and st.sw["public_links"]:
                st.minted += 1
                return ok({"id": n, "cmd": "ffmpeg " + (BIPBOP if n % 2 else MUX), "error": ""})
            st.minted += 1
            key = secrets.token_hex(12)
            st.keys[key] = Key(st.minted, n, now)
            # Keys older than ten minutes are no use to anyone.
            for k in [k for k, v in st.keys.items() if now - v.minted > 600 and
                      (v.last_playlist is None or now - v.last_playlist > 600)]:
                del st.keys[k]
        st.secret(key)
        if hls:
            url = "http://%s/hls/%s/%d/index.m3u8" % (self.host(), key, n)
        else:
            url = "http://%s/live/%s/%d.ts" % (self.host(), key, n)
        return ok({"id": n, "cmd": "ffmpeg " + url, "streamer_id": 1, "link_id": st.minted, "load": 0, "error": ""})

    def epg_info(self, q, tz, gz):
        st = self.state
        period = max(1, min(int(q.get("period", "22") or "22"), 168))
        now = time.time()
        start = (now // SLOT_S) * SLOT_S          # the current programme: time_to > now
        until = now + (period + 2) * 3600
        count = st.sw["channels"]
        empty = st.sw["epg_empty"]

        def chunks():
            yield '{"js":{"data":{'
            first = True
            if not empty:
                for n in range(1, count + 1):
                    if not has_guide(n):
                        continue
                    progs = []
                    t = start
                    while t < until:
                        progs.append(programme(n, t, tz))
                        t += SLOT_S
                    yield ("" if first else ",") + json.dumps(str(n)) + ":" + json.dumps(progs, separators=(",", ":"))
                    first = False
            yield "}}}"

        self.send_stream(chunks(), gz)

    # ---- streams

    def live(self, key, n):
        st = self.state
        now = time.time()
        with st.lock:
            k = st.keys.get(key)
            if k is None or (k.first_use is None and now - k.minted > self.opts.key_ttl):
                st.refused_streams += 1
                log("stream refused (%d)" % st.refused_streams)
                return self.html(403, "Forbidden")
            if k.first_use is None:
                k.first_use = now
        self.stream("live", n)

    def stream(self, kind, n):
        st = self.state
        media = self.media
        with st.lock:
            st.open[kind] += 1
            st.opened[kind] += 1
            cut = st.sw["cut_after"]
            log("stream %s open (%d open)" % (kind, sum(st.open.values())))
        try:
            self.send_response(200)
            self.send_header("Content-Type", "video/mp2t")
            self.end_headers()
            if self.command == "HEAD":
                return
            rate = media.kbps * 1000 / 8.0
            data = media.whole
            chunk = 188 * 70
            t0 = time.time()
            burst = rate * 2          # the first two seconds at once, like a streamer's buffer
            sent = 0
            pos = 0
            while True:
                elapsed = time.time() - t0
                if cut and elapsed >= cut:
                    break
                allowed = burst + rate * elapsed
                if sent > allowed:
                    time.sleep(min(0.2, (sent - allowed) / rate))
                    continue
                part = data[pos:pos + chunk]
                if len(part) < chunk:      # the end of the loop: wrap round
                    rest = data[:chunk - len(part)]
                    pos = len(rest)
                    part += rest
                else:
                    pos += chunk
                pos %= len(data)
                self.wfile.write(part)
                sent += len(part)
        except (BrokenPipeError, ConnectionResetError, OSError):
            pass
        finally:
            with st.lock:
                st.open[kind] -= 1
                if st.open[kind] <= 0:
                    del st.open[kind]
                log("stream %s closed (%d open)" % (kind, sum(st.open.values())))

    def hls(self, where, key, n, variant, name, seg):
        st = self.state
        now = time.time()
        permanent = key == "m3u"
        with st.lock:
            k = st.keys.get(key)
            if k is None and not permanent:
                st.refused_streams += 1
                return self.html(403, "Forbidden")
            if seg is not None:
                fresh = permanent or now - k.minted < 60 or \
                    (k.last_playlist is not None and now - k.last_playlist < 30)
                if not fresh:
                    st.refused_streams += 1
                    return self.html(403, "Forbidden")
                if k:
                    k.segments += 1
            else:
                if where == "hls" and st.sw["hls_redirect"] and not permanent:
                    k.redirects += 1
                    loc = "http://%s/hls-real/%s/%d/%s%s" % (self.host(), key, n,
                                                              (variant + "/") if variant else "", name)
                    self.send(302, "", "text/html", {"Location": loc})
                    return
                if not permanent:
                    every = st.sw["hls_key_every_request"]
                    if (every or k.first_use is None) and now - k.minted > self.opts.key_ttl:
                        k.refused += 1
                        log("hls playlist refused (%d)" % k.refused)
                        return self.html(403, "Forbidden")
                    if k.first_use is None:
                        k.first_use = now
                    k.playlist += 1
                    k.last_playlist = now
        if seg is not None:
            segs = self.media.segments
            data = segs[int(seg) % len(segs)][0]
            return self.send(200, data, "video/mp2t")
        if self.state.sw["hls_master"] and variant is None:
            body = "#EXTM3U\n#EXT-X-VERSION:3\n" \
                   "#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720\nv0/index.m3u8\n" \
                   "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\nv1/index.m3u8\n"
            return self.send(200, body, "application/vnd.apple.mpegurl")
        self.send(200, self.media_playlist(now), "application/vnd.apple.mpegurl")

    def media_playlist(self, now):
        media = self.media
        segs = media.segments
        t = now - START
        cycles = int(t // media.cycle)
        within = t - cycles * media.cycle
        idx = 0
        acc = 0.0
        for i, (_, d) in enumerate(segs):
            if acc + d > within:
                idx = i
                break
            acc += d
        last = cycles * len(segs) + idx
        first = max(0, last - HLS_WINDOW + 1)
        lines = ["#EXTM3U", "#EXT-X-VERSION:3", "#EXT-X-TARGETDURATION:%d" % media.target,
                 "#EXT-X-MEDIA-SEQUENCE:%d" % first]
        for i in range(first, last + 1):
            if i > first and i % len(segs) == 0:
                lines.append("#EXT-X-DISCONTINUITY")
            lines.append("#EXTINF:%.3f," % segs[i % len(segs)][1])
            lines.append("seg-%d.ts" % i)
        return "\n".join(lines) + "\n"

    def m3u(self):
        host = self.host()
        out = ["#EXTM3U"]
        for r in channel_rows(self.state, host):
            n = int(r["id"])
            kind = kind_of(n)
            if kind == "udp":
                continue
            url = ("http://%s/hls/m3u/%d/index.m3u8" % (host, n)) if kind == "hls" else \
                ("http://%s/direct/%d.ts" % (host, n))
            out.append('#EXTINF:-1 tvg-id="%s" group-title="%s",%s' % (
                r["xmltv_id"], GENRES[(n % len(GENRES))] if r["tv_genre_id"] != "99" else "Other", r["name"]))
            out.append(url)
        self.send(200, "\n".join(out) + "\n", "audio/x-mpegurl")


START = time.time()


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def parse_args(argv):
    p = argparse.ArgumentParser(description="A mock Stalker portal (127.0.0.1 only).")
    p.add_argument("--port", type=int, default=8088)
    p.add_argument("--path", choices=sorted(API_PATHS), default="load.php",
                   help="which API addresses answer (discovery tests); default: both load.php ones")
    p.add_argument("--channels", type=int, default=60)
    p.add_argument("--empty-all", action="store_true", help="get_all_channels lists nothing (forces paging)")
    p.add_argument("--repeat-pages", action="store_true", help="get_ordered_list ignores p")
    p.add_argument("--gzip", action="store_true", help="compress API answers")
    p.add_argument("--block", action="store_true", help="get_profile answers status 1")
    p.add_argument("--login", default=None, help="u:p - get_profile answers status 2 until do_auth succeeds")
    p.add_argument("--require-device-ids", default=None, help="A,B - other device ids are refused (status 1)")
    p.add_argument("--force-link-check", action="store_true", help="the profile asks for a link for every channel")
    p.add_argument("--watchdog", type=int, default=120, help="watchdog_timeout in the profile (s)")
    p.add_argument("--one-connection", action="store_true", help="create_link answers limit while a stream is open")
    p.add_argument("--max-streams", type=int, default=0, help="create_link answers limit at this many open streams")
    p.add_argument("--slow-ms", type=int, default=0, help="delay every API answer")
    p.add_argument("--links", choices=["local", "public"], default="local",
                   help="public: HLS channels get Apple's and Mux's public test streams")
    p.add_argument("--key-ttl", type=float, default=5.0, help="seconds a minted key is good for at first use")
    p.add_argument("--hls-key-every-request", action="store_true", help="every HLS playlist request checks the key")
    p.add_argument("--hls-redirect", action="store_true", help="HLS playlists answer 302 to /hls-real/...")
    p.add_argument("--hls-master", action="store_true", help="HLS links serve a two-variant playlist first")
    p.add_argument("--cut-after", type=int, default=0, help="end each TS stream after this many seconds")
    p.add_argument("--ts-file", default=None, help="a TS file to loop")
    p.add_argument("--fetch-ts", type=int, nargs="?", const=6, default=0,
                   help="download this many segments of a public HLS test stream into .cache/ first")
    p.add_argument("--bitrate-kbps", type=int, default=3000, help="stream rate when it can't be measured")
    o = p.parse_args(argv)
    if o.login:
        if ":" not in o.login:
            p.error("--login takes u:p")
        o.login = tuple(o.login.split(":", 1))
    if o.require_device_ids:
        parts = o.require_device_ids.split(",", 1)
        o.require_device_ids = (parts[0], parts[1] if len(parts) > 1 else "")
    return o


def main(argv=None):
    opts = parse_args(argv if argv is not None else sys.argv[1:])
    if opts.fetch_ts:
        fetch_ts(opts.fetch_ts)
    Handler.opts = opts
    Handler.state = State(opts)
    if opts.login:
        Handler.state.secret(opts.login[0])
        Handler.state.secret(opts.login[1])
    Handler.media = Media(opts)
    server = Server(("127.0.0.1", opts.port), Handler)
    log("listening on port %d (media: %s, %d kbps; %d channels)"
        % (opts.port, Handler.media.source, Handler.media.kbps, opts.channels))
    try:
        server.serve_forever(poll_interval=0.25)
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
