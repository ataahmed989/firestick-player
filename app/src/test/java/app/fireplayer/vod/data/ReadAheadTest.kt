package app.fireplayer.vod.data

import app.fireplayer.history.LibraryContinue
import app.fireplayer.history.VodContinue
import app.fireplayer.vod.EpisodeRef
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Title
import app.fireplayer.vod.data.DefaultVodRepositoryTest.FakeHttp
import app.fireplayer.vod.data.DefaultVodRepositoryTest.FakeTmdb
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.Executor

/**
 * A show's stored episodes read ahead on the repository's disk thread ([DefaultVodRepository.readAhead]) before a play
 * that needs them starts (Glass Home's resume, the banner's Watch now): the play then finds them in memory, where it
 * read them from disk on the main thread (with more than 6 shows in Continue Watching, they aren't among the few
 * details kept). A play asking before the read is done reads them itself, as before.
 */
class ReadAheadTest {
    private val min = 60_000L
    // Breaking Bad's fixture: S1 E1-2 aired in January 2008, S2 E1 on 2009-03-09.
    private val now = Instant.parse("2009-01-01T12:00:00Z").toEpochMilli()
    private val direct = Executor { it.run() }
    /** The repository's disk thread: what's queued on it runs only when the test says ([runDisk]). */
    private val disk = ArrayList<Runnable>()
    private val dir: File = Files.createTempDirectory("ahead").toFile()
    private val stores = HashMap<String, MemoryLibraryStore>()
    private val bb = Title("tt0903747", Kind.SERIES, "Breaking Bad")
    private val metaUrl = Cinemeta.metaUrl(Kind.SERIES, bb.id)
    private val http = FakeHttp().apply { answers[metaUrl] = Fixtures.text("cinemeta_meta_series.json") }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun store(id: String) = stores.getOrPut(id) { MemoryLibraryStore() }

    private fun repo(io: Executor) = DefaultVodRepository(
        http = http,
        tmdb = FakeTmdb(),
        tmdbKey = { "" },
        cache = JsonCache(File(dir, "vod")) { now },
        idStore = MemoryIdStore(),
        libraryStore = store("1"),
        main = direct,
        io = io,
        net = direct,
        lookups = direct,
        clock = { now },
        stores = { id -> store(id) to null },
        startProfile = "1",
    )

    /** FirePlayer as it is later on: nothing of the show in memory, its disk thread run by the test. */
    private fun later(): DefaultVodRepository = repo(Executor { disk += it }).also { runDisk() }

    private fun runDisk() {
        while (disk.isNotEmpty()) disk.removeAt(0).run()
    }

    /**
     * Earlier in the app's life: the show's meta stored (its title page opened), and [profile] watched S1 E1 to the end,
     * so the show goes on with S1 E2 once its episodes are read.
     */
    private fun watchedThePilot(profile: String = "1") {
        val before = repo(direct)
        before.details(bb) { _, _ -> }
        before.libraryOf(profile).recordProgress(bb, EpisodeRef(1, 1), 58 * min, 58 * min)
    }

    /** The stored meta goes from the disk: from now on only what's in memory can answer. */
    private fun forgetDisk() {
        File(dir, "vod").deleteRecursively()
    }

    private fun EpisodeRef?.at() = this?.let { it.season to it.episode }

    @Test
    fun aShowsEpisodesReadAheadAreInMemoryForWatchNow() {
        watchedThePilot()
        val repo = later()
        repo.readAhead(bb)
        runDisk()
        forgetDisk()
        // Watch now, on the main thread: the next episode, from memory (nothing read, nothing fetched).
        assertEquals(1 to 2, repo.upNext(bb).at())
        assertEquals(1 to 2, repo.library.continueEntry(Kind.SERIES, bb.id)?.episode.at())
        assertEquals(1, http.count(metaUrl))
    }

    @Test
    fun glassHomesResumeReadsAheadInTheRowsProfile() {
        watchedThePilot(profile = "2")
        val repo = later()
        // The player's first moment: the row's profile isn't the one in use yet.
        VodContinue.readAhead(repo, LibraryContinue.idOf(Kind.SERIES, bb.id), "2")
        runDisk()
        forgetDisk()
        val library = repo.libraryOf("2")
        runDisk()
        assertEquals(1 to 2, library.continueEntry(Kind.SERIES, bb.id)?.episode.at())
        assertEquals(1, http.count(metaUrl))
    }

    @Test
    fun aPlayAskingBeforeTheReadIsDoneReadsThemItselfAsBefore() {
        watchedThePilot()
        val repo = later()
        repo.readAhead(bb)
        // Not read yet: the play reads them from the disk itself.
        assertEquals(1 to 2, repo.upNext(bb).at())
        runDisk()
        assertEquals(1 to 2, repo.upNext(bb).at())
        assertEquals(1, http.count(metaUrl))
    }

    @Test
    fun nothingIsReadAheadForAFilm() {
        val repo = later()
        val film = Title("tt0068646", Kind.MOVIE, "The Godfather")
        repo.readAhead(film)
        VodContinue.readAhead(repo, LibraryContinue.idOf(Kind.MOVIE, film.id), "1")
        assertTrue(disk.isEmpty())
    }
}
