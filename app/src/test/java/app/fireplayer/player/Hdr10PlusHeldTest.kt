package app.fireplayer.player

import app.fireplayer.data.MemoryPrefs
import app.fireplayer.player.Hdr10PlusFrames.frame
import app.fireplayer.player.Hdr10PlusFrames.payload
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HDR10+ found wanting ([Hdr10PlusWatch.MALFORMED], [Hdr10PlusWatch.GAPS]): whose it is when a playlist reads the next
 * film ahead ([Hdr10PlusStreams], [PlayFacts]), held for the rest of the screen ([Hdr10PlusLatch]) and kept with the copy
 * at once, whatever its rates ([QualitySeen]); and what a play keeps of a copy never wiping out another's.
 */
class Hdr10PlusHeldTest {

    private val pass = Hdr10PlusWatch.PASS
    private val gaps = Hdr10PlusWatch.GAPS

    /** A screen's latch over [store], its copies keyed "k|<link>" (null for [keyless] links), writes waiting in [queue]. */
    private class Screen(val store: MemoryPrefs = MemoryPrefs(), val keyless: Set<String> = emptySet()) {
        val queue = ArrayDeque<Runnable>()
        val latch = Hdr10PlusLatch(
            key = { link -> if (link in keyless) null else "k|$link" },
            saved = { s -> s.key?.let { store.getString(it, null) }?.let { MediaSpec.decode(it)?.hdr10PlusHeld } ?: 0 },
            keep = { key, why -> QualitySeen.keepHeld(store, key, why) },
            later = { queue.addLast(it) },
        )
        fun player() = Hdr10PlusStreams(latch)
        fun runWrites() { while (queue.isNotEmpty()) queue.removeFirst().run() }
        fun record(link: String): MediaSpec? = store.getString("k|$link", null)?.let { MediaSpec.decode(it) }
    }

    private fun with() = frame(payload())
    private fun bare() = frame(null)
    private fun masked(b: ByteBuffer) = Hdr10PlusMask.count(b) == 0

    /** Plays [frames] into [p], HDR10+ going to the decoder (the TV takes it). */
    private fun play(p: Hdr10PlusStreams, vararg frames: ByteBuffer) {
        for (f in frames) p.sample(f, pass, false)
    }

    @Test
    fun aFrameWithoutHdr10PlusFoundBeforeAnyRateIsMeasuredIsKeptWithTheCopyAtOnce() {
        val screen = Screen()
        val p = screen.player()
        p.start("early-A", "1", "video/hevc")
        play(p, with(), with(), with())
        assertTrue(screen.queue.isEmpty())
        // The fourth frame comes without it: masked from here, and its keeping waits off the playback thread.
        val fourth = bare()
        play(p, fourth, with())
        assertEquals(1, screen.queue.size)
        assertNull(screen.record("early-A"))
        screen.runWrites()
        // Kept with nothing measured yet: the finding alone, the rest of the record left for the play's rates.
        val kept = screen.record("early-A")!!
        assertEquals(gaps, kept.hdr10PlusHeld)
        assertTrue(kept.hdr10Plus)
        assertEquals(0L, kept.measuredSecs)
        assertEquals(MediaSpec.How.NONE, kept.videoHow)
        // Once: the same finding again (the frames after) writes nothing more.
        play(p, bare(), with())
        assertTrue(screen.queue.isEmpty())
        assertFalse(QualitySeen.keepHeld(screen.store, "k|early-A", gaps))
        // The play's first measured save comes after, its own figures with nothing held of the stream on screen
        // (Picture & sound hadn't heard yet): the screen's finding goes with them, never lost to them.
        val measured = MediaSpec(videoCodec = "HEVC", width = 3840, height = 2160, videoBps = 30_000_000,
            videoHow = MediaSpec.How.MEASURED, measuredSecs = 40, hdr10Plus = true, playedAt = 1_765_000_000_000L)
        val now = screen.latch.withHeld(measured, "k|early-A", "early-A")
        QualitySeen.keep(screen.store, "k|early-A", MediaSpec.encode(MediaSpec.merged(null, now)))
        val after = screen.record("early-A")!!
        assertEquals(gaps, after.hdr10PlusHeld)
        assertEquals(30_000_000L, after.videoBps)
        // The next play (another screen, its own latch) starts it masked from its first frame.
        val next = Screen(screen.store)
        val p2 = next.player()
        p2.start("early-A", "1", "video/hevc")
        val first = with()
        play(p2, first)
        assertTrue(masked(first))
        assertEquals(gaps, PlayFacts.of("early-A")!!.hdr10PlusHeld)
        assertTrue(next.queue.isEmpty())
    }

    @Test
    fun partialSavesKeepWhatWasFoundAndMeasuredBefore() {
        val full = MediaSpec(videoCodec = "HEVC", profile = "Main 10", width = 3840, height = 2160, fps = 23.976f, bitDepth = 10,
            hdr = "HDR10", videoBps = 40_000_000, videoHow = MediaSpec.How.MEASURED, audioCodec = "TrueHD", channels = 8,
            audioBps = 4_000_000, audioHow = MediaSpec.How.MEASURED, sizeBytes = 60_000_000_000L, overallBps = 45_000_000,
            measuredSecs = 3_000, audioLangs = "en", hdr10Plus = true, hdrInfo = true, playedAt = 1_764_000_000_000L)
        // A finding kept with nothing measured: everything measured before stays, the finding with it.
        val held = MediaSpec.merged(full, MediaSpec(hdr10Plus = true, hdr10PlusHeld = gaps))
        assertEquals(full.copy(hdr10PlusHeld = gaps), held)
        // A measured play after a record that is only a finding: its figures, the finding kept.
        val onlyFinding = MediaSpec(hdr10Plus = true, hdr10PlusHeld = Hdr10PlusWatch.MALFORMED)
        val measured = full.copy(hdr10PlusHeld = 0, measuredSecs = 600, playedAt = 1_765_000_000_000L)
        val m = MediaSpec.merged(onlyFinding, measured)
        assertEquals(Hdr10PlusWatch.MALFORMED, m.hdr10PlusHeld)
        assertEquals(600L, m.measuredSecs)
        assertEquals(40_000_000L, m.videoBps)
        // A save whose rate was counted over no film yet doesn't replace the figures of 3,000 s; its findings count.
        val zero = MediaSpec(videoCodec = "HEVC", width = 3840, height = 2160, videoBps = 90_000_000, videoHow = MediaSpec.How.MEASURED,
            measuredSecs = 0, decoder = MediaSpec.Decoder.PLAIN, playedAt = 1_765_000_000_000L)
        val z = MediaSpec.merged(full.copy(hdr10PlusHeld = gaps), zero)
        assertEquals(40_000_000L, z.videoBps)
        assertEquals(3_000L, z.measuredSecs)
        assertEquals(gaps, z.hdr10PlusHeld)
        assertEquals("TrueHD", z.audioCodec)
        assertEquals(MediaSpec.Decoder.PLAIN, z.decoder)
        assertEquals(1_765_000_000_000L, z.playedAt)
        // Neither measured: the facts either one has, the finding kept.
        val stated = MediaSpec(videoCodec = "HEVC", hdr = "HDR10", videoBps = 35_000_000, videoHow = MediaSpec.How.STATED)
        val s = MediaSpec.merged(onlyFinding, stated)
        assertEquals(Hdr10PlusWatch.MALFORMED, s.hdr10PlusHeld)
        assertEquals(35_000_000L, s.videoBps)
        assertEquals(MediaSpec.How.STATED, s.videoHow)
        // A Dolby Vision decoder playing it shows its Dolby Vision and needs nothing of its HDR10+: the finding stays
        // with the copy all the same, for a play on the HEVC decoder.
        val dv = MediaSpec(hdr = "Dolby Vision", dvProfile = 8, decoder = MediaSpec.Decoder.DOLBY_VISION, hdr10Plus = true,
            measuredSecs = 300, videoBps = 30_000_000, videoHow = MediaSpec.How.MEASURED)
        assertEquals(gaps, MediaSpec.merged(dv.copy(decoder = MediaSpec.Decoder.PLAIN, hdr10PlusHeld = gaps), dv).hdr10PlusHeld)
        // Read back as kept.
        assertEquals(held, MediaSpec.decode(MediaSpec.encode(held)))
    }

    @Test
    fun theNextEpisodeReadAheadIsNeverTakenForTheOneOnScreen() {
        val screen = Screen()
        val p = screen.player()
        p.start("ahead-ep1", "1", "video/hevc")
        play(p, with(), with(), with())
        // A while before episode 1 ends, the renderer reads episode 2: its first HDR10+ comes after frames without.
        p.start("ahead-ep2", "1", "video/hevc")
        val late = with()
        play(p, bare(), bare(), late)
        assertTrue(masked(late))
        // Episode 1, still on screen, is as it played; episode 2's finding is its own.
        val ep1 = PlayFacts.of("ahead-ep1")!!
        assertTrue(ep1.hdr10PlusSeen)
        assertFalse(ep1.hdr10PlusKept)
        assertEquals(0, ep1.hdr10PlusHeld)
        assertEquals("k|ahead-ep1", ep1.key)
        val ep2 = PlayFacts.of("ahead-ep2")!!
        assertEquals(gaps, ep2.hdr10PlusHeld)
        assertEquals("k|ahead-ep2", ep2.key)
        assertTrue(ep2.generation > ep1.generation)
        // Kept under episode 2's own key; episode 1's save carries nothing of it.
        screen.runWrites()
        assertEquals(gaps, screen.record("ahead-ep2")!!.hdr10PlusHeld)
        assertNull(screen.record("ahead-ep1"))
        assertEquals(0, screen.latch.heldFor("k|ahead-ep1", "ahead-ep1"))
        val save = screen.latch.withHeld(MediaSpec(hdr10Plus = ep1.hdr10PlusSeen, hdr10PlusHeld = ep1.hdr10PlusHeld,
            measuredSecs = 30, videoBps = 20_000_000, videoHow = MediaSpec.How.MEASURED), "k|ahead-ep1", "ahead-ep1")
        assertEquals(0, save.hdr10PlusHeld)
        assertEquals(gaps, screen.latch.heldFor("k|ahead-ep2", "ahead-ep2"))
    }

    @Test
    fun aLateWordFromAnEarlierStartOfAStreamNeverReplacesANewerOnes() {
        PlayFacts.told(PlayFacts.Stream("stale-L", "k|stale-L", "1", 1_000_000L, "video/hevc", hdr10PlusSeen = true))
        PlayFacts.told(PlayFacts.Stream("stale-L", "k|stale-L", "1", 999_999L, "video/hevc", hdr10PlusSeen = true,
            hdr10PlusKept = true, hdr10PlusHeld = gaps))
        assertEquals(1_000_000L, PlayFacts.of("stale-L")!!.generation)
        assertEquals(0, PlayFacts.of("stale-L")!!.hdr10PlusHeld)
        // The player before (still letting go) tells late, after the new player started the same film.
        val screen = Screen()
        val old = screen.player()
        old.start("stale-M", "1", "video/hevc")
        val fresh = screen.player()
        fresh.start("stale-M", "1", "video/dolby-vision")
        old.tell()
        assertEquals("video/dolby-vision", PlayFacts.of("stale-M")!!.decoderMime)
        // A finding waiting to be kept when another stream has started is kept as whose it was.
        val p = screen.player()
        p.start("stale-A", "1", "video/hevc")
        play(p, with(), bare())
        p.start("stale-B", "1", "video/hevc")
        play(p, with(), with())
        screen.runWrites()
        assertEquals(gaps, screen.record("stale-A")!!.hdr10PlusHeld)
        assertNull(screen.record("stale-B"))
        assertEquals(0, PlayFacts.of("stale-B")!!.hdr10PlusHeld)
        // Nothing told of a link: nothing said of it.
        assertNull(PlayFacts.of("stale-never"))
        assertNull(PlayFacts.of(null))
    }

    @Test
    fun aStreamGivenAgainBeforeItsFindingIsKeptStartsMaskedOnlyWhereItWasFound() {
        val screen = Screen()
        val p = screen.player()
        p.start("again-A", "1", "video/hevc")
        play(p, with(), with(), bare())
        assertEquals(1, screen.queue.size)
        // Not kept yet: a jump to another film of the list and back, the renderer given it again.
        p.start("again-A", "1", "video/hevc")
        val first = with()
        play(p, first)
        assertTrue(masked(first))
        assertTrue(PlayFacts.of("again-A")!!.hdr10PlusKept)
        // A new decoder for it, and the player built again (back from the TV's home screen): still masked.
        p.decoder("video/hevc")
        val later = with()
        play(p, later)
        assertTrue(masked(later))
        val rebuilt = screen.player()
        rebuilt.start("again-A", "1", "video/hevc")
        val firstAgain = with()
        play(rebuilt, firstAgain)
        assertTrue(masked(firstAgain))
        // Its other video track and another film are looked at afresh.
        rebuilt.start("again-A", "2", "video/hevc")
        val otherTrack = with()
        play(rebuilt, otherTrack)
        assertFalse(masked(otherTrack))
        rebuilt.start("again-B", "1", "video/hevc")
        val otherFilm = with()
        play(rebuilt, otherFilm)
        assertFalse(masked(otherFilm))
        // Kept once, however often it started again meanwhile.
        assertEquals(1, screen.queue.size)
        screen.runWrites()
        assertEquals(gaps, screen.record("again-A")!!.hdr10PlusHeld)
    }

    @Test
    fun aCopyWithNoLastingKeyIsHeldForThisScreenOnly() {
        val screen = Screen(keyless = setOf("keyless-A"))
        val p = screen.player()
        p.start("keyless-A", "1", "video/hevc")
        assertNull(PlayFacts.of("keyless-A")!!.key)
        play(p, with(), bare())
        // Nothing to keep it by: nothing written, nothing made up from its link or its name.
        assertTrue(screen.queue.isEmpty())
        assertTrue(screen.store.values.isEmpty())
        // Held for the rest of this screen all the same.
        p.start("keyless-A", "1", "video/hevc")
        val first = with()
        play(p, first)
        assertTrue(masked(first))
        assertEquals(gaps, screen.latch.heldFor(null, "keyless-A"))
        // A later screen looks again.
        val next = Screen(screen.store, keyless = setOf("keyless-A")).player()
        next.start("keyless-A", "1", "video/hevc")
        val fresh = with()
        play(next, fresh)
        assertFalse(masked(fresh))
    }

    @Test
    fun keepingOneCopysRecordNeverClearsAnother() {
        // A store past the 400 entries that once cleared it whole: Continue Watching's frame rates, how copies played,
        // what they measured, on every profile, the copy playing and the next episode's among them.
        val store = MemoryPrefs()
        for (i in 0 until 150) {
            store.values["c$i"] = MediaSpec.encode(MediaSpec(videoCodec = "HEVC", measuredSecs = 60, hdr10PlusHeld = if (i == 7) gaps else 0,
                hdr10Plus = i == 7))
            store.values["h|c$i"] = CopyHealth.encode(CopyHealth(watchedMs = 60_000L))
            store.values["fps|c$i"] = 23.976f
        }
        val before = store.values.toMap()
        assertTrue(before.size >= 400)
        assertTrue(QualitySeen.keep(store, "new", MediaSpec.encode(MediaSpec(videoCodec = "AV1", measuredSecs = 30))))
        assertTrue(QualitySeen.keepHeld(store, "another", Hdr10PlusWatch.MALFORMED))
        assertEquals(before.size + 2, store.values.size)
        for ((k, v) in before) assertEquals(v, store.values[k])
        // The same record again writes nothing; a finding for a copy kept before adds to its record alone.
        assertFalse(QualitySeen.keep(store, "new", store.values["new"] as String))
        assertTrue(QualitySeen.keepHeld(store, "c3", gaps))
        assertEquals(gaps, MediaSpec.decode(store.values["c3"] as String)!!.hdr10PlusHeld)
        assertEquals("HEVC", MediaSpec.decode(store.values["c3"] as String)!!.videoCodec)
        assertEquals(23.976f, store.values["fps|c3"])
        assertNotNull(store.values["h|c3"])
    }
}
