package app.fireplayer.vod.data

import app.fireplayer.subs.Tmdb
import app.fireplayer.vod.Card
import app.fireplayer.vod.KidsVerdict
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Page
import app.fireplayer.vod.RowSpec
import app.fireplayer.vod.RowStyle
import app.fireplayer.vod.Source
import app.fireplayer.vod.Title
import app.fireplayer.vod.standInId
import app.fireplayer.vod.ui.RowRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.Executor

/** A kids profile's rows, header, More Like This and title checks ([DefaultVodRepository] with [KidsRules]). */
class KidsRepositoryTest {

    private val dir: File = Files.createTempDirectory("kidsrepo").toFile()
    private var now = Instant.parse("2026-11-18T12:00:00Z").toEpochMilli()
    private val direct = Executor { it.run() }
    private var kids = true
    private val http = DefaultVodRepositoryTest.FakeHttp()
    private val tmdb = RatingTmdb()
    private val ids = MemoryIdStore()
    private val store = RatingMapTest.MemoryRatingStore()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** TMDB from what a test sets: ratings and details by "movie|1", discover pages by kind; any IMDb id is "tt" + id. */
    class RatingTmdb : TmdbSource {
        val ratings = HashMap<String, String>()
        val ratingCalls = ArrayList<String>()
        var ratingError: Throwable? = null
        val details = HashMap<String, String>()
        val discovers = HashMap<String, String>()
        val finds = HashMap<String, String>()

        @Synchronized
        override fun rating(kind: Kind, tmdbId: Int): String? {
            ratingCalls += "${kind.type}|$tmdbId"
            ratingError?.let { throw it }
            return ratings["${kind.type}|$tmdbId"]
        }

        override fun details(kind: Kind, tmdbId: Int): String? = details["${kind.type}|$tmdbId"]
        override fun find(imdbId: String): String = finds[imdbId] ?: """{"movie_results":[],"tv_results":[]}"""
        override fun trending(kind: Kind): String = """{"results":[]}"""
        override fun externalIds(kind: Kind, tmdbId: Int): String = """{"id":$tmdbId,"imdb_id":"tt$tmdbId"}"""
        override fun discover(kind: Kind, params: List<Pair<String, String>>): String = discovers[kind.type] ?: "{}"
    }

    private fun repo(ratings: Executor = direct, kidsStore: RatingStore = store, cacheDir: String = "vod") = DefaultVodRepository(
        http = http,
        tmdb = tmdb,
        tmdbKey = { "key" },
        cache = JsonCache(File(dir, cacheDir)) { now },
        idStore = ids,
        libraryStore = MemoryLibraryStore(),
        main = direct,
        io = direct,
        net = direct,
        lookups = direct,
        clock = { now },
        ratingStore = kidsStore,
        ratings = ratings,
        kidsOf = { kids },
    )

    private fun film(n: Int) = Title("tt$n", Kind.MOVIE, "Film $n", tmdbId = n)
    private fun show(n: Int) = Title("tt$n", Kind.SERIES, "Show $n", tmdbId = n)

    private fun filmRating(r: String) =
        """{"id":1,"release_dates":{"results":[{"iso_3166_1":"US","release_dates":[{"type":3,"certification":"$r"}]}]}}"""

    private fun showRating(r: String) = """{"id":1,"content_ratings":{"results":[{"iso_3166_1":"US","rating":"$r"}]}}"""

    private fun row(source: Source) = RowSpec("home.test", "Test", RowStyle.POSTER, source)

    private fun DefaultVodRepository.answers(row: RowSpec): List<Pair<List<String>, Boolean>> {
        val out = ArrayList<Pair<List<String>, Boolean>>()
        load(row, 0, 16) { cards, fresh -> out += cards.map { it.title.id } to fresh }
        return out
    }

    /** [titles] added to My List one after another: the list shows the last first. */
    private fun DefaultVodRepository.list(vararg titles: Title) {
        for (t in titles) {
            now += 1000
            setInMyList(t, true)
        }
    }

    private fun stored(key: String, rating: String) {
        store.rows[key] = rating to now
    }

    @Test
    fun anotherProfileLooksNothingUp() {
        kids = false
        http.answers[Cinemeta.catalogUrl(Kind.MOVIE, "top", null, 0)] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val r = repo()
        val catalog = row(Source.Catalog(Kind.MOVIE, "top"))
        val got = r.answers(catalog)
        r.list(film(1))
        assertEquals(listOf(listOf("tt1") to true), r.answers(row(Source.MyList)))
        assertTrue("$got", got.last().first.size > 5)
        assertEquals(got, repo(kidsStore = RatingStore.NONE).answers(catalog))
        assertTrue(tmdb.ratingCalls.isEmpty())
        assertEquals(0, store.reads)
        assertEquals(0, store.writes)
        assertFalse(r.kidsProfile())
        assertTrue(r.kidsPassed(film(9)))
    }

    @Test
    fun onlyTitlesThatPassAreSent() {
        stored("m|1", "PG")
        stored("m|2", "PG-13")
        tmdb.ratings["movie|3"] = filmRating("G")
        val r = repo()
        r.list(film(1), film(2), film(3))
        // Stored PG at once; PG-13 never; the one looked up comes in the last answer, which is fresh.
        assertEquals(listOf(listOf("tt1") to false, listOf("tt3", "tt1") to true), r.answers(row(Source.MyList)))
        assertEquals(listOf("movie|3"), tmdb.ratingCalls)
        assertEquals("G", store.rows["m|3"]?.first)
        assertEquals("G", store.rows["m|tt3"]?.first)
        // Asked again: all known, one answer.
        assertEquals(listOf(listOf("tt3", "tt1") to true), r.answers(row(Source.MyList)))
        assertEquals(1, tmdb.ratingCalls.size)
        assertTrue(r.kidsPassed(film(3)))
        assertFalse(r.kidsPassed(film(2)))
    }

    @Test
    fun noEmptyAnswerBeforeTheLookUps() {
        tmdb.ratings["movie|1"] = filmRating("R")
        tmdb.ratings["movie|2"] = filmRating("NR")
        val r = repo()
        r.list(film(1), film(2))
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.MyList)))
        // NR is stored as none.
        assertEquals("", store.rows["m|2"]?.first)
    }

    @Test
    fun aFailedLookUpStaysHiddenAndWaits() {
        tmdb.ratingError = IOException("offline")
        val r = repo()
        r.list(film(1))
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.MyList)))
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.MyList)))
        assertEquals(1, tmdb.ratingCalls.size)
        tmdb.ratingError = null
        tmdb.ratings["movie|1"] = filmRating("PG")
        now += KidsRules.FAILED_RETRY_MS
        assertEquals(listOf(listOf("tt1") to true), r.answers(row(Source.MyList)))
        assertEquals(2, tmdb.ratingCalls.size)
    }

    @Test
    fun tooManyRequestsPausesLookUps() {
        tmdb.ratingError = Tmdb.HttpError(429, "too many")
        val r = repo()
        r.list(film(1))
        r.answers(row(Source.MyList))
        r.list(film(2))
        r.answers(row(Source.MyList))
        assertEquals(listOf("movie|1"), tmdb.ratingCalls)
    }

    @Test
    fun aCancelledLoadStartsNoLookUps() {
        val queue = ArrayList<Runnable>()
        val r = repo(ratings = Executor { queue += it })
        r.list(film(1), film(2))
        tmdb.ratings["movie|1"] = filmRating("G")
        val got = ArrayList<List<Card>>()
        val cancel = r.load(row(Source.MyList), 0, 16) { cards, _ -> got += cards }
        assertEquals(2, queue.size)
        cancel.cancel()
        queue.forEach { it.run() }
        assertTrue(tmdb.ratingCalls.isEmpty())
        assertTrue(got.isEmpty())
    }

    @Test
    fun aNewerAnswerSupersedesAnOlderOnesLookUps() {
        val url = Cinemeta.catalogUrl(Kind.MOVIE, "top", null, 0)
        http.answers[url] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val catalog = row(Source.Catalog(Kind.MOVIE, "top"))
        kids = false
        repo().answers(catalog)
        // A day on and offline: the stored page comes first (not fresh), then again as the fresh answer.
        kids = true
        now += 24 * 3600_000L
        http.answers.remove(url)
        val first = Cinemeta.parseCatalog(Fixtures.text("cinemeta_catalog_movie_top.json"), Kind.MOVIE, "top", null, 2026)
            .titles.first { it.tmdbId != null }
        tmdb.ratings["movie|${first.tmdbId}"] = filmRating("PG")
        val queue = ArrayList<Runnable>()
        val r = repo(ratings = Executor { queue += it })
        val got = ArrayList<Pair<List<String>, Boolean>>()
        r.load(catalog, 0, 16) { cards, fresh -> got += cards.map { it.title.id } to fresh }
        assertTrue(got.isEmpty())
        queue.toList().forEach { it.run() }
        // The older answer's look-ups were skipped, each title asked once, and one answer sent: the newer one's.
        assertEquals(listOf(listOf(first.id) to true), got)
        assertEquals(tmdb.ratingCalls.distinct(), tmdb.ratingCalls)
        assertTrue(tmdb.ratingCalls.size <= KidsRules.MAX_ASK)
    }

    @Test
    fun kidsFilmRowsPassByTheirQuery() {
        tmdb.discovers["movie"] = discoverPage(10, 11, show = false)
        stored("m|11", "PG-13")
        val r = repo()
        val family = KidsRows.browse(Page.MOVIES)[0]
        assertEquals(listOf(listOf("tt10") to true), r.answers(family))
        assertTrue(tmdb.ratingCalls.isEmpty())
        assertTrue(r.kidsPassed(film(10)))
    }

    @Test
    fun kidsShowRowsCheckEachShow() {
        tmdb.discovers["series"] = discoverPage(20, 21, show = true)
        tmdb.ratings["series|20"] = showRating("TV-Y")
        tmdb.ratings["series|21"] = showRating("TV-14")
        val r = repo()
        assertEquals(listOf(listOf("tt20") to true), r.answers(KidsRows.browse(Page.SHOWS)[0]))
        assertEquals(listOf("series|20", "series|21"), tmdb.ratingCalls.sorted())
    }

    @Test
    fun aKidsProfilesRows() {
        kids = false
        val r = repo()
        val normal = r.rows(Page.HOME)
        kids = true
        assertEquals(normal.filter { RowRules.isLibrary(it.source) } + KidsRows.browse(Page.HOME), r.rows(Page.HOME))
        assertTrue(r.kidsProfile())
    }

    @Test
    fun theHeaderShowsKidsTitles() {
        tmdb.discovers["movie"] = discoverPage(10, show = false)
        tmdb.discovers["series"] = discoverPage(20, show = true)
        tmdb.ratings["series|20"] = showRating("TV-G")
        val r = repo()
        var feed: List<String> = emptyList()
        r.header(Page.HOME) { feed = it.titles.map { t -> t.id } }
        assertEquals(listOf("tt10", "tt20"), feed)
    }

    @Test
    fun checkingATitle() {
        stored("m|1", "PG")
        stored("m|2", "PG-13")
        tmdb.ratingError = IOException("offline")
        val r = repo()
        val got = ArrayList<KidsVerdict>()
        for (t in listOf(film(1), film(2), film(3))) r.kidsCheck(t) { got += it }
        assertEquals(listOf(KidsVerdict.ALLOWED, KidsVerdict.DENIED, KidsVerdict.UNKNOWN), got)
        // Not on TMDB at all (a find that answered): none.
        tmdb.ratingError = null
        got.clear()
        r.kidsCheck(Title("tt99", Kind.MOVIE, "Unknown")) { got += it }
        assertEquals(listOf(KidsVerdict.DENIED), got)
        // A service's card has no ids: never.
        got.clear()
        r.kidsCheck(Title("service:netflix", Kind.MOVIE, "Netflix")) { got += it }
        assertEquals(listOf(KidsVerdict.DENIED), got)
    }

    @Test
    fun aFilmRowsPassIsCheckedStill() {
        tmdb.discovers["movie"] = discoverPage(10, show = false)
        tmdb.ratings["movie|10"] = filmRating("PG-13")
        val r = repo()
        r.answers(KidsRows.browse(Page.MOVIES)[0])
        val got = ArrayList<KidsVerdict>()
        r.kidsCheck(film(10)) { got += it }
        // Playable at once, then its own rating says no (stored: the row leaves it out next time).
        assertEquals(listOf(KidsVerdict.ALLOWED, KidsVerdict.DENIED), got)
        assertEquals(listOf(emptyList<String>() to true), r.answers(KidsRows.browse(Page.MOVIES)[0]))
    }

    @Test
    fun anotherProfileNeverChecks() {
        kids = false
        val got = ArrayList<KidsVerdict>()
        repo().kidsCheck(film(1)) { got += it }
        assertEquals(listOf(KidsVerdict.ALLOWED), got)
        assertTrue(tmdb.ratingCalls.isEmpty())
        assertEquals(0, store.reads)
    }

    @Test
    fun moreLikeThisPassesTheRule() {
        tmdb.details["movie|1"] = """{"id":1,"imdb_id":"tt1","title":"One",${filmRating("G").removePrefix("{\"id\":1,").removeSuffix("}")},
            "recommendations":{"results":[${item(30, false)},${item(31, false)}]},"similar":{"results":[]}}"""
        tmdb.ratings["movie|30"] = filmRating("PG")
        tmdb.ratings["movie|31"] = filmRating("R")
        kids = false
        val all = ArrayList<List<String>>()
        repo().moreLikeThis(film(1)) { cards, _ -> all += cards.map { it.title.id } }
        assertEquals(listOf(standInId(Kind.MOVIE, 30), standInId(Kind.MOVIE, 31)), all.last())
        assertTrue(tmdb.ratingCalls.isEmpty())

        kids = true
        val shown = ArrayList<Pair<List<String>, Boolean>>()
        // A cache of its own: the title's details are fetched again (they bring its rating).
        repo(cacheDir = "kids").moreLikeThis(film(1)) { cards, fresh -> shown += cards.map { it.title.id } to fresh }
        assertEquals(listOf(standInId(Kind.MOVIE, 30)) to true, shown.last())
        assertTrue(shown.none { standInId(Kind.MOVIE, 31) in it.first })
        // The title's own rating came with its details: no look-up of its own.
        assertEquals("G", store.rows["m|1"]?.first)
        assertFalse("movie|1" in tmdb.ratingCalls)
    }

    @Test
    fun glassHomesRowsUseWhatsStoredOnly() {
        stored("m|1", "PG")
        stored("m|2", "R")
        val r = repo()
        assertTrue(r.isKids("1"))
        assertTrue(r.kidsAllowedStored(film(1)))
        assertFalse(r.kidsAllowedStored(film(2)))
        assertFalse(r.kidsAllowedStored(film(3)))
        assertTrue(tmdb.ratingCalls.isEmpty())
    }

    private fun item(id: Int, show: Boolean): String {
        val name = if (show) "name" else "title"
        val date = if (show) "first_air_date" else "release_date"
        return """{"id":$id,"$name":"Title $id","poster_path":"/p$id.jpg","$date":"2020-01-01","vote_count":100}"""
    }

    private fun discoverPage(vararg ids: Int, show: Boolean): String =
        """{"page":1,"total_pages":1,"results":[${ids.joinToString(",") { item(it, show) }}]}"""
}
