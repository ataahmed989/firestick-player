package app.fireplayer.playback

import androidx.media3.exoplayer.ExoTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The decoder is judged stuck only from a let-go player's blocked thread, one viewer try an episode (CORRECTIONS 3, 5). */
class DecoderHealthTest {

    private val said = ArrayList<String>()
    private val health = DecoderHealth { said += it }

    private fun waitMs(g: DecoderHealth.Gate): Long = (g as DecoderHealth.Gate.Wait).ms

    /** Two players built, the second let go of at [at] with its release timed out and its thread still alive. */
    private fun stuckEpisode(at: Long = 0L, alive: () -> Boolean = { true }) {
        health.newPlayer()
        health.newPlayer()
        health.retired(2, true, at, alive)
    }

    @Test fun aFastReleaseLeavesTheGateOpen() {
        health.retired(1, false, 0) { true }
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(0, false))
        assertFalse(health.suspect(0))
    }

    @Test fun aTimedOutReleaseWhoseThreadAlreadyEndedIsIgnored() {
        health.retired(1, true, 0) { false }
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(10, false))
        assertEquals(0L, health.episode)
    }

    @Test fun aSlowReleaseIsOnlySuspectUntilItsThreadEnds() {
        var alive = true
        health.retired(1, true, 0) { alive }
        val g = health.mayOpen(100, false)
        assertTrue(waitMs(g) <= DecoderHealth.POLL_MS)
        assertTrue(health.suspect(100))
        alive = false
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(900, false))
        assertFalse(health.suspect(900))
        assertFalse(health.isStuck(10_000))
    }

    @Test fun stuckOnlyOnceTheRetiredThreadOutlivesFiveSeconds() {
        stuckEpisode()
        assertEquals(1L, waitMs(health.mayOpen(4_999, false)))
        assertFalse(health.isStuck(4_999))
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(5_000, false))
        health.mayOpen(6_000, false)
        health.isStuck(7_000)
        assertEquals(1, said.count { "still blocked" in it })
    }

    @Test fun oneViewerTryPerStuckEpisode() {
        stuckEpisode()
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(5_000, false))
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(5_001, true))
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(5_002, true))
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(35_002, true))
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(600_000, true))
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(600_001, false))
    }

    @Test fun aViewerPressWhileWaitingKeepsTheTry() {
        stuckEpisode()
        assertTrue(health.mayOpen(1_000, true) is DecoderHealth.Gate.Wait)
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(5_001, true))
    }

    @Test fun theViewersTryThatBlocksJoinsTheSameEpisode() {
        stuckEpisode()
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(5_001, true))
        assertEquals(3L, health.newPlayer())
        health.retired(3, true, 6_000) { true }
        assertEquals(1L, health.episode)
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(6_001, true))
    }

    @Test fun tenPressesWhileStuckBuildAtMostOne() {
        stuckEpisode()
        var builds = 0
        for (i in 0 until 10) {
            val now = 5_000L + i * 300L
            if (health.mayOpen(now, true) === DecoderHealth.Gate.Open) {
                builds++
                // The try blocks as well: its thread joins the others.
                val p = health.newPlayer()
                health.retired(p, true, now + 100) { true }
            }
        }
        assertTrue(builds <= 1)
    }

    @Test fun oneEndedThreadDoesNotClearAnotherBlockedPlayer() {
        var first = true
        var second = true
        health.newPlayer()
        health.newPlayer()
        health.retired(1, true, 0) { first }
        health.retired(2, true, 100) { second }
        assertTrue(health.isStuck(5_000))
        first = false
        assertTrue(health.isStuck(6_000))
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(6_001, false))
        second = false
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(7_000, false))
        assertEquals(1L, health.episode)
        // The next blocked release starts episode 2, with its own viewer try.
        health.newPlayer()
        health.retired(3, true, 8_000) { true }
        assertEquals(2L, health.episode)
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(13_000, true))
    }

    @Test fun progressFromAPlayerBuiltBeforeTheEpisodeNeverClearsIt() {
        stuckEpisode()
        assertFalse(health.progressed(1))
        assertFalse(health.progressed(2))
        assertTrue(health.isStuck(5_000))
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(5_001, true))
        assertEquals(3L, health.newPlayer())
        assertTrue(health.progressed(3))
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(5_002, false))
        assertFalse(health.suspect(5_002))
    }

    @Test fun theViewersTryAlwaysGoesToANewPlayer() {
        // A player built before the episode (1) keeps playing in another picture; the viewer changes its channel.
        stuckEpisode()
        // Not due while only waiting, for the app itself, or once used.
        assertFalse(health.viewerTryDue(1_000, true))
        assertFalse(health.viewerTryDue(5_000, false))
        assertTrue(health.viewerTryDue(5_000, true))
        // The host closes player 1 and builds a new one for it: its moving picture can end the episode.
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(5_001, true))
        assertFalse(health.viewerTryDue(5_002, true))
        assertEquals(3L, health.newPlayer())
        assertTrue(health.progressed(3))
        // Reusing player 1 instead would never have ended it.
        assertFalse(health.viewerTryDue(5_003, true))
    }

    @Test fun reusingAPlayerBuiltBeforeTheEpisodeNeverEndsIt() {
        stuckEpisode()
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(5_001, true))
        assertFalse(health.progressed(1))
        assertTrue(health.isStuck(5_002))
        assertSame(DecoderHealth.Gate.Stuck, health.mayOpen(5_003, true))
    }

    @Test fun aLateReportFromAnOlderEpisodeDoesNotClearANewerOne() {
        var alive = true
        stuckEpisode { alive }
        health.newPlayer()
        alive = false
        assertSame(DecoderHealth.Gate.Open, health.mayOpen(6_000, false))
        // Episode 2 starts with players 1-4 built.
        assertEquals(4L, health.newPlayer())
        health.retired(4, true, 7_000) { true }
        assertEquals(2L, health.episode)
        assertFalse(health.progressed(3))
        assertTrue(health.isStuck(12_000))
    }

    @Test fun waitNeverPassesTheConfirmDeadline() {
        stuckEpisode()
        assertEquals(200L, waitMs(health.mayOpen(4_800, false)))
        assertEquals(DecoderHealth.POLL_MS, waitMs(health.mayOpen(1_000, false)))
    }

    @Test fun timeoutOperationReadsMedia3sOwnEvidence() {
        assertEquals(ExoTimeoutException.TIMEOUT_OPERATION_RELEASE, DecoderHealth.timeoutOperation(ExoTimeoutException(1)))
        assertEquals(ExoTimeoutException.TIMEOUT_OPERATION_DETACH_SURFACE, DecoderHealth.timeoutOperation(ExoTimeoutException(3)))
        assertEquals(-1, DecoderHealth.timeoutOperation(IOException("x")))
        assertEquals(-1, DecoderHealth.timeoutOperation(null))
    }

    @Test fun textIsTwoPlainLines() {
        val lines = DecoderHealth.TEXT.split('\n')
        assertEquals(2, lines.size)
        assertFalse(DecoderHealth.TEXT.contains("://"))
        assertFalse(DecoderHealth.TEXT.contains("@"))
    }
}
