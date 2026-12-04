package app.fireplayer.vod.ui

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Which part of a moving column or strip of cards can show (pure, unit-tested). A page's column ([PageColumn]) and a
 * row's strip ([CardStrip]) are much longer than the screen and moved by translation alone; only what lies near the
 * part their clipping parent shows is drawn ([PageColumn.dispatchDraw]). The scroll is cut into buckets of [step] px:
 * what's drawn is recorded again only when the scroll enters another bucket, and the window drawn holds everything the
 * clipper shows for any scroll in that bucket, [margin] px more on each side.
 *
 * Here a scroll is -translation: how far the content has moved up (or left).
 *
 * [captureClip] is the page glass's: the part of its small picture a copy has to draw so that what a window shows of it
 * is exactly what a whole copy would give ([app.fireplayer.ui.PageGlass]).
 */
object VisibleSpan {
    /** The bucket [scroll] px is in: floored, so a scroll back past 0 is bucket -1. */
    fun bucket(scroll: Float, step: Int): Int = floor(scroll / step).toInt()

    /**
     * Where the window drawn starts, in the parent's content px, for any scroll in [bucket]: the clipper's start seen
     * from the content at the bucket's least scroll, [margin] before it. [offsetInClipper]: where the content's 0 lies
     * in the clipper with no scroll.
     */
    fun windowStart(bucket: Int, step: Int, offsetInClipper: Int, margin: Int): Int =
        bucket * step - offsetInClipper - margin

    /** Where it ends (not included): the clipper's end at the bucket's largest scroll, [margin] after it. */
    fun windowEnd(bucket: Int, step: Int, offsetInClipper: Int, clipperSize: Int, margin: Int): Int =
        (bucket + 1) * step - offsetInClipper + clipperSize + margin

    /** Whether the span [start, end) lies wholly outside the window [winStart, winEnd) (touching counts as outside). */
    fun outside(start: Int, end: Int, winStart: Int, winEnd: Int): Boolean = end <= winStart || start >= winEnd

    /**
     * The small picture's px [start, end) to draw for a span of screen px [start, end), at [scale] small px per screen
     * px, widened by [outset] small px each way and kept within [0, size].
     */
    fun captureClip(start: Int, end: Int, scale: Float, outset: Int, size: Int): IntArray =
        intArrayOf(
            max(0, floor(start * scale).toInt() - outset),
            min(size, ceil(end * scale).toInt() + outset),
        )
}
