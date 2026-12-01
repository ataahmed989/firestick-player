package app.fireplayer.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The guide's lists kept in memory: what is kept, for how long, and what a write does to them. */
class ScopeListsTest {

    private fun list(n: Int) = List(n) { it }

    @Test fun aListIsKeptForTheCountOfWritesItWasReadAt() {
        val lists = ScopeLists<String, Int>()
        val group = list(40)
        lists.put("group", 7, group)
        assertSame(group, lists.get("group", 7))
        // Something was written since (a star, a playlist update): what was read before is no good.
        assertNull(lists.get("group", 8))
        // And asked at an older count than it was read at, it isn't that count's list either.
        assertNull(lists.get("group", 6))
        assertNull(lists.get("other", 7))
    }

    @Test fun nothingIsKeptBeforeTheFirstRead() {
        val lists = ScopeLists<String, Int>()
        assertNull(lists.get("group", 0))
        assertEquals(0, lists.size)
    }

    @Test fun aNewCountDropsEverythingReadAtTheOldOne() {
        val lists = ScopeLists<String, Int>()
        lists.put("a", 1, list(10))
        lists.put("b", 1, list(10))
        lists.put("all", 1, list(30_000))
        assertEquals(3, lists.size)
        val fresh = list(12)
        lists.put("a", 2, fresh)
        assertEquals(1, lists.size)
        assertSame(fresh, lists.get("a", 2))
        assertNull(lists.get("b", 2))
        assertNull(lists.get("all", 2))
        // The old count's lists don't come back with the old count.
        assertNull(lists.get("b", 1))
    }

    @Test fun onlyTheLastLongListIsKept() {
        val lists = ScopeLists<String, Int>(smallMax = 100)
        val one = list(30_000)
        val two = list(2_000)
        lists.put("playlist one", 1, one)
        assertSame(one, lists.get("playlist one", 1))
        lists.put("playlist two", 1, two)
        assertNull(lists.get("playlist one", 1))
        assertSame(two, lists.get("playlist two", 1))
        assertEquals(1, lists.size)
    }

    @Test fun theSmallListsUsedLongestAgoGoFirst() {
        val lists = ScopeLists<String, Int>(smallMax = 100, smallKept = 3, smallTotal = 1_000)
        lists.put("a", 1, list(10))
        lists.put("b", 1, list(10))
        lists.put("c", 1, list(10))
        // "a" is looked at again: "b" is now the one used longest ago.
        lists.get("a", 1)
        lists.put("d", 1, list(10))
        assertNull(lists.get("b", 1))
        assertEquals(10, lists.get("a", 1)?.size)
        assertEquals(10, lists.get("c", 1)?.size)
        assertEquals(10, lists.get("d", 1)?.size)
    }

    @Test fun theSmallListsStayWithinTheirTotal() {
        val lists = ScopeLists<String, Int>(smallMax = 100, smallKept = 8, smallTotal = 250)
        lists.put("a", 1, list(100))
        lists.put("b", 1, list(100))
        lists.put("c", 1, list(100))
        // 300 channels between them is over 250: the oldest goes.
        assertNull(lists.get("a", 1))
        assertEquals(2, lists.size)
        // One list over the total by itself is still kept (the one just read is never dropped).
        val alone = ScopeLists<String, Int>(smallMax = 100, smallKept = 8, smallTotal = 50)
        alone.put("a", 1, list(80))
        assertEquals(80, alone.get("a", 1)?.size)
    }

    @Test fun aListReadAgainReplacesItsOldCopyWhateverItsSize() {
        val lists = ScopeLists<String, Int>(smallMax = 100)
        lists.put("group", 1, list(500))
        // The same key, now short (channels were hidden): it isn't kept twice.
        val short = list(20)
        lists.put("group", 1, short)
        assertSame(short, lists.get("group", 1))
        assertEquals(1, lists.size)
        val long = list(700)
        lists.put("group", 1, long)
        assertSame(long, lists.get("group", 1))
        assertEquals(1, lists.size)
    }

    /** Two playlists' lists one after another, kept with where each lies. */
    private class Row(val n: Int)

    private fun union(lists: ScopeLists<String, Row>, version: Int = 1): List<Row> {
        val all = ArrayList<Row>()
        repeat(30_000) { all.add(Row(it)) }
        lists.putWithParts("all", version, all, mapOf("one" to (0 until 10_000), "two" to (10_000 until 30_000)))
        return all
    }

    @Test fun aPlaylistIsServedFromTheHeldUnionAsAView() {
        val lists = ScopeLists<String, Row>()
        val all = union(lists)
        val two = lists.get("two", 1)!!
        assertEquals(20_000, two.size)
        // The same rows, not copies: the part is the union seen through a window.
        assertSame(all[10_000], two[0])
        assertSame(all[29_999], two[19_999])
        assertEquals(10_000, lists.get("one", 1)!!.size)
        // The same view each time (the guide can tell its list is unchanged).
        assertSame(two, lists.get("two", 1))
        assertEquals(1, lists.size)
    }

    @Test fun withoutTheUnionAPlaylistIsReadAlone() {
        val lists = ScopeLists<String, Row>()
        assertNull(lists.get("one", 1))
        union(lists)
        // Another long list takes the union's place: its parts go with it.
        lists.put("other", 1, List(5_000) { Row(it) })
        assertNull(lists.get("one", 1))
        assertNull(lists.get("all", 1))
    }

    @Test fun partsGoWithTheUnionOnChange() {
        val lists = ScopeLists<String, Row>()
        union(lists)
        assertNull(lists.get("one", 2))
        lists.put("group", 2, listOf(Row(1)))
        assertNull(lists.get("one", 2))
        assertNull(lists.get("one", 1))
    }

    @Test fun rowIndexOnlyForLongLists() {
        assertNull(ScopeLists.rowIndex(List(5_000) { "k$it" }))
        val keys = List(20_000) { "k${(it * 7919) % 20_000}" }
        val index = ScopeLists.rowIndex(keys)!!
        for (k in listOf("k0", "k1", "k7919", "k19999", keys[12_345])) assertEquals(keys.indexOf(k), index[k])
        // A key there twice: its first row, as a walk down the list finds it.
        val twice = List(6_000) { "k${it % 5_500}" }
        assertEquals(10, ScopeLists.rowIndex(twice)!!["k10"])
    }

    @Test fun aLongListKeptCarriesItsRowIndexUntilItGoes() {
        val lists = ScopeLists<String, Row>(keyOf = { it.n })
        val all = union(lists)
        val index = lists.rowIndexOf(all)!!
        assertEquals(12_345, index[12_345])
        // Not for a list that isn't one kept (an equal copy).
        assertNull(lists.rowIndexOf(ArrayList(all)))
        lists.clear()
        assertNull(lists.rowIndexOf(all))
    }

    @Test fun aLongPlaylistServedFromTheUnionHasItsRowIndexToo() {
        val lists = ScopeLists<String, Row>(keyOf = { it.n })
        val all = ArrayList<Row>()
        repeat(33_000) { all.add(Row(it)) }
        lists.putWithParts("all", 1, all, mapOf("one" to (0 until 10_000), "two" to (10_000 until 30_000), "three" to (30_000 until 33_000)))
        val two = lists.get("two", 1)!!
        val index = lists.rowIndexOf(two)!!
        // Its own rows, counted from its start; another playlist's channel isn't in it.
        for (row in listOf(0, 1, 2_345, 19_999)) assertEquals(row, index[two[row].n])
        assertNull(index[5])
        assertNull(index[30_000])
        assertEquals(two.indexOf(two[7_777]), index[two[7_777].n])
        assertEquals(9_999, lists.rowIndexOf(lists.get("one", 1)!!)!![9_999])
        // A short part is walked, as any short list; an equal copy of a part isn't the part.
        assertNull(lists.rowIndexOf(lists.get("three", 1)!!))
        assertNull(lists.rowIndexOf(ArrayList(two)))
        // Gone with the union.
        lists.clear()
        assertNull(lists.rowIndexOf(two))
    }

    @Test fun clearLetsGoOfEverything() {
        val lists = ScopeLists<String, Int>()
        lists.put("a", 3, list(10))
        lists.put("all", 3, list(30_000))
        lists.clear()
        assertEquals(0, lists.size)
        assertNull(lists.get("a", 3))
        assertNull(lists.get("all", 3))
    }
}
