package app.fireplayer.vod.sources

import app.fireplayer.player.CopyHealth
import app.fireplayer.player.MediaSpec
import app.fireplayer.vod.Addon
import app.fireplayer.vod.AddonSave
import app.fireplayer.vod.AddonSettings
import app.fireplayer.vod.EpisodeRef
import app.fireplayer.vod.Hdr
import app.fireplayer.vod.Kind
import app.fireplayer.vod.LastRelease
import app.fireplayer.vod.LookupWhy
import app.fireplayer.vod.Measured
import app.fireplayer.vod.Opened
import app.fireplayer.vod.PlayOrigin
import app.fireplayer.vod.PlayRequest
import app.fireplayer.vod.PlaybackLibrary
import app.fireplayer.vod.ReleaseKey
import app.fireplayer.vod.SecretUrl
import app.fireplayer.vod.SourceList
import app.fireplayer.vod.SourceSession
import app.fireplayer.vod.SourceTarget
import app.fireplayer.vod.StartAt
import app.fireplayer.vod.ThisTv
import app.fireplayer.vod.Title
import app.fireplayer.vod.TvCapabilities
import app.fireplayer.vod.TvPlan
import app.fireplayer.vod.sources.SourceFixtures.H1
import app.fireplayer.vod.sources.SourceFixtures.H2
import app.fireplayer.vod.sources.SourceFixtures.answer
import app.fireplayer.vod.sources.SourceFixtures.torrentio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executor

/**
 * Play, Next episode and a resume pick by the list's own rule ([app.fireplayer.vod.PlaybackSource.eligible]): what
 * "Best for this TV" shows is what plays; a limit the viewer set holds for automatic picks, never for one by hand; a list
 * ranked again while a copy plays never changes that copy. Made-up answers only (".invalid" links).
 */
class PickSessionTest {
    private val film = Title("tt0000001", Kind.MOVIE, "Film", runtime = "120 min")
    private val show = Title("tt0000002", Kind.SERIES, "Show", runtime = "45 min")
    private val filmTarget = SourceTarget(film)

    private val loop = FakeLoop()
    private val direct = Executor { it.run() }
    private val answers = HashMap<Addon, () -> String>()
    private val links = HashMap<Addon, SecretUrl>().apply { put(Addon.TORRENTIO, SecretUrl.of(SourceFixtures.TIO)!!) }
    private val wall = 1_764_000_000_000L
    /** What this TV measured of each file played before, by its store key. */
    private val kept = HashMap<String, Measured>()
    private var plan = TvPlan(true, listOf(setOf(Hdr.HDR10, Hdr.HDR10_PLUS), setOf(Hdr.HLG)), 2160, emptySet())

    private val budgetStore = object : Budget.Store {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) {
            this.text = text
        }
    }

    private val library = object : PlaybackLibrary {
        override fun lastRelease(title: Title, episode: EpisodeRef?): LastRelease? = null
        override fun recordRelease(title: Title, episode: EpisodeRef?, release: LastRelease) = Unit
        override fun recordPlayback(title: Title, episode: EpisodeRef?, positionMs: Long, durationMs: Long, creditsAtMs: Long?, sceneAtMs: Long?) = Unit
    }

    private val tv = object : ThisTv {
        override fun capabilities(): TvCapabilities? = null
        override fun checkAgain(onDone: (TvCapabilities) -> Unit) = Unit
        override fun plan() = plan
        override fun setPlan(plan: TvPlan) {
            this@PickSessionTest.plan = plan
        }
        override fun useAutomatic() = Unit
    }

    private val settings = object : AddonSettings {
        override fun isSet(addon: Addon) = links.containsKey(addon)
        override fun summary(addon: Addon): String? = null
        override fun save(addon: Addon, link: String) = AddonSave.SAVED
        override fun remove(addon: Addon) {
            links.remove(addon)
        }
    }

    private val engine = DefaultSourcesRepository(
        addons = settings,
        links = { links[it] },
        thisTv = tv,
        library = library,
        http = StreamsHttp { _, _, _, _ -> answers[Addon.TORRENTIO]?.invoke() ?: throw IOException("no answer set") },
        linkCheck = LinkCheck(
            { url, _, _ ->
                val hash = Regex("[0-9a-f]{40}").find(url)?.value ?: error("no hash")
                LinkCheck.Answer(302, "https://cdn.invalid/d/$hash/f.mkv", null)
            },
            { true },
            { loop.now },
        ),
        budget = Budget(budgetStore) { wall },
        measured = { kept[it] },
        language = { "en" },
        main = loop,
        io = direct,
        work = direct,
        elapsed = { loop.now },
        wall = { wall },
        online = { true },
    )

    private fun open(session: SourceSession): MutableList<Opened> {
        val got = ArrayList<Opened>()
        session.open(null, app.fireplayer.vod.OpenWhy.START) { got += it }
        loop.advance()
        return got
    }

    private fun health(h: CopyHealth) = Measured(null, h.copy(at = wall), wall)

    private val buffered = CopyHealth(watchedMs = 120_000, stalls = 4)

    @Test
    fun playPlaysTheCopyListedAsBest() {
        // A 4K copy that showed no picture here and a 1080p one that buffered here lately: the 1080p one is both.
        kept[ReleaseKey(H1, 0).storeKey] = health(CopyHealth(watchedMs = 8_000, noPicture = 1))
        kept[ReleaseKey(H2, 0).storeKey] = health(buffered)
        answers[Addon.TORRENTIO] = { answer(torrentio(H1), torrentio(H2, quality = "1080p", name = "Film.2021.1080p.WEB-DL.x264-B", size = "8 GB")) }
        val session = engine.session(PlayRequest(filmTarget, StartAt.Beginning, PlayOrigin.TITLE_PAGE))
        val ready = open(session).last() as Opened.Ready
        assertEquals(ReleaseKey(H2, 0), ready.source.release)
        assertEquals(ReleaseKey(H2, 0), session.list!!.best?.release)
    }

    @Test
    fun aLimitTheViewerSetHoldsForPlayAndAPickByHandStillPlays() {
        plan = plan.copy(automatic = false, maxMbps = 50)
        // Both copies are over 50 Mb/s (80 and 76 GB over two hours): neither is Best nor played by itself.
        answers[Addon.TORRENTIO] = {
            answer(
                torrentio(H1, quality = "4k HDR", name = "Film.2021.2160p.BluRay.REMUX.HDR.HEVC-A", size = "80 GB"),
                torrentio(H2, quality = "4k HDR", name = "Film.2021.2160p.BluRay.REMUX.HDR.HEVC-B", size = "76 GB"),
            )
        }
        val session = engine.session(PlayRequest(filmTarget, StartAt.Beginning, PlayOrigin.TITLE_PAGE))
        // Said as it is: nothing was tried, each cached copy is ruled out here.
        assertEquals(FailureWords.NONE_FITS, (open(session).last() as Opened.NoneLeft).message)
        assertNull(session.list!!.best)
        // Picked in Sources, it plays.
        val row = session.list!!.sources.first { it.release == ReleaseKey(H1, 0) }
        assertEquals("Over your 50 Mb/s limit", row.warning)
        val byHand = engine.session(PlayRequest(filmTarget, StartAt.Beginning, PlayOrigin.SOURCES_PANEL, chosen = row))
        assertEquals(ReleaseKey(H1, 0), (open(byHand).last() as Opened.Ready).source.release)
        // A resume of that very file plays it again: the timeline left.
        val resume = engine.session(PlayRequest(filmTarget, StartAt.At(600_000), PlayOrigin.CONTINUE_CARD,
            preferred = LastRelease(Addon.TORRENTIO, ReleaseKey(H2, 0), 1L)))
        assertEquals(ReleaseKey(H2, 0), (open(resume).last() as Opened.Ready).source.release)
    }

    private fun episodeList(ep: SourceTarget): SourceList {
        val got = ArrayList<SourceList>()
        engine.lookUp(ep, LookupWhy.NEXT_EPISODE, null) { got += it }
        loop.advance()
        return got.last()
    }

    @Test
    fun theNextEpisodeKeepsItsReleaseOnlyWhenItPlaysAsWellHere() {
        val ep = SourceTarget(show, EpisodeRef(1, 2))
        answers[Addon.TORRENTIO] = {
            answer(
                torrentio(H1, name = "Show.S01E02.2160p.WEB-DL.HDR.x265-BIG", bingeGroup = "torrentio|4k|BIG"),
                torrentio(H2, quality = "1080p", name = "Show.S01E02.1080p.WEB-DL.x264-NTb", size = "1.5 GB", bingeGroup = "torrentio|1080p|NTb"),
            )
        }
        val like = episodeList(ep).sources.first { it.facts.height == 1080 }
        fun next() = (open(engine.session(PlayRequest(ep, StartAt.Beginning, PlayOrigin.NEXT_EPISODE, like = like))).last() as Opened.Ready).source.release
        // The release the show was followed in goes on, though a 4K copy is Best.
        assertEquals(ReleaseKey(H2, 0), next())
        // That copy buffered here lately: the Best instead.
        kept[ReleaseKey(H2, 0).storeKey] = health(buffered)
        engine.rerank(ep)
        loop.advance()
        assertEquals(ReleaseKey(H1, 0), next())
    }

    @Test
    fun theSameAddonAloneDoesntKeepTheNextEpisodeOffABetterPicture() {
        val ep = SourceTarget(show, EpisodeRef(1, 2))
        answers[Addon.TORRENTIO] = {
            answer(
                torrentio(H1, name = "Show.S01E02.2160p.WEB-DL.HDR.x265-A"),
                torrentio(H2, quality = "1080p", name = "Show.S01E02.1080p.WEB-DL.x264-B", size = "1.5 GB"),
            )
        }
        // The last episode played from a 1080p Torrentio copy of no release group known.
        val like = episodeList(ep).sources.first { it.facts.height == 1080 }.let { it.copy(key = "earlier", release = ReleaseKey(SourceFixtures.H3, 0)) }
        val ready = open(engine.session(PlayRequest(ep, StartAt.Beginning, PlayOrigin.NEXT_EPISODE, like = like))).last() as Opened.Ready
        assertEquals(ReleaseKey(H1, 0), ready.source.release)
    }

    @Test
    fun aListRankedAgainWhileACopyPlaysNeverChangesIt() {
        answers[Addon.TORRENTIO] = {
            answer(
                torrentio(H1, quality = "4k HDR", name = "Film.2021.2160p.WEB-DL.HDR.HEVC-A", size = "40 GB"),
                torrentio(H2, quality = "4k HDR", name = "Film.2021.2160p.WEB-DL.HDR.HEVC-B", size = "30 GB"),
            )
        }
        val session = engine.session(PlayRequest(filmTarget, StartAt.Beginning, PlayOrigin.TITLE_PAGE))
        var redrawn = 0
        session.setListener { redrawn++ }
        val got = open(session)
        val ready = got.last() as Opened.Ready
        assertEquals(ReleaseKey(H1, 0), ready.source.release)
        session.started(ready.source, ready.offer)
        val events = got.size
        // The play measures its picture: 1080p, not 4K. The list ranks again; the copy playing goes on.
        kept[ReleaseKey(H1, 0).storeKey] = Measured(MediaSpec(width = 1920, height = 1080, hdr = "HDR10"), CopyHealth(watchedMs = 60_000, at = wall), wall)
        val before = redrawn
        engine.rerank(filmTarget)
        loop.advance()
        assertEquals(events, got.size)
        assertTrue(redrawn > before)
        val rows = session.list!!.sources
        assertEquals(listOf(ReleaseKey(H2, 0), ReleaseKey(H1, 0)), rows.map { it.release })
        assertEquals(1080, rows.last().facts.height)
        // Next source from it goes to the other copy, never back to it.
        assertEquals(ReleaseKey(H2, 0), session.nextPick()?.release)
    }
}
