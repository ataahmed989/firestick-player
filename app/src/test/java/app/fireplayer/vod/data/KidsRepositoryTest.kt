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

    /**
     * TMDB from what a test sets: ratings and details by "movie|1", discover pages by kind; any IMDb id is "tt" + id.
     * [ratingError] fails ratings and details alike (offline).
     */
    class RatingTmdb : TmdbSource {
        val ratings = HashMap<String, String>()
        val ratingCalls = ArrayList<String>()
        val detailCalls = ArrayList<String>()
        var ratingError: Throwable? = null
        /** Fails details alone (a title page's request), not ratings. */
        var detailsError: Throwable? = null
        val details = HashMap<String, String>()
        val discovers = HashMap<String, String>()
        val finds = HashMap<String, String>()

        @Synchronized
        override fun rating(kind: Kind, tmdbId: Int): String? {
            ratingCalls += "${kind.type}|$tmdbId"
            ratingError?.let { throw it }
            return ratings["${kind.type}|$tmdbId"]
        }

        @Synchronized
        override fun details(kind: Kind, tmdbId: Int): String? {
            detailCalls += "${kind.type}|$tmdbId"
            (detailsError ?: ratingError)?.let { throw it }
            return details["${kind.type}|$tmdbId"]
        }
        override fun find(imdbId: String): String = finds[imdbId] ?: """{"movie_results":[],"tv_results":[]}"""
        override fun trending(kind: Kind): String = """{"results":[]}"""
        override fun externalIds(kind: Kind, tmdbId: Int): String = """{"id":$tmdbId,"imdb_id":"tt$tmdbId"}"""
        /** A kind's page: "series|2" when set, else the kind's one page. */
        override fun discover(kind: Kind, params: List<Pair<String, String>>): String {
            val page = params.firstOrNull { it.first == "page" }?.second
            return discovers["${kind.type}|$page"] ?: discovers[kind.type] ?: "{}"
        }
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
    fun theBannerGetsAnyProfilesParentalRatingFromTheStoreOrOneLookUp() {
        kids = false
        stored("m|1", "PG")
        tmdb.ratings["movie|2"] = filmRating("R")
        tmdb.ratings["movie|3"] = filmRating("NR")
        val r = repo()
        val got = ArrayList<String>()
        for (t in listOf(film(1), film(2), film(2), film(3), Title("pv:9", Kind.MOVIE, "No ids"))) r.ageRating(t) { got += it }
        // Stored at once; R looked up once and kept; NR and a title TMDB can't know come as none (no badge).
        assertEquals(listOf("PG", "R", "R", "", ""), got)
        assertEquals(listOf("movie|2", "movie|3"), tmdb.ratingCalls)
        assertEquals("R", store.rows["m|2"]?.first)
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
        // TMDB not reached: tried again a minute on, not ten.
        now += KidsRules.UNREACHABLE_RETRY_MS
        assertEquals(listOf(listOf("tt1") to true), r.answers(row(Source.MyList)))
        assertEquals(2, tmdb.ratingCalls.size)
    }

    @Test
    fun aBadAnswerWaitsLonger() {
        tmdb.ratings["movie|1"] = "not json"
        val r = repo()
        r.list(film(1))
        r.answers(row(Source.MyList))
        now += KidsRules.UNREACHABLE_RETRY_MS
        r.answers(row(Source.MyList))
        assertEquals(1, tmdb.ratingCalls.size)
        now += KidsRules.FAILED_RETRY_MS
        r.answers(row(Source.MyList))
        assertEquals(2, tmdb.ratingCalls.size)
    }

    @Test
    fun tmdbNotReachedStopsTheRestOfTheAnswer() {
        tmdb.ratingError = IOException("timed out")
        val r = repo()
        r.list(film(1), film(2), film(3), film(4))
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.MyList)))
        // The first failed: the other three didn't each wait for their own timeout.
        assertEquals(1, tmdb.ratingCalls.size)
        // Try again asks at once.
        tmdb.ratingError = null
        (1..4).forEach { tmdb.ratings["movie|$it"] = filmRating("G") }
        r.kidsRetry()
        assertEquals(listOf("tt4", "tt3", "tt2", "tt1"), r.answers(row(Source.MyList)).last().first)
        assertEquals(5, tmdb.ratingCalls.size)
    }

    @Test
    fun cardsAreSentAsTheyPass() {
        val queue = ArrayList<Runnable>()
        val r = repo(ratings = Executor { queue += it })
        val films = (1..10).map { film(it) }
        r.list(*films.toTypedArray())
        films.forEach { tmdb.ratings["movie|${it.tmdbId}"] = filmRating("PG") }
        val got = ArrayList<Pair<List<String>, Boolean>>()
        r.load(row(Source.MyList), 0, 16) { cards, fresh -> got += cards.map { it.title.id } to fresh }
        assertTrue(got.isEmpty())
        // The first to pass goes out at once, not after all ten.
        queue[0].run()
        assertEquals(listOf(listOf("tt10") to false), got)
        // Then every few look-ups, and the whole answer, fresh, last.
        queue.drop(1).forEach { it.run() }
        assertEquals(films.reversed().map { it.id } to true, got.last())
        assertTrue("${got.size}", got.size in 3..4)
        assertTrue(got.dropLast(1).none { it.second })
    }

    @Test
    fun onlyALookUpNotReachingTmdbPausesTheOthers() {
        val r = repo()
        assertFalse(r.kidsWaiting())
        // A title page's details not read (TMDB timed out there): the rows' look-ups carry on.
        tmdb.detailsError = IOException("timed out")
        val got = ArrayList<Pair<KidsVerdict, Boolean>>()
        r.kidsCheck(film(5)) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.UNKNOWN to true), got)
        assertFalse(r.kidsWaiting())
        tmdb.ratings["movie|1"] = filmRating("G")
        r.list(film(1))
        assertEquals(listOf(listOf("tt1") to true), r.answers(row(Source.MyList)))
        // A look-up not reaching TMDB: the others wait a moment, and the pages know (an empty answer isn't the end).
        tmdb.ratingError = IOException("timed out")
        r.list(film(2), film(3))
        r.answers(row(Source.MyList))
        assertEquals(listOf("movie|1", "movie|3"), tmdb.ratingCalls)
        assertTrue(r.kidsWaiting())
        now += KidsRules.UNREACHABLE_RETRY_MS
        assertFalse(r.kidsWaiting())
        // Another profile never waits.
        kids = false
        assertFalse(repo().kidsWaiting())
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
        // The older answer's look-ups were skipped, each title asked once, and only the newer one's cards sent: the
        // one that passed (as it passed, then whole and fresh).
        assertEquals(listOf(first.id) to true, got.last())
        assertTrue(got.all { it.first == listOf(first.id) })
        assertEquals(tmdb.ratingCalls.distinct(), tmdb.ratingCalls)
        assertTrue(tmdb.ratingCalls.size <= KidsRules.MAX_ASK)
    }

    @Test
    fun kidsFilmRowsCheckEachFilm() {
        tmdb.discovers["movie"] = discoverPage(10, 11, 12, show = false)
        tmdb.ratings["movie|10"] = filmRating("G")
        stored("m|11", "PG-13")
        // TMDB's G-to-PG query matches a film on any of its US releases: PG on disc, PG-13 in cinemas. The cinemas' counts.
        tmdb.ratings["movie|12"] =
            """{"id":12,"release_dates":{"results":[{"iso_3166_1":"US","release_dates":[{"type":5,"certification":"PG"},{"type":3,"certification":"PG-13"}]}]}}"""
        val r = repo()
        val family = KidsRows.browse(Page.MOVIES)[0]
        // Sent as it passed, then whole.
        assertEquals(listOf(listOf("tt10") to false, listOf("tt10") to true), r.answers(family))
        assertEquals(listOf("movie|10", "movie|12"), tmdb.ratingCalls.sorted())
        assertTrue(r.kidsPassed(film(10)))
        assertFalse(r.kidsPassed(film(12)))
        assertFalse(r.kidsAllowedStored(film(12)))
    }

    @Test
    fun aFilmRowsTitleThatCouldntBeCheckedNeverShowsOrPlays() {
        tmdb.discovers["movie"] = discoverPage(10, show = false)
        tmdb.ratingError = IOException("offline")
        val r = repo()
        assertEquals(listOf(emptyList<String>() to true), r.answers(KidsRows.browse(Page.MOVIES)[0]))
        var feed: List<String>? = null
        r.header(Page.MOVIES) { feed = it.titles.map { t -> t.id } }
        assertTrue("$feed", feed.isNullOrEmpty())
        assertFalse(r.kidsPassed(film(10)))
        assertFalse(r.kidsAllowedStored(film(10)))
        // Its title page: TMDB still not reached, so it can't be checked, and it isn't played.
        r.kidsRetry()
        val got = ArrayList<Pair<KidsVerdict, Boolean>>()
        r.kidsCheck(film(10)) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.UNKNOWN to true), got)
        assertFalse(app.fireplayer.history.VodContinue.kidsMay(r, "1", film(10)))
    }

    @Test
    fun kidsShowRowsCheckEachShow() {
        tmdb.discovers["series"] = discoverPage(20, 21, show = true)
        tmdb.ratings["series|20"] = showRating("TV-Y")
        tmdb.ratings["series|21"] = showRating("TV-14")
        val r = repo()
        // Sent as it passed, then whole.
        assertEquals(listOf(listOf("tt20") to false, listOf("tt20") to true), r.answers(KidsRows.browse(Page.SHOWS)[0]))
        assertEquals(listOf("series|20", "series|21"), tmdb.ratingCalls.sorted())
    }

    @Test
    fun seeAllsPagesCheckEveryTitle() {
        // TMDB's pages of 20.
        val ids = (100 until 140).toList()
        tmdb.discovers["series|1"] = discoverPage(*ids.take(20).toIntArray(), show = true, page = 1, pages = 2)
        tmdb.discovers["series|2"] = discoverPage(*ids.drop(20).toIntArray(), show = true, page = 2, pages = 2)
        ids.forEach { tmdb.ratings["series|$it"] = showRating("TV-Y") }
        val r = repo()
        val got = ArrayList<Pair<List<String>, Boolean>>()
        r.load(KidsRows.browse(Page.SHOWS)[0], 0, 50) { cards, fresh -> got += cards.map { it.title.id } to fresh }
        // All 40 looked up and shown, not the first 20 alone.
        assertEquals(40, tmdb.ratingCalls.size)
        assertEquals(ids.map { "tt$it" } to true, got.last())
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
        tmdb.discovers["movie"] = discoverPage(10, 11, show = false)
        tmdb.discovers["series"] = discoverPage(20, show = true)
        tmdb.ratings["movie|10"] = filmRating("PG")
        tmdb.ratings["movie|11"] = filmRating("R")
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
        val got = ArrayList<Pair<KidsVerdict, Boolean>>()
        for (t in listOf(film(1), film(2), film(3))) r.kidsCheck(t) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.ALLOWED to true, KidsVerdict.DENIED to true, KidsVerdict.UNKNOWN to true), got)
        // Not on TMDB at all (a find that answered): none.
        tmdb.ratingError = null
        r.kidsRetry()
        got.clear()
        r.kidsCheck(Title("tt99", Kind.MOVIE, "Unknown")) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.DENIED to true), got)
        // A service's card has no ids: never.
        got.clear()
        r.kidsCheck(Title("service:netflix", Kind.MOVIE, "Netflix")) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.DENIED to true), got)
    }

    /** TMDB's details for film [id], with its US certification [rating]. */
    private fun filmDetails(id: Int, rating: String) =
        """{"id":$id,"imdb_id":"tt$id","title":"Film $id",${filmRating(rating).removePrefix("{\"id\":1,").removeSuffix("}")}}"""

    @Test
    fun aTitlePagesCheckReadsTheDetailsItAsksFor() {
        tmdb.details["movie|10"] = filmDetails(10, "PG-13")
        val r = repo()
        val got = ArrayList<Pair<KidsVerdict, Boolean>>()
        r.kidsCheck(film(10)) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.DENIED to true), got)
        // Read through the details the title page asks for too: one request, no look-up of its own.
        assertEquals(listOf("movie|10"), tmdb.detailCalls)
        assertTrue(tmdb.ratingCalls.isEmpty())
    }

    @Test
    fun aRatingThatSaysNoWinsOverARowsPass() {
        tmdb.discovers["movie"] = discoverPage(10, show = false)
        tmdb.ratings["movie|10"] = filmRating("PG")
        val r = repo()
        r.answers(KidsRows.browse(Page.MOVIES)[0])
        assertTrue(r.kidsPassed(film(10)))
        assertTrue(r.kidsAllowedStored(film(10)))
        // Its rating, read again once the one kept is too old (a library row): PG-13 now.
        now += KidsRules.FOUND_KEPT_MS
        r.list(film(10))
        tmdb.ratings["movie|10"] = filmRating("PG-13")
        r.answers(row(Source.MyList))
        assertFalse(r.kidsPassed(film(10)))
        assertFalse(r.kidsAllowedStored(film(10)))
        assertFalse(r.kidsRated(film(10)))
        // Glass Home's play of it is refused too.
        assertFalse(app.fireplayer.history.VodContinue.kidsMay(r, "1", film(10)))
        // A row's pass (its rating said yes this run) stands while a look-up fails.
        tmdb.discovers["movie"] = discoverPage(11, show = false)
        tmdb.ratings["movie|11"] = filmRating("G")
        r.answers(KidsRows.browse(Page.MOVIES)[1])
        now += KidsRules.FOUND_KEPT_MS
        val got = ArrayList<Pair<KidsVerdict, Boolean>>()
        tmdb.ratingError = IOException("offline")
        r.kidsCheck(film(11)) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.ALLOWED to false, KidsVerdict.ALLOWED to true), got)
    }

    @Test
    fun anotherProfileNeverChecks() {
        kids = false
        val got = ArrayList<Pair<KidsVerdict, Boolean>>()
        val r = repo()
        r.kidsCheck(film(1)) { v, final -> got += v to final }
        assertEquals(listOf(KidsVerdict.ALLOWED to true), got)
        assertTrue(r.kidsRated(film(1)))
        assertTrue(tmdb.ratingCalls.isEmpty())
        assertEquals(0, store.reads)
        assertTrue(app.fireplayer.history.VodContinue.kidsMay(r, "1", film(1)))
    }

    @Test
    fun aLibraryRowIsFilteredWholeBeforeItsCut() {
        // 30 films in My List, newest first; 5 of the first 16 rated PG-13.
        val films = (1..30).map { film(it) }
        val denied = setOf(30, 28, 25, 22, 20)
        films.forEach { stored("m|${it.tmdbId}", if (it.tmdbId in denied) "PG-13" else "PG") }
        val r = repo()
        r.list(*films.toTypedArray())
        val allowed = films.reversed().filter { it.tmdbId !in denied }.map { it.id }
        // A row's 16 are 16 that may show, so it has See all; the grid's pages go on from there.
        assertEquals(listOf(allowed.take(16) to true), r.answers(row(Source.MyList)))
        val page = ArrayList<Pair<List<String>, Boolean>>()
        r.load(row(Source.MyList), 16, 50) { cards, fresh -> page += cards.map { it.title.id } to fresh }
        assertEquals(listOf(allowed.drop(16) to true), page)
        assertTrue(tmdb.ratingCalls.isEmpty())
    }

    @Test
    fun aLibraryGridLooksUpAsFarAsItsPage() {
        val films = (1..60).map { film(it) }
        films.forEach { tmdb.ratings["movie|${it.tmdbId}"] = filmRating("G") }
        val r = repo()
        r.list(*films.toTypedArray())
        val got = ArrayList<Pair<List<String>, Boolean>>()
        r.load(row(Source.MyList), 0, 50) { cards, fresh -> got += cards.map { it.title.id } to fresh }
        assertEquals(50, tmdb.ratingCalls.size)
        assertEquals(films.reversed().take(50).map { it.id } to true, got.last())
        // A partial answer whose cut is still empty isn't sent: the grid would take it for the end.
        got.clear()
        val later = (61..70).map { film(it) }
        later.forEach { tmdb.ratings["movie|${it.tmdbId}"] = filmRating("G") }
        r.list(*later.toTypedArray())
        r.load(row(Source.MyList), 50, 50) { cards, fresh -> got += cards.map { it.title.id } to fresh }
        assertTrue(got.none { it.first.isEmpty() && !it.second })
        assertEquals(films.reversed().drop(40).map { it.id } to true, got.last())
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

    private fun discoverPage(vararg ids: Int, show: Boolean, page: Int = 1, pages: Int = 1): String =
        """{"page":$page,"total_pages":$pages,"results":[${ids.joinToString(",") { item(it, show) }}]}"""
}
