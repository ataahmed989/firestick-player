package app.fireplayer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import app.fireplayer.R
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Something a picture is shown in: an image view, or a view that draws its picture itself (a film's card). The loader
 * sets [imageKey] to the picture it's fetching for it; a picture arriving for another key (the target was given
 * something else meanwhile) is never delivered.
 */
interface ImageTarget {
    var imageKey: String?

    /** The picture, or null to clear it. [fromMemory]: it was ready at once (nothing to fade in). Main thread. */
    fun setImage(bitmap: Bitmap?, fromMemory: Boolean)
}

/**
 * Loads pictures (episode stills, posters, backdrops) off the main thread and below the film's own threads.
 *
 * - Memory: decoded pictures for a while (12 MB), keyed by address and size, so one address shown at two sizes (a
 *   wide card and a header) is two entries.
 * - Disk: the downloaded bytes, about 100 MB, oldest out first ([ImageDiskCache]), so rows come back without the
 *   network. [prefetch] puts bytes there ahead of need.
 * - Order: the newest request first (a held D-pad queues many; the cards on screen now go first), one download per
 *   picture however many cards wait for it, and a picture nobody waits for any more is not decoded.
 *
 * Posters and cards are decoded to exactly the size they're drawn at, centre-cropped, in RGB_565. Addresses are never
 * logged (a TMDB address could carry a key) and appear on disk only as hashes.
 */
object ImageLoader {

    private val main = Handler(Looper.getMainLooper())

    /** The newest job first; spare time's behind every other ([NewestFirstQueue]). Offered on the main thread. */
    private val pool = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, NewestFirstQueue { it is Job && it.spare }) { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "FirePlayerImages").apply { isDaemon = true }
    }

    /** The decoded pictures' memory as it always was; more only while nothing plays ([budget], SpareRoom). */
    const val BASE_BYTES = 12 shl 20

    private val cache = object : LruCache<String, Bitmap>(BASE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /**
     * Pictures in memory only because nothing plays (decoded ahead, a closed title page's backdrop): they go the moment
     * anything does ([dropSpareKept]). One a card or view then shows is a real use, and stays. Main thread.
     */
    private val spareKept = HashSet<String>()

    /** Told when no picture is queued or on its way any more (spare time's decoding ahead goes on from there). */
    var onIdle: (() -> Unit)? = null

    @Volatile private var disk: ImageDiskCache? = null

    /** Jobs by memory key, with the targets waiting for each. Main thread only. */
    private val jobs = HashMap<String, Job>()

    /**
     * Addresses not to ask for again until a time: a day for one that gave no picture (missing, gone, not a picture),
     * half a minute after a network failure, a timeout or server trouble (an offline TV doesn't ask on every key press).
     */
    private val failed = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Prefetches: bytes to disk only, on one lowest-priority thread, newest first, the oldest dropped past 32. */
    private val ahead = LinkedBlockingDeque<String>()
    @Volatile private var aheadThread: Thread? = null

    /** The disk cache, under the app's cache folder. Safe to call more than once; also done from a target's context. */
    fun init(context: Context) {
        if (disk != null) return
        synchronized(this) {
            if (disk == null) disk = ImageDiskCache(File(context.applicationContext.cacheDir, "images"))
        }
    }

    // ---- Image views (episode stills, covers): as before -------------------------------------------------------

    private class ViewTarget(val view: ImageView) : ImageTarget {
        override var imageKey: String?
            get() = view.getTag(R.id.image_key) as? String
            set(v) = view.setTag(R.id.image_key, v)

        override fun setImage(bitmap: Bitmap?, fromMemory: Boolean) {
            if (bitmap == null || fromMemory) {
                view.setImageBitmap(bitmap)
                return
            }
            view.alpha = 0f
            view.setImageBitmap(bitmap)
            view.animate().alpha(1f).setDuration(FADE_MS).start()
        }
    }

    /** Puts the picture at [url] in [view] when it arrives, shrunk to about [widthPx] wide. */
    fun load(url: String?, view: ImageView, widthPx: Int) {
        init(view.context)
        view.tag = url
        val target = (view.getTag(R.id.image_target) as? ViewTarget) ?: ViewTarget(view).also { view.setTag(R.id.image_target, it) }
        if (url == null) {
            detach(target)
            target.imageKey = null
            view.setImageDrawable(null)
            return
        }
        val key = "$url|w$widthPx"
        start(target, key) { Job(key, url, widthPx, 0, Bitmap.Config.RGB_565, null, 0.5f) }
    }

    // ---- Any target, at an exact size ---------------------------------------------------------------------------

    /** How a picture fills its size: centre-cropped to exactly it, or kept whole inside it (a title's logo). */
    enum class Fit { CROP, INSIDE }

    /**
     * Puts the picture at [url] in [target], [widthPx] x [heightPx] exactly (centre-cropped; [cropY] moves the crop up
     * or down, 0.5 the middle), in [config]. [transform] runs on the image thread once, after the crop (the header's
     * fade); [keySuffix] names it in the memory key. A null [url] clears the target. With [Fit.INSIDE] the picture
     * keeps its shape and is at most that size (its key says so). [diskOnly]: only if its bytes are on disk already
     * (a preview while the real picture loads); otherwise nothing comes and nothing is fetched. [frameH] taller than
     * [heightPx]: the crop is [widthPx] x [frameH] and only its top [heightPx] rows are decoded and kept (a backdrop's
     * band, the rest never seen; its [keySuffix] its own).
     */
    fun load(
        url: String?,
        target: ImageTarget,
        widthPx: Int,
        heightPx: Int,
        config: Bitmap.Config = Bitmap.Config.RGB_565,
        transform: ((Bitmap) -> Bitmap)? = null,
        keySuffix: String = "",
        cropY: Float = 0.5f,
        fit: Fit = Fit.CROP,
        diskOnly: Boolean = false,
        frameH: Int = 0,
    ) {
        (target as? View)?.let { init(it.context) }
        if (url.isNullOrEmpty() || widthPx <= 0 || heightPx <= 0) {
            release(target)
            return
        }
        val key = keyOf(url, widthPx, heightPx, keySuffix + if (fit == Fit.INSIDE) INSIDE_SUFFIX else "")
        start(target, key) { Job(key, url, widthPx, heightPx, config, transform, cropY, fit == Fit.INSIDE, diskOnly, frameH) }
    }

    /**
     * Forgets the decoded picture under [key] (a title page's 2 MB backdrop once the page is gone, so it doesn't push
     * posters out of memory). Views showing it keep it until they let it go. Main thread.
     */
    fun drop(key: String) {
        cache.remove(key)
        spareKept.remove(key)
    }

    /** [drop]s every picture whose key has [mark] ([load]'s keySuffix): a page's own small ones, once it's gone. Main thread. */
    fun dropAll(mark: String) {
        for (key in cache.snapshot().keys) if (mark in key) drop(key)
    }

    /**
     * How much the decoded pictures may hold, bytes: [BASE_BYTES] as always, more while nothing plays. Made smaller,
     * the least recently used go first, so what's left is what a cache of that size would hold for the same uses.
     * Main thread.
     */
    fun budget(bytes: Int) {
        if (bytes != cache.maxSize()) cache.resize(bytes)
    }

    /** What the decoded pictures hold now, and the most they may, bytes. */
    fun usedBytes(): Int = cache.size()
    fun budgetBytes(): Int = cache.maxSize()

    /** [key]'s picture is held only because nothing plays: it goes when anything does ([dropSpareKept]). Main thread. */
    fun keepWhileSpare(key: String) {
        spareKept += key
    }

    /**
     * [key]'s picture, if it was held only because nothing plays, goes now (a title warmed ahead let go of); still on
     * its way, it isn't decoded or kept.
     */
    fun dropSpare(key: String) {
        if (!spareKept.remove(key)) return
        cache.remove(key)
        val job = jobs[key] ?: return
        if (job.spare && job.waiters.isEmpty() && dropSpareJob(job)) jobs.remove(key)
    }

    /** Something plays: every picture held only for that goes. Their bytes. Main thread. */
    fun dropSpareKept(): Long {
        var bytes = 0L
        for (key in spareKept) cache.remove(key)?.let { bytes += it.byteCount }
        spareKept.clear()
        return bytes
    }

    /**
     * Something plays: pictures queued to decode ahead aren't fetched, and one on its way isn't decoded (its bytes still
     * arriving) or kept. Main thread.
     */
    fun cancelSpare() {
        val it = jobs.values.iterator()
        while (it.hasNext()) {
            val job = it.next()
            if (!job.spare || job.waiters.isNotEmpty()) continue
            if (dropSpareJob(job)) it.remove()
        }
    }

    /** A spare job nobody waits for: not decoded, not kept, and out of the queue if not started (true then). */
    private fun dropSpareJob(job: Job): Boolean {
        job.warm = false
        job.wanted = false
        job.dropped = true
        return pool.remove(job)
    }

    /** A spare job asked for by a real use: kept as any picture is, and moved up from behind the rest of the queue. */
    private fun promote(job: Job) {
        if (!job.spare) return
        job.spare = false
        job.dropped = false
        if (pool.remove(job)) pool.execute(job)
    }

    /** Nothing queued or on its way: a picture decoded ahead in spare time may go now, alone. Main thread. */
    fun idleForSpare(): Boolean = jobs.isEmpty()

    /** The memory key of a picture loaded at an exact size. */
    fun keyOf(url: String, widthPx: Int, heightPx: Int, keySuffix: String = ""): String = "$url|${widthPx}x$heightPx$keySuffix"

    /** The picture for [key] if it's decoded already. Main thread. */
    fun cached(key: String): Bitmap? = cache.get(key)

    /**
     * Decodes the picture into memory without a target (the header's next title, so its switch never waits). Main
     * thread; nothing happens when it's decoded or on its way already. [ready] is told (main thread) once it's in memory,
     * if no target was waiting for it by then (a title page's backdrop decoded ahead is sent to the graphics chip ahead).
     */
    fun warm(
        url: String?,
        widthPx: Int,
        heightPx: Int,
        config: Bitmap.Config = Bitmap.Config.RGB_565,
        transform: ((Bitmap) -> Bitmap)? = null,
        keySuffix: String = "",
        cropY: Float = 0.5f,
        spare: Boolean = false,
        ready: ((key: String, bitmap: Bitmap) -> Unit)? = null,
        frameH: Int = 0,
    ): Boolean {
        if (url.isNullOrEmpty() || widthPx <= 0 || heightPx <= 0) return false
        val key = keyOf(url, widthPx, heightPx, keySuffix)
        if (cache.get(key) != null) return false
        val existing = jobs[key]
        if (existing != null) {
            existing.warm = true
            existing.wanted = true
            if (existing.ready == null) existing.ready = ready
            // Asked for by a real use too: kept as any picture is.
            if (!spare && existing.spare) {
                promote(existing)
                spareKept.remove(key)
            } else if (existing.dropped) {
                // Let go of when spare time ended, still decoding, and asked for again: kept once decoded after all,
                // and held only while nothing plays if it's spare time's.
                existing.dropped = false
                if (existing.spare) spareKept += key
            }
            return false
        }
        if (!mayAsk(url)) return false
        val job = Job(key, url, widthPx, heightPx, config, transform, cropY, frameH = frameH).apply {
            warm = true
            this.spare = spare
            this.ready = ready
        }
        jobs[key] = job
        // Spare time's: held only while nothing plays.
        if (spare) spareKept += key else spareKept.remove(key)
        pool.execute(job)
        return true
    }

    /** The target no longer shows a picture: its wait (if any) ends and it's cleared. Main thread. */
    fun release(target: ImageTarget) {
        detach(target)
        if (target.imageKey != null) {
            target.imageKey = null
            target.setImage(null, true)
        }
    }

    /**
     * As [release], and a picture still queued for nobody else is not fetched at all (a page that has left: its
     * pictures' downloads go, not just their decodes). One already being fetched finishes, to disk. Main thread.
     */
    fun cancel(target: ImageTarget) {
        val key = target.imageKey
        release(target)
        val job = key?.let { jobs[it] } ?: return
        if (job.waiters.isEmpty() && !job.warm && pool.remove(job)) jobs.remove(key)
    }

    /**
     * Downloads [url] to the disk cache ahead of need, without decoding it. Main thread or any; a bounded queue, the
     * newest first.
     */
    fun prefetch(url: String?) {
        if (url.isNullOrEmpty() || !mayAsk(url)) return
        val d = disk ?: return
        ahead.remove(url)
        ahead.offerFirst(url)
        while (ahead.size > AHEAD_MAX) ahead.pollLast()
        if (aheadThread == null) {
            synchronized(this) {
                if (aheadThread == null) {
                    aheadThread = Thread({
                        Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
                        while (true) {
                            val next = try { ahead.takeFirst() } catch (e: InterruptedException) { break }
                            try {
                                if (!d.has(next) && mayAsk(next)) download(next)?.let { d.write(next, it) }
                            } catch (e: Exception) {
                                // A prefetch that fails is simply not there yet.
                            }
                        }
                    }, "FirePlayerPrefetch").apply { isDaemon = true; start() }
                }
            }
        }
    }

    /**
     * A film starts, or the pages leave the screen: the posters queued ahead of need ([prefetch], up to 32) aren't
     * downloaded, and queued pictures nobody waits for any more aren't fetched, so they don't share the line with the
     * film's start. Pictures a target still waits for, and the header's next one, stay queued; a download under way
     * finishes. Main thread.
     */
    fun quiet() {
        ahead.clear()
        if (jobs.isEmpty()) return
        val it = jobs.values.iterator()
        while (it.hasNext()) {
            val job = it.next()
            if (job.waiters.isEmpty() && !job.warm && pool.remove(job)) it.remove()
        }
    }

    /**
     * Frees memory: decoded pictures down to [fraction] of the cache (0 empties it). Pictures on screen are held by
     * their views and stay. Main thread.
     */
    fun trim(fraction: Float = 0f) {
        if (fraction <= 0f) {
            cache.evictAll()
            spareKept.clear()
        } else {
            cache.trimToSize((cache.maxSize() * fraction).toInt())
        }
    }

    /**
     * Lets go of the decoded pictures kept in memory that [large] says are too big to keep (the pages' banners, cards
     * and posters while Live TV is in front; see [app.fireplayer.playback.LiveRoom]): how many went, and their bytes.
     * Pictures on screen are held by their views and stay. Main thread; not for every frame (it copies the list).
     */
    fun trimLarger(large: (Int) -> Boolean): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        for ((key, bitmap) in cache.snapshot()) {
            val size = bitmap.byteCount
            if (!large(size)) continue
            cache.remove(key)
            count++
            bytes += size
        }
        return count to bytes
    }

    const val TRIM_HALF = 0.5f
    /** How long a picture that wasn't in memory fades in (image views and cards alike). */
    const val FADE_MS = 160L
    private const val INSIDE_SUFFIX = "|in"

    // ---- Jobs ----------------------------------------------------------------------------------------------------

    private class Job(
        val key: String,
        val url: String,
        val w: Int,
        /** 0: width only (an image view crops it itself). */
        val h: Int,
        val config: Bitmap.Config,
        val transform: ((Bitmap) -> Bitmap)?,
        val cropY: Float,
        /** Kept whole inside w x h ([Fit.INSIDE]) rather than cropped to it. */
        val inside: Boolean = false,
        /** Only from disk: nothing is downloaded. */
        val diskOnly: Boolean = false,
        /** Taller than [h]: only the top [h] rows of a [w] x [frameH] crop ([load]'s). */
        val frameH: Int = 0,
    ) : Runnable {
        /** False once nobody waits: the bytes still go to disk, but nothing is decoded. */
        @Volatile var wanted = true
        /** Decoded for memory only (no target asked). */
        @Volatile var warm = false
        /**
         * Decoded ahead in spare time ([warm]): queued behind every other job ([NewestFirstQueue]); [dropped] once
         * something plays: not kept. Main thread.
         */
        var spare = false
        var dropped = false
        /** Told once it's in memory with no target waiting ([warm]'s ready). Main thread. */
        var ready: ((key: String, bitmap: Bitmap) -> Unit)? = null
        /** Main thread only. */
        val waiters = ArrayList<ImageTarget>(2)

        override fun run() {
            var result: Bitmap? = null
            var skipped = false
            try {
                val bytes = Perf.trace("image bytes") { if (diskOnly) disk?.read(url) else bytesFor(url) }
                if (bytes != null) {
                    if (!wanted) {
                        skipped = true
                    } else {
                        result = Perf.trace("image decode") {
                            if (inside) decodeInside(bytes, w, h, config) else decode(bytes, w, h, config, cropY, mutable = transform != null, frameH = frameH)
                        }
                        if (result == null) {
                            block(url, FAILED_FOR_MS)
                        } else if (transform != null) {
                            val decoded: Bitmap = result
                            result = Perf.trace("image transform") { transform.invoke(decoded) }
                        }
                    }
                }
            } catch (e: OutOfMemoryError) {
                main.post { trim(TRIM_HALF) }
            } catch (e: Exception) {
                // Network or decode trouble: no picture this time (the address is never logged).
            }
            val bitmap = result
            main.post { finish(this, bitmap, skipped) }
        }
    }

    private inline fun start(target: ImageTarget, key: String, make: () -> Job) {
        val before = target.imageKey
        if (before != key) detach(target)
        target.imageKey = key
        used(key)
        cache.get(key)?.let {
            target.setImage(it, true)
            return
        }
        val running = jobs[key]
        if (running != null) {
            if (target !in running.waiters) running.waiters += target
            running.wanted = true
            if (before != key) target.setImage(null, true)
            return
        }
        if (before != key) target.setImage(null, true)
        val job = make()
        if (!mayAsk(job.url)) {
            // Failed lately: the next bind asks again once the wait is over.
            target.imageKey = null
            return
        }
        job.waiters += target
        jobs[key] = job
        pool.execute(job)
    }

    /** A target shows [key] now: a real use, kept as any picture is, whatever spare time ahead decoded it. */
    private fun used(key: String) {
        if (spareKept.isNotEmpty()) spareKept.remove(key)
        jobs[key]?.let { promote(it) }
    }

    private fun detach(target: ImageTarget) {
        val key = target.imageKey ?: return
        val job = jobs[key] ?: return
        job.waiters.remove(target)
        if (job.waiters.isEmpty() && !job.warm) job.wanted = false
    }

    private fun finish(job: Job, bitmap: Bitmap?, skipped: Boolean) {
        if (jobs[job.key] === job) jobs.remove(job.key)
        val wanting = job.waiters.filter { it.imageKey == job.key }
        if (bitmap != null) {
            if (!DecodedKeep.kept(wanting.isNotEmpty(), job.dropped, job.warm, app.fireplayer.playback.SpareRoom.filmScreens > 0)) {
                spareKept.remove(job.key)
                idle()
                return
            }
            cache.put(job.key, bitmap)
            Perf.trace("image set") { for (t in wanting) t.setImage(bitmap, false) }
            if (wanting.isEmpty()) job.ready?.invoke(job.key, bitmap)
            idle()
            return
        }
        // No picture this time: the targets keep their placeholder and the next bind asks again (a card's bind does
        // nothing while it holds the key).
        if (!skipped) for (t in wanting) t.imageKey = null
        // Not decoded because nobody waited at the time, yet someone asks again now: once more, from the disk.
        if (skipped && (wanting.isNotEmpty() || job.warm)) {
            val again = Job(job.key, job.url, job.w, job.h, job.config, job.transform, job.cropY, job.inside, job.diskOnly)
            again.warm = job.warm
            again.spare = job.spare
            again.ready = job.ready
            again.waiters += wanting
            jobs[job.key] = again
            pool.execute(again)
        } else if (job.spare) {
            spareKept.remove(job.key)
        }
        idle()
    }

    private fun idle() {
        if (jobs.isEmpty()) onIdle?.invoke()
    }

    private fun mayAsk(url: String): Boolean {
        val until = failed[url] ?: return true
        if (System.currentTimeMillis() >= until) {
            failed.remove(url, until)
            return true
        }
        return false
    }

    private fun block(url: String, forMs: Long) {
        failed[url] = System.currentTimeMillis() + forMs
    }

    /** The picture's bytes: from disk, else downloaded (and kept on disk). Image threads. */
    private fun bytesFor(url: String): ByteArray? {
        val d = disk
        d?.read(url)?.let { return it }
        val bytes = download(url) ?: return null
        d?.write(url, bytes)
        return bytes
    }

    private fun download(url: String): ByteArray? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "FirePlayer/2.0 (Linux; Android)")
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                // Missing or gone: not asked for again for a day. Anything else (a timeout, too many requests, server
                // trouble) may pass: half a minute.
                block(url, if (code == HttpURLConnection.HTTP_NOT_FOUND || code == HttpURLConnection.HTTP_GONE) FAILED_FOR_MS else RETRY_MS)
                return null
            }
            val type = conn.contentType
            if (type != null && type.startsWith("text/")) {
                block(url, FAILED_FOR_MS)
                return null
            }
            return conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES) return null
                }
                out.toByteArray()
            }
        } catch (e: java.io.IOException) {
            // No connection, or it timed out or broke off: asked again after a short wait.
            block(url, RETRY_MS)
            return null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Decodes [bytes]: with [h] 0, about [w] wide keeping its shape (an image view crops it); otherwise exactly
     * [w] x [h], the middle of the picture scaled to fill it ([cropY] moves the crop vertically). [mutable]: a transform
     * draws into it next (the backdrop's baked fade), so one decoded at exactly that size comes mutable (no copy).
     * [frameH] taller than [h]: the crop is [w] x [frameH], and only its top [h] rows are made ([decodeBand]).
     */
    private fun decode(bytes: ByteArray, w: Int, h: Int, config: Bitmap.Config, cropY: Float, mutable: Boolean = false, frameH: Int = 0): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sw = bounds.outWidth
        val sh = bounds.outHeight
        if (sw <= 0 || sh <= 0) return null
        if (h <= 0) {
            var sample = 1
            while (sw / (sample * 2) >= w) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            })
        }
        val fh = max(frameH, h)
        if (fh > h) decodeBand(bytes, sw, sh, w, h, fh, config, cropY)?.let { return it }
        val sample = ImageFit.sampleSize(sw, sh, w, fh)
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = if (config == Bitmap.Config.ARGB_8888) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
            inMutable = mutable
        }) ?: return null
        if (fh == h && source.width == w && source.height == h && source.config == config) return source
        val out = Bitmap.createBitmap(w, h, config)
        val scale = max(w / source.width.toFloat(), fh / source.height.toFloat())
        val dx = (w - source.width * scale) / 2f
        val dy = (fh - source.height * scale) * cropY.coerceIn(0f, 1f)
        val m = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        Canvas(out).drawBitmap(source, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        source.recycle()
        return out
    }

    /**
     * [decode]'s band: the top [h] rows of the [sw] x [sh] picture's [w] x [fh] crop, reading only the part of it they
     * show ([ImageFit.band]: a backdrop's top 60%, so its rows below are never decoded), mutable for the fade baked in
     * next. Null if the picture can't be read in part: [decode] then reads it whole, to the same band.
     */
    private fun decodeBand(bytes: ByteArray, sw: Int, sh: Int, w: Int, h: Int, fh: Int, config: Bitmap.Config, cropY: Float): Bitmap? {
        val at = ImageFit.band(sw, sh, w, h, fh, cropY)
        val part = try {
            @Suppress("DEPRECATION")
            val reader = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false) ?: return null
            try {
                reader.decodeRegion(Rect(at.left, at.top, at.right, at.bottom), BitmapFactory.Options().apply {
                    inSampleSize = ImageFit.sampleSize(sw, sh, w, fh)
                    inPreferredConfig = if (config == Bitmap.Config.ARGB_8888) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
                })
            } finally {
                reader.recycle()
            }
        } catch (e: Exception) {
            null
        } ?: return null
        // The part's pixels placed where [decode] would put the whole picture's: scaled to fill [w] x [fh].
        val scale = max(w / sw.toFloat(), fh / sh.toFloat())
        val dx = (w - sw * scale) / 2f
        val dy = (fh - sh * scale) * cropY.coerceIn(0f, 1f)
        val out = Bitmap.createBitmap(w, h, config)
        val m = Matrix().apply {
            setScale((at.right - at.left) / part.width.toFloat() * scale, (at.bottom - at.top) / part.height.toFloat() * scale)
            postTranslate(at.left * scale + dx, at.top * scale + dy)
        }
        Canvas(out).drawBitmap(part, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        part.recycle()
        return out
    }

    /** Decodes [bytes] whole, its shape kept, scaled to fit inside [w] x [h] (never enlarged): a title's logo. */
    private fun decodeInside(bytes: ByteArray, w: Int, h: Int, config: Bitmap.Config): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sw = bounds.outWidth
        val sh = bounds.outHeight
        if (sw <= 0 || sh <= 0) return null
        val (ow, oh) = ImageFit.inside(sw, sh, w, h)
        var sample = 1
        while (sw / (sample * 2) >= ow && sh / (sample * 2) >= oh) sample *= 2
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
        }) ?: return null
        if (source.width == ow && source.height == oh && source.config == config) return source
        val out = Bitmap.createBitmap(ow, oh, config)
        val m = Matrix().apply { setScale(ow / source.width.toFloat(), oh / source.height.toFloat()) }
        Canvas(out).drawBitmap(source, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        source.recycle()
        return out
    }

    private const val MAX_BYTES = 4 shl 20
    private const val AHEAD_MAX = 32
    private const val FAILED_FOR_MS = 24L * 60 * 60 * 1000
    private const val RETRY_MS = 30_000L
}

/** How a picture is fitted to a card (pure, unit-tested). */
object ImageFit {
    /**
     * The largest power-of-two shrink while decoding that still leaves the part a [w] x [h] centre-crop uses at
     * least that size, for a [sw] x [sh] picture.
     */
    fun sampleSize(sw: Int, sh: Int, w: Int, h: Int): Int {
        if (sw <= 0 || sh <= 0 || w <= 0 || h <= 0) return 1
        val scale = max(w / sw.toFloat(), h / sh.toFloat())
        val cropW = w / scale
        val cropH = h / scale
        var sample = 1
        while (cropW / (sample * 2) >= w && cropH / (sample * 2) >= h) sample *= 2
        return sample
    }

    /** A part of a picture, in its pixels: [left], [top] to [right], [bottom] (those two not in it). */
    data class Part(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * The part of a [sw] x [sh] picture that the top [h] rows of its [w] x [frameH] crop show (centred across, [cropY]
     * of the way down, as [sampleSize]'s), with a pixel more round it for smoothing at its edges, inside the picture:
     * all a backdrop's band ([ImageLoader.load]'s frameH) needs read.
     */
    fun band(sw: Int, sh: Int, w: Int, h: Int, frameH: Int, cropY: Float): Part {
        val s = max(w / sw.toFloat(), frameH / sh.toFloat())
        val left = (sw - w / s) / 2f
        val top = (sh - frameH / s) * cropY.coerceIn(0f, 1f)
        return Part(
            (floor(left).toInt() - 1).coerceIn(0, sw - 1),
            (floor(top).toInt() - 1).coerceIn(0, sh - 1),
            (ceil(left + w / s).toInt() + 1).coerceIn(1, sw),
            (ceil(top + h / s).toInt() + 1).coerceIn(1, sh),
        )
    }

    /** A [sw] x [sh] picture kept whole inside [w] x [h]: its size, its shape kept, never enlarged (at least 1 px). */
    fun inside(sw: Int, sh: Int, w: Int, h: Int): Pair<Int, Int> {
        if (sw <= 0 || sh <= 0) return 1 to 1
        val scale = minOf(1f, minOf(w / sw.toFloat(), h / sh.toFloat()))
        return (sw * scale).toInt().coerceAtLeast(1) to (sh * scale).toInt().coerceAtLeast(1)
    }
}

/** Whether a picture just decoded is kept in memory (pure, unit-tested). */
internal object DecodedKeep {
    /**
     * [waited]: a target is waiting for it. [dropped]: decoded ahead for spare time, which ended meanwhile. [warmedOnly]:
     * decoded ahead with no target (the header's next banner). [filmUp]: a film's screen is up. A picture nobody waits
     * for isn't kept when its spare time ended, nor when it was only warmed and a film has come up since (the pages let
     * their pictures go as it did; kept, it would stay through the film): the pages ask again when they're back.
     */
    fun kept(waited: Boolean, dropped: Boolean, warmedOnly: Boolean, filmUp: Boolean): Boolean =
        waited || !(dropped || (warmedOnly && filmUp))
}
