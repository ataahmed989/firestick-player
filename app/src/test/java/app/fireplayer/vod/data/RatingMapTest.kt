package app.fireplayer.vod.data

import app.fireplayer.vod.Kind
import app.fireplayer.vod.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class RatingMapTest {

    /** A [RatingStore] in memory that counts its reads and writes. */
    class MemoryRatingStore : RatingStore {
        val rows = HashMap<String, Pair<String, Long>>()
        var reads = 0
        var writes = 0

        @Synchronized
        override fun rating(key: String): Pair<String, Long>? {
            reads++
            return rows[key]
        }

        @Synchronized
        override fun putRatings(rows: List<Triple<String, String, Long>>) {
            writes++
            rows.forEach { (k, r, at) -> this.rows[k] = r to at }
        }
    }

    private val day = 24 * 3600_000L
    private var now = 1000 * day
    private val store = MemoryRatingStore()
    private val direct = Executor { it.run() }
    private val map = RatingMap(store, { now }, direct)

    @Test
    fun putThenGet() {
        map.put(listOf("m|1", "m|tt1"), "PG")
        assertEquals(1, store.writes)
        assertEquals("PG" to now, store.rows["m|1"])
        assertEquals("PG" to now, store.rows["m|tt1"])
        assertEquals("PG", map.get("m|1"))
        assertEquals("PG", map.get("m|tt1"))
        // From memory: the store isn't read.
        assertEquals(0, store.reads)
    }

    @Test
    fun aStoredRatingIsReadOnce() {
        store.rows["s|9"] = "TV-Y" to now - day
        assertEquals("TV-Y", map.get("s|9"))
        assertEquals("TV-Y", map.get("s|9"))
        assertEquals(1, store.reads)
        // None stored: read once too.
        assertNull(map.get("s|8"))
        assertNull(map.get("s|8"))
        assertEquals(2, store.reads)
        map.put(listOf("s|8"), "")
        assertEquals("", map.get("s|8"))
    }

    @Test
    fun anOldRatingCountsAsNone() {
        store.rows["m|1"] = "PG" to now - 61 * day
        store.rows["m|2"] = "" to now - 8 * day
        store.rows["m|3"] = "" to now - 6 * day
        assertNull(map.get("m|1"))
        assertNull(map.get("m|2"))
        assertEquals("", map.get("m|3"))
        map.put(listOf("m|1"), "G")
        assertEquals("G", map.get("m|1"))
        now += 61 * day
        assertNull(map.get("m|1"))
    }

    @Test
    fun noKeysNoWrite() {
        map.put(emptyList(), "PG")
        assertEquals(0, store.writes)
    }

    @Test
    fun aFailedLookUpWaitsTenMinutes() {
        assertFalse(map.failedLately("m|1"))
        map.failed("m|1")
        assertTrue(map.failedLately("m|1"))
        now += KidsRules.FAILED_RETRY_MS - 1
        assertTrue(map.failedLately("m|1"))
        now += 1
        assertFalse(map.failedLately("m|1"))
        // A rating found clears it.
        map.failed("m|2")
        map.put(listOf("m|2"), "PG")
        assertFalse(map.failedLately("m|2"))
    }

    @Test
    fun aFailureWaitsAsLongAsItsKindAndTryAgainClearsIt() {
        map.failed("m|1", KidsRules.UNREACHABLE_RETRY_MS)
        map.failed("m|2")
        now += KidsRules.UNREACHABLE_RETRY_MS
        assertFalse(map.failedLately("m|1"))
        assertTrue(map.failedLately("m|2"))
        map.clearFailed()
        assertFalse(map.failedLately("m|2"))
    }

    @Test
    fun peekNeverReadsTheStore() {
        store.rows["m|1"] = "PG" to now
        assertNull(map.peek("m|1"))
        assertEquals(0, store.reads)
        assertEquals("PG", map.get("m|1"))
        assertEquals("PG", map.peek("m|1"))
        assertEquals(1, store.reads)
        // Kept too long: none, as get says.
        now += KidsRules.FOUND_KEPT_MS
        assertNull(map.peek("m|1"))
        map.put(listOf("m|2"), "R")
        assertEquals("R", map.peek("m|2"))
    }

    @Test
    fun passedByTitleOrItsIds() {
        val standIn = Title("tmdb:movie:5", Kind.MOVIE, "Five", tmdbId = 5)
        assertFalse(map.passed(standIn))
        map.pass(standIn)
        assertTrue(map.passed(standIn))
        // The same film once its IMDb id is found.
        assertTrue(map.passed(Title("tt5", Kind.MOVIE, "Five", tmdbId = 5)))
        assertFalse(map.passed(Title("tt5", Kind.SERIES, "Five", tmdbId = 5)))
        assertFalse(map.passed(Title("tt6", Kind.MOVIE, "Six")))
        // Nothing passed is stored.
        assertEquals(0, store.writes)
    }
}
