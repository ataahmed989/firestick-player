package app.fireplayer.subs

import kotlin.math.max
import kotlin.math.min

/**
 * A picture subtitle waiting to be read: only what is drawn of it, and of that only how bright it is. Up to thirty wait at
 * a time, so what reading needs ([page], [ink]) is made when it is its turn. Plain Kotlin, so tests run it without a device.
 */
internal class WordPicture private constructor(
    /** How high the whole screen it was made for is, in its dots. */
    val screen: Int,
    private val width: Int,
    private val height: Int,
    /** Something is drawn from here on, so wide and so high. */
    val left: Int,
    val top: Int,
    private val wide: Int,
    private val high: Int,
    /** Brightness by opacity, row by row: 255 for white letters, 0 for their dark edge and where nothing is. */
    private val light: ByteArray,
    /** A bit for each of them, the first the lowest of its byte: whether it hides what is behind it. */
    private val solid: ByteArray,
) {
    // The brightest of it.
    private val most = light.maxOfOrNull { it.toInt() and 0xFF } ?: 0

    /** So much room it takes while it waits. */
    val bytes: Int get() = light.size + solid.size

    /** What text recognition is given. [scale]: so many of the picture's dots are one of this. */
    class Page(val nv21: ByteArray, val width: Int, val height: Int, val scale: Double)

    /**
     * Dark letters on white, the way text recognition reads best: bright letters become dark, and their dark outline and
     * the see-through background both become white. Two-line Blu-ray pictures are halved, which still leaves letters about
     * 30 pixels tall and makes reading four times quicker; tiny ones are doubled. [dark]: the letters are the dark part.
     */
    fun page(dark: Boolean = false): Page {
        val halve = height > LARGE_HEIGHT
        val double = height < SMALL_HEIGHT
        val sw = if (halve) width / 2 else if (double) width * 2 else width
        val sh = if (halve) height / 2 else if (double) height * 2 else height
        val outW = (sw + 2 * PAD + 1) and 1.inv()
        val outH = (sh + 2 * PAD + 1) and 1.inv()
        // NV21: a grey plane, then colour at half resolution (left neutral).
        val nv21 = ByteArray(outW * outH * 3 / 2)
        java.util.Arrays.fill(nv21, 0, outW * outH, 0xFF.toByte())
        java.util.Arrays.fill(nv21, outW * outH, nv21.size, 0x80.toByte())
        fun small(at: Int) = if (halve) at / 2 else if (double) at * 2 else at
        for (y in small(top) until min(small(top + high + 1), sh)) {
            val row = (PAD + y) * outW + PAD
            for (x in small(left) until min(small(left + wide + 1), sw)) {
                nv21[row + x] = when {
                    halve -> (1020 - at(2 * x, 2 * y, dark) - at(2 * x + 1, 2 * y, dark) - at(2 * x, 2 * y + 1, dark) - at(2 * x + 1, 2 * y + 1, dark)) / 4
                    double -> 255 - at(x / 2, y / 2, dark)
                    else -> 255 - at(x, y, dark)
                }.toByte()
            }
        }
        return Page(nv21, outW, outH, if (halve) 2.0 else if (double) .5 else 1.0)
    }

    /** How strongly it is drawn at a dot of the picture. */
    private fun at(x: Int, y: Int, dark: Boolean): Int {
        val column = x - left
        val row = y - top
        if (column < 0 || row < 0 || column >= wide || row >= high) return 0
        return strong(row * wide + column, dark)
    }

    private fun strong(i: Int, dark: Boolean): Int {
        val bright = light[i].toInt() and 0xFF
        return if (!dark) bright else if (isSolid(i)) 255 - bright else 0
    }

    private fun isSolid(i: Int) = (solid[i shr 3].toInt() shr (i and 7)) and 1 == 1

    /**
     * The same for looking at each letter's shape: as many dots as were drawn, and 255 where the letters are, whatever
     * their colour; one that is just coming on is as easy to read as it will be. Null when there is nothing to see.
     */
    fun ink(dark: Boolean = false): Ink? {
        if (!dark) {
            // Blue is hardly brighter than its black edge; without an edge, it is only about to come on.
            if (most <= UNSEEN && (most < 8 || light.indices.none { isSolid(it) })) return null
            if (most >= 250) return Ink(light, wide, high)
            return Ink(ByteArray(light.size) { min((light[it].toInt() and 0xFF) * 255 / most, 255).toByte() }, wide, high)
        }
        var strongest = 0
        for (i in light.indices) strongest = max(strongest, strong(i, true))
        if (strongest <= UNSEEN) return null
        return Ink(ByteArray(light.size) { min(strong(it, true) * 255 / strongest, 255).toByte() }, wide, high)
    }

    companion object {
        // Blu-ray pictures of two lines are about 140 pixels tall, DVD ones about 80.
        private const val LARGE_HEIGHT = 120
        private const val SMALL_HEIGHT = 50
        const val PAD = 16

        // Nothing brighter than this is seen.
        private const val UNSEEN = 31

        /** Nothing at all. */
        val EMPTY = WordPicture(1080, 0, 0, 0, 0, 0, 0, ByteArray(0), ByteArray(0))

        /** [pixels]: ARGB, row by row; they are used up. [screen]: how high the whole screen it was made for is, in its dots. */
        fun of(pixels: IntArray, width: Int, height: Int, screen: Int): WordPicture {
            var left = width
            var top = height
            var right = 0
            var foot = 0
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val p = pixels[y * width + x]
                    val a = p ushr 24
                    val bright = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
                    val drawn = bright * a / 255 or if (a >= 128) SOLID else 0
                    pixels[y * width + x] = drawn
                    if (drawn == 0) continue
                    left = min(left, x)
                    top = min(top, y)
                    right = max(right, x + 1)
                    foot = max(foot, y + 1)
                }
            }
            if (right == 0) return WordPicture(screen, width, height, 0, 0, 0, 0, ByteArray(0), ByteArray(0))
            val wide = right - left
            val high = foot - top
            val light = ByteArray(wide * high)
            val solid = ByteArray((wide * high + 7) / 8)
            for (y in 0 until high) {
                for (x in 0 until wide) {
                    val drawn = pixels[(top + y) * width + left + x]
                    val i = y * wide + x
                    light[i] = drawn.toByte()
                    if (drawn >= SOLID) solid[i shr 3] = (solid[i shr 3].toInt() or (1 shl (i and 7))).toByte()
                }
            }
            return WordPicture(screen, width, height, left, top, wide, high, light, solid)
        }

        private const val SOLID = 256
    }
}
