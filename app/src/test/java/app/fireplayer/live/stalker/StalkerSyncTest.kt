package app.fireplayer.live.stalker

import app.fireplayer.live.Channel
import app.fireplayer.live.Playlist
import app.fireplayer.live.PlaylistKind
import app.fireplayer.live.SyncPlan
import app.fireplayer.live.stalker.FakePortalHttp.Resp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.Reader
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class StalkerSyncTest {
    private val mac = "00:1A:79:12:34:56"
    private val endpoint = "http://portal.test/stalker_portal/server/load.php"
    private val portal = "http://portal.test/stalker_portal/c/"
    private val cfg = StalkerProtocol.Config(portal, mac, timezone = "UTC")
    private val clock = FakeClock()
    private val http = FakePortalHttp().apply { portalAt = endpoint }
    private val make: (Reader) -> JsonIn = { TreeJsonIn.of(it.readText()) }

    private fun playlist(output: String = "auto") =
        Playlist("p1234567-aaaa", "Portal", PlaylistKind.STALKER, portal, username = mac, output = output)

    private fun session() = StalkerSession("p1234567-aaaa", cfg, http, clock)

    private fun listing(p: Playlist = playlist(), s: StalkerSession = session(), check: (() -> Unit)? = null) =
        StalkerSync.channels(s, p, check, make) { clock.now() }

    @After fun never() {
        assertEquals("logout is never called", 0, http.count("logout"))
    }

    // ---- Channels ----

    @Test fun `groups and every channel at once`() {
        val l = listing()
        val parsed = l.parsed!!
        assertEquals(listOf("1", "2"), parsed.groups.map { it.id })
        assertEquals(listOf("101", "102", "104"), parsed.channels.map { it.id })
        assertNull(l.why)
        assertEquals(0, http.count("get_ordered_list"))
        assertTrue(l.bytes > 0)
        // Every channel url is a placeholder for this playlist.
        for (c in parsed.channels) assertEquals("p1234567-aaaa", StalkerProtocol.Placeholder.parse(c.url)!!.playlistId)
    }

    @Test fun `bare js list is read`() {
        http.script("get_all_channels", Resp.Body(Fixtures.text("all_channels_bare.json")))
        assertEquals(listOf("201", "202"), listing().parsed!!.channels.map { it.id })
    }

    @Test fun `no list at once falls back to pages`() {
        http.script("get_all_channels", Resp.Body("""{"js":false}"""))
        http.script("get_ordered_list", Resp.Body(Fixtures.text("ordered_p1.json")), Resp.Body(Fixtures.text("ordered_p2.json")))
        val l = listing()
        assertEquals(listOf("1", "2", "3"), l.parsed!!.channels.map { it.id })
        val pages = http.requests.filter { it.action == "get_ordered_list" }
        assertEquals(listOf("1", "2"), pages.map { it.params["p"] })
        // Never `hd`: it would list HD channels only.
        assertTrue(pages.none { "hd" in it.params })
    }

    @Test fun `a failed list at once falls back to pages`() {
        http.script("get_all_channels", Resp.Fail(SocketTimeoutException("portal.test")))
        http.script("get_ordered_list", Resp.Body(Fixtures.text("ordered_p1.json")), Resp.Body(Fixtures.text("ordered_p2.json")))
        assertEquals(3, listing().parsed!!.channels.size)
    }

    @Test fun `pages that repeat stop`() {
        http.script("get_all_channels", Resp.Body("""{"js":{"data":[]}}"""))
        http.script("get_ordered_list", Resp.Body(Fixtures.text("ordered_repeat.json")))
        assertEquals(listOf("1", "2"), listing().parsed!!.channels.map { it.id })
        assertEquals(2, http.count("get_ordered_list"))
    }

    @Test fun `a failed page is asked once more`() {
        http.script("get_all_channels", Resp.Body("""{"js":false}"""))
        http.script(
            "get_ordered_list",
            Resp.Body(Fixtures.text("ordered_p1.json")),
            Resp.Body("<html>502</html>", 502),
            Resp.Body("<html>502</html>", 502),
            Resp.Body("<html>502</html>", 502),
            Resp.Body(Fixtures.text("ordered_p2.json")),
        )
        assertEquals(3, listing().parsed!!.channels.size)
        assertTrue("a breath before the page is asked again", clock.sleeps.contains(StalkerSync.PAGE_RETRY_MS))
    }

    @Test fun `a page failing twice fails the whole list`() {
        http.script("get_all_channels", Resp.Body("""{"js":false}"""))
        http.script("get_ordered_list", Resp.Body(Fixtures.text("ordered_p1.json")), Resp.Body("""{"js":{"error":"oops"}}"""))
        val l = listing()
        assertNull("both lists or nothing", l.parsed)
        assertTrue(l.why is StalkerFailure)
        assertEquals("Couldn't load the channel list", StalkerSync.listFailureText(l.why))
    }

    private fun ordered(ids: IntRange, total: Int) = Resp.Body(
        """{"js":{"total_items":$total,"data":[${ids.joinToString(",") { """{"id":"$it","name":"C$it","number":"$it","cmd":"ffrt http://localhost/ch/${it}_"}""" }}]}}""",
    )

    @Test fun `a page empty before its time is asked for again`() {
        http.script("get_all_channels", Resp.Body("""{"js":false}"""))
        http.script("get_ordered_list", ordered(1..2, 5), ordered(IntRange.EMPTY, 5), ordered(3..4, 5), ordered(5..5, 5))
        val l = listing()
        assertEquals(listOf("1", "2", "3", "4", "5"), l.parsed!!.channels.map { it.id })
        assertEquals("the whole list", 0, l.missingOf)
        assertEquals(listOf("1", "2", "2", "3"), http.requests.filter { it.action == "get_ordered_list" }.map { it.params["p"] })
        assertTrue("after a breath", clock.sleeps.contains(StalkerSync.PAGE_RETRY_MS))
    }

    @Test fun `a portal that stops part-way says how many there are`() {
        http.script("get_all_channels", Resp.Fail(SocketTimeoutException("portal.test")))
        http.script("get_ordered_list", ordered(1..2, 5), ordered(IntRange.EMPTY, 5))
        val l = listing()
        assertEquals(listOf("1", "2"), l.parsed!!.channels.map { it.id })
        assertEquals("of the portal's own count", 5, l.missingOf)
        assertEquals("asked again a few times, no more", 2 + StalkerSync.EMPTY_RETRY_MS.size, http.count("get_ordered_list"))
    }

    @Test fun `a list that ends where the portal says is whole`() {
        assertEquals("all at once", 0, listing().missingOf)
        http.script("get_all_channels", Resp.Body("""{"js":false}"""))
        http.script("get_ordered_list", ordered(1..2, 3), ordered(3..3, 3))
        assertEquals(0, listing().missingOf)
        assertEquals(2, http.count("get_ordered_list"))
    }

    @Test fun `no list either way is a failure, never no channels`() {
        http.script("get_all_channels", Resp.Body("""{"js":false}"""))
        http.script("get_ordered_list", Resp.Body("""{"js":false}"""))
        val l = listing()
        assertNull(l.parsed)
    }

    @Test fun `an empty but valid list is no channels`() {
        http.script("get_all_channels", Resp.Body("""{"js":{"data":[]}}"""))
        http.script("get_ordered_list", Resp.Body("""{"js":{"total_items":0,"data":[]}}"""))
        assertEquals(0, listing().parsed!!.channels.size)
    }

    @Test fun `a refused device ends the list without pages`() {
        http.script("get_all_channels", Resp.Body("Access denied."))
        val l = listing()
        assertNull(l.parsed)
        assertEquals(0, http.count("get_ordered_list"))
        assertEquals(
            "The portal refused this device: check the MAC address with your provider",
            StalkerSync.listFailureText(l.why),
        )
    }

    @Test fun `an unknown host ends the list without pages`() {
        val s = session()
        s.signIn()
        http.script("get_genres", Resp.Fail(UnknownHostException("portal.test")))
        val l = listing(s = s)
        assertNull(l.parsed)
        assertTrue(l.why is UnknownHostException)
        assertEquals(0, http.count("get_all_channels"))
    }

    @Test fun `failed groups fail the list`() {
        http.script("get_genres", Resp.Body("""{"js":false}"""))
        assertNull(listing().parsed)
        assertEquals(0, http.count("get_all_channels"))
    }

    @Test fun `a stop at a safe point stays a stop`() {
        var calls = 0
        try {
            listing(check = { if (++calls > 3) throw SyncPlan.PutOff() })
            fail("expected a put-off")
        } catch (e: SyncPlan.PutOff) {
        }
    }

    @Test fun `forced format goes into every placeholder`() {
        val parsed = listing(playlist(output = "m3u8")).parsed!!
        assertTrue(parsed.channels.all { StalkerProtocol.Placeholder.parse(it.url)!!.ext == "m3u8" })
    }

    // ---- Stream format ----

    private fun channels(): List<Channel> = listing().parsed!!.channels

    @Test fun `auto format mints one link and makes hidden-format channels HLS`() {
        val list = channels()
        http.script("create_link", Resp.Body("""{"js":{"cmd":"ffrt http://stream.portal.test/live/101/index.m3u8?k=KEY1234567890123456789"}}"""))
        val out = StalkerSync.autoFormat(session().also { it.signIn() }, "auto", list, { clock.now() + 8_000 })
        assertEquals(1, http.count("create_link"))
        val ext = out.associate { it.id to StalkerProtocol.Placeholder.parse(it.url)!!.ext }
        assertEquals("m3u8", ext["101"]) // /ch/ link: format unknown until a link shows it
        assertEquals("m3u8", ext["102"]) // its own .m3u8
        assertEquals("ts", ext["104"]) // extension=ts: kept
        // Only the url changes.
        assertEquals(list.map { it.copy(url = "") }, out.map { it.copy(url = "") })
        // The minted command is the channel's.
        assertEquals("ffrt http://localhost/ch/103_", http.requests.first { it.action == "create_link" }.params["cmd"])
    }

    @Test fun `auto format with a TS link changes nothing`() {
        val list = channels()
        val out = StalkerSync.autoFormat(session(), "auto", list, { clock.now() + 8_000 })
        assertEquals(1, http.count("create_link"))
        assertEquals(list, out)
    }

    @Test fun `auto format falls back to TS when no link comes`() {
        val list = channels()
        http.script("create_link", Resp.Body(Fixtures.text("create_link_limit.json")))
        val out = StalkerSync.autoFormat(session(), "auto", list, { clock.now() + 8_000 })
        assertEquals(list, out)
        http.script("create_link", Resp.Fail(SocketTimeoutException()))
        assertEquals(list, StalkerSync.autoFormat(session(), "auto", list, { clock.now() + 8_000 }))
    }

    private fun linked(id: String, ext: String = "ts") = Channel(
        "p1234567-aaaa", id, id.toInt(), "Ch $id", null, null,
        StalkerProtocol.Placeholder("p1234567-aaaa", id, ext, true, "ffrt http://localhost/ch/${id}_").encode(), null,
    )

    private fun extOf(out: List<Channel>) = out.associate { it.id to StalkerProtocol.Placeholder.parse(it.url)!!.ext }

    @Test fun `auto format passes over a dead first channel`() {
        val list = listOf(linked("1"), linked("2"), linked("3"), linked("4"))
        http.script(
            "create_link",
            Resp.Body("""{"js":{"id":"1","cmd":"","error":"nothing_to_play"}}"""),
            Resp.Body(Fixtures.text("create_link_limit.json")),
            Resp.Body("""{"js":{"cmd":"ffrt http://stream.portal.test/live/3/index.m3u8?k=KEY"}}"""),
        )
        val out = StalkerSync.autoFormat(session(), "auto", list, { clock.now() + 8_000 }) { throw AssertionError("no stored formats needed") }
        assertEquals(3, http.count("create_link"))
        assertEquals(listOf("m3u8"), extOf(out).values.distinct())
    }

    @Test fun `auto format with no link keeps each channel's stored format`() {
        val list = listOf(linked("1"), linked("2"), linked("3"), linked("4"), linked("9"))
        http.script("create_link", Resp.Body("""{"js":{"id":"1","cmd":"","error":"nothing_to_play"}}"""))
        val stored = listOf(
            linked("1", "m3u8").url, linked("2", "m3u8").url, linked("3", "ts").url, linked("4", "m3u8").url,
            // Not from a link (a direct command): no say in the format.
            StalkerProtocol.Placeholder("p1234567-aaaa", "8", "ts", false, "ffmpeg http://cdn/x/8").encode(),
        )
        val out = StalkerSync.autoFormat(session(), "auto", list, { clock.now() + 8_000 }) { stored }
        assertEquals(StalkerSync.FORMAT_SAMPLES, http.count("create_link"))
        // Each keeps its own; a new channel takes the format most have.
        assertEquals(mapOf("1" to "m3u8", "2" to "m3u8", "3" to "ts", "4" to "m3u8", "9" to "m3u8"), extOf(out))
    }

    @Test fun `auto format stops at a portal that times out and keeps stored formats`() {
        val list = listOf(linked("1"), linked("2"), linked("3"))
        http.script("create_link", Resp.Fail(SocketTimeoutException()))
        val out = StalkerSync.autoFormat(session().also { it.signIn() }, "auto", list, { clock.now() + 8_000 }) {
            listOf(linked("1", "m3u8").url, linked("2", "m3u8").url, linked("3", "m3u8").url)
        }
        assertEquals("a slow portal isn't asked again", 1, http.count("create_link"))
        assertEquals(listOf("m3u8"), extOf(out).values.distinct())
    }

    @Test fun `forced format or no hidden format mints nothing`() {
        val list = channels()
        assertSame(list, StalkerSync.autoFormat(session(), "ts", list, { clock.now() + 8_000 }))
        assertSame(list, StalkerSync.autoFormat(session(), "m3u8", list, { clock.now() + 8_000 }))
        val known = list.filter { it.id != "101" }
        assertSame(known, StalkerSync.autoFormat(session(), "auto", known, { clock.now() + 8_000 }))
        assertEquals(0, http.count("create_link"))
    }

    // ---- Guide ----

    @Test fun `the guide streams through the session into the stored refs`() {
        val s = session()
        val refs = mapOf("101" to "news.one", "102" to "sp:p1234567:102")
        val got = ArrayList<Pair<String, String>>()
        val count = StalkerSync.epg(s, null).read(make) { input ->
            StalkerParser.epg(input, refs, 0L, Long.MAX_VALUE, s.timeZone) { ref, prog -> got += ref to prog.title }
        }
        assertEquals(got.size, count)
        assertTrue(("news.one" to "Morning") in got)
        assertTrue(("sp:p1234567:102" to "Match") in got)
        assertEquals("22", http.requests.first { it.action == "get_epg_info" }.params["period"])
    }

    // ---- Plain words ----

    @Test fun `status texts`() {
        assertEquals("Couldn't find a portal at that address", StalkerSync.failureText(StalkerFailure(Outcome.NoEndpoint)))
        assertEquals("This portal asks for a login: add it under Sign-in", StalkerSync.failureText(StalkerFailure(Outcome.LoginNeeded)))
        assertEquals("Couldn't sign in: check the login and password", StalkerSync.failureText(StalkerFailure(Outcome.LoginRejected)))
        assertEquals(
            "Signed out by the portal: this MAC address may be in use on another device",
            StalkerSync.failureText(StalkerFailure(Outcome.AuthRejected)),
        )
        assertEquals("The portal refused this device: Device conflict", StalkerSync.failureText(StalkerFailure(Outcome.Blocked("Device conflict"))))
        assertEquals(
            "The portal refused this device: check the MAC address with your provider",
            StalkerSync.failureText(StalkerFailure(Outcome.Blocked(""))),
        )
        assertEquals("Couldn't update: ${SyncPlan.describe(UnknownHostException())}", StalkerSync.failureText(UnknownHostException("portal.test")))
        assertEquals("Couldn't update: the portal's answer couldn't be read", StalkerSync.failureText(StalkerFailure(Outcome.PortalError("config"))))
        assertEquals(StalkerSync.NO_GUIDE, StalkerSync.epgFailureText(SyncPlan.Empty()))
        assertEquals(StalkerSync.NO_GUIDE, StalkerSync.epgFailureText(StalkerFailure(Outcome.PortalError("not_json"))))
        assertEquals(
            "Couldn't load the channel list: ${SyncPlan.describe(SocketTimeoutException())}",
            StalkerSync.listFailureText(SocketTimeoutException()),
        )
        // No protocol words reach the viewer.
        for (t in listOf(
            StalkerSync.failureText(StalkerFailure(Outcome.PortalError("x"))), StalkerSync.NO_GUIDE,
            StalkerSync.listFailureText(null),
        )) {
            for (w in listOf("token", "handshake", "load.php")) assertFalse(t.contains(w, ignoreCase = true))
        }
        // Logs get the outcome's fixed word or a class name, never a message.
        assertEquals("blocked", StalkerSync.logWord(StalkerFailure(Outcome.Blocked("Device conflict"))))
        assertEquals("UnknownHostException", StalkerSync.logWord(UnknownHostException("portal.test")))
    }
}
