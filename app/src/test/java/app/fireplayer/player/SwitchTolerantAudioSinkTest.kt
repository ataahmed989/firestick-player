package app.fireplayer.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.ByteBuffer

/** While the TV's refresh-rate switch is held for, no sound reaches the sink, so no sound track is set up on the dropping route. */
@UnstableApi
class SwitchTolerantAudioSinkTest {

    private val calls = mutableListOf<String>()

    private val inner = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, m, _ ->
        calls += m.name
        when (m.returnType) {
            java.lang.Boolean.TYPE -> true
            java.lang.Long.TYPE -> 0L
            java.lang.Integer.TYPE -> 0
            java.lang.Float.TYPE -> 0f
            else -> null
        }
    } as AudioSink

    @Test fun heldBuffersNeverReachTheSink() {
        val hold = DisplaySwitch().apply { holdUntilMs = Long.MAX_VALUE }
        val sink = SwitchTolerantAudioSink(inner, hold)
        assertFalse("refused while held: Media3 offers it again", sink.handleBuffer(ByteBuffer.allocate(4), 0L, 1))
        assertTrue("the sink never saw it, so set up no track", "handleBuffer" !in calls)
    }

    @Test fun releasedHoldPassesStraightThrough() {
        val hold = DisplaySwitch().apply { holdUntilMs = Long.MAX_VALUE }
        val sink = SwitchTolerantAudioSink(inner, hold)
        sink.handleBuffer(ByteBuffer.allocate(4), 0L, 1)
        hold.holdUntilMs = 0L
        assertTrue(sink.handleBuffer(ByteBuffer.allocate(4), 0L, 1))
        assertEquals(1, calls.count { it == "handleBuffer" })
    }
}
