package app.fireplayer.playback

/**
 * A value worked out from one object and kept while that same object (by identity, not equality) is asked about
 * again: the live player's caption and sound lists, made once per Tracks rather than on every status. Holds only the
 * last object; [clear] lets go of it. Pure.
 */
class SameInstance<K : Any, V>(private val make: (K) -> V) {
    private var key: K? = null
    private var value: V? = null

    @Suppress("UNCHECKED_CAST")
    fun of(k: K): V {
        if (k === key) return value as V
        val v = make(k)
        key = k
        value = v
        return v
    }

    fun clear() {
        key = null
        value = null
    }
}
