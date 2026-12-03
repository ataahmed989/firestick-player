package app.fireplayer.live

import app.fireplayer.profiles.GroupRef
import app.fireplayer.profiles.Profile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A kids profile's Live TV: only its chosen groups. */
class LiveLimitTest {

    private val limit = LiveLimit(setOf(GroupRef("p1", "g1"), GroupRef("p1", "g3"), GroupRef("p2", "g9")))

    private fun ch(pl: String, id: String, group: String?, position: Int = 0) =
        Channel(pl, id, position + 1, "Channel $id", null, group, "", null, position = position)

    private fun pl(id: String, position: Int) = Playlist(id, "Playlist $id", PlaylistKind.M3U, "", position = position)

    private fun group(pl: String, id: String, position: Int) = ChannelGroup(pl, id, "Group $id", position)

    @Test
    fun allows() {
        assertTrue(limit.allows("p1", "g1"))
        assertTrue(limit.allows("p2", "g9"))
        assertFalse(limit.allows("p1", "g9"))
        assertFalse(limit.allows("p3", "g1"))
        // A channel in no group is never one.
        assertFalse(limit.allows("p1", null))
        assertTrue(limit.allows(ch("p1", "c1", "g3")))
        assertFalse(limit.allows(ch("p1", "c2", "g2")))
        assertFalse(limit.allows(ch("p1", "c3", null)))
        // Nothing chosen: nothing.
        assertFalse(LiveLimit(emptySet()).allows("p1", "g1"))
    }

    @Test
    fun playlistsAndGroupsOf() {
        assertEquals(setOf("p1", "p2"), limit.playlists)
        assertEquals(setOf("g1", "g3"), limit.groupsOf("p1"))
        assertEquals(setOf("g9"), limit.groupsOf("p2"))
        assertEquals(emptySet<String>(), limit.groupsOf("p3"))
    }

    @Test
    fun column() {
        val pls = listOf(pl("p2", 0), pl("p3", 1), pl("p1", 2))
        val groups = mapOf(
            "p1" to listOf(group("p1", "g3", 0), group("p1", "g2", 1), group("p1", "g1", 2)),
            "p2" to listOf(group("p2", "g8", 0), group("p2", "g9", 1)),
            "p3" to listOf(group("p3", "g1", 0)),
        )
        val (shown, shownGroups) = limit.column(pls, groups)
        // The playlists' own order; one with nothing chosen goes.
        assertEquals(listOf("p2", "p1"), shown.map { it.id })
        assertEquals(setOf("p2", "p1"), shownGroups.keys)
        // Each one's chosen groups, in the order the column has them.
        assertEquals(listOf("g3", "g1"), shownGroups["p1"]!!.map { it.id })
        assertEquals(listOf("g9"), shownGroups["p2"]!!.map { it.id })
        // A chosen group no longer listed (renamed by the provider, or hidden) isn't shown.
        val (_, without) = limit.column(pls, groups + ("p2" to listOf(group("p2", "g8", 0))))
        assertEquals(emptyList<ChannelGroup>(), without["p2"])
    }

    @Test
    fun sqlClause() {
        val two = LiveLimit(setOf(GroupRef("p2", "g9"), GroupRef("p1", "g1")))
        val (sql, args) = two.sqlClause()!!
        assertEquals("((c.playlist_id = ? AND c.group_id = ?) OR (c.playlist_id = ? AND c.group_id = ?))", sql)
        // In one order whatever the set's.
        assertArrayEquals(arrayOf("p1", "g1", "p2", "g9"), args)
        val (none, noArgs) = LiveLimit(emptySet()).sqlClause()!!
        assertEquals("0", none)
        assertEquals(0, noArgs.size)
        val most = LiveLimit((1..LiveLimit.MAX_SQL_GROUPS).map { GroupRef("p", "g$it") }.toSet())
        assertEquals(LiveLimit.MAX_SQL_GROUPS * 2, most.sqlClause()!!.second.size)
        val past = LiveLimit((0..LiveLimit.MAX_SQL_GROUPS).map { GroupRef("p", "g$it") }.toSet())
        assertNull(past.sqlClause())
    }

    @Test
    fun mergeOrdersByPosition() {
        val a = listOf(ch("p1", "a", "g1", 4), ch("p1", "b", "g1", 9))
        val b = listOf(ch("p1", "c", "g3", 1), ch("p1", "d", "g3", 7))
        assertEquals(listOf("c", "a", "d", "b"), LiveLimit.merge(listOf(a, b)).map { it.id })
        assertEquals(emptyList<Channel>(), LiveLimit.merge(emptyList()))
    }

    @Test
    fun ofAndHidden() {
        val adult = Profile("1", "Sam")
        assertNull(LiveLimit.of(adult))
        assertFalse(LiveLimit.hidden(adult))
        // Not a kids profile: groups left from before count for nothing.
        assertNull(LiveLimit.of(adult.copy(liveGroups = listOf(GroupRef("p1", "g1")))))
        val kids = Profile("2", "Mia", kids = true)
        assertEquals(LiveLimit(emptySet()), LiveLimit.of(kids))
        assertTrue(LiveLimit.hidden(kids))
        assertTrue(LiveLimit.hidden(kids.copy(liveGroups = emptyList())))
        val chosen = kids.copy(liveGroups = listOf(GroupRef("p1", "g1"), GroupRef("p1", "g1")))
        assertFalse(LiveLimit.hidden(chosen))
        assertEquals(LiveLimit(setOf(GroupRef("p1", "g1"))), LiveLimit.of(chosen))
    }
}
