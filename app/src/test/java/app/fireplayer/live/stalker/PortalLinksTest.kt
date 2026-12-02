package app.fireplayer.live.stalker

import app.fireplayer.playback.LiveRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

/** T4: the pure policy behind PortalLinkDataSource (opens, the HLS reload table, failures, the keep-alive). */
class PortalLinksTest {
    private var t = 1_000_000L
    private val links = PortalLinks { t }
    private val portal = FakePortal()
    private val opener = FakeOpener()

    private val tsCmd = "ffrt http://localhost/ch/101_"
    private val hlsCmd = "ffmpeg http://localhost/ch/202_"
    private val directCmd = "ffmpeg http://cdn.portal.test/live/303.m3u8"

    private fun ph(ext: String, needsLink: Boolean, cmd: String, id: String = "101") =
        StalkerProtocol.Placeholder("p1", id, ext, needsLink, cmd)

    class Coded(val code: Int) : IOException("code")

    class FakePortal : PortalLinks.Portal {
        val minted = ArrayList<String>()
        val next = ArrayDeque<Any>()
        var force = false
        var opens = 0
        var closes = 0

        override fun link(playlistId: String, cmd: String, deadline: Long): String {
            minted += cmd
            return when (val n = next.removeFirstOrNull() ?: error("no link scripted")) {
                is Throwable -> throw n
                else -> n as String
            }
        }

        val forceAsked = ArrayList<Long>()
        override fun forceLinkCheck(playlistId: String, deadline: Long): Boolean {
            forceAsked += deadline
            return force
        }
        override fun noteOpen(playlistId: String) { opens++ }
        override fun noteClose(playlistId: String) { closes++ }
    }

    class FakeOpener : PortalLinks.Opener {
        val opened = ArrayList<String>()
        /** uri → redirect target (String), or a failure (Throwable). */
        val script = HashMap<String, Any>()

        override fun open(uri: String): String {
            opened += uri
            return when (val s = script[uri]) {
                null -> uri
                is Throwable -> throw s
                else -> s as String
            }
        }

        override fun codeOf(e: IOException): Int = (e as? Coded)?.code ?: 0
    }

    private inline fun <reified T : Throwable> failsWith(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("expected ${T::class.java.simpleName}, got $e", e)
        }
        fail("expected ${T::class.java.simpleName}")
        throw IllegalStateException()
    }

    // ---- Opens ----------------------------------------------------------------------------------------------------

    @Test fun tsMintsAtEveryPlaceholderOpen() {
        portal.next += "http://s.portal.test/live/101.ts?key=A"
        portal.next += "http://s.portal.test/live/101.ts?key=B"
        val a = links.openPlaceholder(ph("ts", true, tsCmd), portal, opener)
        val b = links.openPlaceholder(ph("ts", true, tsCmd), portal, opener)
        assertEquals(listOf(tsCmd, tsCmd), portal.minted)
        assertEquals("http://s.portal.test/live/101.ts?key=A", a.uri)
        assertEquals("http://s.portal.test/live/101.ts?key=B", b.uri)
        assertEquals("p1", a.noted)
        assertEquals(2, portal.opens)
        // A TS link is never a reload entry.
        assertEquals(0 to 0, links.sizes())
    }

    @Test fun directNeverMints() {
        val o = links.openPlaceholder(ph("ts", false, "ffmpeg http://cdn.portal.test/live/1.ts"), portal, opener)
        assertTrue(portal.minted.isEmpty())
        assertEquals(listOf("http://cdn.portal.test/live/1.ts"), opener.opened)
        assertEquals("http://cdn.portal.test/live/1.ts", o.uri)
    }

    @Test fun forceLinkCheckMintsDirectChannels() {
        portal.force = true
        portal.next += "http://s.portal.test/live/1.ts?key=A"
        links.openPlaceholder(ph("ts", false, "ffmpeg http://cdn.portal.test/live/1.ts"), portal, opener)
        assertEquals(1, portal.minted.size)
        assertEquals(listOf("http://s.portal.test/live/1.ts?key=A"), opener.opened)
    }

    @Test fun hlsPlaceholderAlwaysMintsAndRecordsThePostRedirectUri() {
        portal.next += "http://lb.portal.test/live/202.m3u8?key=A"
        portal.next += "http://lb.portal.test/live/202.m3u8?key=B"
        opener.script["http://lb.portal.test/live/202.m3u8?key=A"] = "http://edge1.portal.test/hls/202/index.m3u8?s=1"
        val o = links.openPlaceholder(ph("m3u8", true, hlsCmd, "202"), portal, opener)
        assertEquals("http://edge1.portal.test/hls/202/index.m3u8?s=1", o.uri)
        val e = links.entry(o.uri)
        assertNotNull(e)
        assertEquals("http://edge1.portal.test/hls/202/index.m3u8?s=1", e!!.current)
        assertEquals(hlsCmd, e.cmd)
        // Its host now carries the MAG agent; the redirecting balancer's host isn't asked again.
        assertTrue(links.route("http://edge1.portal.test/hls/202/seg1.ts") is PortalLinks.Route.Host)
        // Opened again (a reconnect): minted again.
        links.openPlaceholder(ph("m3u8", true, hlsCmd, "202"), portal, opener)
        assertEquals(2, portal.minted.size)
    }

    @Test fun cancelAfterMintingNeverOpensTheStream() {
        portal.next += "http://s.portal.test/live/101.ts?key=A"
        Thread.currentThread().interrupt()
        try {
            failsWith<PortalCancelled> { links.openPlaceholder(ph("ts", true, tsCmd), portal, opener) }
            assertTrue(opener.opened.isEmpty())
        } finally {
            Thread.interrupted()
        }
        assertEquals(portal.opens, portal.closes)
    }

    // ---- HLS reload table -----------------------------------------------------------------------------------------

    private fun startHls(link: String = "http://edge.portal.test/hls/202.m3u8?key=A"): String {
        portal.next += link
        return links.openPlaceholder(ph("m3u8", true, hlsCmd, "202"), portal, opener).uri
    }

    private fun reload(key: String): PortalLinks.Opened {
        val r = links.route(key)
        assertTrue("$r is a reload", r is PortalLinks.Route.Reload)
        return links.openReload((r as PortalLinks.Route.Reload).link, portal, opener)
    }

    @Test fun reloadOpensCurrentWithoutMinting() {
        val key = startHls()
        opener.opened.clear()
        val o = reload(key)
        assertEquals(listOf(key), opener.opened)
        assertEquals(key, o.uri)
        assertEquals(1, portal.minted.size)
    }

    @Test fun refusedReloadMintsOnceAndReplacesCurrent() {
        val key = startHls()
        t += 60_000
        opener.script[key] = Coded(403)
        portal.next += "http://edge.portal.test/hls/202.m3u8?key=B"
        opener.opened.clear()
        val o = reload(key)
        assertEquals(2, portal.minted.size)
        assertEquals(listOf(key, "http://edge.portal.test/hls/202.m3u8?key=B"), opener.opened)
        assertEquals("http://edge.portal.test/hls/202.m3u8?key=B", o.uri)
        assertEquals("http://edge.portal.test/hls/202.m3u8?key=B", links.entry(key)!!.current)
        assertFalse("an old link refused: no mint at every reload", links.entry(key)!!.mintEachTime)
        // The next reload (still under the first key) opens the new link, and reports it as opened.
        opener.opened.clear()
        val next = reload(key)
        assertEquals(listOf("http://edge.portal.test/hls/202.m3u8?key=B"), opener.opened)
        assertEquals("http://edge.portal.test/hls/202.m3u8?key=B", next.uri)
        assertEquals(2, portal.minted.size)
        assertEquals(portal.opens, portal.closes + 3)
    }

    @Test fun shortLivedLinksMintUpFrontFromThenOn() {
        val key = startHls()
        t += 5_000
        opener.script[key] = Coded(410)
        portal.next += "http://edge.portal.test/hls/202.m3u8?key=B"
        reload(key)
        assertTrue(links.entry(key)!!.mintEachTime)
        // Later reloads: a fresh link first, no failed request.
        opener.script["http://edge.portal.test/hls/202.m3u8?key=B"] = Coded(403)
        portal.next += "http://edge.portal.test/hls/202.m3u8?key=C"
        opener.opened.clear()
        val o = reload(key)
        assertEquals(listOf("http://edge.portal.test/hls/202.m3u8?key=C"), opener.opened)
        assertEquals("http://edge.portal.test/hls/202.m3u8?key=C", o.uri)
        assertEquals(3, portal.minted.size)
    }

    @Test fun aJustMintedLinkThatFailsPropagatesWithoutASecondMint() {
        val key = startHls()
        t += 60_000
        opener.script[key] = Coded(403)
        portal.next += "http://edge.portal.test/hls/202.m3u8?key=B"
        opener.script["http://edge.portal.test/hls/202.m3u8?key=B"] = Coded(403)
        val e = failsWith<Coded> { reload(key) }
        assertEquals(403, e.code)
        assertEquals(2, portal.minted.size)
        assertEquals("a failed open balances its own note", portal.opens, portal.closes + 1)
    }

    @Test fun otherReloadFailuresPropagateWithoutMinting() {
        val key = startHls()
        opener.script[key] = ConnectException()
        failsWith<ConnectException> { reload(key) }
        opener.script[key] = Coded(500)
        failsWith<Coded> { reload(key) }
        assertEquals(1, portal.minted.size)
    }

    @Test fun hostsAndPlain() {
        startHls()
        val seg = links.route("http://edge.portal.test/hls/202/seg9.ts")
        assertTrue(seg is PortalLinks.Route.Host)
        assertEquals("p1", (seg as PortalLinks.Route.Host).playlistId)
        assertTrue(links.route("http://EDGE.portal.test/hls/v1/index.m3u8") is PortalLinks.Route.Host)
        // Another directory, another port or another host: not the portal stream's.
        assertTrue(links.route("http://edge.portal.test:8080/hls/other.m3u8") === PortalLinks.Route.Plain)
        assertTrue(links.route("http://edge.portal.test/live/u/p/1.ts") === PortalLinks.Route.Plain)
        assertTrue(links.route("http://xtream.example/live/u/p/1.ts") === PortalLinks.Route.Plain)
        val o = links.openHost("http://edge.portal.test/hls/202/seg9.ts", "p1", portal, opener)
        assertNull("a segment holds no keep-alive note", o.noted)
        assertEquals(1, portal.minted.size)
    }

    @Test fun anXtreamLineOnThePortalsOwnPanelStaysPlain() {
        // XUI-style panel: the portal and the Xtream line share host and port.
        startHls("http://panel.test:8080/play/live.php?mac=x&stream=202&extension=m3u8")
        opener.script.clear()
        assertTrue(links.route("http://panel.test:8080/play/seg-1.ts") is PortalLinks.Route.Host)
        assertTrue(links.route("http://panel.test:8080/live/u/p/1.ts") === PortalLinks.Route.Plain)
        assertTrue(links.route("http://panel.test:8080/live/u/p/1.m3u8") === PortalLinks.Route.Plain)
        assertTrue(links.route("http://panel.test:8080/hls/tok/u/p/1/seg.ts") === PortalLinks.Route.Plain)
        // Plain requests don't keep the portal's directory alive.
        t += 20 * 60_000
        links.route("http://panel.test:8080/live/u/p/1.ts")
        t += 11 * 60_000
        assertEquals(0 to 0, links.sizes())
    }

    @Test fun variantReloadsHoldTheKeepAliveNote() {
        startHls("http://edge.portal.test/hls/202/index.m3u8?key=A")
        val r = links.route("http://edge.portal.test/hls/202/tracks-v1/mono.m3u8?key=A") as PortalLinks.Route.Host
        val o = links.openHost("http://edge.portal.test/hls/202/tracks-v1/mono.m3u8?key=A", r.playlistId, portal, opener)
        assertEquals("p1", o.noted)
        assertEquals(2, portal.opens) // the placeholder's and the variant's
        opener.script["http://edge.portal.test/hls/202/tracks-v1/mono.m3u8?key=A"] = Coded(403)
        failsWith<Coded> { links.openHost("http://edge.portal.test/hls/202/tracks-v1/mono.m3u8?key=A", "p1", portal, opener) }
        assertEquals("a failed variant open balances its own note", 3, portal.opens)
        assertEquals(1, portal.closes)
    }

    @Test fun directHlsVariantsKeepTheKeepAliveGoing() {
        val counting = object : PortalLinks.Portal by portal {
            override fun noteOpen(playlistId: String) = keep.noteOpen(playlistId)
            override fun noteClose(playlistId: String) = keep.noteClose(playlistId)
        }
        val start = t
        val o = links.openPlaceholder(ph("m3u8", false, directCmd, "303"), counting, opener)
        counting.noteClose(o.noted!!)
        var at = start
        while (at < start + 120_000) {
            at += 6_000
            advance(at)
            val r = links.route("http://cdn.portal.test/live/303.m3u8") as PortalLinks.Route.Host
            val reload = links.openHost("http://cdn.portal.test/live/303.m3u8", r.playlistId, counting, opener)
            advance(at + 200)
            counting.noteClose(reload.noted!!)
        }
        assertEquals("pings go on while the direct HLS channel plays", 4, pings.size)
    }

    @Test fun refusedDirectChannelGetsOneFreshLink() {
        opener.script["http://cdn.portal.test/live/1.ts"] = Coded(403)
        portal.next += "http://s.portal.test/live/1.ts?key=A"
        val o = links.openPlaceholder(ph("ts", false, "ffmpeg http://cdn.portal.test/live/1.ts"), portal, opener)
        assertEquals("http://s.portal.test/live/1.ts?key=A", o.uri)
        assertEquals(listOf("http://cdn.portal.test/live/1.ts", "http://s.portal.test/live/1.ts?key=A"), opener.opened)
        assertEquals(1, portal.minted.size)
        assertEquals(listOf(t + PortalLinks.DEADLINE_MS), portal.forceAsked)
    }

    @Test fun refusedDirectHlsChannelWithAFreshLinkIsAReloadEntry() {
        opener.script["http://cdn.portal.test/live/303.m3u8"] = Coded(404)
        portal.next += "http://s.portal.test/live/303.m3u8?key=A"
        val o = links.openPlaceholder(ph("m3u8", false, directCmd, "303"), portal, opener)
        assertNotNull(links.entry(o.uri))
    }

    @Test fun refusedDirectChannelKeepsItsOwnRefusalWhenThePortalGivesNoLink() {
        opener.script["http://cdn.portal.test/live/1.ts"] = Coded(403)
        portal.next += StalkerFailure(Outcome.Unreachable("ConnectException"))
        val e = failsWith<Coded> { links.openPlaceholder(ph("ts", false, "ffmpeg http://cdn.portal.test/live/1.ts"), portal, opener) }
        assertEquals(403, e.code)
        assertEquals(portal.opens, portal.closes)
        // Other failures, and a minted link's refusal, never mint (again).
        opener.script["http://cdn.portal.test/live/1.ts"] = Coded(500)
        failsWith<Coded> { links.openPlaceholder(ph("ts", false, "ffmpeg http://cdn.portal.test/live/1.ts"), portal, opener) }
        opener.script["http://cdn.portal.test/live/1.ts"] = ConnectException()
        failsWith<ConnectException> { links.openPlaceholder(ph("ts", false, "ffmpeg http://cdn.portal.test/live/1.ts"), portal, opener) }
        assertEquals(1, portal.minted.size)
    }

    @Test fun dirOf() {
        assertEquals("http://edge.portal.test:8080/hls/k/", PortalLinks.dirOf("HTTP://Edge.Portal.Test:8080/hls/k/index.m3u8?t=1#x"))
        assertEquals("http://edge.portal.test/", PortalLinks.dirOf("http://edge.portal.test"))
        assertEquals("http://edge.portal.test/", PortalLinks.dirOf("http://edge.portal.test?x=a/b"))
        assertEquals("http://edge.portal.test/play/", PortalLinks.dirOf("http://edge.portal.test/play/live.php?s=a/b.m3u8"))
        assertNull(PortalLinks.dirOf("edge.portal.test/x"))
        assertTrue(PortalLinks.isPlaylist("http://e/a/mono.m3u8?token=x.ts"))
        assertFalse(PortalLinks.isPlaylist("http://e/a/seg.ts?p=x.m3u8"))
    }

    @Test fun emptyTableIsPlain() {
        assertTrue(links.route("http://edge.portal.test/hls/202.m3u8?key=A") === PortalLinks.Route.Plain)
        assertTrue(links.route("not a url") === PortalLinks.Route.Plain)
    }

    @Test fun boundedAndForgotten() {
        for (i in 0 until 20) {
            portal.next += "http://edge$i.portal.test/hls/$i.m3u8?key=A"
            links.openPlaceholder(ph("m3u8", true, hlsCmd, "$i"), portal, opener)
            t += 1_000
        }
        assertEquals(16 to 16, links.sizes())
        assertNull("the oldest went first", links.entry("http://edge0.portal.test/hls/0.m3u8?key=A"))
        assertTrue(links.route("http://edge0.portal.test/x.ts") === PortalLinks.Route.Plain)
        assertNotNull(links.entry("http://edge19.portal.test/hls/19.m3u8?key=A"))
        // Keep one in use; the rest go after 30 minutes unused.
        t += 20 * 60_000
        assertTrue(links.route("http://edge19.portal.test/hls/19.m3u8?key=A") is PortalLinks.Route.Reload)
        t += 11 * 60_000
        assertEquals(1 to 1, links.sizes())
        t += 30 * 60_000
        assertEquals(0 to 0, links.sizes())
        assertTrue(links.route("http://edge19.portal.test/hls/19.m3u8?key=A") === PortalLinks.Route.Plain)
    }

    @Test fun directHlsAddsItsHostButNoEntry() {
        val o = links.openPlaceholder(ph("m3u8", false, directCmd, "303"), portal, opener)
        assertEquals("http://cdn.portal.test/live/303.m3u8", o.uri)
        assertEquals(0 to 1, links.sizes())
        assertTrue(links.route("http://cdn.portal.test/live/303.m3u8") is PortalLinks.Route.Host)
        assertTrue(portal.minted.isEmpty())
    }

    @Test fun hostOf() {
        assertEquals("edge.portal.test", PortalLinks.hostOf("http://user:pw@Edge.Portal.Test:8000/a?b"))
        assertEquals("edge.portal.test", PortalLinks.hostOf("https://edge.portal.test"))
        assertEquals("", PortalLinks.hostOf("edge.portal.test/x"))
    }

    // ---- Failures -------------------------------------------------------------------------------------------------

    private fun code(o: Outcome): Int = (PortalLinks.outcomeOf(o) as PortalLinks.Failure.Refusal).code

    @Test fun outcomesMapOntoTheRefusalRules() {
        assertEquals(403, code(Outcome.Refused("limit")))
        assertEquals(403, code(Outcome.Refused("access_denied")))
        assertEquals(403, code(Outcome.Blocked("")))
        assertEquals(404, code(Outcome.Refused("nothing_to_play")))
        assertEquals(404, code(Outcome.Refused("link_fault")))
        assertEquals(404, code(Outcome.Refused("other")))
        assertEquals(401, code(Outcome.AuthRejected))
        assertEquals(401, code(Outcome.LoginNeeded))
        for (c in listOf(401, 403, 404)) assertTrue(LiveRefusal.refuses(c))

        val unreachable = PortalLinks.outcomeOf(Outcome.Unreachable("SocketTimeoutException")) as PortalLinks.Failure.Network
        assertEquals("SocketTimeoutException", unreachable.kind)
        assertFalse(unreachable.timeout)
        val html = PortalLinks.outcomeOf(Outcome.PortalError("not_json")) as PortalLinks.Failure.Network
        assertFalse(html.timeout)
        val late = PortalLinks.outcomeOf(Outcome.Deadline) as PortalLinks.Failure.Network
        assertTrue(late.timeout)
    }

    @Test fun failedOpensBalanceTheirNote() {
        portal.next += StalkerFailure(Outcome.Refused("limit"))
        failsWith<StalkerFailure> { links.openPlaceholder(ph("ts", true, tsCmd), portal, opener) }
        portal.next += "http://s.portal.test/live/101.ts?key=A"
        opener.script["http://s.portal.test/live/101.ts?key=A"] = Coded(403)
        failsWith<Coded> { links.openPlaceholder(ph("ts", true, tsCmd), portal, opener) }
        assertEquals(2, portal.opens)
        assertEquals(2, portal.closes)
    }

    // ---- Keep-alive -----------------------------------------------------------------------------------------------

    private class Timer {
        val tasks = ArrayList<Pair<Long, () -> Unit>>()
        fun schedule(at: Long, task: () -> Unit) { tasks += at to task }
    }

    private val timer = Timer()
    private val pings = ArrayList<Boolean>()
    private val keep = PortalKeepAlive(
        now = { t },
        schedule = { delay, task -> timer.schedule(t + delay, task) },
        intervalMs = { 30_000L },
        ping = { _, first -> pings += first; true },
    )

    /** Moves the clock to [until], running each due task in order. */
    private fun advance(until: Long) {
        while (true) {
            val next = timer.tasks.minByOrNull { it.first } ?: break
            if (next.first > until) break
            timer.tasks.remove(next)
            t = next.first
            next.second()
        }
        t = until
    }

    @Test fun keepAliveSchedulesOnTheFirstOpenOnly() {
        assertTrue(timer.tasks.isEmpty())
        keep.noteOpen("p1")
        keep.noteOpen("p1")
        assertEquals(1, timer.tasks.size)
        assertEquals(t + 30_000, timer.tasks[0].first)
        assertTrue(keep.pending("p1"))
        assertEquals(2, keep.openCount("p1"))
    }

    @Test fun keepAlivePingsWhileOpen() {
        keep.noteOpen("p1")
        advance(t + 95_000)
        assertEquals(listOf(true, false, false), pings)
    }

    @Test fun keepAliveStopsAfterTheLastCloseWithNoRequest() {
        keep.noteOpen("p1")
        advance(t + 30_000)
        assertEquals(1, pings.size)
        keep.noteClose("p1")
        advance(t + 30_000)
        assertEquals("15 s after the last close: no request", 1, pings.size)
        assertFalse(keep.pending("p1"))
        assertTrue(timer.tasks.isEmpty())
        // A new open starts it again.
        keep.noteOpen("p1")
        assertTrue(keep.pending("p1"))
    }

    @Test fun reloadsEverySixSecondsKeepItAlive() {
        val start = t
        keep.noteOpen("p1")
        keep.noteClose("p1")
        var at = start
        while (at < start + 120_000) {
            at += 6_000
            advance(at)
            keep.noteOpen("p1")
            advance(at + 200)
            keep.noteClose("p1")
        }
        assertEquals(4, pings.size)
        assertTrue(keep.pending("p1"))
        assertEquals(0, keep.openCount("p1"))
    }

    @Test fun keepAliveFailuresNeverStopIt() {
        var n = 0
        val failing = PortalKeepAlive({ t }, { delay, task -> timer.schedule(t + delay, task) }, { 30_000L }) { _, first ->
            pings += first
            if (n++ == 0) throw IOException("x") else true
        }
        failing.noteOpen("p1")
        advance(t + 65_000)
        assertEquals("a failed first ping is still a first one next time", listOf(true, true), pings)
    }

    @Test fun keepAliveBalancesThroughTheLinks() {
        val counting = object : PortalLinks.Portal by portal {
            override fun noteOpen(playlistId: String) = keep.noteOpen(playlistId)
            override fun noteClose(playlistId: String) = keep.noteClose(playlistId)
        }
        portal.next += StalkerFailure(Outcome.Unreachable("ConnectException"))
        failsWith<StalkerFailure> { links.openPlaceholder(ph("ts", true, tsCmd), counting, opener) }
        assertEquals(0, keep.openCount("p1"))
        portal.next += "http://s.portal.test/live/101.ts?key=A"
        val o = links.openPlaceholder(ph("ts", true, tsCmd), counting, opener)
        assertEquals(1, keep.openCount("p1"))
        assertEquals("p1", o.noted)
        counting.noteClose(o.noted!!)
        assertEquals(0, keep.openCount("p1"))
    }
}
