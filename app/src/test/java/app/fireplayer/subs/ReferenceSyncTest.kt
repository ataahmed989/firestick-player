package app.fireplayer.subs

import app.fireplayer.subs.FakeFilm.Break
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/**
 * Lining downloaded subtitles up against the film's own subtitle track as it loads ([EmbeddedCues], [ReferenceSync]),
 * on made-up films: another language's lines (split, joined and timed a little differently), SDH with sound notes,
 * pictures, forced-only tracks, ad breaks, seeking both ways and subtitles already lined up.
 */
class ReferenceSyncTest {

    private val min = 60_000L
    private val seeds = 1L..8L

    private fun near(expected: Long, actual: Long?, within: Long = 300) = actual != null && abs(expected - actual) <= within

    /** A cue of the film's own track, in film time; [text] null for a picture. */
    class Cue(val startMs: Long, val endMs: Long, val text: String?)

    /** The film's own track: its lines where they are in the film (not in the ads), as [kind] would have them. */
    private fun ownTrack(film: FakeFilm, seed: Long, kind: String): List<Cue> {
        val rnd = Random(seed * 31 + kind.hashCode())
        val placed = ArrayList<Cue>()
        for (p in film.pieces) {
            val d = p.delayMs ?: continue
            for (l in film.lines) {
                val s = l.startMs + d
                if (s >= p.fromMs && s < p.toMs) placed += Cue(s, minOf(l.endMs + d, p.toMs), "Line at $s.")
            }
        }
        if (kind == "same") return placed
        val out = ArrayList<Cue>()
        var i = 0
        while (i < placed.size) {
            var c = placed[i]
            val r = rnd.nextDouble()
            // Another language: some lines split in two, some joined with the next, all timed a little differently.
            if (kind != "pictures" && r < 0.15 && c.endMs - c.startMs > 1_400) {
                val mid = (c.startMs + c.endMs) / 2
                out += Cue(c.startMs, mid - 80, c.text)
                c = Cue(mid + 80, c.endMs, c.text)
            } else if (kind != "pictures" && r < 0.25 && i + 1 < placed.size && placed[i + 1].startMs - c.endMs < 700) {
                c = Cue(c.startMs, placed[i + 1].endMs, c.text)
                i++
            }
            val s = c.startMs + rnd.nextInt(500) - 250
            val e = maxOf(s + 400, c.endMs + rnd.nextInt(800) - 400)
            out += Cue(s, e, if (kind == "pictures") null else c.text)
            // SDH: sound notes in the pauses, and speakers named.
            if (kind == "sdh" && rnd.nextDouble() < 0.3) out += Cue(e + 150, e + 1_400, listOf("[door slams]", "(TENSE MUSIC)", "♪ ♪")[rnd.nextInt(3)])
            i++
        }
        return out.sortedBy { it.startMs }
    }

    /**
     * Plays [film] with its own track [cues] loading [aheadMs] ahead of where it plays, the way the player loads it,
     * and lines [tracker] up against it the way [AutoSync]'s worker thread does (once a second of film played).
     */
    private class Loading(
        val film: FakeFilm,
        val cues: List<Cue>,
        info: ReferenceCues.Info,
        val tracker: OffsetTracker,
        val aheadMs: Long = 120_000,
    ) {
        val source = EmbeddedCues.Source("film")
        val sync = ReferenceSync()
        /** Each decision with where the film was playing when it was made. */
        val decisions = ArrayList<Pair<Long, OffsetTracker.Decision>>()
        var playMs = 0L
            private set
        private var loadedMs = 0L
        private val picture = info.picture

        init {
            source.track(1, info)
            source.tracksKnown = true
        }

        fun play(toMs: Long) {
            while (playMs < toMs) {
                playMs = minOf(playMs + 1_000, toMs)
                load(minOf(playMs + aheadMs, film.lengthMs))
                if (!sync.due(source)) continue
                val snap = source.snapshot() ?: continue
                for (d in sync.advance(snap, tracker)) decisions += playMs to d
            }
        }

        fun seek(toMs: Long) {
            playMs = toMs
            loadedMs = toMs
            source.loaded(toMs)
        }

        private fun load(toMs: Long) {
            while (loadedMs < toMs) {
                val next = minOf(loadedMs + 40, toMs)
                for (c in cues) if (c.startMs >= loadedMs && c.startMs < next) {
                    if (picture) {
                        // A picture with no end of its own, then the screen cleared.
                        source.cue(1, c.startMs, null, 1, emptyList())
                        source.cue(1, c.endMs, null, 0, emptyList())
                    } else {
                        source.cue(1, c.startMs, c.endMs - c.startMs, 1, listOf(c.text!!))
                    }
                }
                source.loaded(next)
                loadedMs = next
            }
        }

        val moves get() = decisions.map { it.second }.filter { it.outcome == OffsetTracker.Outcome.MOVED }
    }

    private fun info(language: String = "fr", forced: Boolean = false, sdh: Boolean = false, picture: Boolean = false) =
        ReferenceCues.Info("3", language, null, forced, sdh, picture)

    /**
     * Every delay found is one the film has, and every line after the first few minutes gets the right one, but for
     * the last few seconds before an ad: in talkative films where a change begins is only known to within a line or two
     * (as with listening), and just before an ad it makes no difference to the next minute.
     */
    private fun checkRight(name: String, film: FakeFilm, tracker: OffsetTracker, fromMs: Long = 0) {
        val truth = film.pieces.mapNotNull { it.delayMs }
        for (s in tracker.segments) assertTrue("$name: made up ${s.delayMs} in ${tracker.segments}", truth.any { near(it, s.delayMs) })
        for (l in film.lines) {
            val d = film.truthAt(l.startMs + film.truthAt(l.startMs))
            val at = l.startMs + d
            if (at < fromMs + 3 * min || film.ads.any { at in it.fromMs - 10_000..it.toMs + 5_000 }) continue
            assertTrue("$name: at ${OffsetTracker.clock(at)} ${tracker.delayAt(at)} for $d, ${tracker.segments}", near(d, tracker.delayAt(at)))
        }
    }

    /**
     * For each ad, how long after it ended the delay was right where the first line after it is (negative: before
     * the ad was on screen, as loading is ahead); null if never.
     */
    private fun followed(film: FakeFilm, run: Loading): List<Long?> {
        val stretches = film.pieces.filter { it.delayMs != null }
        return film.ads.mapIndexed { k, ad ->
            val want = stretches[k + 1].delayMs!!
            val firstLine = film.lines.map { it.startMs + want }.filter { it >= ad.toMs }.minOrNull() ?: return@mapIndexed null
            run.decisions.firstOrNull { (_, d) -> d.toMs >= ad.toMs && near(want, OffsetTracker.delayAt(d.segments, firstLine)) }?.first?.minus(ad.toMs)
        }
    }

    private fun bumpers(seed: Long, pace: FakeFilm.Pace = FakeFilm.TALKY) = FakeFilm.make(seed, minutes = 48, delayMs = 1_400, pace = pace,
        breaks = (1..3).map { Break(it * 12 * min, adMs = 45_000, skipMs = 30_000) })

    @Test
    fun anotherLanguageFollowsEveryBreakBeforeItsOnScreen() {
        for (pace in listOf("sparse" to FakeFilm.SPARSE, "talky" to FakeFilm.TALKY)) {
            val lags = ArrayList<Long>()
            for (seed in seeds) {
                val film = bumpers(seed, pace.second)
                val run = Loading(film, ownTrack(film, seed, "language"), info(), OffsetTracker(film.subs, clean = true))
                run.play(film.lengthMs)
                checkRight("language ${pace.first} seed $seed", film, run.tracker)
                for (lag in followed(film, run)) { assertNotNull("${pace.first} seed $seed: a break never followed", lag); lags += lag!! }
            }
            lags.sort()
            println("film's own subtitles, ${pace.first}, 3 breaks × ${seeds.count()}: right ${-lags.last() / 1000} .. ${-lags.first() / 1000} s " +
                "before the ad ends (median ${-lags[lags.size / 2] / 1000}; negative: after)")
            // Loading two minutes ahead, a break in a talkative episode is followed before it's played; in sparse talk
            // most are, a first break (no jump known yet) sometimes a minute or two after.
            if (pace.second == FakeFilm.TALKY) assertTrue("followed $lags", lags.last() <= 0) else assertTrue("followed $lags", lags[lags.size / 2] <= 0)
        }
    }

    @Test
    fun sdhSoundNotesAreLeftOut() {
        assertFalse(ReferenceCues.talks("[door slams]"))
        assertFalse(ReferenceCues.talks("(TENSE MUSIC)"))
        assertFalse(ReferenceCues.talks("♪ La la la ♪"))
        assertFalse(ReferenceCues.talks("<i>[sighs]</i>"))
        assertTrue(ReferenceCues.talks("JOHN: Where were you?"))
        assertTrue(ReferenceCues.talks("[sighs] Fine."))
        assertTrue(ReferenceCues.talks("- (whispering) Come here."))
        for (seed in seeds) {
            val film = bumpers(seed)
            val cues = ownTrack(film, seed, "sdh")
            val run = Loading(film, cues, info(language = "en", sdh = true), OffsetTracker(film.subs, clean = true))
            run.play(film.lengthMs)
            val notes = cues.count { !ReferenceCues.talks(it.text!!) }
            assertTrue(notes > 50)
            assertEquals(cues.size - notes, run.source.snapshot()!!.cueCount)
            checkRight("sdh seed $seed", film, run.tracker)
            assertTrue(followed(film, run).all { it != null && it <= 0 })
        }
    }

    @Test
    fun picturesWork() {
        for (seed in seeds) {
            val film = bumpers(seed)
            val run = Loading(film, ownTrack(film, seed, "pictures"), info(picture = true), OffsetTracker(film.subs, clean = true))
            run.play(film.lengthMs)
            checkRight("pictures seed $seed", film, run.tracker)
            assertTrue(followed(film, run).all { it != null && it <= 0 })
        }
    }

    @Test
    fun seekingBothWays() {
        for (seed in seeds) {
            val film = bumpers(seed)
            val run = Loading(film, ownTrack(film, seed, "language"), info(), OffsetTracker(film.subs, clean = true))
            run.play(16 * min); run.seek(30 * min); run.play(33 * min); run.seek(5 * min); run.play(14 * min); run.seek(40 * min); run.play(film.lengthMs)
            val truth = film.pieces.mapNotNull { it.delayMs }
            for (s in run.tracker.segments) assertTrue("seek seed $seed: ${run.tracker.segments}", truth.any { near(it, s.delayMs) })
            // Where it played, after the first few minutes, the delay is right.
            for (at in listOf(6 * min, 10 * min, 13 * min, 31 * min, 32 * min, 41 * min, 47 * min)) {
                assertTrue("seek seed $seed at ${at / min} min: ${run.tracker.segments}", near(film.truthAt(at), run.tracker.delayAt(at)))
            }
        }
    }

    @Test
    fun alreadyLinedUpStaysPut() {
        for (seed in seeds) {
            val film = bumpers(seed)
            val known = film.pieces.filter { it.delayMs != null }.map { OffsetTracker.Segment(it.fromMs, it.delayMs!!) }
            val run = Loading(film, ownTrack(film, seed, "language"), info(), OffsetTracker(film.subs, known, knownJumps = listOf(15_000L, -8_000L), clean = true))
            run.play(film.lengthMs)
            assertEquals("seed $seed: ${run.moves}", 0, run.moves.size)
            checkRight("synced seed $seed", film, run.tracker)
        }
    }

    @Test
    fun aDelayTheWordsSayIsntMovedByTheTiming() {
        for (seed in seeds) {
            val film = FakeFilm.make(seed, minutes = 20, delayMs = 1_400, pace = FakeFilm.TALKY)
            // Lined up by the words at 200 ms, on a track whose timing says 1.4 s (lines up longer than the file's, say).
            fun run(words: Long?): Loading {
                val tracker = OffsetTracker(film.subs, listOf(OffsetTracker.Segment(0, 200)), clean = true)
                tracker.wordsSay = { from, to -> words?.let { LineWords.Match(it, 5, 0, from, to) } }
                return Loading(film, ownTrack(film, seed, "same"), info(language = "en"), tracker).apply { play(film.lengthMs) }
            }
            // The words not sure anywhere: the timing moves it, as ever.
            assertTrue("seed $seed: timing alone", near(1_400, OffsetTracker.delayAt(run(null).tracker.segments, film.lengthMs - min)))
            // The words sure of the delay in use: nothing moves it, and it's kept as checked.
            val kept = run(200)
            assertEquals("seed $seed: ${kept.moves}", 0, kept.moves.size)
            assertEquals(listOf(200L), kept.tracker.segments.map { it.delayMs })
            assertTrue("seed $seed: kept by the words", kept.decisions.any { it.second.outcome == OffsetTracker.Outcome.KEPT && "the words say" in it.second.note })
            // The words saying what the timing says: it moves.
            assertTrue("seed $seed: words and timing", near(1_400, OffsetTracker.delayAt(run(1_400).tracker.segments, film.lengthMs - min)))
        }
    }

    @Test
    fun checkSyncByTheWordsKeepsTheDelayAtOnce() {
        val film = FakeFilm.make(1, minutes = 10, delayMs = 1_400, pace = FakeFilm.TALKY)
        assertEquals(null, OffsetTracker(film.subs, clean = true).keptByWords(1_400, min, 2 * min, "words"))
        val tracker = OffsetTracker(film.subs, listOf(OffsetTracker.Segment(0, 1_400)), clean = true)
        // Another delay by the words: not kept here.
        assertEquals(null, tracker.keptByWords(2_400, min, 2 * min, "words"))
        val d = tracker.keptByWords(1_250, min, 2 * min, "words")
        assertEquals(OffsetTracker.Outcome.KEPT, d?.outcome)
        assertEquals(1_400L, d?.delayMs)
        assertEquals(listOf(1_400L), tracker.segments.map { it.delayMs })
    }

    @Test
    fun adsWithNoBreakInTheSubtitlesMoveNothing() {
        for (seed in seeds) for (ad in listOf(45_000L, 3 * min)) {
            val film = FakeFilm.make(seed, minutes = 36, delayMs = 800, pace = FakeFilm.TALKY,
                breaks = listOf(Break(10 * min, adMs = ad, skipMs = ad), Break(24 * min, adMs = ad, skipMs = ad)))
            val run = Loading(film, ownTrack(film, seed, "language"), info(), OffsetTracker(film.subs, knownJumps = listOf(15_000L, ad, -8_000L), clean = true))
            run.play(film.lengthMs)
            assertEquals("seed $seed ad $ad: ${run.moves}", 0, run.moves.size)
            checkRight("allowed ads seed $seed", film, run.tracker)
        }
    }

    @Test
    fun aSkipBackIntoTheStretchBeingLoadedStartsLoadingAgainThere() {
        val source = EmbeddedCues.Source("film")
        for (s in 0 until 600) source.loaded(s * 1_000L)
        assertEquals(0L to 599_000L, source.loading())
        // Played back to 5:00: loading starts there again, a new stretch (as a skip ahead would be).
        source.loaded(300_000L)
        assertEquals(300_000L to 300_000L, source.loading())
        for (s in 301 until 320) source.loaded(s * 1_000L)
        assertEquals(300_000L to 319_000L, source.loading())
        // What was loaded before still counts as loaded.
        assertEquals(1, source.covered().size)
        assertEquals(0L, source.covered()[0][0])
        // Sound and picture a little out of step (within 10 s) are the same stretch.
        source.loaded(312_000L)
        assertEquals(300_000L to 319_000L, source.loading())
    }

    @Test
    fun forcedOnlyTracksAreNeverUsed() {
        val source = EmbeddedCues.Source("film")
        source.track(1, info(language = "en", forced = true))
        source.tracksKnown = true
        for (s in 0 until 600) source.loaded(s * 1_000L)
        for (k in 0 until 200) source.cue(1, 10_000L + k * 2_500, 2_000, 1, listOf("Words $k."))
        assertNull(source.snapshot())
        assertFalse(source.hasCandidates())
        // A track not marked forced but with only a few lines (signs) is left once enough of the film says so.
        val signs = EmbeddedCues.Source("film")
        signs.track(1, info(language = "en"))
        signs.tracksKnown = true
        for (k in 0 until 5) signs.cue(1, 30_000L + k * 60_000, 2_000, 1, listOf("SIGN $k"))
        for (s in 0 until 60) signs.loaded(s * 1_000L)
        assertNotNull(signs.snapshot())
        for (s in 60 until 600) signs.loaded(s * 1_000L)
        assertNull(signs.snapshot())
        assertTrue(signs.hasCandidates())
    }

    @Test
    fun noTrackOfItsOwn() {
        // A film whose file has no subtitles: nothing to line up against, so auto sync listens as before.
        val source = EmbeddedCues.Source("film")
        source.tracksKnown = true
        for (s in 0 until 600) source.loaded(s * 1_000L)
        assertNull(source.snapshot())
        assertFalse(source.hasCandidates())
    }

    @Test
    fun theTrackChosen() {
        fun track(info: ReferenceCues.Info, cues: Int) = ReferenceCues(info).apply {
            for (k in 0 until cues) add(5_000L + k * 3_000, 2_000, 1, listOf("Words."))
        }
        val forced = track(info(forced = true), 400)
        val sdh = track(info(sdh = true), 300)
        val pictures = track(info(picture = true), 300)
        val regular = track(info(language = "de"), 100)
        val covered = 20 * min
        // Text before pictures (SDH too: as asked), regular before SDH, the one with most lines among equals; never forced.
        assertEquals(regular, ReferenceCues.choose(listOf(forced, sdh, pictures, regular), covered))
        assertEquals(sdh, ReferenceCues.choose(listOf(forced, sdh, pictures), covered))
        assertEquals(pictures, ReferenceCues.choose(listOf(forced, pictures), covered))
        assertEquals(sdh, ReferenceCues.choose(listOf(forced, sdh), covered))
        assertEquals(regular, ReferenceCues.choose(listOf(track(info(language = "es"), 60), regular), covered))
        assertNull(ReferenceCues.choose(listOf(forced), covered))
        assertTrue(ReferenceCues.forcedLabel("English (Forced)"))
        assertTrue(ReferenceCues.forcedLabel("Signs & Songs"))
        assertTrue(ReferenceCues.hearingImpairedLabel("English SDH"))
        assertTrue(ReferenceCues.hearingImpairedLabel("English [CC]"))
        assertFalse(ReferenceCues.hearingImpairedLabel("English"))
    }

    @Test
    fun goingBackIntoAStretchSkippedPlacesTheChangeInIt() {
        // As on the Max: loaded to about 10:00, a jump ten minutes ahead finds the break's new delay, a jump back five
        // finds it again; the break (12:01-12:46 here) was never loaded. Until it is, the stretch skipped keeps the delay
        // before; going back into it, the change goes into the break itself, before the lines after it show (the
        // track loads ahead, so it's placed once the lines after the break are loaded, not guessed from those before).
        for (seed in seeds) {
            val film = bumpers(seed)
            val run = Loading(film, ownTrack(film, seed, "language"), info(), OffsetTracker(film.subs, knownJumps = listOf(15_000L), clean = true), aheadMs = 90_000)
            run.play(8 * min + 20_000)
            run.seek(18 * min + 20_000)
            run.play(19 * min + 20_000)
            run.seek(14 * min + 20_000)
            run.play(15 * min + 30_000)
            val before = run.tracker.segments
            val ad = film.ads[0]
            // Nothing heard between: the earlier delay holds up to where it was found again.
            assertTrue("seed $seed: $before", near(film.truthAt(0), run.tracker.delayAt(11 * min)))
            assertTrue("seed $seed: $before", near(film.truthAt(ad.toMs), run.tracker.delayAt(14 * min + 30_000)))
            run.seek(11 * min + 30_000)
            run.play(ad.toMs - 5_000)
            val after = run.tracker.segments
            val change = after.first { near(film.truthAt(ad.toMs), it.delayMs) }.fromMs
            val story = run.decisions.filter { it.second.outcome != OffsetTracker.Outcome.WAIT }.takeLast(8).joinToString("\n") { "  ${it.first / 1000}: ${it.second}" }
            assertTrue("seed $seed: change at ${OffsetTracker.clock(change)}, ad ${OffsetTracker.clock(ad.fromMs)}-${OffsetTracker.clock(ad.toMs)}: $after\n$story",
                change in ad.fromMs - 5_000..ad.toMs + 5_000)
        }
    }

    @Test
    fun anotherFilmsSubtitlesLineUpNothing() {
        // The file's track is for something else (another episode): nothing is learnt from it, or only now and then a
        // delay nobody could tell from chance, which the talking would then turn down; never with a strong match.
        var learned = 0
        for (seed in seeds) {
            val film = bumpers(seed)
            val other = bumpers(seed + 100)
            val run = Loading(film, ownTrack(other, seed, "language"), info(), OffsetTracker(film.subs, clean = true))
            run.play(20 * min)
            if (run.decisions.any { it.second.outcome == OffsetTracker.Outcome.LEARNED }) learned++
        }
        println("another film's subtitles as the film's own: learnt something in $learned of ${seeds.count()}")
        assertEquals(0, learned)
    }

    @Test
    fun tracksAreRankedByHowWellTheyLineUp() {
        for (seed in 1L..4L) {
            val film = bumpers(seed)
            val other = bumpers(seed + 100)
            val source = EmbeddedCues.Source("film")
            val tracks = listOf(
                1 to (ReferenceCues.Info("1", "pt", null, false, false, false) to ownTrack(film, seed, "language")),
                2 to (ReferenceCues.Info("2", "es", null, false, false, false) to ownTrack(film, seed + 50, "language")),
                3 to (ReferenceCues.Info("3", "en", "English SDH", false, true, false) to ownTrack(film, seed, "sdh")),
                4 to (ReferenceCues.Info("4", "de", null, false, false, false) to ownTrack(other, seed, "language")),
                5 to (ReferenceCues.Info("5", "fr", null, true, false, false) to ownTrack(film, seed, "language").filterIndexed { i, _ -> i % 9 == 0 }),
            )
            for ((id, t) in tracks) source.track(id, t.first)
            source.tracksKnown = true
            for (at in 0 until 6 * 60 step 1) {
                val ms = at * 1_000L
                for ((id, t) in tracks) for (c in t.second) if (c.startMs >= ms && c.startMs < ms + 1_000) source.cue(id, c.startMs, c.endMs - c.startMs, 1, listOf(c.text!!))
                source.loaded(ms + 1_000)
            }
            val ranked = ReferenceSync.rank(source.candidates(), source.covered(), source.loading().second, film.subs, 0, SyncMatcher.RANGE_MS, listOf("en", "es"))
            val names = ranked.map { it.info.language }
            println("seed $seed ranked: ${ranked.joinToString("; ")}")
            // Forced left out; the other film's last and weak; regular before SDH; Spanish (preferred) before Portuguese.
            assertEquals("$ranked", listOf("es", "pt", "en", "de"), names)
            assertEquals(ReferenceSync.Strength.WEAK, ranked.last().strength)
            assertTrue("$ranked", ranked.take(2).all { it.strength == ReferenceSync.Strength.STRONG })
        }
    }

    @Test
    fun textComesBeforePictures() {
        // As on the TV (Korra, a remux): its pictures matched a little better at first (a few more cues loaded) and
        // Auto took them. Text is taken whenever the film has it, SDH too; pictures only when there's none, or when the
        // text is a weak match while pictures are a strong one (text for something else).
        fun r(info: ReferenceCues.Info, s: ReferenceSync.Strength, r: Double = 0.5) = ReferenceSync.Ranked(info, r, 3.0, 0.8, s, 50)
        val text = ReferenceCues.Info("1", "en", "English", false, false, false)
        val sdh = ReferenceCues.Info("2", "en", "English SDH", false, true, false)
        val pictures = ReferenceCues.Info("3", "en", null, false, false, true)
        val picturesSdh = ReferenceCues.Info("4", "en", "SDH", false, true, true)
        fun order(vararg ranked: ReferenceSync.Ranked) = ReferenceSync.order(ranked.toList(), listOf("en")).map { it.info.id }
        val weak = ReferenceSync.Strength.WEAK
        val fair = ReferenceSync.Strength.FAIR
        val strong = ReferenceSync.Strength.STRONG
        assertEquals(listOf("1", "3"), order(r(pictures, fair), r(text, weak)))
        assertEquals(listOf("2", "3"), order(r(pictures, strong), r(sdh, fair)))
        assertEquals(listOf("1", "2", "3"), order(r(pictures, fair), r(sdh, weak), r(text, weak)))
        // Among text, as before: the stronger match, then regular before SDH.
        assertEquals(listOf("2", "1", "3"), order(r(pictures, fair), r(text, weak), r(sdh, fair)))
        // Text that's a weak match while pictures are a strong one is for something else (other text still goes first).
        assertEquals(listOf("3", "1"), order(r(text, weak), r(pictures, strong)))
        assertEquals(listOf("2", "3", "1"), order(r(text, weak), r(sdh, fair), r(pictures, strong)))
        // Only pictures: the stronger, then regular before SDH.
        assertEquals(listOf("4", "3"), order(r(pictures, weak), r(picturesSdh, fair)))
        assertEquals(listOf("3", "4"), order(r(picturesSdh, fair), r(pictures, fair)))
        // A kept choice's key says whether it's pictures, whatever the track's name holds.
        assertTrue(ReferenceCues.Info.isPicturesKey(pictures.key))
        assertTrue(ReferenceCues.Info.isPicturesKey(picturesSdh.key))
        assertTrue(ReferenceCues.Info.isPicturesKey(ReferenceCues.Info("5", null, "a|text|b", false, false, true).key))
        assertFalse(ReferenceCues.Info.isPicturesKey(text.key))
        assertFalse(ReferenceCues.Info.isPicturesKey(ReferenceCues.Info("6", "en", "pictures|pictures", false, true, false).key))
        assertFalse(ReferenceCues.Info.isPicturesKey("pictures"))
    }

    @Test
    fun theFilmsTextIsRankedBeforeItsPictures() {
        // Real cues: the film's SDH and pictures, and a text track from another film. The film's text first, then its
        // pictures; the other film's text (a weak match) after the pictures once they're a strong one.
        for (seed in 1L..4L) {
            val film = bumpers(seed)
            val other = bumpers(seed + 100)
            val source = EmbeddedCues.Source("film")
            val tracks = listOf(
                1 to (ReferenceCues.Info("1", "en", null, false, false, true) to ownTrack(film, seed, "pictures")),
                2 to (ReferenceCues.Info("2", "en", "English SDH", false, true, false) to ownTrack(film, seed, "sdh")),
                3 to (ReferenceCues.Info("3", "de", null, false, false, false) to ownTrack(other, seed, "language")),
            )
            for ((id, t) in tracks) source.track(id, t.first)
            source.tracksKnown = true
            for (at in 0 until 6 * 60 step 1) {
                val ms = at * 1_000L
                for ((id, t) in tracks) for (c in t.second) if (c.startMs >= ms && c.startMs < ms + 1_000) {
                    if (id == 1) {
                        source.cue(id, c.startMs, null, 1, emptyList())
                        source.cue(id, c.endMs, null, 0, emptyList())
                    } else {
                        source.cue(id, c.startMs, c.endMs - c.startMs, 1, listOf(c.text!!))
                    }
                }
                source.loaded(ms + 1_000)
            }
            val ranked = ReferenceSync.rank(source.candidates(), source.covered(), source.loading().second, film.subs, 0, SyncMatcher.RANGE_MS, listOf("en"))
            println("seed $seed ranked: ${ranked.joinToString("; ")}")
            assertEquals("$ranked", listOf("2", "1", "3"), ranked.map { it.info.id })
        }
    }

    @Test
    fun aPictureNeverClearedEndsAtTheNext() {
        val cues = ReferenceCues(info(picture = true))
        cues.add(1_000, null, 1, emptyList())
        cues.add(3_000, null, 1, emptyList())
        cues.add(4_500, null, 0, emptyList())
        cues.add(30_000, null, 1, emptyList())
        val got = cues.intervals(100_000).map { it[0] to it[1] }
        assertEquals(listOf(1_000L to 3_000L, 3_000L to 4_500L, 30_000L to 40_000L), got)
    }
}
