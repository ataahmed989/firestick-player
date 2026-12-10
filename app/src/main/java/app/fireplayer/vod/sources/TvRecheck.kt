package app.fireplayer.vod.sources

import app.fireplayer.vod.TvCapabilities
import app.fireplayer.vod.TvPlan

/**
 * Settings › This TV kept up to date on its own ([ThisTvReader]): whether a reading of the TV made as its display or
 * sound changed, or as the app came back to the front ([app.fireplayer.player.TvWatch]), is taken as the TV's, and
 * whether the lists rank again for it. Pure; main thread.
 *
 *  - The same values as the kept reading (its time aside): nothing is written and nothing ranks again. A TV switching
 *    refresh rate for a film is this: its HDR kinds, largest mode and sound stay as they were.
 *  - While the TV isn't there (no HDMI sound output: off, asleep or unplugged), or its display can't be read, a reading
 *    says nothing of it: the kept one stays.
 *  - Only more (HDR turned on at the TV, a receiver switched on, a bigger TV): taken at once.
 *  - Anything less is taken only when a reading [confirmMs] or more later says the same: an HDMI handshake, a TV waking
 *    or a receiver switching over can each read as less for a moment. A change that keeps changing is read again
 *    [maxRereads] times at most, and the kept reading then stays until the TV next changes.
 *  - A reading taken is written; the lists rank again only when the plan they rank by changes ([judge]'s planOf): a
 *    custom plan, HDR10+ Off and IMAX first are the viewer's and stay as they are.
 */
class TvRecheck(private val confirmMs: Long = CONFIRM_MS, private val maxRereads: Int = MAX_REREADS) {

    sealed class Step {
        /** The TV's values are the kept reading's. */
        object Same : Step()

        /** The reading says nothing of the TV (not connected, or its display couldn't be read): the kept one stays. */
        object Unknown : Step()

        /** Less than the kept reading: read the TV again in [CONFIRM_MS] before believing it. */
        object ReadAgain : Step()

        /** The readings kept changing: the kept one stays until the TV next changes. */
        object GaveUp : Step()

        /** [caps] is the TV's now: it's written, and the lists rank again when [rerank]. */
        data class Take(val caps: TvCapabilities, val rerank: Boolean) : Step()
    }

    /** A reading with less in it than the kept one, waiting to be read again; when it was read ([elapsed] ms). */
    private var held: TvCapabilities? = null
    private var heldAt = 0L
    private var rereads = 0

    /** Whether a reading is waiting to be read again. */
    val waiting: Boolean get() = held != null

    /**
     * What to do with [read] (null: nothing could be read), made at [now] (monotonic ms) while the TV was [connected],
     * against [saved], the reading kept. [planOf] is the plan the lists rank by for a reading.
     */
    fun judge(saved: TvCapabilities?, read: TvCapabilities?, connected: Boolean, now: Long, planOf: (TvCapabilities?) -> TvPlan): Step {
        if (read == null || !connected || read.maxWidth <= 0 || read.maxHeight <= 0) {
            reset()
            return Step.Unknown
        }
        if (saved != null && same(saved, read)) {
            reset()
            return Step.Same
        }
        if (saved == null || gainsOnly(saved, read)) {
            reset()
            return Step.Take(read, planOf(saved) != planOf(read))
        }
        val h = held
        if (h != null && same(h, read)) {
            if (now - heldAt >= confirmMs) {
                reset()
                return Step.Take(read, planOf(saved) != planOf(read))
            }
            return Step.ReadAgain
        }
        if (rereads >= maxRereads) {
            reset()
            return Step.GaveUp
        }
        held = read
        heldAt = now
        rereads++
        return Step.ReadAgain
    }

    /** Forgets a reading waiting to be read again (the viewer's own Check again was just taken). */
    fun reset() {
        held = null
        heldAt = 0L
        rereads = 0
    }

    companion object {
        /** How long after a reading with less in it the TV is read again, to see whether it says the same. */
        const val CONFIRM_MS = 4_000L
        /** How many times one change is read again at most. */
        const val MAX_REREADS = 3

        /** Whether [a] and [b] say the same of the TV: its HDR kinds, largest mode, sound and profile 7, not when. */
        fun same(a: TvCapabilities, b: TvCapabilities): Boolean =
            a.hdr == b.hdr && a.maxWidth == b.maxWidth && a.maxHeight == b.maxHeight && a.passthrough == b.passthrough &&
                a.dv7AsHdr10 == b.dv7AsHdr10

        /** Whether [read] has everything [saved] has (and more). */
        fun gainsOnly(saved: TvCapabilities, read: TvCapabilities): Boolean =
            read.hdr.containsAll(saved.hdr) && read.passthrough.containsAll(saved.passthrough) &&
                read.maxWidth >= saved.maxWidth && read.maxHeight >= saved.maxHeight &&
                (saved.dv7AsHdr10 == null || read.dv7AsHdr10 == saved.dv7AsHdr10)

        /** What changed, for the log (names only): "HDR: HDR, HDR10+ (was HDR); sound: AC3 (was AC3, EAC3)". */
        fun change(saved: TvCapabilities?, read: TvCapabilities): String {
            val out = ArrayList<String>()
            fun <T> sets(name: String, old: Set<T>?, new: Set<T>, label: (T) -> String) {
                if (old == new) return
                val now = new.joinToString(", ") { label(it) }.ifEmpty { "none" }
                out += if (old == null) "$name: $now" else "$name: $now (was ${old.joinToString(", ") { label(it) }.ifEmpty { "none" }})"
            }
            sets("HDR", saved?.hdr, read.hdr) { it.label }
            if (saved == null || saved.maxWidth != read.maxWidth || saved.maxHeight != read.maxHeight) {
                out += "largest mode: ${read.maxWidth}x${read.maxHeight}" + (saved?.let { " (was ${it.maxWidth}x${it.maxHeight})" } ?: "")
            }
            sets("sound", saved?.passthrough, read.passthrough) { it.name }
            return out.joinToString("; ")
        }
    }
}
