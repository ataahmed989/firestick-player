package app.fireplayer.sports.logos

import app.fireplayer.sports.logos.Packs.Item
import app.fireplayer.ui.Refused
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SafeZipTest {

    private fun open(vararg items: Item) = SafeZip.open(Packs.file(Packs.zip(items.toList())))
    private fun SafeZip.text(path: String, most: Int = 1 shl 20): ByteArray = Bytes().let { read(this[path]!!, most, it); it.data.copyOf(it.size) }
    private fun refused(run: () -> Unit): String = assertThrows(Refused::class.java) { run() }.words

    private val words = ByteArray(5000) { (it % 251).toByte() }

    @Test fun readsPackedAndUnpackedFiles() {
        open(Item("a.txt", words), Item("folder/b.txt", words, stored = true), Item("empty", ByteArray(0))).use { z ->
            assertEquals(setOf("a.txt", "folder/b.txt", "empty"), z.paths)
            assertArrayEquals(words, z.text("a.txt"))
            assertArrayEquals(words, z.text("folder/b.txt"))
            assertEquals(0, z.text("empty").size)
            assertNull(z["c.txt"])
        }
    }

    @Test fun readsWhatOrdinaryToolsMake() {
        // Sizes after the file's bytes and a remark at the end, as Java's own zips have them.
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.setComment("made here")
            z.putNextEntry(ZipEntry("Logos/"))
            z.putNextEntry(ZipEntry("Logos/x.bin"))
            z.write(words)
        }
        SafeZip.open(Packs.file(out.toByteArray())).use { z ->
            assertEquals(setOf("Logos/x.bin"), z.paths)
            assertArrayEquals(words, z.text("Logos/x.bin"))
        }
        // A Windows tool's folders.
        open(Item("Logos\\marks\\a.png", words)).use { assertEquals(setOf("Logos/marks/a.png"), it.paths) }
    }

    @Test fun pathsStayInTheZip() {
        assertEquals("a/b", SafeZip.path("./a//b"))
        assertEquals("C:/a", SafeZip.path("C:\\a"))
        for (bad in listOf("../a", "a/../../b", "..\\a", "/a", "\\a", "a/..", "", ".", "/", "a\u0000b", "a\nb", "x".repeat(600))) assertNull(bad, SafeZip.path(bad))
        for (bad in listOf("../../data/x", "/etc/x", "Logos/../../x", "..\\x")) assertTrue(refused { open(Item("ok", words), Item(bad, words)) }.contains("unsafe"))
    }

    @Test fun linksAndTheSameFileTwiceAreRefused() {
        assertTrue(refused { open(Item("Logos/marks/a.png", "/data/data/x".toByteArray(), mode = 0xA1FF)) }.contains("links"))
        assertTrue(refused { open(Item("pipe", ByteArray(0), mode = 0x1180)) }.contains("links"))
        assertTrue(refused { open(Item("a/b.png", words), Item("a/b.png", words)) }.contains("unsafe"))
        assertTrue(refused { open(Item("a/b.png", words), Item("a//./b.png", words)) }.contains("unsafe"))
    }

    @Test fun aFileUnpacksToWhatTheListSaysAndNoMore() {
        val zeros = ByteArray(8 shl 20)
        // Said as large as it is: far more than it's packed.
        open(Item("bomb", zeros)).use { z -> assertTrue(refused { z.text("bomb", most = 16 shl 20) }.contains("too large")) }
        // Said smaller, or larger, than it is.
        open(Item("less", words, size = 100, crc = Packs.crc(words.copyOf(100)))).use { z -> assertTrue(refused { z.text("less") }.contains("damaged")) }
        open(Item("more", words, size = 5001)).use { z -> assertTrue(refused { z.text("more") }.contains("damaged")) }
        // More than the one asking takes.
        open(Item("a", words)).use { z -> assertTrue(refused { z.text("a", most = 4999) }.contains("too large")) }
    }

    @Test fun damagedLockedAndUnknownKinds() {
        open(Item("sum", words, crc = 1)).use { z -> assertTrue(refused { z.text("sum") }.contains("damaged")) }
        open(Item("torn", words, packed = Packs.deflated(words, raw = true).let { it.copyOf(it.size / 2) })).use { z -> assertTrue(refused { z.text("torn") }.contains("damaged")) }
        open(Item("noise", words, packed = ByteArray(300) { 0x55 })).use { z -> assertTrue(refused { z.text("noise") }.contains("damaged")) }
        open(Item("locked", words, flags = 1)).use { z -> assertTrue(refused { z.text("locked") }.contains("password")) }
        open(Item("odd", words, method = 12)).use { z -> assertTrue(refused { z.text("odd") }.contains("kind")) }
        // The list and the file itself name different things.
        open(Item("one", words, local = "two")).use { z -> assertTrue(refused { z.text("one") }.contains("damaged")) }
    }

    @Test fun whatIsNoZipAtAll() {
        assertTrue(refused { SafeZip.open(Packs.file(ByteArray(0))) }.contains("isn't a zip"))
        assertTrue(refused { SafeZip.open(Packs.file(words)) }.contains("isn't a zip"))
        val whole = Packs.zip(listOf(Item("a", words), Item("b", words)))
        // Cut off anywhere, or with something put before it, it's never read as if it were whole.
        for (n in listOf(1, 21, 22, 100, whole.size / 2, whole.size - 1)) refused { SafeZip.open(Packs.file(whole.copyOf(whole.size - n))) }
        refused { SafeZip.open(Packs.file(byteArrayOf(1) + whole)) }
        assertTrue(refused { SafeZip.open(Packs.file(Packs.zip(List(SafeZip.MOST_FILES + 1) { Item("f$it", ByteArray(0)) }))) }.contains("too many"))
    }

    @Test fun manyFilesOneAfterAnother() {
        val items = List(300) { i -> Item("f$i", ByteArray(i * 37) { (it * i).toByte() }, stored = i % 3 == 0) }
        SafeZip.open(Packs.file(Packs.zip(items, comment = "PK"))).use { z ->
            val b = Bytes()
            for (it in items.shuffled(java.util.Random(4))) {
                z.read(z[it.name]!!, 1 shl 20, b)
                assertArrayEquals(it.data, b.data.copyOf(b.size))
            }
        }
    }
}
