package app.fireplayer.ui

import app.fireplayer.shell.RailShape
import app.fireplayer.shell.WallpaperFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs
import kotlin.math.pow

/**
 * The classic look's background (Design 9): one dark charcoal, the owner's concept art's, darker than the classic rail
 * and the classic buttons over it, and the colour the classic banner's picture eases into.
 */
class ClassicBackgroundTest {

    private fun file(path: String): File = listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.isFile }

    /** A colour's relative luminance (sRGB, linearised). */
    private fun luma(rgb: Int): Double {
        fun lin(c: Int): Double = (c / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(rgb shr 16 and 0xFF) + 0.7152 * lin(rgb shr 8 and 0xFF) + 0.0722 * lin(rgb and 0xFF)
    }

    /** [argb] over the opaque [under]. */
    private fun over(argb: Int, under: Int): Int {
        val a = (argb ushr 24) / 255f
        fun ch(s: Int) = ((argb shr s and 0xFF) * a + (under shr s and 0xFF) * (1 - a)).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun colorsXml(name: String): Int {
        val m = Regex("<color name=\"$name\">#([0-9A-Fa-f]{8})</color>").find(file("res/values/colors.xml").readText())
        return m!!.groupValues[1].toLong(16).toInt()
    }

    /** An 8-bit RGB PNG's width, height and pixels (RGB), unfiltered (no image library on the tests' class path). */
    private fun readRgbPng(f: File): Triple<Int, Int, IntArray> {
        val input = DataInputStream(f.inputStream().buffered())
        input.skipBytes(8)
        var w = 0
        var h = 0
        val data = ByteArrayOutputStream()
        while (true) {
            val len = input.readInt()
            val type = String(ByteArray(4).also { input.readFully(it) }, Charsets.US_ASCII)
            val body = ByteArray(len).also { input.readFully(it) }
            input.skipBytes(4)
            when (type) {
                "IHDR" -> {
                    w = java.nio.ByteBuffer.wrap(body, 0, 4).int
                    h = java.nio.ByteBuffer.wrap(body, 4, 4).int
                    assertEquals("8-bit", 8, body[8].toInt())
                    assertEquals("RGB", 2, body[9].toInt())
                    assertEquals("not interlaced", 0, body[12].toInt())
                }
                "IDAT" -> data.write(body)
                "IEND" -> break
            }
        }
        val raw = InflaterInputStream(data.toByteArray().inputStream()).readBytes()
        val stride = w * 3
        val out = IntArray(w * h)
        var prev = IntArray(stride)
        for (y in 0 until h) {
            val filter = raw[y * (stride + 1)].toInt()
            val row = IntArray(stride)
            for (i in 0 until stride) {
                val x = raw[y * (stride + 1) + 1 + i].toInt() and 0xFF
                val a = if (i >= 3) row[i - 3] else 0
                val b = prev[i]
                val c = if (i >= 3) prev[i - 3] else 0
                row[i] = when (filter) {
                    0 -> x
                    1 -> x + a
                    2 -> x + b
                    3 -> x + (a + b) / 2
                    else -> {
                        val p = a + b - c
                        val pa = abs(p - a)
                        val pb = abs(p - b)
                        val pc = abs(p - c)
                        x + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                    }
                } and 0xFF
            }
            for (px in 0 until w) out[y * w + px] = (row[px * 3] shl 16) or (row[px * 3 + 1] shl 8) or row[px * 3 + 2]
            prev = row
        }
        return Triple(w, h, out)
    }

    @Test
    fun theClassicWallpaperIsOneFlatCharcoalAtTheScreensSize() {
        val (w, h, px) = readRgbPng(file("res/drawable-nodpi/wallpaper_classic.png"))
        assertEquals(1920, w)
        assertEquals(1080, h)
        assertTrue(px.all { it == GlassStyle.CLASSIC_BG })
        // The screen's own size: used as decoded, no second full-screen copy (the old picture was scaled into one).
        assertTrue(WallpaperFit.asDecoded(w, h, argb = true, w = 1920, h = 1080))
    }

    @Test
    fun itIsTheConceptsCharcoalDarkerThanTheClassicRailAndButtons() {
        val bg = GlassStyle.CLASSIC_BG
        // The concept art's background, measured beside its rail in two of its pictures: within 2 of each.
        for (concept in listOf(0x090C13, 0x080B10)) {
            for (s in listOf(16, 8, 0)) assertTrue("${Integer.toHexString(concept)}", abs((bg shr s and 0xFF) - (concept shr s and 0xFF)) <= 2)
        }
        val rail = RailShape.CLASSIC_FILL and 0xFFFFFF
        val button = over(colorsXml("matte_fill"), bg)
        assertTrue(luma(bg) < luma(rail))
        assertTrue(luma(bg) < luma(button))
        // A step up, not a light rail: no lighter than the old background's average (#0E141B), which it was darker than.
        assertTrue(luma(rail) < luma(0x0E141B))
        // The classic banner's backing and its picture's eased edge are the background itself, so they meet it unseen.
        assertEquals(bg or 0xFF000000.toInt(), GlassStyle.CLASSIC_SOLID)
    }

    @Test
    fun theClassicMatteIsTheRailsOwnFillSolid() {
        // The classic look's matte controls (the banner's buttons and pods, the clock, Recent channels, Search's
        // buttons) are the collapsed rail's fill, solid, as Glass's show the rail's glass: no picture through them.
        assertEquals(RailShape.CLASSIC_FILL, colorsXml("matte_solid"))
        assertEquals(0xFF, colorsXml("matte_solid") ushr 24)
    }

    @Test
    fun theMatteControlsRestOnItAndKeepTheirFocusAndOutline() {
        // The pills (the banner's Watch now and Details, Search's kinds), the round bin and Recent channels' window: at
        // rest the solid matte with the outline each had; focused the same focus look as every page button.
        for ((name, focus) in listOf("bg_pill_matte_solid" to "@drawable/focus_pill", "bg_circle_matte_solid" to "@drawable/focus_circle")) {
            val xml = file("res/drawable/$name.xml").readText()
            assertTrue(name, xml.contains("android:state_focused=\"true\" android:drawable=\"$focus\""))
            assertTrue(name, xml.contains("<solid android:color=\"@color/matte_solid\" />"))
            assertTrue(name, xml.contains("<stroke android:width=\"0.5dp\" android:color=\"@color/matte_rim\" />"))
        }
        val panel = file("res/drawable/bg_panel_matte.xml").readText()
        assertTrue(panel.contains("<solid android:color=\"@color/matte_solid\" />"))
        assertTrue(panel.contains("<stroke android:width=\"1dp\" android:color=\"@color/panel_stroke\" />"))
        assertTrue(panel.contains("<corners android:radius=\"@dimen/radius_panel\" />"))
    }
}
