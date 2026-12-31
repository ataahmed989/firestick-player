package app.fireplayer.vod.ui

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import app.fireplayer.playback.SpareRoom
import app.fireplayer.shell.NavRail
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.Perf
import app.fireplayer.vod.VodRepository
import app.fireplayer.vod.data.Brand
import app.fireplayer.vod.data.Service
import app.fireplayer.vod.data.VodRepositories
import java.util.EnumMap
import java.util.EnumSet

/**
 * The shell's Films & Shows tabs (Search, Home, Movies, TV Shows, My List): a [VodPage] for each, made the first time its tab opens, in
 * the shell's page container. Only the selected one is shown and running; the others are hidden with their timers
 * stopped and pictures let go. The pages get their titles from the app's one repository ([VodRepositories]: Cinemeta,
 * TMDB and the library on this TV).
 */
class VodPages(private val context: Context, private val host: VodPage.Host, private val container: FrameLayout) : SpareRoom.Extra {

    private val pages = EnumMap<VodTab, VodPage>(VodTab::class.java)
    /** The streaming services' pages, each made the first time it opens: the one shared page, with that service's rows. */
    private val servicePages = EnumMap<Service, VodPage>(Service::class.java)
    /** Disney+'s studio pages (a studio's rows of titles), each made the first time it opens. */
    private val studioPages = EnumMap<Brand, VodPage>(Brand::class.java)
    private val all: List<VodPage> get() = pages.values + servicePages.values + studioPages.values
    private var started = false

    /** The page shown, or null on another tab. */
    var current: VodPage? = null
        private set

    fun isVodTab(tab: NavRail.Tab): Boolean = pageOf(tab) != null || tab.isService

    /**
     * Shows [tab]'s page (hiding the others), or only hides them for a tab that isn't one. On a service's tab, the page
     * of [service]; with [studio], that studio's page in the service's place (the service's stays as it was left, for
     * Back).
     */
    fun show(tab: NavRail.Tab, service: Service? = null, studio: Brand? = null) = Perf.trace("tab page show") { showNow(tab, service, studio) }

    private fun showNow(tab: NavRail.Tab, service: Service?, studio: Brand?) {
        val p = pageOf(tab)
        // A page made ahead is seen now: kept as any page is.
        if (p != null) prebuiltUnseen.remove(p)
        val s = service?.takeIf { tab.isService }
        val b = studio?.takeIf { s != null }
        // Pages made ahead and not seen yet are hidden already: hiding them again would lose the place they stand at.
        for ((k, page) in pages) if (k != p && k !in prebuiltUnseen) page.hide()
        for ((k, page) in servicePages) if (k != s || b != null) page.hide()
        for ((k, page) in studioPages) if (k != b) page.hide()
        val page = when {
            b != null -> studioPages.getOrPut(b) { make(VodTab.HOME, s, b) }
            s != null -> servicePages.getOrPut(s) { make(VodTab.HOME, s, null) }
            p != null -> pages.getOrPut(p) { make(p, null, null) }
            else -> null
        }
        val before = current
        current = page
        page?.show()
        if (page != null && page !== before) Perf.untilDrawn(Perf.TAB_PAGE, page.root)
    }

    private fun make(tab: VodTab, service: Service?, studio: Brand?) = Perf.trace("tab page build") {
        // "tab page views": the page's views made and put in place (its rows' own, "tab page rows", inside).
        Perf.trace("tab page views") {
            VodPage(context, host, ::repository, tab, service, studio, places.remove(PagePlace.keyOf(tab, service, studio))).also {
                container.addView(it.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }.also { if (started) it.start() }
    }

    /** Where the viewer was on each page let go of while hidden ([releaseHidden]), for the page made again in its place. */
    private val places = HashMap<String, PagePlace>()

    /**
     * The pages out of sight go altogether (a film plays, Live TV is watched a while, the TV is short of memory): their
     * views, rows and glass (1 to 2 MB each, and what Android's collections have to go through every time). Each keeps
     * its place ([PagePlace]): made again the next time its tab opens, from the titles kept in memory and on disk and
     * the pictures on disk, as on a first open, it opens on the row and cards the viewer left it on. The page shown, the
     * Home tab's own page (Back from a service's page and the live picture go there), and under a studio's page its
     * service's page (Back returns there), stay as they are. How many went.
     */
    fun releaseHidden(): Int {
        val shown = current
        var count = 0
        for (map in listOf<MutableMap<*, VodPage>>(pages, servicePages, studioPages)) {
            val it = map.values.iterator()
            while (it.hasNext()) {
                val page = it.next()
                if (!PagePlace.goes(page === shown, page.tab, page.service, page.studio, shown?.service, shown?.studio)) continue
                places[PagePlace.keyOf(page.tab, page.service, page.studio)] = page.place()
                page.release()
                container.removeView(page.root)
                it.remove()
                count++
            }
        }
        prebuiltUnseen.retainAll(pages.keys)
        return count
    }

    /**
     * Settings › Picture-in-picture › Recent channels changed: the pages that show it (Home, Movies and TV Shows; not a
     * service's or a studio's page, [app.fireplayer.live.ui.PipRules.recentChannels]) go, each keeping its place
     * ([PagePlace]), and are made again for the new layout the next time they show (the shown one at once:
     * [HomeActivity] shows it again). The others stay.
     */
    fun remakeHomeLayouts() {
        val shown = current
        for (map in listOf<MutableMap<*, VodPage>>(pages, servicePages, studioPages)) {
            val it = map.values.iterator()
            while (it.hasNext()) {
                val page = it.next()
                if (!recentChannelsPage(page)) continue
                places[PagePlace.keyOf(page.tab, page.service, page.studio)] = page.place()
                page.release()
                container.removeView(page.root)
                it.remove()
                if (page === shown) current = null
            }
        }
        prebuiltUnseen.retainAll(pages.keys)
    }

    private fun recentChannelsPage(page: VodPage): Boolean =
        page.service == null && page.studio == null && (page.tab == VodTab.HOME || page.tab == VodTab.MOVIES || page.tab == VodTab.SHOWS)

    /**
     * Every page goes, the one shown and Home's too, and no place is kept: another profile is in use, so each tab's page
     * is made again for it the next time it opens.
     */
    fun releaseAll() {
        // What's kept only while nothing plays goes first (it may hold these pages' pictures).
        SpareRoom.busy("pages released")
        removeLeaving()
        for (page in all) {
            page.release()
            container.removeView(page.root)
        }
        pages.clear()
        servicePages.clear()
        studioPages.clear()
        places.clear()
        prebuiltUnseen.clear()
        current = null
        // Spare time comes back as after any busy edge (nothing else here would ask: Home stays on screen).
        SpareRoom.check()
    }

    // ---- Spare time ([SpareRoom]) --------------------------------------------------------------------------------------

    /** Tabs whose pages were made ahead in spare time and haven't been seen yet: they go when it ends ([spareOff]). */
    private val prebuiltUnseen = EnumSet.noneOf(VodTab::class.java)
    /** Pages made ahead let go of at a busy edge, their views still to be taken out of the screen ([afterOff]). */
    private val leaving = ArrayList<VodPage>(PREBUILT.size)
    private val prebuild = Runnable { prebuildNext() }
    /** The pictures' queue emptied: what's decoded ahead next, once the screen is still. */
    private val pumpIdle = Runnable {
        TitleWarm.pumpArt()
        current?.pumpAhead()
    }

    override val what = "pages"

    /**
     * Spare time began: Movies' and TV Shows' pages are made ahead in quiet moments (one each time, a second apart at
     * least), and the shown page decodes the pictures its next moves would bind ([VodPage.pumpAhead]).
     */
    override fun spareOn() {
        SpareRoom.whenQuiet(prebuild)
        // As the pictures' queue empties: a title rested on has its backdrop decoded first, then the shown page's next
        // moves' pictures, one at a time, each once the screen is still (never beside a move's frames).
        ImageLoader.onIdle = { SpareRoom.whenStill(pumpIdle) }
        current?.spareBegan()
    }

    /**
     * Spare time ended: the pages made ahead and not yet seen go, the way a hidden page goes ([releaseHidden]: its
     * place kept), as if they'd never been made; nothing more is decoded ahead. Here only what's quick: their loads
     * stop and they're let go of; their views leave the screen's tree just after ([afterOff]). How many pages went.
     */
    override fun spareOff(): Int {
        ImageLoader.onIdle = null
        for (page in all) page.stopAhead()
        var count = 0
        for (tab in prebuiltUnseen) {
            val page = pages[tab] ?: continue
            if (page === current) continue
            places[PagePlace.keyOf(page.tab, page.service, page.studio)] = page.place()
            page.release()
            pages.remove(tab)
            leaving += page
            count++
        }
        prebuiltUnseen.clear()
        return count
    }

    /** The pages let go of at the busy edge leave the screen's tree now (hundreds of views: after the film was asked for). */
    override fun afterOff() = removeLeaving()

    private fun removeLeaving() {
        for (page in leaving) container.removeView(page.root)
        leaving.clear()
    }

    /** One tab's page not made yet, made ahead (hidden, its titles loading, no pictures), then the next in another quiet moment. */
    private fun prebuildNext() {
        if (!started || !SpareRoom.spare) return
        val tab = PREBUILT.firstOrNull { it !in pages } ?: return
        Perf.trace("page prebuild") {
            val page = make(tab, null, null)
            pages[tab] = page
            // As showNow leaves a page that isn't shown: hidden, its timers stopped; its titles load now.
            page.hide()
            page.preload()
            prebuiltUnseen += tab
        }
        if (PREBUILT.any { it !in pages }) SpareRoom.whenQuiet(prebuild)
    }

    fun start() {
        started = true
        for (page in all) page.start()
    }

    fun stop() {
        started = false
        for (page in all) page.stop()
    }

    fun release() {
        removeLeaving()
        for (page in all) page.release()
    }

    fun applyLook() {
        for (page in all) page.applyLook()
    }

    /** Search opens anew, on its history: what it kept for Back from a game ([VodPage.keepSearch]) goes. */
    fun freshSearch() {
        pages[VodTab.SEARCH]?.freshSearch()
    }

    /** Home's recent channels read again on the page shown (the others read theirs as they show). */
    fun refreshRecent() {
        current?.refreshRecent()
    }

    /** Memory is short: the shown page keeps only its chosen row's pictures (hidden pages hold none). */
    fun trimImages() {
        current?.trimImages()
    }

    /** The shown page's keys (Back for its small window, its title pages and See all). */
    fun dispatchKey(event: KeyEvent): Boolean = current?.dispatchKey(event) ?: false

    /** The live picture leaves every page but [keep] (Home and Search have one; a hidden page holds no focus). */
    fun pipOffExcept(keep: VodPage?) {
        for (page in all) if (page !== keep) page.setPip(false, muted = false)
    }

    /** Whether a title page is open over the shown page. */
    fun hasTitle(): Boolean = current?.hasTitle() == true

    /**
     * The repository, made the first time a page asks. Null if it couldn't be made: the page then shows "Couldn't load
     * titles" with Try again, which asks here again.
     */
    private fun repository(): VodRepository? = try {
        VodRepositories.get(context)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Films & Shows data not started: ${e.javaClass.simpleName}")
        null
    }

    private fun pageOf(tab: NavRail.Tab): VodTab? = when (tab) {
        NavRail.Tab.SEARCH -> VodTab.SEARCH
        NavRail.Tab.HOME -> VodTab.HOME
        NavRail.Tab.MOVIES -> VodTab.MOVIES
        NavRail.Tab.SHOWS -> VodTab.SHOWS
        NavRail.Tab.MY_LIST -> VodTab.MY_LIST
        else -> null
    }

    private companion object {
        const val TAG = "FirePlayerVod"
        /** The tabs whose pages spare time makes ahead, in this order. */
        val PREBUILT = listOf(VodTab.MOVIES, VodTab.SHOWS)
    }
}
