package app.fireplayer.sports.logos

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Why something from the phone isn't taken: [words] for the viewer. */
class Refused(val words: String) : IOException(words)

/** Room for one thing read after another, as large as the largest of them; [size]: how much of it is the last one's. */
class Bytes {
    var data = ByteArray(128 * 1024)
        private set
    var size = 0
        private set

    fun room(n: Int): ByteArray {
        if (data.size < n) data = ByteArray(n)
        size = n
        return data
    }
}

/**
 * A zip nobody vouches for: its list of files is read once, within limits, then the files asked for, one at a time and
 * each checked against the list. A path in it is only what a file is called in there, never a place on the TV. One that
 * no ordinary tool makes (a link, a path that leads out of it, the same file twice) is [Refused] whole.
 */
class SafeZip private constructor(private val file: RandomAccessFile, private val end: Long, private val files: Map<String, Entry>) : Closeable {

    class Entry internal constructor(
        val path: String,
        val size: Long,
        internal val packed: Long,
        internal val at: Long,
        internal val method: Int,
        internal val locked: Boolean,
        internal val crc: Long,
        internal val name: ByteArray,
    )

    val paths: Set<String> get() = files.keys

    operator fun get(path: String): Entry? = files[path]

    private val inflater = Inflater(true)
    private val piece = ByteArray(16 * 1024)

    /** [e]'s bytes into [into]; [Refused] when they aren't what the list says, or more than [most]. */
    fun read(e: Entry, most: Int, into: Bytes) {
        if (e.locked) throw Refused("That zip is locked with a password.")
        if (e.method != STORED && e.method != DEFLATED) throw Refused(KIND)
        if (e.size > most || e.size > SMALL + e.packed * MOST_RATIO) throw Refused("A file in that zip is too large.")
        val n = e.size.toInt()
        val out = into.room(n)
        file.seek(dataOf(e))
        if (e.method == STORED) {
            if (e.packed != e.size) throw damaged()
            file.readFully(out, 0, n)
        } else {
            unpack(e, out, n)
        }
        if (CRC32().apply { update(out, 0, n) }.value != e.crc) throw damaged()
    }

    /** Where [e]'s bytes begin: after its own heading, which must name the same file. */
    private fun dataOf(e: Entry): Long {
        val head = ByteArray(LOCAL + e.name.size)
        if (e.at + head.size > end) throw damaged()
        file.seek(e.at)
        file.readFully(head)
        val same = head.u32(0) == LOCAL_SIGN && head.u16(26) == e.name.size && e.name.indices.all { head[LOCAL + it] == e.name[it] }
        val start = e.at + head.size + head.u16(28)
        if (!same || start + e.packed > end) throw damaged()
        return start
    }

    private fun unpack(e: Entry, out: ByteArray, size: Int) {
        inflater.reset()
        inflater.setInput(piece, 0, 0)
        val over = ByteArray(1)
        var left = e.packed
        var n = 0
        try {
            while (!inflater.finished()) {
                // Past what the list says there's only the end to come.
                val got = if (n < size) inflater.inflate(out, n, size - n) else inflater.inflate(over)
                if (inflater.needsDictionary() || (got > 0 && n == size)) throw damaged()
                n += got
                if (got > 0 || inflater.finished()) continue
                val k = if (left == 0L) -1 else file.read(piece, 0, minOf(left, piece.size.toLong()).toInt())
                if (k <= 0) throw damaged()
                left -= k
                inflater.setInput(piece, 0, k)
            }
        } catch (x: DataFormatException) {
            throw damaged()
        }
        if (n != size) throw damaged()
    }

    override fun close() {
        inflater.end()
        file.close()
    }

    companion object {
        /** The most files a zip may list, and the most bytes that list may take. */
        const val MOST_FILES = 10_000
        private const val MOST_LIST = 4L shl 20
        /** How much larger than it's packed a file may be, past the first [SMALL] bytes. */
        const val MOST_RATIO = 100L
        const val SMALL = 64L shl 10

        private const val STORED = 0
        private const val DEFLATED = 8
        private const val LOCAL = 30
        private const val LOCAL_SIGN = 0x04034b50L
        private const val LISTED = 46
        private const val LISTED_SIGN = 0x02014b50L
        private const val END = 22
        private const val END_SIGN = 0x06054b50L
        private const val ALL16 = 0xFFFF
        private const val ALL32 = 0xFFFFFFFFL
        /** The systems whose lists say what kind of thing a file is: a plain one, a folder, a link. */
        private val UNIX = setOf(3, 19)

        private const val NONE = "That file isn't a zip FirePlayer can read."
        private const val KIND = "That zip is of a kind FirePlayer can't read. Make it again with your phone's or computer's own Compress."
        private const val UNSAFE = "That zip has links or unsafe file names in it. Nothing was taken from it."

        private fun damaged() = Refused("That zip is damaged. Send it again.")

        private fun ByteArray.u16(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
        private fun ByteArray.u32(at: Int): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

        /**
         * [name] as a path in a zip, its folders divided by "/" whatever the tool that made it wrote; null for one that
         * doesn't stay in it.
         */
        fun path(name: String): String? {
            val p = name.replace('\\', '/')
            if (p.length > 512 || p.startsWith("/") || p.any { it < ' ' }) return null
            val parts = p.split('/').filter { it.isNotEmpty() && it != "." }
            return if (parts.isEmpty() || ".." in parts) null else parts.joinToString("/")
        }

        fun open(from: File): SafeZip {
            val f = RandomAccessFile(from, "r")
            try {
                return list(f)
            } catch (e: Throwable) {
                f.close()
                throw e
            }
        }

        private fun list(f: RandomAccessFile): SafeZip {
            val length = f.length()
            if (length < END) throw Refused(NONE)
            // The list is found from the zip's end, which may have a remark after it.
            val tail = ByteArray(minOf(length, END + 0xFFFFL).toInt())
            f.seek(length - tail.size)
            f.readFully(tail)
            var i = tail.size - END
            while (i >= 0 && (tail.u32(i) != END_SIGN || i + END + tail.u16(i + 20) != tail.size)) i--
            if (i < 0) throw Refused(NONE)
            val count = tail.u16(i + 10)
            val bytes = tail.u32(i + 12)
            val at = tail.u32(i + 16)
            if (count == ALL16 || bytes == ALL32 || at == ALL32 || tail.u16(i + 4) != 0 || tail.u16(i + 8) != count) throw Refused(KIND)
            if (count > MOST_FILES || bytes > MOST_LIST) throw Refused("That zip has too many files in it.")
            if (at + bytes != length - tail.size + i) throw damaged()

            val list = ByteArray(bytes.toInt())
            f.seek(at)
            f.readFully(list)
            val files = LinkedHashMap<String, Entry>(count * 2)
            var p = 0
            repeat(count) {
                if (p + LISTED > list.size || list.u32(p) != LISTED_SIGN) throw damaged()
                val named = list.u16(p + 28)
                val next = p + LISTED + named + list.u16(p + 30) + list.u16(p + 32)
                if (next > list.size) throw damaged()
                val name = list.copyOfRange(p + LISTED, p + LISTED + named)
                val words = String(name, Charsets.UTF_8)
                val path = path(words) ?: throw Refused(UNSAFE)
                val what = if (list.u16(p + 4) shr 8 in UNIX) list.u16(p + 40) and 0xF000 else 0
                val folder = words.endsWith("/") || words.endsWith("\\") || what == 0x4000
                if (what != 0 && what != 0x8000 && what != 0x4000) throw Refused(UNSAFE)
                val packed = list.u32(p + 20)
                val size = list.u32(p + 24)
                val start = list.u32(p + 42)
                if (packed == ALL32 || size == ALL32 || start == ALL32) throw Refused(KIND)
                if (start + LOCAL + packed > at) throw damaged()
                if (!folder) {
                    val e = Entry(path, size, packed, start, list.u16(p + 10), list.u16(p + 8) and 1 != 0, list.u32(p + 16), name)
                    if (files.put(path, e) != null) throw Refused(UNSAFE)
                }
                p = next
            }
            return SafeZip(f, at, files)
        }
    }
}
