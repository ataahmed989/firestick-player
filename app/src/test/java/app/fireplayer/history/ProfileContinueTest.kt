package app.fireplayer.history

import app.fireplayer.profiles.Profile
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.vod.Episode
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor

/**
 * Glass Home's reads of one profile's Continue Watching ([VodContinue], [ContinueProvider]'s "?profile="): each profile's
 * own rows, Remove and episodes, the first's when none or an unknown one is named, and never a change of the profile in use.
 */
class ProfileContinueTest {
    private val now = TitlePageFixtures.NOW
    private val direct = Executor { it.run() }
    private val dir: File = Files.createTempDirectory("profile-continue").toFile()
    private val film = Title("tt0000001", Kind.MOVIE, "Film")
    private val other = Title("tt0000003", Kind.MOVIE, "Other film")
    private val show = Title("tt0000002", Kind.SERIES, "Show")

    private val stores = HashMap<String, MemoryLibraryStore>()
    private fun store(id: String) = stores.getOrPut(id) { MemoryLibraryStore() }

    private val repo = DefaultVodRepository(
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
    )

    private val list = listOf(
        ProfileRules.implicitFirst,
        Profile("2", "Anna Lee", 3, true, 0L),
        Profile("4", "Bo", 5, false, 1234L),
    )

    private val columns = VodContinue.columns(false)

    private fun ids(rows: List<Array<Any?>>) = rows.map { it[columns.indexOf("id")] }
    private fun profiles(rows: List<Array<Any?>>) = rows.map { it[columns.indexOf("profile")] }.toSet()

    /** The first profile has the film, profile 2 the other film and the show. */
    private fun fill() {
        repo.libraryOf("1").recordProgress(film, null, 600_000, 6_000_000)
        repo.libraryOf("2").recordProgress(other, null, 300_000, 6_000_000)
        repo.libraryOf("2").recordProgress(show, EpisodeRef(1, 2), 200_000, 2_400_000)
    }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun noProfileParamAnswersTheFirst() {
        fill()
        val rows = VodContinue.items(repo, false, columns)
        assertEquals(listOf(LibraryContinue.idOf(Kind.MOVIE, film.id)), ids(rows))
        assertEquals(setOf("1"), profiles(rows))
        // The provider's answer with no parameter: the first profile.
        assertEquals("1", ProfileRules.resolve(null, list))
    }

    @Test
    fun unknownProfileAnswersTheFirst() {
        fill()
        val resolved = ProfileRules.resolve("9", list)
        assertEquals("1", resolved)
        assertEquals("1", ProfileRules.resolve("", list))
        assertEquals("1", ProfileRules.resolve("../2", list))
        val rows = VodContinue.items(repo, false, columns, resolved)
        assertEquals(listOf(LibraryContinue.idOf(Kind.MOVIE, film.id)), ids(rows))
    }

    @Test
    fun profileParamAnswersThatProfilesLists() {
        fill()
        val all = VodContinue.columns(true)
        val rows = VodContinue.items(repo, true, all, ProfileRules.resolve("2", list))
        val byList = rows.groupBy({ it[all.indexOf("list")] }, { it[all.indexOf("id")] })
        val otherId = LibraryContinue.idOf(Kind.MOVIE, other.id)
        val showId = LibraryContinue.idOf(Kind.SERIES, show.id)
        assertEquals(setOf(otherId, showId), byList[VodContinue.HOME]!!.toSet())
        assertEquals(listOf(otherId), byList[VodContinue.MOVIES])
        assertEquals(listOf(showId), byList[VodContinue.SHOWS])
        assertFalse(rows.any { it[all.indexOf("id")] == LibraryContinue.idOf(Kind.MOVIE, film.id) })
    }

    @Test
    fun answerNamesTheProfile() {
        fill()
        assertEquals(setOf("2"), profiles(VodContinue.items(repo, false, columns, "2")))
        assertEquals(setOf("1"), profiles(VodContinue.items(repo, false, columns, "1")))
        // Today's columns are all still there, by the same names, the profile's after them.
        assertEquals(
            listOf(
                "id", "kind", "title", "year", "season", "episode", "episode_title", "tmdb_id", "position_ms", "duration_ms",
                "last_watched", "source", "has_episodes",
            ),
            columns.toList().dropLast(1),
        )
        assertEquals("profile", columns.last())
        assertEquals("list", VodContinue.columns(true).last())
    }

    @Test
    fun removeActsOnTheNamedProfileOnly() {
        repo.libraryOf("1").recordProgress(film, null, 600_000, 6_000_000)
        repo.libraryOf("2").recordProgress(film, null, 300_000, 6_000_000)
        val id = LibraryContinue.idOf(Kind.MOVIE, film.id)
        assertTrue(VodContinue.remove(repo.libraryOf("2"), id))
        assertFalse(repo.libraryOf("2").inContinueWatching(film.id))
        assertTrue(repo.libraryOf("1").inContinueWatching(film.id))
        // Not in profile 2's any more: nothing to remove.
        assertFalse(VodContinue.remove(repo.libraryOf("2"), id))
        // The first's, as before profiles.
        assertTrue(VodContinue.remove(repo, id))
        assertFalse(repo.libraryOf("1").inContinueWatching(film.id))
    }

    @Test
    fun episodesUseTheNamedProfilesPositions() {
        repo.libraryOf("1").recordProgress(show, EpisodeRef(1, 1), 100_000, 2_400_000)
        repo.libraryOf("2").recordProgress(show, EpisodeRef(1, 1), 900_000, 2_400_000)
        val episodes = listOf(
            Episode(Episode.idOf(show.id, 1, 1), 1, 1, "One", released = now - 30L * 86_400_000L),
            Episode(Episode.idOf(show.id, 1, 2), 1, 2, "Two", released = now - 23L * 86_400_000L),
        )
        val first = VodContinue.episodeRows(repo.libraryOf("1"), episodes, EpisodeRef(1, 1), now)
        val second = VodContinue.episodeRows(repo.libraryOf("2"), episodes, EpisodeRef(1, 1), now)
        assertEquals(100_000L, first.single { it.episode == 1 }.positionMs)
        assertEquals(900_000L, second.single { it.episode == 1 }.positionMs)
        assertEquals(0L, second.single { it.episode == 2 }.positionMs)
    }

    @Test
    fun readingAProfileDoesNotSwitchTheActiveOne() {
        fill()
        var told = 0
        repo.addLibraryListener { told++ }
        val version = repo.libraryVersion()
        VodContinue.items(repo, true, VodContinue.columns(true), "2")
        VodContinue.remove(repo.libraryOf("2"), LibraryContinue.idOf(Kind.MOVIE, other.id))
        assertEquals("1", repo.profile)
        assertTrue(repo.library === repo.libraryOf("1"))
        // The pages showing the first profile weren't told of profile 2's change.
        assertEquals(0, told)
        assertEquals(version, repo.libraryVersion())
    }

    @Test
    fun profilesRowsInOrderWithFirstFlagAndHiddenInitialsEmpty() {
        val columns = VodContinue.PROFILE_COLUMNS
        val rows = VodContinue.profileRows(list, columns) { it.id == "4" }
        fun col(name: String) = rows.map { it[columns.indexOf(name)] }
        assertEquals(listOf("1", "2", "4"), col("id"))
        assertEquals(listOf("Profile 1", "Anna Lee", "Bo"), col("name"))
        assertEquals(listOf(1, 0, 0), col("first"))
        assertEquals(listOf("P", "AL", ""), col("initials"))
        assertEquals(listOf(ProfileRules.colorValue(0), ProfileRules.colorValue(3), ProfileRules.colorValue(5)), col("color"))
        assertEquals(listOf(0, 0, 1), col("has_picture"))
        // A projection: only the columns asked for, in that order.
        val asked = arrayOf("name", "id")
        assertEquals(listOf("Anna Lee", "2"), VodContinue.profileRows(list, asked) { false }[1].toList())
    }

    @Test
    fun aReadKeepsFewLibrariesLoadedAndNeverTheActiveOrAskedOne() {
        // Glass Home showing profile 3, then 4, while 2 is in use: 3 goes, 2 and 4 stay (the first is never let go of).
        assertEquals(listOf("3"), VodContinue.forgetUnused(listOf("2", "3", "4"), active = "2", asked = "4"))
        assertEquals(listOf("3"), VodContinue.forgetUnused(listOf("1", "2", "3", "4"), active = "2", asked = "4"))
        assertEquals(emptyList<String>(), VodContinue.forgetUnused(listOf("1", "2", "3"), active = "2", asked = "3"))
        assertEquals(emptyList<String>(), VodContinue.forgetUnused(listOf("1", "2"), active = "1", asked = "2"))
        assertEquals(listOf("2", "3"), VodContinue.forgetUnused(listOf("2", "3", "1", "4"), active = "1", asked = "4"))
    }
}
