package app.fireplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class HdmiReturnTest {
    @Test fun initialDeviceListIsNotAReconnect() {
        val gate = HdmiReturn()
        gate.added(1010)
        assertEquals(1900L, gate.waitMs(1000, 1100, 2000))
        assertEquals(0L, gate.waitMs(1000, 3000, 2000))
    }

    @Test fun realReconnectCanFinishEarlyButNotWhileBouncing() {
        val gate = HdmiReturn()
        gate.removed()
        gate.added(1300)
        assertEquals(0L, gate.waitMs(1000, 1600, 2000))
        gate.removed()
        assertEquals(500L, gate.waitMs(1000, 3500, 2000))
        gate.added(3550)
        assertEquals(200L, gate.waitMs(1000, 3600, 2000))
        assertEquals(0L, gate.waitMs(1000, 3800, 2000))
    }

    @Test fun neverWaitForeverForMissingOrLateRoute() {
        val gate = HdmiReturn()
        gate.removed()
        assertEquals(0L, gate.waitMs(1000, 4000, 2000))
        gate.added(3990)
        assertEquals(0L, gate.waitMs(1000, 4000, 2000))
    }
}
