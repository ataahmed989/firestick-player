package app.fireplayer.ui

import app.fireplayer.playback.SpareRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pictures' memory while nothing plays ([SpareRules.imageBudget]), and as it always was otherwise. */
class ImageBudgetTest {
    private val mib = 1L shl 20
    private val mark = 144L * mib

    @Test fun theBaseIsTheCacheAsItAlwaysWas() {
        assertEquals(12 shl 20, SpareRules.BASE_IMAGES)
        assertEquals(ImageLoader.BASE_BYTES, SpareRules.BASE_IMAGES)
        assertEquals(40 shl 20, SpareRules.MAX_IMAGES)
    }

    @Test fun noMoreThanTheBaseWithoutRoom() {
        assertEquals(SpareRules.BASE_IMAGES, SpareRules.imageBudget(mark + 128 * mib, mark))
        assertEquals(SpareRules.BASE_IMAGES, SpareRules.imageBudget(mark + 100 * mib, mark))
        assertEquals(SpareRules.BASE_IMAGES, SpareRules.imageBudget(mark, mark))
    }

    @Test fun aQuarterOfTheRoomOverTheLeastReachesTheMostAt240MiB() {
        // 128 MiB of room and 112 more: a quarter of the 112 is 28, on top of the 12.
        assertEquals(40 shl 20, SpareRules.imageBudget(mark + (128 + 112) * mib, mark))
        assertEquals((12 + 7) shl 20, SpareRules.imageBudget(mark + (128 + 28) * mib, mark))
    }

    @Test fun aHugeRoomStopsAtTheMost() {
        assertEquals(SpareRules.MAX_IMAGES, SpareRules.imageBudget(8L shl 30, mark))
        assertEquals(SpareRules.MAX_IMAGES, SpareRules.imageBudget(Long.MAX_VALUE / 2, 0L))
    }

    @Test fun lessFreeThanTheMarkIsTheBase() {
        assertEquals(SpareRules.BASE_IMAGES, SpareRules.imageBudget(mark - 50 * mib, mark))
        assertEquals(SpareRules.BASE_IMAGES, SpareRules.imageBudget(0L, mark))
        assertEquals(SpareRules.BASE_IMAGES, SpareRules.imageBudget(-1L, 0L))
    }

    @Test fun moreFreeNeverGivesLess() {
        var last = 0
        var free = 0L
        while (free <= 1L shl 30) {
            val b = SpareRules.imageBudget(free, mark)
            assertTrue("at ${free shr 20} MiB free", b >= last)
            assertTrue(b in SpareRules.BASE_IMAGES..SpareRules.MAX_IMAGES)
            last = b
            free += 3 * mib + 12345
        }
    }
}
