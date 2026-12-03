package app.fireplayer.vod.ui

import android.view.View
import android.view.ViewGroup
import kotlin.math.floor

/**
 * Where a moving column or strip sits in the part of the screen that shows it (hardware culling, [VisibleSpan]): the
 * nearest parent that clips its children, and how far the moving view's content starts into it.
 */
internal object CullPlace {
    /** The nearest parent that clips its children: nothing of [v] outside it can show. Null: none. */
    fun clipper(v: View): ViewGroup? {
        var p = v.parent
        while (p is ViewGroup) {
            if (p.clipChildren) return p
            p = p.parent
        }
        return null
    }

    /**
     * How far into [clipper]'s shown part [v]'s content starts, px, down ([vertical]) or across, with [v]'s own
     * translation left out (that is the scroll) and every view's between them counted.
     */
    fun offsetIn(v: View, clipper: View, vertical: Boolean): Int {
        var off = if (vertical) v.top.toFloat() else v.left.toFloat()
        var p = v.parent as? View
        while (p != null) {
            off -= if (vertical) p.scrollY else p.scrollX
            if (p === clipper) break
            off += if (vertical) p.top + p.translationY else p.left + p.translationX
            p = p.parent as? View
        }
        return floor(off).toInt()
    }
}
