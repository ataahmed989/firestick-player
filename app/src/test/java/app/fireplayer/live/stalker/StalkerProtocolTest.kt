package app.fireplayer.live.stalker

import app.fireplayer.live.StalkerExtra
import app.fireplayer.live.stalker.StalkerProtocol.Kind
import app.fireplayer.live.stalker.StalkerProtocol.Placeholder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StalkerProtocolTest {
    private val mac = "00:1A:79:12:34:56"
    private val cfg = StalkerProtocol.Config("http://portal.test/c/", mac, timezone = "Europe/London")

    // ---- MAC ----

    @Test fun `normalizeMac accepts the usual forms`() {
        assertEquals(mac, StalkerProtocol.normalizeMac("00:1a:79:12:34:56"))
        assertEquals(mac, StalkerProtocol.normalizeMac(" 00-1A-79-12-34-56 "))
        assertEquals(mac, StalkerProtocol.normalizeMac("001a79123456"))
    }

    @Test fun `normalizeMac refuses anything else`() {
        assertNull(StalkerProtocol.normalizeMac(""))
        assertNull(StalkerProtocol.normalizeMac(null))
        assertNull(StalkerProtocol.normalizeMac("00:1A:79:12:34"))
        assertNull(StalkerProtocol.normalizeMac("00:1A:79:12:34:5G"))
        assertNull(StalkerProtocol.normalizeMac("00:1A:79:12:34:56:78"))
        assertNull(StalkerProtocol.normalizeMac("001A7912345"))
    }

    @Test fun `maskMac hides the middle`() {
        assertEquals("00:1A:79:**:**:56", StalkerProtocol.maskMac(mac))
        assertEquals("", StalkerProtocol.maskMac("nope"))
    }

    // ---- Discovery ----

    @Test fun `candidates for a c folder`() {
        assertEquals(
            listOf("http://portal.test/server/load.php", "http://portal.test/stalker_portal/server/load.php", "http://portal.test/portal.php"),
            StalkerProtocol.endpointCandidates("http://portal.test/c/"),
        )
    }

    @Test fun `candidates for stalker_portal c`() {
        assertEquals(
            listOf("http://portal.test:8080/stalker_portal/server/load.php", "http://portal.test:8080/server/load.php", "http://portal.test:8080/portal.php"),
            StalkerProtocol.endpointCandidates("http://portal.test:8080/stalker_portal/c/?x=1#y"),
        )
    }

    @Test fun `candidates for a bare host`() {
        assertEquals(
            listOf("http://portal.test/server/load.php", "http://portal.test/stalker_portal/server/load.php", "http://portal.test/portal.php"),
            StalkerProtocol.endpointCandidates("portal.test"),
        )
    }

    @Test fun `candidates for a php address start with it`() {
        val c = StalkerProtocol.endpointCandidates("https://portal.test/portal.php")
        assertEquals("https://portal.test/portal.php", c.first())
        assertEquals(c.distinct(), c)
        assertTrue("https://portal.test/server/load.php" in c)
    }

    @Test fun `candidates drop a trailing index html`() {
        assertEquals(
            "http://portal.test/stalker_portal/server/load.php",
            StalkerProtocol.endpointCandidates("http://portal.test/stalker_portal/c/index.html").first(),
        )
    }

    @Test fun `base and referer from the endpoint`() {
        assertEquals("http://portal.test/stalker_portal", StalkerProtocol.baseOf("http://portal.test/stalker_portal/server/load.php"))
        assertEquals("http://portal.test", StalkerProtocol.baseOf("http://portal.test/portal.php"))
        assertEquals("http://portal.test/c/", StalkerProtocol.refererOf("http://portal.test"))
    }

    // ---- Requests ----

    @Test fun `query encodes every value`() {
        val q = StalkerProtocol.query(
            "http://portal.test/server/load.php", "itv", "create_link",
            StalkerProtocol.createLinkParams("ffrt http://localhost/ch/1?a=b&c=d"),
        )
        assertTrue(q.startsWith("http://portal.test/server/load.php?type=itv&action=create_link&cmd="))
        assertTrue(q.contains("cmd=ffrt+http%3A%2F%2Flocalhost%2Fch%2F1%3Fa%3Db%26c%3Dd&"))
        assertTrue(q.endsWith("&JsHttpRequest=1-xml"))
        val parsed = FakePortalHttp.Req(q, emptyMap(), 0, 0).params
        assertEquals("ffrt http://localhost/ch/1?a=b&c=d", parsed["cmd"])
        assertEquals("undefined", parsed["forced_storage"])
    }

    @Test fun `headers without a token have no bearer`() {
        val h = StalkerProtocol.headers(cfg, "http://portal.test", null)
        assertFalse(h.containsKey("Authorization"))
        assertEquals("http://portal.test/c/", h["Referer"])
        assertEquals(StalkerProtocol.USER_AGENT, h["User-Agent"])
        assertEquals("Model: MAG250; Link: WiFi", h["X-User-Agent"])
        assertEquals("mac=00%3A1A%3A79%3A12%3A34%3A56; stb_lang=en; timezone=Europe%2FLondon", h["Cookie"])
        assertFalse(h.containsKey("SN"))
    }

    @Test fun `headers with a token carry it, and SN only with a serial`() {
        assertEquals("Bearer T1", StalkerProtocol.headers(cfg, "http://portal.test", "T1")["Authorization"])
        val withSerial = cfg.copy(extra = StalkerExtra(serial = "SER123"))
        assertEquals("SER123", StalkerProtocol.headers(withSerial, "http://portal.test", "T1")["SN"])
    }

    @Test fun `profile parameters`() {
        val p = StalkerProtocol.profileParams(cfg, "0", 123, secondStep = true).toMap()
        assertTrue(p.getValue("ver").contains("Player Engine version: 0x566"))
        assertEquals("1", p["auth_second_step"])
        assertEquals("", p["sn"])
        assertEquals("123", p["timestamp"])
        assertEquals("MAG250", p["stb_type"])
    }

    @Test fun `config toString shows nothing`() {
        assertFalse(cfg.toString().contains("portal.test"))
        assertFalse(cfg.toString().contains("12:34"))
    }

    // ---- Classification ----

    @Test fun `classify each kind of answer`() {
        assertEquals(Kind.AUTH_EXPIRED, StalkerProtocol.classify(200, Fixtures.text("auth_failed.txt")).kind)
        assertEquals(Kind.AUTH_EXPIRED, StalkerProtocol.classify(200, "﻿ authorization FAILED. \n").kind)
        assertEquals(Kind.AUTH_EXPIRED, StalkerProtocol.classify(401, "").kind)
        assertEquals(Kind.AUTH_EXPIRED, StalkerProtocol.classify(403, "{}").kind)
        assertEquals(Kind.BLOCKED, StalkerProtocol.classify(200, "Access denied.").kind)
        assertEquals(Kind.CONFIG, StalkerProtocol.classify(200, "Unauthorized request.").kind)
        assertEquals(Kind.CONFIG, StalkerProtocol.classify(200, "Identification failed").kind)
        val err = StalkerProtocol.classify(200, Fixtures.text("create_link_limit.json"))
        assertEquals(Kind.PORTAL_ERROR, err.kind)
        assertEquals("limit", err.error)
        assertEquals(Kind.UNSUPPORTED, StalkerProtocol.classify(200, """{"js":false}""").kind)
        assertEquals(Kind.OK, StalkerProtocol.classify(200, "﻿" + Fixtures.text("handshake.json")).kind)
        val html = StalkerProtocol.classify(200, Fixtures.text("html_502.html"))
        assertEquals(Kind.PORTAL_ERROR, html.kind)
        assertEquals("not_json", html.error)
        assertEquals("empty", StalkerProtocol.classify(200, "  ").error)
        assertEquals("not_json", StalkerProtocol.classify(200, "{broken").error)
    }

    @Test fun `a long body that starts like the plain answers is not one`() {
        val long = "Authorization failed. " + "x".repeat(80)
        assertEquals(Kind.PORTAL_ERROR, StalkerProtocol.classify(200, long).kind)
    }

    @Test fun `classifyStart lets JSON through and reads the plain answers`() {
        assertNull(StalkerProtocol.classifyStart(200, "﻿ {\"js\":"))
        assertNull(StalkerProtocol.classifyStart(200, "["))
        assertEquals(Kind.AUTH_EXPIRED, StalkerProtocol.classifyStart(200, "Authorization failed.")!!.kind)
        assertEquals("not_json", StalkerProtocol.classifyStart(200, "<html>")!!.error)
    }

    @Test fun `error codes are machine words only`() {
        assertEquals("nothing_to_play", StalkerProtocol.errorCode("Nothing_To_Play"))
        assertEquals("other", StalkerProtocol.errorCode("Your MAC 00:1A:79:12:34:56 is banned"))
    }

    @Test fun `redact strips html, macs, urls, hosts and caps the length`() {
        val r = StalkerProtocol.redact(JSONObject(Fixtures.text("profile_blocked.json")).getJSONObject("js").getString("msg"))
        assertFalse(r.contains("<"))
        assertFalse(r.contains("12:34"))
        assertFalse(r.contains("portal.test"))
        assertFalse(r.contains("http"))
        assertTrue(r.startsWith("Device conflict for …"))
        assertEquals("a b", StalkerProtocol.redact("a&nbsp;\n\n b"))
        assertEquals("ip …", StalkerProtocol.redact("ip 10.0.0.1:8080"))
        assertEquals("key …", StalkerProtocol.redact("key ABCDEF0123456789ABCDEF0123456789"))
        assertEquals(160, StalkerProtocol.redact("word ".repeat(100)).length)
        assertEquals("", StalkerProtocol.redact(null))
    }

    // ---- Commands and links ----

    @Test fun `stripSolution`() {
        assertEquals("http://a.test/1", StalkerProtocol.stripSolution("ffmpeg http://a.test/1"))
        assertEquals("http://a.test/1", StalkerProtocol.stripSolution("ffrt2 http://a.test/1"))
        assertEquals("http://a.test/1", StalkerProtocol.stripSolution("auto  http://a.test/1"))
        assertEquals("http://a.test/1", StalkerProtocol.stripSolution(" http://a.test/1 "))
        assertEquals("rtsp://a.test/1", StalkerProtocol.stripSolution("rtsp://a.test/1"))
    }

    @Test fun `needsLink rules`() {
        val direct = "ffmpeg http://s.portal.test/live/1.ts"
        assertFalse(StalkerProtocol.needsLink("0", "0", direct))
        assertTrue(StalkerProtocol.needsLink("1", "0", direct))
        assertTrue(StalkerProtocol.needsLink("0", "1", direct))
        assertTrue(StalkerProtocol.needsLink(null, null, direct)) // neither flag: a reseller panel
        assertFalse(StalkerProtocol.needsLink("0", null, direct))
        assertTrue(StalkerProtocol.needsLink("0", "0", "ffrt http://localhost/ch/1_"))
        assertTrue(StalkerProtocol.needsLink("0", "0", "ffrt http://s.portal.test/ch/123"))
        assertTrue(StalkerProtocol.needsLink("0", "0", "ffrt udp://239.0.0.1:1234"))
        assertTrue(StalkerProtocol.needsLink("0", "0", "ffrt"))
    }

    @Test fun `format hints`() {
        assertEquals("m3u8", StalkerProtocol.formatHint("ffmpeg http://s.test/live/1.m3u8?k=1"))
        assertEquals("m3u8", StalkerProtocol.formatHint("http://s.test/play?id=1&extension=m3u8"))
        assertEquals("ts", StalkerProtocol.formatHint("http://s.test/play?extension=ts"))
        assertEquals("ts", StalkerProtocol.formatHint("http://s.test/live/1.ts"))
        assertNull(StalkerProtocol.formatHint("ffrt http://localhost/ch/123_"))
    }

    @Test fun `placeholder round trip with odd ids and commands`() {
        val cases = listOf(
            Placeholder("2d0c6a3e-1111-2222-3333-444455556666", "101", "ts", true, "ffrt http://localhost/ch/101_"),
            Placeholder("p1", "a b/c.d?e", "m3u8", false, "ffmpeg http://s.test/x.m3u8?a=1&b=2#f"),
            Placeholder("p1", "ü%+", "ts", false, ""),
        )
        for (p in cases) {
            val url = p.encode()
            assertTrue(url.startsWith("stalker://${p.playlistId}/"))
            assertEquals(p, Placeholder.parse(url))
        }
        val path = cases[1].encode().substringBefore('?')
        assertTrue(path.endsWith(".m3u8"))
        assertNull(Placeholder.parse("http://s.test/1.ts"))
        assertNull(Placeholder.parse("stalker://p1/1.mp4?l=0&c=x"))
        assertNull(Placeholder.parse("stalker://p1/1.ts?l=2&c=x"))
        assertFalse(cases[0].toString().contains("localhost"))
    }

    @Test fun `linkOf reads every shape`() {
        val base = "http://portal.test/stalker_portal"
        fun of(name: String, cmd: String = "ffrt http://localhost/ch/101_") =
            StalkerProtocol.linkOf(JSONObject(Fixtures.text(name)), cmd, base)
        assertEquals("http://stream.portal.test:8000/live/101.ts?play_token=PLAYKEY1234567890", of("create_link_ok.json").url)
        assertEquals("http://stream.portal.test/live/101.m3u8?k=1", of("create_link_string.json").url)
        assertEquals("http://portal.test/live/play/101.ts?k=2", of("create_link_relative.json").url)
        assertEquals("limit", of("create_link_limit.json").error)
        assertEquals(
            "http://s.portal.test/live/1.ts?token=9",
            StalkerProtocol.linkOf(JSONObject("""{"js":{"cmd":"?token=9"}}"""), "ffmpeg http://s.portal.test/live/1.ts?old=1", base).url,
        )
        assertEquals("nothing_to_play", StalkerProtocol.linkOf(JSONObject("""{"js":{"cmd":"ffmpeg "}}"""), "x", base).error)
        assertEquals("nothing_to_play", StalkerProtocol.linkOf(JSONObject("""{"js":false}"""), "x", base).error)
        assertEquals("link_fault", StalkerProtocol.linkOf(JSONObject("""{"js":{"error":"link_fault"}}"""), "x", base).error)
        assertEquals("nothing_to_play", StalkerProtocol.linkOf(null, "x", base).error)
    }

    @Test fun `epgMarker keeps no login, query or fragment`() {
        assertEquals("http://portal.test:8080/stalker_portal/c", StalkerProtocol.epgMarker("http://user:pw@portal.test:8080/stalker_portal/c/?mac=1#x"))
        assertEquals("http://portal.test", StalkerProtocol.epgMarker("portal.test/"))
    }
}
