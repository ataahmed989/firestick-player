package app.fireplayer.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The viewer's own groups of channels: their names, and what Assign Channels to Group stores when it's done. */
class SavedGroupsTest {

    private fun key(id: String, playlist: String = "p") = ChannelKey(playlist, id)

    @Test fun aNameIsTidiedAndNeverEmpty() {
        assertEquals("Family night", SavedGroups.name("  Family \n  night "))
        assertNull(SavedGroups.name("   "))
        assertNull(SavedGroups.name(""))
        assertEquals(SavedGroups.NAME_MAX, SavedGroups.name("x".repeat(200))!!.length)
    }

    @Test fun aNameInUseIsRefusedWhateverItsCase() {
        val groups = listOf(SavedGroup(SavedGroup.SPORTS, "Sports"), SavedGroup("a", "Family"))
        assertNull(SavedGroups.refusal(groups, "News"))
        assertNotNull(SavedGroups.refusal(groups, " family "))
        assertNotNull(SavedGroups.refusal(groups, "SPORTS"))
        // The lists beside them under All playlists.
        assertNotNull(SavedGroups.refusal(groups, "favorites"))
        assertNotNull(SavedGroups.refusal(groups, "All channels"))
        assertNotNull(SavedGroups.refusal(groups, "  "))
        // Renaming a group to its own name in another case is fine; to another's isn't.
        assertNull(SavedGroups.refusal(groups, "FAMILY", except = "a"))
        assertNotNull(SavedGroups.refusal(groups, "Family", except = SavedGroup.SPORTS))
    }

    @Test fun sportsIsThereFromTheStart() {
        assertEquals(listOf(SavedGroup(SavedGroup.SPORTS, "Sports")), SavedGroups.START)
    }

    @Test fun membersStartTickedAndNothingChanged() {
        val edit = MemberEdit(listOf(key("a"), key("b")))
        assertTrue(key("a") in edit)
        assertFalse(key("c") in edit)
        assertEquals(2, edit.count)
        assertFalse(edit.changed)
        assertEquals(listOf(key("a"), key("b")), edit.result())
    }

    @Test fun newOnesGoLastInTheOrderTickedAndTheOthersKeepTheirs() {
        val edit = MemberEdit(listOf(key("a"), key("b"), key("c")))
        assertTrue(edit.toggle(key("z")))
        assertFalse(edit.toggle(key("b")))
        assertTrue(edit.toggle(key("y")))
        assertEquals(4, edit.count)
        assertTrue(edit.changed)
        assertEquals(listOf(key("a"), key("c"), key("z"), key("y")), edit.result())
    }

    @Test fun untickedAndTickedAgainKeepsItsPlace() {
        val edit = MemberEdit(listOf(key("a"), key("b"), key("c")))
        edit.toggle(key("a"))
        edit.toggle(key("a"))
        assertFalse(edit.changed)
        assertEquals(listOf(key("a"), key("b"), key("c")), edit.result())
        // One added and taken out again isn't a change either.
        edit.toggle(key("n"))
        edit.toggle(key("n"))
        assertFalse(edit.changed)
    }

    @Test fun theSameIdInTwoPlaylistsIsTwoChannels() {
        val edit = MemberEdit(listOf(key("1", "p")))
        edit.toggle(key("1", "q"))
        assertEquals(listOf(key("1", "p"), key("1", "q")), edit.result())
        edit.toggle(key("1", "p"))
        assertEquals(listOf(key("1", "q")), edit.result())
    }

    @Test fun membersNotListedJustNowStayButArentCounted() {
        // One whose playlist dropped it for a while: it can't be seen, so it isn't counted, and Done doesn't lose it.
        val edit = MemberEdit(listOf(key("gone"), key("a")), unseen = setOf(key("gone"), key("other")))
        assertEquals(1, edit.count)
        edit.toggle(key("b"))
        assertEquals(2, edit.count)
        assertEquals(listOf(key("gone"), key("a"), key("b")), edit.result())
        edit.toggle(key("a"))
        assertEquals(listOf(key("gone"), key("b")), edit.result())
    }

    @Test fun aRepeatedMemberIsOne() {
        assertEquals(listOf(key("a"), key("b")), MemberEdit(listOf(key("a"), key("a"), key("b"))).result())
        assertFalse(MemberEdit(listOf(key("a"), key("a"))).changed)
    }
}
