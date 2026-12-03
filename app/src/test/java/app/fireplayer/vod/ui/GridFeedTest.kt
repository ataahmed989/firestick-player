package app.fireplayer.vod.ui

import app.fireplayer.vod.Card
import app.fireplayer.vod.FakeVodRepository
import app.fireplayer.vod.Kind
import app.fireplayer.vod.RowSpec
import app.fireplayer.vod.RowStyle
import app.fireplayer.vod.Source
import app.fireplayer.vod.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GridFeedTest {

    private val source = Source.Catalog(Kind.MOVIE, "top")
    private val spec = RowSpec("movies.popular", "Popular", RowStyle.POSTER, source)

    @Test
    fun opensWithTheRowsCardsThenPagesByFifty() {
        val repo = FakeVodRepository().apply { catalogs[source] = FakeVodRepository.films(120) }
        val seen = ArrayList<Int>()
        val feed = GridFeed(repo, spec, FakeVodRepository.films(15)) { seen += it.size }
        assertEquals(15, feed.cards.size)
        feed.loadNext()
        // Page 0 holds the row's 15 and more: one list, no repeats.
        assertEquals(50, feed.cards.size)
        feed.loadNext()
        feed.loadNext()
        assertEquals(120, feed.cards.size)
        assertEquals(listOf(0, 50, 100), repo.loads.map { it.skip })
        assertTrue(repo.loads.all { it.limit == 50 })
        assertEquals(listOf(50, 100, 120), seen)
        // Page 3 is empty: the end; nothing more is asked.
        feed.loadNext()
        assertTrue(feed.ended)
        feed.loadNext()
        assertEquals(4, repo.loads.size)
    }

    @Test
    fun skipMovesOnByThePageAskedForEvenWhenAPageHeldFewer() {
        // Cinemeta's pages often hold 47-49: the next page still starts at 50.
        val all = FakeVodRepository.films(150)
        val repo = object : app.fireplayer.vod.VodRepository by FakeVodRepository() {
            val skips = ArrayList<Int>()
            override fun load(row: RowSpec, skip: Int, limit: Int, onCards: (List<Card>, Boolean) -> Unit): app.fireplayer.vod.Cancel {
                skips += skip
                onCards(all.drop(skip).take(limit - 2), true)
                return app.fireplayer.vod.Cancel { }
            }
        }
        val feed = GridFeed(repo, spec, emptyList()) { }
        feed.loadNext()
        feed.loadNext()
        assertEquals(listOf(0, 50), repo.skips)
        assertEquals(96, feed.cards.size)
    }

    @Test
    fun repeatsAcrossPagesAreDroppedKeepingTheFirst() {
        val films = FakeVodRepository.films(60)
        // Page 1 starts with two titles already on page 0 (a CDN copy a little behind).
        val list = films.take(50) + films.subList(48, 50) + films.drop(50)
        val repo = FakeVodRepository().apply { catalogs[source] = list }
        val feed = GridFeed(repo, spec, emptyList()) { }
        feed.loadNext()
        feed.loadNext()
        assertEquals(60, feed.cards.size)
        assertEquals(films.map { it.title.id }, feed.cards.map { it.title.id })
    }

    @Test
    fun theSameIdOfAnotherKindIsAnotherTitle() {
        val film = Card(Title("tt8014982", Kind.MOVIE, "The Prince of Arcadia"))
        val show = Card(Title("tt8014982", Kind.SERIES, "The Body"))
        val repo = FakeVodRepository().apply { catalogs[source] = listOf(film, show) }
        val feed = GridFeed(repo, spec, emptyList()) { }
        feed.loadNext()
        assertEquals(2, feed.cards.size)
    }

    @Test
    fun aFreshAnswerReplacesTheCachedOne() {
        val repo = FakeVodRepository().apply {
            cachedFirst = true
            cached[source] = FakeVodRepository.films(10, from = 5000)
            catalogs[source] = FakeVodRepository.films(30)
        }
        val versions = ArrayList<List<String>>()
        val feed = GridFeed(repo, spec, emptyList()) { cards -> versions += cards.map { it.title.id } }
        feed.loadNext()
        assertEquals(2, versions.size)
        assertEquals("tt5000", versions[0].first())
        assertEquals(30, feed.cards.size)
        assertEquals("tt1000", feed.cards.first().title.id)
        assertFalse(feed.loading)
    }

    @Test
    fun anEmptyCachedPageWaitsForTheFreshOne() {
        val repo = FakeVodRepository().apply {
            cachedFirst = true
            manual = true
            catalogs[source] = FakeVodRepository.films(20)
        }
        val feed = GridFeed(repo, spec, FakeVodRepository.films(15)) { }
        feed.loadNext()
        assertTrue(feed.loading)
        repo.answerAll()
        // The empty cached answer didn't end it; the fresh one filled it.
        assertFalse(feed.ended)
        assertEquals(20, feed.cards.size)
    }

    @Test
    fun aFailedFirstPageKeepsTheRowsCards() {
        val repo = FakeVodRepository().apply { offline = true }
        val feed = GridFeed(repo, spec, FakeVodRepository.films(15)) { }
        feed.loadNext()
        assertTrue(feed.ended)
        assertEquals(15, feed.cards.size)
    }

    @Test
    fun aShortLibraryPageIsTheLast() {
        val repo = FakeVodRepository()
        repeat(20) { i -> repo.setInMyList(Title("tt$i", Kind.MOVIE, "T$i"), true) }
        val mine = RowSpec("home.mylist", "My List", RowStyle.POSTER, Source.MyList)
        val feed = GridFeed(repo, mine, emptyList()) { }
        feed.loadNext()
        assertEquals(20, feed.cards.size)
        assertTrue(feed.ended)
        assertEquals(1, repo.loads.size)
    }

    @Test
    fun aLibraryPagesPartsBeforeItsWholeAnswerDontEndIt() {
        // A kids profile's library page: the titles passed so far (not fresh), then the whole page (fresh).
        val all = FakeVodRepository.films(120)
        val repo = object : app.fireplayer.vod.VodRepository by FakeVodRepository() {
            override fun load(row: RowSpec, skip: Int, limit: Int, onCards: (List<Card>, Boolean) -> Unit): app.fireplayer.vod.Cancel {
                val page = all.drop(skip).take(limit)
                onCards(page.take(3), false)
                onCards(page, true)
                return app.fireplayer.vod.Cancel { }
            }
        }
        val mine = RowSpec("home.mylist", "My List", RowStyle.POSTER, Source.MyList)
        val feed = GridFeed(repo, mine, emptyList()) { }
        feed.loadNext()
        assertFalse(feed.ended)
        assertEquals(50, feed.cards.size)
        feed.loadNext()
        feed.loadNext()
        assertEquals(120, feed.cards.size)
        assertTrue(feed.ended)
        // Asked again (the library changed): the parts don't end it either.
        feed.reload()
        assertEquals(120, feed.cards.size)
    }

    @Test
    fun stopsAtTheCap() {
        val repo = FakeVodRepository().apply { catalogs[source] = FakeVodRepository.films(400) }
        val feed = GridFeed(repo, spec, emptyList(), cap = 120) { }
        repeat(5) { feed.loadNext() }
        assertEquals(120, feed.cards.size)
        assertTrue(feed.ended)
        assertEquals(3, repo.loads.size)
    }

    @Test
    fun removedTitlesLeaveAndClosedFeedsIgnoreLateAnswers() {
        val repo = FakeVodRepository().apply {
            manual = true
            catalogs[source] = FakeVodRepository.films(30)
        }
        var changes = 0
        val feed = GridFeed(repo, spec, FakeVodRepository.films(15)) { changes++ }
        feed.remove("tt1003")
        assertEquals(14, feed.cards.size)
        assertEquals(1, changes)
        feed.loadNext()
        feed.close()
        repo.answerAll()
        assertEquals(14, feed.cards.size)
        assertEquals(1, changes)
    }

    @Test
    fun aCardChangedInPlaceStaysWhereItIs() {
        val repo = FakeVodRepository()
        val first = FakeVodRepository.films(5)
        var changes = 0
        val feed = GridFeed(repo, spec, first) { changes++ }
        feed.replace(first[2].title.id) { it.copy(progress = 0f, caption = "2h left") }
        assertEquals(5, feed.cards.size)
        assertEquals(first[2].title, feed.cards[2].title)
        assertEquals("2h left", feed.cards[2].caption)
        assertEquals(1, changes)
        // Not in the grid: nothing changes.
        feed.replace("tt0") { it.copy(caption = "x") }
        assertEquals(1, changes)
    }

    /**
     * A kids profile's repository: page [n]'s answer is [pages] (n), sent at once ([manual] false) or kept for [answer];
     * [waiting] as [app.fireplayer.vod.VodRepository.kidsWaiting].
     */
    private class KidsRepo(private val pages: (Int) -> List<Card>) : app.fireplayer.vod.VodRepository by FakeVodRepository() {
        var manual = false
        var waiting = false
        val skips = ArrayList<Int>()
        val held = ArrayList<(List<Card>, Boolean) -> Unit>()
        override fun kidsProfile() = true
        override fun kidsWaiting() = waiting
        override fun load(row: RowSpec, skip: Int, limit: Int, onCards: (List<Card>, Boolean) -> Unit): app.fireplayer.vod.Cancel {
            skips += skip
            if (manual) held += onCards else onCards(pages(skip / limit), true)
            return app.fireplayer.vod.Cancel { }
        }
    }

    private val kidsShows = app.fireplayer.vod.data.KidsRows.browse(app.fireplayer.vod.Page.SHOWS)[0]

    @Test
    fun aKidsPageAsksForTheNextOnlyAfterItsWholeAnswer() {
        val repo = KidsRepo { FakeVodRepository.films(50, from = 1000 + it * 50) }.apply { manual = true }
        val feed = GridFeed(repo, kidsShows, emptyList()) { }
        feed.loadNext()
        // The titles passed so far: shown, but the next page waits for this one's look-ups.
        repo.held[0](FakeVodRepository.films(3), false)
        assertEquals(3, feed.cards.size)
        assertTrue(feed.loading)
        feed.loadNext()
        assertEquals(listOf(0), repo.skips)
        repo.held[0](FakeVodRepository.films(50), true)
        assertFalse(feed.loading)
        feed.loadNext()
        assertEquals(listOf(0, 50), repo.skips)
    }

    @Test
    fun aKidsPageWithNoTitleThatPassedIsntTheEnd() {
        // Pages 1 and 2: none of their titles passed; page 3 has some.
        val repo = KidsRepo { n -> if (n == 0 || n == 3) FakeVodRepository.films(if (n == 0) 50 else 20, from = 1000 + n * 50) else emptyList() }
        val feed = GridFeed(repo, kidsShows, emptyList()) { }
        feed.loadNext()
        feed.loadNext()
        assertEquals(listOf(0, 50, 100, 150), repo.skips)
        assertEquals(70, feed.cards.size)
        assertFalse(feed.ended)
        // Three empty pages in a row: the end.
        feed.loadNext()
        assertTrue(feed.ended)
        assertEquals(listOf(0, 50, 100, 150, 200, 250, 300), repo.skips)
        feed.loadNext()
        assertEquals(7, repo.skips.size)
    }

    @Test
    fun aKidsPageThatCouldntBeCheckedIsAskedForAgain() {
        var checked = false
        val repo = KidsRepo { if (checked) FakeVodRepository.films(20) else emptyList() }.apply { waiting = true }
        val feed = GridFeed(repo, kidsShows, FakeVodRepository.films(5)) { }
        feed.loadNext()
        assertFalse(feed.ended)
        assertEquals(5, feed.cards.size)
        // TMDB back: the same page again.
        repo.waiting = false
        checked = true
        feed.loadNext()
        assertEquals(listOf(0, 0), repo.skips)
        assertEquals(20, feed.cards.size)
    }

    @Test
    fun aKidsLibraryPageThatsEmptyIsTheEnd() {
        val repo = KidsRepo { emptyList() }
        val mine = RowSpec("home.mylist", "My List", RowStyle.POSTER, Source.MyList)
        val feed = GridFeed(repo, mine, emptyList()) { }
        feed.loadNext()
        assertTrue(feed.ended)
        assertEquals(listOf(0), repo.skips)
    }
}
