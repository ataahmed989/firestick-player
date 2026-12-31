package app.fireplayer.subs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import app.fireplayer.BuildConfig
import app.fireplayer.R
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.WeakHashMap
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Reads picture subtitles (Blu-ray PGS, DVD VobSub, DVB) as text, so they can be drawn in the chosen style like
 * any other subtitle when the file's own styling is off.
 *
 * Pictures are read ahead, as the film loads ([readAhead] wraps the subtitle parser), on one low-priority thread,
 * so a subtitle's text is usually ready before it's due. The picture that comes back at display time is a copy of
 * the one that was loaded, so the two are matched by their pixels. Only languages written in the Latin alphabet
 * are read; others stay pictures.
 *
 * Text recognition knows words, and guesses at signs: "[wailing]" comes back as "[wailingI". So in the languages whose
 * letters are known by their shape ([LetterSense]), each letter is looked at once more ([PictureLetters]).
 *
 * Nothing of text recognition runs while no picture track is read as text: the reading thread starts, and loads the
 * reader ([Reader]: ML Kit, started then on that thread ([startMlKit]), not at every app start; its own start-up
 * provider is left out of the manifest), when one is ([showTrack]), and ends with the reader when none is ([stop]).
 */
@OptIn(UnstableApi::class)
class PictureText internal constructor(
    context: Context,
    private val onRead: () -> Unit,
    private val newReader: () -> Reader,
) {
    constructor(context: Context, onRead: () -> Unit) : this(context, onRead, { MlKitReader(context.applicationContext) })

    /** Reads a picture's text. Made by the reading thread when it first needs it, closed as that thread ends. */
    internal interface Reader {
        /** Loads what reading needs (its models), so the first line isn't kept waiting for that. */
        fun warm()

        /** Text in the picture, "" for none, or null when reading failed and should be tried again later. */
        fun read(job: Job): String?

        fun close()
    }

    internal class Job(
        val key: Long,
        val picture: WordPicture,
        // Read ahead from this track (format id); null when asked for at display time.
        val track: String?,
        // What its letters are read as; null for a language whose letters aren't known by their shape.
        val language: String? = null,
        // Nobody says what the track's language is, so a read only counts when it's sure to be written in these letters.
        val strict: Boolean = false,
        // Which of the tracks shown so far it is of: each has letters of its own size.
        val film: Int = 0,
    ) {
        // On screen now, so read first.
        var due = false

        // How long looking at its letters took (for the log).
        @Volatile var lettersMs = 0L
    }

    // Results by picture, the most recent few hundred. "" means the picture holds no text.
    private val results = object : LinkedHashMap<Long, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?) = size > 400
    }
    private val pending = HashSet<Long>()
    private val jobs = LinkedBlockingDeque<Job>()
    // Not pictures: ask the reading thread to end ([stop]), or to load the reader now ([showTrack]). Due, so only [stop]
    // or the thread itself takes them out of the queue.
    private val letGo = Job(Long.MIN_VALUE, WordPicture.EMPTY, "").apply { due = true }
    private val warmUp = Job(Long.MIN_VALUE + 1, WordPicture.EMPTY, "").apply { due = true }
    private val keys = WeakHashMap<Bitmap, Long>()
    @Volatile private var broken = false
    // The picture track being shown as text: the only one read ahead. Null: none.
    @Volatile private var shownTrack: String? = null
    @Volatile private var film = 0

    /** The language the viewer wants subtitles in ("" for none chosen): the best guess for a track that names none. */
    @Volatile var wanted: () -> String = { "" }
    @Volatile private var released = false
    // Reading waits till then (elapsedRealtime): see [holdFor].
    @Volatile private var heldUntil = 0L

    // Started when a track is read as text, or with a picture to read ([startWorker]); gone when none is ([stop]):
    // a film without picture subtitles, or with subtitles off, never has it.
    private var worker: Thread? = null

    private fun startWorker() = synchronized(this) {
        if (worker != null || released) return@synchronized
        // A stop meant for a thread that has ended since: this one is started for something to read.
        jobs.remove(letGo)
        worker = Thread(::readLoop, "FirePlayerOcr").apply {
            isDaemon = true
            start()
        }
    }

    private fun readLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        // Text recognition, its models and threads: made here when first needed, closed as this thread ends.
        var reader: Reader? = null
        try {
            while (!released) {
                val job = try {
                    jobs.take()
                } catch (_: InterruptedException) {
                    break
                }
                if (job === letGo) {
                    // No track read as text now: the reader and this thread end, unless pictures came to be read meanwhile.
                    if (ending()) break
                    continue
                }
                try {
                    while (!released && SystemClock.elapsedRealtime() < heldUntil) Thread.sleep(HOLD_STEP_MS)
                } catch (_: InterruptedException) {
                    break
                }
                val started = SystemClock.elapsedRealtime()
                val r = reader ?: newReader().also { reader = it }
                if (job === warmUp) {
                    guarded {
                        r.warm()
                        null
                    }
                    Log.i(TAG, "Reader loaded in ${SystemClock.elapsedRealtime() - started} ms")
                    continue
                }
                val text = guarded { r.read(job) }
                Log.d(TAG, "Read a picture in ${SystemClock.elapsedRealtime() - started} ms (letters ${job.lettersMs} ms), ${jobs.size} waiting")
                synchronized(this) {
                    pending.remove(job.key)
                    if (text != null) results[job.key] = text
                }
                if (text != null) onRead()
            }
        } finally {
            reader?.let { runCatching { it.close() } }
            synchronized(this) { if (worker === Thread.currentThread()) worker = null }
        }
    }

    /** Asked to end: true when nothing waits to be read, and from then on the thread no longer counts as running. */
    private fun ending(): Boolean = synchronized(this) {
        if (!jobs.isEmpty()) return false
        worker = null
        true
    }

    /** What [block] read; null (read again when due) if it was cut short or slow, or failed for good ([broken]). */
    private fun guarded(block: () -> String?): String? = try {
        block()
    } catch (e: InterruptedException) {
        null
    } catch (e: java.util.concurrent.TimeoutException) {
        // Busy (or still loading the models the first time): this one is read again when it's due.
        null
    } catch (e: Throwable) {
        // No recogniser on this device (or it failed to load): pictures stay pictures.
        Log.w(TAG, "Text recognition unavailable", e)
        broken = true
        null
    }

    /**
     * Nothing is read for [ms], or until [go]: while a film starts. The first read loads the reader (4 threads, its
     * models from the app), which held the film's first picture back by over a second (measured on a Fire TV Stick 4K
     * Max); nothing is on screen to read before the film plays anyway.
     */
    fun holdFor(ms: Long) {
        heldUntil = SystemClock.elapsedRealtime() + ms
    }

    /** Reading goes ahead (the film has started). */
    fun go() {
        heldUntil = 0L
    }

    /** Whether pictures in [language] can be read. */
    fun canRead(language: String?): Boolean = !broken && !released && readable(language)

    /**
     * Sets the picture track (its format id) being shown as text, or null for none. Other tracks in the file are
     * loaded too, but only this one is read ahead; what was waiting from another track is dropped. With one, the reader
     * loads at once (once the film has started, [holdFor]), so the first line isn't kept waiting for it; with none, it
     * ends ([stop]).
     */
    fun showTrack(id: String?) {
        if (id != shownTrack) film++
        shownTrack = id
        if (id == null) {
            stop()
            return
        }
        dropQueued { !shows(it.track) }
        if (broken || released) return
        // Turned on again before the reader ended: it stays.
        jobs.remove(letGo)
        if (synchronized(this) { worker } != null) return
        enqueue(warmUp, soon = false)
    }

    /** Drops what was waiting to be read ahead: after a jump the film loads again from somewhere else. */
    fun discardAhead() = dropQueued { true }

    /**
     * Starts reading [bitmap] (a subtitle in [language]) unless it has been read or is on its way. [share]: how much of
     * the screen's height it takes ([androidx.media3.common.text.Cue.bitmapHeight]). [soon]: it's due now, so it goes first.
     */
    fun prepare(bitmap: Bitmap, language: String?, share: Float, soon: Boolean = false, track: String? = null) {
        if (broken || released) return
        val key = keyOf(bitmap)
        synchronized(this) {
            if (results.containsKey(key)) return
            if (!pending.add(key)) {
                if (!soon) return
                // Read ahead but not reached yet. Pictures are queued in the order they play, so the ones before
                // it have gone by: drop those, and this one is next. (Not found: it's being read now, or already next.)
                val passed = mutableListOf<Job>()
                var target: Job? = null
                for (job in jobs) {
                    if (job.due) continue
                    if (job.key == key) {
                        target = job
                        break
                    }
                    passed.add(job)
                }
                if (target != null && jobs.remove(target)) {
                    for (job in passed) if (jobs.remove(job)) pending.remove(job.key)
                    target.due = true
                    jobs.offerFirst(target)
                }
                return
            } else if (!soon && pending.size > MAX_QUEUED) {
                // Far ahead of playback after a jump: read it when it's due instead.
                pending.remove(key)
                return
            }
        }
        enqueue(toJob(key, bitmap, track, language, share), soon)
    }

    /** [job] waits to be read ([soon]: first, it's due now), and the reading thread starts if it isn't running. */
    internal fun enqueue(job: Job, soon: Boolean) {
        if (released) return
        if (soon) {
            job.due = true
            jobs.offerFirst(job)
        } else {
            jobs.offerLast(job)
        }
        // After the job is queued: a thread ending now either sees it and carries on, or has let go and a new one starts.
        startWorker()
    }

    /** The text read from the picture [key] stands for: null while it hasn't been read, "" when it holds none. */
    internal fun resultOf(key: Long): String? = synchronized(this) { results[key] }

    /** The text of [bitmap]: null while it hasn't been read, "" when it holds none. */
    fun textOf(bitmap: Bitmap): String? {
        val key = keyOf(bitmap)
        return synchronized(this) { results[key] }
    }

    fun release() {
        released = true
        jobs.clear()
        // The reading thread closes the reader on its way out; never started, there's nothing to close.
        synchronized(this) { worker }?.interrupt()
    }

    /**
     * No picture track is read as text (subtitles off, another track, the file's own style, or no film loaded): what
     * waits to be read is dropped, and the reading thread ends after the read under way, closing the reader (its models
     * and threads). Nothing is kept warm: the next track read as text loads it all again.
     */
    fun stop() {
        if (released) return
        dropQueued(alsoDue = true) { true }
        if (synchronized(this) { worker } == null) return
        jobs.offerLast(letGo)
    }

    /** Wraps [base] so picture subtitles are sent to be read as soon as they're loaded. */
    fun readAhead(base: SubtitleParser.Factory): SubtitleParser.Factory = object : SubtitleParser.Factory {
        override fun supportsFormat(format: Format) = base.supportsFormat(format)

        override fun getCueReplacementBehavior(format: Format) = base.getCueReplacementBehavior(format)

        override fun create(format: Format): SubtitleParser {
            val parser = base.create(format)
            if (format.sampleMimeType !in PICTURE_FORMATS || !readable(format.language)) return parser
            val track = format.id
            return object : SubtitleParser {
                override fun parse(
                    data: ByteArray,
                    offset: Int,
                    length: Int,
                    outputOptions: SubtitleParser.OutputOptions,
                    output: Consumer<CuesWithTiming>,
                ) {
                    parser.parse(data, offset, length, outputOptions) { cues ->
                        if (shows(track)) for (cue in cues.cues) cue.bitmap?.let { prepare(it, format.language, cue.bitmapHeight, track = track) }
                        output.accept(cues)
                    }
                }

                override fun reset() = parser.reset()

                override fun getCueReplacementBehavior() = parser.cueReplacementBehavior
            }
        }
    }

    private fun shows(track: String?): Boolean {
        val shown = shownTrack ?: return false
        // Ids of the film's tracks gain a "1:" prefix once subtitle files are added alongside.
        return track != null && (shown == track || shown.endsWith(":$track"))
    }

    private fun dropQueued(alsoDue: Boolean = false, drop: (Job) -> Boolean) = synchronized(this) {
        val queued = jobs.iterator()
        while (queued.hasNext()) {
            val job = queued.next()
            if ((alsoDue || !job.due) && drop(job)) {
                queued.remove()
                pending.remove(job.key)
            }
        }
    }

    // ---------------------------------------------------------------------

    /**
     * Identifies a picture by its pixels. The copy shown went through PNG and back, which keeps opaque colours and
     * alpha exactly but can shift the colour of half-transparent edges, so those only count as "edge".
     */
    private fun keyOf(bitmap: Bitmap): Long {
        synchronized(keys) { keys[bitmap]?.let { return it } }
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var hash = -0x340d631b7bdddcdbL // FNV-1a
        fun mix(value: Int) {
            hash = (hash xor value.toLong()) * 0x100000001b3L
        }
        mix(w)
        mix(h)
        for (p in pixels) {
            val a = p ushr 24
            mix(
                when {
                    a == 255 -> p and 0xFFFFFF
                    a >= 128 -> 0x1000000
                    else -> 0x2000000
                },
            )
        }
        synchronized(keys) { keys[bitmap] = hash }
        return hash
    }

    private fun toJob(key: Long, bitmap: Bitmap, track: String?, language: String?, share: Float): Job {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val screen = if (share > 0f && share <= 1f) (h / share).roundToInt() else USUAL_SCREEN
        val strict = unknown(language)
        return Job(key, WordPicture.of(pixels, w, h, screen), track, lettersOf(if (strict) wanted() else language, strict), strict, film)
    }

    /** Text recognition by ML Kit: its client, and the thread it reads on, made when the reading thread first needs them. */
    private class MlKitReader(private val app: Context) : Reader {
        // Recognition itself runs here. Playback runs at a far higher priority, so it still comes first, but a
        // background priority could starve this behind the film's audio decoding and make subtitles late.
        private val recognition = Executors.newSingleThreadExecutor { r ->
            Thread(r, "FirePlayerOcrRun").apply { isDaemon = true }
        }
        private var client: TextRecognizer? = null

        private fun client(): TextRecognizer {
            startMlKit(app)
            return client ?: TextRecognition.getClient(TextRecognizerOptions.Builder().setExecutor(recognition).build())
                .also { client = it }
        }

        /** A blank picture read: the models load now rather than with the first line. */
        override fun warm() {
            val w = 64
            val h = 32
            val nv21 = ByteArray(w * h * 3 / 2)
            java.util.Arrays.fill(nv21, 0, w * h, 0xFF.toByte())
            java.util.Arrays.fill(nv21, w * h, nv21.size, 0x80.toByte())
            Tasks.await(client().process(InputImage.fromByteArray(nv21, w, h, 0, InputImage.IMAGE_FORMAT_NV21)), 30, TimeUnit.SECONDS)
            recognition.execute {
                runCatching {
                    letters(0)
                    PictureWords.mend("", "en")
                }
            }
        }

        override fun read(job: Job): String {
            // Bright letters with a dark edge are the usual thing; dark ones only show the other way round.
            for (dark in BRIGHT_THEN_DARK) {
                val ink = job.picture.ink(dark) ?: continue
                val page = job.picture.page(dark)
                val image = InputImage.fromByteArray(page.nv21, page.width, page.height, 0, InputImage.IMAGE_FORMAT_NV21)
                // Generous: a slow read still beats none, and it's kept for when the subtitle comes round again.
                val found = Tasks.await(client().process(image), 30, TimeUnit.SECONDS).textBlocks.flatMap { it.lines }
                if (BuildConfig.DEBUG) Log.d(TAG, "Found: ${found.joinToString(" / ") { it.text }}")
                val heard = heard(found, page.scale, job.picture)
                // On the recognition's thread, like the rest of the reading: at a background priority it could come late.
                val confident = found.all { it.confidence >= MIN_CONFIDENCE }
                val words = recognition.submit(Callable { words(job, ink, heard, confident) }).get(30, TimeUnit.SECONDS)
                // Nothing found in the dark part, and it's no larger than a note: a black patch.
                if (dark && heard.isEmpty() && words == "♪") return ""
                if (words.isNotEmpty() || found.isNotEmpty()) return words
            }
            return ""
        }

        /** The lines found and their words, where they stand in what is drawn of the picture. */
        private fun heard(found: List<Text.Line>, scale: Double, picture: WordPicture): List<Heard> {
            fun placed(text: String, box: Rect, words: List<Heard>) = Heard(
                text,
                (box.left - WordPicture.PAD) * scale - picture.left,
                (box.top - WordPicture.PAD) * scale - picture.top,
                (box.right - WordPicture.PAD) * scale - picture.left,
                (box.bottom - WordPicture.PAD) * scale - picture.top,
                words,
            )
            return found.mapNotNull { line ->
                line.boundingBox?.let { box ->
                    placed(line.text, box, line.elements.mapNotNull { word -> word.boundingBox?.let { placed(word.text, it, emptyList()) } })
                }
            }
        }

        private fun words(job: Job, ink: Ink, heard: List<Heard>, confident: Boolean): String {
            val language = job.language ?: return PictureWords.assemble(heard)
            val started = SystemClock.elapsedRealtime()
            return try {
                letters(job.film).read(ink, job.picture.screen, heard, language, sure = !job.strict, confident = confident)
            } catch (e: Exception) {
                // Then as before there were shapes.
                Log.w(TAG, "Letters not looked at", e)
                if (job.strict) "" else PictureWords.assemble(heard)
            } finally {
                job.lettersMs = SystemClock.elapsedRealtime() - started
            }
        }

        // The letters' shapes, loaded when first needed, and what is remembered of the size of one track's. Only used on
        // the recognition's thread.
        private var sense: LetterSense? = null
        private var letters: PictureLetters? = null
        private var lettersFilm = 0

        private fun letters(film: Int): PictureLetters {
            letters?.let { if (lettersFilm == film) return it }
            val known = sense ?: app.resources.openRawResource(R.raw.letters).use { LetterSense(it) }.also { sense = it }
            lettersFilm = film
            return PictureLetters(known).also { letters = it }
        }

        override fun close() {
            client?.close()
            client = null
            recognition.shutdown()
        }
    }

    companion object {
        private const val TAG = "FirePlayerOcr"
        private const val MAX_QUEUED = 30
        private const val HOLD_STEP_MS = 100L
        private const val MIN_CONFIDENCE = 0.7f
        // Where a cue doesn't say how much of the screen its picture takes: as on a Blu-ray.
        private const val USUAL_SCREEN = 1080
        private val BRIGHT_THEN_DARK = booleanArrayOf(false, true)

        private val mlKitLock = Any()
        @Volatile private var mlKitStarted = false

        /**
         * Starts ML Kit (once per process), the first time a picture is read, on the reading thread: ML Kit's own
         * start-up provider, which did it on the main thread at every app start, is left out of the manifest. Its parts
         * are still found as before (MlKitComponentDiscoveryService stays in the manifest).
         */
        private fun startMlKit(context: Context) {
            if (mlKitStarted) return
            synchronized(mlKitLock) {
                if (mlKitStarted) return
                try {
                    MlKit.initialize(context)
                } catch (_: IllegalStateException) {
                    // Already started: by ML Kit's own provider, should a build have it again.
                }
                mlKitStarted = true
            }
        }

        val PICTURE_FORMATS = setOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)

        /** Languages written in other alphabets, which the Latin text recogniser can't read. */
        private val OTHER_SCRIPTS = setOf(
            "ar", "fa", "ur", "ps", "ku", "he", "yi", "ru", "uk", "be", "bg", "mk", "kk", "ky", "tg", "mn", "el",
            "hy", "ka", "zh", "ja", "ko", "hi", "mr", "ne", "bn", "pa", "gu", "or", "ta", "te", "kn", "ml", "si",
            "th", "lo", "km", "my", "am", "ti", "dv", "sr", "tt", "ba", "cv", "os", "ce", "sah", "ab", "av", "ug",
            "sd", "ks", "bo", "dz", "iu",
        )

        private fun unknown(language: String?): Boolean =
            language == null || language.lowercase() in setOf("und", "mul", "mis", "zxx")

        /** The language letters are read as by their shape ("en" for "en-GB"); null where they aren't known. [guessed]: nobody named it, so then it's English. */
        internal fun lettersOf(language: String?, guessed: Boolean): String? {
            val plain = language?.lowercase()?.substringBefore('-')?.substringBefore('_')
            return if (plain != null && LetterSense.knows(plain)) plain else if (guessed) "en" else null
        }

        fun readable(language: String?): Boolean {
            val code = language?.lowercase()?.substringBefore('-')?.substringBefore('_') ?: return true
            return code !in OTHER_SCRIPTS
        }
    }
}
