package app.fireplayer.sports.ui

import app.fireplayer.sports.Boards
import app.fireplayer.sports.Game
import app.fireplayer.sports.HomeSports
import app.fireplayer.sports.League
import app.fireplayer.sports.SportsChoice
import app.fireplayer.sports.SportsFeed
import app.fireplayer.vod.data.Dates
import app.fireplayer.vod.data.JsonCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.nio.file.Files
import java.util.concurrent.Executor

/** Home's row of games: when the feed is asked and when it isn't, what shows meanwhile, and a viewer on the row. */
class HomeGamesTest {

    private var now = Dates.parse("2026-12-31T23:00Z")!!
    private val dir = Files.createTempDirectory("home").toFile()

    // ---- A feed whose answers are made here ----
    private val asked = ArrayList<String>()
    private var events = emptyList<String>()
    private var down = false
    private var cut = 0
    private val background = ArrayDeque<Runnable>()
    /** Nothing comes from the feed for now. */
    private var slow = false
    private var feedWait: Pair<Long, Runnable>? = null

    private val source = object : SportsFeed.Source {
        override fun <T> get(url: String, read: (Reader) -> T): T {
            asked += url
            if (down) throw IOException("down")
            return read(StringReader("""{"leagues":[{"calendarIsWhitelist":true,"calendar":["2026-12-31T08:00Z"]}],"day":{"date":"2026-12-31"},"events":[${if ("dates=" in url) "" else events.joinToString(",")}]}"""))
        }
        override fun cancel() { cut++ }
    }
    private val timer = object : SportsFeed.Timer {
        override fun start(delayMs: Long, run: Runnable) { feedWait = now + delayMs to run }
        override fun stop() { feedWait = null }
    }

    private fun event(id: String, date: String, state: String = "pre", score: Int = 0) =
        """{"id":"$id","date":"$date","competitions":[{"competitors":[{"homeAway":"home","score":"$score","team":{"id":"1","displayName":"Home Team"}},{"homeAway":"away","score":"0","team":{"id":"2","displayName":"Away Team"}}]}],"status":{"type":{"name":"X","state":"$state","shortDetail":"d"}}}"""

    private inner class Sports : HomeSports {
        override var choice = SportsChoice(leagues = setOf(League.NBA))
        override val feed = SportsFeed(source, JsonCache(dir) { now }, { background += it }, Executor { it.run() }, timer, { now }, { Boards.NEW_YORK })
        var calm = false
        override fun calm(on: Boolean) { calm = on }
        override fun kept(told: (List<Game>) -> Unit) { background += Runnable { told(store) } }
        override fun keep(games: List<Game>) { store = games; keeps++ }
    }

    private var store = emptyList<Game>()
    private var keeps = 0
    private var sports: Sports? = Sports()

    // ---- The page ----
    private val waits = LinkedHashMap<Runnable, Long>()
    private var row: RowModel? = null
    private var shows = 0
    private var inside = false
    /** On the first card, with nothing pressed there. */
    private var atStart = false
    private var busy = false

    private val home = HomeGames(
        object : HomeGames.Host {
            override fun busy() = busy
            override fun inside(first: Boolean) = inside && !(first && atStart)
            override fun show(row: RowModel, now: Long) { this@HomeGamesTest.row = row; shows++ }
        },
        { sports?.takeIf { it.choice.homeNeeds.isNotEmpty() } },
        object : HomeGames.Waits {
            override fun start(ms: Long, run: Runnable) { waits[run] = now + ms }
            override fun stop(run: Runnable) { waits.remove(run) }
        },
        { background += it }, Executor { it.run() }, { now }, { Boards.NEW_YORK },
    )

    @After
    fun clean() { dir.deleteRecursively() }

    private fun settle() { while (background.isNotEmpty() && !slow) background.removeFirst().run() }

    /** [ms] go by, and what's due in them happens. */
    private fun pass(ms: Long) {
        val end = now + ms
        while (true) {
            settle()
            val mine = waits.entries.minByOrNull { it.value }
            val at = minOf(mine?.value ?: Long.MAX_VALUE, feedWait?.first ?: Long.MAX_VALUE)
            if (at > end) break
            now = maxOf(now, at)
            if (mine != null && mine.value == at) {
                waits.remove(mine.key)
                mine.key.run()
            } else feedWait!!.second.also { feedWait = null }.run()
        }
        now = end
    }

    private val games: List<String> get() = row!!.items.map { (it as Item.OfGame).game.id }

    private fun open() {
        home.load()
        settle()
        home.start(beside = false)
    }

    @Test
    fun asksOnceAMomentAfterThePageShowsAndNoMoreWhileTheRowIsOutOfSight() {
        events = listOf(event("on", "2026-12-31T22:00Z", "in", 7), event("soon", "2027-01-01T01:00Z"))
        open()
        // Nothing kept, nothing known: answered at once, without the row.
        assertEquals(emptyList<Item>(), row!!.items)
        pass(2_400)
        assertEquals(emptyList<String>(), asked)
        pass(1_000)
        assertEquals(listOf("on", "soon"), games)
        assertEquals("Live & Upcoming", row!!.title)
        val first = asked.size
        assertTrue(first in 1..4)
        // A game is on, but nobody looks at it: no timer, no question.
        pass(30 * 60_000L)
        assertEquals(first, asked.size)
        assertNull(feedWait)
        assertTrue(waits.isEmpty())
        // The viewer moves on the page: asked once more, not with every step.
        home.moved()
        home.moved()
        pass(1_000)
        assertTrue(asked.size > first)
        val second = asked.size
        home.moved()
        pass(60_000)
        assertEquals(second, asked.size)
    }

    @Test
    fun inSightItsGamesAreKeptAsTheyAre() {
        events = listOf(event("on", "2026-12-31T22:00Z", "in", 7))
        open()
        home.near(true)
        // The page's own rows and pictures still come first.
        assertEquals(emptyList<String>(), asked)
        pass(3_000)
        events = listOf(event("on", "2026-12-31T22:00Z", "in", 9))
        pass(61_000)
        assertEquals("9", (row!!.items[0] as Item.OfGame).game.home.score)
        home.near(false)
        val then = asked.size
        pass(20 * 60_000L)
        assertEquals(then, asked.size)
        home.near(true)
        settle()
        assertTrue(asked.size > then)
    }

    @Test
    fun withThePageOutOfFrontNothingIsReadOrWaitedFor() {
        events = listOf(event("on", "2026-12-31T22:00Z", "in", 7))
        open()
        home.stop()
        pass(60_000)
        assertEquals(emptyList<String>(), asked)
        home.start(beside = true)
        home.near(true)
        pass(3_000)
        assertTrue(sports!!.calm)
        val then = asked.size
        assertTrue(then > 0)
        home.stop()
        assertFalse(sports!!.calm)
        assertNull(feedWait)
        assertTrue(waits.isEmpty())
        assertNull(sports!!.feed.listener)
        pass(60 * 60_000L)
        assertEquals(then, asked.size)
        // Not started again by what the page still tells it.
        home.near(true)
        home.moved()
        home.beside(true)
        pass(10_000)
        assertEquals(then, asked.size)
    }

    @Test
    fun nothingChosenNothingMade() {
        sports = null
        open()
        assertEquals(emptyList<Item>(), row!!.items)
        assertTrue(waits.isEmpty())
        home.near(true)
        home.moved()
        pass(60_000)
        assertEquals(emptyList<String>(), asked)
        home.stop()
        // Chosen meanwhile, on the Sports page: there as the viewer comes back.
        events = listOf(event("soon", "2027-01-01T01:00Z"))
        sports = Sports()
        home.start(beside = false)
        pass(3_000)
        assertEquals(listOf("soon"), games)
        home.stop()
        // And gone when all is taken away again.
        sports!!.choice = SportsChoice()
        home.start(beside = false)
        assertEquals(emptyList<Item>(), row!!.items)
        assertTrue(waits.isEmpty())
    }

    @Test
    fun theNextTimeItBeginsWithWhatWasToCome() {
        events = listOf(event("on", "2026-12-31T22:00Z", "in", 7), event("soon", "2027-01-01T01:00Z"), event("later", "2027-01-01T03:00Z"))
        open()
        pass(3_000)
        assertEquals(listOf("soon", "later"), store.map { it.id })
        // Kept once for each time it's asked, not with every score.
        home.near(true)
        pass(10 * 60_000L)
        assertEquals(2, keeps)
        home.release()
        // Two and a half hours later, the app opened again: what has begun meanwhile isn't shown as still to come.
        now = Dates.parse("2027-01-01T01:30Z")!!
        down = true
        val kept = store
        asked.clear()
        sports = Sports().also { store = kept }
        dir.listFiles()?.forEach { it.delete() }
        home.load()
        settle()
        assertEquals(listOf("later"), games)
        assertEquals(emptyList<String>(), asked)
        // The feed can't be had: it stays as it is.
        home.start(beside = false)
        pass(10_000)
        assertTrue(asked.isNotEmpty())
        assertEquals(listOf("later"), games)
        // Nor is what was kept lost by that.
        assertEquals(listOf("later"), store.map { it.id })
    }

    @Test
    fun backAfterAFilmWhatWasOnIsNotShownAsOn() {
        events = listOf(event("on", "2026-12-31T22:00Z", "in", 7), event("soon", "2027-01-01T03:00Z"))
        open()
        pass(3_000)
        assertEquals(listOf("on", "soon"), games)
        home.stop()
        // Back at once: as it was.
        pass(60_000)
        home.start(beside = false)
        assertEquals(listOf("on", "soon"), games)
        home.stop()
        // After a film, with what was read let go of.
        pass(2 * 3600_000L)
        sports = Sports()
        events = listOf(event("on", "2026-12-31T22:00Z", "post", 99), event("new", "2027-01-01T00:30Z", "in", 3), event("soon", "2027-01-01T03:00Z"))
        home.start(beside = false)
        settle()
        assertEquals(listOf("soon"), games)
        pass(2_000)
        assertEquals(listOf("new", "soon"), games)
    }

    @Test
    fun underAViewerNothingMoves() {
        events = listOf(event("a", "2026-12-31T22:00Z", "in", 7), event("b", "2027-01-01T01:00Z"), event("c", "2027-01-01T02:00Z"))
        open()
        home.near(true)
        pass(3_000)
        inside = true
        // One is over, one has begun, one is new.
        events = listOf(event("a", "2026-12-31T22:00Z", "post", 90), event("b", "2027-01-01T01:00Z"), event("c", "2027-01-01T02:00Z", "in", 1), event("d", "2026-12-31T22:30Z", "in", 1))
        pass(61_000)
        assertEquals(listOf("a", "b", "c", "d"), games)
        assertTrue((row!!.items[0] as Item.OfGame).game.over)
        assertTrue((row!!.items[2] as Item.OfGame).game.live)
        // None left at all: still under the viewer.
        events = listOf(event("a", "2026-12-31T22:00Z", "post", 90))
        pass(61_000)
        assertEquals(listOf("a", "b", "c", "d"), games)
        inside = false
        home.left()
        assertEquals(emptyList<Item>(), row!!.items)
        val then = shows
        home.left()
        assertEquals(then, shows)
    }

    @Test
    fun whatIsOnItsWayIsNotCutOffByTheRowGoingOutOfSight() {
        events = listOf(event("on", "2026-12-31T22:00Z", "in", 7), event("soon", "2027-01-01T01:00Z"))
        open()
        slow = true
        pass(2_600)
        home.near(true)
        // Waited for long enough: what there is shows (nothing), and the row goes out of sight.
        pass(6_000)
        home.near(false)
        assertEquals(0, cut)
        slow = false
        settle()
        assertEquals(listOf("on", "soon"), games)
        assertEquals(listOf("soon"), store.map { it.id })
        // All heard, and out of sight: nothing goes on.
        assertNull(feedWait)
        val then = asked.size
        home.near(true)
        home.near(false)
        assertEquals(then, asked.size)
    }

    @Test
    fun whatIsOnComesFirstForAViewerWhoJustOpenedThePage() {
        // The row is the page's first: focus is on it as the page opens, with what was to come the last time.
        store = listOf(event("soon", "2027-01-01T01:00Z")).let { e -> events = e; open(); pass(3_000); store }
        home.release()
        assertEquals(listOf("soon"), store.map { it.id })
        val kept = store
        sports = Sports().also { store = kept }
        dir.listFiles()?.forEach { it.delete() }
        events = listOf(event("on", "2026-12-31T22:30Z", "in", 7), event("soon", "2027-01-01T01:00Z"))
        val again = HomeGames(
            object : HomeGames.Host {
                override fun busy() = false
                override fun inside(first: Boolean) = !first
                override fun show(row: RowModel, now: Long) { this@HomeGamesTest.row = row }
            },
            { sports }, object : HomeGames.Waits {
                override fun start(ms: Long, run: Runnable) { waits[run] = now + ms }
                override fun stop(run: Runnable) { waits.remove(run) }
            },
            { background += it }, Executor { it.run() }, { now }, { Boards.NEW_YORK },
        )
        again.load()
        settle()
        assertEquals(listOf("soon"), games)
        again.start(beside = false)
        again.near(true)
        pass(3_500)
        assertEquals(listOf("on", "soon"), games)
        // From then on nothing moves under them: the next one that begins comes last.
        events = listOf(event("next", "2026-12-31T22:59Z", "in", 0), event("on", "2026-12-31T22:30Z", "in", 9), event("soon", "2027-01-01T01:00Z"))
        pass(61_000)
        assertEquals(listOf("on", "soon", "next"), games)
        again.release()
    }

    @Test
    fun aSlowCompetitionHoldsNothingBackAndATroubledPictureEverything() {
        busy = true
        events = listOf(event("soon", "2027-01-01T01:00Z"))
        open()
        pass(8_000)
        assertEquals(emptyList<String>(), asked)
        busy = false
        pass(12_000)
        assertEquals(listOf("soon"), games)
    }
}
