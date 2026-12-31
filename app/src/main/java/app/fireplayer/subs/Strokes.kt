package app.fireplayer.subs

/** What is drawn in one go in a picture of words: a letter, its dot, a comma. */
internal class Stroke private constructor(
    /** Its dots, row by row from the top: three numbers for each run of dots beside each other, its row, its first dot and the one after its last. */
    val runs: IntArray,
) {
    val left: Int
    val top: Int
    val right: Int
    val foot: Int

    /** How many dots it is made of. */
    val dots: Int

    init {
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = 0
        var f = 0
        var d = 0
        var i = 0
        while (i < runs.size) {
            t = minOf(t, runs[i])
            f = maxOf(f, runs[i] + 1)
            l = minOf(l, runs[i + 1])
            r = maxOf(r, runs[i + 2])
            d += runs[i + 2] - runs[i + 1]
            i += 3
        }
        left = l
        top = t
        right = r
        foot = f
        dots = d
    }

    val wide: Int get() = right - left
    val high: Int get() = foot - top

    /** Those of its dots that stand between two columns, if it is put upright. [lean]: how far it leans to the right for every row over [foot]. */
    fun between(from: Double, to: Double, lean: Double, foot: Double): Stroke? {
        val part = IntArray(runs.size)
        var n = 0
        var i = 0
        while (i < runs.size) {
            val off = lean * (foot - runs[i])
            val left = maxOf(runs[i + 1], Math.rint(from + off).toInt())
            val right = minOf(runs[i + 2], Math.rint(to + off).toInt())
            if (left < right) {
                part[n] = runs[i]
                part[n + 1] = left
                part[n + 2] = right
                n += 3
            }
            i += 3
        }
        return if (n > 0) Stroke(part.copyOf(n)) else null
    }

    companion object {
        /** All of them between two rows of a picture, wherever something as strong as [least] is drawn, from left to right. */
        fun all(ink: ByteArray, width: Int, from: Int, to: Int, least: Int): List<Stroke> {
            var runs = IntArray(3 * 512)
            // Which run each hangs together with: that one's number is lower, or it is itself.
            var with = IntArray(512)
            var n = 0
            fun root(run: Int): Int {
                var i = run
                while (with[i] != i) {
                    with[i] = with[with[i]]
                    i = with[i]
                }
                return i
            }
            var before = 0
            var after = 0
            for (y in from until to) {
                val row = y * width
                val begun = n
                var x = 0
                while (true) {
                    while (x < width && (ink[row + x].toInt() and 0xFF) < least) x++
                    if (x >= width) break
                    val start = x
                    while (x < width && (ink[row + x].toInt() and 0xFF) >= least) x++
                    if (n == with.size) {
                        runs = runs.copyOf(runs.size * 2)
                        with = with.copyOf(n * 2)
                    }
                    runs[3 * n] = y
                    runs[3 * n + 1] = start
                    runs[3 * n + 2] = x
                    with[n] = n
                    // Those of the row above that touch it, a corner included.
                    while (before < after && runs[3 * before + 2] < start) before++
                    var i = before
                    while (i < after && runs[3 * i + 1] <= x) {
                        val a = root(i)
                        val b = root(n)
                        if (a != b) with[maxOf(a, b)] = minOf(a, b)
                        i++
                    }
                    n++
                }
                before = begun
                after = n
            }
            // How many runs each has, then those runs together.
            val many = IntArray(n)
            var strokes = 0
            for (i in 0 until n) if (many[root(i)]++ == 0) strokes++
            val parts = arrayOfNulls<IntArray>(n)
            val at = IntArray(n)
            val all = ArrayList<Stroke>(strokes)
            for (i in 0 until n) {
                val r = root(i)
                val into = parts[r] ?: IntArray(3 * many[r]).also { parts[r] = it }
                System.arraycopy(runs, 3 * i, into, 3 * at[r], 3)
                at[r]++
            }
            for (part in parts) if (part != null) all.add(Stroke(part))
            all.sortBy { it.left }
            return all
        }
    }
}
