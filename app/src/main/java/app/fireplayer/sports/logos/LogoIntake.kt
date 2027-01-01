package app.fireplayer.sports.logos

import app.fireplayer.ui.Refused
import app.fireplayer.ui.Turns
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest

/**
 * What taking a pack would do, for the viewer to say yes or no to: how many logos are [added], how many [replaced] by
 * another picture, how many the [same] as now, how many the pack has none for ([missing]), how many can't be used
 * ([rejected]), and the room its new pictures take, bytes. Nothing of it counts until [LogoStore.commit].
 */
class LogoDraft(
    val index: LogoStore.Index,
    val added: Int,
    val replaced: Int,
    val same: Int,
    val missing: Int,
    val rejected: Int,
    val bytes: Long,
) {
    val changes: Boolean get() = added + replaced > 0
}

/**
 * What a phone sent ([LogoStore.sent]), looked into: a pack's zip or one picture. The pictures are read one at a time,
 * and checked; a pack's are put aside in [staged], each under the name of what's in it, so one that many share, or
 * that the TV has already, isn't kept twice. [shrink]: one larger than [KEPT_PX] as a PNG of that size; null when
 * Android can't read it.
 */
class LogoIntake(
    private val store: LogoStore,
    private val staged: File,
    private val turns: Turns,
    private val shrink: (data: ByteArray) -> ByteArray?,
) : Closeable {
    private val picture = Bytes()
    private val png = PngCheck()
    private var bytes = 0L

    /** All of a pack's pictures, [progress] told after each. */
    fun take(pack: LogoPack, progress: (done: Int, of: Int) -> Unit): LogoDraft {
        val now = store.read()
        val next = HashMap(now.pack)
        var missing = pack.manifest.missing
        var rejected = pack.manifest.rejected
        var added = 0
        var replaced = 0
        var same = 0
        val files = pack.manifest.files.entries.groupBy({ it.value }, { it.key })
        var done = 0
        for ((path, whose) in files) {
            turns.next()
            val e = pack.zip[pack.folder + path]
            val mark = if (e != null && sound(pack.zip, e)) keep() else null
            when {
                e == null -> missing += whose.size
                mark == null -> rejected += whose.size
                else -> for (w in whose) when (next.put(w.inPack, mark)) {
                    null -> added++
                    mark -> same++
                    else -> replaced++
                }
            }
            progress(++done, files.size)
        }
        if (added + replaced + same == 0) throw Refused("None of the pictures in that logo pack can be used.")
        return LogoDraft(LogoStore.Index(next, now.own), added, replaced, same, missing, rejected, bytes)
    }

    /** [e] is read; one bad file in a pack doesn't spoil the others. */
    private fun sound(zip: SafeZip, e: SafeZip.Entry): Boolean = try {
        zip.read(e, MOST_PICTURE, picture)
        true
    } catch (x: Refused) {
        false
    }

    /** The picture in [file] as it's to be kept ([LogoStore.keep]); [Refused] if it isn't one. */
    fun one(file: File): ByteArray {
        val n = file.length()
        if (n > MOST_PICTURE) throw Refused("That picture is too large. A logo can be ${MOST_PICTURE shr 20} MB at most.")
        val into = picture.room(n.toInt())
        file.inputStream().use { input ->
            var at = 0
            while (at < n) {
                val got = input.read(into, at, n.toInt() - at)
                if (got < 0) throw IOException("Cut off")
                at += got
            }
        }
        val size = png.size(picture.data, picture.size) ?: throw Refused(NO_PICTURE)
        return ready(size) ?: throw Refused(NO_PICTURE)
    }

    /** The name of the picture just read, which is there from now on; null when it isn't a sound one. */
    private fun keep(): String? {
        val name = nameOf(picture.data, picture.size)
        // One that's here was looked at when it came.
        if (store.picture(name).exists() || File(staged, name).exists()) return name
        val size = png.size(picture.data, picture.size) ?: return null
        val data = ready(size) ?: return null
        store.put(File(staged, name), data)
        bytes += data.size
        return name
    }

    /** The picture just read, as it's kept. */
    private fun ready(size: PngSize): ByteArray? {
        val data = picture.data.copyOf(picture.size)
        return if (maxOf(size.w, size.h) > KEPT_PX) shrink(data) else data
    }

    override fun close() = png.close()

    companion object {
        /** A picture's most, bytes. */
        const val MOST_PICTURE = 4 shl 20
        /**
         * No picture is kept larger than this either way, px: twice a game card's, and a little more than the banner's.
         * Made smaller once, as it comes, it takes less work each time it's read to be shown, and less room.
         */
        const val KEPT_PX = 224
        private const val NO_PICTURE = "That file isn't a picture FirePlayer can use as a logo. Choose a PNG."

        /** A picture's name: the start of the SHA-256 of its bytes. */
        fun nameOf(data: ByteArray, n: Int = data.size): String =
            BigInteger(1, MessageDigest.getInstance("SHA-256").apply { update(data, 0, n) }.digest().copyOf(16)).toString(16).padStart(32, '0')
    }
}

/**
 * A logo pack: a zip with a Logos folder in it ([folder]; however deep), its `index.json`, `competitions.json` and the
 * pictures they name. Whatever else is in the zip is never looked at.
 */
class LogoPack private constructor(val zip: SafeZip, val folder: String, val manifest: LogoManifest) : Closeable {

    override fun close() = zip.close()

    companion object {
        /** A pack's most, bytes. */
        const val MOST = 160L shl 20
        private const val INDEX = "index.json"
        private const val MOST_INDEX = 4 shl 20
        private const val MOST_COMPETITIONS = 256 shl 10

        /** Reads what [file] says it has; [Refused] when it isn't a pack. */
        fun open(file: File): LogoPack {
            val zip = SafeZip.open(file)
            try {
                val folders = zip.paths.filter { it == INDEX || it.endsWith("/$INDEX") }.map { it.removeSuffix(INDEX) }
                val named = folders.filter { it.trimEnd('/').substringAfterLast('/').equals("Logos", ignoreCase = true) }.ifEmpty { folders.filter { it.isEmpty() } }
                if (named.size > 1) throw Refused("That zip has more than one logo pack in it. Send them one at a time.")
                val folder = named.firstOrNull() ?: throw Refused("That zip isn't a logo pack: it has no Logos folder with an index.json.")
                val bytes = Bytes()
                val competitions = zip[folder + "competitions.json"]?.let {
                    zip.read(it, MOST_COMPETITIONS, bytes)
                    String(bytes.data, 0, bytes.size, Charsets.UTF_8)
                }
                zip.read(zip[folder + INDEX]!!, MOST_INDEX, bytes)
                val manifest = LogoManifest.read(bytes.data.inputStream(0, bytes.size).reader(), competitions)
                return LogoPack(zip, folder, manifest)
            } catch (e: Throwable) {
                zip.close()
                throw e
            }
        }

        /** Whether [file] begins as a zip does; anything else is taken for a picture. */
        fun isZip(file: File): Boolean = file.inputStream().use { s -> s.read() == 'P'.code && s.read() == 'K'.code }
    }
}
