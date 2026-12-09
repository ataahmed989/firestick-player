package app.fireplayer.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.random.Random

@OptIn(UnstableApi::class)
class LiveAudioClockTest {

    /**
     * Decoded sound as the live player gets it from a transport stream: pieces of [frame] samples at [hz], a timestamp
     * per packet of [perPes] pieces on the 90 kHz grid (the stream's clock, running at [pace] of the sound, give or
     * take [jitterUs], jumping by [jumpUs] at [jumpAtS] s of sound), the pieces within a packet timed by their length,
     * as Media3's readers time them.
     */
    private class Stream(
        val pace: Double,
        val hz: Int = 48_000,
        val frame: Int = 1024,
        val perPes: Int = 6,
        val jitterUs: Int = 0,
        val jumpUs: Long = 0,
        val jumpAtS: Double = Double.MAX_VALUE,
        val random: Random = Random(1),
    ) {
        private var piece = 0L
        private var pts = 0L

        /** The stream time of the sound [soundUs] into it: the time the picture showing with it carries. */
        fun truth(soundUs: Double) = START + soundUs * pace + if (soundUs >= jumpAtS * 1e6) jumpUs else 0

        /** The next piece's timestamp. */
        fun next(): Long {
            val soundUs = piece * frame * 1e6 / hz
            pts = if (piece % perPes == 0L) {
                val jitter = if (jitterUs == 0) 0 else random.nextInt(-jitterUs, jitterUs + 1)
                ((truth(soundUs) + jitter).toLong() * 9 / 100) * 100 / 9
            } else {
                pts + frame * 1_000_000L / hz
            }
            piece++
            return pts
        }
    }

    private class Run(
        val said: List<String>,
        /** Times the position moved by over 20 ms more or less than the sound played: the picture jolts. */
        val jolts: List<Double>,
        /** The worst gap between the position and the stream time of the sound playing, after [settledS]. */
        val worstUs: Long,
    )

    /**
     * Plays [stream] for [seconds] through a clock, the sound playing [latencyUs] behind what was handed over, and
     * checks the sound was handed on unbroken (so Media3 never moves its own clock).
     */
    private fun play(stream: Stream, seconds: Int, latencyUs: Long = 300_000, settledS: Double = 6.0, clock: LiveAudioClock? = null, said: MutableList<String> = ArrayList()): Run {
        val c = clock ?: LiveAudioClock(say = { said += it })
        val jolts = ArrayList<Double>()
        var worst = 0L
        var first = Long.MIN_VALUE
        var lastPlaying = Long.MIN_VALUE
        var lastPosition = 0L
        val pieces = seconds.toLong() * stream.hz / stream.frame
        for (i in 0 until pieces) {
            val s = c.input(stream.next(), stream.frame.toLong(), stream.hz)
            if (first == Long.MIN_VALUE) first = s
            assertEquals("sound handed on unbroken", first + i * stream.frame * 1_000_000L / stream.hz, s)
            val playing = s - latencyUs
            if (playing < first) continue
            val position = c.position(playing)
            val soundUs = (playing - first).toDouble()
            if (lastPlaying != Long.MIN_VALUE) {
                val moved = position - lastPosition - (playing - lastPlaying) * stream.pace
                if (abs(moved) > 20_000) jolts += soundUs / 1e6
            }
            if (soundUs >= settledS * 1e6) worst = maxOf(worst, abs(position - stream.truth(soundUs)).toLong())
            lastPlaying = playing
            lastPosition = position
        }
        return Run(said, jolts, worst)
    }

    @Test
    fun aStreamThatKeepsTimeIsLeftAsItIs() {
        val c = LiveAudioClock(say = { throw AssertionError(it) })
        val stream = Stream(pace = 1.0)
        var first = Long.MIN_VALUE
        repeat(60 * 48_000 / 1024) {
            val pts = stream.next()
            val s = c.input(pts, 1024, 48_000)
            if (first == Long.MIN_VALUE) first = s
            assertEquals(START, first)
            val playing = s - 300_000
            if (playing >= first) assertEquals("the clock is the sound's own", playing, c.position(playing))
        }
    }

    @Test
    fun aClockRunningSlowIsFollowedWithoutJolts() {
        // The beIN stream: timestamps at 44.1/48 of the sound's pace. Media3 moved its clock back 0.2 s every 2.5 s.
        val run = play(Stream(pace = 44_100.0 / 48_000), seconds = 120)
        assertEquals(emptyList<Double>(), run.jolts)
        assertTrue("within ${run.worstUs} us", run.worstUs <= 15_000)
        assertEquals(1, run.said.size)
        assertTrue(run.said[0], run.said[0].contains("91.9%"))
    }

    @Test
    fun aClockRunningFastIsFollowedToo() {
        val run = play(Stream(pace = 1.06, perPes = 1, jitterUs = 3_000), seconds = 60)
        assertEquals(emptyList<Double>(), run.jolts)
        assertTrue("within ${run.worstUs} us", run.worstUs <= 15_000)
        assertEquals(1, run.said.size)
    }

    @Test
    fun aJumpInTheStreamIsFollowedAtOnceAndKeepsWhatWasLearnt() {
        val stream = Stream(pace = 44_100.0 / 48_000, jumpUs = 3_000_000, jumpAtS = 30.0)
        val run = play(stream, seconds = 60, settledS = 31.0)
        assertEquals(1, run.jolts.size)
        assertEquals(30.0, run.jolts[0], 0.2)
        assertTrue("within ${run.worstUs} us", run.worstUs <= 15_000)
        assertEquals(1, run.said.size)
    }

    @Test
    fun soundHandedOverBeforeAJumpKeepsItsOldTime() {
        val c = LiveAudioClock(say = {})
        val stream = Stream(pace = 1.0, perPes = 1, jumpUs = 5_000_000, jumpAtS = 2.0)
        val times = (0 until 3 * 48_000 / 1024).map { c.input(stream.next(), 1024, 48_000) }
        val jumpAt = times[(2.0 * 48_000 / 1024).toInt() + 1]
        assertEquals((jumpAt - 21_333).toDouble(), c.position(jumpAt - 21_333).toDouble(), 1_000.0)
        assertEquals((jumpAt + 5_000_000).toDouble(), c.position(jumpAt).toDouble(), 1_000.0)
    }

    @Test
    fun aSmallSkewJitterAndAnImplausiblePaceAreLeftToMedia3() {
        // Within Media3's own leeway (and a pace no stream keeps), the clock stays the sound's: nothing learnt, nothing said.
        val skewed = play(Stream(pace = 1.0005, jitterUs = 30_000), seconds = 60, clock = LiveAudioClock(say = { throw AssertionError(it) }))
        assertEquals(emptyList<Double>(), skewed.jolts)
        val wild = play(Stream(pace = 0.5), seconds = 20, clock = LiveAudioClock(say = { throw AssertionError(it) }))
        assertTrue("moved as Media3 would, every 0.5 s: ${wild.jolts.size}", wild.jolts.size >= 30)
    }

    @Test
    fun startingAfreshForgetsTheStream() {
        val said = ArrayList<String>()
        val c = LiveAudioClock(say = { said += it })
        play(Stream(pace = 44_100.0 / 48_000), seconds = 10, clock = c)
        c.reset()
        val next = Stream(pace = 1.0)
        val pts = next.next()
        assertEquals(pts, c.input(pts, 1024, 48_000))
        assertEquals(pts + 5_000, c.position(pts + 5_000))
        c.reset()
        play(Stream(pace = 44_100.0 / 48_000), seconds = 10, clock = c)
        assertEquals("said again for the next stream", 2, said.size)
    }

    @Test
    fun aNewSampleRateKeepsTheSoundUnbroken() {
        val c = LiveAudioClock(say = {})
        val a = c.input(START, 48_000, 48_000)
        val b = c.input(START + 1_000_000, 44_100, 44_100)
        val d = c.input(START + 2_000_000, 1_000, 44_100)
        assertEquals(a + 1_000_000, b)
        assertEquals(b + 1_000_000, d)
    }

    @Test
    fun anyStreamWhoseClockKeepsAPaceIsFollowedWithoutJolts() {
        // Held out: paces, rates, frame sizes, packet sizes, jitter and lags never used to tune it.
        val failures = ArrayList<String>()
        for (seed in 1..200) {
            val r = Random(seed)
            val pace = if (r.nextBoolean()) r.nextDouble(0.85, 0.99) else r.nextDouble(1.01, 1.15)
            val stream = Stream(
                pace = pace,
                hz = if (r.nextBoolean()) 48_000 else 44_100,
                frame = intArrayOf(1024, 1152, 1536)[r.nextInt(3)],
                perPes = 1 + r.nextInt(10),
                jitterUs = r.nextInt(5_000),
                random = r,
            )
            val run = play(stream, seconds = 40, latencyUs = 100_000L + r.nextInt(400_000), settledS = 15.0)
            if (run.jolts.isNotEmpty() || run.worstUs > 20_000 || run.said.size != 1) {
                failures += "seed $seed pace $pace: jolts ${run.jolts.take(3)}, worst ${run.worstUs} us, said ${run.said.size}"
            }
        }
        assertEquals(emptyList<String>(), failures)
    }

    // The sink in the player: Media3's own sink behind it gets the sound's times, the player the stream's.

    private class Inner {
        val times = ArrayList<Long>()
        val takes = ArrayDeque<Boolean>()
        var position = AudioSink.CURRENT_POSITION_NOT_SET
        var flushes = 0
        val sink: AudioSink = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, m, args ->
            when (m.name) {
                "handleBuffer" -> { times += args[1] as Long; takes.removeFirstOrNull() ?: true }
                "getCurrentPositionUs" -> position
                "flush", "reset" -> { flushes++; null }
                else -> when (m.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Long.TYPE -> 0L
                    java.lang.Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    else -> null
                }
            }
        } as AudioSink
    }

    private val pcm = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT)
        .setChannelCount(2).setSampleRate(48_000).build()

    private fun piece() = ByteBuffer.allocate(1024 * 4)

    @Test
    fun theSinkGetsTheSoundsTimesAndThePlayerTheStreams() {
        val inner = Inner()
        val sink = LiveClockSink(inner.sink, say = {})
        sink.configure(pcm, 0, null)
        val stream = Stream(pace = 44_100.0 / 48_000)
        var playing = 0L
        repeat(10 * 48_000 / 1024) { i ->
            assertTrue(sink.handleBuffer(piece(), stream.next(), 1))
            if (i == 9 * 48_000 / 1024) playing = inner.times.last()
        }
        val first = inner.times.first()
        inner.times.forEachIndexed { i, t -> assertEquals(first + i * 1024 * 1_000_000L / 48_000, t) }
        inner.position = playing
        assertEquals(stream.truth((playing - first).toDouble()), sink.getCurrentPositionUs(false).toDouble(), 15_000.0)
    }

    @Test
    fun aPieceTakenInTwoGoesKeepsOneTime() {
        val inner = Inner()
        val sink = LiveClockSink(inner.sink, say = {})
        sink.configure(pcm, 0, null)
        val a = piece()
        inner.takes += listOf(false, true)
        sink.handleBuffer(a, START, 1)
        sink.handleBuffer(a, START, 1)
        sink.handleBuffer(piece(), START + 21_333, 1)
        assertEquals(listOf(START, START, START + 21_333), inner.times)
    }

    @Test
    fun soundHandedOnUndecodedAndAFlushAreLeftAsTheyWere() {
        val inner = Inner()
        val sink = LiveClockSink(inner.sink, say = {})
        sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(6).setSampleRate(48_000).build(), 0, null)
        sink.handleBuffer(piece(), START + 7, 1)
        inner.position = START + 9
        assertEquals(START + 9, sink.getCurrentPositionUs(false))
        sink.configure(pcm, 0, null)
        sink.handleBuffer(piece(), START + 500_000, 1)
        sink.flush()
        sink.handleBuffer(piece(), START + 9_000_000, 1)
        assertEquals(listOf(START + 7, START + 500_000, START + 9_000_000), inner.times)
        assertEquals(1, inner.flushes)
        inner.position = AudioSink.CURRENT_POSITION_NOT_SET
        assertEquals(AudioSink.CURRENT_POSITION_NOT_SET, sink.getCurrentPositionUs(false))
    }

    private companion object {
        /** Media3 adds 10^12 us to every time it hands a renderer. */
        const val START = 1_000_000_000_000L + 5_000_000L
    }
}
