package app.fireplayer.profiles

import android.content.Context
import app.fireplayer.data.Settings
import app.fireplayer.live.LiveDb
import app.fireplayer.live.ui.LivePrefs
import app.fireplayer.vod.data.SearchHistory
import app.fireplayer.vod.data.VodRepositories
import app.fireplayer.vod.play.KeptTracks
import java.io.File

/**
 * Where a profile's own data is, apart from the settings ([ProfileRules.key]): its library database
 * ([ProfileRules.vodDbName]), the sound and subtitles kept with its copies ([ProfileRules.keptFile]), its Live TV recents
 * ([LiveDb.deleteRecents]), its search history ([SearchHistory]) and its picture ([picture]). The first profile's are
 * today's and are never deleted.
 */
object ProfileData {

    /** The profile's picture: small, square, kept on this TV only (never in a backup). */
    fun picture(context: Context, id: String): File = File(File(context.noBackupFilesDir, DIR), "$id.jpg")

    /** Whether anything a profile of [id] had is still there. Asked when one is added, never at the start. */
    fun hasLeftovers(context: Context, id: String): Boolean =
        runCatching {
            context.databaseList().contains(ProfileRules.vodDbName(id)) ||
                keptXml(context, id).exists() ||
                picture(context, id).exists()
        }.getOrDefault(false)

    /**
     * Deletes profile [id] and everything it had: taken off the list first (so nothing asks for it again), its library let
     * go, then on the library's own thread, after its last writes and with its database closed: the database, the kept
     * sound and subtitles, its settings, its Live TV recents, its search history and its picture. Never the first profile.
     * Main thread.
     */
    fun delete(context: Context, id: String) {
        if (id == ProfileRules.FIRST || !ProfileRules.validId(id)) return
        val app = context.applicationContext
        Profiles.of(app).remove(id)
        VodRepositories.repository(app).forgetProfile(id) { wipe(app, id) }
    }

    private fun wipe(app: Context, id: String) {
        runCatching { app.deleteDatabase(ProfileRules.vodDbName(id)) }
        runCatching {
            KeptTracks.drop(id)
            app.getSharedPreferences(ProfileRules.keptFile(id), Context.MODE_PRIVATE).edit().clear().commit()
            // API 22 has no deleteSharedPreferences.
            keptXml(app, id).delete()
        }
        runCatching {
            val sp = Settings.of(app)
            val suffix = "@$id"
            val gone = sp.all.keys.filter { it.endsWith(suffix) }
            if (gone.isNotEmpty()) sp.edit().apply { gone.forEach { remove(it) } }.apply()
        }
        runCatching {
            // Its last Live TV channel, guide place and (a kids profile's) guide scope ([app.fireplayer.live.ui.LivePrefs]).
            val sp = app.getSharedPreferences(LivePrefs.FILE, Context.MODE_PRIVATE)
            sp.edit().remove(ProfileRules.key("last_channel", id)).remove(ProfileRules.key("focus", id))
                .remove(ProfileRules.key(LivePrefs.SCOPE_KIDS, id)).apply()
        }
        runCatching { LiveDb.get(app).deleteRecents(id) }
        runCatching { SearchHistory.forget(app, id) }
        runCatching { picture(app, id).delete() }
    }

    private fun keptXml(context: Context, id: String): File =
        File(File(context.applicationInfo.dataDir, "shared_prefs"), ProfileRules.keptFile(id) + ".xml")

    private const val DIR = "profiles"
}
