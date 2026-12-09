package app.fireplayer.player

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * The HDR experiment's test-only switch ([HybridSwitch]): which films it can touch, and what each mode does to a
 * Dolby Vision profile 8 + HDR10+ access unit as Media3 hands it to the HEVC decoder.
 */
class HybridSwitchTest {

    @Test
    fun onlyOneOrTwoSetFromAdbChangeAnything() {
        assertEquals(HybridSwitch.PASS, HybridSwitch.parse("1"))
        assertEquals(HybridSwitch.PASS_HIDDEN, HybridSwitch.parse(" 2\n"))
        for (v in listOf(null, "", "0", "3", "-1", "on", "2x", "12")) assertEquals("'$v'", HybridSwitch.OFF, HybridSwitch.parse(v))
    }

    @Test
    fun onlyProfile8WithAnHdr10BaseOnTheHevcDecoder() {
        val hdr10 = DvBaseLayer.SIGNAL_HDR10
        for (set in listOf(HybridSwitch.PASS, HybridSwitch.PASS_HIDDEN)) {
            assertEquals(set, HybridSwitch.modeFor(set, dvOnHevc = true, profile = 8, signal = hdr10))
            // Not given to the HEVC decoder as it is: a Dolby Vision decoder, or profile 7 played as its base layer.
            assertEquals(HybridSwitch.OFF, HybridSwitch.modeFor(set, dvOnHevc = false, profile = 8, signal = hdr10))
            for (profile in listOf(null, 4, 5, 7, 9, 10)) {
                assertEquals("profile $profile", HybridSwitch.OFF, HybridSwitch.modeFor(set, true, profile, hdr10))
            }
            // 8.2, 8.4, the Blu-ray signal and a base not known.
            for (signal in listOf(0, DvBaseLayer.SIGNAL_SDR, DvBaseLayer.SIGNAL_HLG, DvBaseLayer.SIGNAL_BLU_RAY, 3, 7)) {
                assertEquals("signal $signal", HybridSwitch.OFF, HybridSwitch.modeFor(set, true, 8, signal))
            }
        }
        assertEquals(HybridSwitch.OFF, HybridSwitch.modeFor(HybridSwitch.OFF, true, 8, hdr10))
        assertEquals(HybridSwitch.OFF, HybridSwitch.modeFor(7, true, 8, hdr10))
    }

    @Test
    fun hidingTheRpuLeavesHdr10PlusTheStaticMetadataAndThePictureAsTheyWere() {
        val sample = hybridUnit()
        val data = ByteBuffer.wrap(sample.copyOf())
        data.position(0).limit(sample.size)
        assertEquals(1, DvBaseLayer.hideDolbyVision(data))
        // Only the RPU's type byte changed, to 47; where the sample is read from and to stays.
        val out = data.array()
        assertEquals(1, sample.indices.count { sample[it] != out[it] })
        assertEquals(0x5E, out[rpuAt(sample)].toInt() and 0xFF)
        assertEquals(0, data.position())
        assertEquals(sample.size, data.limit())
        // The film's HDR10+ is still there for the decoder, and nothing hides it twice.
        assertEquals(1, Hdr10PlusMask.count(data))
        assertEquals(0, DvBaseLayer.hideDolbyVision(data))
    }

    @Test
    fun eachModeAsTheRendererRunsItOnAHybridFrame() {
        // As always (OFF): HDR10+ masked for the whole film, the RPU left in.
        val off = run(HybridSwitch.OFF)
        assertEquals(0, Hdr10PlusMask.count(ByteBuffer.wrap(off.second)))
        assertEquals(0x7C, off.second[rpuAt(hybridUnit())].toInt() and 0xFF)
        assertNotNull(off.first)
        assertEquals(Hdr10PlusWatch.HYBRID, off.third.kept)
        // PASS: HDR10+ goes to the decoder, the RPU left in.
        val pass = run(HybridSwitch.PASS)
        assertEquals(1, Hdr10PlusMask.count(ByteBuffer.wrap(pass.second)))
        assertEquals(0x7C, pass.second[rpuAt(hybridUnit())].toInt() and 0xFF)
        assertEquals(0, pass.third.kept)
        // PASS_HIDDEN: HDR10+ goes to the decoder, the RPU hidden.
        val hidden = run(HybridSwitch.PASS_HIDDEN)
        assertEquals(1, Hdr10PlusMask.count(ByteBuffer.wrap(hidden.second)))
        assertEquals(0x5E, hidden.second[rpuAt(hybridUnit())].toInt() and 0xFF)
        assertEquals(0, hidden.third.kept)
        // The film's own rules still hold with HDR10+ passed: a frame without it after frames with it masks the rest.
        val watch = Hdr10PlusWatch()
        for (frame in listOf(hybridUnit(), hybridUnit(withHdr10Plus = false))) {
            val data = ByteBuffer.wrap(frame)
            assertEquals(1, HybridSwitch.prepare(HybridSwitch.PASS_HIDDEN, data))
            watch.sample(data, Hdr10PlusWatch.PASS, HybridSwitch.masksAsHybrid(true, HybridSwitch.PASS_HIDDEN))
        }
        assertEquals(Hdr10PlusWatch.GAPS, watch.kept)
        // Not a hybrid on the HEVC decoder (a plain HEVC film, profile 7 as its base layer): never masked as one.
        assertEquals(false, HybridSwitch.masksAsHybrid(false, HybridSwitch.OFF))
    }

    @Test
    fun theCopysFactsStayTheFilesOwn() {
        // HDR10+ passed by the switch: the copy is still saved as a hybrid whose HDR10+ is held, as the file is.
        assertEquals(Hdr10PlusWatch.HYBRID, HybridSwitch.heldForCopy(HybridSwitch.PASS, found = true, kept = 0))
        assertEquals(Hdr10PlusWatch.HYBRID, HybridSwitch.heldForCopy(HybridSwitch.PASS_HIDDEN, found = true, kept = 0))
        // A reason of the film's own found meanwhile is kept as it is.
        assertEquals(Hdr10PlusWatch.GAPS, HybridSwitch.heldForCopy(HybridSwitch.PASS, found = true, kept = Hdr10PlusWatch.GAPS))
        // As always when the switch is off, and nothing for a film without HDR10+.
        assertEquals(0, HybridSwitch.heldForCopy(HybridSwitch.OFF, found = true, kept = 0))
        assertEquals(Hdr10PlusWatch.HYBRID, HybridSwitch.heldForCopy(HybridSwitch.OFF, found = true, kept = Hdr10PlusWatch.HYBRID))
        assertEquals(0, HybridSwitch.heldForCopy(HybridSwitch.PASS_HIDDEN, found = false, kept = 0))
    }

    /** One hybrid frame through the renderer's steps for [mode]: the watch's log line, the bytes the decoder gets, the watch. */
    private fun run(mode: Int): Triple<String?, ByteArray, Hdr10PlusWatch> {
        val watch = Hdr10PlusWatch()
        val data = ByteBuffer.wrap(hybridUnit())
        HybridSwitch.prepare(mode, data)
        val line = watch.sample(data, Hdr10PlusWatch.PASS, HybridSwitch.masksAsHybrid(true, mode))
        return Triple(line, data.array(), watch)
    }

    // A Dolby Vision profile 8 + HDR10+ access unit, Annex B: delimiter, parameter sets, prefix SEI (HDR10+, mastering
    // display, light levels), the picture, then the RPU after it, as such files carry them.

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private val start4 = bytes(0, 0, 0, 1)
    private fun nal(type: Int, payload: ByteArray) = start4 + bytes(type shl 1, 1) + payload

    private fun sized(value: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var left = value
        while (left >= 255) { out.write(0xFF); left -= 255 }
        out.write(left)
        return out.toByteArray()
    }

    private fun message(type: Int, payload: ByteArray) = sized(type) + sized(payload.size) + payload

    private fun escape(rbsp: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var zeros = 0
        for (b in rbsp) {
            val v = b.toInt() and 0xFF
            if (zeros >= 2 && v <= 3) { out.write(3); zeros = 0 }
            out.write(v)
            zeros = if (v == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    /** A well-formed HDR10+ message (ST 2094-40: one window, a 400-nit target, a curve), built bit by bit. */
    private val hdr10Plus: ByteArray = run {
        val out = ByteArrayOutputStream()
        var cur = 0
        var n = 0
        fun put(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                cur = (cur shl 1) or ((value shr i) and 1)
                if (++n == 8) { out.write(cur); cur = 0; n = 0 }
            }
        }
        for (v in intArrayOf(0xB5, 0x00, 0x3C, 0x00, 0x01, 0x04)) put(v, 8)
        put(1, 8); put(1, 2); put(400, 27); put(0, 1)
        for (v in intArrayOf(8123, 7000, 6500)) put(v, 17)
        put(951, 17); put(9, 4)
        for (i in 0 until 9) { put(50, 7); put(100 * (i + 1), 17) }
        put(12, 10); put(0, 1)
        put(1, 1); put(700, 12); put(900, 12); put(9, 4)
        for (a in intArrayOf(102, 205, 307, 410, 512, 614, 717, 819, 922)) put(a, 10)
        put(0, 1)
        while (n != 0) put(0, 1)
        message(4, out.toByteArray())
    }
    private val mastering = message(137, ByteArray(24) { (it * 11 + 3).toByte() })
    private val light = message(144, bytes(0x03, 0xE8, 0x01, 0x90))
    private val slice = bytes(0xAF, 0x12, 0x34, 0x00, 0x00, 0x03, 0x01, 0x99, 0x5A, 0x00, 0x00, 0x03, 0x00, 0x42)
    private val rpu = bytes(0x01, 0x08, 0x09, 0x00, 0x00, 0x03, 0x01, 0x7C, 0x01, 0x22, 0x80)

    private fun hybridUnit(withHdr10Plus: Boolean = true): ByteArray {
        val messages = (if (withHdr10Plus) hdr10Plus else ByteArray(0)) + mastering + light
        return nal(35, bytes(0x10)) + nal(32, bytes(0x0C, 0x01, 0xFF)) + nal(33, bytes(0x01, 0x60, 0x00, 0x00, 0x03, 0x00, 0xB0)) +
            nal(34, bytes(0xC1, 0x72)) + nal(39, escape(messages + bytes(0x80))) + nal(19, slice) + nal(62, rpu)
    }

    /** Where the RPU's header byte is: after the last start code. */
    private fun rpuAt(unit: ByteArray) = unit.size - rpu.size - 2
}
