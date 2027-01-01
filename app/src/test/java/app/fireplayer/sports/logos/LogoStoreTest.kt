package app.fireplayer.sports.logos

import app.fireplayer.sports.logos.Packs.png
import app.fireplayer.ui.Refused
import app.fireplayer.ui.Stopped
import app.fireplayer.ui.Turns
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What a phone sent, from its file to the logos the pages read: nothing counts until it's said yes to. */
class LogoStoreTest {

    private val dir = File(Packs.folder(), "logos")
    private val store = LogoStore(dir)
    private var shrunk = 0
    /** What a large picture is made into; null: it can't be read. */
    private var smaller: (ByteArray) -> ByteArray? = { png(9, 9, seed = 99) }

    private fun key(words: String) = LogoKey.parse(words)!!
    private fun LogoStore.shown(words: String): ByteArray? = read().mark(key(words))?.let { picture(it).readBytes() }
    private fun files(): Int = dir.walk().count { it.isFile }

    private fun <T> intake(staged: File, turns: Turns = Turns({ false }), run: (LogoIntake) -> T): T =
        LogoIntake(store, staged, turns) { shrunk++; smaller(it) }.use(run)

    private fun look(pack: File, staged: File = store.staging(), turns: Turns = Turns({ false })): LogoDraft =
        LogoPack.open(pack).use { p -> intake(staged, turns) { it.take(p) { _, _ -> } } }

    private fun import(pack: File): LogoDraft {
        val staged = store.staging()
        return look(pack, staged).also { store.commit(it.index, staged) }
    }

    private fun sent(picture: ByteArray): ByteArray = intake(store.staging()) { it.one(Packs.file(picture)) }
    private fun choose(whose: String, picture: ByteArray) = store.keep(key(whose), sent(picture))

    private fun LogoDraft.counts() = listOf(added, replaced, same, missing, rejected)

    private val a = png(30, 30, 1)
    private val b = png(30, 30, 2)
    private val c = png(30, 30, 3)

    @Test fun aPackAndWhatItSays() {
        val pack = Packs.pack(
            mapOf("marks/a.png" to a, "marks/b.png" to b, "marks/bad.png" to a.copyOf(60), "marks/readme.png" to c),
            "epl/league" to "marks/a.png", "epl/359" to "marks/b.png", "ucl/359" to "marks/b.png", "nba/1" to "marks/gone.png", "nba/2" to "", "nba/3" to "marks/bad.png",
        )
        val staged = store.staging()
        val draft = look(pack, staged)
        assertEquals(listOf(3, 0, 0, 2, 1), draft.counts())
        // Two teams share one picture: it's there once, and only the pictures the index names are.
        assertEquals((a.size + b.size).toLong(), draft.bytes)
        assertEquals(2, staged.list()!!.size)
        // Not said yes to yet.
        assertEquals(0, store.read().size)

        store.commit(draft.index, staged)
        assertArrayEquals(a, store.shown("epl/league"))
        assertArrayEquals(b, store.shown("epl/359"))
        assertArrayEquals(b, store.shown("ucl/359"))
        assertNull(store.shown("nba/359"))
        assertNull(store.shown("nba/3"))
        // The index and two pictures; nothing of the pack itself.
        assertEquals(3, files())
        // Another start of the app reads the same.
        assertArrayEquals(b, LogoStore(dir).shown("epl/359"))
    }

    @Test fun aSoccerTeamIsItselfInEveryCompetition() {
        import(Packs.pack(mapOf("marks/a.png" to a, "marks/b.png" to b), "epl/359" to "marks/a.png", "nba/359" to "marks/b.png", "epl/league" to "marks/b.png"))
        assertArrayEquals(a, store.shown("ucl/359"))
        assertNull(store.shown("nfl/359"))
        assertNull(store.shown("ucl/league"))
    }

    @Test fun aNewerPackReplacesWhatItHas() {
        import(Packs.pack(mapOf("marks/a.png" to a, "marks/b.png" to b), "epl/league" to "marks/a.png", "epl/359" to "marks/b.png", "nba/1" to "marks/b.png"))
        val before = store.read().mark(key("epl/league"))
        // One picture changed, one the same under another file's name, one it has none for, one new; "nba/1" isn't in it.
        val draft = import(Packs.pack(mapOf("marks/a-v2.png" to c, "marks/x.png" to b), "epl/league" to "marks/a-v2.png", "epl/359" to "marks/x.png", "nba/2" to "marks/x.png", "nba/1" to ""))
        assertEquals(listOf(1, 1, 1, 1, 0), draft.counts())
        assertEquals(c.size.toLong(), draft.bytes)
        assertArrayEquals(c, store.shown("epl/league"))
        assertArrayEquals(b, store.shown("nba/1"))
        // Under another name, so nothing kept of the old one can be shown for it; and the old one is gone.
        assertNotEquals(before, store.read().mark(key("epl/league")))
        assertFalse(store.picture(before!!).exists())
        assertEquals(3, files())
    }

    @Test fun theViewersOwnStay() {
        choose("epl/359", c)
        val draft = import(Packs.pack(mapOf("marks/a.png" to a), "epl/359" to "marks/a.png", "ucl/359" to "marks/a.png"))
        assertEquals(2, draft.added)
        assertArrayEquals(c, store.shown("epl/359"))
        assertArrayEquals(c, store.shown("ucl/359"))
        // Taken away, the pack's shows; then that one goes too, in every competition.
        store.commit(store.read().without(key("ucl/359")))
        assertArrayEquals(a, store.shown("epl/359"))
        store.commit(store.read().without(key("epl/359")))
        assertNull(store.shown("epl/359"))
        assertNull(store.shown("ucl/359"))
        assertEquals(1, files())
    }

    @Test fun removingThePackKeepsTheViewersOwn() {
        import(Packs.pack(mapOf("marks/a.png" to a, "marks/b.png" to b), "epl/359" to "marks/a.png", "nba/1" to "marks/b.png"))
        choose("nba/1", c)
        store.commit(LogoStore.Index(own = store.read().own))
        assertNull(store.shown("epl/359"))
        assertArrayEquals(c, LogoStore(dir).shown("nba/1"))
        assertEquals(2, files())
    }

    @Test fun oneLogo() {
        // Looked into, it's nobody's yet, and nothing of it is left on the TV.
        val data = sent(a)
        store.drop()
        assertEquals(0, files())
        assertEquals(1, store.keep(key("nba/league"), data).size)
        assertArrayEquals(a, LogoStore(dir).shown("nba/league"))
        assertEquals(2, files())
        // The same again, for another too: still one picture. Then another in its place.
        choose("nba/league", a)
        choose("nba/5", a)
        assertEquals(2, files())
        choose("nba/5", b)
        assertArrayEquals(a, store.shown("nba/league"))
        assertArrayEquals(b, store.shown("nba/5"))
        assertEquals(3, files())
        // A very large one is kept smaller.
        choose("nba/5", png(1500, 40, 1))
        assertArrayEquals(png(9, 9, seed = 99), store.shown("nba/5"))
        for (bad in listOf("GIF89a".toByteArray(), a.copyOf(a.size - 1), ByteArray(0)))
            assertTrue(assertThrows(Refused::class.java) { sent(bad) }.words.contains("PNG"))
        assertTrue(assertThrows(Refused::class.java) { sent(ByteArray(LogoIntake.MOST_PICTURE + 1)) }.words.contains("too large"))
    }

    @Test fun largePicturesAreKeptSmaller() {
        val large = png(225, 40, 1)
        val small = png(40, 224, 2)
        val pack = Packs.pack(mapOf("marks/a.png" to large, "marks/b.png" to small), "nba/1" to "marks/a.png", "nba/2" to "marks/b.png")
        assertEquals((png(9, 9, seed = 99).size + small.size).toLong(), import(pack).bytes)
        assertEquals(1, shrunk)
        assertArrayEquals(png(9, 9, seed = 99), store.shown("nba/1"))
        assertArrayEquals(small, store.shown("nba/2"))
        // Named by what was sent, so the same picture again is known as the one that's there.
        assertEquals(listOf(0, 0, 2, 0, 0), look(pack).counts())
        assertEquals(1, shrunk)
    }

    @Test fun aPictureAndroidCantReadIsntUsed() {
        smaller = { null }
        assertEquals(listOf(1, 0, 0, 0, 1), look(Packs.pack(mapOf("marks/a.png" to png(300, 40, 1), "marks/b.png" to b), "nba/1" to "marks/a.png", "nba/2" to "marks/b.png")).counts())
        assertTrue(assertThrows(Refused::class.java) { sent(png(300, 40, 1)) }.words.contains("PNG"))
    }

    @Test fun nothingChangesWhenItEndsEarly() {
        import(Packs.pack(mapOf("marks/a.png" to a), "epl/359" to "marks/a.png"))
        val pack = Packs.pack(mapOf("marks/b.png" to b, "marks/c.png" to c), "epl/359" to "marks/b.png", "nba/1" to "marks/c.png")
        // Stopped by the viewer after its first picture.
        val turns = Turns({ false })
        LogoPack.open(pack).use { p ->
            assertThrows(Stopped::class.java) { intake(store.staging(), turns) { it.take(p) { _, _ -> turns.stop() } } }
        }
        store.drop()
        assertEquals(2, files())
        // Looked at and said no to.
        look(pack)
        store.drop()
        assertEquals(2, files())
        // Broken off by the TV's plug: what it left goes the next time, and never counted.
        look(pack)
        assertTrue(files() > 2)
        assertArrayEquals(a, LogoStore(dir).shown("epl/359"))
        LogoStore(dir).staging()
        assertEquals(2, files())
    }

    @Test fun nothingChangesWhenItCantBeKept() {
        import(Packs.pack(mapOf("marks/a.png" to a), "epl/359" to "marks/a.png"))
        val staged = store.staging()
        val draft = look(Packs.pack(mapOf("marks/b.png" to b), "epl/359" to "marks/b.png", "nba/1" to "marks/b.png"), staged)
        // The new index has no place to go: a folder with something in it is where it's written.
        val inTheWay = File(dir, "index.new/x").apply { mkdirs() }
        assertTrue(assertThrows(Refused::class.java) { store.commit(draft.index, staged) }.words.contains("Nothing was changed"))
        inTheWay.parentFile!!.deleteRecursively()
        assertArrayEquals(a, store.shown("epl/359"))
        assertNull(store.shown("nba/1"))
        store.drop()
        assertEquals(2, files())
    }

    @Test fun packsThatArent() {
        fun refused(pack: File): String = assertThrows(Refused::class.java) { look(pack) }.words
        val good = Packs.index("nba/1" to "marks/a.png").toByteArray()
        assertTrue(refused(Packs.file(Packs.zip(listOf(Packs.Item("holiday.jpg", a))))).contains("isn't a logo pack"))
        assertTrue(refused(Packs.file(Packs.zip(listOf(Packs.Item("a/Logos/index.json", good), Packs.Item("b/Logos/index.json", good))))).contains("more than one"))
        assertTrue(refused(Packs.pack(mapOf("marks/a.png" to a.copyOf(40)), "nba/1" to "marks/a.png")).contains("None of the pictures"))
        assertTrue(refused(Packs.pack(emptyMap(), "nba/1" to "marks/a.png")).contains("None of the pictures"))
        assertEquals(0, store.read().size)
    }

    @Test fun packsHoweverTheyWereZipped() {
        // The whole hand-over, with its own pages and pictures; the folder alone; what's in the folder.
        val more = listOf(Packs.Item("FirePlayer-Sports/Logos/preview.html", "<script>".toByteArray()), Packs.Item("FirePlayer-Sports/index.json", "{}".toByteArray()), Packs.Item("__MACOSX/Logos/._index.json", ByteArray(9)))
        assertEquals(1, look(Packs.pack(mapOf("marks/a.png" to a), "nba/1" to "marks/a.png", folder = "FirePlayer-Sports/Logos/", more = more)).added)
        assertEquals(1, look(Packs.pack(mapOf("marks/a.png" to a), "nba/1" to "marks/a.png", folder = "logos/")).added)
        assertEquals(1, look(Packs.pack(mapOf("marks/a.png" to a), "nba/1" to "marks/a.png", folder = "")).added)
        assertTrue(LogoPack.isZip(Packs.pack(mapOf("marks/a.png" to a), "nba/1" to "marks/a.png")))
        assertFalse(LogoPack.isZip(Packs.file(a)))
    }

    @Test fun theExamplePack() {
        // As docs/logo-pack says to make one: its Logos folder, zipped.
        val folder = File("../docs/logo-pack")
        smaller = { it }
        val items = File(folder, "Logos").walk().filter { it.isFile }.map { Packs.Item(it.relativeTo(folder).invariantSeparatorsPath, it.readBytes()) }.toList()
        val draft = import(Packs.file(Packs.zip(items)))
        assertEquals(listOf(5, 0, 0, 1, 0), draft.counts())
        assertArrayEquals(File(folder, "Logos/marks/hill.png").readBytes(), store.shown("ucl/9000001"))
        assertArrayEquals(File(folder, "Logos/marks/ring.png").readBytes(), store.shown("epl/league"))
    }

    @Test fun anIndexThatWasSpoiled() {
        import(Packs.pack(mapOf("marks/a.png" to a), "epl/359" to "marks/a.png"))
        val index = File(dir, "index")
        val mark = store.read().mark(key("epl/359"))
        index.appendText("pack nba/1 ../../../secret\npack nba/2\nrubbish\n")
        assertEquals(1, store.read().size)
        assertEquals(mark, store.read().mark(key("epl/359")))
        index.writeText("something else\npack epl/359 $mark\n")
        assertEquals(0, store.read().size)
    }

    @Test fun givesWayToPlayback() {
        var busy = 5
        var slept = 0L
        val turns = Turns({ busy-- > 0 }) { slept += it }
        turns.next()
        assertEquals(500L, slept)
        turns.next()
        assertEquals(500L, slept)
        // A channel that never comes back doesn't hold it up for good.
        val stuck = Turns({ true }) { slept += it }
        slept = 0
        stuck.next()
        assertEquals(20_000L, slept)
        stuck.next()
        assertEquals(20_100L, slept)
        stuck.stop()
        assertThrows(Stopped::class.java) { stuck.next() }
    }
}
