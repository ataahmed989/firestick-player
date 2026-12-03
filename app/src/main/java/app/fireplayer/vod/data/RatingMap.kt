package app.fireplayer.vod.data

import app.fireplayer.vod.Title
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/** Where [RatingMap] keeps titles' US ratings (vod.db's `title_rating` on the TV). Any thread; writes come one at a time. */
interface RatingStore {
    /** The rating ("" for none) under [key] ([KidsRules.keys]) and when it was looked up (ms); null when never. */
    fun rating(key: String): Pair<String, Long>?

    /** Keeps each (key, rating, at). */
    fun putRatings(rows: List<Triple<String, String, Long>>)

    companion object {
        /** Keeps nothing: a repository that never meets a kids profile (and tests that don't ask). */
        val NONE: RatingStore = object : RatingStore {
            override fun rating(key: String): Pair<String, Long>? = null
            override fun putRatings(rows: List<Triple<String, String, Long>>) = Unit
        }
    }
}

/**
 * Titles' US ratings for kids profiles ([KidsRules]), shared by every profile (a title's rating is the same whoever
 * watches). A memory copy in front of [store], as [IdMap] has: reads go to the store once per key, writes go to
 * [writer] (only this map writes them). Only a kids profile ever asks, so nothing here is read or written for anyone
 * else.
 *
 * In memory only: look-ups that failed lately ([failedLately]: not asked again for a while, [KidsRules.retryAfter]) and
 * the titles a kids profile's rows let through while the app runs ([passed]).
 */
class RatingMap(private val store: RatingStore, private val clock: () -> Long, private val writer: Executor) {

    private val memory = ConcurrentHashMap<String, Pair<String, Long>>()
    /** When each failed look-up failed, and how long it waits. */
    private val failed = ConcurrentHashMap<String, Pair<Long, Long>>()
    private val passedTitles: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    /** The rating kept under [key] while it still counts ([KidsRules.fresh]); null when none. May read the store. */
    fun get(key: String): String? {
        val entry = memory[key] ?: run {
            val read = runCatching { store.rating(key) }.getOrNull() ?: NONE
            // Something put meanwhile wins.
            memory.putIfAbsent(key, read) ?: read
        }
        return counting(entry)
    }

    /** [get] from memory alone (main thread: never a read of the store); null when it isn't in memory. */
    fun peek(key: String): String? = memory[key]?.let(::counting)

    private fun counting(entry: Pair<String, Long>): String? {
        if (entry === NONE) return null
        val (rating, at) = entry
        return rating.takeIf { KidsRules.fresh(it, at, clock()) }
    }

    /** Keeps [rating] ("" for none) under each of [keys]: in memory at once, in the store on [writer]. */
    fun put(keys: List<String>, rating: String) {
        if (keys.isEmpty()) return
        val at = clock()
        keys.forEach {
            memory[it] = rating to at
            failed.remove(it)
        }
        val rows = keys.map { Triple(it, rating, at) }
        writer.execute { runCatching { store.putRatings(rows) } }
    }

    /** [key]'s look-up failed: not tried again for [retryMs] ([KidsRules.retryAfter]). */
    fun failed(key: String, retryMs: Long = KidsRules.FAILED_RETRY_MS) {
        failed[key] = clock() to retryMs
    }

    fun failedLately(key: String): Boolean = failed[key]?.let { (at, retry) -> clock() - at in 0 until retry } == true

    /** Every failed look-up may be tried again now (Try again). */
    fun clearFailed() {
        failed.clear()
    }

    /** A kids profile's row showed [title] while the app runs: kept by its [KidsRules.titleKey] and its rating keys. */
    fun pass(title: Title) {
        passedTitles += KidsRules.titleKey(title)
        passedTitles += KidsRules.keys(title)
    }

    /** Whether [title], or one with the same TMDB or IMDb id (a stand-in found), passed a kids profile's row lately. */
    fun passed(title: Title): Boolean = KidsRules.titleKey(title) in passedTitles || KidsRules.keys(title).any { it in passedTitles }

    private companion object {
        /** In memory only: the store had nothing (read once, not again until something is put). */
        val NONE = "" to Long.MIN_VALUE
    }
}
