package app.fireplayer.vod.sources

import app.fireplayer.player.CopyHealth
import app.fireplayer.player.DvBaseLayer
import app.fireplayer.player.Hdr10PlusWatch
import app.fireplayer.player.MediaSpec
import app.fireplayer.vod.Addon
import app.fireplayer.vod.Hdr
import app.fireplayer.vod.Measured
import app.fireplayer.vod.Offer
import app.fireplayer.vod.PlaybackSource
import app.fireplayer.vod.RankStep
import app.fireplayer.vod.Readiness
import app.fireplayer.vod.ReleaseKey
import app.fireplayer.vod.SecretUrl
import app.fireplayer.vod.SoundFormat
import app.fireplayer.vod.SourceFacts
import app.fireplayer.vod.SourceGroup
import app.fireplayer.vod.SourceList
import app.fireplayer.vod.SourceTarget
import app.fireplayer.vod.Title
import app.fireplayer.vod.Kind
import app.fireplayer.vod.AddonState
import app.fireplayer.vod.TvFit
import app.fireplayer.vod.TvPlan
import app.fireplayer.vod.play.MeasuredRerank
import app.fireplayer.vod.play.PlayRules
import app.fireplayer.vod.play.SourcesModel
import app.fireplayer.vod.sources.SourceFixtures.H1
import app.fireplayer.vod.sources.SourceFixtures.H2
import app.fireplayer.vod.sources.SourceFixtures.H3
import app.fireplayer.vod.sources.SourceFixtures.H4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Who picks what, and on which facts: "Best for this TV", Play, the next episode and a switch share one rule of what may
 * be picked by itself ([PlaybackSource.eligible]); rates near the preferred one tie; an estimate never moves a copy's
 * resolution; what a play measured puts a file's name right without letting the TV it played on redefine the file.
 * Made-up copies only (".invalid" links).
 */
class PickRulesTest {

    /** The user's Samsung: HDR10 and HDR10+ (reaching it), then HLG; no Dolby Vision; DD and DD+ passed through. */
    private val q60r = TvPlan(true, listOf(setOf(Hdr.HDR10, Hdr.HDR10_PLUS), setOf(Hdr.HLG)), 2160, setOf(SoundFormat.AC3, SoundFormat.EAC3),
        dv7AsHdr10 = true, hdr10PlusReaches = true)
    private val dvTv = TvPlan(true, listOf(setOf(Hdr.DOLBY_VISION), setOf(Hdr.HDR10, Hdr.HDR10_PLUS), setOf(Hdr.HLG)), 2160, emptySet(),
        dv7AsHdr10 = true)
    private val now = 1_764_000_000_000L

    private fun input(
        plan: TvPlan = q60r,
        measured: (String) -> Measured? = { null },
        episode: Boolean = false,
        runtime: Int? = 120,
        preferred: Double = 60.0,
    ) = RankInput(plan, listOf("en"), measured, runtime, episode, now = now, preferredMbps = preferred)

    /** A 4K HDR10 remux at [mbps] (its size as 120 minutes of it); [estimated]: a season pack's share. */
    private fun src(
        key: String,
        height: Int? = 2160,
        hdr: Set<Hdr> = setOf(Hdr.HDR10),
        mbps: Double? = 60.0,
        origin: String? = "REMUX",
        dvProfile: Int? = null,
        size: Long? = mbps?.let { (it * 900_000_000L).toLong() },
        hash: String? = null,
        audio: String? = null,
        channels: String? = null,
        estimated: Boolean = false,
        addon: Addon = Addon.TORRENTIO,
        binge: String? = null,
    ) = PlaybackSource(
        key = key,
        release = hash?.let { ReleaseKey(it, 0) },
        facts = SourceFacts(height = height, hdr = hdr, avgMbps = mbps, origin = origin, codec = "HEVC", dvProfile = dvProfile,
            audio = audio, channels = channels, sizeBytes = size, sizeEstimated = estimated),
        offers = listOf(Offer(addon, Readiness.PROBABLY_READY, "Film.Name.2021.$key", link = SecretUrl.of("https://x.invalid/$key")!!,
            bingeGroup = binge)),
        readiness = Readiness.PROBABLY_READY,
        group = SourceMerge.groupOf(SourceFacts(height = height), Readiness.PROBABLY_READY, false, false),
    )

    private fun keys(list: List<PlaybackSource>, input: RankInput = input()) = SourceRank.rank(list, input).map { it.key }

    private fun played(spec: MediaSpec?, health: CopyHealth? = CopyHealth(watchedMs = 120_000, at = now)) = Measured(spec, health, now)

    private fun by(vararg pairs: Pair<String, Measured>): (String) -> Measured? = { k -> pairs.firstOrNull { k.contains(it.first) }?.second }

    // ---- One rule of what may be picked by itself ----

    @Test
    fun theBestIsTheFirstCopyPlayMayPickByItself() {
        // A 4K copy that showed no picture here, and a 1080p one that buffered here lately: before, both "likely not",
        // so the 4K was Best though Play never picks it. Now the one that only buffered is Best, and Next source's too.
        val dark = src("dark", hash = H1)
        val buffered = src("buffered", 1080, emptySet(), 20.0, "BluRay", hash = H2)
        val measured = by(H1 to played(null, CopyHealth(noPicture = 1, at = now)), H2 to played(null, CopyHealth(stalls = 4, watchedMs = 120_000, at = now)))
        val ranked = SourceRank.rank(listOf(dark, buffered), input(measured = measured))
        assertEquals(listOf("buffered", "dark"), ranked.map { it.key })
        assertEquals(TvFit.RULED_OUT to SourceRank.NO_PICTURE, ranked[1].fit to ranked[1].warning)
        assertEquals(TvFit.LIKELY_NOT to SourceRank.BUFFERED, ranked[0].fit to ranked[0].warning)
        assertTrue(ranked[0].eligible)
        assertFalse(ranked[1].eligible)
        assertEquals("buffered", SourceRank.best(ranked)?.key)
        assertEquals(listOf("buffered"), SourceRank.nextOrder(ranked, null, film = true).map { it.key })
    }

    @Test
    fun aLimitTheViewerSetRulesACopyOutTheTvsOwnTopDoesnt() {
        val custom = q60r.copy(automatic = false, topHeight = 1080, maxMbps = 50)
        val heavy = src("heavy", mbps = 80.0)
        val tall = src("tall", mbps = 40.0, origin = "BluRay")
        val hd = src("hd", 1080, emptySet(), 20.0, "BluRay")
        val ranked = SourceRank.rank(listOf(heavy, tall, hd), input(custom))
        assertEquals("hd", SourceRank.best(ranked)?.key)
        val heavyRow = ranked.first { it.key == "heavy" }
        val tallRow = ranked.first { it.key == "tall" }
        assertEquals(TvFit.RULED_OUT to "Over your 50 Mb/s limit", heavyRow.fit to heavyRow.warning)
        assertEquals(TvFit.RULED_OUT to SourceRank.OVER_TOP, tallRow.fit to tallRow.warning)
        // Alone they're never picked by themselves (only by hand).
        assertNull(SourceRank.best(SourceRank.rank(listOf(heavy, tall), input(custom))))
        // On a 1080p TV (Automatic) a 4K copy comes after the 1080p one, and plays when it's all there is.
        val hdTv = q60r.copy(topHeight = 1080)
        val auto = SourceRank.rank(listOf(tall, hd), input(hdTv))
        assertEquals(listOf("hd", "tall"), auto.map { it.key })
        assertEquals(TvFit.LIKELY_NOT, auto[1].fit)
        assertTrue(auto[1].eligible)
        assertEquals("tall", SourceRank.best(SourceRank.rank(listOf(tall), input(hdTv)))?.key)
        // An estimate over the limit (a season pack's share) may be over it: not ruled out.
        val share = src("share", 1080, emptySet(), 55.0, "WEB-DL", estimated = true)
        assertEquals(TvFit.LIKELY_NOT to "May be over your 50 Mb/s limit", SourceRank.fit(share.facts, custom, null, episode = true))
    }

    @Test
    fun dolbyVisionNoDecoderHereShowsIsRuledOutOnlyOnAKnownProfile() {
        val p5 = src("p5", hdr = setOf(Hdr.DOLBY_VISION), dvProfile = 5)
        val bare = src("bare", hdr = setOf(Hdr.DOLBY_VISION))
        assertEquals(TvFit.RULED_OUT to SourceRank.NEEDS_DV, SourceRank.fit(p5.facts, q60r, null))
        // A name saying only "DV": a guess, so after the rest but still picked when nothing else is.
        assertEquals(TvFit.LIKELY_NOT to SourceRank.NEEDS_DV, SourceRank.fit(bare.facts, q60r, null))
        assertEquals("bare", SourceRank.best(SourceRank.rank(listOf(p5, bare), input()))?.key)
        assertEquals(TvFit.LIKELY, SourceRank.fit(p5.facts, dvTv, null).first)
        val p7 = src("p7", hdr = setOf(Hdr.DOLBY_VISION), dvProfile = 7)
        assertEquals(TvFit.LIKELY_NOT to SourceRank.DV7_WORDS, SourceRank.fit(p7.facts, q60r.copy(dv7AsHdr10 = false), null))
    }

    // ---- The preferred bitrate: a range, not a point ----

    @Test
    fun ratesWithinTheRangeTieSoTheSourceAndHdrDecide() {
        // 64 Mb/s WEB-DL against a 56 Mb/s remux: both in 55–65 at 60, so the remux wins on its source (said so).
        val web64 = src("web64", mbps = 64.0, origin = "WEB-DL")
        val remux56 = src("remux56", mbps = 56.0)
        val ranked = SourceRank.rank(listOf(web64, remux56), input())
        assertEquals(listOf("remux56", "web64"), ranked.map { it.key })
        val why = SourceRank.why(ranked, input())!!
        assertEquals(RankStep.KIND, why.step)
        assertEquals("a streaming copy", why.lacks)
        // HDR10+ reaching the TV at 58 against HDR10 at 61, the same source: HDR10+.
        assertEquals(listOf("plus58", "hdr61"),
            keys(listOf(src("hdr61", mbps = 61.0, origin = "WEB-DL"), src("plus58", mbps = 58.0, hdr = setOf(Hdr.HDR10_PLUS), origin = "WEB-DL"))))
        // Equal in all else, the bigger.
        assertEquals(listOf("r64", "r59"), keys(listOf(src("r59", mbps = 59.0), src("r64", mbps = 64.0))))
        // The range follows the viewer's bitrate: 82.5–97.5 at 90; at 70, 56 is out of it.
        assertEquals(listOf("remux84", "web96"),
            keys(listOf(src("web96", mbps = 96.0, origin = "WEB-DL"), src("remux84", mbps = 84.0)), input(preferred = 90.0)))
        assertEquals(listOf("web64", "remux56"), keys(listOf(remux56, web64), input(preferred = 70.0)))
    }

    @Test
    fun withinTheRangeTheFilmsOwnLanguageStillComesBeforeADub() {
        // A Japanese film for an English viewer: its own sound at 56 Mb/s before an English dub at 64.
        val own = src("own", mbps = 56.0).let { it.copy(facts = it.facts.copy(languages = listOf("ja"))) }
        val dub = src("dub", mbps = 64.0).let { it.copy(facts = it.facts.copy(languages = listOf("en"))) }
        val anime = RankInput(q60r, listOf("ja", "en"), { null }, 120, false, now = now)
        assertEquals(listOf("own", "dub"), SourceRank.rank(listOf(dub, own), anime).map { it.key })
    }

    @Test
    fun outsideTheRangeTheNearerWinsTheHigherSideCountingLess() {
        assertEquals(listOf("54", "72"), keys(listOf(src("72", mbps = 72.0), src("54", mbps = 54.0))))
        assertEquals(listOf("70", "50"), keys(listOf(src("50", mbps = 50.0), src("70", mbps = 70.0))))
        assertEquals(listOf("web58", "remux85"), keys(listOf(src("remux85", mbps = 85.0), src("web58", mbps = 58.0, origin = "WEB-DL"))))
        // Resolution and the HDR the TV gets still come first.
        assertEquals(listOf("web4k", "remux1080"),
            keys(listOf(src("remux1080", 1080, emptySet(), 60.0), src("web4k", mbps = 22.0, origin = "WEB-DL"))))
        // An unknown rate after the range and its near bands, before those further off.
        val unknown = src("unknown", mbps = null, size = null)
        assertEquals(listOf("r60", "r69", "unknown", "r49", "r85"),
            keys(listOf(src("r85", mbps = 85.0), src("r49", mbps = 49.0), unknown, src("r69", mbps = 69.0), src("r60", mbps = 60.0))))
    }

    @Test
    fun anEstimateNeverMovesAResolutionAndTiesWithinTwiceTheRange() {
        val hd = src("hd", 1080, emptySet(), mbps = 8.9, origin = "WEB-DL", size = 3_000_000_000L)
        val ep = input(episode = true, runtime = 45)
        // No runtime (45 minutes assumed): a 2 GB 4K episode may be short, not starved: it stays 4K.
        val noRuntime = input(episode = true, runtime = null)
        val small4k = src("small4k", mbps = null, origin = "WEB-DL", size = 2_000_000_000L)
        assertEquals(listOf("small4k", "hd"), keys(listOf(hd.copy(facts = hd.facts.copy(avgMbps = null)), small4k), noRuntime))
        // Its runtime known, about 5.9 Mb/s is starved for 4K: just under 1080p.
        assertEquals(listOf("hd", "small4k"), keys(listOf(small4k.copy(facts = small4k.facts.copy(avgMbps = 5.9)), hd), ep))
        // A season pack's share is an estimate too; the same size stated isn't.
        val share = src("share4k", mbps = 4.0, origin = "WEB-DL", size = 1_400_000_000L, estimated = true)
        val stated = src("stated4k", mbps = 4.0, origin = "WEB-DL", size = 1_400_000_000L)
        assertEquals(listOf("share4k", "hd"), keys(listOf(hd, share), ep))
        assertEquals(listOf("hd", "stated4k"), keys(listOf(stated, hd), ep))
        // The picture as a play measured it decides, whatever the size said.
        val measured = by(H1 to played(MediaSpec(width = 3840, height = 2160, videoBps = 3_500_000, videoHow = MediaSpec.How.MEASURED)))
        assertEquals(listOf("hd", "share4k"), keys(listOf(share.copy(release = ReleaseKey(H1, 0)), hd), input(episode = true, runtime = 45, measured = measured)))
        // Within 50–70 an estimate ties with the range: an estimated 68 with HDR10+ before a stated 62; a stated 68 doesn't.
        val est68 = src("est68", mbps = 68.0, hdr = setOf(Hdr.HDR10_PLUS), origin = "WEB-DL", estimated = true)
        val st68 = src("st68", mbps = 68.0, hdr = setOf(Hdr.HDR10_PLUS), origin = "WEB-DL")
        val st62 = src("st62", mbps = 62.0, origin = "WEB-DL")
        assertEquals(listOf("est68", "st62"), keys(listOf(st62, est68), ep))
        assertEquals(listOf("st62", "st68"), keys(listOf(st68, st62), ep))
    }

    // ---- The TV connected now ----

    @Test
    fun theTvConnectedNowDecidesWhatAFileShowsAndTheViewersChoicesHold() {
        val plus = src("plus", hdr = setOf(Hdr.HDR10_PLUS), origin = "WEB-DL", mbps = 60.0)
        val hdr10 = src("hdr10", origin = "WEB-DL", mbps = 62.0)
        assertEquals(listOf("plus", "hdr10"), keys(listOf(hdr10, plus)))
        // HDR10+ turned off by the viewer: no HDR10+ preference, whatever the TV reports.
        assertEquals(listOf("hdr10", "plus"), keys(listOf(hdr10, plus), input(q60r.copy(hdr10PlusReaches = false))))
        // A TV without HDR10+: shown and ranked as HDR10.
        val hdr10Tv = q60r.copy(hdrOrder = listOf(setOf(Hdr.HDR10), setOf(Hdr.HLG)))
        assertEquals("HDR10", PlayRules.tvHdr(plus, hdr10Tv))
        assertEquals(listOf("hdr10", "plus"), keys(listOf(hdr10, plus), input(hdr10Tv)))
        // Sound by the route: TrueHD Atmos over DD+ Atmos only where TrueHD passes through.
        val truehd = src("truehd", audio = "TrueHD Atmos", channels = "7.1", mbps = 60.0)
        val ddp = src("ddp", audio = "DD+ Atmos", channels = "5.1", mbps = 61.0)
        assertEquals(listOf("ddp", "truehd"), keys(listOf(truehd, ddp)))
        val receiver = q60r.copy(sound = setOf(SoundFormat.TRUEHD, SoundFormat.EAC3_JOC, SoundFormat.EAC3, SoundFormat.AC3))
        assertEquals(listOf("truehd", "ddp"), keys(listOf(ddp, truehd), input(receiver)))
    }

    @Test
    fun aDolbyVisionFilePlayedAsItsBaseLayerStaysDolbyVisionForATvThatShowsIt() {
        val p8 = src("p8", hdr = setOf(Hdr.DOLBY_VISION), dvProfile = 8, origin = "WEB-DL", hash = H1)
        val web = src("web", origin = "WEB-DL", mbps = 61.0)
        val onHevc = by(H1 to played(MediaSpec(hdr = "Dolby Vision", dvProfile = 8, decoder = MediaSpec.Decoder.PLAIN,
            dvSignal = DvBaseLayer.SIGNAL_HDR10)))
        // Here (no Dolby Vision): its HDR10, as before; the file is still Dolby Vision 8 with an HDR10 base.
        val here = SourceRank.rank(listOf(p8), input(measured = onHevc)).single()
        assertEquals("HDR10", PlayRules.tvHdr(here, q60r))
        assertEquals(setOf(Hdr.DOLBY_VISION, Hdr.HDR10), SourceRank.asPlayedHere(here.facts, here.measured).hdr)
        assertTrue(PlayRules.badges(here).contains("DV8"))
        // A Dolby Vision TV shows its Dolby Vision: first there.
        val there = SourceRank.rank(listOf(web, p8), input(dvTv, measured = onHevc))
        assertEquals(listOf("p8", "web"), there.map { it.key })
        assertEquals("DV", PlayRules.tvHdr(there.first(), dvTv))
        // An 8.4 file (HLG base) is HLG here; 8.2 (SDR base) is SDR.
        val hlg = by(H1 to played(MediaSpec(hdr = "Dolby Vision", dvProfile = 8, decoder = MediaSpec.Decoder.PLAIN, dvSignal = DvBaseLayer.SIGNAL_HLG)))
        assertEquals("HLG", PlayRules.tvHdr(SourceRank.rank(listOf(p8), input(measured = hlg)).single(), q60r))
        val sdr = by(H1 to played(MediaSpec(hdr = "Dolby Vision", dvProfile = 8, decoder = MediaSpec.Decoder.PLAIN, dvSignal = DvBaseLayer.SIGNAL_SDR)))
        assertNull(PlayRules.tvHdr(SourceRank.rank(listOf(p8), input(measured = sdr)).single(), q60r))
        // A file of no profile known that played on the plain decoder isn't "needs a Dolby Vision TV" any more.
        val bare = src("bare", hdr = setOf(Hdr.DOLBY_VISION), hash = H2)
        val plain = by(H2 to played(MediaSpec(hdr = "Dolby Vision", decoder = MediaSpec.Decoder.PLAIN, dvSignal = DvBaseLayer.SIGNAL_HDR10)))
        val row = SourceRank.rank(listOf(bare), input(measured = plain)).single()
        assertEquals(TvFit.MEASURED_OK to null, row.fit to row.warning)
        assertEquals("HDR10", PlayRules.tvHdr(row, q60r))
        assertEquals("DV", PlayRules.tvHdr(row, dvTv))
    }

    // ---- What a play measured over what the name says ----

    @Test
    fun whatAPlayMeasuredPutsAWrongNameRight() {
        val fake4k = src("fake4k", origin = "WEB-DL", hash = H1)
        val real4k = src("real4k", origin = "WEB-DL", mbps = 40.0)
        val measured = by(H1 to played(MediaSpec(width = 1920, height = 1080, hdr = "HDR10")))
        val ranked = SourceRank.rank(listOf(fake4k, real4k), input(measured = measured))
        assertEquals(listOf("real4k", "fake4k"), ranked.map { it.key })
        val row = ranked.first { it.key == "fake4k" }
        assertEquals(1080, row.facts.height)
        assertEquals(SourceGroup.FHD, row.group)
        assertEquals("1080p · HDR10 · WEB · 54.0 GB", PlayRules.mainLine(row, plan = q60r))
        // A 4K scope picture (3840 × 1600) is 4K all the same.
        val scope = SourceRank.rank(listOf(fake4k), input(measured = by(H1 to played(MediaSpec(width = 3840, height = 1600, hdr = "HDR10"))))).single()
        assertEquals(2160, scope.facts.height)
        assertEquals(SourceGroup.UHD, scope.group)
        // "HDR10" in the name, SDR in the file: SDR, after an HDR10 copy.
        val sdr = SourceRank.rank(listOf(fake4k, real4k), input(measured = by(H1 to played(MediaSpec(width = 3840, height = 2160, hdr = "SDR")))))
        assertEquals(listOf("real4k", "fake4k"), sdr.map { it.key })
        assertNull(PlayRules.tvHdr(sdr.last(), q60r))
        // Sound as heard over the name's: TrueHD Atmos 7.1 where it said DD 5.1, ranked and shown so.
        val named = src("named", audio = "DD", channels = "5.1", hash = H3)
        val heard = SourceRank.rank(listOf(named), input(measured = by(H3 to played(MediaSpec(audioCodec = "TrueHD", atmos = true, channels = 8))))).single()
        val facts = SourceRank.asPlayedHere(heard.facts, heard.measured)
        assertEquals("TrueHD Atmos" to "7.1", facts.audio to facts.channels)
        // A film's file of no index whose size isn't this row's was another film's: its picture isn't this one's.
        val other = src("other", origin = "WEB-DL", hash = H4)
        val collection = by(H4 to played(MediaSpec(width = 1920, height = 1080, sizeBytes = 9_000_000_000L)))
        val keyed = other.copy(release = ReleaseKey(H4, null), facts = other.facts.copy(sizeExact = true))
        assertEquals(2160, SourceRank.rank(listOf(keyed), input(measured = collection)).single().facts.height)
    }

    @Test
    fun aKeptHdr10PlusFallbackChangesWordsRankAndReasonTogetherOnce() {
        // Two HDR10+ copies in the range: the bigger first. A play of it then finds its HDR10+ not on every frame.
        val plus = src("plus", hdr = setOf(Hdr.HDR10_PLUS), origin = "WEB-DL", mbps = 60.0, hash = H1)
        val native = src("native", hdr = setOf(Hdr.HDR10_PLUS), origin = "WEB-DL", mbps = 58.0)
        assertEquals(listOf("plus", "native"), keys(listOf(native, plus)))
        val held = played(MediaSpec(hdr = "HDR10", decoder = MediaSpec.Decoder.PLAIN, hdr10Plus = true, hdr10PlusHeld = Hdr10PlusWatch.GAPS,
            overallBps = 60_000_000, sizeBytes = 54_000_000_000L))
        val ranking = SourceRank.ranking(listOf(plus, native), input(measured = by(H1 to held)))
        // Its row, its place and the Best's reason all say HDR10 now: the other copy is Best for its HDR10+.
        assertEquals(listOf("native", "plus"), ranking.sources.map { it.key })
        assertEquals("native", ranking.best?.key)
        val row = ranking.sources.first { it.key == "plus" }
        assertEquals("HDR10", PlayRules.tvHdr(row, q60r))
        assertEquals("4K · HDR10 · WEB · 54.0 GB", PlayRules.mainLine(row, plan = q60r))
        assertEquals(RankStep.DYNAMIC_HDR, ranking.why?.step)
        assertEquals("plus", ranking.why?.beatenKey)
        assertEquals("no HDR10+", ranking.why?.lacks)
        assertEquals(setOf(Hdr.HDR10_PLUS), ranking.why?.hdr)
        // Its list ranks again once for the finding, not again as the same figures are kept.
        val ranks = MeasuredRerank()
        val figures = held.spec!!.copy(hdr10PlusHeld = 0)
        ranks.newPlay(null)
        assertTrue(ranks.kept(MeasuredRerank.Facts.of(figures, null, now)))
        assertTrue(ranks.held(Hdr10PlusWatch.GAPS))
        assertFalse(ranks.held(Hdr10PlusWatch.GAPS))
        assertFalse(ranks.kept(MeasuredRerank.Facts.of(held.spec, null, now)))
    }

    @Test
    fun aListRanksAgainOnlyWhenWhatRankingReadsChanged() {
        val spec = MediaSpec(width = 3840, height = 2160, hdr = "HDR10", overallBps = 60_400_000, sizeBytes = 54_000_000_000L,
            videoBps = 55_000_000, videoHow = MediaSpec.How.MEASURED, playedAt = 1, measuredSecs = 600)
        val day = 24 * 3600_000L
        val ranks = MeasuredRerank()
        ranks.newPlay(MeasuredRerank.Facts.of(spec, CopyHealth(watchedMs = 600_000, at = now - day), now))
        // Played again, measured the same (its date, time watched and a rate's last decimals aside): nothing.
        assertFalse(ranks.kept(MeasuredRerank.Facts.of(spec.copy(playedAt = 2, measuredSecs = 900, overallBps = 60_420_000, videoBps = 55_100_000),
            CopyHealth(watchedMs = 900_000, at = now), now)))
        // It keeps buffering now: once.
        val buffering = CopyHealth(stalls = 4, watchedMs = 120_000, at = now)
        assertTrue(ranks.kept(MeasuredRerank.Facts.of(spec, buffering, now)))
        assertFalse(ranks.kept(MeasuredRerank.Facts.of(spec, buffering, now)))
        // Its picture's data falls under what a 4K frame needs: once; drifting under it, nothing.
        val thin = spec.copy(videoBps = 5_000_000)
        assertTrue(ranks.kept(MeasuredRerank.Facts.of(thin, buffering, now)))
        assertFalse(ranks.kept(MeasuredRerank.Facts.of(thin.copy(videoBps = 4_800_000), buffering, now)))
        // A copy never measured: its first figures, then its exact size, each once.
        ranks.newPlay(null)
        val first = MediaSpec(width = 1920, height = 1080, videoBps = 9_000_000, videoHow = MediaSpec.How.MEASURED)
        assertTrue(ranks.kept(MeasuredRerank.Facts.of(first, null, now)))
        assertFalse(ranks.kept(MeasuredRerank.Facts.of(first, null, now)))
        assertTrue(ranks.kept(MeasuredRerank.Facts.of(first.copy(sizeBytes = 4_000_000_000L), null, now)))
    }

    // ---- The next episode: its release goes on only among suitable copies ----

    @Test
    fun theNextEpisodeKeepsItsReleaseOnlyAmongCopiesAsSuitable() {
        val like = src("last", 1080, emptySet(), 6.0, "WEB-DL", binge = "torrentio|1080p|NTb")
        val big = src("big", mbps = 20.0, origin = "WEB-DL", hash = H1, binge = "torrentio|4k|BIG")
        val ntb = src("ntb", 1080, emptySet(), 6.0, "WEB-DL", hash = H2, binge = "torrentio|1080p|NTb")
        val ep = input(episode = true, runtime = 45)
        // Its release group goes on: the 1080p NTb copy, though a 4K one is Best.
        val ranked = SourceRank.rank(listOf(big, ntb), ep)
        assertEquals("big", SourceRank.best(ranked)?.key)
        assertEquals("ntb", SourceRank.keepOn(ranked.filter { it.eligible }, like)?.key)
        // That copy buffered here lately: not as suitable here, so the Best.
        val buffered = input(episode = true, runtime = 45, measured = by(H2 to played(null, CopyHealth(stalls = 4, watchedMs = 120_000, at = now))))
        assertNull(SourceRank.keepOn(SourceRank.rank(listOf(big, ntb), buffered).filter { it.eligible }, like))
        // The same add-on alone doesn't beat a better picture: Torrentio's 1080p against MediaFusion's 4K.
        val plain = src("last2", 1080, emptySet(), 6.0, "WEB-DL")
        val mf4k = src("mf4k", mbps = 20.0, origin = "WEB-DL", addon = Addon.MEDIAFUSION)
        val tio1080 = src("tio1080", 1080, emptySet(), 6.0, "WEB-DL")
        assertNull(SourceRank.keepOn(SourceRank.rank(listOf(mf4k, tio1080), ep), plain))
        // Among copies as good as the Best, the same kind still goes on.
        val tio4k = src("tio4k", mbps = 20.0, origin = "WEB-DL")
        val last4k = src("last4k", mbps = 18.0, origin = "WEB-DL")
        val mfRemux = src("mfRemux", mbps = 20.0, origin = "REMUX", addon = Addon.MEDIAFUSION)
        val four = SourceRank.rank(listOf(mfRemux, tio4k), ep)
        assertEquals("mfRemux", SourceRank.best(four)?.key)
        assertEquals("tio4k", SourceRank.keepOn(four, last4k)?.key)
    }

    // ---- Late updates keep focus by the copy ----

    @Test
    fun aRowThatMovesToAnotherKindKeepsFocusByItsCopy() {
        val target = SourceTarget(Title("tt0000001", Kind.MOVIE, "Film", runtime = "120 min"))
        val states = mapOf(Addon.TORRENTIO to AddonState.Answered(2))
        val a = src("a", origin = "WEB-DL", hash = H1)
        val b = src("b", mbps = 40.0, origin = "WEB-DL")
        val before = SourcesModel.items(SourceList(target, states, listOf(a, b), a, null), 0, emptySet())
        val moved = SourceRank.rank(listOf(a, b), input(measured = by(H1 to played(MediaSpec(width = 1920, height = 1080)))))
        val after = SourcesModel.items(SourceList(target, states, moved, moved.first(), null), 0, emptySet())
        assertEquals("src:FHD:a", SourcesModel.focusKey("src:UHD:a", before, after))
        assertEquals("src:UHD:b", SourcesModel.focusKey("src:UHD:b", before, after))
        assertNull(SourcesModel.focusKey("src:UHD:gone", before, after))
    }
}
