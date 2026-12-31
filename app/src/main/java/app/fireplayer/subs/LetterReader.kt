package app.fireplayer.subs

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** A letter or a sign where it stands in a picture. */
internal class Letter(
    /** Its sides, as if it didn't lean. */
    val left: Double,
    val right: Double,
    val top: Int,
    val foot: Int,
    /** How likely it is each of [LetterSense.KNOWN]. */
    val chances: FloatArray,
    /** It touches another, and was cut off it. */
    val cut: Boolean = false,
) {
    val middle: Double get() = (left + right) / 2

    /** How high it is says plainly whether it is a small l or a capital I. */
    var measured = false
}

/**
 * A line of writing in a picture. [line]: what its letters stand on; [capital]: how high its capitals are; [lean]: how far
 * to the right a stroke goes for every dot upwards.
 */
internal class LetterRow(val letters: List<Letter>, val line: Double, val capital: Double, val lean: Double)

/**
 * Reads a picture of words letter by letter, by nothing but their shapes. One for a film: it remembers how large its
 * letters are. To be kept like the original this was ported from, but for [heights], [DRAWN] and [FAINT]. Not thread safe.
 */
internal class LetterReader(private val sense: LetterSense, private val drawn: Int = DRAWN) {

    /** How high capitals were lately: a film's subtitles are of one size. */
    private val lately = ArrayList<Double>()

    /** How much higher an l was than a capital lately, as part of a capital: each font has its own. */
    private val higher = ArrayList<Double>()

    // Where numbers are worked out, used again and again: a line has hundreds of guesses.
    private val place = FloatArray(LetterSense.PLACE)
    private val shape = FloatArray(LetterSense.SHAPE)
    private val part = FloatArray(sense.inner)
    private val seen = List(2) { Numbers(sense.inner) }
    private val guessed = List(3) { Numbers(LetterSense.KINDS) }

    private class Numbers(private val size: Int) {
        private val all = ArrayList<FloatArray>()
        operator fun get(i: Int): FloatArray {
            while (all.size <= i) all.add(FloatArray(size))
            return all[i]
        }
    }

    /** A stroke and its sides when it is put upright. */
    private class Upright(val stroke: Stroke, val left: Double, val right: Double)

    /** One stroke or several that hang together: an i and its dot. */
    private class Group(val from: Int, val to: Int, val left: Double, val right: Double, val top: Int, val foot: Int, val seen: FloatArray) {
        val wide: Double get() = right - left
    }

    /** What a group was taken for. */
    private class Taken(val of: Group, val chances: FloatArray)

    /** How likely a size of the letters is, next to the likeliest. */
    private class Size(val part: Double, val line: Double, val capital: Double)

    /** A row read one way. */
    private class Sight(
        val score: Double,
        val line: Double,
        val capital: Double,
        val lean: Double,
        val stand: List<Upright>,
        val read: List<Taken>,
        val sizes: List<Size>,
        /** Which of [guessed] its chances are in. */
        val numbers: Numbers,
    )

    /** What is written between two rows of a picture, line by line. [ink]: 255 where words are drawn; [screen]: how high the whole screen is. */
    fun read(ink: ByteArray, width: Int, from: Int, to: Int, screen: Int): List<LetterRow> {
        var strokes = Stroke.all(ink, width, from, to, drawn)
        if (strokes.isEmpty()) return emptyList()
        val most = strokes.maxOf { it.dots }
        strokes = strokes.filter { it.dots >= min(3, most) }
        return rows(strokes).mapNotNull { row(it, screen) }
    }

    private class Line(var middle: Double, var top: Int, var foot: Int) {
        val all = ArrayList<Stroke>()
    }

    /** Which strokes stand in one line. The tall ones say it; dots, commas and accents go with the nearest. */
    private fun rows(strokes: List<Stroke>): List<List<Stroke>> {
        val tallest = strokes.maxOf { it.high }
        val heights = strokes.filter { it.high >= tallest * .4 }.map { it.high }.sorted()
        val tall = heights[(heights.size * .85).toInt()].toDouble()
        val rows = ArrayList<Line>()
        for (s in strokes.filter { it.high >= tall * .45 }.sortedBy { it.top + it.foot }) {
            val middle = (s.top + s.foot) / 2.0
            val last = rows.lastOrNull()
            if (last != null && (middle - last.middle < tall * .6 || (strokes.size < 6 && last.all.any { under(s, it, tall) }))) {
                last.middle = (last.middle * last.all.size + middle) / (last.all.size + 1)
                last.top = min(last.top, s.top)
                last.foot = max(last.foot, s.foot)
                last.all.add(s)
            } else {
                rows.add(Line(middle, s.top, s.foot).apply { all.add(s) })
            }
        }
        val alone = ArrayList<Stroke>()
        for (s in strokes) {
            if (s.high >= tall * .45) continue
            fun off(r: Line): Double {
                // Right over a letter it is an accent, however near it is to the line above.
                if (s.foot <= r.top + tall * .3 && r.all.any { it.high >= tall * .45 && it.top >= s.foot - 1 && it.top - s.foot < tall * .22 && it.left < s.right && s.left < it.right }) return 0.0
                if (strokes.size < 6 && r.all.any { under(s, it, tall) }) return .005
                // Where one line's letters reach into the next, the nearer one has it: "we'll" under "why".
                val middle = (s.top + s.foot) / 2.0
                return max(max(r.top - middle, middle - r.foot), 0.0) + .01 + abs(middle - r.middle) * .01
            }
            val near = rows.minBy { off(it) }
            if (off(near) < tall * .45) near.all.add(s) else alone.add(s)
        }
        val all: MutableList<MutableList<Stroke>> = rows.mapTo(ArrayList()) { it.all }
        // A line of nothing but dots or dashes.
        for (s in alone.sortedBy { it.top + it.foot }) {
            val last = all.last()
            if (all.size > rows.size && abs(last[0].top + last[0].foot - s.top - s.foot) < tall * .8) last.add(s) else all.add(arrayListOf(s))
        }
        return all.sortedBy { row -> row.sumOf { it.top + it.foot } / row.size.toDouble() }
    }

    /** The dot of a "?". */
    private fun under(dot: Stroke, o: Stroke, tall: Double) =
        dot.high < tall * .6 && o.left < dot.right && dot.left < o.right && dot.top >= o.foot && dot.top - o.foot < tall * .4

    private fun row(strokes: List<Stroke>, screen: Int): LetterRow? {
        val tall = strokes.maxOf { it.high }.toDouble()
        val big = strokes.filter { it.high >= tall * .45 }
        var best: Sight? = null
        for ((n, lean) in leaning(big, tall).withIndex()) {
            val sight = see(strokes, big, tall, lean, screen, seen[n], guessed.filter { it !== best?.numbers }) ?: continue
            val had = best
            if (had == null || sight.score + (if (sight.lean > 0) LEANT else 0.0) > had.score + (if (had.lean > 0) LEANT else 0.0)) best = sight
        }
        if (best == null) return null
        val letters = ArrayList<Letter>()
        var i = 0
        while (i < best.read.size) {
            // What stands over each other belongs together, for a cut goes through all of it.
            var n = i
            var left = Double.MAX_VALUE
            var right = -Double.MAX_VALUE
            var doubt = 0.0
            do {
                val taken = best.read[n]
                // A dot over what was taken for one letter: "in" that touch look like an m.
                doubt += ln(sure(taken.chances) + 1e-4) - (if (n > i) OVER else 0.0)
                left = min(left, taken.of.left)
                right = max(right, taken.of.right)
                n++
            } while (n < best.read.size && best.read[n].of.left < right - 1)
            val cut = if (doubt < -.5) {
                cut(best.stand.subList(best.read[i].of.from, best.read[n - 1].of.to).map { it.stroke }, left, right, best.line, best.capital, best.lean, doubt)
            } else {
                null
            }
            if (cut != null) {
                letters.addAll(cut)
            } else {
                for (r in best.read.subList(i, n)) {
                    val chances = if (best.sizes.size == 1) r.chances.copyOf() else mixed(r.of, best.sizes)
                    slanted(chances, r.of, best)
                    letters.add(Letter(r.of.left, r.of.right, r.of.top, r.of.foot, chances))
                }
            }
            i = n
        }
        heights(letters, best.capital)
        // Several letters it is sure of, high and low ones: that is this film's size.
        if (best.sizes.sumOf { it.part } < 1.1 && letters.count { it.chances.max() > .9f } > max(4.0, letters.size * .6)) {
            if (odd(best.read, best.line, best.capital) < 1 && both) {
                lately.add(best.capital / screen)
                if (lately.size > 15) lately.removeAt(0)
            }
        }
        return LetterRow(letters, best.line, best.capital, best.lean)
    }

    /**
     * A small l and a capital I are the same stroke in most fonts, but in many the l is a little higher. How much, the other
     * letters say, and those of the lines before; where it is less than a dot, nothing does.
     */
    private fun heights(letters: List<Letter>, capital: Double) {
        fun top(of: BooleanArray): Double? {
            val tops = letters.filter { l -> !l.cut && likeliest(l.chances).let { of[it] && l.chances[it] > .9f } }.map { it.top }.sorted()
            return if (tops.isEmpty()) null else tops[tops.size / 2].toDouble()
        }
        var large = top(AS_HIGH_AS_I)
        var small = top(AS_HIGH_AS_L)
        if (large != null && small != null) {
            higher.add((large - small) / capital)
            if (higher.size > 15) higher.removeAt(0)
        }
        if (higher.isEmpty()) return
        val more = higher.sorted()[higher.size / 2] * capital
        if (more < 1) return
        val strokes = letters.filter { !it.cut && it.chances[LARGE_I] + it.chances[SMALL_L] >= .6f }
        if (strokes.isEmpty()) return
        if (large == null && small == null) {
            // Nothing but such strokes: they show it where both are among them.
            large = strokes.maxOf { it.top }.toDouble()
            small = strokes.minOf { it.top }.toDouble()
            if (large - small < more * .6 || large - small > more * 1.6) return
        }
        val i = large ?: (small!! + more)
        val l = small ?: (i - more)
        if (i - l < 1) return
        for (letter in strokes) {
            // 1 where it is as high as an l, -1 where it is as high as a capital.
            val off = (((i + l) / 2 - letter.top) / ((i - l) / 2)).coerceIn(-1.0, 1.0)
            val both = letter.chances[LARGE_I] + letter.chances[SMALL_L]
            val part = 1 / (1 + exp(-off * 7) * letter.chances[LARGE_I] / max(letter.chances[SMALL_L], 1e-6f))
            letter.chances[SMALL_L] = (both * part).toFloat()
            letter.chances[LARGE_I] = (both * (1 - part)).toFloat()
            letter.measured = abs(off) > .6
        }
    }

    /** A slash leans more than its line does, an l as much: by itself, each looks like the other. */
    private fun slanted(chances: FloatArray, of: Group, row: Sight) {
        if (of.to > of.from + 1) return
        val slash = chances[SLASHES[0]]
        if (slash < .001 || slash + UPRIGHT.sumOf { chances[it].toDouble() } < .5) return
        val stroke = row.stand[of.from].stroke
        val foot = stroke.runs.size - 3
        val more = (stroke.runs[1] + stroke.runs[2] - stroke.runs[foot + 1] - stroke.runs[foot + 2]) / 2.0 / stroke.high - row.lean
        for (i in if (more > LEANER) UPRIGHT else SLASHES) chances[i] *= .02f
        val sum = chances.sum()
        for (i in chances.indices) chances[i] /= sum
    }

    private fun see(strokes: List<Stroke>, big: List<Stroke>, tall: Double, lean: Double, screen: Int, seen: Numbers, numbers: List<Numbers>): Sight? {
        // Where each stands when it is put upright.
        val foot = strokes.maxOf { it.foot }
        val stand = strokes.map { s -> sides(s, lean, foot.toDouble()) { left, right -> Upright(s, left, right) } }.sortedBy { it.left + it.right }
        // What the letters stand on, and how high a capital is, isn't known: what makes most sense of them is taken.
        var lines = common(big.map { it.foot.toDouble() }, tall * .07).take(2)
        // A lone "?" stands on its dot.
        if (big.size < 3 && strokes.any { s -> s.foot == foot && big.any { under(s, it, tall) } }) lines = listOf(foot.toDouble())
        val groups = groups(stand, tall, lean, lines, seen)
        val known = if (lately.isEmpty()) null else lately.sorted()[lately.size / 2] * screen
        val tops = common(big.map { it.top.toDouble() }, tall * .07).take(3)
        // Which lines, and how high capitals, are tried.
        val guesses = ArrayList<Size>()
        for (line in lines) {
            for (top in tops) {
                val high = line - top
                if (high <= tall * .3) continue
                for (capital in doubleArrayOf(high, high / SMALL)) {
                    if (guesses.none { it.line == line && abs(it.capital / capital - 1) < .02 }) guesses.add(Size(0.0, line, capital))
                }
            }
            guesses.add(Size(0.0, line, known ?: (USUAL * screen)))
        }
        var into = numbers[0]
        var spare = numbers[1]
        var bestScore = -Double.MAX_VALUE
        var best: Size? = null
        var read: List<Taken>? = null
        val scores = DoubleArray(guesses.size)
        for ((i, guess) in guesses.withIndex()) {
            // A film's words are of one size, but for a sign now and then; before that is known, about as large as most are.
            val off = ln(guess.capital / (known ?: (USUAL * screen))) / (if (known == null) .3 else .04)
            val taken = best(groups, stand.size, guess.line, guess.capital, into)
            val score = taken.score - (min(off * off / 2, if (known == null) 2.0 else 3.0) + odd(taken.read, guess.line, guess.capital))
            scores[i] = score
            if (score > bestScore) {
                bestScore = score
                best = guess
                read = taken.read
                into = spare.also { spare = into }
            }
        }
        if (best == null || read == null) return null
        val sizes = ArrayList<Size>()
        for ((i, guess) in guesses.withIndex()) {
            val part = exp(scores[i] - bestScore)
            if (part > .01) sizes.add(Size(part, guess.line, guess.capital))
        }
        return Sight(bestScore, best.line, best.capital, lean, stand, read, sizes, spare)
    }

    // Whether the letters odd() looked at last were both, small ones and tall ones.
    private var both = false
    private val sums = DoubleArray(3)
    private val many = IntArray(3)

    /**
     * How odd the letters' heights would be for a font: its small ones are about three quarters as high as its capitals, all of
     * them a little more in one, less in the other.
     */
    private fun odd(read: List<Taken>, line: Double, capital: Double): Double {
        sums.fill(0.0)
        many.fill(0)
        for (taken in read) {
            val it = likeliest(taken.chances)
            // Dashes, quotation marks and notes are anywhere.
            if (it == NONE || taken.chances[it] < .4f || ANYWHERE[it]) continue
            val top = sense.top[it]
            if (top > .5f) {
                val tall = if (top > .9f) 1 else 0
                sums[tall] += (line - taken.of.top) / capital / top - 1
                many[tall]++
            }
            sums[2] += (line - taken.of.foot) / capital - sense.foot[it]
            many[2]++
        }
        var odd = 0.0
        for (i in 0 until 3) {
            if (many[i] == 0) continue
            val off = sums[i] / many[i] / (if (i == 0) .06 else .04)
            odd += min(off * off / 2, 6.0)
        }
        both = many[0] > 1 && many[1] > 1
        return odd
    }

    /** What it may be when the size of the letters isn't sure: a capital O, or a small one. */
    private fun mixed(of: Group, sizes: List<Size>): FloatArray {
        val mixed = FloatArray(LetterSense.KINDS)
        val one = FloatArray(LetterSense.KINDS)
        val all = sizes.sumOf { it.part }
        for (size in sizes) {
            LetterSense.placed(((size.line - of.top) / size.capital).toFloat(), ((size.line - of.foot) / size.capital).toFloat(), (of.wide / size.capital).toFloat(), place)
            sense.say(of.seen, place, one)
            for (i in one.indices) mixed[i] += (one[i] * size.part / all).toFloat()
        }
        return mixed
    }

    /** The values that turn up most, each the middle of those near it; the most common first. */
    private fun common(values: List<Double>, near: Double): List<Double> {
        val groups = ArrayList<ArrayList<Double>>()
        for (v in values.sorted()) if (groups.isNotEmpty() && v - groups.last()[0] <= near) groups.last().add(v) else groups.add(arrayListOf(v))
        return groups.sortedByDescending { it.size }.map { it[it.size / 2] }
    }

    private inline fun <T> sides(s: Stroke, lean: Double, foot: Double, of: (Double, Double) -> T): T {
        if (lean == 0.0) return of(s.left.toDouble(), s.right.toDouble())
        var left = Double.MAX_VALUE
        var right = -Double.MAX_VALUE
        var i = 0
        while (i < s.runs.size) {
            val off = lean * (foot - s.runs[i])
            left = min(left, s.runs[i + 1] - off)
            right = max(right, s.runs[i + 2] - off)
            i += 3
        }
        return of(left, right)
    }

    /**
     * How far the letters may lean. Put upright again they are as narrow as can be, and nearly all of them, not only a stroke
     * that slants; where that isn't plain, what reads better decides.
     */
    private fun leaning(strokes: List<Stroke>, tall: Double): DoubleArray {
        fun wide(s: Stroke, lean: Double) = min(sides(s, lean, 0.0) { left, right -> right - left }, tall * 1.5)
        val least = LEANS.minBy { l -> strokes.sumOf { wide(it, l) } }
        if (least == 0.0) return UPRIGHT_ONLY
        val change = strokes.map { wide(it, least) / wide(it, 0.0) }
        val part = strokes.sumOf { wide(it, least) } / strokes.sumOf { wide(it, 0.0) }
        val most = change.count { it < .985 } / change.size.toDouble()
        if (part > .985 || most < .3) return UPRIGHT_ONLY
        return if (strokes.size > 2 && part < .96 && most >= .6 && change.count { it > 1.02 } <= change.size * .2) doubleArrayOf(least) else doubleArrayOf(0.0, least)
    }

    /** All that may be one letter: each stroke by itself, and those over each other together. */
    private fun groups(strokes: List<Upright>, tall: Double, lean: Double, lines: List<Double>, seen: Numbers): List<Group> {
        val groups = ArrayList<Group>()
        val lowest = lines.max()
        fun over(a: Stroke, b: Stroke) = min(a.high, b.high) < tall * .3 && (a.foot < b.top || b.foot < a.top) && lines.any { abs(max(a.foot, b.foot) - it) < tall * .1 }
        fun halves(a: Stroke, b: Stroke) = a.high > tall * .2 && a.high < tall * .62 && abs(a.high - b.high) < tall * .07 && abs(a.top - b.top) < tall * .07 && max(a.foot, b.foot) < lowest - tall * .05
        for (i in strokes.indices) {
            var left = strokes[i].left
            var right = strokes[i].right
            var top = Int.MAX_VALUE
            var foot = 0
            val mine = ArrayList<Stroke>(PARTS)
            for (n in i until min(strokes.size, i + PARTS)) {
                val s = strokes[n]
                if (n > i) {
                    // Beside each other they are two; but for halves of "«" or "™": alike, small, close together and over the
                    // line. And the dots of an "ï" stand wider than it does.
                    val beside = s.left > right - 1 && s.right > right
                    if (beside && !(s.left - right < tall * .14 && (halves(strokes[n - 1].stroke, s.stroke) || over(strokes[n - 1].stroke, s.stroke) || (n - 1 > i && over(strokes[n - 2].stroke, s.stroke))))) break
                    left = min(left, s.left)
                    right = max(right, s.right)
                    if (right - left > tall * 1.8) break
                }
                mine.add(s.stroke)
                top = min(top, s.stroke.top)
                foot = max(foot, s.stroke.foot)
                LetterSense.shaped(mine, lean, shape)
                val looks = seen[groups.size]
                sense.look(shape, looks)
                groups.add(Group(i, n + 1, left, right, top, foot, looks))
            }
        }
        return groups
    }

    private class Best(val score: Double, val read: List<Taken>)

    /** The row cut into letters so that they make most sense, if it stands on this line and its capitals are so high. [numbers]: where their chances go. */
    private fun best(groups: List<Group>, count: Int, line: Double, capital: Double, numbers: Numbers): Best {
        val scores = DoubleArray(count + 1) { if (it == 0) 0.0 else -Double.MAX_VALUE }
        val with = IntArray(count + 1)
        // They come in the order they begin.
        for ((n, g) in groups.withIndex()) {
            LetterSense.placed(((line - g.top) / capital).toFloat(), ((line - g.foot) / capital).toFloat(), (g.wide / capital).toFloat(), place)
            val chances = numbers[n]
            sense.say(g.seen, place, chances)
            // Letters that touch are no letter it knows, but there they are. What is over another, or under it, is a part of it, not one of its own.
            var score = scores[g.from] + ln(max(sure(chances), if (g.to - g.from == 1) chances[NONE] * .3f else 0f) + 1e-4)
            if (g.from > 0) {
                val last = groups[with[g.from]]
                if (min(last.right, g.right) - max(last.left, g.left) > .6 * min(last.right - last.left, g.right - g.left)) score -= OVER
            }
            // No sign is that small and stands that high: it is one of the dots of an "ï".
            if (g.to - g.from == 1 && line - g.foot > capital * .8) score -= OVER
            if (score > scores[g.to]) {
                scores[g.to] = score
                with[g.to] = n
            }
        }
        val read = ArrayList<Taken>()
        var at = count
        while (at > 0) {
            val n = with[at]
            read.add(Taken(groups[n], numbers[n]))
            at = groups[n].from
        }
        read.reverse()
        return Best(scores[count], read)
    }

    /**
     * Letters that touch, cut where the least is drawn so that the parts make sense. Null: they don't. [than]: how much sense
     * they make as they are.
     */
    private fun cut(strokes: List<Stroke>, left: Double, right: Double, line: Double, capital: Double, lean: Double, than: Double): List<Letter>? {
        // How much is drawn in every column.
        val wide = ceil(right - left).toInt()
        if (wide < capital * .35 || wide > capital * 6) return null
        val drawn = IntArray(wide + 1)
        for (s in strokes) {
            var i = 0
            while (i < s.runs.size) {
                val off = lean * (line - s.runs[i])
                val to = min(Math.rint(s.runs[i + 2] - off - left).toInt(), wide + 1)
                for (x in max(Math.rint(s.runs[i + 1] - off - left).toInt(), 0) until to) drawn[x]++
                i += 3
            }
        }
        val near = max((capital * .06).toInt(), 1)
        val lows = (near until wide - near).filter { x ->
            drawn[x] < capital * .45 && (x - near..x + near).all { o -> o < 0 || o > wide || drawn[o] > drawn[x] || (drawn[o] == drawn[x] && o >= x) }
        }
        if (lows.isEmpty()) return null
        val places = listOf(0) + lows.sortedBy { drawn[it] }.take(7).sorted() + wide
        val scores = DoubleArray(places.size) { if (it == 0) 0.0 else -Double.MAX_VALUE }
        val froms = IntArray(places.size)
        val made = arrayOfNulls<Letter>(places.size)
        var chances = FloatArray(LetterSense.KINDS)
        for (i in 0 until places.size - 1) {
            if (scores[i] == -Double.MAX_VALUE) continue
            for (n in i + 1 until places.size) {
                if (places[n] - places[i] >= capital * 1.6) break
                if (i == 0 && n == places.size - 1) continue
                val from = left + places[i]
                val to = left + places[n]
                val parts = strokes.mapNotNull { it.between(from, to, lean, line) }
                if (parts.isEmpty()) continue
                val top = parts.minOf { it.top }
                val foot = parts.maxOf { it.foot }
                LetterSense.shaped(parts, lean, shape)
                sense.look(shape, part)
                val width = parts.maxOf { p -> sides(p, lean, line) { _, r -> r } } - parts.minOf { p -> sides(p, lean, line) { l, _ -> l } }
                LetterSense.placed(((line - top) / capital).toFloat(), ((line - foot) / capital).toFloat(), (width / capital).toFloat(), place)
                sense.say(part, place, chances)
                // Every cut has to be worth it.
                val score = scores[i] + ln(sure(chances) + 1e-4) - WORTH
                if (score > scores[n]) {
                    scores[n] = score
                    froms[n] = i
                    made[n] = Letter(from, to, top, foot, chances, cut = true)
                    chances = FloatArray(LetterSense.KINDS)
                }
            }
        }
        if (scores.last() + WORTH <= than) return null
        val read = ArrayList<Letter>()
        var at = places.size - 1
        while (at > 0) {
            read.add(made[at]!!)
            at = froms[at]
        }
        read.reverse()
        return read
    }

    /** Which are easily taken for each other by their shape, and how easily. */
    class Family(val alike: IntArray, val doubt: Double)

    companion object {
        // What is at least so strong is drawn; the rest is an edge. The original takes anything half as strong as the strongest
        // (112): then more letters touch, above all at a DVD's size. Counted over all test lines, this is best for both.
        private const val DRAWN = 159

        /** For letters that fall apart so: on some DVDs a thin stroke is half as bright as the others. */
        const val FAINT = 120

        // A small letter's height, as part of a capital's, in most fonts.
        private const val SMALL = .73

        // How high a capital usually is, as part of the screen.
        private const val USUAL = .037
        private const val PARTS = 4
        private val LEANS = listOf(0.0, .06, .12, .18, .24, .3)
        private val UPRIGHT_ONLY = doubleArrayOf(0.0)

        // How much rather a line leans when it reads as well upright.
        private const val LEANT = 2.0

        // What a cut costs, and a letter over another.
        private const val WORTH = .5
        private const val OVER = 4.0
        private const val LEANER = .17

        /** None of the letters it knows. */
        const val NONE = LetterSense.KINDS - 1

        // The same letter with and without its accents; strokes that are the same in many fonts; and those that are the same but for their size.
        private val LETTERS = listOf("AÀÁÂÃÄÅ", "CÇ", "EÈÉÊË", "IÌÍÎÏ", "NÑ", "OÒÓÔÕÖØ", "UÙÚÛÜ", "YÝ", "aàáâãäå", "cç", "eèéêë", "iìíîï", "nñ", "oòóôõöø", "uùúûü", "yýÿ")
        private val STROKES = listOf("Il1", "'’‘", "-–—", "O0", "°º")
        private val SIZES = listOf("Cc", "Oo", "Ss", "Uu", "Vv", "Ww", "Xx", "Zz", "Pp", "Kk")
        private fun numbers(of: String) = IntArray(of.length) { LetterSense.KNOWN.indexOf(of[it]) }

        /** An l and a capital I. */
        val STROKE = Family(numbers("Il"), .02)
        val FAMILIES: List<Family> = LETTERS.map { Family(numbers(it), .0001) } +
            LETTERS.filter { it.length > 2 }.map { Family(numbers(it.substring(1)), .01) } + STROKE +
            listOf("'’‘", "-–—", "°º").map { Family(numbers(it), .02) } +
            listOf("Il1", "O0", "o0").map { Family(numbers(it), .001) } +
            SIZES.map { Family(numbers(it), .0005) }

        // By which of them each is known: those nobody can tell apart by their shape alone, or by an accent only, or by their size.
        private val PLAIN = alike(LETTERS)
        private val SCALED = alike(SIZES)
        private val ALIKE = alike(STROKES + LETTERS + SIZES).let { all -> all.indices.filter { it != NONE }.groupBy { all[it] }.values.map { it.toIntArray() } }

        private fun alike(of: List<String>): IntArray {
            val all = IntArray(LetterSense.KINDS) { it }
            for (alike in of) {
                val into = all[LetterSense.KNOWN.indexOf(alike[0])]
                for (i in numbers(alike)) {
                    val had = all[i]
                    for (n in all.indices) if (all[n] == had) all[n] = into
                }
            }
            return all
        }

        private val SLASHES = numbers("/")
        private val UPRIGHT = numbers("Il1iJj!")
        private fun among(those: String) = BooleanArray(LetterSense.KINDS) { it != NONE && LetterSense.KNOWN[it] in those }
        private val ANYWHERE = among("-–—'‘’*+=~•°ªº²³™«»<>♪♫")
        private val AS_HIGH_AS_I = among("BDEFHKLMNPRTUVWXYZ")
        private val AS_HIGH_AS_L = among("bdhk")
        val LARGE_I = LetterSense.KNOWN.indexOf('I')
        val SMALL_L = LetterSense.KNOWN.indexOf('l')

        /** The same letter, accents aside. */
        fun sameLetter(a: Int, b: Int) = a != NONE && b != NONE && PLAIN[a] == PLAIN[b]
        fun accented(letter: Int) = PLAIN[letter] != letter

        /** A capital and its small letter that look the same. */
        fun sameButSize(a: Int, b: Int) = SCALED[a] == SCALED[b]

        /** The first of the most likely ones. */
        fun likeliest(chances: FloatArray): Int {
            var most = 0
            for (i in 1 until chances.size) if (chances[i] > chances[most]) most = i
            return most
        }

        /** How plain to see the letters are, all in all: up to 1. */
        fun plain(rows: List<LetterRow>): Double {
            var sum = 0.0
            var all = 0
            for (row in rows) for (letter in row.letters) {
                sum += sure(letter.chances)
                all++
            }
            return if (all == 0) 0.0 else sum / all
        }

        /** How sure it is that this is a letter, whichever of those alike. */
        fun sure(chances: FloatArray): Float {
            var most = 0f
            for (alike in ALIKE) {
                var sum = 0f
                for (i in alike) sum += chances[i]
                most = max(most, sum)
            }
            return most
        }
    }
}
