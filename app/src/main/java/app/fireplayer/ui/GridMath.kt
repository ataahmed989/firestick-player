package app.fireplayer.ui

/**
 * Rows laid out in columns under a bubble on a line of its own ("Search and App Settings": App settings' groups in two
 * columns under Search, [SidePanel.iconColumns]): where each arrow of the D-pad goes, and how wide the window is.
 * Plain numbers only, so it's checked without a screen.
 *
 * Up and Down stay in a column. Up from a column's top row goes to the bubble; Down from its last row goes round to the
 * bubble (to the column's top when there's no bubble). From the bubble, Down goes to the first row and Up round to the
 * last, as in a list. Held, Up and Down stop at the ends instead of going round, as the other windows' rows do. Left and
 * Right go to the row beside, at the same height, or to the other column's last row when it's shorter; from the outer
 * columns outwards, and on the bubble, they do nothing, as in the list before. Rows that can't be used just now are
 * passed over.
 */
object GridMath {

    /**
     * How a row stands for the D-pad: [OPEN] to land on; [PASSED] over (dimmed, or invisible in its place); [GONE],
     * hidden or taken out, with no place of its own (the rows under it move up).
     */
    enum class Cell { OPEN, PASSED, GONE }

    /** A row: its column, and how far down that column it is among the rows as they were made. */
    data class Spot(val column: Int, val row: Int)

    /** The bubble over the columns. */
    val BUBBLE = Spot(-1, -1)

    /**
     * Where Up from [from] goes in [columns]; [bubble]: there's a bubble to go to. [held]: the key is held, so it stops
     * at the top instead of going round. Null: it stays.
     */
    fun up(columns: List<List<Cell>>, from: Spot, bubble: Boolean, held: Boolean): Spot? {
        if (from == BUBBLE) return if (held) null else last(columns)
        val cells = columns.getOrNull(from.column) ?: return null
        for (r in minOf(from.row, cells.size) - 1 downTo 0) if (cells[r] == Cell.OPEN) return Spot(from.column, r)
        return when {
            bubble -> BUBBLE
            held -> null
            else -> lastIn(columns, from.column)?.takeIf { it != from }
        }
    }

    /** Where Down from [from] goes, as [up]. */
    fun down(columns: List<List<Cell>>, from: Spot, bubble: Boolean, held: Boolean): Spot? {
        if (from == BUBBLE) return first(columns)
        val cells = columns.getOrNull(from.column) ?: return null
        for (r in from.row + 1 until cells.size) if (cells[r] == Cell.OPEN) return Spot(from.column, r)
        return when {
            held -> null
            bubble -> BUBBLE
            else -> firstIn(columns, from.column)?.takeIf { it != from }
        }
    }

    /** Where Left from [from] goes: as [right], to the column before. */
    fun left(columns: List<List<Cell>>, from: Spot): Spot? = across(columns, from, -1)

    /**
     * Where Right from [from] goes: the row at the same height in the next column with a row to land on (its last when
     * it's shorter; the nearest open one, the one under first, when that one is passed over). Null from the last
     * column and from the bubble.
     */
    fun right(columns: List<List<Cell>>, from: Spot): Spot? = across(columns, from, 1)

    /**
     * Where the selection goes when the row at [lost] is hidden or taken out while selected: the open row nearest its
     * place in its column (the one now in its place, or under it, first), else in the nearest column, else the bubble
     * ([bubble]). From the bubble, the first row. Null when there's nothing to go to.
     */
    fun near(columns: List<List<Cell>>, lost: Spot, bubble: Boolean): Spot? {
        if (lost == BUBBLE) return first(columns)
        val cells = columns.getOrNull(lost.column)
        if (cells != null) {
            val height = heightOf(cells, lost.row)
            for (d in columns.indices) {
                nearIn(columns, lost.column - d, height)?.let { return it }
                if (d > 0) nearIn(columns, lost.column + d, height)?.let { return it }
            }
        }
        return if (bubble) BUBBLE else null
    }

    private fun across(columns: List<List<Cell>>, from: Spot, step: Int): Spot? {
        val cells = columns.getOrNull(from.column) ?: return null
        val height = heightOf(cells, from.row)
        var c = from.column + step
        while (c in columns.indices) {
            nearIn(columns, c, height)?.let { return it }
            c += step
        }
        return null
    }

    /** How far down [row] is shown: the rows above it that keep a place (gone ones don't). */
    private fun heightOf(cells: List<Cell>, row: Int): Int = (0 until row.coerceIn(0, cells.size)).count { cells[it] != Cell.GONE }

    /**
     * The open row of [column] nearest [height] (its last place when it has fewer): that place, then one under, one
     * above, two under... Null when it has none.
     */
    private fun nearIn(columns: List<List<Cell>>, column: Int, height: Int): Spot? {
        val cells = columns.getOrNull(column) ?: return null
        val placed = cells.indices.filter { cells[it] != Cell.GONE }
        if (placed.isEmpty()) return null
        val at = height.coerceIn(0, placed.size - 1)
        for (d in placed.indices) {
            placed.getOrNull(at + d)?.let { if (cells[it] == Cell.OPEN) return Spot(column, it) }
            if (d > 0) placed.getOrNull(at - d)?.let { if (cells[it] == Cell.OPEN) return Spot(column, it) }
        }
        return null
    }

    /** The first open row, reading down each column in turn. */
    private fun first(columns: List<List<Cell>>): Spot? {
        for (c in columns.indices) firstIn(columns, c)?.let { return it }
        return null
    }

    /** The last open row, reading the same way. */
    private fun last(columns: List<List<Cell>>): Spot? {
        for (c in columns.indices.reversed()) lastIn(columns, c)?.let { return it }
        return null
    }

    private fun firstIn(columns: List<List<Cell>>, column: Int): Spot? {
        val r = columns.getOrNull(column)?.indexOfFirst { it == Cell.OPEN } ?: -1
        return if (r >= 0) Spot(column, r) else null
    }

    private fun lastIn(columns: List<List<Cell>>, column: Int): Spot? {
        val r = columns.getOrNull(column)?.indexOfLast { it == Cell.OPEN } ?: -1
        return if (r >= 0) Spot(column, r) else null
    }

    // ---- Width ----------------------------------------------------------------------------------------------------

    /**
     * How wide the window is for [count] columns whose widest row is [rowPx] wide, [gapPx] apart, inside [edgesPx] of
     * glass (both sides together): just wide enough for that row in every column, but never narrower than the usual
     * window ([leastPx]) nor wider than [mostPx].
     */
    fun width(rowPx: Int, count: Int, gapPx: Int, edgesPx: Int, leastPx: Int, mostPx: Int): Int {
        val n = count.coerceAtLeast(1)
        return (rowPx * n + gapPx * (n - 1) + edgesPx).coerceIn(leastPx, maxOf(leastPx, mostPx))
    }

    /**
     * The widest such a window grows ([width]'s most): each of its [count] columns then has all the room the usual
     * window ([usualPx]) gives its one list, so a label that fits there always fits a column.
     */
    fun widest(usualPx: Int, count: Int, gapPx: Int, edgesPx: Int): Int {
        val n = count.coerceAtLeast(1)
        return (usualPx - edgesPx) * n + gapPx * (n - 1) + edgesPx
    }
}
