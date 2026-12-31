package app.fireplayer.sports.logos

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Made-up pictures and packs for the logo tests: no real logo is in them. */
object Packs {

    fun folder(): File = Files.createTempDirectory("logos").toFile().apply { deleteOnExit() }

    fun deflated(data: ByteArray, raw: Boolean = false): ByteArray {
        val d = Deflater(Deflater.DEFAULT_COMPRESSION, raw)
        d.setInput(data)
        d.finish()
        val out = ByteArrayOutputStream()
        val b = ByteArray(8192)
        while (!d.finished()) out.write(b, 0, d.deflate(b))
        d.end()
        return out.toByteArray()
    }

    fun crc(vararg parts: ByteArray): Long = CRC32().apply { parts.forEach { update(it) } }.value

    private fun ByteArrayOutputStream.big(v: Int) = repeat(4) { write(v ushr (24 - 8 * it)) }
    private fun ByteArrayOutputStream.u16(v: Int) = repeat(2) { write(v ushr (8 * it)) }
    private fun ByteArrayOutputStream.u32(v: Long) = repeat(4) { write((v ushr (8 * it)).toInt()) }

    val SIGN = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun part(type: String, data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        big(data.size)
        write(type.toByteArray())
        write(data)
        big(crc(type.toByteArray(), data).toInt())
    }.toByteArray()

    fun head(w: Int, h: Int, depth: Int = 8, color: Int = 6, laced: Int = 0): ByteArray = part("IHDR", ByteArrayOutputStream().apply {
        big(w); big(h); write(depth); write(color); write(0); write(0); write(laced)
    }.toByteArray())

    /** A [w] x [h] picture whose rows are filled from [seed], so that two seeds are two pictures. */
    fun png(w: Int, h: Int, seed: Int = 1, rowBytes: Int = w * 4, rows: Int = h): ByteArray {
        val raw = ByteArray(rows * (rowBytes + 1)) { i -> if (i % (rowBytes + 1) == 0) 0 else ((i / 40 + seed) * 7).toByte() }
        return SIGN + head(w, h) + part("IDAT", deflated(raw)) + part("IEND", ByteArray(0))
    }

    /** A file as a zip lists it; the odd ones say something else than what they are. */
    class Item(
        val name: String,
        val data: ByteArray,
        val stored: Boolean = false,
        val mode: Int = 0x81A4,
        val size: Long = data.size.toLong(),
        val crc: Long = crc(data),
        val flags: Int = 0,
        val method: Int = if (stored) 0 else 8,
        val local: String = name,
        val packed: ByteArray = if (stored) data else deflated(data, raw = true),
    )

    fun zip(items: List<Item>, comment: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        val list = ByteArrayOutputStream()
        for (it in items) {
            val at = out.size().toLong()
            val local = it.local.toByteArray()
            out.u32(0x04034b50); out.u16(20); out.u16(it.flags); out.u16(it.method); out.u32(0)
            out.u32(it.crc); out.u32(it.packed.size.toLong()); out.u32(it.size); out.u16(local.size); out.u16(0)
            out.write(local); out.write(it.packed)
            val name = it.name.toByteArray()
            list.u32(0x02014b50); list.u16((3 shl 8) or 20); list.u16(20); list.u16(it.flags); list.u16(it.method); list.u32(0)
            list.u32(it.crc); list.u32(it.packed.size.toLong()); list.u32(it.size); list.u16(name.size); list.u16(0); list.u16(0)
            list.u16(0); list.u16(0); list.u32(it.mode.toLong() shl 16); list.u32(at); list.write(name)
        }
        val at = out.size().toLong()
        out.write(list.toByteArray())
        out.u32(0x06054b50); out.u16(0); out.u16(0); out.u16(items.size); out.u16(items.size)
        out.u32(list.size().toLong()); out.u32(at); out.u16(comment.length); out.write(comment.toByteArray())
        return out.toByteArray()
    }

    fun file(data: ByteArray): File = File.createTempFile("pack", null).apply { deleteOnExit(); writeBytes(data) }

    /** An index naming [logos]: "epl/359" to a file ("" for none). */
    fun index(vararg logos: Pair<String, String>): String =
        logos.groupBy { it.first.substringBefore('/') }.entries.joinToString(",", "{", "}") { (league, of) ->
            "\"$league\":" + of.joinToString(",", "{", "}") { (key, file) ->
                val id = key.substringAfter('/')
                """"$id":{"league":"$league","id":"$id","name":"Same Name","file":"$file","plate":"charcoal","source":"https://example.com/$id.png","fallback":"SN"}"""
            }
        }

    /** A pack of [pictures] (by file) whose index names [logos], its index last as in the real ones. */
    fun pack(pictures: Map<String, ByteArray>, vararg logos: Pair<String, String>, folder: String = "Logos/", more: List<Item> = emptyList()): File =
        file(zip(pictures.map { Item(folder + it.key, it.value) } + more + Item(folder + "index.json", index(*logos).toByteArray())))
}
