package app.fireplayer.subs

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Knows letters and signs by their shape, each by itself: a small net, taught with many fonts. No words, no language.
 * What it was taught is res/raw/letters.bin, the same file as the original has; the app never teaches it itself.
 *
 * Plain Kotlin, so tests run it as it is. Not thread safe: the one thread that reads pictures uses it.
 */
internal class LetterSense(file: InputStream) {

    /** What is left free before and after each inside a word, in most fonts, as part of a capital's height. */
    val before: FloatArray
    val after: FloatArray

    /** How high over the line the top of each is in most fonts, and its foot, and how wide it is. */
    val top: FloatArray
    val foot: FloatArray
    val width: FloatArray

    /** How many numbers [look] fills in. */
    val inner: Int

    // Each stands by what it is multiplied with, so that everything a letter leaves empty (more than half of it) costs nothing.
    private val shapes: FloatArray
    private val places: FloatArray
    private val last: FloatArray
    private val off: FloatArray
    private val lastOff: FloatArray
    private val woken: FloatArray

    init {
        val data = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        inner = data.int
        if (data.int != SHAPE + PLACE || data.int != KINDS) throw IOException("letters taught with something else")
        // A number of a byte each, and for every row of them what one stands for.
        fun row(into: FloatArray, from: Int, step: Int, many: Int) {
            val one = data.float
            for (i in 0 until many) into[from + i * step] = data.get() * one
        }
        shapes = FloatArray(SHAPE * inner)
        places = FloatArray(PLACE * inner)
        last = FloatArray(inner * KINDS)
        for (i in 0 until inner) {
            row(shapes, i, inner, SHAPE)
            row(places, i, inner, PLACE)
        }
        for (kind in 0 until KINDS) row(last, kind, KINDS, inner)
        fun row(many: Int) = FloatArray(many).also { row(it, 0, 1, many) }
        off = row(inner)
        lastOff = row(KINDS)
        before = row(KINDS)
        after = row(KINDS)
        top = row(KINDS)
        foot = row(KINDS)
        width = row(KINDS)
        woken = FloatArray(inner)
    }

    /** The part of the work that only takes the shape ([shaped]), for [say]. */
    fun look(shape: FloatArray, seen: FloatArray) {
        System.arraycopy(off, 0, seen, 0, inner)
        for (i in 0 until SHAPE) if (shape[i] != 0f) add(shapes, i * inner, shape[i], seen, inner)
    }

    /** How likely it is each of [KNOWN], all together one. [place]: from [placed]. */
    fun say(seen: FloatArray, place: FloatArray, chances: FloatArray) {
        System.arraycopy(seen, 0, woken, 0, inner)
        for (i in 0 until PLACE) if (place[i] > NOTHING) add(places, i * inner, place[i], woken, inner)
        System.arraycopy(lastOff, 0, chances, 0, KINDS)
        for (i in 0 until inner) if (woken[i] > 0) add(last, i * KINDS, woken[i], chances, KINDS)
        var most = chances[0]
        for (i in 1 until KINDS) most = max(most, chances[i])
        var sum = 0f
        for (i in 0 until KINDS) {
            val c = exp(chances[i] - most)
            chances[i] = c
            sum += c
        }
        for (i in 0 until KINDS) chances[i] /= sum
    }

    /** Adds [many] numbers of [of] from [from] on, [times] each, to those of [to]: nearly all the work there is. */
    private fun add(of: FloatArray, from: Int, times: Float, to: FloatArray, many: Int) {
        for (i in 0 until many) to[i] += of[from + i] * times
    }

    companion object {
        /** All it knows. The last is none of them: letters that touch, or half of one. */
        const val KNOWN = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789.,'‘’-–—!?:;()[]/&%\$£€¥#*+=@°©®<>«»¿¡♪♫" +
            "ÀÁÂÃÄÅÆÇÈÉÊËÌÍÎÏÑÒÓÔÕÖØÙÚÛÜÝŒßàáâãäåæçèéêëìíîïñòóôõöøùúûüýÿœ~_\\{}•™½¼¾¢§×÷±ªº²³·♥\u0000"
        const val KINDS = 183
        private const val WIDE = 16
        private const val HIGH = 24
        const val SHAPE = WIDE * HIGH

        // Where it stands and how large it is, each told by how near it is to these: heights over the line the words
        // stand on, and widths, as parts of a capital's height.
        private val TOPS = floatArrayOf(-.05f, .08f, .2f, .35f, .5f, .6f, .68f, .76f, .85f, .94f, 1f, 1.06f, 1.16f, 1.3f, 1.5f)
        private val FEET = floatArrayOf(-.45f, -.3f, -.2f, -.1f, 0f, .08f, .2f, .35f, .5f, .65f, .8f)
        private val WIDTHS = floatArrayOf(.05f, .1f, .16f, .24f, .34f, .46f, .6f, .76f, .95f, 1.2f, 1.5f, 1.9f)
        const val PLACE = 15 + 11 + 12

        // So far from a mark that it doesn't count.
        private const val NOTHING = 1e-7f

        // Those written with nothing but what it knows.
        private val LANGUAGES = setOf("en", "fr", "de", "es", "it", "pt", "nl", "sv", "no", "nb", "nn", "da", "fi", "id", "ms")

        /** Whether it knows all letters of a language ("en"). */
        fun knows(language: String): Boolean = language in LANGUAGES

        /** Fills in what stands where. [top], [foot]: over the line the words stand on, as parts of a capital's height, as is [wide]. */
        fun placed(top: Float, foot: Float, wide: Float, into: FloatArray) {
            near(top, TOPS, into, 0)
            near(foot, FEET, into, TOPS.size)
            near(wide, WIDTHS, into, TOPS.size + FEET.size)
        }

        private fun near(value: Float, marks: FloatArray, into: FloatArray, from: Int) {
            val end = marks.size - 1
            for (i in 0..end) {
                val step = when (i) {
                    0 -> marks[1] - marks[0]
                    end -> marks[i] - marks[i - 1]
                    else -> (marks[i + 1] - marks[i - 1]) / 2
                }
                var off = (value - marks[i]) / (step * .7f)
                // Beyond the last one is as good as at it.
                if ((i == 0 && off < 0) || (i == end && off > 0)) off = 0f
                into[from + i] = exp(-off * off / 2)
            }
        }

        /**
         * What strokes look like together, however large they are: how much of each field they fill. [lean]: how far they lean
         * to the right for every row upwards; they are looked at upright.
         */
        fun shaped(strokes: List<Stroke>, lean: Double, into: FloatArray) {
            into.fill(0f)
            var top = Int.MAX_VALUE
            var foot = 0
            for (s in strokes) {
                top = min(top, s.top)
                foot = max(foot, s.foot)
            }
            var left = Float.MAX_VALUE
            var right = -Float.MAX_VALUE
            for (s in strokes) {
                var i = 0
                while (i < s.runs.size) {
                    val off = (lean * (foot - s.runs[i])).toFloat()
                    left = min(left, s.runs[i + 1] - off)
                    right = max(right, s.runs[i + 2] - off)
                    i += 3
                }
            }
            val across = WIDE / (right - left)
            val down = HIGH.toFloat() / (foot - top)
            for (s in strokes) {
                var i = 0
                while (i < s.runs.size) {
                    val row = s.runs[i]
                    val from = left + (lean * (foot - row)).toFloat()
                    val y0 = (row - top) * down
                    val y1 = (row - top + 1) * down
                    val x0 = max((s.runs[i + 1] - from) * across, 0f)
                    val x1 = (s.runs[i + 2] - from) * across
                    var y = y0.toInt()
                    while (y < HIGH && y < y1) {
                        val part = min(y1, (y + 1).toFloat()) - max(y0, y.toFloat())
                        var x = x0.toInt()
                        while (x < WIDE && x < x1) {
                            into[y * WIDE + x] += part * (min(x1, (x + 1).toFloat()) - max(x0, x.toFloat()))
                            x++
                        }
                        y++
                    }
                    i += 3
                }
            }
        }
    }
}
