package app.fireplayer.player

import java.nio.ByteBuffer

/**
 * TEST BUILDS ONLY, for the experiment in docs/next/hdr/dv-hybrid-hdr10plus.md: what a Dolby Vision 8.1 + HDR10+ hybrid
 * on the HEVC decoder gets, set from adb (`adb shell setprop debug.fireplayer.dvhybrid 1`), never from the app. Unset or
 * any other value: [OFF], as always (HDR10+ masked for the whole film, [Hdr10PlusWatch.HYBRID]). A debug property is
 * gone at the next restart of the TV. Read once per decoder, before its first sample.
 */
object HybridSwitch {
    const val PROPERTY = "debug.fireplayer.dvhybrid"

    /** As always: the film's HDR10+ masked, its Dolby Vision RPU left in. */
    const val OFF = 0
    /** The film's HDR10+ to the decoder, its RPU left in (as before `ed394ac`). */
    const val PASS = 1
    /** The film's HDR10+ to the decoder, its RPU hidden ([DvBaseLayer.hideDolbyVision]). */
    const val PASS_HIDDEN = 2

    /** The property's value: "1" or "2", else [OFF]. */
    fun parse(value: String?): Int = when (value?.trim()) {
        "1" -> PASS
        "2" -> PASS_HIDDEN
        else -> OFF
    }

    /**
     * The mode for a decoder: [set] for a Dolby Vision profile 8 track with an HDR10 base ([signal], 8.1) given to the
     * HEVC decoder as it is ([dvOnHevc]); [OFF] for every other film.
     */
    fun modeFor(set: Int, dvOnHevc: Boolean, profile: Int?, signal: Int): Int =
        if (!dvOnHevc || profile != DvBaseLayer.SINGLE_LAYER_PROFILE || signal != DvBaseLayer.SIGNAL_HDR10) OFF
        else if (set == PASS || set == PASS_HIDDEN) set
        else OFF

    /** Before a sample goes to the decoder: its RPU hidden in [PASS_HIDDEN], in place. How many units were hidden. */
    fun prepare(mode: Int, data: ByteBuffer): Int = if (mode == PASS_HIDDEN) DvBaseLayer.hideDolbyVision(data) else 0

    /** Whether the film's HDR10+ is masked as a hybrid's ([Hdr10PlusWatch.sample]): as always unless the switch is on. */
    fun masksAsHybrid(dvOnHevc: Boolean, mode: Int): Boolean = dvOnHevc && mode == OFF

    /**
     * What the copy's facts keep ([PlayFacts.hdr10PlusHeld]): the file's own whatever the switch does, so a hybrid
     * stays [Hdr10PlusWatch.HYBRID] (or what the film's own rules found meanwhile, [kept]).
     */
    fun heldForCopy(mode: Int, found: Boolean, kept: Int): Int = when {
        !found -> 0
        mode != OFF && kept == 0 -> Hdr10PlusWatch.HYBRID
        else -> kept
    }

    /** The property as set now; [OFF] when it can't be read. */
    fun read(): Int = try {
        val get = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
        parse(get.invoke(null, PROPERTY, "") as? String)
    } catch (e: Throwable) {
        OFF
    }
}
