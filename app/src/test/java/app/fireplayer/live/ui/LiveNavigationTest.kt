package app.fireplayer.live.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveNavigationTest {
    @Test fun bothEndsWrapForMainAndExtraRows() {
        // Main at live, main with catch-up buttons, and the additional row.
        for (count in listOf(4, 6, 9)) {
            assertEquals(count - 1, LiveControlWrap.target(count, 0, left = true, fresh = true))
            assertEquals(0, LiveControlWrap.target(count, count - 1, left = false, fresh = true))
            assertNull(LiveControlWrap.target(count, 1, left = true, fresh = true))
            assertNull(LiveControlWrap.target(count, 1, left = false, fresh = true))
        }
    }

    @Test fun heldDirectionsStayAtTheEdgeAndMissingFocusDoesNothing() {
        assertEquals(0, LiveControlWrap.target(4, 0, left = true, fresh = false))
        assertEquals(3, LiveControlWrap.target(4, 3, left = false, fresh = false))
        assertNull(LiveControlWrap.target(4, -1, left = true, fresh = true))
        assertNull(LiveControlWrap.target(0, 0, left = false, fresh = true))
        assertEquals(0, LiveControlWrap.target(1, 0, left = false, fresh = true))
    }

    @Test fun recallAlternatesBetweenTheSameTwoChannels() {
        val recall = PreviousChannel<String>()
        recall.tuned(null, "A")
        assertNull(recall.target("A"))
        recall.tuned("A", "B")
        assertEquals("A", recall.target("B"))
        repeat(3) {
            recall.tuned("B", "A")
            assertEquals("B", recall.target("A"))
            recall.tuned("A", "B")
            assertEquals("A", recall.target("B"))
        }
    }

    @Test fun retriesDoNotReplacePreviousAndANewChannelReplacesThePair() {
        val recall = PreviousChannel<String>()
        recall.tuned(null, "A")
        recall.tuned("A", "B")
        recall.tuned("B", "B")
        assertEquals("A", recall.target("B"))
        recall.tuned("B", "C")
        assertEquals("B", recall.target("C"))
        // A fresh session, including return from multiview, starts without an unrelated previous channel.
        recall.tuned(null, "D")
        assertNull(recall.target("D"))
    }
}
