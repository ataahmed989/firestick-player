package app.fireplayer.subs

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The film's own subtitles are only read while auto sync may want them ([EmbeddedCues.collect]): a downloaded file on,
 * or one being looked for. With the film's own subtitles or none on, nothing is read or kept, and what was kept goes;
 * the data rates for the quality details are counted all the same. Words are only kept for text tracks in the downloaded
 * file's language (the only ones they're ever matched in).
 */
class EmbeddedCuesCollectTest {

    private class Sink : TrackOutput {
        override fun format(format: Format) {}
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int = length
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) { data.skipBytes(length) }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {}
    }

    private class Output : ExtractorOutput {
        override fun track(id: Int, type: Int): TrackOutput = Sink()
        override fun endTracks() {}
        override fun seekMap(seekMap: SeekMap) {}
    }

    private fun video(cues: EmbeddedCues): TrackOutput {
        val out = cues.output("film", Output())
        return out.track(1, C.TRACK_TYPE_VIDEO).also {
            it.format(Format.Builder().setId("1").setSampleMimeType(MimeTypes.VIDEO_H265).build())
        }
    }

    /** [seconds] of pictures, 25 a second, from [fromS]. */
    private fun play(track: TrackOutput, fromS: Int, seconds: Int) {
        for (k in 0 until seconds * 25) {
            val bytes = ByteArray(4_000)
            track.sampleData(ParsableByteArray(bytes), bytes.size, TrackOutput.SAMPLE_DATA_PART_MAIN)
            track.sampleMetadata((fromS * 1_000L + k * 40L) * 1_000, C.BUFFER_FLAG_KEY_FRAME, bytes.size, 0, null)
        }
    }

    private fun info(language: String, picture: Boolean = false) =
        ReferenceCues.Info("$language${if (picture) "p" else ""}", language, null, forced = false, hearingImpaired = false, picture = picture)

    @Test
    fun withNoDownloadedSubtitlesNothingIsReadButTheRatesAreCounted() {
        val cues = EmbeddedCues()
        assertFalse(cues.collecting)
        val track = video(cues)
        play(track, 0, 120)
        val source = cues.source("film")!!
        assertEquals(-1L to -1L, source.loading())
        assertTrue(source.covered().isEmpty())
        // The quality details still have the picture's data rate (4 000 bytes 25 times a second).
        assertEquals(800_000.0, source.rates.bps("1").toDouble(), 8_000.0)
    }

    @Test
    fun readFromWhenADownloadedFileComesOnAndLetGoWhenItGoes() {
        val cues = EmbeddedCues()
        val track = video(cues)
        val source = cues.source("film")!!
        source.track(3, info("en"))
        play(track, 0, 60)
        cues.collect(true, "en")
        assertTrue(cues.collecting)
        play(track, 60, 120)
        for (k in 0 until 30) source.cue(3, 70_000L + k * 3_000, 2_000, 1, listOf("Line $k."))
        // Only what loaded since: the minute before isn't said to be covered (it'd read as a minute with no lines).
        assertEquals(60_000L, source.loading().first)
        assertEquals(60_000L, source.covered().single()[0])
        assertEquals(30, source.lines(info("en").key, 0, Long.MAX_VALUE).size)
        // The downloaded file goes (the film's own subtitles on instead): all that was kept goes, the tracks stay known.
        cues.collect(false, null)
        assertFalse(cues.collecting)
        assertTrue(source.covered().isEmpty())
        assertEquals(0, source.lines(info("en").key, 0, Long.MAX_VALUE).size)
        assertTrue(source.hasTrack(info("en").key))
        assertTrue(source.candidates().all { it.count == 0 })
        play(track, 180, 60)
        assertEquals(-1L to -1L, source.loading())
    }

    @Test
    fun wordsAreKeptOnlyForTheDownloadedFilesLanguage() {
        val cues = EmbeddedCues()
        video(cues)
        val source = cues.source("film")!!
        for (lang in listOf("en", "es", "fr")) source.track(lang.hashCode(), info(lang))
        source.track(99, info("en", picture = true))
        cues.collect(true, "eng")
        for (k in 0 until 20) for (lang in listOf("en", "es", "fr")) source.cue(lang.hashCode(), 10_000L + k * 3_000, 2_000, 1, listOf("Words $k."))
        assertEquals(20, source.lines(info("en").key, 0, Long.MAX_VALUE).size)
        assertEquals(0, source.lines(info("es").key, 0, Long.MAX_VALUE).size)
        assertEquals(0, source.lines(info("fr").key, 0, Long.MAX_VALUE).size)
        // Every track's timing is kept all the same: any language lines up by its timing.
        assertEquals(listOf(20, 20, 20), listOf("en", "es", "fr").map { l -> source.candidates().single { it.info.key == info(l).key }.count })
        // Another file, in Spanish: from then on Spanish words; the English ones go.
        cues.collect(true, "es")
        for (k in 20 until 30) for (lang in listOf("en", "es", "fr")) source.cue(lang.hashCode(), 10_000L + k * 3_000, 2_000, 1, listOf("Words $k."))
        assertEquals(0, source.lines(info("en").key, 0, Long.MAX_VALUE).size)
        assertEquals(10, source.lines(info("es").key, 0, Long.MAX_VALUE).size)
        // A file whose language isn't known: every text track's words.
        cues.collect(true, null)
        for (k in 30 until 35) for (lang in listOf("en", "es", "fr")) source.cue(lang.hashCode(), 10_000L + k * 3_000, 2_000, 1, listOf("Words $k."))
        assertEquals(5, source.lines(info("en").key, 0, Long.MAX_VALUE).size)
        assertEquals(15, source.lines(info("es").key, 0, Long.MAX_VALUE).size)
        assertEquals(5, source.lines(info("fr").key, 0, Long.MAX_VALUE).size)
    }

    @Test
    fun aTracksOwnNewLinesAreToldApartFromOtherTracks() {
        val cues = EmbeddedCues()
        video(cues)
        val source = cues.source("film")!!
        source.track(1, info("en"))
        source.track(2, info("es"))
        cues.collect(true, "en")
        val en = source.versionOf(info("en").key)
        for (k in 0 until 10) source.cue(2, 10_000L + k * 3_000, 2_000, 1, listOf("Palabras $k."))
        assertEquals(en, source.versionOf(info("en").key))
        source.cue(1, 50_000L, 2_000, 1, listOf("Words."))
        assertTrue(source.versionOf(info("en").key) > en)
    }
}
