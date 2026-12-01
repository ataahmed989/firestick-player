package app.fireplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Multiview's pictures let go of their players one message at a time without losing track of what they own
 * (CORRECTIONS 1): the leases go back at once, but no new stream opens until every old one is released, each player
 * is released once, a view goes back to the board only after its player let go of it, and an open the viewer gave up
 * on meanwhile is dropped while the releases still finish.
 *
 * The harness mirrors MultiviewPlayer.retire/open (E1.6, E1.7), Multiview's retire/dropTile/closeAll/suspend/resume
 * (E1.10) and PlayerHost.openStream's waiting line, on the real [Retiring], [ConnectionBudget], [MultiviewLeases] and
 * [LiveSession]; streams are counted as the provider would (open until released).
 */
class MultiviewOwnershipTest {

    private val messages = ArrayList<Runnable>()
    private val retiring = Retiring { messages += it }
    private val budget = ConnectionBudget()
    private val leases = MultiviewLeases(budget)
    private val events = ArrayList<String>()
    private var streams = 0
    private var peak = 0

    private fun connected(what: String) {
        streams++
        peak = maxOf(peak, streams)
        events += "open $what"
    }

    private fun released(what: String) {
        streams--
        events += "release $what"
    }

    private fun drain() { while (messages.isNotEmpty()) messages.removeAt(0).run() }

    /** A player captured for release (MultiviewPlayer.Retired). */
    private inner class Retired(val channel: String) {
        var releases = 0
        fun letGo() { releases++; released(channel) }
    }

    /** A picture's player as E1.6/E1.7 have it: [open] waits for pending releases; [retire] hands its player over. */
    private inner class PicturePlayer {
        var playing: String? = null
        fun open(channel: String) {
            if (retiring.deferred(this, { true }) { open(channel) }) return
            connected(channel)
            playing = channel
        }
        fun retire(): Retired? {
            retiring.cancel(this)
            val c = playing ?: return null
            playing = null
            return Retired(c)
        }
    }

    /** A view on the board: held (never handed out) until its player is let go of, then given back. */
    private inner class View(val id: Int) {
        var held = false
        var given = 0
    }

    private inner class Tile(val id: Int, val channel: String) {
        val player = PicturePlayer()
        val view = View(id)
        var gone = false
        var limited = false
        val retired = ArrayList<Retired>()
    }

    /** Multiview as E1.10 has it. */
    private inner class Mv(val limit: Int) {
        val tiles = ArrayList<Tile>()
        var running = true
        var leaseDrops = 0

        fun add(id: Int, channel: String): Tile {
            val t = Tile(id, channel)
            tiles += t
            if (running) start(t)
            return t
        }

        fun start(t: Tile) {
            if (!leases.take(t.id, ACCOUNT, limit)) {
                t.limited = true
                return
            }
            t.limited = false
            t.player.open(t.channel)
        }

        fun retire(t: Tile, give: Boolean) {
            val r = t.player.retire()
            r?.let { t.retired += it }
            if (r == null && !give) return
            if (give) t.view.held = true
            retiring.add {
                r?.letGo()
                if (give) {
                    // Given back only once its player has let go of it.
                    assertTrue(r == null || r.releases == 1)
                    t.view.held = false
                    t.view.given++
                    events += "give ${t.id}"
                }
            }
        }

        fun dropTile(t: Tile) {
            if (t.gone) return
            t.gone = true
            retire(t, give = true)
            leases.drop(t.id)
            leaseDrops++
        }

        fun remove(t: Tile) {
            tiles.remove(t)
            dropTile(t)
        }

        fun closeAll() {
            for (t in tiles) dropTile(t)
            leases.dropAll()
            tiles.clear()
        }

        fun suspend() {
            running = false
            for (t in tiles) retire(t, give = false)
            leases.dropAll()
        }

        fun resume() {
            running = true
            for (t in tiles) start(t)
        }
    }

    /** The one live player's engine, with openStream's waiting line (E1.7). */
    private inner class FullScreen : LiveSession.Engine {
        lateinit var session: LiveSession
        var playing: String? = null
        val opened = ArrayList<String>()
        override fun open(source: LiveSession.Source) {
            if (retiring.deferred(this, { session.playingKey != null && session.source == source }) { open(source) }) return
            playing?.let { released(it) }
            connected(source.key)
            playing = source.key
            opened += source.key
        }
        override fun close() {
            retiring.cancel(this)
            playing?.let { released(it) }
            playing = null
        }
    }

    @Test fun closeThenImmediateReopen() {
        val mv = Mv(limit = 2)
        val old = listOf(mv.add(1, "a"), mv.add(2, "b"))
        assertEquals(2, streams)
        mv.closeAll()
        // The leases are back at once; the streams are still open until their releases run.
        assertEquals(2, budget.free(ACCOUNT, 2))
        mv.add(3, "c")
        mv.add(4, "d")
        assertTrue(leases.holds(3) && leases.holds(4))
        assertFalse(events.any { it == "open c" || it == "open d" })
        drain()
        assertEquals(listOf("open a", "open b", "release a", "give 1", "release b", "give 2", "open c", "open d"), events)
        assertTrue(peak <= 2)
        for (t in old) assertEquals(1, t.retired.single().releases)
        assertEquals(2, streams)
    }

    @Test fun suspendThenImmediateResume() {
        val mv = Mv(limit = 2)
        val tiles = listOf(mv.add(1, "a"), mv.add(2, "b"))
        mv.suspend()
        mv.resume()
        assertFalse(tiles.any { it.limited })
        assertEquals(2, streams)
        drain()
        assertEquals(listOf("open a", "open b", "release a", "release b", "open a", "open b"), events)
        assertTrue(peak <= 2)
        for (t in tiles) assertEquals(1, t.retired.single().releases)
        assertEquals(0, tiles.sumOf { it.view.given })
    }

    @Test fun suspendResumeSuspendThenResumeAfterTheDrain() {
        val mv = Mv(limit = 2)
        val tiles = listOf(mv.add(1, "a"), mv.add(2, "b"))
        mv.suspend()
        mv.resume()
        mv.suspend()
        drain()
        // The resume given up on opens nothing at the drain.
        assertEquals(0, streams)
        assertEquals(listOf("open a", "open b", "release a", "release b"), events)
        mv.resume()
        assertEquals(2, streams)
        assertFalse(tiles.any { it.limited })
        assertTrue(peak <= 2)
        for (t in tiles) assertEquals(1, t.retired.single().releases)
    }

    private fun closeToFullScreen(then: (LiveSession, LiveSession.Source) -> Unit): Pair<FullScreen, LiveSession> {
        val engine = FullScreen()
        val session = LiveSession(engine, budget)
        engine.session = session
        val mv = Mv(limit = 3)
        mv.add(1, "a")
        mv.add(2, "b")
        mv.add(3, "src")
        mv.closeAll()
        val src = LiveSession.Source("src", "u", ACCOUNT, 3)
        assertSame(LiveSession.Tune.Started, session.tune(src))
        then(session, src)
        assertTrue(engine.opened.isEmpty())
        assertEquals(3, streams)
        drain()
        assertTrue(peak <= 3)
        return engine to session
    }

    @Test fun closeToFullScreenOpensTheChannelOnceAfterTheLastRelease() {
        val (engine, _) = closeToFullScreen { _, _ -> }
        assertEquals(listOf("src"), engine.opened)
        assertEquals("open src", events.last())
        assertEquals(1, budget.inUse(ACCOUNT))
    }

    @Test fun closeToFullScreenThenAnotherChannelOpensOnlyThatOne() {
        val (engine, _) = closeToFullScreen { s, _ -> assertSame(LiveSession.Tune.Started, s.tune(LiveSession.Source("other", "u2", ACCOUNT, 3))) }
        assertEquals(listOf("other"), engine.opened)
        assertEquals(1, budget.inUse(ACCOUNT))
    }

    @Test fun closeToFullScreenThenStopOpensNothing() {
        val (engine, session) = closeToFullScreen { s, _ -> s.stop() }
        assertTrue(engine.opened.isEmpty())
        assertNull(session.source)
        assertEquals(0, budget.inUse(ACCOUNT))
        assertEquals(0, streams)
    }

    @Test fun repeatedCloseCalls() {
        val mv = Mv(limit = 3)
        val tiles = listOf(mv.add(1, "a"), mv.add(2, "b"), mv.add(3, "c"))
        mv.remove(tiles[0])
        mv.closeAll()
        mv.closeAll()
        mv.dropTile(tiles[1])
        assertEquals(3, messages.size)
        assertTrue(tiles.all { it.view.held && it.view.given == 0 })
        drain()
        for (t in tiles) {
            assertEquals(1, t.retired.single().releases)
            assertEquals(1, t.view.given)
            assertFalse(t.view.held)
            assertTrue(events.indexOf("release ${t.channel}") < events.indexOf("give ${t.id}"))
        }
        assertEquals(3, mv.leaseDrops)
        assertEquals(0, budget.inUse(ACCOUNT))
        assertEquals(0, streams)
    }

    private companion object {
        const val ACCOUNT = "pl"
    }
}
