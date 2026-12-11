package app.fireplayer.ui

import app.fireplayer.ui.GridMath.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridMathTest {

    private val o = Cell.OPEN
    private val p = Cell.PASSED
    private val g = Cell.GONE
    private val bubble = GridMath.BUBBLE

    private fun open(n: Int) = List(n) { o }
    private fun at(column: Int, row: Int) = GridMath.Spot(column, row)

    // "Search and App Settings" on the home screen: fifteen groups, eight in the first column and seven in the second.
    private val home = listOf(open(8), open(7))

    private fun up(from: GridMath.Spot, columns: List<List<Cell>> = home, bubble: Boolean = true, held: Boolean = false) =
        GridMath.up(columns, from, bubble, held)

    private fun down(from: GridMath.Spot, columns: List<List<Cell>> = home, bubble: Boolean = true, held: Boolean = false) =
        GridMath.down(columns, from, bubble, held)

    @Test fun upAndDownStayInTheColumn() {
        assertEquals(at(0, 1), down(at(0, 0)))
        assertEquals(at(1, 4), down(at(1, 3)))
        assertEquals(at(1, 3), up(at(1, 4)))
        assertEquals(at(0, 6), up(at(0, 7)))
    }

    @Test fun upFromEitherColumnsTopGoesToTheBubble() {
        assertEquals(bubble, up(at(0, 0)))
        assertEquals(bubble, up(at(1, 0)))
    }

    @Test fun theBubbleLeadsDownToTheFirstGroupAndUpRoundToTheLast() {
        assertEquals(at(0, 0), down(bubble))
        // App, at the foot of the second column: the list's last row, as Up from Search went to before.
        assertEquals(at(1, 6), up(bubble))
    }

    @Test fun downFromEitherColumnsFootGoesRoundToTheBubble() {
        assertEquals(bubble, down(at(0, 7)))
        assertEquals(bubble, down(at(1, 6)))
    }

    @Test fun withoutTheBubbleEachColumnGoesRound() {
        assertEquals(at(0, 7), up(at(0, 0), bubble = false))
        assertEquals(at(0, 0), down(at(0, 7), bubble = false))
        assertEquals(at(1, 6), up(at(1, 0), bubble = false))
        assertEquals(at(1, 0), down(at(1, 6), bubble = false))
        // A column of one row stays put.
        assertNull(down(at(1, 0), listOf(open(2), open(1)), bubble = false))
    }

    @Test fun heldKeysStopAtTheEnds() {
        assertNull(down(at(0, 7), held = true))
        assertNull(down(at(1, 6), held = true))
        assertNull(up(bubble, held = true))
        // The bubble is the top end: the top row still goes up to it, and Down from it still moves.
        assertEquals(bubble, up(at(1, 0), held = true))
        assertEquals(at(0, 0), down(bubble, held = true))
        assertEquals(at(0, 4), down(at(0, 3), held = true))
        // Without the bubble the top row is the end.
        assertNull(up(at(0, 0), bubble = false, held = true))
    }

    @Test fun leftAndRightGoAcrossAtTheSameHeight() {
        assertEquals(at(1, 3), GridMath.right(home, at(0, 3)))
        assertEquals(at(0, 3), GridMath.left(home, at(1, 3)))
        assertEquals(at(0, 6), GridMath.left(home, at(1, 6)))
        // The second column is a row shorter: its last row.
        assertEquals(at(1, 6), GridMath.right(home, at(0, 7)))
    }

    @Test fun leftAndRightDoNothingAtTheOuterEdgesOrOnTheBubble() {
        assertNull(GridMath.left(home, at(0, 3)))
        assertNull(GridMath.right(home, at(1, 3)))
        assertNull(GridMath.left(home, bubble))
        assertNull(GridMath.right(home, bubble))
    }

    @Test fun upAndDownPassOverRowsThatCantBeUsed() {
        val columns = listOf(listOf(o, p, o, g, o), open(3))
        assertEquals(at(0, 2), down(at(0, 0), columns))
        assertEquals(at(0, 4), down(at(0, 2), columns))
        assertEquals(at(0, 2), up(at(0, 4), columns))
        assertEquals(at(0, 0), up(at(0, 2), columns))
        // Going round passes them too.
        val passedEnds = listOf(listOf(p, o, o, p), listOf(o, g))
        assertEquals(bubble, up(at(0, 1), passedEnds))
        assertEquals(at(0, 1), down(bubble, passedEnds))
        assertEquals(at(1, 0), up(bubble, passedEnds))
        assertEquals(at(0, 1), down(at(0, 2), passedEnds, bubble = false))
        assertEquals(at(0, 2), up(at(0, 1), passedEnds, bubble = false))
        // A first column with nothing to land on: Down from the bubble goes on to the next.
        assertEquals(at(1, 0), down(bubble, listOf(listOf(p, g), open(1))))
        // Nothing at all: the bubble keeps it.
        assertNull(down(bubble, listOf(listOf(p), listOf(g))))
        assertNull(up(bubble, listOf(listOf(p), listOf(g))))
    }

    @Test fun acrossLandsOnTheNearestRowThatCanBeUsed() {
        // The row beside is dimmed: the one under it first, else the one above.
        assertEquals(at(1, 3), GridMath.right(listOf(open(4), listOf(o, o, p, o)), at(0, 2)))
        assertEquals(at(1, 1), GridMath.right(listOf(open(4), listOf(o, o, p)), at(0, 2)))
        assertEquals(at(1, 1), GridMath.right(listOf(open(4), listOf(o, o, p)), at(0, 3)))
        // A row gone from the first column moves the ones under it up: across goes by where they show.
        val gone = listOf(listOf(o, g, o, o), open(3))
        assertEquals(at(1, 1), GridMath.right(gone, at(0, 2)))
        assertEquals(at(0, 2), GridMath.left(gone, at(1, 1)))
        assertEquals(at(0, 3), GridMath.left(gone, at(1, 2)))
        // Nothing to land on beside it: it stays.
        assertNull(GridMath.right(listOf(open(2), listOf(p, g)), at(0, 1)))
        assertNull(GridMath.right(listOf(open(2), emptyList()), at(0, 1)))
    }

    @Test fun aHiddenOrRemovedRowHandsTheSelectionToItsNeighbour() {
        // Taken out: the row now in its place.
        assertEquals(at(0, 4), GridMath.near(listOf(listOf(o, o, o, g, o, o, o, o), open(7)), at(0, 3), bubble = true))
        // The column's last: the one above.
        assertEquals(at(0, 6), GridMath.near(listOf(listOf(o, o, o, o, o, o, o, g), open(7)), at(0, 7), bubble = true))
        // Invisible in its place: the one under it first, else the one above.
        assertEquals(at(1, 3), GridMath.near(listOf(open(4), listOf(o, o, p, o)), at(1, 2), bubble = true))
        assertEquals(at(1, 1), GridMath.near(listOf(open(4), listOf(o, o, p)), at(1, 2), bubble = true))
        // Its column has nothing left: the row beside it.
        assertEquals(at(1, 0), GridMath.near(listOf(listOf(g, g), open(2)), at(0, 1), bubble = true))
        assertEquals(at(0, 1), GridMath.near(listOf(open(3), listOf(p, p)), at(1, 1), bubble = true))
        // Nothing left but the bubble; then nothing at all.
        assertEquals(bubble, GridMath.near(listOf(listOf(g), listOf(p)), at(0, 0), bubble = true))
        assertNull(GridMath.near(listOf(listOf(g), listOf(p)), at(0, 0), bubble = false))
        // The bubble itself: the first group.
        assertEquals(at(0, 0), GridMath.near(home, bubble, bubble = false))
    }

    @Test fun theWindowIsJustWideEnoughForItsWidestRowInEachColumn() {
        // The Fire TV, in px (2 per dp): the usual window 595 (31% of 1920), 16 dp of glass each side, 8 dp between
        // the columns, and the widest row 170 dp (Accounts & services: its 120 dp label, the icon and the row's room).
        val usual = 595
        val edges = 64
        val gap = 16
        val most = GridMath.widest(usual, 2, gap, edges)
        assertEquals(760, GridMath.width(340, 2, gap, edges, usual, most))
        // Each column then has the room the usual window's list has (531 px), so nothing that fits there is cut.
        assertEquals(1142, most)
        assertEquals(usual - edges, (most - edges - gap) / 2)
        // Short labels: never narrower than the usual window; very long ones: never wider than that.
        assertEquals(usual, GridMath.width(100, 2, gap, edges, usual, most))
        assertEquals(most, GridMath.width(900, 2, gap, edges, usual, most))
        // One column is the usual window.
        assertEquals(usual, GridMath.widest(usual, 1, gap, edges))
        assertEquals(usual, GridMath.width(340, 1, gap, edges, usual, GridMath.widest(usual, 1, gap, edges)))
        // A screen narrower than the most: the screen wins over the label (the least still holds).
        assertEquals(usual, GridMath.width(340, 2, gap, edges, usual, 500))
    }

    @Test fun theGroupsFillTheColumnsAsOnTheSettingsTabWithNoGapWhenOneIsLeftOut() {
        // The columns the window is built from: the Settings tab's own split, down the first column, then the second.
        val groups = SettingsCategory.entries.map { it.title }
        val columns = SettingsCategory.inColumns(groups, 2)
        assertEquals(groups, columns.flatten())
        assertEquals(groups.take(columns[0].size), columns[0])
        // TiviMate titles left out (Simple mode): the rest close up, in order, the columns as even as they can be.
        val fewer = groups - SettingsCategory.TITLES.title
        val closed = SettingsCategory.inColumns(fewer, 2)
        assertEquals(fewer, closed.flatten())
        assertTrue(closed[0].size - closed[1].size in 0..1)
        // ...and the D-pad goes on through them as before: across from the first column's last row, then round.
        val cells = closed.map { open(it.size) }
        assertEquals(at(1, closed[1].size - 1), GridMath.right(cells, at(0, closed[0].size - 1)))
        assertEquals(bubble, down(at(1, closed[1].size - 1), cells))
    }
}
