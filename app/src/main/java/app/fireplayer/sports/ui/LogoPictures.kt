package app.fireplayer.sports.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import app.fireplayer.live.ui.LogoPlate
import app.fireplayer.sports.logos.LogoStore
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.NewestFirstQueue
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A logo read no larger than [px]. [light]: its ink is too dark for a dark page, which needs a light plate under it. */
class LogoPicture(val bitmap: Bitmap, val px: Int, val light: Boolean)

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

    private val main = Handler(Looper.getMainLooper())
    private val reader = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, NewestFirstQueue { false }) { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "FirePlayerLogos").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    private val cache = object : LruCache<String, LogoPicture>(MOST) {
        override fun sizeOf(key: String, value: LogoPicture) = value.bitmap.allocationByteCount
    }

    /** Those that show their logos now. */
    private val crests: MutableSet<Crest> = Collections.newSetFromMap(WeakHashMap())
    private val asked = HashMap<String, Read>()
    private var kept: LogoStore? = null
    private var index: LogoStore.Index? = null
    private var looking = false
    private val idle = Runnable { if (crests.isEmpty()) trim() }

    fun store(context: Context): LogoStore =
        kept ?: LogoStore(File(context.applicationContext.noBackupFilesDir, "sports_logos")).also { kept = it }

    internal fun show(crest: Crest) {
        crests += crest
        val all = index ?: return look(store(crest.owner.context))
        val name = crest.whose?.let(all::mark)
        crest.name = name
        val have = name?.let(cache::get)
        crest.set(have, known = name == null || have != null)
        if (name != null && (have == null || have.px < crest.px)) ask(name, crest.px)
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

    private fun ask(name: String, px: Int) {
        val before = asked[name]
        if (before != null && before.px >= px) return
        before?.off = true
        val read = Read(name, px, kept!!.picture(name))
        asked[name] = read
        reader.execute(read)
    }

    private class Read(val name: String, val px: Int, private val file: File) : Runnable {
        /** Nothing shows it any more. */
        @Volatile var off = false

        override fun run() {
            val got = if (off) null else read(file, px)
            main.post {
                if (asked[name] !== this) return@post
                asked.remove(name)
                if (got != null) {
                    // Those on screen count as used just now: what has to go is something nobody sees.
                    for (c in crests) c.name?.let(cache::get)
                    cache.put(name, got)
                }
                for (c in crests.toList()) if (c.name == name) c.set(got ?: c.picture, known = true)
            }
        }
    }

    private fun read(file: File, px: Int): LogoPicture? = try {
        read(file.readBytes(), px)
    } catch (e: IOException) {
        null
    }

    /** The picture in [data], no larger than [px] either way; null when Android can't read it. Any thread. */
    fun read(data: ByteArray, px: Int): LogoPicture? {
        val b = ImageLoader.decodeInside(data, px, px, Bitmap.Config.ARGB_8888) ?: return null
        val ink = IntArray(b.width * b.height)
        b.getPixels(ink, 0, b.width, 0, 0, b.width, b.height)
        // Small copies stay smooth.
        b.setHasMipMap(true)
        return LogoPicture(b, px, LogoPlate.light(ink, ink.size))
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
        if (crests.isEmpty()) index = null
    }
}
