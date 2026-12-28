package app.fireplayer.vod.data

import app.fireplayer.subs.Tmdb
import app.fireplayer.vod.Card
import app.fireplayer.vod.HeaderFeed
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Page
import app.fireplayer.vod.RowSpec
import app.fireplayer.vod.RowStyle
import app.fireplayer.vod.Source
import app.fireplayer.vod.Title
import app.fireplayer.vod.TitleDetails
import app.fireplayer.vod.standInId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DefaultVodRepositoryTest {

    private val dir: File = Files.createTempDirectory("vodrepo").toFile()
    private var now = Instant.parse("2026-11-18T12:00:00Z").toEpochMilli()
    private val direct = Executor { it.run() }
    private var main: Executor = direct
    private var key = ""
    private val http = FakeHttp()
    private val tmdb = FakeTmdb()
    private val ids = MemoryIdStore()
    private val library = MemoryLibraryStore()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** Answers from fixtures by address; anything else fails like a TV without a network. */
    class FakeHttp : Http {
        val answers = HashMap<String, String>()
        val asked = ArrayList<String>()
        var gate: CountDownLatch? = null

        @Synchronized private fun note(url: String) {
            asked += url
        }

        override fun get(url: String): String {
            note(url)
            gate?.await(5, TimeUnit.SECONDS)
            return answers[url] ?: throw IOException("offline")
        }

        fun count(url: String) = synchronized(this) { asked.count { it == url } }
    }

    /** TMDB from fixtures: the trending lists and the external ids table; title details and finds as set by a test. */
    class FakeTmdb : TmdbSource {
        var trendingCalls = 0
        val idCalls = ArrayList<Int>()
        var trendingError: Throwable? = null
        var idsError: Throwable? = null
        private val map = Fixtures.externalIds()
        /** Details answers by "movie|693134" / "series|33880"; a missing one answers 404 (null). */
        val details = HashMap<String, String>()
        val detailsCalls = ArrayList<String>()
        var detailsError: Throwable? = null
        /** Find answers by IMDb id; a missing one finds nothing. */
        val finds = HashMap<String, String>()
        val findCalls = ArrayList<String>()

        @Synchronized
        override fun details(kind: Kind, tmdbId: Int): String? {
            detailsCalls += "${kind.type}|$tmdbId"
            detailsError?.let { throw it }
            return details["${kind.type}|$tmdbId"]
        }

        @Synchronized
        override fun find(imdbId: String): String {
            findCalls += imdbId
            detailsError?.let { throw it }
            return finds[imdbId] ?: """{"movie_results":[],"tv_results":[]}"""
        }

        override fun trending(kind: Kind): String {
            trendingCalls++
            trendingError?.let { throw it }
            return Fixtures.text(if (kind == Kind.MOVIE) "tmdb_trending_movie_week.json" else "tmdb_trending_tv_week.json")
        }

        override fun externalIds(kind: Kind, tmdbId: Int): String? {
            idCalls += tmdbId
            idsError?.let { throw it }
            val table = map.getValue(if (kind == Kind.MOVIE) "movie" else "tv")
            if (!table.containsKey(tmdbId)) return null
            val imdb = table[tmdbId]
            return if (imdb == null) Fixtures.text("tmdb_external_ids_no_imdb.json") else """{"id":$tmdbId,"imdb_id":"$imdb"}"""
        }
    }

    private fun repo() = DefaultVodRepository(
        http = http,
        tmdb = tmdb,
        tmdbKey = { key },
        cache = JsonCache(File(dir, "vod")) { now },
        idStore = ids,
        libraryStore = library,
        main = Executor { main.execute(it) },
        io = direct,
        net = direct,
        lookups = direct,
        clock = { now },
    )

    private val movieTop = Cinemeta.catalogUrl(Kind.MOVIE, "top", null, 0)
    private val seriesTop = Cinemeta.catalogUrl(Kind.SERIES, "top", null, 0)

    private fun row(source: Source, style: RowStyle = RowStyle.POSTER) = RowSpec("test", "Test", style, source)

    /** Every answer a load gives: (ids, fresh). */
    private fun DefaultVodRepository.answers(row: RowSpec, skip: Int = 0, limit: Int = 16): List<Pair<List<String>, Boolean>> {
        val out = ArrayList<Pair<List<String>, Boolean>>()
        load(row, skip, limit) { cards, fresh -> out += cards.map { it.title.id } to fresh }
        return out
    }

    private fun DefaultVodRepository.cards(row: RowSpec): List<Card> {
        var last: List<Card> = emptyList()
        load(row, 0, 15) { cards, _ -> last = cards }
        return last
    }

    private fun DefaultVodRepository.feeds(page: Page): List<HeaderFeed> {
        val out = ArrayList<HeaderFeed>()
        header(page) { out += it }
        return out
    }

    private val popularIds by lazy {
        Cinemeta.parseCatalog(Fixtures.text("cinemeta_catalog_movie_top.json"), Kind.MOVIE, "top", null, 2026).titles.map { it.id }
    }

    @Test
    fun aRowIsFetchedOnceThenAnsweredFromTheCacheUntilItIsOld() {
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val popular = row(Source.Catalog(Kind.MOVIE, "top"))
        // Nothing cached: one answer, fresh.
        assertEquals(listOf(popularIds to true), repo().answers(popular))
        assertEquals(1, http.count(movieTop))
        // FirePlayer opened again: straight from the disk, no fetch.
        assertEquals(listOf(popularIds to true), repo().answers(popular))
        assertEquals(1, http.count(movieTop))
        // Four hours on: the old cards at once, then the refreshed ones.
        now += 4 * 3600_000L
        val r = repo()
        assertEquals(listOf(popularIds to false, popularIds to true), r.answers(popular))
        assertEquals(2, http.count(movieTop))
        // Fewer asked for: fewer given.
        assertEquals(listOf(popularIds.take(3) to true), r.answers(popular, limit = 3))
    }

    @Test
    fun aPageMadeAheadLoadsFromTheDiskAndNetworkWithoutKeepingInMemory() {
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val popular = row(Source.Catalog(Kind.MOVIE, "top"))
        val r = repo()
        val ahead = ArrayList<Pair<List<String>, Boolean>>()
        r.loadAhead(popular, 16) { cards, fresh -> ahead += cards.map { it.title.id } to fresh }
        // The same answer as a shown page's, fetched once and put on disk; its ids learnt in the store all the same.
        assertEquals(listOf(popularIds to true), ahead)
        assertEquals(1, http.count(movieTop))
        assertTrue(ids.size > 0)
        // Not held in memory: with the disk copy gone, the same repository has to fetch it again.
        File(dir, "vod").deleteRecursively()
        assertEquals(listOf(popularIds to true), r.answers(popular))
        assertEquals(2, http.count(movieTop))
        // A shown page's load keeps it: the disk copy gone again, nothing is fetched.
        File(dir, "vod").deleteRecursively()
        assertEquals(listOf(popularIds to true), r.answers(popular))
        assertEquals(2, http.count(movieTop))
        // Read from the disk ahead (fresh there, another start of FirePlayer put it there): nothing fetched, and still
        // not held.
        repo().answers(popular)
        assertEquals(3, http.count(movieTop))
        val r3 = repo()
        val read = ArrayList<Pair<List<String>, Boolean>>()
        r3.loadAhead(popular, 16) { cards, fresh -> read += cards.map { it.title.id } to fresh }
        assertEquals(listOf(popularIds to true), read)
        assertEquals(3, http.count(movieTop))
        File(dir, "vod").deleteRecursively()
        r3.answers(popular)
        assertEquals(4, http.count(movieTop))
    }

    @Test
    fun aHeaderMadeAheadKeepsNothingInMemory() {
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val r = repo()
        val feeds = ArrayList<HeaderFeed>()
        // No TMDB key: Cinemeta's Popular.
        r.headerAhead(Page.MOVIES) { feeds += it }
        assertEquals(1, http.count(movieTop))
        assertTrue(feeds.isNotEmpty())
        // The same feed a shown page gets, read from the disk.
        assertEquals(repo().feeds(Page.MOVIES).last(), feeds.last())
        assertEquals(1, http.count(movieTop))
        // Not held: its disk copy gone, the same repository fetches it again; the shown page's header holds it.
        File(dir, "vod").deleteRecursively()
        assertEquals(feeds.last(), r.feeds(Page.MOVIES).last())
        assertEquals(2, http.count(movieTop))
        File(dir, "vod").deleteRecursively()
        r.feeds(Page.MOVIES)
        assertEquals(2, http.count(movieTop))
    }

    @Test
    fun aFailureWithNothingCachedIsOneEmptyFreshAnswer() {
        assertEquals(listOf(emptyList<String>() to true), repo().answers(row(Source.Catalog(Kind.MOVIE, "top"))))
    }

    @Test
    fun aFailureKeepsTheOldCards() {
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val popular = row(Source.Catalog(Kind.MOVIE, "top"))
        repo().answers(popular)
        now += 5 * 3600_000L
        http.answers.clear()
        assertEquals(listOf(popularIds to false, popularIds to true), repo().answers(popular))
    }

    @Test
    fun aCancelledLoadSaysNothing() {
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val queue = ArrayList<Runnable>()
        main = Executor { queue += it }
        val r = repo()
        var called = 0
        val cancel = r.load(row(Source.Catalog(Kind.MOVIE, "top"))) { _, _ -> called++ }
        val header = r.header(Page.MOVIES) { called++ }
        val genres = r.genres(Kind.MOVIE) { called++ }
        cancel.cancel()
        header.cancel()
        genres.cancel()
        queue.forEach { it.run() }
        assertEquals(0, called)
    }

    @Test
    fun seeAllStepsByFiftyUntilAnEmptyPage() {
        val shows = Source.Catalog(Kind.SERIES, "top")
        http.answers[seriesTop] = Fixtures.text("cinemeta_catalog_series_top.json")
        http.answers[Cinemeta.catalogUrl(Kind.SERIES, "top", null, 50)] = Fixtures.text("cinemeta_catalog_last_page.json")
        http.answers[Cinemeta.catalogUrl(Kind.SERIES, "top", null, 100)] = Fixtures.text("cinemeta_catalog_end.json")
        val r = repo()
        assertEquals(listOf(listOf("tt7631058", "tt8014982", "tt31510819", "tt23112594") to true), r.answers(row(shows), 0, 50))
        assertEquals(listOf(listOf("tt36885662", "tt32536168", "tt33501959", "tt9169516") to true), r.answers(row(shows), 50, 50))
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(shows), 100, 50))
        // A request across two pages stops at the last one.
        assertEquals(8, r.answers(row(shows), 0, 100).last().first.size)
        assertEquals(1, http.count(Cinemeta.catalogUrl(Kind.SERIES, "top", null, 50)))
    }

    @Test
    fun genresAndYearsFollowTheirSources() {
        // "New" always asks for a year; a genre chip's See all filters Popular.
        val r = repo()
        r.answers(row(Source.Catalog(Kind.MOVIE, "year", "2026")))
        r.answers(row(Source.Catalog(Kind.MOVIE, "year")))
        r.answers(row(Source.Catalog(Kind.SERIES, "top", "Reality-TV")))
        assertEquals(2, http.count("https://v3-cinemeta.strem.io/catalog/movie/year/genre=2026.json"))
        assertEquals(1, http.count("https://v3-cinemeta.strem.io/catalog/series/top/genre=Reality-TV.json"))
    }

    @Test
    fun withoutAKeyThereIsNoTop10AndHeadersRotatePopular() {
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        http.answers[seriesTop] = Fixtures.text("cinemeta_catalog_series_top.json")
        val r = repo()
        assertFalse(r.hasTmdbKey())
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.Trending(Kind.MOVIE), RowStyle.RANKED)))
        assertEquals(0, tmdb.trendingCalls)
        val movies = r.feeds(Page.MOVIES)
        assertEquals(listOf(popularIds), movies.map { f -> f.titles.map { it.id } })
        val home = r.feeds(Page.HOME).single().titles.map { it.id }
        val shows = listOf("tt7631058", "tt8014982", "tt31510819", "tt23112594")
        assertEquals(TmdbTrending.interleave(popularIds, shows), home)
        assertEquals(10, home.size)
        assertEquals(popularIds[0], home[0])
        assertEquals(shows[0], home[1])
    }

    @Test
    fun theTop10UsesTheFewestCallsAndKeepsWhatItLearns() {
        key = "0123456789abcdef0123456789abcdef"
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val top10 = row(Source.Trending(Kind.MOVIE), RowStyle.RANKED)
        val r = repo()
        assertTrue(r.hasTmdbKey())
        val first = r.answers(top10, 0, 15)
        assertEquals(listOf(Fixtures.expectedTop10("movie") to true), first)
        // One list; Cinemeta's Popular page knew 8 of the ids; one lookup found none, so one more was asked.
        assertEquals(1, tmdb.trendingCalls)
        assertEquals(listOf(999999901, 950028, 969681), tmdb.idCalls)

        val cards = r.cards(top10)
        assertEquals((1..10).toList(), cards.map { it.rank })
        val odyssey = cards[0].title
        assertEquals("8.4", odyssey.imdbRating)
        assertEquals("https://image.tmdb.org/t/p/w1280/synthMovieBackdrop00.jpg", odyssey.background)
        // Not on Cinemeta's page and no meta reachable: made from TMDB's list.
        val invite = cards[8].title
        assertEquals("The Invite", invite.name)
        assertEquals("https://images.metahub.space/poster/small/tt14173636/img", invite.poster)
        assertEquals(950028, invite.tmdbId)
        // "Primetime" has no TMDB backdrop: Cinemeta's.
        assertEquals("https://images.metahub.space/background/medium/tt34206385/img", cards[4].title.background)

        // Fresh for 6 hours: no calls.
        assertEquals(listOf(Fixtures.expectedTop10("movie") to true), repo().answers(top10, 0, 15))
        assertEquals(1, tmdb.trendingCalls)
        // Then the old list at once and a new one; ids already known cost nothing, the miss is still remembered.
        now += 6 * 3600_000L
        val expected = Fixtures.expectedTop10("movie")
        assertEquals(listOf(expected to false, expected to true), repo().answers(top10, 0, 15))
        assertEquals(2, tmdb.trendingCalls)
        assertEquals(3, tmdb.idCalls.size)
        // Two days later TMDB is asked about the title without an IMDb id again.
        now += IdMap.MISS_KEPT_MS
        repo().answers(top10, 0, 15)
        assertEquals(listOf(999999901, 950028, 969681, 999999901), tmdb.idCalls)
        // The key is never written anywhere in the cache.
        assertTrue(File(dir, "vod").listFiles()!!.none { it.readText().contains(key) })
    }

    @Test
    fun aRefusedKeyHidesTop10UntilTheKeyChanges() {
        key = "0123456789abcdef0123456789abcdef"
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        tmdb.trendingError = Tmdb.HttpError(401, "TMDB didn't accept this key")
        val top10 = row(Source.Trending(Kind.MOVIE), RowStyle.RANKED)
        val r = repo()
        assertEquals(listOf(emptyList<String>() to true), r.answers(top10))
        assertFalse(r.hasTmdbKey())
        // Not asked again, also after FirePlayer restarts.
        repo().answers(top10)
        assertEquals(1, tmdb.trendingCalls)
        assertFalse(repo().hasTmdbKey())
        // The header shows Cinemeta's Popular.
        assertEquals(popularIds, r.feeds(Page.MOVIES).last().titles.map { it.id })
        assertTrue(File(dir, "vod").listFiles()!!.none { it.readText().contains(key) })
        // A new key is tried.
        key = "fedcba9876543210fedcba9876543210"
        tmdb.trendingError = null
        assertTrue(r.hasTmdbKey())
        assertEquals(Fixtures.expectedTop10("movie"), r.answers(top10, 0, 15).last().first)
    }

    @Test
    fun tooManyRequestsKeepsTheOldListAndPauses() {
        key = "0123456789abcdef0123456789abcdef"
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        val top10 = row(Source.Trending(Kind.MOVIE), RowStyle.RANKED)
        repo().answers(top10, 0, 15)
        now += 7 * 3600_000L
        tmdb.trendingError = Tmdb.HttpError(429, "Your request count is over the allowed limit")
        val r = repo()
        val expected = Fixtures.expectedTop10("movie")
        assertEquals(listOf(expected to false, expected to true), r.answers(top10, 0, 15))
        assertEquals(2, tmdb.trendingCalls)
        // Paused: the old list, without asking.
        assertEquals(listOf(expected to false, expected to true), r.answers(top10, 0, 15))
        assertEquals(2, tmdb.trendingCalls)
    }

    @Test
    fun lookupsFailingPartWayGiveWhatIsKnownForAWhile() {
        key = "0123456789abcdef0123456789abcdef"
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        tmdb.idsError = IOException("offline")
        val top10 = row(Source.Trending(Kind.MOVIE), RowStyle.RANKED)
        // The 8 Cinemeta knew, ranked without gaps.
        assertEquals(listOf(popularIds to true), repo().answers(top10, 0, 15))
        // Asked again after a few minutes, not 6 hours.
        tmdb.idsError = null
        now += DefaultVodRepository.RETRY_MS
        assertEquals(Fixtures.expectedTop10("movie"), repo().answers(top10, 0, 15).last().first)
    }

    @Test
    fun aTop10ForBothRanksFilmsAndSeriesInTurn() {
        val both = row(Source.Trending(null), RowStyle.RANKED)
        // Without a key: none, as for one kind.
        assertEquals(listOf(emptyList<String>() to true), repo().answers(both))
        key = "0123456789abcdef0123456789abcdef"
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        http.answers[seriesTop] = Fixtures.text("cinemeta_catalog_series_top.json")
        val r = repo()
        val answers = r.answers(both, 0, 15)
        assertEquals(TmdbTrending.interleave(Fixtures.expectedTop10("movie"), Fixtures.expectedTop10("tv")), answers.last().first)
        assertTrue(answers.last().second)
        assertEquals((1..10).toList(), r.cards(both).map { it.rank })
    }

    @Test
    fun rowsFollowSettingsRows() {
        val store = RowLayoutStore.Memory()
        val r = DefaultVodRepository(http, tmdb, { key }, JsonCache(File(dir, "vod")) { now }, ids, library,
            main = direct, io = direct, net = direct, lookups = direct, clock = { now }, rowStore = store)
        var told = 0
        r.addRowsListener { told++ }
        r.rowSettings.setOn(Page.MOVIES, "movies.featured", false)
        assertTrue(r.rowSettings.add(Page.MOVIES, RowLayouts.addedKey(Page.MOVIES, "genre.movie.Action")))
        assertEquals(2, told)
        val keys = r.rows(Page.MOVIES).map { it.key }
        assertFalse("movies.featured" in keys)
        assertEquals("movies.add.genre.movie.Action", keys.last())
        // Kept: a new repository reads the same rows.
        val again = DefaultVodRepository(http, tmdb, { key }, JsonCache(File(dir, "vod")) { now }, ids, library,
            main = direct, io = direct, net = direct, lookups = direct, clock = { now }, rowStore = store)
        assertEquals(keys, again.rows(Page.MOVIES).map { it.key })
        // Other pages untouched.
        assertEquals(PageRows.rows(Page.HOME, 2026).map { it.key }, again.rows(Page.HOME).map { it.key })
    }

    @Test
    fun homesHeaderMixesBothTop10s() {
        key = "0123456789abcdef0123456789abcdef"
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        http.answers[seriesTop] = Fixtures.text("cinemeta_catalog_series_top.json")
        val feeds = repo().feeds(Page.HOME)
        assertEquals(1, feeds.size)
        assertEquals(
            TmdbTrending.interleave(Fixtures.expectedTop10("movie"), Fixtures.expectedTop10("tv")),
            feeds.single().titles.map { it.id },
        )
        assertEquals(Fixtures.expectedTop10("tv"), repo().feeds(Page.SHOWS).single().titles.map { it.id })
    }

    @Test
    fun theLibraryReachesListenersAndRows() {
        val r = repo()
        var heard = 0
        val listener: () -> Unit = { heard++ }
        r.addLibraryListener(listener)
        val film = Title("tt33764258", Kind.MOVIE, "The Odyssey")
        r.setInMyList(film, true)
        assertEquals(1, heard)
        assertTrue(r.inMyList(film.id))
        assertEquals(listOf(listOf(film.id) to true), r.answers(row(Source.MyList)))
        r.library.recordProgress(film, null, 10 * 60_000L, 100 * 60_000L)
        assertEquals(listOf(listOf(film.id) to true), r.answers(row(Source.ContinueWatching(null), RowStyle.WIDE)))
        assertEquals("1h 30m left", r.cards(row(Source.ContinueWatching(Kind.MOVIE), RowStyle.WIDE)).single().caption)
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.ContinueWatching(Kind.SERIES), RowStyle.WIDE)))
        r.removeFromContinueWatching(film.id)
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.ContinueWatching(null), RowStyle.WIDE)))
        r.setWatched(film, true)
        assertTrue(r.isWatched(film.id))
        assertEquals(4, heard)
        r.removeLibraryListener(listener)
        r.setInMyList(film, false)
        assertEquals(4, heard)
        // Next Episodes is empty until playback records some.
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.NextEpisodes())))
    }

    @Test
    fun genresComeFromTheManifestOrTheBuiltInList() {
        val r = repo()
        val offline = ArrayList<List<String>>()
        r.genres(Kind.SERIES) { offline += it }
        assertEquals(listOf(Cinemeta.SERIES_GENRES), offline)
        http.answers[Cinemeta.manifestUrl()] = """{"catalogs":[{"type":"series","id":"top","extra":[{"name":"genre","options":["Drama","Comedy"]}]}]}"""
        val got = ArrayList<List<String>>()
        r.genres(Kind.SERIES) { got += it }
        assertEquals(listOf(Cinemeta.SERIES_GENRES, listOf("Drama", "Comedy")), got)
        // Stored for a day: at once, without asking.
        val asked = http.count(Cinemeta.manifestUrl())
        val again = ArrayList<List<String>>()
        repo().genres(Kind.SERIES) { again += it }
        assertEquals(listOf(listOf("Drama", "Comedy")), again)
        assertEquals(asked, http.count(Cinemeta.manifestUrl()))
    }

    @Test
    fun newIsTheNewestYearCinemetaHas() {
        now = Instant.parse("2027-01-01T12:00:00Z").toEpochMilli()
        val r = repo()
        // Nothing known: this year.
        assertEquals("New in 2027", r.rows(Page.MOVIES).single { it.key == "movies.new" }.label)
        http.answers[Cinemeta.manifestUrl()] = Fixtures.text("cinemeta_manifest.json")
        val rows = repo().rows(Page.SHOWS)
        val new = rows.single { it.key == "shows.new" }
        assertEquals("New in 2026", new.label)
        assertEquals(Source.Catalog(Kind.SERIES, "year", "2026"), new.source)
        assertNull(rows.firstOrNull { it.label == "New in 2027" })
    }

    @Test
    fun aPageAskedForByTwoRowsAtOnceIsFetchedOnce() {
        http.answers[movieTop] = Fixtures.text("cinemeta_catalog_movie_top.json")
        http.gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val r = DefaultVodRepository(http, tmdb, { key }, JsonCache(File(dir, "vod")) { now }, ids, library,
                main = direct, io = direct, net = pool, lookups = pool, clock = { now })
            val done = CountDownLatch(2)
            val sizes = java.util.Collections.synchronizedList(ArrayList<Int>())
            repeat(2) {
                r.load(row(Source.Catalog(Kind.MOVIE, "top"))) { cards, fresh ->
                    if (fresh) {
                        sizes += cards.size
                        done.countDown()
                    }
                }
            }
            Thread.sleep(100)
            http.gate!!.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(8, 8), sizes.toList())
            assertEquals(1, http.count(movieTop))
        } finally {
            pool.shutdownNow()
        }
    }

    // ---- My List and Search tabs ----

    @Test
    fun myListRowsHoldOneKindEachTheLatestAddedFirst() {
        val r = repo()
        val first = Title("tt0000011", Kind.MOVIE, "One")
        val series = Title("tt0000012", Kind.SERIES, "Two")
        val latest = Title("tt0000013", Kind.MOVIE, "Three")
        r.setInMyList(first, true)
        now += 1_000
        r.setInMyList(series, true)
        now += 1_000
        r.setInMyList(latest, true)
        assertEquals(listOf(listOf(latest.id, first.id) to true), r.answers(row(Source.MyListOf(Kind.MOVIE))))
        assertEquals(listOf(listOf(series.id) to true), r.answers(row(Source.MyListOf(Kind.SERIES))))
        r.setInMyList(series, false)
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.MyListOf(Kind.SERIES))))
    }

    @Test
    fun aSearchIsAskedOnceKeptAFewMinutesAndNeverForBlankWords() {
        val url = Cinemeta.searchUrl(Kind.MOVIE, "dune")
        assertEquals("${Cinemeta.BASE}/catalog/movie/top/search=dune.json", url)
        http.answers[url] = """{"metas":[{"id":"tt1160419","type":"movie","name":"Dune"},""" +
            """{"id":"tt15239678","type":"movie","name":"Dune: Part Two"}]}"""
        val r = repo()
        val spec = row(Source.Search(Kind.MOVIE, " dune "))
        val found = listOf("tt1160419", "tt15239678")
        assertEquals(listOf(found to true), r.answers(spec))
        assertEquals(listOf(found to true), r.answers(spec))
        assertEquals(1, http.count(url))
        // A few minutes on, asked again; offline then, the older answer stays.
        now += Cinemeta.SEARCH_FRESH_MS + 1
        http.answers.remove(url)
        assertEquals(listOf(found to true), r.answers(spec))
        assertEquals(2, http.count(url))
        // Never kept on disk: a new start asks again (and offline finds nothing).
        assertEquals(listOf(emptyList<String>() to true), repo().answers(spec))
        val asked = http.asked.size
        assertEquals(listOf(emptyList<String>() to true), r.answers(row(Source.Search(Kind.SERIES, "   "))))
        assertEquals(asked, http.asked.size)
    }

    @Test
    fun aSearchCancelledBeforeItsTurnIsNeverSent() {
        val url = Cinemeta.searchUrl(Kind.SERIES, "bear")
        http.answers[url] = """{"metas":[{"id":"tt14452776","type":"series","name":"The Bear"}]}"""
        val queued = ArrayList<Runnable>()
        val r = DefaultVodRepository(
            http = http,
            tmdb = tmdb,
            tmdbKey = { key },
            cache = JsonCache(File(dir, "vod")) { now },
            idStore = ids,
            libraryStore = library,
            main = direct,
            io = direct,
            net = Executor { queued += it },
            lookups = direct,
            clock = { now },
        )
        var heard = 0
        r.load(row(Source.Search(Kind.SERIES, "bear")), 0, 16) { _, _ -> heard++ }.cancel()
        queued.forEach { it.run() }
        assertEquals(0, heard)
        assertEquals(0, http.count(url))
    }

    // ---- A banner's facts (headerTitle) ----

    /** The Bear as a service's row makes it from TMDB's list: its year and TMDB's story only. */
    private val bearFromTmdb = Title("tt14452776", Kind.SERIES, "The Bear", year = "2022", logo = "logo", description = "TMDB's story", tmdbId = 136315)
    private val bearMeta = """{"meta":{"id":"tt14452776","type":"series","name":"The Bear","releaseInfo":"2022–2026",""" +
        """"description":"Cinemeta's story","imdbRating":"8.5","genres":["Comedy","Drama"],"runtime":"35 min"}}"""

    @Test
    fun aBannersShowMadeFromTmdbGetsCinemetasFactsOnceThenFromMemory() {
        val url = Cinemeta.metaUrl(Kind.SERIES, "tt14452776")
        http.answers[url] = bearMeta
        val r = repo()
        var got: Title? = null
        r.headerTitle(bearFromTmdb) { got = it }
        assertEquals("2022–2026", got?.year)
        assertEquals(listOf("Comedy", "Drama"), got?.genres)
        assertEquals("8.5", got?.imdbRating)
        assertEquals("35 min", got?.runtime)
        // What the banner shows already stays.
        assertEquals("TMDB's story", got?.description)
        assertEquals("logo", got?.logo)
        // Asked again (the next turn, My List chosen again): what's known, no second call.
        got = null
        r.headerTitle(bearFromTmdb) { got = it }
        assertEquals("2022–2026", got?.year)
        assertEquals(1, http.count(url))
    }

    @Test
    fun aTitleWithItsFactsIsNeverAskedForAndNothingFoundIsNoAnswer() {
        val r = repo()
        var heard = 0
        r.headerTitle(bearFromTmdb.copy(genres = listOf("Drama"), imdbRating = "8.5")) { heard++ }
        // Offline: Cinemeta can't be asked, and the banner keeps what it shows.
        r.headerTitle(bearFromTmdb) { heard++ }
        assertEquals(0, heard)
        assertEquals(1, http.count(Cinemeta.metaUrl(Kind.SERIES, "tt14452776")))
    }

    @Test
    fun aStandInsFactsComeByTheImdbIdItsTmdbDetailsGive() {
        key = "0123456789abcdef0123456789abcdef"
        tmdb.details["series|136315"] = """{"id":136315,"name":"The Bear","external_ids":{"imdb_id":"tt14452776"}}"""
        http.answers[Cinemeta.metaUrl(Kind.SERIES, "tt14452776")] = bearMeta
        val r = repo()
        var got: Title? = null
        r.headerTitle(bearFromTmdb.copy(id = standInId(Kind.SERIES, 136315))) { got = it }
        assertEquals(standInId(Kind.SERIES, 136315), got?.id)
        assertEquals(listOf("Comedy", "Drama"), got?.genres)
    }

    // ---- A banner's story when Cinemeta has none ----

    /** A new show as Continue Watching has it: Cinemeta's facts, and no story (it said "Plot unknown."). */
    private val newShow = Title("tt0000200", Kind.SERIES, "New Show", year = "2026–", genres = listOf("Fantasy"), tmdbId = 200)
    private val newShowMeta = """{"meta":{"id":"tt0000200","type":"series","name":"New Show","releaseInfo":"2026–",""" +
        """"description":"Plot unknown.","genres":["Fantasy"],"moviedb_id":200}}"""
    private val newShowTmdb = """{"id":200,"name":"New Show","overview":"TMDB's story","external_ids":{"imdb_id":"tt0000200"}}"""

    @Test
    fun aBannerHasItsTitlePagesStoryWhenCinemetaHasNone() {
        key = "0123456789abcdef0123456789abcdef"
        tmdb.details["series|200"] = newShowTmdb
        http.answers[Cinemeta.metaUrl(Kind.SERIES, "tt0000200")] = newShowMeta
        val r = repo()
        var page: TitleDetails? = null
        r.details(newShow) { d, _ -> page = d }
        assertEquals("TMDB's story", page?.story?.value)
        val asked = tmdb.detailsCalls.size
        // The banner has the same one, and its facts as they were; nothing more is asked of anyone.
        var got: Title? = null
        r.headerTitle(newShow) { got = it }
        assertEquals(newShow.copy(description = "TMDB's story"), got)
        // So it does after a restart, days later and offline, from what the title page stored.
        now += 5 * 24 * 3600_000L
        tmdb.detailsError = IOException("offline")
        got = null
        repo().headerTitle(newShow) { got = it }
        assertEquals("TMDB's story", got?.description)
        assertEquals(asked, tmdb.detailsCalls.size)
        assertEquals(1, http.count(Cinemeta.metaUrl(Kind.SERIES, "tt0000200")))
    }

    @Test
    fun aBannersStoryIsAskedForOnceWhenItsTitlePageWasNeverOpened() {
        key = "0123456789abcdef0123456789abcdef"
        tmdb.details["series|200"] = newShowTmdb
        val r = repo()
        var got: Title? = null
        r.headerTitle(newShow) { got = it }
        assertEquals("TMDB's story", got?.description)
        got = null
        r.headerTitle(newShow) { got = it }
        assertEquals("TMDB's story", got?.description)
        assertEquals(listOf("series|200"), tmdb.detailsCalls)
        // By its IMDb id alone too: found once.
        tmdb.finds["tt0000200"] = """{"movie_results":[],"tv_results":[{"id":200}]}"""
        got = null
        r.headerTitle(newShow.copy(tmdbId = null)) { got = it }
        assertEquals("TMDB's story", got?.description)
        assertEquals(listOf("series|200"), tmdb.detailsCalls)
        assertEquals(0, http.asked.size)
    }

    @Test
    fun aBannerKeepsToTheStoryItHasAndNothingFoundIsNoAnswer() {
        val r = repo()
        var heard = 0
        // No TMDB key: nothing is asked, nothing answered.
        r.headerTitle(newShow) { heard++ }
        assertEquals(0, tmdb.detailsCalls.size)
        key = "0123456789abcdef0123456789abcdef"
        // Cinemeta's own story stays, and TMDB isn't asked for another.
        r.headerTitle(newShow.copy(description = "Cinemeta's story")) { heard++ }
        assertEquals(0, tmdb.detailsCalls.size)
        // TMDB has none either: asked once a day at most.
        tmdb.details["series|200"] = """{"id":200,"name":"New Show","overview":""}"""
        r.headerTitle(newShow) { heard++ }
        r.headerTitle(newShow) { heard++ }
        assertEquals(1, tmdb.detailsCalls.size)
        assertEquals(0, heard)
        // Cancelled before its answer (the page left): not told.
        val queued = ArrayList<Runnable>()
        main = Executor { queued += it }
        tmdb.details["series|201"] = newShowTmdb.replace("200", "201")
        r.headerTitle(newShow.copy(tmdbId = 201)) { heard++ }.cancel()
        queued.forEach { it.run() }
        assertEquals(0, heard)
    }

    @Test
    fun aTitleLackingBothItsFactsAndAStoryGetsThemInOneAnswer() {
        key = "0123456789abcdef0123456789abcdef"
        http.answers[Cinemeta.metaUrl(Kind.SERIES, "tt0000200")] = newShowMeta
        tmdb.details["series|200"] = newShowTmdb
        val bare = newShow.copy(year = "2026", genres = emptyList())
        val got = ArrayList<Title>()
        repo().headerTitle(bare) { got += it }
        assertEquals(listOf(newShow.copy(description = "TMDB's story")), got)
        // TMDB can't be asked: the facts come all the same.
        got.clear()
        key = ""
        dir.deleteRecursively()
        repo().headerTitle(bare) { got += it }
        assertEquals(listOf(newShow), got)
    }

    @Test
    fun cinemetasStoryKnownHereSinceServesABannerWithoutTmdb() {
        // The title was saved while Cinemeta had none; its title page has since stored the one it has now.
        http.answers[Cinemeta.metaUrl(Kind.SERIES, "tt0000200")] = newShowMeta.replace("Plot unknown.", "Cinemeta's story")
        val r = repo()
        r.details(newShow) { _, _ -> }
        var got: Title? = null
        r.headerTitle(newShow) { got = it }
        assertEquals("Cinemeta's story", got?.description)
        assertEquals(1, http.count(Cinemeta.metaUrl(Kind.SERIES, "tt0000200")))
    }

    // ---- A season's episode count, for a season pack's share in Sources ----

    @Test
    fun aSeasonsEpisodeCountIsReadFromTheStoredShowNeverFetched() {
        val show = Title("tt0903747", Kind.SERIES, "Breaking Bad")
        val url = Cinemeta.metaUrl(Kind.SERIES, show.id)
        http.answers[url] = Fixtures.text("cinemeta_meta_series.json")
        val r = repo()
        // Nothing stored yet: not known, and nothing asked.
        assertNull(r.seasonEpisodes(show, 1))
        assertEquals(0, http.count(url))
        // The title page stored the show: its season's episodes, aired.
        r.details(show) { _, _ -> }
        assertEquals(1, http.count(url))
        assertEquals(2, r.seasonEpisodes(show, 1))
        assertEquals(1, r.seasonEpisodes(show, 2))
        assertNull(r.seasonEpisodes(show, 3))
        // Read again from what's stored, never fetched again.
        assertEquals(2, repo().seasonEpisodes(show, 1))
        assertEquals(1, http.count(url))
    }

    @Test
    fun aSeasonsEpisodeCountHasTheEpisodesOfTheDay() {
        val show = Title("tt0000200", Kind.SERIES, "New Show")
        fun video(episode: Int, released: String) =
            """{"id":"tt0000200:1:$episode","season":1,"episode":$episode,"name":"E$episode","released":"$released"}"""
        http.answers[Cinemeta.metaUrl(Kind.SERIES, show.id)] = """{"meta":{"id":"tt0000200","type":"series","name":"New Show","videos":[
            ${video(1, "2026-12-26T04:00:00.000Z")},${video(2, "2026-12-26T04:00:00.000Z")},${video(3, "2027-01-04T04:00:00.000Z")}]}}"""
        // December 25 in every zone: both of that day's are out, though listed for the evening.
        now = Instant.parse("2026-12-25T12:00:00Z").toEpochMilli()
        val r = repo()
        r.details(show) { _, _ -> }
        assertEquals(2, r.seasonEpisodes(show, 1))
        // And as stored, after a restart.
        assertEquals(2, repo().seasonEpisodes(show, 1))
        now = Instant.parse("2027-01-05T12:00:00Z").toEpochMilli()
        assertEquals(3, r.seasonEpisodes(show, 1))
    }
}
