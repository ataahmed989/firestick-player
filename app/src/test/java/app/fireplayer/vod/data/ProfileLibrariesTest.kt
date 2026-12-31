package app.fireplayer.vod.data

import app.fireplayer.vod.Addon
import app.fireplayer.vod.EpisodeRef
import app.fireplayer.vod.Kind
import app.fireplayer.vod.LastRelease
import app.fireplayer.vod.ReleaseKey
import app.fireplayer.vod.Title
import app.fireplayer.vod.data.DefaultVodRepositoryTest.FakeHttp
import app.fireplayer.vod.data.DefaultVodRepositoryTest.FakeTmdb
import app.fireplayer.vod.sources.RecordedLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor

/** Each profile's own library ([DefaultVodRepository.libraryOf]): the first profile's is the one there was before profiles. */
class ProfileLibrariesTest {
    private var now = TitlePageFixtures.NOW
    private val direct = Executor { it.run() }
    private val dir: File = Files.createTempDirectory("profiles").toFile()
    private val film = Title("tt0000001", Kind.MOVIE, "Film")
    private val show = Title("tt0000002", Kind.SERIES, "Show")
    private val hash = "b".repeat(40)

    /** What's kept with each copy, as KeptTracks keeps it: by kind and id. */
    private class Kept : KeptWithCopy {
        val ids = HashSet<String>()
        override fun has(kind: Kind, id: String) = id in ids
        override fun forget(kind: Kind, id: String) {
            ids -= id
        }
    }

    private val stores = HashMap<String, MemoryLibraryStore>()
    private val kept = HashMap<String, Kept>()
    private fun store(id: String) = stores.getOrPut(id) { MemoryLibraryStore() }
    private fun kept(id: String) = kept.getOrPut(id) { Kept() }

    private fun repo(start: String = "1", rowStore: RowLayoutStore = RowLayoutStore.Memory()) = DefaultVodRepository(
        rowStore = rowStore,
        http = FakeHttp(),
        tmdb = FakeTmdb(),
        tmdbKey = { "" },
        cache = JsonCache(File(dir, "vod")) { now },
        idStore = MemoryIdStore(),
        libraryStore = store("1"),
        main = direct,
        io = direct,
        net = direct,
        lookups = direct,
        clock = { now },
        keptWithCopy = kept("1"),
        stores = { id -> store(id) to kept(id) },
        startProfile = start,
    )

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun existingContinueWatchingIsTheFirstProfiles() {
        // What vod.db had before profiles.
        store("1").saveProgress(Progress(film, null, 600_000, 6_000_000, now))
        store("1").saveListed(Listed(show, now, true))
        val repo = repo()
        assertEquals("1", repo.profile)
        assertTrue(repo.inContinueWatching(film.id))
        assertTrue(repo.inMyList(show.id))
        assertTrue(repo.library === repo.libraryOf("1"))
        // No other profile's store was made.
        assertEquals(setOf("1"), stores.keys)
    }

    @Test
    fun eachProfileHasItsOwnContinueWatchingMyListWatchedAndResume() {
        val repo = repo()
        repo.recordProgress(film, null, 600_000, 6_000_000)
        repo.setInMyList(show, true)
        repo.useProfile("2")
        assertFalse(repo.inContinueWatching(film.id))
        assertFalse(repo.inMyList(show.id))
        repo.setWatched(film, true)
        repo.recordProgress(show, EpisodeRef(1, 2), 300_000, 2_400_000)
        assertTrue(repo.isWatched(film.id))
        repo.useProfile("1")
        assertFalse(repo.isWatched(film.id))
        assertTrue(repo.inContinueWatching(film.id))
        assertFalse(repo.inContinueWatching(show.id))
        assertEquals(600_000L, repo.library.lastPlayed(Kind.MOVIE, film.id)?.position?.positionMs)
        // In their own stores.
        assertEquals(setOf("movie|${film.id}"), store("1").progress.keys)
        assertEquals(setOf("series|${show.id}"), store("2").progress.keys)
        assertTrue(store("1").watched.isEmpty())
        assertEquals(1, store("2").watched.size)
        // Read back by a new repository starting in profile 2.
        val again = repo("2")
        assertTrue(again.isWatched(film.id))
        assertTrue(again.inContinueWatching(show.id))
        assertFalse(again.inMyList(show.id))
    }

    @Test
    fun switchTellsListenersOnceAndBumpsVersion() {
        val repo = repo()
        var told = 0
        repo.addLibraryListener { told++ }
        val v = repo.libraryVersion()
        repo.useProfile("2")
        assertEquals(1, told)
        assertTrue(repo.libraryVersion() > v)
        // The same profile again: nothing.
        val v2 = repo.libraryVersion()
        repo.useProfile("2")
        assertEquals(1, told)
        assertEquals(v2, repo.libraryVersion())
    }

    @Test
    fun switchReadsTheProfilesOwnServicesOrder() {
        // As the app's store: each profile's order under its own key, the one in use's read.
        var made: DefaultVodRepository? = null
        val orders = HashMap<String, String?>()
        val store = object : RowLayoutStore {
            override fun read(page: app.fireplayer.vod.Page): String? = null
            override fun write(page: app.fireplayer.vod.Page, text: String?) = Unit
            override fun readServices(): String? = orders[made?.profile ?: "1"]
            override fun writeServices(text: String?) { orders[made?.profile ?: "1"] = text }
            override fun readSports(): Int? = null
            override fun writeSports(at: Int) = Unit
        }
        val repo = repo(rowStore = store).also { made = it }
        val reversed = Service.entries.reversed()
        orders["2"] = Services.encode(reversed)
        assertEquals("the first's: the default order", Service.entries, repo.rowSettings.serviceOrder())
        var rowsTold = 0
        repo.addRowsListener { rowsTold++ }
        repo.useProfile("2")
        assertEquals("the second's own, whichever way the switch came", reversed, repo.rowSettings.serviceOrder())
        assertEquals("nothing told by the switch itself", 0, rowsTold)
        repo.useProfile("1")
        assertEquals(Service.entries, repo.rowSettings.serviceOrder())
    }

    @Test
    fun otherProfilesChangeDoesNotTellPageListeners() {
        val repo = repo()
        var told = 0
        repo.addLibraryListener { told++ }
        val v = repo.libraryVersion()
        repo.libraryOf("2").setWatched(film, true)
        repo.libraryOf("2").recordProgress(show, EpisodeRef(1, 1), 100_000, 2_400_000)
        assertEquals(0, told)
        assertEquals(v, repo.libraryVersion())
        // Reading another profile never switches.
        assertEquals("1", repo.profile)
        repo.setWatched(film, true)
        assertEquals(1, told)
    }

    @Test
    fun anyLibraryListenerHearsEveryProfile() {
        val repo = repo()
        val heard = ArrayList<String>()
        repo.addAnyLibraryListener { heard += it }
        repo.setWatched(film, true)
        repo.libraryOf("3").setWatched(film, true)
        repo.libraryOf("2").setInMyList(show, true)
        assertEquals(listOf("1", "3", "2"), heard)
    }

    @Test
    fun forgetCopyInOneProfileKeepsOthersKeptTracks() {
        val repo = repo()
        // Both profiles left the film on a copy, with its sound and subtitles kept.
        for (id in listOf("1", "2")) {
            val lib = repo.libraryOf(id)
            lib.recordProgress(film, null, 600_000, 6_000_000)
            RecordedLibrary(lib).recordRelease(film, null, LastRelease(Addon.TORRENTIO, ReleaseKey(hash, 0), now))
            kept(id).ids += film.id
        }
        repo.useProfile("2")
        repo.removeFromContinueWatching(film.id)
        assertFalse(film.id in kept("2").ids)
        assertTrue(store("2").releases.isEmpty())
        // The first profile's are untouched.
        assertTrue(film.id in kept("1").ids)
        assertEquals(1, store("1").releases.size)
        assertTrue(repo.libraryOf("1").inContinueWatching(film.id))
    }

    @Test
    fun forgettingAProfileClosesNothingOfTheFirstsAndGoesBackToIt() {
        val repo = repo()
        repo.useProfile("2")
        var after = false
        repo.forgetProfile("2") { after = true }
        assertTrue(after)
        assertEquals("1", repo.profile)
        repo.forgetProfile("1") { throw AssertionError("the first profile is never forgotten") }
        assertNull(repo.library.lastPlayed(Kind.MOVIE, film.id))
    }
}
