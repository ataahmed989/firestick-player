package app.fireplayer.player

import java.nio.ByteBuffer

/**
 * The renderer's [Hdr10PlusWatch], stream by stream, saying whose each finding is ([PlayFacts]): with a playlist the
 * renderer reads the next film or episode a while before it's shown, and what it finds of that one's HDR10+ is never
 * the one on screen's. Each stream starts as the copy was last found ([Copies.heldBefore]: masked from its first frame
 * where a play found its HDR10+ wanting), and a finding (a frame without HDR10+, a broken message) goes to the copy at
 * once ([Copies.found]), never waiting for a rate to be measured. Playback thread; nothing is made per frame.
 */
class Hdr10PlusStreams(private val copies: Copies = Copies.NONE) {

    /** What is known of a copy's HDR10+ beyond this player, and where a finding goes ([Hdr10PlusLatch]). */
    interface Copies {
        /** The lasting key of the copy at [link] ([MediaSpec] is kept under it); null when it has none. */
        fun keyOf(link: String): String? = null

        /** Why [stream]'s HDR10+ was found wanting before ([Hdr10PlusWatch.MALFORMED], [Hdr10PlusWatch.GAPS]); else 0. */
        fun heldBefore(stream: PlayFacts.Stream): Int = 0

        /** [stream]'s HDR10+ was just found wanting ([why]): once a stream. Playback thread: never blocks. */
        fun found(stream: PlayFacts.Stream, why: Int) = Unit

        companion object {
            val NONE = object : Copies {}
        }
    }

    private val watch = Hdr10PlusWatch()
    private var link: String? = null
    private var key: String? = null
    private var track: String? = null
    private var generation = 0L
    private var decoderMime: String? = null
    /** What this stream's HDR10+ is held for, by its finding or an earlier one's: told once. */
    private var held = 0

    /** This stream has HDR10+. */
    val found: Boolean get() = watch.found

    /** This stream's HDR10+ goes to the decoder as it is: found, and not hidden for the TV, the setting or the film. */
    val passing: Boolean get() = watch.found && !watch.masking

    /**
     * The next film or episode's samples come from here on (the film at [link], its video [track]): looked at afresh,
     * but for what was found of the same copy before. Once a stream, never per frame.
     */
    fun start(link: String?, track: String?, decoderMime: String? = null) {
        generation = PlayFacts.nextGeneration()
        this.link = link
        this.track = track
        this.decoderMime = decoderMime
        key = if (link == null) null else try {
            copies.keyOf(link)
        } catch (e: RuntimeException) {
            null
        }
        held = try {
            copies.heldBefore(PlayFacts.Stream(link, key, track, generation, decoderMime))
        } catch (e: RuntimeException) {
            0
        }
        watch.newStream(held)
        tell()
    }

    /** A decoder started for the stream (the first, or a new one after a jump or a new surface): the stream goes on. */
    fun decoder(mime: String?) {
        decoderMime = mime
        tell()
    }

    /** [Hdr10PlusWatch.sample]; what it finds is told as this stream's, and a finding goes to the copy once. */
    fun sample(buffer: ByteBuffer, gate: Int, hybrid: Boolean): String? {
        val line = watch.sample(buffer, gate, hybrid) ?: return null
        tell()
        val why = watch.kept
        if ((why == Hdr10PlusWatch.MALFORMED || why == Hdr10PlusWatch.GAPS) && why != held) {
            held = why
            try {
                copies.found(stream(), why)
            } catch (e: RuntimeException) {
                // Held for this stream all the same.
            }
        }
        return line
    }

    /** [Hdr10PlusWatch.summary]. */
    fun summary(nowMs: Long): String? = watch.summary(nowMs)

    /** What this stream's HDR10+ is done with, as its own ([PlayFacts.told]). */
    fun tell() = PlayFacts.told(stream())

    private fun stream() = PlayFacts.Stream(
        link = link,
        key = key,
        track = track,
        generation = generation,
        decoderMime = decoderMime,
        hdr10PlusSeen = watch.found,
        hdr10PlusKept = watch.found && watch.masking,
        hdr10PlusHeld = if (watch.found) watch.kept else 0,
    )
}
