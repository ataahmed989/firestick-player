package app.fireplayer.vod.data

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KidsRulesTest {

    private val day = 24 * 3600_000L

    @Test
    fun filmsRatedGOrPgOnly() {
        for (r in listOf("G", "PG", "pg", " PG ", "g")) assertTrue(r, KidsRules.allows(Kind.MOVIE, r))
        for (r in listOf("PG-13", "R", "NC-17", "NR", "", " ", null, "TV-G", "TV-Y")) assertFalse("$r", KidsRules.allows(Kind.MOVIE, r))
    }

    @Test
    fun showsRatedForChildrenOnly() {
        for (r in listOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV Y7", "tv-g")) assertTrue(r, KidsRules.allows(Kind.SERIES, r))
        for (r in listOf("TV-PG", "TV-14", "TV-MA", "G", "PG", "", null)) assertFalse("$r", KidsRules.allows(Kind.SERIES, r))
    }

    @Test
    fun verdictFromWhatsStored() {
        assertEquals(KidsVerdict.UNKNOWN, KidsRules.verdict(Kind.MOVIE, null))
        assertEquals(KidsVerdict.DENIED, KidsRules.verdict(Kind.MOVIE, ""))
        assertEquals(KidsVerdict.ALLOWED, KidsRules.verdict(Kind.MOVIE, "PG"))
        assertEquals(KidsVerdict.DENIED, KidsRules.verdict(Kind.MOVIE, "PG-13"))
        assertEquals(KidsVerdict.ALLOWED, KidsRules.verdict(Kind.SERIES, "TV-Y7"))
        assertEquals(KidsVerdict.DENIED, KidsRules.verdict(Kind.SERIES, "G"))
    }

    @Test
    fun keysTmdbFirstThenImdb() {
        assertEquals(listOf("m|1", "m|tt1"), KidsRules.keys(Title("tt1", Kind.MOVIE, "A", tmdbId = 1)))
        assertEquals(listOf("s|5"), KidsRules.keys(Title(standInId(Kind.SERIES, 5), Kind.SERIES, "B")))
        assertEquals(listOf("m|7"), KidsRules.keys(Title("tmdb:movie:7", Kind.MOVIE, "C")))
        assertEquals(listOf("s|tt9"), KidsRules.keys(Title("tt9", Kind.SERIES, "D")))
        assertEquals(emptyList<String>(), KidsRules.keys(Title("service:netflix", Kind.MOVIE, "Netflix")))
        assertEquals(emptyList<String>(), KidsRules.keys(Title("tmdb:movie:0", Kind.MOVIE, "E")))
        assertEquals(listOf("m|1", "m|tt1"), KidsRules.keys(Kind.MOVIE, 1, "tt1"))
        assertEquals(listOf("s|tt1"), KidsRules.keys(Kind.SERIES, null, "tt1"))
        assertEquals(listOf("s|4"), KidsRules.keys(Kind.SERIES, 4, "x"))
        assertEquals("movie|tt1", KidsRules.titleKey(Title("tt1", Kind.MOVIE, "A")))
        assertEquals("series|tt1", KidsRules.titleKey(Title("tt1", Kind.SERIES, "A")))
    }

    @Test
    fun ratingsAreKeptAWhile() {
        val now = 100 * day
        assertTrue(KidsRules.fresh("PG", now - 59 * day, now))
        assertFalse(KidsRules.fresh("PG", now - 61 * day, now))
        assertTrue(KidsRules.fresh("", now - 6 * day, now))
        assertFalse(KidsRules.fresh("", now - 8 * day, now))
        assertFalse(KidsRules.fresh("PG", now + 1, now))
    }

    @Test
    fun genreChipsAndTitlePageRowsAreNotChecked() {
        assertFalse(KidsRules.gated(Source.Genres(Kind.MOVIE)))
        assertFalse(KidsRules.gated(Source.Fixed("title.more")))
        for (s in everySource().filter { it !is Source.Genres && it !is Source.Fixed }) assertTrue("$s", KidsRules.gated(s))
    }

    private fun card(id: String, kind: Kind = Kind.MOVIE) = Card(Title(id, kind, id))

    @Test
    fun splitKeepsOrderAndAsksForEachUnknownOnce() {
        val verdicts = mapOf("a" to KidsVerdict.ALLOWED, "b" to KidsVerdict.DENIED, "c" to KidsVerdict.UNKNOWN, "d" to KidsVerdict.ALLOWED)
        val cards = listOf(card("a"), card("b"), card("c"), card("d"), card("c"))
        val split = KidsRules.split(cards) { verdicts.getValue(it.id) }
        assertEquals(listOf("a", "d"), split.allowed.map { it.title.id })
        assertEquals(listOf("c"), split.unknown.map { it.id })
    }

    @Test
    fun splitAsksForAtMostTwenty() {
        val cards = (1..30).map { card("u$it") } + card("ok")
        val split = KidsRules.split(cards) { if (it.id == "ok") KidsVerdict.ALLOWED else KidsVerdict.UNKNOWN }
        assertEquals(KidsRules.MAX_ASK, split.unknown.size)
        assertEquals((1..20).map { "u$it" }, split.unknown.map { it.id })
        assertEquals(listOf("ok"), split.allowed.map { it.title.id })
        // The same id under both kinds is two titles.
        val both = KidsRules.split(listOf(card("x"), card("x", Kind.SERIES))) { KidsVerdict.UNKNOWN }
        assertEquals(2, both.unknown.size)
    }

    @Test
    fun aLongerPageLooksUpEveryTitle() {
        assertEquals(KidsRules.MAX_ASK, KidsRules.askFor(16))
        assertEquals(50, KidsRules.askFor(50))
        val cards = (1..50).map { card("u$it") }
        assertEquals(50, KidsRules.split(cards, KidsRules.askFor(50)) { KidsVerdict.UNKNOWN }.unknown.size)
    }

    @Test
    fun aFailureNotReachingTmdbIsTriedAgainSooner() {
        assertTrue(KidsRules.unreachable(java.io.IOException("timeout")))
        assertTrue(KidsRules.unreachable(java.net.SocketTimeoutException()))
        assertTrue(KidsRules.unreachable(app.fireplayer.subs.Tmdb.HttpError(503, "down")))
        assertFalse(KidsRules.unreachable(app.fireplayer.subs.Tmdb.HttpError(429, "too many")))
        assertFalse(KidsRules.unreachable(org.json.JSONException("bad")))
        assertEquals(KidsRules.UNREACHABLE_RETRY_MS, KidsRules.retryAfter(java.io.IOException()))
        assertEquals(KidsRules.FAILED_RETRY_MS, KidsRules.retryAfter(org.json.JSONException("bad")))
        assertTrue(KidsRules.UNREACHABLE_RETRY_MS < KidsRules.FAILED_RETRY_MS)
    }

    @Test
    fun aBatchSendsTheFirstPassAtOnceThenEveryFew() {
        val b = KidsRules.Batch(10, sent = false)
        val steps = listOf(false, true, true, true, true, true, false, false, false, true).map { b.end(passed = it, read = true) }
        assertEquals(
            listOf(
                KidsRules.Batch.Step.NONE, // nothing passed yet
                KidsRules.Batch.Step.SEND, // the first to pass
                KidsRules.Batch.Step.NONE, KidsRules.Batch.Step.NONE, KidsRules.Batch.Step.NONE,
                KidsRules.Batch.Step.SEND, // four on
                KidsRules.Batch.Step.NONE, KidsRules.Batch.Step.NONE, KidsRules.Batch.Step.NONE,
                KidsRules.Batch.Step.LAST,
            ),
            steps,
        )
        assertTrue(b.done)
        // Cards sent before the look-ups began: the next send waits its turn; with none passed since, there's none.
        val c = KidsRules.Batch(6, sent = true)
        assertEquals(
            listOf(KidsRules.Batch.Step.NONE, KidsRules.Batch.Step.NONE, KidsRules.Batch.Step.NONE, KidsRules.Batch.Step.SEND, KidsRules.Batch.Step.NONE),
            listOf(true, false, false, false, false).map { c.end(passed = it, read = true) },
        )
        assertEquals(KidsRules.Batch.Step.LAST, c.end(passed = false, read = false))
        assertEquals(1, c.notRead)
        // A single look-up is the last at once.
        assertEquals(KidsRules.Batch.Step.LAST, KidsRules.Batch(1, sent = false).end(passed = true, read = true))
    }

    @Test
    fun firstSendNeverAnEmptyAnswerMoreWouldFollow() {
        val a = listOf(card("a"))
        val t = Title("u", Kind.MOVIE, "u")
        assertEquals(a to true, KidsRules.firstSend(KidsRules.Split(a, emptyList()), fresh = true))
        assertEquals(emptyList<Card>() to true, KidsRules.firstSend(KidsRules.Split(emptyList(), emptyList()), fresh = true))
        assertEquals(a to false, KidsRules.firstSend(KidsRules.Split(a, listOf(t)), fresh = true))
        assertNull(KidsRules.firstSend(KidsRules.Split(emptyList(), listOf(t)), fresh = true))
        assertNull(KidsRules.firstSend(KidsRules.Split(emptyList(), listOf(t)), fresh = false))
    }

    // ---- Rows ----

    @Test
    fun kidsRowsKeepTheLibraryAndAddTheirOwn() {
        for (page in Page.entries) {
            val normal = PageRows.rows(page, 2026) + listOf(
                RowSpec("${RowLayouts.prefix(page)}.x1", "Trending", RowStyle.RANKED, Source.Trending(null)),
                RowSpec("${RowLayouts.prefix(page)}.x2", "Brands", RowStyle.LOGO, Source.Brands),
                RowSpec("${RowLayouts.prefix(page)}.x3", "Service", RowStyle.POSTER, Source.Discover(Kind.MOVIE, 8)),
                RowSpec("${RowLayouts.prefix(page)}.x4", "Saga", RowStyle.POSTER, Source.Curated(Kind.MOVIE, 337, emptyList())),
                RowSpec("${RowLayouts.prefix(page)}.x5", "My List", RowStyle.POSTER, Source.MyListOf(Kind.MOVIE)),
            )
            val rows = KidsRows.rows(page, normal)
            val library = normal.filter { RowRules.isLibrary(it.source) }
            assertTrue(library.isNotEmpty())
            assertEquals(library + KidsRows.browse(page), rows)
            for (r in rows) assertEquals(r.key, page, RowLayouts.pageOf(r.key))
        }
        assertEquals(
            listOf("home.kids_family_movies", "home.kids_shows", "home.kids_animated_movies"),
            KidsRows.browse(Page.HOME).map { it.key },
        )
    }

    @Test
    fun kidsRowsArePagedPostersOfTheirOwn() {
        for (page in Page.entries) for (r in KidsRows.browse(page)) {
            val s = r.source as Source.Discover
            assertTrue(s.kids && s.paged && !s.full)
            assertEquals(RowStyle.POSTER, r.style)
            assertTrue(RowRules.pages(s))
        }
        // The same row on two pages shares its pages.
        assertEquals(KidsRows.browse(Page.HOME)[0].source, KidsRows.browse(Page.MOVIES)[0].source)
        assertEquals(KidsRows.browse(Page.HOME)[1].source, KidsRows.browse(Page.SHOWS)[0].source)
    }

    @Test
    fun keepsIsTheLibrarysRows() {
        for (s in everySource()) assertEquals("$s", RowRules.isLibrary(s), KidsRows.keeps(s))
    }

    @Test
    fun onlyKidsFilmRowsAreTrusted() {
        assertTrue(KidsRows.trusted(KidsRows.headerSource(Kind.MOVIE)))
        assertFalse(KidsRows.trusted(KidsRows.headerSource(Kind.SERIES)))
        assertFalse(KidsRows.trusted(Source.Discover(Kind.MOVIE, 8)))
        assertFalse(KidsRows.trusted(Source.Catalog(Kind.MOVIE, "top")))
        assertEquals(Kind.MOVIE, KidsRows.headerSource(Kind.MOVIE).kind)
        assertEquals(Kind.SERIES, KidsRows.headerSource(Kind.SERIES).kind)
        assertEquals(KidsRows.browse(Page.HOME)[0].source, KidsRows.headerSource(Kind.MOVIE))
        assertEquals(KidsRows.browse(Page.HOME)[1].source, KidsRows.headerSource(Kind.SERIES))
    }

    // ---- Discover ----

    @Test
    fun kidsFilmRowsAskForGOrPgOnlyOnNoService() {
        val q = Discover.params(KidsRows.headerSource(Kind.MOVIE), Kind.MOVIE, 2).toMap()
        assertEquals("US", q["certification_country"])
        assertEquals("G", q["certification.gte"])
        assertEquals("PG", q["certification.lte"])
        assertEquals("10751", q["with_genres"])
        assertEquals("16", q["without_genres"])
        assertEquals("false", q["include_adult"])
        assertEquals("2", q["page"])
        for (k in listOf("watch_region", "with_watch_providers", "with_watch_monetization_types", "with_companies")) assertFalse(k, k in q)
    }

    @Test
    fun kidsShowRowsHaveNoCertificate() {
        val q = Discover.params(KidsRows.headerSource(Kind.SERIES), Kind.SERIES, 1).toMap()
        assertEquals("10762", q["with_genres"])
        assertTrue(q.keys.none { it.startsWith("certification") })
        for (k in listOf("watch_region", "with_watch_providers", "with_watch_monetization_types", "with_networks")) assertFalse(k, k in q)
    }

    @Test
    fun otherDiscoverRowsAreAsBefore() {
        val s = Source.Discover(Kind.MOVIE, 8, genres = "16")
        assertEquals("tmdb|discover|v1|movie|8|||g16xr|1", Discover.key(s, Kind.MOVIE, 1))
        assertEquals(
            listOf(
                "language" to "en-US", "include_adult" to "false", "sort_by" to "popularity.desc", "watch_region" to "US",
                "with_watch_providers" to "8", "with_watch_monetization_types" to "flatrate", "with_genres" to "16", "page" to "1",
            ),
            Discover.params(s, Kind.MOVIE, 1),
        )
    }

    @Test
    fun kidsKeysAreTheirOwn() {
        val family = KidsRows.browse(Page.MOVIES)[0].source as Source.Discover
        val animated = KidsRows.browse(Page.MOVIES)[1].source as Source.Discover
        assertEquals("tmdb|discover|v1|movie|kids|g10751x16r|1", Discover.key(family, Kind.MOVIE, 1))
        assertTrue(Discover.key(animated, Kind.MOVIE, 1).contains("|kids|"))
        assertFalse(Discover.key(family, Kind.MOVIE, 1) == Discover.key(animated, Kind.MOVIE, 1))
        assertFalse(Discover.key(family, Kind.MOVIE, 1) == Discover.key(family.copy(kids = false), Kind.MOVIE, 1))
    }

    /** One of each kind of source. */
    private fun everySource(): List<Source> = listOf(
        Source.Catalog(Kind.MOVIE, "top"),
        Source.Trending(Kind.MOVIE),
        Source.ContinueWatching(null),
        Source.MyList,
        Source.MyListOf(Kind.SERIES),
        Source.Search(Kind.MOVIE, "cars"),
        Source.NextEpisodes(),
        Source.Genres(Kind.MOVIE),
        Source.Fixed("title.more"),
        Source.Discover(Kind.MOVIE, 8),
        Source.Curated(Kind.MOVIE, 337, emptyList()),
        Source.Services,
        Source.Brands,
    )
}
