package app.fireplayer.sports.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import app.fireplayer.live.ui.LogoPlate
import app.fireplayer.sports.logos.LogoIntake
import app.fireplayer.sports.logos.LogoStore
import app.fireplayer.ui.ImageFit
import app.fireplayer.ui.NewestFirstQueue
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A logo read no larger than [px]. [light]: its ink is too dark for a dark page, which needs a light plate under it; null
 * while nobody asked, for on a team's own colour it has none.
 */
class LogoPicture(val bitmap: Bitmap, val px: Int, val light: Boolean?)

/**
 * The logos the viewer sent to this TV ([LogoStore]) as the [Crest]s on screen show them. Only what they ask for is
 * read, one at a time in the background, the newest asked for first, and no larger than it's shown; a logo is kept
 * once, by what's in it, however many show it. All that's kept takes [MOST] bytes at most, and a little while after
 * nothing shows one any more (Sports left, say) all of it goes. Main thread.
 */
object LogoPictures {
    /** The bitmaps' own bytes. */
    const val MOST = 4 shl 20
    private const val IDLE_MS = 5_000L
    /** A very large picture is unpacked no larger than this, px. */
    private const val UNPACKED_PX = 1024

    private val main = Handler(Looper.getMainLooper())
    private val reader = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, NewestFirstQueue { false }) { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "FirePlayerLogos").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    private val cache = object : LruCache<String, LogoPicture>(MOST) {
        override fun sizeOf(key: String, value: LogoPicture) = value.bitmap.allocationByteCount

        /** What nothing shows gives its memory back at once: left to Android, that waits until it next tidies up. */
        override fun entryRemoved(evicted: Boolean, key: String, old: LogoPicture, new: LogoPicture?) {
            if (crests.none { it.picture?.bitmap === old.bitmap }) old.bitmap.recycle()
        }
    }

    /** Those that show their logos now. */
    private val crests: MutableSet<Crest> = Collections.newSetFromMap(WeakHashMap())
    private val asked = HashMap<String, Read>()
    @Volatile private var desk: Desk? = null
    private var kept: LogoStore? = null
    private var index: LogoStore.Index? = null
    private var looking = false
    private val idle = Runnable { if (crests.isEmpty()) trim() }

    /** What [reader] reads each file and unpacks each picture into, for the next one too: new ones each time keep Android tidying up. */
    private class Desk {
        var file = ByteArray(96 shl 10)
        val picture: Bitmap = Bitmap.createBitmap(LogoIntake.KEPT_PX, LogoIntake.KEPT_PX, Bitmap.Config.ARGB_8888)
    }

    fun store(context: Context): LogoStore =
        kept ?: LogoStore(File(context.applicationContext.noBackupFilesDir, "sports_logos")).also { kept = it }

    internal fun show(crest: Crest) {
        crests += crest
        val all = index ?: return look(store(crest.owner.context))
        val name = crest.whose?.let(all::mark)
        crest.name = name
        val had = name?.let(cache::get)
        // Never without the plate it may need, not even for a moment.
        val have = had?.takeIf { crest.colored || it.light != null }
        crest.set(have, known = name == null || have != null)
        if (name != null && (have == null || have.px < crest.px)) ask(name, maxOf(crest.px, had?.px ?: 0), ink = !crest.colored)
    }

    internal fun leave(crest: Crest) {
        crests -= crest
        if (crests.isEmpty()) {
            main.removeCallbacks(idle)
            main.postDelayed(idle, IDLE_MS)
        }
        val name = crest.name ?: return
        if (crests.none { it.name == name }) asked.remove(name)?.off = true
    }

    /** Whose is which is read once, when it's first needed. */
    private fun look(store: LogoStore) {
        if (looking) return
        looking = true
        reader.execute {
            val got = store.read()
            main.post {
                looking = false
                if (index == null) changed(got)
            }
        }
    }

    private fun ask(name: String, px: Int, ink: Boolean) {
        val before = asked[name]
        if (before != null && before.px >= px && (before.ink || !ink)) return
        before?.off = true
        val read = Read(name, maxOf(px, before?.px ?: 0), ink || before?.ink == true, kept!!.picture(name))
        asked[name] = read
        reader.execute(read)
    }

    private class Read(val name: String, val px: Int, val ink: Boolean, private val file: File) : Runnable {
        /** Nothing shows it any more. */
        @Volatile var off = false

        override fun run() {
            val read = if (off) null else read(file, px, ink)
            main.post {
                if (asked[name] !== this) {
                    read?.bitmap?.recycle()
                    return@post
                }
                asked.remove(name)
                val shown = crests.filter { it.name == name }
                // What's known of its ink holds for every size of it.
                val light = read?.light ?: cache.get(name)?.light ?: shown.firstNotNullOfOrNull { it.picture?.light }
                val got = read?.let { LogoPicture(it.bitmap, px, light) }
                for (c in shown) c.set(got ?: c.picture, known = true)
                if (got != null) {
                    // Those on screen count as used just now: what has to go is something nobody sees.
                    for (c in crests) c.name?.let(cache::get)
                    cache.put(name, got)
                }
            }
        }
    }

    private fun read(file: File, px: Int, ink: Boolean): LogoPicture? = try {
        val on = desk ?: Desk().also { desk = it }
        val size = file.length().toInt()
        if (on.file.size < size) on.file = ByteArray(size)
        DataInputStream(file.inputStream()).use { it.readFully(on.file, 0, size) }
        read(on.file, px, ink, size, on.picture)
    } catch (e: IOException) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /** The picture in [data]'s first [size] bytes, no larger than [px] either way, its [ink] looked at, as [smaller] reads it. */
    fun read(data: ByteArray, px: Int, ink: Boolean = true, size: Int = data.size, on: Bitmap? = null): LogoPicture? {
        val b = smaller(data, px, size, on) ?: return null
        val light = if (!ink) null else IntArray(b.width * b.height).let { dots ->
            b.getPixels(dots, 0, b.width, 0, 0, b.width, b.height)
            LogoPlate.light(dots, dots.size)
        }
        // Small copies stay smooth.
        b.setHasMipMap(true)
        return LogoPicture(b, px, light)
    }

    /**
     * The picture in [data]'s first [size] bytes fitted inside [px] x [px], never enlarged, with all its dots counted:
     * halved until it's nearly so. Left to Android, a PNG is read smaller by leaving most of them out, and a logo's small
     * letters and fine lines break up. Unpacked into [on], if it's large enough, which then isn't what comes back. Null
     * when Android can't read it. Any thread.
     */
    fun smaller(data: ByteArray, px: Int, size: Int = data.size, on: Bitmap? = null): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val (w, h) = ImageFit.inside(o.outWidth, o.outHeight, px, px)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > UNPACKED_PX) sample *= 2
        val into = on?.takeIf { sample == 1 && o.outWidth * o.outHeight * 4 <= it.allocationByteCount }
        fun unpacked(into: Bitmap?): Bitmap? = BitmapFactory.decodeByteArray(
            data, 0, size, BitmapFactory.Options().apply { inSampleSize = sample; inMutable = into != null; inBitmap = into },
        )
        // One of 16 bits a colour takes twice the room: Android throws then, and it's unpacked by itself.
        var b = into?.let { try { unpacked(it) } catch (e: IllegalArgumentException) { null } } ?: unpacked(null) ?: return null
        while (b.width >= 2 * w && b.height >= 2 * h) b = resized(b, b.width / 2, b.height / 2, into)
        return resized(b, w, h, into)
    }

    private fun resized(b: Bitmap, w: Int, h: Int, into: Bitmap?): Bitmap {
        if (b === into && b.width == w && b.height == h) return b.copy(Bitmap.Config.ARGB_8888, false)
        return Bitmap.createScaledBitmap(b, w, h, true).also { if (it !== b && b !== into) b.recycle() }
    }

    /** Whose is which is [now] so: what's on screen follows at once. */
    fun changed(now: LogoStore.Index) {
        index = now
        for (c in crests.toList()) show(c)
        trim()
    }

    /** What nothing on screen shows goes. */
    fun trim() {
        val shown = crests.mapNotNullTo(HashSet()) { it.name }
        for (name in cache.snapshot().keys) if (name !in shown) cache.remove(name)
        if (crests.isEmpty()) {
            index = null
            desk = null
        }
    }
}
