package app.fireplayer.player

/**
 * When [PacedVideoRenderer] has the film's decoder made afresh at a jump instead of flushed, so the film's HDR10+ goes
 * on reaching the TV.
 *
 * The Fire TV Stick 4K Max's MediaTek HEVC decoder ([affects]) loses HDR10+ once it's flushed while it holds some:
 * from the jump on it logs "Hdr10Plus Buffer Header is FULL" and hands no HDR10+ on with those frames, until it's
 * released. FirePlayer gives it the film's HDR10+ on every frame all the while. A decoder made afresh takes it on every
 * frame again. On a 4K HDR10+ film (9 December):
 *  - 9 minutes after the decoder was made: HDR10+ with every frame;
 *  - one jump: 1 frame in 24 without it, every second (the TV can switch HDR modes at such gaps);
 *  - four more jumps within 6 s: every frame without, until the player closed.
 *
 * Media3 flushes the decoder at each jump. So at a jump, where this decoder has been given HDR10+ since it was made and
 * the film's still goes to it ([jumped]), it is released instead and made afresh, the way Media3 does it for a decoder
 * that can't take a new surface. The samples go from the jump's keyframe to the new decoder.
 *
 * Never:
 *  - for a film without HDR10+, or whose HDR10+ is hidden (the TV's, the setting's or the film's own reason);
 *  - for another decoder or device;
 *  - when nothing with HDR10+ has gone to this decoder since it was made (a jump right after another).
 *
 * Playback thread; per sample only a field is set.
 */
class Hdr10PlusRenew {

    /** The decoder now is the affected one ([affects]). */
    private var scope = false
    /** Whether the decoder now is the affected one ([affects]), as told when it was made. */
    val affected: Boolean get() = scope
    /** The film's HDR10+ has gone to this decoder since it was made. */
    private var sent = false

    /** A decoder was made, [affected] when [affects] says so. A new decoder holds nothing to lose. */
    fun decoderStarted(affected: Boolean) {
        scope = affected
        sent = false
    }

    /** A sample went to the decoder; [passing]: the film's HDR10+ goes to it as it is ([Hdr10PlusStreams.passing]). */
    fun sampleQueued(passing: Boolean) {
        if (passing) sent = true
    }

    /**
     * A jump, before Media3 flushes the [decoder] there is (false: none yet, or one Media3 released), the film's HDR10+
     * still going to it ([passing]). Says whether the decoder is to be made afresh instead.
     */
    fun jumped(decoder: Boolean, passing: Boolean): Boolean = scope && decoder && sent && passing

    companion object {
        /** The decoder that loses HDR10+ when flushed. */
        const val DECODER = "OMX.MTK.VIDEO.DECODER.HEVC"

        /** Where it was seen: the Fire TV Stick 4K Max. */
        private val MODELS = setOf("AFTKRT")

        /** Whether the decoder [name] on the device [model] (`Build.MODEL`) loses HDR10+ when flushed. */
        fun affects(name: String?, model: String?): Boolean = name == DECODER && model in MODELS
    }
}
