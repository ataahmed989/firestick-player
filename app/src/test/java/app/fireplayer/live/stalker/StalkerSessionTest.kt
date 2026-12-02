package app.fireplayer.live.stalker

import app.fireplayer.live.StalkerExtra
import app.fireplayer.live.stalker.FakePortalHttp.Resp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class StalkerSessionTest {
    private val mac = "00:1A:79:12:34:56"
    private val endpoint = "http://portal.test/stalker_portal/server/load.php"
    private val cfg = StalkerProtocol.Config("http://portal.test/stalker_portal/c/", mac, timezone = "UTC")
    private val cmd = "ffrt http://localhost/ch/101_"
    private val link = "http://stream.portal.test:8000/live/101.ts?play_token=PLAYKEY1234567890"

    private val clock = FakeClock()
    private val http = FakePortalHttp().apply { portalAt = endpoint }
    private val thrown = CopyOnWriteArrayList<Throwable>()

    private fun session(c: StalkerProtocol.Config = cfg) = StalkerSession("p1", c, http, clock)

    private fun deadline(ms: Long = 8_000) = clock.now() + ms

    private inline fun <reified T : Throwable> failsWith(block: () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            thrown += t
            if (t is T) return t
            throw AssertionError("expected ${T::class.java.simpleName}, got $t", t)
        }
        fail("expected ${T::class.java.simpleName}")
        throw IllegalStateException()
    }

    private fun outcomeOf(block: () -> Unit): Outcome = failsWith<StalkerFailure>(block).outcome

    @After fun never() {
        assertEquals("logout is never called", 0, http.requests.count { it.action == "logout" })
        // Privacy: nothing our code throws names the MAC, a token, the host, the command or the link.
        for (t in thrown) {
            if (t !is StalkerFailure && t !is PortalCancelled) continue
            var e: Throwable? = t
            while (e != null) {
                val s = "${e.message} $e"
                for (secret in listOf(mac, "12:34", "tok", "TOKEN", "portal.test", "localhost", "ch/101", "PLAYKEY", "secret")) {
                    assertFalse("$secret in $s", s.contains(secret, ignoreCase = true))
                }
                e = e.cause
            }
        }
        Thread.interrupted()
    }

    // ---- Discovery ----

    @Test fun `discovery probes in order and keeps the first portal`() {
        http.portalAt = "http://portal.test/portal.php"
        val s = session()
        s.signIn()
        val probed = http.requests.filter { it.action == "handshake" }.map { it.endpoint }
        assertEquals(
            listOf("http://portal.test/stalker_portal/server/load.php", "http://portal.test/server/load.php", "http://portal.test/portal.php"),
            probed,
        )
        assertEquals("http://portal.test/portal.php", s.endpoint)
        assertEquals("http://portal.test", s.base)
        assertEquals("http://portal.test/c/", http.requests.last().headers["Referer"])
    }

    @Test fun `discovery stops on an unknown host`() {
        val e = UnknownHostException("portal.test")
        http.script("handshake", Resp.Fail(e))
        val got = failsWith<UnknownHostException> { session().signIn() }
        assertSame(e, got) // passes through unchanged for the update's wording
        assertEquals(1, http.count("handshake"))
    }

    @Test fun `no portal anywhere is NoEndpoint`() {
        http.portalAt = "http://elsewhere.test/load.php"
        assertSame(Outcome.NoEndpoint, outcomeOf { session().signIn() })
        assertEquals(3, http.count("handshake"))
    }

    @Test fun `timeouts everywhere are the network's failure`() {
        http.script("handshake", Resp.Fail(java.net.SocketTimeoutException("connect timed out")))
        failsWith<java.net.SocketTimeoutException> { session().signIn() }
        assertEquals(3, http.count("handshake"))
    }

    @Test fun `a server error where the portal lives is the server's failure, not no portal`() {
        // Its scripts are down: 502 where it lives, 404 at the addresses where it doesn't.
        http.portalAt = null
        http.script("handshake", Resp.Body("x", 404), Resp.Body("<html>bad gateway</html>", 502), Resp.Body("x", 404))
        val e = failsWith<app.fireplayer.live.SyncPlan.HttpStatus> { session().signIn() }
        assertEquals(502, e.code)
        assertEquals(3, http.count("handshake"))
    }

    @Test fun `a server error at sign-in in playback is unreachable, not a refusal`() {
        http.portalAt = null
        http.script("handshake", Resp.Body("x", 503))
        val o = outcomeOf { session().link(cmd, deadline()) }
        assertTrue("$o", o is Outcome.Unreachable)
    }

    @Test fun `answers that aren't a portal anywhere are still NoEndpoint`() {
        http.portalAt = null
        http.script("handshake", Resp.Body("x", 404), Resp.Fail(java.net.SocketTimeoutException()), Resp.Body("<html></html>"))
        assertSame(Outcome.NoEndpoint, outcomeOf { session().signIn() })
    }

    // ---- Sign-in ----

    @Test fun `handshake then profile with the bearer`() {
        val s = session()
        s.signIn()
        val hs = http.requests[0]
        assertEquals("handshake", hs.action)
        assertEquals("", hs.params["token"])
        assertFalse(hs.headers.containsKey("Authorization"))
        val pr = http.requests[1]
        assertEquals("get_profile", pr.action)
        assertEquals("tok1", pr.bearer)
        assertEquals("0", pr.params["auth_second_step"])
        assertTrue(pr.params.getValue("ver").contains("0x566"))
        assertTrue(s.signedIn)
        assertEquals(90, s.watchdogSeconds)
        assertFalse(s.forceLinkCheck)
    }

    @Test fun `status 1 is Blocked with a redacted message`() {
        http.profileBody = Fixtures.text("profile_blocked.json")
        val o = outcomeOf { session().signIn() } as Outcome.Blocked
        assertTrue(o.message.startsWith("Device conflict"))
        assertFalse(o.message.contains("12:34"))
        assertFalse(o.message.contains("portal.test"))
    }

    @Test fun `status 2 with a login signs in with it`() {
        http.script("get_profile", Resp.Body(Fixtures.text("profile_login.json")), Resp.Default)
        val s = session(cfg.copy(password = "pw", extra = StalkerExtra(login = "user1")))
        s.signIn()
        val auth = http.requests.single { it.action == "do_auth" }
        assertEquals("user1", auth.params["login"])
        assertEquals("pw", auth.params["password"])
        assertEquals("tok1", auth.bearer)
        val second = http.requests.filter { it.action == "get_profile" }
        assertEquals(listOf("0", "1"), second.map { it.params["auth_second_step"] })
        assertTrue(s.signedIn)
    }

    @Test fun `status 2 with a refused login`() {
        http.script("get_profile", Resp.Body(Fixtures.text("profile_login.json")))
        http.script("do_auth", Resp.Body("""{"js":false}"""))
        assertSame(Outcome.LoginRejected, outcomeOf { session(cfg.copy(extra = StalkerExtra(login = "u"))).signIn() })
    }

    @Test fun `status 2 without a login is LoginNeeded`() {
        http.profileBody = Fixtures.text("profile_login.json")
        assertSame(Outcome.LoginNeeded, outcomeOf { session().signIn() })
        assertEquals(0, http.count("do_auth"))
    }

    @Test fun `signIn on a signed-in session makes no request`() {
        val s = session()
        s.signIn()
        val n = http.requests.size
        s.signIn()
        s.signIn(sync = false, deadline = deadline())
        assertEquals(n, http.requests.size)
    }

    // ---- Calls and renewal ----

    @Test fun `link mints through create_link`() {
        val s = session()
        assertEquals(link, s.link(cmd, deadline()))
        val r = http.requests.last()
        assertEquals("create_link", r.action)
        assertEquals(cmd, r.params["cmd"])
        assertEquals("tok1", r.bearer)
    }

    @Test fun `a refused link carries the portal's reason`() {
        http.script("create_link", Resp.Body(Fixtures.text("create_link_limit.json")))
        val o = outcomeOf { session().link(cmd, deadline()) } as Outcome.Refused
        assertEquals("limit", o.code)
    }

    @Test fun `an expired token is renewed once and the call retried`() {
        val s = session()
        s.signIn()
        http.rotate()
        assertEquals(link, s.link(cmd, deadline()))
        assertEquals(2, http.count("handshake"))
        assertEquals(2, http.count("create_link"))
    }

    @Test fun `a second refusal in a row is AuthRejected`() {
        val s = session()
        s.signIn()
        http.script("create_link", Resp.Body(Fixtures.text("auth_failed.txt")))
        assertSame(Outcome.AuthRejected, outcomeOf { s.link(cmd, deadline()) })
        assertEquals(2, http.count("handshake"))
    }

    @Test fun `401 on an API call is an expired token`() {
        val s = session()
        s.signIn()
        http.script("create_link", Resp.Body("", code = 401), Resp.Default)
        assertEquals(link, s.link(cmd, deadline()))
        assertEquals(2, http.count("handshake"))
    }

    @Test fun `single flight - four callers on an expired token sign in once`() {
        val s = session()
        s.signIn()
        http.rotate()
        val pool = Executors.newFixedThreadPool(4)
        val go = CountDownLatch(1)
        val results = (1..4).map { pool.submit<String> { go.await(); s.link(cmd, clock.now() + 8_000) } }
        go.countDown()
        results.forEach { assertEquals(link, it.get(10, TimeUnit.SECONDS)) }
        pool.shutdown()
        assertEquals(2, http.count("handshake")) // the first sign-in and one renewal
    }

    @Test fun `cold start - two links at once make one handshake`() {
        http.script("handshake", Resp.Body("""{"js":{"token":"tokA"}}""", delayMs = 150))
        val s = session()
        val pool = Executors.newFixedThreadPool(2)
        val go = CountDownLatch(1)
        val results = (1..2).map { pool.submit<String> { go.await(); s.link(cmd, clock.now() + 8_000) } }
        go.countDown()
        results.forEach { assertEquals(link, it.get(10, TimeUnit.SECONDS)) }
        pool.shutdown()
        assertEquals(1, http.count("handshake"))
    }

    @Test fun `a caller whose time runs out while another signs in makes no request`() {
        http.script("handshake", Resp.Body("""{"js":{"token":"tokA"}}""", delayMs = 600))
        val s = session()
        val signer = Thread { s.signIn() }.apply { start() }
        while (http.count("handshake") == 0) Thread.sleep(5)
        assertSame(Outcome.Deadline, outcomeOf { s.link(cmd, clock.now() + 100) })
        assertEquals(0, http.count("create_link"))
        assertEquals(1, http.count("handshake"))
        signer.join()
    }

    @Test fun `a stale token after another renewal retries without signing in again`() {
        val s = session()
        s.signIn()
        http.rotate()
        http.script("create_link", Resp.Body(Fixtures.text("auth_failed.txt"), delayMs = 400), Resp.Default)
        val slow = Executors.newSingleThreadExecutor().submit<String> { s.link(cmd, clock.now() + 8_000) }
        while (http.count("create_link") == 0) Thread.sleep(5)
        assertEquals(link, s.link(cmd, deadline())) // renews
        assertEquals(link, slow.get(10, TimeUnit.SECONDS)) // its refusal was for the old token: just retries
        assertEquals(2, http.count("handshake"))
    }

    @Test fun `the limiter stops a fourth renewal within two minutes`() {
        val s = session()
        s.signIn()
        repeat(3) {
            http.rotate()
            assertEquals(link, s.link(cmd, deadline()))
        }
        assertEquals(4, http.count("handshake"))
        http.rotate()
        assertSame(Outcome.AuthRejected, outcomeOf { s.link(cmd, deadline()) })
        assertEquals(4, http.count("handshake"))
        clock.advance(StalkerSession.RENEW_WINDOW_MS)
        assertEquals(link, s.link(cmd, deadline()))
        assertEquals(5, http.count("handshake"))
    }

    // ---- Retries, deadlines, interrupts ----

    @Test fun `update calls retry a reset, a server error and an empty answer`() {
        val s = session()
        s.signIn()
        http.script("get_genres", Resp.Fail(SocketException("Connection reset")), Resp.Body("", code = 503), Resp.Default)
        assertEquals(2, s.genres().size)
        assertEquals(listOf(600L, 1_200L), clock.sleeps.filter { it == 600L || it == 1_200L })
        http.script("get_main_info", Resp.Body(""), Resp.Default)
        assertEquals(1_801_439_999_000L, s.expiry())
    }

    @Test fun `too many requests is retried and spaces later update calls`() {
        val s = session()
        s.signIn()
        http.script("get_genres", Resp.Body("", code = 429), Resp.Default)
        assertEquals(2, s.genres().size)
        assertEquals(listOf(600L), clock.sleeps.filter { it == 600L || it == 1_200L })
        clock.sleeps.clear()
        s.expiry()
        assertTrue(clock.sleeps.isNotEmpty() && clock.sleeps.all { it in 1..StalkerSession.PACE_MS })
    }

    @Test fun `update calls give up after two retries`() {
        val s = session()
        s.signIn()
        http.script("get_genres", Resp.Fail(SocketException("Connection reset")))
        failsWith<SocketException> { s.genres() }
        assertEquals(3, http.count("get_genres"))
    }

    @Test fun `after a reset, update calls are paced`() {
        val s = session()
        s.signIn()
        http.script("get_genres", Resp.Fail(SocketException("Connection reset")), Resp.Default)
        s.genres()
        clock.sleeps.clear()
        s.expiry()
        assertTrue(clock.sleeps.isNotEmpty() && clock.sleeps.all { it in 1..StalkerSession.PACE_MS })
    }

    @Test fun `playback calls never retry`() {
        val s = session()
        s.signIn()
        http.script("create_link", Resp.Fail(SocketException("Connection reset")))
        val o = outcomeOf { s.link(cmd, deadline()) } as Outcome.Unreachable
        assertEquals("SocketException", o.kind)
        assertEquals(1, http.count("create_link"))
        assertTrue(clock.sleeps.isEmpty())
    }

    @Test fun `an html answer to a link is unreachable, not a refusal`() {
        http.script("create_link", Resp.Body(Fixtures.text("html_502.html")))
        assertTrue(outcomeOf { session().link(cmd, deadline()) } is Outcome.Unreachable)
    }

    @Test fun `timeouts fit the deadline`() {
        val s = session()
        s.signIn()
        assertEquals(8_000, http.requests.last().connectMs)
        assertEquals(10_000, http.requests.last().readMs)
        s.link(cmd, deadline(8_000))
        assertEquals(4_000, http.requests.last().connectMs)
        assertEquals(5_000, http.requests.last().readMs)
        s.link(cmd, deadline(3_000))
        assertEquals(3_000, http.requests.last().connectMs)
        assertEquals(3_000, http.requests.last().readMs)
        val n = http.requests.size
        assertSame(Outcome.Deadline, outcomeOf { s.link(cmd, clock.now() - 1) })
        assertEquals(n, http.requests.size)
        s.allChannels().close()
        assertEquals(60_000, http.requests.last().readMs)
        s.epg().close()
        assertEquals(90_000, http.requests.last().readMs)
    }

    @Test fun `an interrupt cancels and leaves the flag set`() {
        val s = session()
        Thread.currentThread().interrupt()
        failsWith<InterruptedIOException> { s.link(cmd, deadline()) }
        assertTrue(Thread.currentThread().isInterrupted)
        failsWith<PortalCancelled> { s.signIn() }
        assertTrue(Thread.currentThread().isInterrupted)
        assertEquals(0, http.requests.size)
        Thread.interrupted()
    }

    @Test fun `an interrupt during a slow create_link gives no link`() {
        val s = session()
        s.signIn()
        http.script("create_link", Resp.Body(Fixtures.text("create_link_ok.json"), delayMs = 500))
        var got: Throwable? = null
        val t = Thread {
            try { s.link(cmd, clock.now() + 8_000) } catch (e: Throwable) { got = e }
        }
        t.start()
        while (http.count("create_link") == 0) Thread.sleep(5)
        t.interrupt()
        t.join(5_000)
        assertTrue("got $got", got is PortalCancelled)
        got?.let { thrown += it }
    }

    // ---- Streams and the keep-alive ----

    @Test fun `channels stream through the reader`() {
        val s = session()
        val stream = s.allChannels()
        val list = stream.read({ TreeJsonIn.of(it.readText()) }) { StalkerParser.channels(it, StalkerParser.ChannelRules("p1", s.base!!, setOf("1"))) }
        assertEquals(3, list!!.size)
        assertTrue(stream.bytes > 0)
    }

    @Test fun `a stream refused for the token is renewed once`() {
        val s = session()
        s.signIn()
        http.rotate()
        s.epg().read({ TreeJsonIn.of(it.readText()) }) { StalkerParser.epg(it, mapOf("101" to "x"), 0, Long.MAX_VALUE) { _, _ -> } }
        assertEquals(2, http.count("handshake"))
        assertEquals(2, http.count("get_epg_info"))
    }

    @Test fun `a stream that isn't JSON fails plainly`() {
        http.script("get_all_channels", Resp.Body(Fixtures.text("html_502.html")))
        val o = outcomeOf { session().allChannels() } as Outcome.PortalError
        assertEquals("not_json", o.code)
    }

    @Test fun `a stream with a byte order mark`() {
        http.script("get_all_channels", Resp.Body("﻿" + Fixtures.text("all_channels_bare.json")))
        val n = session().allChannels().read({ TreeJsonIn.of(it.readText()) }) { StalkerParser.channels(it, StalkerParser.ChannelRules("p1", "http://b", emptySet()))!!.size }
        assertEquals(2, n)
    }

    @Test fun `ping never signs in, and a refused ping drops the token`() {
        val s = session()
        assertFalse(s.ping(true, deadline()))
        assertEquals(0, http.requests.size)
        s.signIn()
        assertTrue(s.ping(true, deadline()))
        assertEquals("1", http.requests.last().params["init"])
        http.rotate()
        assertFalse(s.ping(false, deadline()))
        assertFalse(s.signedIn)
        assertEquals(link, s.link(cmd, deadline()))
    }
}
