package app.fireplayer.subs

import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import app.fireplayer.player.CopyLanguage
import app.fireplayer.player.PlaybackDiag

/**
 * The timing of the film's own subtitle tracks, read as the film loads, for [AutoSync] to line downloaded subtitles up
 * against ([ReferenceCues]). Nothing is shown and nothing extra is loaded or decoded: Media3 already reads every
 * subtitle track in the file as it loads it, so [wrap] taps what its extractors put out and keeps only when each cue
 * starts and ends (and, for text, whether anyone is talking in it). Also kept: which stretches of the film have
 * loaded ([Source.covered]), as no cue there means no line there.
 *
 * Only while auto sync may want them ([collect]: a downloaded file on, or one being looked for): with the film's own
 * subtitles or none on, nothing is read or kept (each sample costs a look at [collecting]), and what was kept goes.
 * Words are only kept for text tracks in the downloaded file's language, the only ones they're ever matched in.
 *
 * Kept per film (the address the player was given, [Source.uri]), the latest few, so the next episode loading ahead
 * doesn't take the place of the one playing. Written on the loading thread, read on auto sync's: all under the
 * [Source]'s lock, and only a few numbers per cue.
 *
 * While auto sync listens ahead ([aheadUri]), the samples of the sound track playing in that film are also copied as
 * they load, into [ahead] (bounded; nothing waits on it): the sound the player loaded anyway, heard before it plays.
 * Otherwise nothing of the sound is copied, and it costs one look at [aheadUri] per sample.
 */
@OptIn(UnstableApi::class)
class EmbeddedCues {

    /** One film's subtitle tracks, as loaded so far. */
    class Source internal constructor(
        val uri: String,
        // Whether a text track in this language keeps its words (see [EmbeddedCues.collect]).
        private val keepsWordsOf: (String?) -> Boolean = { true },
    ) {
        /** Each picture and sound track's data rate, counted as the film loads (for its quality details). */
        val rates = app.fireplayer.player.TrackRates()
        // By the file's track number, so a new extractor for the same film (the player rebuilt) carries on the same.
        private val tracks = LinkedHashMap<Int, ReferenceCues>()
        // Loaded stretches of film (ms), as start-end pairs in order; the one being loaded now is [runFrom]..[runTo].
        private val runs = java.util.TreeMap<Long, Long>()
        private var runFrom = -1L
        private var runTo = -1L
        /** Goes up with every cue loaded, so a reader can tell there's something new to look at ([lines]). */
        @Volatile var cuesLoaded = 0
            private set
        /** Whether the file has said which tracks it has. */
        @Volatile var tracksKnown = false
            internal set

        // The film's sound tracks by the file's number, and the one copied for listening ahead (see [aheadTrack]).
        private val audio = LinkedHashMap<Int, Format>()
        /** Goes up whenever a sound track is added or changes. */
        @Volatile var audioVersion = 0
            private set

        internal fun audioTrack(id: Int, format: Format) = synchronized(this) {
            if (audio[id] === format) return@synchronized
            audio[id] = format
            audioVersion++
        }

        /**
         * The sound track to listen to ahead, by the file's number (-1 with none yet): the one [playing] (the player's
         * id for it, which may have "<period>:" before the file's), else the only one, else the one marked default,
         * else the first.
         */
        fun aheadTrack(playing: String?): Int = synchronized(this) {
            if (audio.isEmpty()) return@synchronized -1
            if (playing != null) {
                audio.entries.firstOrNull { (_, f) -> f.id != null && (playing == f.id || playing.endsWith(":" + f.id)) }?.let { return@synchronized it.key }
            }
            if (audio.size == 1) return@synchronized audio.keys.first()
            audio.entries.firstOrNull { it.value.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 }?.key ?: audio.keys.first()
        }

        internal fun track(id: Int, info: ReferenceCues.Info) = synchronized(this) {
            if (tracks[id]?.info?.let { it.id == info.id && it.picture == info.picture } == true) return@synchronized
            tracks[id] = ReferenceCues(info)
        }

        internal fun cue(id: Int, startMs: Long, durationMs: Long?, cueCount: Int, texts: List<String>) = synchronized(this) {
            val t = tracks[id] ?: return@synchronized
            t.add(startMs, durationMs, cueCount, texts, keepWords = !t.info.picture && keepsWordsOf(t.info.language))
            cuesLoaded++
        }

        /** All that was kept of the film's own subtitles goes (cues, words, the stretches loaded); its tracks stay known. */
        internal fun forget() = synchronized(this) {
            for (k in tracks.keys.toList()) tracks[k] = ReferenceCues(tracks.getValue(k).info)
            runs.clear()
            runFrom = -1
            runTo = -1
            cuesLoaded++
        }

        /** How many cues are kept, all tracks together. */
        internal fun kept(): Int = synchronized(this) { tracks.values.sumOf { it.count } }

        /** The words of tracks no longer in the downloaded file's language go; their timing stays. */
        internal fun forgetWords() = synchronized(this) {
            for (t in tracks.values) if (!keepsWordsOf(t.info.language)) t.forgetWords()
        }

        /** Goes up with every cue kept of track [key] ([ReferenceCues.Info.key]): something new of that track. */
        fun versionOf(key: String): Int = synchronized(this) { tracks.values.firstOrNull { it.info.key == key }?.version ?: 0 }

        /** A sample of the sound or picture at [ms] was loaded: the film up to about there has loaded. */
        internal fun loaded(ms: Long) = synchronized(this) {
            // Behind where loading had got, not only before where it began: a skip back into the stretch being loaded
            // starts loading there again, and that film is gone over again (lined up afresh) from there.
            if (runFrom < 0 || ms < runTo - JUMP_MS || ms > runTo + JUMP_MS) {
                // Loading started somewhere else (a jump): the stretch before is kept as it was.
                if (runFrom >= 0) keep(runFrom, runTo)
                runFrom = ms
                runTo = ms
            } else if (ms > runTo) {
                runTo = ms
            }
        }

        private fun keep(from: Long, to: Long) {
            var a = from
            var b = to
            // Joined with any it overlaps.
            runs.floorEntry(b)?.let { if (it.value >= a) { a = minOf(a, it.key); b = maxOf(b, it.value); runs.remove(it.key) } }
            while (true) {
                val e = runs.ceilingEntry(a) ?: break
                if (e.key > b) break
                b = maxOf(b, e.value)
                runs.remove(e.key)
            }
            runs[a] = b
            while (runs.size > MAX_RUNS) runs.pollFirstEntry()
        }

        /**
         * What's known now: the track to line up against ([ReferenceCues.choose]) with its cues, and the stretches
         * loaded. Cues are only trusted up to a few seconds before where loading has got to (the file stores them
         * among the pictures and sound of about when they start). Null while there's no track worth using.
         */
        fun snapshot(): Snapshot? = snapshot(null)

        /**
         * As [snapshot], with the track whose [ReferenceCues.Info.key] is [key] when there is one (and it isn't down to
         * a few lines), else the one [ReferenceCues.choose] picks.
         */
        fun snapshot(key: String?): Snapshot? = synchronized(this) {
            val covered = covered()
            val total = covered.sumOf { it[1] - it[0] }
            val chosen = key?.let { k -> tracks.values.firstOrNull { it.info.key == k } }?.takeIf { enoughLines(it, total) }
                ?: ReferenceCues.choose(tracks.values.toList(), total) ?: return@synchronized null
            Snapshot(chosen.info, chosen.intervals(runTo), covered, if (runFrom >= 0) runFrom else -1, runTo, chosen.count)
        }

        /** Every track that could be lined up against (not forced, not down to a few lines), with its cues so far. */
        fun candidates(): List<Track> = synchronized(this) {
            usable().map { Track(it.info, it.intervals(runTo), it.count) }
        }

        /** The most cues any of [candidates] has had (bar the track [except]), without copying them. */
        fun mostCues(except: String? = null): Int = synchronized(this) {
            usable().filter { it.info.key != except }.maxOfOrNull { it.count } ?: 0
        }

        // Not forced, and not down to a few lines for the film loaded.
        private fun usable(): List<ReferenceCues> {
            val total = covered().sumOf { it[1] - it[0] }
            return tracks.values.filter { !it.info.forced && enoughLines(it, total) }
        }

        private fun enoughLines(t: ReferenceCues, total: Long) =
            total < ReferenceCues.MIN_COVERED_MS || t.perMinute(total) >= ReferenceCues.MIN_PER_MINUTE

        /**
         * The text cues of the track whose [ReferenceCues.Info.key] is [key] starting from [fromMs] to [toMs] (film
         * time), with their words ([LineWords]): all that has loaded, the few seconds not yet settled too (a cue
         * missing there only means one line fewer to go by).
         */
        fun lines(key: String, fromMs: Long, toMs: Long): List<LineWords.Line> = synchronized(this) {
            tracks.values.firstOrNull { it.info.key == key && !it.info.picture }?.lines(fromMs, toMs) ?: emptyList()
        }

        /**
         * [lines] of track [key] loaded lately: the last [windowMs] up to where loading has got, in the stretch being
         * loaded now (what was loaded before a jump is elsewhere in the film); with where they're from and to.
         */
        fun loadedLines(key: String, windowMs: Long): Triple<List<LineWords.Line>, Long, Long> = synchronized(this) {
            if (runFrom < 0 || runTo <= runFrom) return@synchronized Triple(emptyList(), -1L, -1L)
            val from = maxOf(runFrom, runTo - windowMs)
            Triple(lines(key, from, runTo), from, runTo)
        }

        /** Whether the film has a track whose [ReferenceCues.Info.key] is [key] (any kind, lines or not). */
        fun hasTrack(key: String): Boolean = synchronized(this) { tracks.values.any { it.info.key == key } }

        /** The text tracks that could be lined up against by their words (as [candidates], not pictures), by key. */
        fun textKeys(): List<String> = synchronized(this) { usable().filter { !it.info.picture }.map { it.info.key } }

        /** The stretches of film loaded (ms), each trusted up to [SETTLE_MS] before its end. */
        fun covered(): List<LongArray> = synchronized(this) {
            val all = java.util.TreeMap(runs)
            if (runFrom >= 0) {
                var a = runFrom
                var b = runTo
                all.floorEntry(b)?.let { if (it.value >= a) { a = minOf(a, it.key); b = maxOf(b, it.value); all.remove(it.key) } }
                all[a] = b
            }
            all.entries.mapNotNull { (a, b) -> if (b - SETTLE_MS > a) longArrayOf(a, b - SETTLE_MS) else null }
        }

        /** Where the stretch being loaded now began and how far it has got (ms); -1s before anything loaded. */
        fun loading(): Pair<Long, Long> = synchronized(this) { runFrom to runTo }

        /** Whether the file has any track that could ever be used (not only forced ones). */
        fun hasCandidates(): Boolean = synchronized(this) { tracks.values.any { !it.info.forced } }

        /** For the log: each track and its cues so far. */
        fun describe(): String = synchronized(this) { tracks.values.joinToString { "${it.info}: ${it.count} cues" } }
    }

    /** One of a film's tracks as it stands: its cues (start-end, ms) so far. */
    class Track(val info: ReferenceCues.Info, val cues: List<LongArray>, val count: Int)

    /** One look at a [Source]: see [Source.snapshot]. Times in ms. */
    class Snapshot(
        val track: ReferenceCues.Info,
        val cues: List<LongArray>,
        val covered: List<LongArray>,
        /** Where the stretch being loaded now began, and how far it has got (before [SETTLE_MS] is taken off). */
        val loadingFromMs: Long,
        val loadedToMs: Long,
        val cueCount: Int,
    )

    private val sources = LinkedHashMap<String, Source>()

    /** Whether the film's own subtitles are read as it loads (and how far it has): only while [collect]ed. */
    @Volatile var collecting = false
        private set
    // The language whose text tracks keep their words ([CopyLanguage.code]); null for every text track's.
    @Volatile private var wordsLanguage: String? = null

    /**
     * Reads the film's own subtitles as it loads ([on]: a downloaded file is on, or being looked for), keeping words only
     * for text tracks in [language] (every one's when null). Off, all that was kept goes: nothing is read or kept again
     * until it's on, and then only from there. Another language: the words of the last one's tracks go.
     */
    fun collect(on: Boolean, language: String?) {
        val lang = CopyLanguage.code(language)
        val wasOn = collecting
        val langBefore = wordsLanguage
        wordsLanguage = lang
        collecting = on
        val all = synchronized(sources) { sources.values.toList() }
        if (!on) {
            if (wasOn) {
                Log.i(TAG, "not read any more: let go of ${all.sumOf { it.kept() }} cues")
                all.forEach { it.forget() }
            }
        } else if (!wasOn) {
            Log.i(TAG, "read as the film loads (words in ${lang ?: "every language"})")
        } else if (lang != null && lang != langBefore) {
            all.forEach { it.forgetWords() }
        }
    }

    private fun keepsWords(language: String?): Boolean {
        val want = wordsLanguage ?: return true
        return CopyLanguage.code(language) == want
    }

    // How far the film has loaded matters while its subtitles are read, or its sound copied ([aheadUri]).
    private fun reading() = collecting || aheadUri != null

    /**
     * The film whose sound is copied as it loads ([ahead]), or null for none: set while auto sync listens ahead. Read
     * on the loading thread.
     */
    @Volatile var aheadUri: String? = null
    /** The player's id for the sound track playing ([Format.id]), so that's the one copied; null while unknown. */
    @Volatile var playingAudioId: String? = null
    /** The sound copied as it loads, for listening ahead. */
    val ahead = AheadAudio()

    /** The film loaded from [uri] (the address the player was given), or null when nothing of it has loaded. */
    fun source(uri: String?): Source? = if (uri == null) null else synchronized(sources) { sources[uri] }

    private fun sourceFor(uri: String): Source = synchronized(sources) {
        sources[uri] ?: Source(uri) { keepsWords(it) }.also {
            sources[uri] = it
            while (sources.size > MAX_SOURCES) sources.remove(sources.keys.first())
        }
    }

    /** [base], with every extractor it makes passing the film's subtitle timing (and how far it has loaded) on here. */
    fun wrap(base: ExtractorsFactory): ExtractorsFactory = object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = base.createExtractors()

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
            val made = base.createExtractors(uri, responseHeaders)
            val key = uri.toString()
            return Array(made.size) { Tapped(made[it]) { out -> output(key, out) } }
        }
    }

    /** [inner], tapped for the film loaded from [uri]: what an extractor of it puts out passes on here as well. */
    internal fun output(uri: String, inner: ExtractorOutput): ExtractorOutput = TapOutput(inner, sourceFor(uri), this)

    /**
     * An extractor whose output is tapped; the [Source] is only made once it's the one reading the file. Tells the log
     * (under [PlaybackDiag.TAG]) which kind of extractor reads the film, and the first [SEEKS_TOLD] places it asks to
     * go on from (an MKV's index and back, a search): one look at each read's result, nothing more per sample.
     */
    private class Tapped(private val inner: Extractor, private val tap: (ExtractorOutput) -> ExtractorOutput) : Extractor {
        private var initAt = 0L
        private var seeksTold = 0

        override fun sniff(input: ExtractorInput): Boolean = inner.sniff(input)
        override fun getSniffFailureDetails() = inner.sniffFailureDetails
        override fun init(output: ExtractorOutput) {
            // Only the extractor that read the start of the film as its own is given an output.
            initAt = SystemClock.elapsedRealtime()
            Log.i(PlaybackDiag.TAG, "extractor ${inner.underlyingImplementation.javaClass.simpleName}")
            inner.init(tap(output))
        }
        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
            val result = inner.read(input, seekPosition)
            if (result == Extractor.RESULT_SEEK && seeksTold < SEEKS_TOLD) {
                seeksTold++
                Log.i(PlaybackDiag.TAG, "extractor seek ${input.position} -> ${seekPosition.position} of ${input.length} " +
                    "+${SystemClock.elapsedRealtime() - initAt}ms")
            }
            return result
        }
        override fun seek(position: Long, timeUs: Long) = inner.seek(position, timeUs)
        override fun release() = inner.release()
        override fun getUnderlyingImplementation(): Extractor = inner.underlyingImplementation
    }

    private class TapOutput(private val inner: ExtractorOutput, private val source: Source, private val owner: EmbeddedCues) : ExtractorOutput {
        override fun track(id: Int, type: Int): TrackOutput {
            val track = inner.track(id, type)
            return when (type) {
                C.TRACK_TYPE_TEXT -> TextTap(track, source, id, owner)
                C.TRACK_TYPE_AUDIO -> AudioTap(track, source, id, owner)
                C.TRACK_TYPE_VIDEO -> LoadedTap(track, source, id, owner)
                else -> track
            }
        }

        override fun endTracks() {
            source.tracksKnown = true
            inner.endTracks()
        }

        override fun seekMap(seekMap: SeekMap) = inner.seekMap(seekMap)
    }

    /** Passes everything on; notes how far the film has loaded (while that's wanted) and the picture's data rate. */
    private class LoadedTap(private val inner: TrackOutput, private val source: Source, id: Int, private val owner: EmbeddedCues) : TrackOutput {
        // Its rate is kept under the id the player knows the track by (the format's), else the extractor's.
        private var key = id.toString()
        override fun format(format: Format) {
            format.id?.let { key = it }
            inner.format(format)
        }
        override fun durationUs(durationUs: Long) = inner.durationUs(durationUs)
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            inner.sampleData(input, length, allowEndOfInput, sampleDataPart)
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) = inner.sampleData(data, length, sampleDataPart)
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            if (timeUs >= 0 && owner.reading()) source.loaded(timeUs / 1000)
            source.rates.add(key, timeUs, size)
            inner.sampleMetadata(timeUs, flags, size, offset, cryptoData)
        }
    }

    /**
     * Passes everything on; notes how far the film has loaded; and while auto sync listens ahead to this film and this
     * is the sound track playing, copies each sample on to [ahead] with its time. The bytes are copied as the player
     * reads them into its own buffer (one copy, nothing read again), and whatever goes wrong copying only stops the
     * copying: the film loads as it would without this.
     */
    private class AudioTap(
        private val inner: TrackOutput,
        private val source: Source,
        private val id: Int,
        private val owner: EmbeddedCues,
    ) : TrackOutput {
        private var format: Format? = null
        private var key = id.toString()
        // The sample's bytes so far (and any of the samples after it already given, see sampleMetadata's offset).
        private var staging = ByteArray(0)
        private var staged = 0
        // Whether the sample being given is copied (decided as it starts); it outgrew [MAX_STAGING]; copying failed.
        private var copying = false
        private var overflow = false
        private var broken = false
        // What [wanted] last found, so each sample costs a look at two fields.
        private var lastUri: String? = null
        private var uriMatches = false
        private var lastPlaying: String? = null
        private var lastVersion = -1
        private var chosen = false
        private val reader = CopyingReader()

        override fun format(format: Format) {
            this.format = format
            format.id?.let { key = it }
            try { source.audioTrack(id, format) } catch (t: Throwable) { fail(t) }
            inner.format(format)
        }

        override fun durationUs(durationUs: Long) = inner.durationUs(durationUs)

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            if (!copyThis()) return inner.sampleData(input, length, allowEndOfInput, sampleDataPart)
            reader.input = input
            try {
                return inner.sampleData(reader, length, allowEndOfInput, sampleDataPart)
            } finally {
                reader.input = null
            }
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            if (length > 0 && copyThis()) {
                try { stage(data.data, data.position, length) } catch (t: Throwable) { fail(t) }
            }
            inner.sampleData(data, length, sampleDataPart)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            if (timeUs >= 0 && owner.reading()) source.loaded(timeUs / 1000)
            source.rates.add(key, timeUs, size)
            if (copying) {
                try { take(timeUs, flags, size, offset, cryptoData) } catch (t: Throwable) { fail(t) }
            } else {
                staged = 0
            }
            inner.sampleMetadata(timeUs, flags, size, offset, cryptoData)
        }

        /** Whether the bytes being given now are copied: decided as each sample starts. */
        private fun copyThis(): Boolean {
            if (staged == 0 && !overflow) copying = !broken && try { wanted() } catch (t: Throwable) { fail(t); false }
            return copying
        }

        private fun wanted(): Boolean {
            val uri = owner.aheadUri ?: return false
            if (uri !== lastUri) {
                lastUri = uri
                uriMatches = uri == source.uri
            }
            if (!uriMatches || format == null) return false
            val playing = owner.playingAudioId
            val version = source.audioVersion
            if (playing !== lastPlaying || version != lastVersion) {
                lastPlaying = playing
                lastVersion = version
                chosen = source.aheadTrack(playing) == id
            }
            return chosen
        }

        private fun stage(bytes: ByteArray, at: Int, length: Int) {
            if (overflow) return
            val need = staged + length
            if (need > MAX_STAGING) {
                // A sample bigger than any sound needs: let go, copying starts again with the next.
                overflow = true
                return
            }
            if (need > staging.size) staging = staging.copyOf(minOf(MAX_STAGING, maxOf(need, staging.size * 2, 16 * 1024)))
            System.arraycopy(bytes, at, staging, staged, length)
            staged = need
        }

        /** The sample's metadata: its bytes, the last [size] before the [offset] given after it, go on to [ahead]. */
        private fun take(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val f = format
            val plain = cryptoData == null && flags and (C.BUFFER_FLAG_ENCRYPTED or C.BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA) == 0
            if (!overflow && plain && f != null && size > 0 && offset >= 0 && timeUs >= 0 && staged >= size + offset) {
                owner.ahead.sample(source.uri, id, f, staging, staged - offset - size, size, timeUs)
            }
            if (overflow || offset <= 0 || offset > staged) {
                staged = 0
            } else {
                // Bytes of the samples after this one, given already: kept for them.
                System.arraycopy(staging, staged - offset, staging, 0, offset)
                staged = offset
            }
            overflow = false
        }

        private fun fail(t: Throwable) {
            if (!broken) Log.w(TAG, "Stopped copying the sound for listening ahead", t)
            broken = true
            copying = false
            overflow = false
            staged = 0
        }

        /** Reads through to the file as the player asks, copying what it read. */
        private inner class CopyingReader : DataReader {
            var input: DataReader? = null

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val n = input!!.read(buffer, offset, length)
                if (n > 0 && copying) {
                    try { stage(buffer, offset, n) } catch (t: Throwable) { fail(t) }
                }
                return n
            }
        }
    }

    /**
     * Passes everything on; keeps when each cue of a subtitle track starts and ends. Media3 hands on subtitles already
     * parsed ([MimeTypes.APPLICATION_MEDIA3_CUES]: each sample a cue list and how long it shows), which is all that's
     * read here: the words of text cues, and for pictures only that there is one (the picture itself isn't touched).
     */
    private class TextTap(private val inner: TrackOutput, private val source: Source, private val id: Int, private val owner: EmbeddedCues) : TrackOutput {
        private var parsed = false
        private val bytes = ParsableByteArray()
        private var size = 0

        override fun format(format: Format) {
            parsed = format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES
            if (parsed) {
                val mime = format.codecs ?: format.sampleMimeType
                val label = format.label ?: format.labels.firstOrNull()?.value
                source.track(id, ReferenceCues.Info(
                    id = format.id,
                    language = format.language,
                    label = label,
                    forced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || ReferenceCues.forcedLabel(label),
                    hearingImpaired = format.roleFlags and (C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND or C.ROLE_FLAG_TRANSCRIBES_DIALOG) != 0 ||
                        ReferenceCues.hearingImpairedLabel(label),
                    picture = mime in PICTURE_FORMATS,
                ))
            }
            inner.format(format)
        }

        override fun durationUs(durationUs: Long) = inner.durationUs(durationUs)

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            // Parsed cues always come as a whole array (below); anything read straight from the file isn't kept.
            inner.sampleData(input, length, allowEndOfInput, sampleDataPart)

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            // Not read at all unless auto sync may want it: nothing copied or kept.
            if (parsed && owner.collecting && sampleDataPart == TrackOutput.SAMPLE_DATA_PART_MAIN && length > 0) {
                if (bytes.capacity() < size + length) bytes.ensureCapacity(size + length)
                System.arraycopy(data.data, data.position, bytes.data, size, length)
                size += length
            }
            inner.sampleData(data, length, sampleDataPart)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            if (parsed && owner.collecting && this.size >= size && size > 0) {
                read(timeUs, this.size - offset - size, size)
            }
            this.size = 0
            inner.sampleMetadata(timeUs, flags, size, offset, cryptoData)
        }

        private fun read(timeUs: Long, at: Int, length: Int) {
            if (at < 0 || timeUs < 0) return
            // Never let a cue that can't be read hold up the film: it's left out.
            runCatching {
                val parcel = Parcel.obtain()
                val bundle: Bundle?
                try {
                    parcel.unmarshall(bytes.data, at, length)
                    parcel.setDataPosition(0)
                    bundle = parcel.readBundle(Bundle::class.java.classLoader)
                } finally {
                    parcel.recycle()
                }
                if (bundle == null) return
                @Suppress("DEPRECATION")
                val cues: ArrayList<Bundle> = bundle.getParcelableArrayList(CUES_KEY) ?: return
                val durationUs = bundle.getLong(DURATION_KEY, C.TIME_UNSET)
                val texts = cues.mapNotNull { it.getCharSequence(TEXT_KEY)?.toString() }
                source.cue(id, timeUs / 1000, if (durationUs == C.TIME_UNSET || durationUs <= 0) null else durationUs / 1000, cues.size, texts)
            }.onFailure { if (!warned) { warned = true; Log.w(TAG, "Couldn't read an embedded subtitle's timing", it) } }
        }

        private var warned = false
    }

    companion object {
        private const val TAG = "EmbeddedCues"
        // The places an extractor asks to go on from that are told to the log, for each film it reads.
        private const val SEEKS_TOLD = 20
        // Further than this from where loading had got to: loading started somewhere else.
        private const val JUMP_MS = 10_000L
        // The file keeps a cue among the pictures and sound of about when it starts: trusted this far behind them.
        const val SETTLE_MS = 5_000L
        private const val MAX_RUNS = 64
        private const val MAX_SOURCES = 3
        // The most of one sound sample copied for listening ahead (a second of 7.1 PCM is 1 MB; compressed, far less).
        private const val MAX_STAGING = 256 * 1024
        // How Media3 (1.8) writes a sample of parsed cues: a Bundle of cue Bundles ("c") and how long they show
        // ("d", µs), as CueDecoder reads it; a text cue's words under Cue's field 0.
        private const val CUES_KEY = "c"
        private const val DURATION_KEY = "d"
        private val TEXT_KEY = Util.intToStringMaxRadix(0)
        private val PICTURE_FORMATS = setOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)
    }
}
