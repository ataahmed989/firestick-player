package app.fireplayer.player

import android.app.Activity
import android.os.Build
import android.util.Log

/**
 * Whether the TV is to get HDR10+, for the film's video renderer ([PacedVideoRenderer]): when it can't show it, or
 * Settings › This TV › HDR10+ is Off ([reaches]), HDR10+ is hidden from the decoder ([Hdr10PlusMask]); and what plays
 * of a copy found of its own HDR10+ before ([copies]: kept with the copy, and held for this screen), so it starts masked.
 * Read from the display as each player starts and again whenever the display changes (HDR turned on at the TV, the TV
 * switched or reconnected: the app's one display watch, [TvWatch], which Settings › This TV follows too), so a TV that
 * gains or loses HDR10+ in the middle of a film is followed from its next frame.
 * What a film's own HDR10+ adds to that is [Hdr10PlusWatch]'s. One per player, like [VsyncFix].
 */
class Hdr10PlusGate(
    private val activity: Activity,
    private val reaches: () -> Boolean = { true },
    /** What is known of each copy's HDR10+, and where a finding goes ([Hdr10PlusLatch]). */
    val copies: Hdr10PlusStreams.Copies = Hdr10PlusStreams.Copies.NONE,
) {

    /**
     * HDR10+ is hidden from the decoder: the TV doesn't report it, or Settings › This TV › HDR10+ is Off ([reaches],
     * read as the player starts and whenever the display changes), where the TV is promised the steady
     * HDR10 inside. Read on the playback thread.
     */
    @Volatile var mask = false
        private set

    /** Why ([Hdr10PlusWatch.PASS], [Hdr10PlusWatch.TV], [Hdr10PlusWatch.SETTING]). Read on the playback thread. */
    @Volatile var why = Hdr10PlusWatch.PASS
        private set

    private var running = false
    private var told = false

    private val follower = object : TvWatch.Follower {
        override fun displayChanged() {
            if (running) refresh()
        }
    }

    /** As the player is built, before its first frame reaches the decoder. Main thread. */
    fun start() {
        if (!running) {
            running = true
            TvWatch.of(activity).follow(follower)
        }
        refresh()
    }

    /** As the player is released. Main thread. */
    fun stop() {
        if (!running) return
        running = false
        TvWatch.of(activity).unfollow(follower)
    }

    private fun refresh() {
        val types = hdrTypes()
        val reports = types != null && Hdr10PlusMask.HDR_TYPE_HDR10_PLUS in types
        val now = reason(Hdr10PlusMask.shouldMask(Build.VERSION.SDK_INT, types), reports, reaches())
        if (now != why || !told) {
            told = true
            Log.i(TAG, when (now) {
                Hdr10PlusWatch.TV -> "The TV doesn't report HDR10+: HDR10+ metadata is kept from the decoder"
                Hdr10PlusWatch.SETTING -> "The TV reports HDR10+, and Settings > This TV > HDR10+ is Off: HDR10+ " +
                    "metadata is kept from the decoder"
                else -> "The TV reports HDR10+: HDR10+ metadata goes to the decoder"
            })
        }
        why = now
        mask = now != Hdr10PlusWatch.PASS
    }

    /** The HDR types the TV reports (Android 7 and later), or null when they can't be read. */
    @Suppress("DEPRECATION")
    private fun hdrTypes(): IntArray? = TvWatch.hdrTypes(runCatching { activity.windowManager.defaultDisplay }.getOrNull())

    companion object {
        private const val TAG = "FirePlayer"

        /**
         * Why HDR10+ is hidden for this TV: it doesn't report it ([tvLacks], [Hdr10PlusMask.shouldMask]); else it
         * [reports] HDR10+ and the setting is off ([reaches] false); or it isn't hidden. The setting only counts where
         * the TV reports HDR10+, which is where Settings › This TV shows it: an older Android can't report HDR10+ at
         * all, and a TV with HDR there is given it as before.
         */
        fun reason(tvLacks: Boolean, reports: Boolean, reaches: Boolean): Int = when {
            tvLacks -> Hdr10PlusWatch.TV
            reports && !reaches -> Hdr10PlusWatch.SETTING
            else -> Hdr10PlusWatch.PASS
        }
    }
}
