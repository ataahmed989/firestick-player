package app.fireplayer.player

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * HDR10+ found wanting ([Hdr10PlusWatch.MALFORMED], [Hdr10PlusWatch.GAPS]) in this screen's plays, held for the rest of
 * it: a film or episode the renderer is given again (a jump in the list and back, a new decoder, the player built again
 * after the TV's home screen) starts masked from its first frame, even before its finding is kept with the copy. The
 * finding is kept at once, whatever has been measured of the copy's rates ([keep], off the playback thread through
 * [later], once). Held by copy and video track: another track of the copy, and other copies, are looked at afresh.
 *
 * A copy with no lasting key ([key] null: a link from a list with nothing to know its file by) is held by its link for
 * this screen only and never kept: no key is made up from its name or from a link that may expire, and the log says so.
 */
class Hdr10PlusLatch(
    /** The copy at a link's lasting key ([MediaSpec] is kept under it); null when it has none. */
    private val key: (String) -> String?,
    /** What a play of a stream's copy kept of its HDR10+ ([MediaSpec.hdr10PlusHeld]). */
    private val saved: (PlayFacts.Stream) -> Int,
    /** Keeps a finding with the copy of a key; run through [later]. */
    private val keep: (String, Int) -> Unit,
    /** Runs a write later, off the playback thread. */
    private val later: (Runnable) -> Unit,
) : Hdr10PlusStreams.Copies {

    // Why, by copy (its key, else its link) and video track.
    private val held = ConcurrentHashMap<String, Int>()

    override fun keyOf(link: String): String? = key(link)

    override fun heldBefore(stream: PlayFacts.Stream): Int {
        id(stream.key ?: stream.link, stream.track)?.let { held[it] }?.let { return it }
        return try {
            saved(stream)
        } catch (e: RuntimeException) {
            0
        }
    }

    override fun found(stream: PlayFacts.Stream, why: Int) {
        val id = id(stream.key ?: stream.link, stream.track) ?: return
        if (held.put(id, why) == why) return
        val key = stream.key
        if (key == null) {
            Log.i(TAG, "HDR10+ found wanting is held for this play only: this copy has no lasting key, so later plays " +
                "can't be told")
            return
        }
        later(Runnable { keep(key, why) })
    }

    /** Why the copy of [key] or at [link] (any of its tracks) was found wanting in this screen's plays; else 0. Any thread. */
    fun heldFor(key: String?, link: String?): Int {
        for (copy in arrayOf(key, link)) {
            if (copy == null) continue
            val prefix = copy + SEP
            for ((id, why) in held) if (id.startsWith(prefix)) return why
        }
        return 0
    }

    /**
     * [spec], a save of the copy of [key] at [link], with what this screen found of its HDR10+ where it says nothing
     * held: a save never takes back a finding (Picture & sound may not have heard of it yet).
     */
    fun withHeld(spec: MediaSpec, key: String?, link: String?): MediaSpec {
        if (spec.hdr10PlusHeld != 0) return spec
        val why = heldFor(key, link)
        return if (why == 0) spec else spec.copy(hdr10Plus = true, hdr10PlusHeld = why)
    }

    private fun id(copy: String?, track: String?): String? = if (copy == null) null else copy + SEP + track.orEmpty()

    private companion object {
        const val TAG = "FirePlayer"
        const val SEP = "\n"
    }
}
