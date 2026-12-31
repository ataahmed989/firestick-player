package app.fireplayer.live.ui

import app.fireplayer.live.ChannelKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list a channel was launched from in Search or a game: followed in full screen, forgotten by the guide. */
class LaunchListTest {

    private fun key(id: String, playlist: String = "p") = ChannelKey(playlist, id)
    private val results = listOf(key("a"), key("b", "q"), key("c"))

    private fun list(chosen: ChannelKey = key("a")) = LaunchList.of("lakers", results, chosen, LaunchList.Source.SEARCH)!!

    @Test fun itKeepsTheOrderShownAndEachChannelOnce() {
        val l = LaunchList.of("lakers", listOf(key("a"), key("a", "q"), key("a"), key("b")), key("b"), LaunchList.Source.SEARCH)!!
        // The same id in another playlist is another channel.
        assertEquals(listOf(key("a"), key("a", "q"), key("b")), l.keys)
        assertEquals("lakers", l.label)
    }

    @Test fun oneThatIsntInItMakesNone() {
        assertNull(LaunchList.of("lakers", results, key("zz"), LaunchList.Source.SEARCH))
        assertNull(LaunchList.of("lakers", emptyList(), key("a"), LaunchList.Source.SEARCH))
    }

    @Test fun aSingleResultIsAListOfOne() {
        assertEquals(1, LaunchList.of("x", listOf(key("a")), key("a"), LaunchList.Source.GAME)!!.keys.size)
    }

    @Test fun itsHeadingSaysWhereItCameFrom() {
        assertEquals("Search · lakers", list().header)
        assertEquals("Lakers vs Cavaliers · 7:30 PM", LaunchList.of("Lakers vs Cavaliers · 7:30 PM", results, key("a"), LaunchList.Source.GAME)!!.header)
    }

    @Test fun aLaterEditOfTheResultsDoesntReachIt() {
        val shown = results.toMutableList()
        val l = LaunchList.of("lakers", shown, key("a"), LaunchList.Source.SEARCH)!!
        shown.clear()
        assertEquals(results, l.keys)
    }

    @Test fun aLaunchIsFollowedWhileItsChannelsPlay() {
        val nav = LaunchNav()
        assertNull(nav.active)
        val l = list()
        nav.tuned(key("a"), l)
        assertSame(l, nav.active)
        // Channel up and down, the list over the picture, the previous channel: all within it.
        nav.tuned(key("b", "q"))
        nav.tuned(key("c"))
        assertSame(l, nav.active)
    }

    @Test fun aTuneThatWasRefusedChangesNothing() {
        // Refused, tuned() isn't called: the list followed before stays the one.
        val nav = LaunchNav()
        val first = list()
        nav.tuned(key("a"), first)
        list(key("c"))
        assertSame(first, nav.active)
    }

    @Test fun aChannelOutsideItEndsIt() {
        val nav = LaunchNav()
        nav.tuned(key("a"), list())
        nav.tuned(key("elsewhere"))
        assertNull(nav.active)
        // Back on one of its channels: it doesn't come back.
        nav.tuned(key("a"))
        assertNull(nav.active)
    }

    @Test fun oneOfItsChannelsPickedInAGroupFollowsThatGroup() {
        val nav = LaunchNav()
        nav.tuned(key("a"), list())
        nav.tuned(key("b", "q"), elsewhere = true)
        assertNull(nav.active)
    }

    @Test fun anotherLaunchReplacesIt() {
        val nav = LaunchNav()
        nav.tuned(key("a"), list())
        val second = LaunchList.of("news", listOf(key("n"), key("a")), key("a"), LaunchList.Source.SEARCH)!!
        nav.tuned(key("a"), second)
        assertSame(second, nav.active)
    }

    @Test fun theGuideForgetsItForGood() {
        val nav = LaunchNav()
        nav.tuned(key("a"), list())
        nav.tuned(key("b", "q"))
        assertTrue(nav.clear())
        assertNull(nav.active)
        assertFalse(nav.clear())
        // Full screen again on the same channel, another one, Back: still none.
        nav.tuned(key("b", "q"))
        nav.tuned(key("a"))
        assertNull(nav.active)
    }
}
