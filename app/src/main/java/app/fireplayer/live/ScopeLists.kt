package app.fireplayer.live

/**
 * The guide's channel lists kept in memory while the Live TV page lives, so a list already read isn't read again:
 * going back to a group looked at a moment ago, the playing channel's group for Channel ▲ / ▼ when the guide shows the
 * same one, coming back to the tab. Each list is kept with the count of list writes it was read at ([version],
 * [LiveDb.listChanges]); asked for at another count, nothing kept is any good and it all goes.
 *
 * Bounded, because a big playlist's list is megabytes: the last [smallKept] lists of up to [smallMax] channels (fewer
 * when they hold more than [smallTotal] between them), and the last one longer than that. A list made of others one
 * after another (every playlist's) is kept with where each part lies in it ([putWithParts]): while it's kept, a part
 * is served from it as a view, not read again or held twice. Pure (no Android), any thread.
 *
 * [keyOf]: each entry's key, for the row index of a long list ([rowIndexOf]); null: no index is made.
 */
class ScopeLists<K : Any, T>(
    private val smallMax: Int = SMALL_MAX,
    private val smallKept: Int = SMALL_KEPT,
    private val smallTotal: Int = SMALL_TOTAL,
    private val keyOf: ((T) -> Any)? = null,
) {
    private var version = 0
    /** Lists of up to [smallMax] entries, the one used last at the end. */
    private val small = LinkedHashMap<K, List<T>>(16, 0.75f, true)
    private var bigKey: K? = null
    private var big: List<T>? = null
    /** Where each of [big]'s parts lies in it (empty unless it was kept with its parts), and the view served for each. */
    private val parts = HashMap<K, IntRange>()
    private val views = HashMap<K, List<T>>()
    /** [big]'s row index ([rowIndex]; null when it has none). */
    private var bigIndex: Map<Any, Int>? = null

    /**
     * [key]'s list as read at [version], or null when it isn't kept (or was read at another count). A part of the
     * long list kept with its parts is a view of it, the same one each time.
     */
    @Synchronized
    fun get(key: K, version: Int): List<T>? {
        if (version != this.version) return null
        if (key == bigKey) return big
        small[key]?.let { return it }
        val union = big ?: return null
        val range = parts[key] ?: return null
        return views.getOrPut(key) { union.subList(range.first, range.last + 1) }
    }

    /** Keeps [list], read at [version], for [key]. */
    fun put(key: K, version: Int, list: List<T>) = putWithParts(key, version, list, emptyMap())

    /**
     * Keeps [list], read at [version], for [key], with where each of the lists it's made of lies in it ([parts]):
     * those are served from it while it's kept. A long list's row index is made here, before it's stored (the
     * caller's thread: the guide's, never the screen's).
     */
    fun putWithParts(key: K, version: Int, list: List<T>, parts: Map<K, IntRange>) {
        val keyOf = keyOf
        val index = if (keyOf != null && list.size > smallMax) rowIndex(object : AbstractList<Any>() {
            override val size get() = list.size
            override fun get(index: Int): Any = keyOf(list[index])
        }) else null
        store(key, version, list, parts, index)
    }

    /**
     * [list]'s row index (its entries' keys to their rows) when it's the long list kept and has one, or a long part
     * of it served as a view ([get]): then the long list's own index, its rows counted from the part's start (no index
     * made or held twice). Else null. A part's keys are taken to be in no other part (each is a playlist of its own).
     */
    @Synchronized
    fun rowIndexOf(list: List<T>): Map<Any, Int>? {
        if (list === big) return bigIndex
        val whole = bigIndex ?: return null
        if (list.size <= INDEX_OVER) return null
        for ((key, view) in views) {
            if (view !== list) continue
            val range = parts[key] ?: return null
            return PartIndex(whole, range.first, view.size)
        }
        return null
    }

    /** [whole]'s rows from [first] on, [rows] of them, counted from there. Only looked up by key. */
    private class PartIndex(private val whole: Map<Any, Int>, private val first: Int, private val rows: Int) : AbstractMap<Any, Int>() {
        override fun get(key: Any): Int? = whole[key]?.let { it - first }?.takeIf { it in 0 until rows }
        override fun containsKey(key: Any): Boolean = get(key) != null
        override val entries: Set<Map.Entry<Any, Int>>
            get() = whole.entries.filter { it.value - first in 0 until rows }
                .mapTo(LinkedHashSet()) { java.util.AbstractMap.SimpleImmutableEntry(it.key, it.value - first) }
    }

    @Synchronized
    private fun store(key: K, version: Int, list: List<T>, withParts: Map<K, IntRange>, index: Map<Any, Int>?) {
        if (version != this.version) {
            clear()
            this.version = version
        }
        if (key == bigKey) dropBig()
        small.remove(key)
        if (list.size > smallMax) {
            dropBig()
            bigKey = key
            big = list
            bigIndex = index
            parts.putAll(withParts)
            return
        }
        small[key] = list
        // The ones used longest ago go first; never the one just kept (the last).
        var total = small.values.sumOf { it.size }
        val oldest = small.entries.iterator()
        while ((small.size > smallKept || total > smallTotal) && small.size > 1) {
            total -= oldest.next().value.size
            oldest.remove()
        }
    }

    @Synchronized
    fun clear() {
        small.clear()
        dropBig()
    }

    /** The long list goes, and its parts and row index with it. */
    private fun dropBig() {
        bigKey = null
        big = null
        bigIndex = null
        parts.clear()
        views.clear()
    }

    /** How many lists are kept (for tests). */
    @get:Synchronized
    val size: Int get() = small.size + if (big != null) 1 else 0

    companion object {
        /** A group or a favorites list; longer than this is a playlist's whole list, of which one is kept. */
        const val SMALL_MAX = 2_000
        const val SMALL_KEPT = 8
        const val SMALL_TOTAL = 6_000
        /** A list longer than this gets a row index: finding a row by its key then needs no walk down the list. */
        const val INDEX_OVER = 5_000

        /** Each key's row in [keys] (the first, if one is there twice), or null for a list of [INDEX_OVER] or fewer. */
        fun <R : Any> rowIndex(keys: List<R>): Map<R, Int>? {
            if (keys.size <= INDEX_OVER) return null
            val index = HashMap<R, Int>(keys.size * 4 / 3 + 1)
            for (i in keys.indices) index.putIfAbsent(keys[i], i)
            return index
        }
    }
}
