package app.fireplayer.subs

import app.fireplayer.subs.FakeFilm.Break
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/**
 * Bumpers on a downloaded file lined up by the film's own subtitles in its language, as AutoSync does it (by the words,
 * then the track's timing with the words' say, [OffsetTracker.wordsSay]): a recording with bumpers spliced in where the
 * ads went (12 s to 2½ min each), the file made for the cut without them. How long after each bumper the delay is right
 * for the next line, played through, after a skip past two bumpers, and after Check sync; how long the badge says
 * Rechecking after a skip; and anything that never comes right (stuck). Prints a table; see [BumperTest] for the rules.
 * Off unless BUMPER_BENCH is set (it takes a couple of minutes).
 */
class BumperBench {

    @Test
    fun timings() {
        org.junit.Assume.assumeTrue("set BUMPER_BENCH to run", System.getenv("BUMPER_BENCH") != null)
        val r = BumperRuns.all(seeds = 1L..10L)
        println("Bumpers, the film's own English subtitles, ${r.episodes} episodes:")
        BumperRuns.row("played through: right after the bumper ends (s, negative before)", r.through)
        BumperRuns.row("skip past two bumpers: right for the next line after (s)", r.skip)
        BumperRuns.row("skip past two bumpers: badge says Rechecking for (s)", r.badge)
        BumperRuns.row("back before a bumper: right for the next line after (s)", r.back)
        BumperRuns.row("Check sync just after a bumper: right after (s)", r.check)
        println("  never right within 3 min: ${r.stuck}; lines played left at a wrong delay: ${r.wrong}")
        if (System.getenv("BENCH_VERBOSE") != null) r.notes.forEach { println("  $it") }
        val o = BumperRuns.all(seeds = 1L..10L, otherLanguage = true)
        println("The film's own subtitles in another language (their timing only), ${o.episodes} episodes:")
        BumperRuns.row("played through: right after the bumper ends (s, negative before)", o.through)
        BumperRuns.row("skip past two bumpers: right for the next line after (s)", o.skip)
        BumperRuns.row("skip past two bumpers: badge says Rechecking for (s)", o.badge)
        BumperRuns.row("back before a bumper: right for the next line after (s)", o.back)
        BumperRuns.row("Check sync just after a bumper: right after (s)", o.check)
        println("  never right within 3 min: ${o.stuck}; lines played left at a wrong delay: ${o.wrong}")
        if (System.getenv("BENCH_VERBOSE") != null) o.notes.forEach { println("  $it") }
        val p = BumperRuns.all(seeds = 1L..10L, promos = true)
        println("With a clip of the episode in the longer bumpers (\"coming up\"), ${p.episodes} episodes:")
        BumperRuns.row("played through: right after the bumper ends (s, negative before)", p.through)
        BumperRuns.row("skip past two bumpers: right for the next line after (s)", p.skip)
        println("  never right within 3 min: ${p.stuck}; lines played left at a wrong delay: ${p.wrong}")
    }
}

/** The runs [BumperBench] and [BumperTest] share. */
internal object BumperRuns {

    private const val MIN = 60_000L
    private const val PROMO_MS = 25_000L

    class Results(
        val episodes: Int,
        val through: List<Long?>,
        val skip: List<Long?>,
        val badge: List<Long?>,
        val back: List<Long?>,
        val check: List<Long?>,
        val stuck: Int,
        val wrong: Int,
        val notes: List<String>,
    )

    private val common = listOf("What?", "Okay.", "Let's go.", "I don't know.", "Come on.", "Where are you going?",
        "We have to go.", "Thank you.", "Are you okay?", "What happened?", "I'm sorry.", "Yeah.", "Wait!", "Look out!",
        "Get down!", "Hurry up.", "What do you mean?", "I can't do this.", "Leave me alone.", "We need to talk.")

    private fun vocabulary(seed: Long): List<String> {
        val rnd = Random(seed * 7 + 1)
        return List(700) {
            buildString { repeat(1 + rnd.nextInt(3)) { append("bcdfghklmnprstvwz"[rnd.nextInt(17)]).append("aeiou"[rnd.nextInt(5)]) } }
        }
    }

    /** The bumpers of one recording: where (the file's time) and how long; [seed] picks lengths from 12 s to 2½ min. */
    fun bumpers(seed: Long): List<Break> {
        val rnd = Random(seed * 13 + 5)
        val lengths = listOf(12_000L, 25_000L, 45_000L, 70_000L, 110_000L, 150_000L)
        return listOf(9, 18, 27, 36).map { m -> Break(m * MIN + rnd.nextInt(40_000), adMs = lengths[rnd.nextInt(lengths.size)]) }
    }

    class Episode(val film: FakeFilm, val texts: List<String>, val file: SyncMatcher.Lines, val cues: List<Cue>)

    class Cue(val startMs: Long, val endMs: Long, val text: String)

    /**
     * An episode: its file's lines with words (a fifth of them lines every episode has), the film with [breaks]. With
     * [promos], a bumper long enough shows a clip of the episode 4 minutes on ("coming up"), its lines captioned too.
     */
    fun episode(seed: Long, pace: FakeFilm.Pace, breaks: List<Break>, delayMs: Long = 1_300, promos: Boolean = false, otherLanguage: Boolean = false): Episode {
        val film = FakeFilm.make(seed, minutes = 44, delayMs = delayMs, pace = pace, breaks = breaks)
        val words = vocabulary(seed)
        val rnd = Random(seed * 3 + 11)
        val texts = film.lines.map {
            if (rnd.nextDouble() < 0.2) common[rnd.nextInt(common.size)]
            else (0 until 3 + rnd.nextInt(7)).joinToString(" ") { words[rnd.nextInt(words.size)] }.replaceFirstChar { c -> c.uppercase() } + "."
        }
        val file = SyncMatcher.Lines(film.lines.mapIndexed { i, l -> SubtitleTimes.Line(l.startMs, l.endMs, LineWords.words(texts[i])) })
        // The film's track in another language than the file's: its timing alike, its words not (only the timing to go by).
        val other = vocabulary(seed + 1_000)
        val trackTexts = if (!otherLanguage) texts else texts.map { t -> t.split(' ').joinToString(" ") { other[abs(it.hashCode()) % other.size] } }
        return Episode(film, texts, file, ownTrack(film, trackTexts, seed, promos))
    }

    /**
     * The recording's own English track: the file's lines where the film has them (its own timing, ±250 ms), some split
     * or joined, sound notes and speakers, and the network's own lines over a bumper now and then.
     */
    private fun ownTrack(film: FakeFilm, texts: List<String>, seed: Long, promos: Boolean = false): List<Cue> {
        val rnd = Random(seed * 31 + 7)
        val placed = ArrayList<Cue>()
        var before: Long? = null
        for (p in film.pieces) {
            val d = p.delayMs
            if (d == null) {
                if (promos && before != null && p.toMs - p.fromMs >= PROMO_MS + 10_000) {
                    // The file's lines 4 minutes on from where the film stopped, as a clip 3 s into the bumper.
                    val from = p.fromMs - before + 4 * MIN
                    for ((i, l) in film.lines.withIndex()) {
                        if (l.startMs < from || l.endMs > from + PROMO_MS) continue
                        placed += Cue(p.fromMs + 3_000 + l.startMs - from, p.fromMs + 3_000 + l.endMs - from, texts[i])
                    }
                } else if (rnd.nextBoolean()) placed += Cue(p.fromMs + 2_000, p.fromMs + 5_000, "Stay tuned. More after this.")
                continue
            }
            before = d
            for ((i, l) in film.lines.withIndex()) {
                val s = l.startMs + d
                if (s >= p.fromMs && s < p.toMs) placed += Cue(s, minOf(l.endMs + d, p.toMs), texts[i])
            }
        }
        val out = ArrayList<Cue>()
        var i = 0
        while (i < placed.size) {
            var c = placed[i]
            val r = rnd.nextDouble()
            if (r < 0.1 && c.endMs - c.startMs > 1_400 && c.text.split(' ').size >= 6) {
                val w = c.text.split(' ')
                val mid = (c.startMs + c.endMs) / 2
                out += Cue(c.startMs, mid - 80, w.take(w.size / 2).joinToString(" "))
                c = Cue(mid + 80, c.endMs, w.drop(w.size / 2).joinToString(" "))
            } else if (r < 0.18 && i + 1 < placed.size && placed[i + 1].startMs - c.endMs < 700) {
                c = Cue(c.startMs, placed[i + 1].endMs, c.text + " " + placed[i + 1].text)
                i++
            } else if (r < 0.25) {
                out += Cue(c.startMs - 900, c.startMs - 100, "[DOOR CLOSES]")
            } else if (r < 0.32) {
                c = Cue(c.startMs, c.endMs, "MAN: " + c.text)
            }
            val s = c.startMs + rnd.nextInt(500) - 250
            out += Cue(s, maxOf(s + 400, c.endMs + rnd.nextInt(600) - 300), c.text)
            i++
        }
        return out.sortedBy { it.startMs }
    }

    /**
     * Plays an episode, its track loading as on the Max (4× until 90 s ahead), lined up as AutoSync's thread does on the
     * film's own subtitles: by the words first, then the track's timing, the words having their say.
     */
    class Run(private val e: Episode) {
        val source = EmbeddedCues.Source("film")
        var sync = ReferenceSync()
        var tracker = OffsetTracker(e.file, clean = true)
        val decisions = ArrayList<Pair<Long, OffsetTracker.Decision>>()
        var playMs = 0L
            private set
        /** The seconds of film played. */
        val played = java.util.BitSet()
        // The clock AutoSync's thread goes by (elapsed time): it runs on through skips either way, as film time doesn't.
        private var wallMs = 0L
        private var loadedMs = 0L
        private var next = 0
        private val key: String
        // AutoSync's state for the words: the track lined up by them, when to look next.
        private var wordsTrack: String? = null
        private var wordsAt = 0L
        private var wordsSeen = -1
        private var wordsFollowAt = 0L
        private var wordsFollowSeen = -1
        // The badge's "Rechecking" after a skip: the tracker's count of skips seen, and since when (play time), or -1.
        private var jumpsSeen = 0
        var checkingSince = -1L
            private set
        var lastCheckingMs = 0L
            private set

        init {
            val info = ReferenceCues.Info("3", "en", null, false, false, false)
            source.track(1, info)
            source.tracksKnown = true
            key = info.key
        }

        /** Plays a second at a time until [until] says so (true) or [toMs]; the seconds played, or null if never. */
        fun playUntil(toMs: Long, until: () -> Boolean): Long? {
            val from = playMs
            if (until()) return 0
            while (playMs < toMs) {
                played.set((playMs / 1000).toInt())
                playMs += 1_000
                wallMs += 1_000
                load(minOf(minOf(playMs + AHEAD_MS, loadedMs + SPEED * 1_000), e.film.lengthMs))
                step()
                if (until()) return (playMs - from) / 1000
            }
            return null
        }

        fun play(toMs: Long) { playUntil(toMs) { false } }

        fun seek(toMs: Long) {
            playMs = toMs
            loadedMs = toMs
            next = e.cues.indexOfFirst { it.startMs >= toMs }.let { if (it < 0) e.cues.size else it }
            source.loaded(toMs)
        }

        /** Check sync where it plays, as AutoSync takes it up on a track lined up by its words. */
        fun checkSync() {
            val tr = tracker
            val from = maxOf(0L, playMs - 20_000)
            val byWords = tr.followWords(sync.timeline, source.lines(key, from, playMs + 60_000), from, confirmFromMs = 0)
                ?: source.loadedLines(key, LineWords.WINDOW_MS).let { (film, a, _) -> tr.followWords(sync.timeline, film, a, confirmFromMs = 0) }
            if (byWords != null) {
                decisions += playMs to byWords
                return
            }
            tr.recheck(playMs, sync.timeline, reject = false, nowMs = sync.steppedToMs)?.let { decisions += playMs to it }
        }

        private fun step() {
            // While nothing is lined up by the words: looked at each second as cues load.
            if (wordsTrack == null && wallMs >= wordsAt) {
                wordsAt = wallMs + if (tracker.learning) 1_000 else 5_000
                val loaded = source.cuesLoaded
                if (loaded != wordsSeen) {
                    wordsSeen = loaded
                    val (film, _, _) = source.loadedLines(key, LineWords.WINDOW_MS)
                    LineWords.match(film, e.file.words, 0, maxOf(SyncMatcher.RANGE_MS, LineWords.RANGE_MS))?.takeIf { it.sure }?.let { takeByWords(it) }
                }
            }
            // Lined up by the words: the lines loaded lately, as they load.
            if (FOLLOW && wordsTrack != null && wallMs >= wordsFollowAt) {
                wordsFollowAt = wallMs + 1_000
                val loaded = source.cuesLoaded
                if (loaded != wordsFollowSeen) {
                    wordsFollowSeen = loaded
                    val (film, from, _) = source.loadedLines(key, OffsetTracker.WORDS_FOLLOW_WINDOW_MS)
                    tracker.followWords(sync.timeline, film, from, if (checkingSince >= 0) tracker.jumpedToMs else -1)?.let {
                        decisions += playMs to it
                        badge(it)
                    }
                }
            }
            if (checkingSince >= 0 && wallMs - checkingSince > JUMP_CHECK_SHOW_MS) {
                lastCheckingMs = wallMs - checkingSince
                checkingSince = -1
            }
            if (sync.due(source)) {
                val snap = source.snapshot(key) ?: return
                for (d in sync.advance(snap, tracker)) {
                    decisions += playMs to d
                    badge(d)
                }
            }
        }

        private fun takeByWords(m: LineWords.Match) {
            val inUse = tracker.segments.takeIf { it.isNotEmpty() }?.let { OffsetTracker.delayAt(it, m.fromMs) }
            if (inUse == null || abs(inUse - m.delayMs) > LineWords.AGREE_MS) {
                tracker = OffsetTracker(e.file, clean = true)
                sync = ReferenceSync()
            }
            wordsTrack = key
            tracker.wordsSay = { from, to ->
                LineWords.match(source.lines(key, from, to), e.file.words, tracker.delayAt(from) ?: m.delayMs, OffsetTracker.WORDS_FOLLOW_RANGE_MS)?.takeIf { it.sure }
            }
            val d = tracker.learnedByWords(sync.timeline, m.delayMs, m.fromMs, m.toMs, "by the words: $m")
                ?: tracker.keptByWords(m.delayMs, m.fromMs, m.toMs, "borne out by the words: $m")
            d?.let { decisions += playMs to it }
        }

        private fun badge(d: OffsetTracker.Decision) {
            if (tracker.jumpChecks != jumpsSeen) {
                jumpsSeen = tracker.jumpChecks
                checkingSince = wallMs
            }
            if (checkingSince >= 0) {
                val ended = d.toMs > tracker.jumpedToMs && (d.outcome == OffsetTracker.Outcome.KEPT || d.outcome == OffsetTracker.Outcome.MOVED)
                if (ended || wallMs - checkingSince > JUMP_CHECK_SHOW_MS) {
                    lastCheckingMs = wallMs - checkingSince
                    checkingSince = -1
                }
            }
        }

        /** The delay in use at film time [ms], as AutoSync puts it in (the quick look's after a skip, from where it landed). */
        fun inUseAt(ms: Long): Long? = tracker.provisional?.takeIf { ms >= it.fromMs }?.delayMs ?: tracker.delayAt(ms)

        /** Whether the delay is right for the next line to show from where it plays (within 0.3 s). */
        fun rightForNextLine(): Boolean {
            val line = nextLine() ?: return true
            val got = inUseAt(line) ?: return false
            return abs(got - e.film.truthAt(line)) <= 300
        }

        /** The film time the next line shows at, from where it plays. */
        fun nextLine(): Long? {
            for (p in e.film.pieces) {
                val d = p.delayMs ?: continue
                val s = e.film.lines.map { it.startMs + d }.filter { it >= playMs && it in p.fromMs until p.toMs }.minOrNull()
                if (s != null) return s
            }
            return null
        }

        private fun load(toMs: Long) {
            while (loadedMs < toMs) {
                val step = minOf(loadedMs + 40, toMs)
                while (next < e.cues.size && e.cues[next].startMs < step) {
                    val c = e.cues[next++]
                    if (c.startMs >= loadedMs) source.cue(1, c.startMs, c.endMs - c.startMs, 1, listOf(c.text))
                }
                source.loaded(step)
                loadedMs = step
            }
        }

        companion object {
            const val AHEAD_MS = 90_000L
            const val SPEED = 4L
            const val JUMP_CHECK_SHOW_MS = 2 * 60_000L
            // Off: as before following the words (BUMPER_OLD=1), for comparing.
            val FOLLOW = System.getenv("BUMPER_OLD") == null
        }
    }

    fun all(seeds: LongRange, promos: Boolean = false, otherLanguage: Boolean = false): Results {
        val through = ArrayList<Long?>()
        val skip = ArrayList<Long?>()
        val badge = ArrayList<Long?>()
        val back = ArrayList<Long?>()
        val check = ArrayList<Long?>()
        val notes = ArrayList<String>()
        var stuck = 0
        var wrong = 0
        var episodes = 0
        for ((paceName, pace) in listOf("talky" to FakeFilm.TALKY, "sparse" to FakeFilm.SPARSE)) for (seed in seeds) {
            episodes++
            val e = episode(seed, pace, bumpers(seed), promos = promos, otherLanguage = otherLanguage)
            val film = e.film
            val ads = film.ads
            val delays = film.pieces.mapNotNull { it.delayMs }
            // Played through: seconds after each bumper ends until the first line after it shows right.
            val run = Run(e)
            for ((k, ad) in ads.withIndex()) {
                run.play(maxOf(run.playMs, ad.fromMs - 3 * MIN))
                val want = delays[k + 1]
                val firstAfter = film.lines.map { it.startMs + want }.filter { it >= ad.toMs }.minOrNull()!!
                val s = run.playUntil(ad.toMs + 3 * MIN) { run.inUseAt(firstAfter)?.let { abs(it - want) <= 300 } == true }
                val v = s?.let { (run.playMs - ad.toMs) / 1000 }
                through += v
                if (v == null) {
                    stuck++
                    notes += "$paceName $seed: played through bumper ${k + 1} (${(ad.toMs - ad.fromMs) / 1000} s at ${OffsetTracker.clock(ad.fromMs)}): never right; " +
                        run.decisions.filter { it.first >= ad.fromMs && it.second.outcome != OffsetTracker.Outcome.WAIT }.take(8)
                            .joinToString(" | ") { "${it.first / 1000}: ${it.second}" }
                }
            }
            run.play(film.lengthMs)
            // A skip past two bumpers: from 6 min (lined up) to a minute after the second one ends.
            val jump = Run(e)
            jump.play(6 * MIN)
            jump.seek(ads[1].toMs + MIN)
            val n0 = jump.decisions.size
            val a = jump.playUntil(jump.playMs + 3 * MIN) { jump.rightForNextLine() }
            skip += a
            if (a == null) {
                stuck++
                notes += "$paceName $seed: skip past two bumpers to ${OffsetTracker.clock(ads[1].toMs + MIN)}: never right; " +
                    jump.decisions.drop(n0).filter { it.second.outcome != OffsetTracker.Outcome.WAIT }.take(8).joinToString(" | ") { "${it.first / 1000}: ${it.second}" }
            }
            jump.play(jump.playMs + 4 * MIN)
            badge += if (jump.checkingSince >= 0) null else jump.lastCheckingMs / 1000
            // Back before the second bumper (film heard before): right at once.
            jump.seek(ads[1].fromMs - 2 * MIN)
            val n1 = jump.decisions.size
            val backAt = jump.playMs
            back += jump.playUntil(jump.playMs + 3 * MIN) { jump.rightForNextLine() }.also {
                if (it == null) stuck++
                if ((it ?: 99) > 10) notes += "$paceName $seed: back to ${OffsetTracker.clock(backAt)} (want ${film.truthAt(backAt)}, next line ${jump.nextLine()?.let { l -> OffsetTracker.clock(l) }}): $it s; " +
                    jump.decisions.drop(n1).filter { d -> d.second.outcome != OffsetTracker.Outcome.WAIT }.take(6).joinToString(" | ") { d -> "${d.first / 1000}: ${d.second}" }
            }
            jump.play(film.lengthMs)
            // Check sync pressed 20 s after the third bumper ends.
            val pressed = Run(e)
            pressed.play(ads[2].toMs + 20_000)
            pressed.checkSync()
            val c = pressed.playUntil(pressed.playMs + 3 * MIN) { pressed.rightForNextLine() }
            check += c
            if (c == null) stuck++
            pressed.play(film.lengthMs)
            // The file's lines the film played, shown at the wrong delay by what was settled on in the end (a delay over a
            // bumper only, where the file has nothing, is no harm).
            wrong += listOf(run, jump, pressed).sumOf { r ->
                var n = 0
                for (piece in film.pieces) {
                    val d = piece.delayMs ?: continue
                    for (l in film.lines) {
                        val t = l.startMs + d
                        if (t < piece.fromMs || t >= piece.toMs || !r.played.get((t / 1000).toInt())) continue
                        if (r.tracker.delayAt(t)?.let { abs(it - d) <= 300 } != true) n++
                    }
                }
                if (n > 0) notes += "$paceName $seed: $n lines wrong: ${r.tracker.segments.joinToString { "${OffsetTracker.clock(it.fromMs)}${SyncMatcher.formatShift(it.delayMs)}" }}"
                n
            }
        }
        return Results(episodes, through, skip, badge, back, check, stuck, wrong, notes)
    }

    fun row(name: String, values: List<Long?>) {
        val got = values.filterNotNull().sorted()
        val never = values.count { it == null }
        val text = if (got.isEmpty()) "never" else
            "median ${got[got.size / 2]} s, p90 ${got[minOf(got.size - 1, got.size * 9 / 10)]} s, worst ${got.last()} s" + if (never > 0) ", $never never" else ""
        println("  %-66s %s".format(name, text))
    }
}
