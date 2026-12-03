package app.fireplayer.history

import app.fireplayer.data.MemoryPrefs
import app.fireplayer.profiles.Profiles
import app.fireplayer.vod.EpisodeRef
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Title
import app.fireplayer.vod.data.DefaultVodRepository
import app.fireplayer.vod.data.DefaultVodRepositoryTest.FakeHttp
import app.fireplayer.vod.data.DefaultVodRepositoryTest.FakeTmdb
import app.fireplayer.vod.data.JsonCache
import app.fireplayer.vod.data.MemoryIdStore
import app.fireplayer.vod.data.MemoryLibraryStore
import app.fireplayer.vod.data.TitlePageFixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor

/**
 * Glass Home's notices ([ContinueNotice]): the first profile's changes at "items" as before profiles (all an older Glass
 * Home hears), another profile's at its own address only, a change of the list at "profiles".
 */
class ContinueNoticeTest {
    private val now = TitlePageFixtures.NOW
    private val direct = Executor { it.run() }
    private val dir: File = Files.createTempDirectory("continue-notice").toFile()
    private val film = Title("tt0000001", Kind.MOVIE, "Film")
    private val show = Title("tt0000002", Kind.SERIES, "Show")

    private val stores = HashMap<String, MemoryLibraryStore>()
    private fun store(id: String) = stores.getOrPut(id) { MemoryLibraryStore() }

    /** The notices sent, by address. */
    private val sent = ArrayList<String>()

    /** Posted notices wait here until [flush], as on the main thread after the changes queued there. */
    private val posted = ArrayList<Runnable>()

    private fun flush() {
        while (posted.isNotEmpty()) posted.removeAt(0).run()
    }

    private fun repo() = DefaultVodRepository(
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
        stores = { id -> store(id) to null },
    ).also { ContinueNotice.attachAll(it, { r -> posted += r }) { path -> sent += path } }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun firstProfileChangeNotifiesItems() {
        val repo = repo()
        repo.recordProgress(film, null, 600_000, 6_000_000)
        repo.setWatched(show, true)
        flush()
        // One notice for the burst, at today's address.
        assertEquals(listOf("items"), sent)
        assertEquals("items", ContinueNotice.pathOf("1"))
    }

    @Test
    fun otherProfileChangeNotifiesItsOwnUriOnly() {
        val repo = repo()
        // Glass Home reading profile 2 (the first stays in use) and that profile's library changing.
        repo.libraryOf("2").recordProgress(film, null, 600_000, 6_000_000)
        repo.libraryOf("2").recordProgress(show, EpisodeRef(1, 2), 300_000, 2_400_000)
        flush()
        assertEquals(listOf("profiles/2"), sent)
        // Also while it's the profile in use.
        sent.clear()
        repo.useProfile("2")
        flush()
        sent.clear()
        repo.recordProgress(film, null, 700_000, 6_000_000)
        flush()
        assertEquals(listOf("profiles/2"), sent)
        // The first profile's change, while profile 2 is in use: items only.
        sent.clear()
        repo.libraryOf("1").recordProgress(film, null, 100_000, 6_000_000)
        flush()
        assertEquals(listOf("items"), sent)
    }

    @Test
    fun listChangeNotifiesProfiles() {
        val profiles = Profiles(MemoryPrefs())
        ContinueNotice.attachProfiles(profiles) { path -> sent += path }
        val added = profiles.add("Bo")!!
        assertEquals(listOf("profiles"), sent)
        profiles.update(added.copy(name = "Bea"))
        profiles.update(added.copy(name = "Bea", color = 4))
        profiles.update(added.copy(name = "Bea", color = 4, pic = 99L))
        assertEquals(4, sent.size)
        // Switching profile or the one to start with isn't a change of the list.
        sent.clear()
        profiles.setCurrent(added.id)
        profiles.setStart(added.id)
        assertEquals(emptyList<String>(), sent)
        profiles.remove(added.id)
        assertEquals(listOf("profiles"), sent)
    }

    @Test
    fun aProfileMadeAKidsProfileHasItsRowsReadAgain() {
        val profiles = Profiles(MemoryPrefs())
        ContinueNotice.attachProfiles(profiles) { path -> sent += path }
        val added = profiles.add("Bo")!!
        sent.clear()
        // The first profile's rows are at "items", which an older Glass Home watches alone.
        profiles.update(profiles.list()[0].copy(kids = true))
        assertEquals(listOf("profiles", "items"), sent)
        sent.clear()
        profiles.update(added.copy(kids = true))
        assertEquals(listOf("profiles", "profiles/${added.id}"), sent)
        // Its Live TV groups alone don't change its rows.
        sent.clear()
        profiles.update(added.copy(kids = true, liveGroups = emptyList()))
        assertEquals(listOf("profiles"), sent)
        sent.clear()
        profiles.update(added.copy(kids = false))
        assertEquals(listOf("profiles", "profiles/${added.id}"), sent)
    }
}
