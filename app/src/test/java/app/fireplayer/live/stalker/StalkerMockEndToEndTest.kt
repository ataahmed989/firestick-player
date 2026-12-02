package app.fireplayer.live.stalker

import app.fireplayer.live.Channel
import app.fireplayer.live.Playlist
import app.fireplayer.live.PlaylistKind
import app.fireplayer.live.SyncPlan
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/**
 * The real client code (StalkerSession over Http, StalkerSync, StalkerParser, PortalLinks) against the mock portal in
 * tools/stalker-mock: sign-in, catalogue, guide, play links, renewal and the failure switches, end to end over HTTP.
 *
 * Runs only when STALKER_MOCK names a running mock (skipped otherwise, so CI needs no Python):
 *
 *     python3 -I tools/stalker-mock/mock_portal.py --port 8088 &
 *     STALKER_MOCK=http://127.0.0.1:8088 ./gradlew --no-daemon :app:testDebugUnitTest --tests '*StalkerMockEndToEnd*'
 *
 * Each test resets the mock first. The mock must run with its defaults (60 channels, both load.php paths).
 */
class StalkerMockEndToEndTest {
    private val mock: String? = System.getenv("STALKER_MOCK")?.trimEnd('/')
    private val mac = "00:1A:79:00:00:01"
    private val id = "e2e00001-test"

    private val clock = object : StalkerSession.Clock {
        override fun now() = System.nanoTime() / 1_000_000
        override fun sleep(ms: Long) = Thread.sleep(ms)
        override fun epochSeconds() = System.currentTimeMillis() / 1000
    }

    private val make: (java.io.Reader) -> JsonIn = { StreamJsonIn(it) }
    private val thrown = ArrayList<Throwable>()

    @Before fun reset() {
        assumeTrue("STALKER_MOCK isn't set: no mock portal to talk to", mock != null)
        ctl("reset=1")
    }

    @After fun checks() {
        if (mock == null) return
        val actions = ctl("").getJSONObject("actions")
        assertFalse("logout is never called", actions.has("stb.logout"))
        // Nothing our code threw names a secret the mock issued or saw.
        val secrets = java.io.File(secretsFile()).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }.orEmpty() +
            listOf(mac, "127.0.0.1", "load.php", "/live/", "/hls/", "localhost")
        for (t in thrown) {
            if (t !is StalkerFailure && t !is PortalCancelled) continue
            var e: Throwable? = t
            while (e != null) {
                val s = "${e.message} $e"
                for (v in secrets) assertFalse("a secret in $s", s.contains(v, ignoreCase = true))
                e = e.cause
            }
        }
    }

    private fun secretsFile(): String {
        for (c in listOf("../tools/stalker-mock/.cache/secrets.txt", "tools/stalker-mock/.cache/secrets.txt")) {
            if (java.io.File(c).exists()) return c
        }
        return "../tools/stalker-mock/.cache/secrets.txt"
    }

    // ---- Helpers --------------------------------------------------------------------------------------------------

    private fun ctl(query: String): JSONObject {
        val c = URL("$mock/_ctl?$query").openConnection() as HttpURLConnection
        try {
            return JSONObject(c.inputStream.readBytes().toString(Charsets.UTF_8))
        } finally {
            c.disconnect()
        }
    }

    private fun action(name: String): Int = ctl("").getJSONObject("actions").optInt(name, 0)

    private fun playlist(output: String = "auto") =
        Playlist(id, "Mock", PlaylistKind.STALKER, "$mock/c/", username = mac, output = output)

    private fun session() = StalkerSession(id, StalkerProtocol.Config("$mock/c/", mac, timezone = "UTC"), HttpPortal(), clock)

    private fun channels(s: StalkerSession, p: Playlist = playlist()): List<Channel> {
        val l = StalkerSync.channels(s, p, null, make) { clock.now() }
        assertNull("listing failed: ${StalkerSync.logWord(l.why)}", l.why)
        return l.parsed!!.channels
    }

    private fun deadline(ms: Long = StalkerSession.PLAY_DEADLINE_MS) = clock.now() + ms

    private inline fun <reified T : Throwable> failsWith(block: () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            thrown += t
            if (t is T) return t
            throw AssertionError("expected ${T::class.java.simpleName}, got ${t.javaClass.simpleName}", t)
        }
        throw AssertionError("expected ${T::class.java.simpleName}")
    }

    private class HttpCode(val code: Int) : IOException("http $code")

    /** Opens streams like the player's delegate: the MAG agent, redirects followed; reads a little and checks it. */
    private inner class Opener(private val hold: Boolean = false) : PortalLinks.Opener {
        val opened = ArrayList<String>()
        val held = ArrayList<HttpURLConnection>()

        override fun open(uri: String): String {
            val c = URL(uri).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", StalkerProtocol.USER_AGENT)
            c.connectTimeout = 5_000
            c.readTimeout = 5_000
            val code = c.responseCode
            if (code != 200) { c.disconnect(); throw HttpCode(code) }
            val input: InputStream = c.inputStream
            val head = ByteArray(188 * 4)
            var n = 0
            while (n < head.size) {
                val r = input.read(head, n, head.size - n)
                if (r < 0) break
                n += r
            }
            val at = c.url.toString()
            if (at.substringBefore('?').endsWith(".m3u8")) {
                assertTrue("a playlist", String(head, 0, n, Charsets.UTF_8).startsWith("#EXTM3U"))
            } else {
                assertEquals("TS sync byte", 0x47, head[0].toInt() and 0xFF)
                assertEquals("TS sync byte", 0x47, head[188].toInt() and 0xFF)
            }
            opened += at
            if (hold) held += c else c.disconnect()
            return at
        }

        override fun codeOf(e: IOException): Int = (e as? HttpCode)?.code ?: 0

        fun closeAll() { held.forEach { it.disconnect() }; held.clear() }
    }

    private inner class Portal(private val s: StalkerSession) : PortalLinks.Portal {
        val open = AtomicInteger()
        override fun link(playlistId: String, cmd: String, deadline: Long) = s.link(cmd, deadline)
        override fun forceLinkCheck(playlistId: String, deadline: Long) = s.forceLinkCheck
        override fun noteOpen(playlistId: String) { open.incrementAndGet() }
        override fun noteClose(playlistId: String) { open.decrementAndGet() }
    }

    private fun placeholderOf(cs: List<Channel>, channelId: String) =
        StalkerProtocol.Placeholder.parse(cs.first { it.id == channelId }.url)!!

    // ---- Tests ----------------------------------------------------------------------------------------------------

    @Test fun `sign in, catalogue, guide and account`() {
        val s = session()
        s.signIn()
        assertTrue(s.signedIn)
        assertEquals("$mock/server/load.php", s.endpoint)
        assertEquals(1, action("stb.handshake"))
        assertEquals(1, action("stb.get_profile"))
        assertEquals(120, s.watchdogSeconds)

        val cs = channels(s)
        // 60 rows less the unsubscribed one; the censored one is listed (only paging leaves it out).
        assertEquals(59, cs.size)
        assertTrue(cs.none { it.id == "7" })
        assertTrue(cs.any { it.id == "9" })
        assertEquals(1, action("itv.get_all_channels"))
        assertEquals(0, action("itv.get_ordered_list"))
        val ch = cs.associateBy { it.id }
        assertEquals(1, ch.getValue("1").number) // number as a string
        assertEquals("$mock/misc/logos/320/3.png", ch.getValue("3").logo) // relative logo
        assertEquals("$mock/misc/logos/320/1.png", ch.getValue("1").logo) // absolute logo
        assertNull(ch.getValue("2").logo)
        assertNull(ch.getValue("11").groupId) // a genre that isn't listed
        assertEquals("mock2.test", ch.getValue("2").epgRef)
        assertEquals(StalkerParser.syntheticRef(id, "1"), ch.getValue("1").epgRef)
        assertEquals(3, ch.getValue("10").archiveDays)
        val tmp = placeholderOf(cs, "1")
        assertTrue(tmp.needsLink)
        assertEquals("ts", tmp.ext)
        val direct = placeholderOf(cs, "4")
        assertFalse(direct.needsLink)
        assertEquals("m3u8", placeholderOf(cs, "3").ext)
        assertEquals("ffmpeg http://localhost/ch/6_", placeholderOf(cs, "6").cmd) // the lower priority wins
        // A logo address answers.
        val logo = URL(ch.getValue("3").logo).openConnection() as HttpURLConnection
        assertEquals(200, logo.responseCode)
        logo.disconnect()

        // Automatic format: one link minted, a .ts one, so nothing changes.
        val before = action("itv.create_link")
        val formatted = StalkerSync.autoFormat(s, "auto", cs, { deadline() })
        assertEquals(before + 1, action("itv.create_link"))
        assertEquals(cs, formatted)

        // The guide, streamed.
        val refs = cs.filter { it.epgRef != null }.associate { it.id to it.epgRef!! }
        val now = System.currentTimeMillis()
        val got = HashMap<String, MutableList<app.fireplayer.live.Programme>>()
        val count = StalkerSync.epg(s, null).read(make) { input ->
            StalkerParser.epg(input, refs, now - 3_600_000, now + 24 * 3_600_000L, s.timeZone) { ref, p ->
                got.getOrPut(ref) { ArrayList() } += p
            }
        }
        assertTrue("programmes: $count", count > 1000)
        assertTrue("a programme on now", got.getValue("mock2.test").any { it.isOn(now) })
        assertNull("channel 20 has no guide", got[StalkerParser.syntheticRef(id, "20")])
        assertTrue(got.getValue("mock2.test").all { it.stop - it.start == 1_800_000L })

        // The account's end date, about a year ahead.
        val ends = s.expiry()
        assertTrue(ends > now + 300L * 86_400_000)

        // A keep-alive ping is taken.
        assertTrue(s.ping(true, deadline()))
        assertEquals(1, ctl("").getInt("pings"))
        assertEquals("one sign-in for all of it", 1, action("stb.handshake"))
    }

    @Test fun `discovery finds the portal at another address`() {
        // The default mock answers at both load.php paths; a stalker_portal address finds its own.
        val s = StalkerSession(id, StalkerProtocol.Config("$mock/stalker_portal/c/", mac, timezone = "UTC"), HttpPortal(), clock)
        s.signIn()
        assertEquals("$mock/stalker_portal/server/load.php", s.endpoint)
        // An address in a folder with no portal: its own guess 404s, and the host's root answers.
        val deeper = StalkerSession(id, StalkerProtocol.Config("$mock/some/folder/", mac, timezone = "UTC"), HttpPortal(), clock)
        deeper.signIn()
        assertEquals("$mock/server/load.php", deeper.endpoint)
        assertEquals("one handshake each", 2, action("stb.handshake"))
    }

    /**
     * Needs a second mock, named by STALKER_MOCK_LOGIN, started as a reseller panel:
     * `--port 8089 --path portal.php --login user1:pass1 --require-device-ids DEV1,DEV2`.
     */
    @Test fun `a reseller panel with a login and issued device ids`() {
        val panel = System.getenv("STALKER_MOCK_LOGIN")?.trimEnd('/')
        assumeTrue("STALKER_MOCK_LOGIN isn't set", panel != null)
        URL("$panel/_ctl?reset=1").openConnection().getInputStream().close()
        fun at(extra: app.fireplayer.live.StalkerExtra, password: String = "") = StalkerSession(
            id, StalkerProtocol.Config("$panel/c/", mac, password, extra, timezone = "UTC"), HttpPortal(), clock,
        )
        val ids = app.fireplayer.live.StalkerExtra(deviceId = "DEV1", deviceId2 = "DEV2")
        // Other device ids: refused, in plain words with nothing of the portal's addresses or the MAC.
        val conflict = failsWith<StalkerFailure> { at(app.fireplayer.live.StalkerExtra()).signIn() }.outcome
        assertTrue(conflict is Outcome.Blocked)
        // The right ids, no login: asked for one.
        assertTrue(failsWith<StalkerFailure> { at(ids).signIn() }.outcome === Outcome.LoginNeeded)
        // A wrong password.
        assertTrue(failsWith<StalkerFailure> { at(ids.copy(login = "user1"), "nope").signIn() }.outcome === Outcome.LoginRejected)
        // All of it: found at portal.php, signed in through do_auth, and the channels come.
        val s = at(ids.copy(login = "user1"), "pass1")
        s.signIn()
        assertEquals("$panel/portal.php", s.endpoint)
        assertEquals(59, channels(s, playlist()).size)
    }

    @Test fun `paging when the portal has no list at once`() {
        ctl("empty_all=1")
        val s = session()
        val cs = channels(s)
        // Pages leave out the censored channel, and the unsubscribed one is skipped.
        assertEquals(58, cs.size)
        assertTrue(cs.none { it.id == "9" })
        val pages = action("itv.get_ordered_list")
        assertTrue("pages: $pages", pages in 5..6)

        ctl("reset=1&empty_all=1&repeat_pages=1")
        val again = channels(session())
        assertEquals(13, again.size) // page 1 only (14 rows less the unsubscribed one)
        assertEquals(2, action("itv.get_ordered_list"))
    }

    @Test fun `play links - ts mints at every open, direct never, hls reloads in place`() {
        val s = session()
        val cs = channels(s, playlist(output = "auto"))
        val links = PortalLinks { clock.now() }
        val portal = Portal(s)
        val opener = Opener()

        var minted = action("itv.create_link")
        links.openPlaceholder(placeholderOf(cs, "1"), portal, opener)
        links.openPlaceholder(placeholderOf(cs, "1"), portal, opener)
        assertEquals(minted + 2, action("itv.create_link"))
        assertTrue(opener.opened.all { it.contains("/live/") && it.endsWith("/1.ts") })
        assertEquals(opener.opened[0].length, opener.opened[1].length)
        assertFalse("a fresh key each time", opener.opened[0] == opener.opened[1])

        minted = action("itv.create_link")
        val d = links.openPlaceholder(placeholderOf(cs, "4"), portal, opener)
        assertEquals(minted, action("itv.create_link"))
        assertTrue(d.uri.endsWith("/direct/4.ts"))
        assertEquals(1, ctl("").getJSONObject("streams").getJSONObject("opened").getInt("direct"))

        // HLS: a link at the open; reloads of the resolved address open it again with no link.
        minted = action("itv.create_link")
        val h = links.openPlaceholder(placeholderOf(cs, "3"), portal, opener)
        assertTrue(h.uri.contains("/hls/") && h.uri.endsWith("/3/index.m3u8"))
        val route = links.route(h.uri)
        assertTrue(route is PortalLinks.Route.Reload)
        links.openReload((route as PortalLinks.Route.Reload).link, portal, opener)
        links.openReload(route.link, portal, opener)
        assertEquals(minted + 1, action("itv.create_link"))
        val hls = ctl("").getJSONObject("hls")
        assertEquals(3, hls.getJSONObject(hls.keys().next()).getInt("playlist"))
        // Segments on the stream's host carry the MAG agent, with no link.
        assertTrue(links.route(h.uri.replace("index.m3u8", "seg-1.ts")) is PortalLinks.Route.Host)
        assertEquals("each successful open holds a keep-alive note until the player closes it", 6, portal.open.get())
    }

    @Test fun `hls keys checked at every reload - one refused reload, then a link at each`() {
        ctl("hls_key_every_request=1")
        val s = session()
        val cs = channels(s)
        val links = PortalLinks { clock.now() }
        val portal = Portal(s)
        val opener = Opener()
        val h = links.openPlaceholder(placeholderOf(cs, "3"), portal, opener)
        val link = (links.route(h.uri) as PortalLinks.Route.Reload).link
        Thread.sleep(5_500) // the mock's keys last 5 s
        val minted = action("itv.create_link")
        val r1 = links.openReload(link, portal, opener)
        assertEquals("one fresh link after the refusal", minted + 1, action("itv.create_link"))
        assertTrue("links that die this young are minted every time", link.mintEachTime)
        assertEquals(r1.uri, link.current)
        links.openReload(link, portal, opener)
        assertEquals(minted + 2, action("itv.create_link"))
        var refused = 0
        val hls = ctl("").getJSONObject("hls")
        for (k in hls.keys()) refused += hls.getJSONObject(k).getInt("refused")
        assertEquals("no further refused reloads", 1, refused)
    }

    @Test fun `hls redirect - reloads use the address after the redirect`() {
        ctl("hls_redirect=1")
        val s = session()
        val cs = channels(s)
        val links = PortalLinks { clock.now() }
        val portal = Portal(s)
        val opener = Opener()
        val h = links.openPlaceholder(placeholderOf(cs, "3"), portal, opener)
        assertTrue(h.uri.contains("/hls-real/"))
        assertNotNull(links.route(h.uri) as? PortalLinks.Route.Reload)
        links.openReload((links.route(h.uri) as PortalLinks.Route.Reload).link, portal, opener)
        links.openReload((links.route(h.uri) as PortalLinks.Route.Reload).link, portal, opener)
        val hls = ctl("").getJSONObject("hls")
        val k = hls.getJSONObject(hls.keys().next())
        assertEquals("only the first request was redirected", 1, k.getInt("redirects"))
        assertEquals(3, k.getInt("playlist"))
        assertTrue(links.route(h.uri.replace("index.m3u8", "seg-2.ts")) is PortalLinks.Route.Host)
    }

    @Test fun `hls master playlist - the variants are on the stream's host`() {
        ctl("hls_master=1")
        val s = session()
        val cs = channels(s)
        val links = PortalLinks { clock.now() }
        val h = links.openPlaceholder(placeholderOf(cs, "3"), Portal(s), Opener())
        val variant = h.uri.replace("index.m3u8", "v0/index.m3u8")
        assertTrue(links.route(variant) is PortalLinks.Route.Host)
        Opener().open(variant)
        assertEquals("one link, at the open", 1, action("itv.create_link"))
    }

    @Test fun `renewal after the portal drops the token`() {
        val s = session()
        s.signIn()
        val cmd = "ffmpeg http://localhost/ch/1_"
        s.link(cmd, deadline())
        ctl("expire_tokens=1")
        val url = s.link(cmd, deadline())
        assertTrue(url.contains("/live/"))
        assertEquals(2, action("stb.handshake"))
        assertEquals(2, action("stb.get_profile"))

        // Another device signs in with the same MAC: this session's next call signs in again, once.
        val other = session()
        other.signIn()
        s.link(cmd, deadline())
        assertEquals(4, action("stb.handshake"))
    }

    @Test fun `one connection - the second stream is refused as 403`() {
        ctl("one_connection=1")
        val s = session()
        val cs = channels(s)
        val links = PortalLinks { clock.now() }
        val portal = Portal(s)
        val opener = Opener(hold = true)
        try {
            links.openPlaceholder(placeholderOf(cs, "1"), portal, opener)
            assertEquals(1, ctl("").getJSONObject("streams").getInt("open"))
            val f = failsWith<StalkerFailure> { links.openPlaceholder(placeholderOf(cs, "2"), portal, opener) }
            val o = f.outcome
            assertTrue(o is Outcome.Refused && o.code == "limit")
            val mapped = PortalLinks.outcomeOf(o)
            assertTrue(mapped is PortalLinks.Failure.Refusal && mapped.code == 403)
            assertEquals("the refused open let go of its note", 1, portal.open.get())
        } finally {
            opener.closeAll()
        }
        // Once the first stream ends, a link comes again.
        val until = clock.now() + 5_000
        while (ctl("").getJSONObject("streams").getInt("open") > 0 && clock.now() < until) Thread.sleep(100)
        assertTrue(s.link("ffmpeg http://localhost/ch/2_", deadline()).contains("/live/"))
    }

    @Test fun `a blocked device is told in plain words`() {
        ctl("block=1")
        val f = failsWith<StalkerFailure> { session().signIn() }
        val o = f.outcome as Outcome.Blocked
        assertFalse(o.message.contains(mac))
        assertFalse(o.message.contains("http"))
        val text = StalkerSync.failureText(f)
        assertTrue(text, text.startsWith("The portal refused this device"))

        // Blocked while signed in: the next call is refused, renewed, and the renewal tells.
        ctl("reset=1")
        val s = session()
        s.signIn()
        ctl("block=1&expire_tokens=1")
        val l = StalkerSync.channels(s, playlist(), null, make) { clock.now() }
        assertNull(l.parsed)
        assertTrue(StalkerSync.listFailureText(l.why).startsWith("The portal refused this device"))
        thrown += l.why!!
    }

    @Test fun `html errors during an update fail it, retried first`() {
        val s = session()
        s.signIn()
        ctl("html_errors=1")
        val l = StalkerSync.channels(s, playlist(), null, make) { clock.now() }
        assertNull(l.parsed)
        assertTrue(l.why is SyncPlan.HttpStatus)
        assertEquals(3, action("itv.get_genres")) // the first try and two retries
        assertTrue(StalkerSync.listFailureText(l.why).startsWith("Couldn't load the channel list"))
    }

    @Test fun `slow answers - a link in time, and a deadline when too slow`() {
        val s = session()
        s.signIn()
        ctl("slow_ms=1500")
        val t0 = clock.now()
        s.link("ffmpeg http://localhost/ch/1_", deadline())
        assertTrue(clock.now() - t0 >= 1_400)
        ctl("slow_ms=4000")
        val f = failsWith<StalkerFailure> { s.link("ffmpeg http://localhost/ch/1_", deadline(2_000)) }
        assertTrue("outcome: ${f.outcome.name}", f.outcome === Outcome.Deadline)
        val mapped = PortalLinks.outcomeOf(f.outcome)
        assertTrue(mapped is PortalLinks.Failure.Network && mapped.timeout)
        assertTrue("gave up by its deadline", clock.now() - t0 < 1_500 + 4_000 + 1_000)
        ctl("slow_ms=0")
    }

    @Test fun `a cancelled zap mints a link but never opens it`() {
        val s = session()
        val cs = channels(s)
        ctl("slow_ms=800")
        val links = PortalLinks { clock.now() }
        val portal = Portal(s)
        val opener = Opener()
        var caught: Throwable? = null
        val t = Thread {
            try {
                links.openPlaceholder(placeholderOf(cs, "1"), portal, opener)
            } catch (e: Throwable) {
                caught = e
            }
        }
        t.start()
        Thread.sleep(300)
        t.interrupt()
        t.join(5_000)
        assertTrue("cancelled: ${caught?.javaClass?.simpleName}", caught is java.io.InterruptedIOException)
        caught?.let { thrown += it }
        assertTrue(opener.opened.isEmpty())
        assertEquals(0, portal.open.get())
        val state = ctl("")
        assertFalse(state.getJSONObject("streams").getJSONObject("opened").has("live"))
        assertTrue("the link was minted, never opened", state.getJSONObject("keys").getInt("never_opened") >= 1)
    }

    @Test fun `gzip and 5000 channels with a 24 hour guide`() {
        ctl("gzip=1&channels=5000")
        val s = session()
        val t0 = clock.now()
        val cs = channels(s)
        val listMs = clock.now() - t0
        assertEquals(4999, cs.size)
        val refs = cs.filter { it.epgRef != null }.associate { it.id to it.epgRef!! }
        val now = System.currentTimeMillis()
        val t1 = clock.now()
        val stream = StalkerSync.epg(s, null)
        var count = 0
        stream.read(make) { input ->
            count = StalkerParser.epg(input, refs, now - 3_600_000, now + 24 * 3_600_000L, s.timeZone) { _, _ -> }
        }
        val epgMs = clock.now() - t1
        println("5000 channels: listed in $listMs ms; guide $count programmes from ${stream.bytes / 1024} KB in $epgMs ms")
        assertTrue("programmes: $count", count > 200_000)
        assertTrue(listMs < 30_000)
        assertTrue(epgMs < 120_000)
    }
}
