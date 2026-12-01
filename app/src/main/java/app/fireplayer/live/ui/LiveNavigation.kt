package app.fireplayer.live.ui

/** Edge-only wrapping: let Android handle movement inside the row. */
internal object LiveControlWrap {
    fun target(count: Int, at: Int, left: Boolean, fresh: Boolean): Int? {
        if (count < 1 || at !in 0 until count) return null
        if (!(left && at == 0 || !left && at == count - 1)) return null
        return if (!fresh) at else if (left) count - 1 else 0
    }
}

/** One previous accepted tune, in memory only. Recalling it makes the channel left the next recall target. */
internal class PreviousChannel<K> {
    private var previous: K? = null

    /** Called only after the player accepts a tune; refused changes leave the pair intact. */
    fun tuned(from: K?, to: K) {
        if (from == null) previous = null
        else if (from != to) previous = from
    }

    fun target(current: K): K? = previous?.takeUnless { it == current }
}
