package app.fireplayer.vod.ui

import android.os.Handler
import android.os.Looper
import app.fireplayer.playback.SpareRoom
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.Perf
import app.fireplayer.vod.Cancel
import app.fireplayer.vod.Title
import app.fireplayer.vod.VodRepository
import app.fireplayer.vod.hasImdbId

/**
 * Spare time only ([SpareRoom]): a title card focus rests on a moment has its title page's details, More Like This
 * and backdrop fetched ahead, so OK opens the page with them there. The details and More Like This go where any
 * opening keeps them (the repository's stores, which have their own limits); the backdrop is decoded into memory and
 * kept only while spare ([ImageLoader.keepWhileSpare]), the logo's bytes put on disk. Two titles at most: a third
 * lets go of the oldest. A busy edge stops it all ([spareOff]). Main thread.
 */
object TitleWarm : SpareRoom.Extra {
    /** Focus resting this long on a card warms its title. */
    const val REST_MS = 400L
    /** Titles warmed at once, at most. */
    const val KEEP = 2

    override val what = "titles"

    private class Warm(val id: String) {
        var details: Cancel? = null
        var more: Cancel? = null
        val keys = ArrayList<String>(1)
    }

    private val warms = ArrayDeque<Warm>()
    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    /** Focus is on [title]'s card: warmed after [REST_MS] if it's still there then, and spare. */
    fun rest(repo: VodRepository?, title: Title) {
        leave()
        if (repo == null || !title.hasImdbId || SpareRoom.state != app.fireplayer.playback.SpareRules.State.SPARE) return
        if (warms.any { it.id == title.id }) return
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
        if (!SpareRoom.spare || warms.any { it.id == title.id }) return@trace
        while (warms.size >= KEEP) drop(warms.removeFirst())
        val w = Warm(title.id)
        warms.addLast(w)
        title.background?.let { art(w, it) }
        w.details = repo.details(title) { d, _ ->
            if (w in warms && SpareRoom.spare) {
                (title.background ?: d.title.background)?.let { art(w, it) }
                (title.logo ?: d.title.logo)?.let { ImageLoader.prefetch(it) }
            }
        }
        w.more = repo.moreLikeThis(title) { _, _ -> }
    }

    /** The backdrop as the title page decodes it, kept while spare. */
    private fun art(w: Warm, url: String) {
        val key = HeaderArt.ArtSpec.TITLE.warmSpare(url) ?: return
        if (key !in w.keys) w.keys += key
    }

    private fun drop(w: Warm) {
        w.details?.cancel()
        w.more?.cancel()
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
        }
        warms.clear()
        return n
    }
}
