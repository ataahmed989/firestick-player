package app.fireplayer.player

/**
 * TEST BUILDS ONLY, for the comparison in docs/next/hdr/hdr10plus-after-seek.md. Take it out before the fix is merged.
 *
 * Whether a jump where [Hdr10PlusRenew] would make the 4K Max's HEVC decoder afresh flushes it instead, as main does.
 * Set from adb only (`adb shell setprop debug.fireplayer.hdr10plusjump flush`), never from the app. Unset or any other
 * value: [RENEW], the fix as it is. It's read at each jump where the decoder would be made afresh, so one film can be
 * compared both ways at the same places. A debug property is gone at the next restart of the TV.
 *
 * With it comes one log line a jump on that decoder: how long after the jump its first sample went to the decoder. In a
 * flush that's the wait for the film's data; made afresh it's that or the new decoder's making, whichever is longer.
 */
object Hdr10PlusJumpSwitch {
    const val PROPERTY = "debug.fireplayer.hdr10plusjump"

    /** The fix as it is: made afresh where [Hdr10PlusRenew.jumped] says so. */
    const val RENEW = 0
    /** Main's way: flushed at every jump. */
    const val FLUSH = 1

    /** The property's value: "flush" (spaces around it aside), else [RENEW]. */
    fun parse(value: String?): Int = if (value?.trim() == "flush") FLUSH else RENEW

    /** Whether the decoder is made afresh at a jump: [wanted] by [Hdr10PlusRenew.jumped], unless [set] is [FLUSH]. */
    fun afresh(wanted: Boolean, set: Int): Boolean = wanted && set != FLUSH

    /** How a jump went, for [firstSampleLine]. */
    fun how(wanted: Boolean, afresh: Boolean): String = when {
        afresh -> "made afresh"
        wanted -> "flushed by the switch"
        else -> "flushed"
    }

    /** The log's line for the first sample to the decoder after a jump, [afterMs] after it. */
    fun firstSampleLine(afterMs: Long, how: String): String =
        "TEST jump: first sample to the HEVC decoder $afterMs ms after the jump ($how)"

    /** The property as set now; [RENEW] when it can't be read. */
    fun read(): Int = try {
        val get = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
        parse(get.invoke(null, PROPERTY, "") as? String)
    } catch (e: Throwable) {
        RENEW
    }
}
