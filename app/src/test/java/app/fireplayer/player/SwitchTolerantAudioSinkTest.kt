package app.fireplayer.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** Surround sound while the TV changes its refresh rate ([SwitchTolerantAudioSink]): which of it is chosen, and that it's waited for. */
class SwitchTolerantAudioSinkTest {

    private var now = 100_000L
    private val switch = DisplaySwitch { now }

    /** What the TV's sound output takes just now (sound that isn't compressed always plays). */
    private var takes = emptySet<String>()
    private var configured = 0

    private val output = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AudioSink::class.java)) { _, method, args ->
        fun there(f: Format) = f.sampleMimeType == MimeTypes.AUDIO_RAW || f.sampleMimeType in takes
        when (method.name) {
            "getFormatSupport" -> if (there(args[0] as Format)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else AudioSink.SINK_FORMAT_UNSUPPORTED
            "supportsFormat" -> there(args[0] as Format)
            "configure" -> {
                val f = args[0] as Format
                if (!there(f)) throw AudioSink.ConfigurationException("away", f)
                configured++
                null
            }
            "handleBuffer" -> true
            else -> null
        }
    } as AudioSink

    private val sink = SwitchTolerantAudioSink(output, switch)

    private fun sound(mime: String, channels: Int) = Format.Builder().setSampleMimeType(mime).setChannelCount(channels).setSampleRate(48_000).build()
    private val trueHd = sound(MimeTypes.AUDIO_TRUEHD, 8)
    private val ddPlus = sound(MimeTypes.AUDIO_E_AC3, 6)

    /** The TV took [mimes] when it was last looked at, before it was asked for another rate. */
    private fun tookBefore(vararg mimes: String) {
        switch.took = { it.sampleMimeType in mimes }
    }

    private fun chosen(f: Format): Boolean {
        val yes = sink.supportsFormat(f)
        assertEquals("both questions have one answer", yes, sink.getFormatSupport(f) != AudioSink.SINK_FORMAT_UNSUPPORTED)
        return yes
    }

    @Test
    fun whatTheTvTookBeforeCountsWhileItsSoundIsAway() {
        tookBefore(MimeTypes.AUDIO_TRUEHD, MimeTypes.AUDIO_E_AC3)
        switch.atMs = now
        now += 2_700
        assertTrue(chosen(trueHd))
        assertTrue(chosen(ddPlus))
        assertEquals("as it is, not through a decoder", AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY, sink.getFormatSupport(trueHd))
    }

    @Test
    fun soundTheTvNeverTookIsStillTurnedDown() {
        tookBefore(MimeTypes.AUDIO_E_AC3)
        switch.atMs = now
        now += 1_000
        assertFalse(chosen(trueHd))
        assertTrue(chosen(ddPlus))
    }

    @Test
    fun withoutASwitchOnlyWhatTheTvTakesNowCounts() {
        tookBefore(MimeTypes.AUDIO_TRUEHD)
        assertFalse("never asked for another rate", chosen(trueHd))
        switch.atMs = now
        now += SwitchTolerantAudioSink.WINDOW_MS
        assertFalse("the switch is long over", chosen(trueHd))
        takes = setOf(MimeTypes.AUDIO_TRUEHD)
        assertTrue(chosen(trueHd))
    }

    @Test
    fun aTvNotLookedAtBeforeIsAskedAsEver() {
        switch.atMs = now
        now += 1_000
        assertFalse(chosen(trueHd))
        takes = setOf(MimeTypes.AUDIO_TRUEHD)
        assertTrue(chosen(trueHd))
    }

    @Test
    fun soundThatIsntCompressedIsNoneOfTheSwitchsBusiness() {
        tookBefore()
        switch.atMs = now
        assertTrue(chosen(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT).setChannelCount(8).setSampleRate(48_000).build()))
    }

    @Test
    fun theSoundChosenIsWaitedForUntilTheTvIsBack() {
        tookBefore(MimeTypes.AUDIO_TRUEHD)
        switch.atMs = now
        now += 2_000
        assertTrue(chosen(trueHd))
        sink.configure(trueHd, 0, null)
        assertEquals("nothing to set up yet", 0, configured)
        takes = setOf(MimeTypes.AUDIO_TRUEHD)
        now += 100
        assertTrue(sink.handleBuffer(java.nio.ByteBuffer.allocate(8), 0, 1))
        assertEquals(1, configured)
    }

    @Test
    fun aTvThatNeverComesBackFailsAsBefore() {
        tookBefore(MimeTypes.AUDIO_TRUEHD)
        switch.atMs = now
        now += 2_000
        sink.configure(trueHd, 0, null)
        now += SwitchTolerantAudioSink.WINDOW_MS
        assertThrows(AudioSink.InitializationException::class.java) { sink.handleBuffer(java.nio.ByteBuffer.allocate(8), 0, 1) }
    }

    @Test
    fun theTvIsLookedAtBeforeASwitchNotDuringOne() {
        assertTrue("nothing asked yet", switch.mayLook())
        switch.atMs = now
        now += 1_000
        assertFalse("its sound may be away: what it took before stays", switch.mayLook())
        now += SwitchTolerantAudioSink.WINDOW_MS
        assertTrue(switch.mayLook())
    }
}
