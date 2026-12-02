package app.fireplayer.vod.data

import app.fireplayer.history.ContinueNotice
import app.fireplayer.history.ContinueWatching
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import app.fireplayer.data.KeyStore
import app.fireplayer.data.Settings
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import app.fireplayer.subs.Tmdb
import app.fireplayer.vod.Page
import app.fireplayer.vod.VodRepository
import app.fireplayer.vod.play.KeptTracks
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The app's one [VodRepository] (main process only): `VodRepositories.get(context)` from any page. Its threads are
 * daemons below the UI's priority and live as long as the process; its database is `vod.db`, its cache `cache/vod`.
 */
object VodRepositories {

    @Volatile private var instance: DefaultVodRepository? = null

    fun get(context: Context): VodRepository = repository(context)

    /** The same, as its class: for later steps that need [DefaultVodRepository.library] (playback progress). */
    fun repository(context: Context): DefaultVodRepository =
        instance ?: synchronized(this) { instance ?: create(context.applicationContext).also { instance = it } }

    private fun create(app: Context): DefaultVodRepository {
        val keys = KeyStore.of(app)
        val db = VodDb(app)
        val handler = Handler(Looper.getMainLooper())
        val main = Executor { handler.post(it) }
        val startProfile = Profiles.of(app).current().id
        var made: DefaultVodRepository? = null
        return DefaultVodRepository(
            http = UrlHttp,
            tmdb = TmdbSource.of(Tmdb({ keys[KeyStore.Key.TMDB] }, Tmdb.Memory.inProcess())),
            tmdbKey = { keys[KeyStore.Key.TMDB] },
            cache = JsonCache(File(app.cacheDir, "vod"), System::currentTimeMillis),
            idStore = db,
            libraryStore = db,
            main = main,
            // Cached rows come from here: a little below the UI, above the fetching threads.
            io = Executors.newSingleThreadExecutor(threads("FirePlayerVodDisk", Process.THREAD_PRIORITY_DEFAULT + Process.THREAD_PRIORITY_LESS_FAVORABLE)),
            net = Executors.newFixedThreadPool(3, threads("FirePlayerVodNet", Process.THREAD_PRIORITY_BACKGROUND)),
            lookups = Executors.newFixedThreadPool(3, threads("FirePlayerVodLookups", Process.THREAD_PRIORITY_BACKGROUND)),
            rowStore = PrefsRowStore(Settings.of(app)) { made?.profile ?: startProfile },
            // The sound and subtitles last chosen for a film or episode go when its copy left does.
            keptWithCopy = KeptTracks.of(app),
            // Another profile's library is in a file of its own, with its own kept sound and subtitles.
            stores = { id ->
                if (id == ProfileRules.FIRST) db to KeptTracks.of(app)
                else VodDb(app, ProfileRules.vodDbName(id)) to KeptTracks.of(app, id)
            },
            startProfile = startProfile,
        ).also { repo ->
            made = repo
            // Glass Home's Continue Watching rows are made from the libraries (history/ContinueProvider): it's told of
            // every change (a play's saves, a Remove here or there, a mark, a film or episode finished), once per burst
            // and per profile. The first profile's at "items", as before profiles (an older Glass Home is woken by those
            // only); another's at "profiles/<id>". Main thread.
            val notices = HashMap<String, ContinueNotice>()
            repo.addAnyLibraryListener { id ->
                notices.getOrPut(id) {
                    val uri = if (id == ProfileRules.FIRST) ContinueWatching.ITEMS else profileUri(id)
                    ContinueNotice({ handler.post(it) }) { app.contentResolver.notifyChange(uri, null) }
                }.changed()
            }
        }
    }

    /** Where Glass Home hears of profile [id]'s Continue Watching (not the first's, which is [ContinueWatching.ITEMS]). */
    private fun profileUri(id: String): Uri = Uri.parse("content://${ContinueWatching.AUTHORITY}/profiles/$id")

    /**
     * Settings › Rows' choices in the app's settings file, a key per page (shared by every profile); Home's services order
     * is the profile in use's ([profile]: [ProfileRules.key]).
     */
    internal class PrefsRowStore(private val sp: SharedPreferences, private val profile: () -> String) : RowLayoutStore {
        override fun read(page: Page): String? = sp.getString(key(page), null)
        override fun write(page: Page, text: String?) {
            sp.edit().apply { if (text == null) remove(key(page)) else putString(key(page), text) }.apply()
        }

        override fun readServices(): String? = sp.getString(ProfileRules.key(SERVICES, profile()), null)
        override fun writeServices(text: String?) {
            val key = ProfileRules.key(SERVICES, profile())
            sp.edit().apply { if (text == null) remove(key) else putString(key, text) }.apply()
        }

        private fun key(page: Page) = "vod_rows_" + RowLayouts.prefix(page)

        companion object {
            const val SERVICES = "vod_services_order"
        }
    }

    /** Daemon threads below the UI's priority, so rows never compete with the UI or a playing film. */
    internal fun threads(name: String, priority: Int) = java.util.concurrent.ThreadFactory { r ->
        Thread({
            Process.setThreadPriority(priority)
            r.run()
        }, name).apply { isDaemon = true }
    }
}
