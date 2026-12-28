package app.fireplayer.vod.play

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import app.fireplayer.vod.Trailers

/**
 * SmartTube on this TV, where the title pages' trailers play: whether it's there, a trailer opened in it, and it closed
 * after ([TrailerTrip]). Back in its player comes straight back here: opened by another app's link, SmartTube goes
 * behind that app instead of to its own pages. Main thread.
 */
class SmartTube(private val activity: Activity) {

    private val trip = TrailerTrip(MainTicker) { close() }

    /** The SmartTube that takes a trailer's link, or null; looked for when first asked, and again after [stopped]. */
    private var app: String? = null
    private var looked = false

    /** A trailer is open in it (this screen hasn't shown since). */
    val open: Boolean get() = trip.out

    /** Whether SmartTube is on this TV. */
    fun isHere(): Boolean = find() != null

    private fun find(): String? {
        if (!looked) {
            looked = true
            app = APPS.firstOrNull { intent(it, id = "").resolveActivity(activity.packageManager) != null }
        }
        return app
    }

    /** YouTube's video [id] plays in SmartTube; false when it couldn't be opened. */
    fun play(id: String): Boolean {
        val to = find() ?: return false
        trip.opened()
        return try {
            activity.startActivity(intent(to, id))
            true
        } catch (e: ActivityNotFoundException) {
            failed(e)
        } catch (e: SecurityException) {
            failed(e)
        }
    }

    private fun failed(e: Exception): Boolean {
        Log.w(TAG, "Trailer not opened: ${e.javaClass.simpleName}")
        trip.failed()
        return false
    }

    /**
     * Its player closes at the trailer's end, which comes back here by itself, and the trailer stays out of the watch
     * history (both SmartTube's own switches; a version without one leaves it).
     */
    private fun intent(app: String, id: String) = Intent(Intent.ACTION_VIEW, Uri.parse(Trailers.link(id))).setPackage(app)
        .putExtra("finish_on_ended", true)
        .putExtra("INCOGNITO_INTENT", true)

    /** A trailer was open in it when Android closed FirePlayer: it's closed now that this screen is back. */
    fun reopened() = trip.opened()

    /** This screen shows (again). */
    fun shown() = trip.back()

    /** This screen went out of sight. */
    fun stopped() {
        trip.away()
        // It may be installed, or gone, by the time this screen is back.
        looked = false
    }

    /** Closes it if it's out of sight (Android never closes an app on screen this way). */
    private fun close() {
        val to = find() ?: return
        try {
            (activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.killBackgroundProcesses(to)
        } catch (e: SecurityException) {
            Log.w(TAG, "SmartTube not closed: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "FirePlayerTrailer"
        /** Its releases, its test versions, F-Droid's (the manifest's queries name them too). */
        val APPS = listOf("org.smarttube.stable", "org.smarttube.beta", "app.smarttube.fdroid")
    }
}
