package app.fireplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

class SafeLogTest {

    private val refused = ConnectException("failed to connect to tv.example.net/203.0.113.7 (port 8080) from /192.168.1.23 (port 40112)")

    @Test
    fun aFailureIsLoggedByItsKindsNeverItsMessage() {
        assertEquals("ConnectException", SafeLog.kinds(refused))
        val wrapped = IOException("http://203.0.113.7:8080/player_api.php?username=u&password=p", refused)
        val text = SafeLog.kinds(wrapped)
        assertEquals("IOException < ConnectException", text)
        assertFalse(text.contains("203.0.113.7") || text.contains("192.168") || text.contains("password"))
        assertEquals("none", SafeLog.kinds(null))
    }

    @Test
    fun aLongChainStopsAndRepeatsCollapse() {
        var t: Throwable = refused
        repeat(10) { t = IOException("x", t) }
        assertEquals("IOException < ConnectException", SafeLog.kinds(t))
        repeat(20) { t = IllegalStateException("y", t) }
        assertEquals("IllegalStateException", SafeLog.kinds(t))
        assertEquals("IllegalStateException < IOException", SafeLog.kinds(IllegalStateException("a", IOException("b"))))
    }

    @Test
    fun media3sOwnTextHasItsLinksAndAddressesMasked() {
        val line = SafeLog.line("Playback error at http://203.0.113.7:8080/live/u/p/1.ts from 192.168.1.23", refused)
        assertEquals("Playback error at <link> from <ip> (ConnectException)", line)
        assertEquals("Codec reset after 3 frames", SafeLog.line("Codec reset after 3 frames", null))
    }

    @Test
    fun serversAreNamedByTheOrderTheyWereSeenIn() {
        val a = SafeLog.label("203.0.113.7:8080")
        val b = SafeLog.label("198.51.100.4:80")
        assertEquals(a, SafeLog.label("203.0.113.7:8080"))
        assertNotEquals(a, b)
        assertFalse(a.contains("203") || b.contains("198"))
    }
}
