package app.fireplayer.vod.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import app.fireplayer.playback.SpareRoom
import app.fireplayer.playback.SpareRules
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.Perf
import app.fireplayer.vod.Cancel
import app.fireplayer.vod.Title
import app.fireplayer.vod.VodRepository
import app.fireplayer.vod.hasImdbId

/**
 * Spare time only ([SpareRoom]): a title card focus rests on a moment (one whose OK opens its title page, not a
 * Continue card, whose OK plays) has its title page's details, More Like This and backdrop fetched ahead, so OK opens
 * the page with them there. One after the other, each only once the one before is in: the details (kept where any
 * opening keeps them, the repository's few, [VodRepository.details]); then More Like This, on disk only
 * ([VodRepository.moreLikeThisAhead]: the title page reads it there); and the backdrop, decoded into memory and kept
 * only while spare ([ImageLoader.keepWhileSpare]), queued only once the screen is still ([SpareRoom.whenStill]: its decode
 * never runs beside a move's frames) and no picture is queued or on its way ([pumpArt]), so it never holds up a card's
 * own; once decoded it's sent to the graphics chip ahead too ([decoded]), so the page's first frame doesn't upload it.
 * The logo's bytes go on disk. Two titles at most: a third lets go of the oldest. A busy edge stops it all
 * ([spareOff]). Main thread.
 */
object TitleWarm : SpareRoom.Extra {
    /** Focus resting this long on a card warms its title (a reading pace from card to card doesn't). */
    const val REST_MS = 600L
    /** Titles warmed at once, at most. */
    const val KEEP = 2

    override val what = "titles"

    private class Warm(val title: Title) {
        var details: Cancel? = null
        var more: Cancel? = null
        /** The backdrop to decode once the pictures' queue is empty; null when none is waiting. */
        var art: String? = null
        /** Its backdrop and logo were chosen (with the first details: once, as the title page decides its own). */
        var artChosen = false
        val keys = ArrayList<String>(1)
    }

    private val warms = ArrayDeque<Warm>()
    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private val pumpTask = Runnable { pumpArt() }

    /** Focus is on [title]'s card: warmed after [REST_MS] if it's still there then, and spare. */
    fun rest(repo: VodRepository?, title: Title) {
        leave()
        if (repo == null || !title.hasImdbId || SpareRoom.state != SpareRules.State.SPARE) return
        if (warms.any { it.title.id == title.id }) return
        val r = Runnable {
            pending = null
            warm(repo, title)
        }
        pending = r
        main.postDelayed(r, REST_MS)
    }

    /** Focus moved on before the rest was long enough. */
    fun leave() {
        pending?.let { main.removeCallbacks(it) }
        pending = null
    }

    private fun warm(repo: VodRepository, title: Title) = Perf.trace("title warm") {
        if (!SpareRoom.spare || warms.any { it.title.id == title.id }) return@trace
        while (warms.size >= KEEP) drop(warms.removeFirst())
        val w = Warm(title)
        warms.addLast(w)
        w.details = repo.details(title) { d, fresh ->
            if (w !in warms || !SpareRoom.spare) return@details
            if (!w.artChosen) {
                w.artChosen = true
                // The backdrop the title page shows: the card's own, else the details' (decided once, as the page does).
                w.art = title.background ?: d.title.background
                (title.logo ?: d.title.logo)?.let { ImageLoader.prefetch(it) }
                // Decoded once the screen is still (focus may have moved on meanwhile: never beside a move's frames).
                SpareRoom.whenStill(pumpTask)
            }
            // More Like This once the details are in (they share the meta and TMDB's details): never two at once.
            if (fresh && w.more == null) w.more = repo.moreLikeThisAhead(title) { _, _ -> }
        }
    }

    /**
     * The backdrop of the newest title warmed that waits for one, decoded now if no picture is queued or on its way
     * (a card's own picture always goes first); else again when the queue empties ([ImageLoader.onIdle], once the screen
     * is still). Called on a still screen ([SpareRoom.whenStill]). Main thread.
     */
    fun pumpArt() {
        if (warms.isEmpty() || !SpareRoom.spare) return
        while (ImageLoader.idleForSpare()) {
            val w = warms.lastOrNull { it.art != null } ?: return
            val url = w.art ?: return
            w.art = null
            val key = HeaderArt.ArtSpec.TITLE.warmSpare(url, ready = ::decoded) ?: continue
            if (key !in w.keys) w.keys += key
            return
        }
    }

    /**
     * A warmed backdrop is in memory (no page waiting for it): it's sent to the graphics chip too, once the screen is
     * still ([SpareRoom.whenStill]), so the title page's first frame draws it rather than uploading 2 MB first (some
     * 2-5 ms of that frame on a Fire TV Stick 4K Max). Android does the upload on its render thread between frames
     * ([Bitmap.prepareToDraw]); the chip lets it go again whenever it needs the room. Main thread.
     */
    private fun decoded(key: String, bitmap: Bitmap) {
        SpareRoom.whenStill(Runnable { upload(key, bitmap) })
    }

    private fun upload(key: String, bitmap: Bitmap) {
        // Let go of meanwhile (a third title warmed, spare time over): nothing to send.
        if (!SpareRoom.spare || warms.none { key in it.keys } || ImageLoader.cached(key) !== bitmap) return
        Perf.trace("title art upload ahead") { bitmap.prepareToDraw() }
    }

    private fun drop(w: Warm) {
        w.details?.cancel()
        w.more?.cancel()
        w.art = null
        for (k in w.keys) ImageLoader.dropSpare(k)
    }

    override fun spareOn() = Unit

    /** Loads under way stop; the backdrops kept go with the rest of spare time's pictures ([ImageLoader.dropSpareKept]). */
    override fun spareOff(): Int {
        leave()
        val n = warms.size
        for (w in warms) {
            w.details?.cancel()
            w.more?.cancel()
            w.art = null
        }
        warms.clear()
        return n
    }
}
