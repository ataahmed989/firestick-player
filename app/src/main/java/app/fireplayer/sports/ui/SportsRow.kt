package app.fireplayer.sports.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.fireplayer.shell.TextStyle
import app.fireplayer.ui.RowMotion
import app.fireplayer.ui.SoftCull
import app.fireplayer.vod.ui.VodSizes

/**
 * One row of a Sports page: its title and its cards, moved as the film pages' rows are ([RowMotion]: the chosen card
 * at the left edge, grown). Only the cards in sight and one more on each side are views: as the row moves, those that
 * leave it on one side are filled again and come in on the other, without anything being laid out. A row out of sight
 * has none until it comes near ([wake]).
 *
 * Filled again in place ([show]) it keeps the card the viewer is on.
 */
@SuppressLint("ViewConstructor")
class SportsRow(context: Context, private val look: SportsLook, private val listener: Listener, style: TextStyle = VodSizes.ROW_TITLE_STYLE) : ViewGroup(context) {

    interface Listener {
        fun onChosen(row: SportsRow, item: Item)
        fun onKey(row: SportsRow, item: Item, keyCode: Int, event: KeyEvent): Boolean
        /** The room a row has across, px, from the page's left margin. */
        val across: Int
    }

    private val t = look.paints.t
    private val title: TextView = t.label(context, style)
    private val strip = Strip(context)

    var model = RowModel("", "", emptyList())
        private set

    /** The card chosen in it, kept while focus is elsewhere. */
    var chosen = 0
        private set
    val item: Item? get() = model.items.getOrNull(chosen)

    /** The views by the place of their card; null where there's none. */
    private var views = arrayOfNulls<SportsCard>(0)
    private val spare = ArrayList<SportsCard>(2)
    private var lefts = FloatArray(0)
    private var awake = false
    private var pictures = false

    private val gap = t.dpf(SportsSizes.GAP)
    private val pageX = t.dp(VodSizes.PAGE_X)
    private val stripTop = t.dp(VodSizes.ROW_TITLE_STYLE.lineSp + VodSizes.ROW_TITLE_GAP)
    private val spill = t.dpf(VodSizes.CULL_SPILL)
    private var cardW = 0
    private var cardH = 0

    /** Its height with the room under it, px. */
    val bandHeight: Int get() = stripTop + cardH + t.dp(VodSizes.ROW_GAP)
    /** What of it must show when it's chosen: the title, a grown card and its ring. */
    val shownHeight: Float get() = stripTop + cardH * (1 + SportsSizes.GROW / 2f) + t.dpf(VodSizes.RING + 2f)

    private val motion = RowMotion(object : RowMotion.Host {
        override val itemCount: Int get() = model.items.size
        override fun itemLeft(i: Int): Float = lefts[i]
        override fun place(offset: Float) {
            strip.translationX = -offset
            if (awake) window(offset)
        }

        override fun item(i: Int, share: Float, shift: Float) {
            val v = views[i] ?: return
            v.translationX = lefts[i] + shift
            val grow = 1f + SportsSizes.GROW * share
            v.scaleX = grow
            v.scaleY = grow
            v.focus = share
        }
    })

    private val focusWatch = OnFocusChangeListener { v, has ->
        val i = views.indexOf(v)
        if (i < 0) return@OnFocusChangeListener
        if (has) {
            chosen = i
            motion.extra = t.dpf(SportsCard.width(model.items[i])) * SportsSizes.GROW
            motion.choose(i)
            listener.onChosen(this, model.items[i])
        } else {
            // To the next card: that one takes over at once. Elsewhere: the card shrinks back, the row stays put.
            post { if (!hasFocus()) motion.shrink() }
        }
    }

    private val keyWatch = OnKeyListener { v, keyCode, event ->
        val i = views.indexOf(v)
        if (i < 0) false else listener.onKey(this, model.items[i], keyCode, event)
    }

    init {
        clipChildren = false
        clipToPadding = false
        addView(title)
        addView(strip)
    }

    /** Shows [next], in place: the same row as it is now, or another one altogether. True when its height changed. */
    fun show(next: RowModel): Boolean {
        val same = next.id == model.id
        val focused = views.firstOrNull { it?.isFocused == true }
        val items = next.items
        val was = item?.key
        val had = views
        model = next
        if (title.text.toString() != next.title) title.text = next.title
        // The first card stays the first until the viewer has moved along the row.
        chosen = if (!same || items.isEmpty() || (chosen == 0 && focused == null)) 0
        else items.indexOfFirst { it.key == was }.takeIf { it >= 0 } ?: chosen.coerceIn(0, items.size - 1)

        lefts = FloatArray(items.size)
        var x = 0f
        var w = 0f
        for ((i, item) in items.withIndex()) {
            lefts[i] = x
            val iw = t.dpf(SportsCard.width(item))
            w = maxOf(w, iw)
            x += iw + gap
        }
        val h = t.dp(SportsCard.height(items))
        val resized = h != cardH
        if (resized || w.toInt() > cardW) {
            cardW = maxOf(cardW, w.toInt())
            cardH = h
            for (v in had) v?.let(::size)
            for (v in spare) size(v)
        }

        // The view with focus stays on the chosen card, the others on theirs; what's left over is filled anew.
        views = arrayOfNulls(items.size)
        if (focused != null && items.isNotEmpty()) views[chosen] = focused
        for (v in had) {
            if (v == null || v === focused) continue
            val at = v.item?.key?.let { k -> items.indexOfFirst { it.key == k } } ?: -1
            if (at >= 0 && views[at] == null) views[at] = v else free(v)
        }
        for ((i, v) in views.withIndex()) v?.bind(items[i])
        if (items.isEmpty()) return resized
        motion.extra = t.dpf(SportsCard.width(items[chosen])) * SportsSizes.GROW
        // Moved to another place, or another card: there at once, nothing glides under a viewer who pressed nothing.
        if (motion.card != chosen) motion.snap(chosen, focused != null) else motion.apply()
        return resized
    }

    /** Near the page's view ([on]): it has its cards, with pictures when it's in sight ([pictures]). Else none are kept filled. */
    fun wake(on: Boolean, pictures: Boolean) {
        if (on && !awake) {
            awake = true
            this.pictures = pictures
            motion.apply()
        } else if (!on && awake) {
            awake = false
            this.pictures = false
            for ((i, v) in views.withIndex()) if (v != null) {
                free(v)
                views[i] = null
            }
        } else if (pictures != this.pictures) {
            this.pictures = pictures
            for (v in views) v?.pictures(pictures)
        }
    }

    /** The cards in sight with the strip moved left by [offset], one more on each side, and the chosen one. */
    private fun window(offset: Float) {
        val n = model.items.size
        val left = offset - pageX
        val right = offset + listener.across
        var from = 0
        while (from < n - 1 && lefts[from + 1] - gap < left) from++
        var to = from
        while (to < n - 1 && lefts[to + 1] < right) to++
        from = (from - 1).coerceAtLeast(0)
        to = (to + 1).coerceAtMost(n - 1)
        for (i in 0 until n) if ((i < from || i > to) && i != chosen) views[i]?.let {
            // Never the one with focus: it would go anywhere.
            if (!it.isFocused) {
                free(it)
                views[i] = null
            }
        }
        for (i in from..to) if (views[i] == null) fill(i)
        if (views[chosen] == null) fill(chosen)
    }

    private fun fill(i: Int) {
        val v = if (spare.isEmpty()) make() else spare.removeAt(spare.size - 1)
        views[i] = v
        v.bind(model.items[i])
        v.pictures(pictures)
        v.visibility = VISIBLE
        v.translationX = lefts[i]
        v.scaleX = 1f
        v.scaleY = 1f
        v.focus = 0f
    }

    private fun free(v: SportsCard) {
        v.pictures(false)
        v.visibility = INVISIBLE
        spare += v
    }

    private fun make(): SportsCard = SportsCard(context, look).also {
        it.onFocusChangeListener = focusWatch
        it.setOnKeyListener(keyWatch)
        strip.add(it, cardW, cardH)
    }

    private fun size(v: SportsCard) {
        v.layoutParams = v.layoutParams.also { it.width = cardW; it.height = cardH }
    }

    /** The chosen card takes focus. */
    fun focusChosen(): Boolean {
        if (model.items.isEmpty()) return false
        if (!awake) wake(on = true, pictures = true)
        if (views[chosen] == null) fill(chosen)
        return views[chosen]?.requestFocus() == true
    }

    /** Focus goes [by] cards along; false when there's none that way. */
    fun step(by: Int): Boolean {
        val to = chosen + by
        if (to !in model.items.indices) return false
        if (views[to] == null) fill(to)
        return views[to]?.requestFocus() == true
    }

    /** Card [key] is the chosen one, focus or not (a page opened again). */
    fun choose(key: String) {
        val i = model.items.indexOfFirst { it.key == key }
        if (i < 0 || (i == chosen && views[i]?.isFocused == true)) return
        chosen = i
        motion.snap(i, false)
    }

    /** A logo or picture came for what it shows. */
    fun redraw() {
        for (v in views) v?.invalidate()
    }

    val moving: Boolean get() = motion.moving

    fun settle() = motion.settle()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        title.measure(MeasureSpec.makeMeasureSpec((listener.across - pageX).coerceAtLeast(0), MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
        strip.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cardH, MeasureSpec.EXACTLY))
        setMeasuredDimension(w, bandHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        title.layout(pageX, 0, pageX + title.measuredWidth, title.measuredHeight)
        strip.layout(pageX, stripTop, pageX + strip.measuredWidth, stripTop + cardH)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        // A software drawing (the page glass copy) leaves out what it can't show ([SoftCull]).
        if (SoftCull.skip(canvas, child, spill)) return false
        return super.drawChild(canvas, child, drawingTime)
    }

    /** The cards, each laid out at the left and put in its place by translation alone. */
    private class Strip(context: Context) : ViewGroup(context) {
        init {
            clipChildren = false
            clipToPadding = false
        }

        /** [v] comes in as the row moves: measured and laid out here, so the page isn't. */
        fun add(v: View, w: Int, h: Int) {
            addViewInLayout(v, -1, LayoutParams(w, h), true)
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
            for (i in 0 until childCount) getChildAt(i).let { v ->
                v.measure(MeasureSpec.makeMeasureSpec(v.layoutParams.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(v.layoutParams.height, MeasureSpec.EXACTLY))
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            for (i in 0 until childCount) getChildAt(i).let { it.layout(0, 0, it.measuredWidth, it.measuredHeight) }
        }
    }
}

/**
 * The page's rows, one under the other, in the order given ([arrange]) and not the order they were made in: a row that
 * comes or goes never touches the one with focus. Moved as a whole by its translation.
 */
@SuppressLint("ViewConstructor")
class SportsList(context: Context) : ViewGroup(context) {

    var rows: List<SportsRow> = emptyList()
        private set
    private var tops = IntArray(0)

    /** The bottom of the last row, px. */
    var total = 0
        private set

    init {
        clipChildren = false
        clipToPadding = false
    }

    /** The rows shown are [next], top to bottom; the others go. Their places are known at once. */
    fun arrange(next: List<SportsRow>) {
        for (r in rows) if (r !in next) removeView(r)
        for (r in next) if (r.parent !== this) addView(r)
        rows = next
        var y = 0
        tops = IntArray(next.size) { i -> y.also { y += next[i].bandHeight } }
        total = y
        requestLayout()
    }

    fun top(i: Int): Int = tops.getOrElse(i) { 0 }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        for (r in rows) r.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(r.bandHeight, MeasureSpec.EXACTLY))
        // Taller than the room it moves in: the parent's limit doesn't apply.
        setMeasuredDimension(w, total)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for ((i, row) in rows.withIndex()) row.layout(0, tops[i], row.measuredWidth, tops[i] + row.measuredHeight)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (SoftCull.skip(canvas, child, 0f)) return false
        return super.drawChild(canvas, child, drawingTime)
    }
}
