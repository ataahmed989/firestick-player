package app.fireplayer.vod.ui

/**
 * The borderless banner's clear edges ([HeaderArt.setClearFades]): a picture's alpha across its width and down its
 * height as gradient stops, eased as the app's other fades are ([VodSizes.FADE_ALPHAS] at [VodSizes.FADE_STOPS]).
 * Without Android types, so it's unit-tested.
 */
internal object ArtEdges {

    /**
     * Across: clear at the left edge to whole over [left] of the width, whole, then back to clear over the last
     * [right]; null when neither eases (the picture is drawn as it is). Alphas 0-255, stops 0-1, rising.
     */
    fun across(left: Float, right: Float): Pair<IntArray, FloatArray>? {
        val l = left.coerceIn(0f, 1f)
        val r = right.coerceIn(0f, 1f - l)
        if (l <= 0f && r <= 0f) return null
        val alphas = ArrayList<Int>()
        val stops = ArrayList<Float>()
        val n = VodSizes.FADE_STOPS.size
        if (l > 0f) {
            for (i in 0 until n) { alphas += VodSizes.FADE_ALPHAS[i]; stops += VodSizes.FADE_STOPS[i] * l }
        } else {
            alphas += 0xFF; stops += 0f
        }
        if (r > 0f) {
            val from = 1f - r
            // The left fade's last stop is whole already where the two meet.
            val start = if (stops.last() >= from) 1 else 0
            for (i in start until n) { alphas += VodSizes.FADE_ALPHAS[n - 1 - i]; stops += from + VodSizes.FADE_STOPS[i] * r }
        } else {
            alphas += 0xFF; stops += 1f
        }
        return alphas.toIntArray() to stops.toFloatArray()
    }

    /** Down: whole, then clear over the last [bottom] of the height; null for none. */
    fun down(bottom: Float): Pair<IntArray, FloatArray>? {
        val b = bottom.coerceIn(0f, 1f)
        if (b <= 0f) return null
        val n = VodSizes.FADE_STOPS.size
        val alphas = IntArray(n + 1)
        val stops = FloatArray(n + 1)
        alphas[0] = 0xFF
        stops[0] = 0f
        for (i in 0 until n) {
            alphas[i + 1] = VodSizes.FADE_ALPHAS[n - 1 - i]
            stops[i + 1] = 1f - b + VodSizes.FADE_STOPS[i] * b
        }
        return alphas to stops
    }
}
