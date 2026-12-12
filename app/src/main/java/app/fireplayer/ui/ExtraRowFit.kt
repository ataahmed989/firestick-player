package app.fireplayer.ui

import android.view.View
import android.widget.LinearLayout
import kotlin.math.roundToInt

/**
 * The players' extra row (Down from the buttons; VOD and full-screen Live TV): its items, each of weight 1, keep their
 * size and order, but sit in slots of at most [MAX_SLOT_DP], centred as one group, by padding the row equally on both
 * sides. A row with more items than fit at that width spreads them over the whole width as before (Live TV's nine).
 * Only the padding changes, and only when the row's width or its number of shown items does: no work per frame.
 */
object ExtraRowFit {
    /** The widest slot an item gets: more room than nine items spread over the bottom block had (about 97 dp). */
    const val MAX_SLOT_DP = 116f

    /** The padding each side of a row [rowPx] wide that leaves [count] slots of at most [maxSlotPx], centred. */
    fun sidePadding(rowPx: Int, count: Int, maxSlotPx: Int): Int {
        if (rowPx <= 0 || count <= 0 || maxSlotPx <= 0) return 0
        val used = count.toLong() * maxSlotPx
        return if (used >= rowPx) 0 else ((rowPx - used) / 2).toInt()
    }

    /** Pads [row] for the items it shows now (call after showing or hiding one), keeping its top and bottom. */
    fun fit(row: LinearLayout) {
        val width = rowWidth(row)
        if (width <= 0) return
        val shown = (0 until row.childCount).count { row.getChildAt(it).visibility != View.GONE }
        val maxSlot = (MAX_SLOT_DP * row.resources.displayMetrics.density).roundToInt()
        val side = sidePadding(width, shown, maxSlot)
        if (side != row.paddingLeft || side != row.paddingRight) row.setPadding(side, row.paddingTop, side, row.paddingBottom)
    }

    /** Fits [row] again whenever its width changes (its first layout included). */
    fun attach(row: LinearLayout) {
        row.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) fit(v as LinearLayout)
        }
    }

    /** The row's width; while it has never been laid out (hidden from the start), the room its parent gives it. */
    private fun rowWidth(row: LinearLayout): Int {
        if (row.width > 0) return row.width
        val parent = row.parent as? View ?: return 0
        val lp = row.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        return parent.width - parent.paddingLeft - parent.paddingRight - (lp?.leftMargin ?: 0) - (lp?.rightMargin ?: 0)
    }
}
