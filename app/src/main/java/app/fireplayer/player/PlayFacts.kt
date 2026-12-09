package app.fireplayer.player

import java.util.concurrent.atomic.AtomicLong

/**
 * What the film's renderer found of each stream it played, for what a play saves of a copy ([MediaSpec.of]) and Picture &
 * sound. Each finding says whose it is ([Stream]): with a playlist the renderer reads the next film or episode a while
 * before it's shown, so what it finds then is the next one's, never the one on screen's, which is read by its own link
 * ([of]). Told on the playback thread as a stream starts, as its decoder starts and as what's done with its HDR10+
 * changes, never per frame ([Hdr10PlusStreams]); read on the main thread.
 */
object PlayFacts {

    /** One stream's facts, and whose they are. */
    class Stream(
        /** The film or episode's link, to tell whose these are: in memory only, never kept or logged. */
        val link: String?,
        /** Its copy's lasting key (its release, add-on copy key or provider id); null when it has none. */
        val key: String?,
        /** The video track's id in the file. */
        val track: String?,
        /**
         * Which start of a stream these are of: a new number each time a renderer starts one ([nextGeneration]), so what
         * an earlier start (an earlier player's) tells late never passes for a later one's.
         */
        val generation: Long,
        /** The MIME type of the video decoder playing it ("video/dolby-vision", "video/hevc"); null before one starts. */
        val decoderMime: String? = null,
        /** HDR10+ dynamic metadata was seen in the picture (in the file: whether it reaches the TV is another matter). */
        val hdr10PlusSeen: Boolean = false,
        /** That HDR10+ is hidden from the decoder: the TV gets the film's HDR10 ([Hdr10PlusWatch]). */
        val hdr10PlusKept: Boolean = false,
        /**
         * Why, when it is for a reason of the film's own and not the TV's or the setting's ([Hdr10PlusWatch.HYBRID],
         * [Hdr10PlusWatch.MALFORMED], [Hdr10PlusWatch.GAPS]); 0 otherwise. Kept with the copy ([MediaSpec.hdr10PlusHeld]),
         * which then counts as HDR10 on this TV.
         */
        val hdr10PlusHeld: Int = 0,
    )

    private val generations = AtomicLong()

    // The latest few streams' facts by link, oldest first: the one on screen, the one read ahead, a player's before them.
    private val streams = LinkedHashMap<String, Stream>()

    private const val KEPT = 4

    /** A new start of a stream. */
    fun nextGeneration(): Long = generations.incrementAndGet()

    /** [s] as the renderer has it now; left out when a later start of the same link has told already. */
    @Synchronized
    fun told(s: Stream) {
        val link = s.link ?: return
        val had = streams[link]
        if (had != null && had.generation > s.generation) return
        streams.remove(link)
        streams[link] = s
        if (streams.size > KEPT) streams.remove(streams.keys.first())
    }

    /** What was found of the stream at [link], its latest start; null when nothing was told of it. */
    @Synchronized
    fun of(link: String?): Stream? = if (link == null) null else streams[link]
}
