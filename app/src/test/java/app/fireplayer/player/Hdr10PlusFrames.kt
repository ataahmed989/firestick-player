package app.fireplayer.player

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** HEVC access units with and without HDR10+, built bit by bit as ST 2094-40 lays them out, for the HDR10+ tests. */
internal object Hdr10PlusFrames {

    class Bits {
        val out = ByteArrayOutputStream()
        private var cur = 0
        private var n = 0
        fun put(value: Int, count: Int): Bits {
            for (i in count - 1 downTo 0) {
                cur = (cur shl 1) or ((value shr i) and 1)
                if (++n == 8) { out.write(cur); cur = 0; n = 0 }
            }
            return this
        }
        fun bytes(): ByteArray {
            while (n != 0) put(0, 1)
            return out.toByteArray()
        }
    }

    /** An HDR10+ message's T.35 payload. */
    fun payload(
        version: Int = 1,
        windows: Int = 1,
        target: Int = 400,
        peakTable: Boolean = false,
        maxscl: IntArray = intArrayOf(8123, 7000, 6500),
        average: Int = 951,
        percentiles: Int = 9,
        percentage: Int = 50,
        anchors: IntArray? = intArrayOf(102, 205, 307, 410, 512, 614, 717, 819, 922),
        saturation: Boolean = false,
        cut: Int = 0,
    ): ByteArray {
        val b = Bits()
        for (v in intArrayOf(0xB5, 0x00, 0x3C, 0x00, 0x01, 0x04)) b.put(v, 8)
        b.put(version, 8).put(windows, 2).put(target, 27).put(if (peakTable) 1 else 0, 1)
        for (v in maxscl) b.put(v, 17)
        b.put(average, 17).put(percentiles, 4)
        for (i in 0 until percentiles) b.put(percentage, 7).put(100 * (i + 1), 17)
        b.put(12, 10).put(0, 1)
        if (anchors == null) b.put(0, 1) else {
            b.put(1, 1).put(700, 12).put(900, 12).put(anchors.size, 4)
            for (a in anchors) b.put(a, 10)
        }
        b.put(if (saturation) 1 else 0, 1)
        if (saturation) b.put(20, 6)
        val all = b.bytes()
        return all.copyOf(all.size - cut)
    }

    fun escape(rbsp: ByteArray): ByteArray {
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

    fun nal(type: Int, body: ByteArray) = byteArrayOf(0, 0, 0, 1, (type shl 1).toByte(), 1) + body

    /** A frame: an HDR10+ prefix SEI when [plus] is given, picture data, then a Dolby Vision RPU (type 62) when [rpu]. */
    fun frame(plus: ByteArray?, rpu: Boolean = false): ByteBuffer {
        var au = nal(35, byteArrayOf(0x50))
        if (plus != null) au += nal(39, escape(byteArrayOf(4, plus.size.toByte()) + plus + byteArrayOf(0x80.toByte())))
        au += nal(1, byteArrayOf(0x42, 0x17, 0x55, 0x66))
        if (rpu) au += nal(62, byteArrayOf(0x19, 0x08, 0x09, 0x55))
        return ByteBuffer.wrap(au)
    }
}
