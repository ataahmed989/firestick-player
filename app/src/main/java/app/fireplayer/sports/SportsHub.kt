package app.fireplayer.sports

import android.annotation.SuppressLint
import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.OperationCanceledException
import android.os.Process
import app.fireplayer.data.Prefs
import app.fireplayer.live.Channel
import app.fireplayer.live.GuideScope
import app.fireplayer.live.LiveDb
import app.fireplayer.live.LiveLimit
import app.fireplayer.live.LiveSearch
import app.fireplayer.profiles.Profiles
import app.fireplayer.vod.data.HttpStatus
import app.fireplayer.vod.data.JsonCache
import app.fireplayer.vod.data.VodRepositories
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** What Home's row of games has of Sports ([app.fireplayer.sports.ui.HomeGames]). */
interface HomeSports {
    val choice: SportsChoice
    val feed: SportsFeed
    /** A picture plays beside the page. */
    fun calm(on: Boolean)
    /** The games [keep] had last for this profile, for the row to begin with; told on the main thread. */
    fun kept(told: (List<Game>) -> Unit)
    fun keep(games: List<Game>)
}

/**
 * What the app's screens share of Sports: the games ([feed]), what the profile in use chose ([choice]) and the channels
 * a game may be on ([find]). Made when the Sports page or a search first asks for it. Nothing in it runs by itself: its
 * two threads end when there's nothing to read, and the feed asks for games only while a screen wants them. Main thread.
 */
class SportsHub private constructor(private val app: Context) : HomeSports {

    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(app)
    private val pool = ThreadPoolExecutor(
        THREADS, THREADS, 20, TimeUnit.SECONDS, LinkedBlockingQueue(),
        VodRepositories.threads("FirePlayerSports", Process.THREAD_PRIORITY_BACKGROUND),
    ).apply { allowCoreThreadTimeOut(true) }
    private val cache = JsonCache(File(app.cacheDir, "sports"), System::currentTimeMillis)

    override val feed = SportsFeed(Net(), cache, pool, { main.post(it) }, Wait(main), System::currentTimeMillis, { TimeZone.getDefault() })

    init {
        pool.execute { cache.trim(CACHE_MOST, CACHE_KEEP) }
    }

    /** A picture plays beside the page ([on]): games are read one at a time. */
    override fun calm(on: Boolean) {
        pool.corePoolSize = if (on) 1 else THREADS
    }

    // ---- What the profile chose -----------------------------------------------------------------------------------------

    private var chosenBy: String? = null
    private var chosen = SportsChoice()

    /** The current profile's; read again once another is in use. */
    override val choice: SportsChoice
        get() {
            val id = Profiles.of(app).current().id
            if (id != chosenBy) {
                chosenBy = id
                chosen = SportsChoice.read(prefs.sports)
            }
            return chosen
        }

    /** [edit]s the current profile's choice and keeps it. */
    fun change(edit: (SportsChoice) -> SportsChoice) {
        val now = edit(choice)
        if (now == chosen) return
        chosen = now
        prefs.sports = now.text()
    }

    // ---- Home's row -------------------------------------------------------------------------------------------------------

    private val homeKey: String get() = "2/home/" + Profiles.of(app).current().id

    override fun kept(told: (List<Game>) -> Unit) {
        val key = homeKey
        pool.execute {
            val games = GameJson.games(cache.read(key)?.data?.optJSONArray("list"))
            main.post { told(games) }
        }
    }

    override fun keep(games: List<Game>) {
        val key = homeKey
        pool.execute { cache.write(key, JSONObject().put("list", GameJson.ofGames(games)), 0) }
    }

    // ---- Channels, from what's stored on the TV ---------------------------------------------------------------------------

    /**
     * Looks for channels that may show [game], the likeliest first: [told] hears first those found by their names, then
     * ([done]) all of them.
     */
    fun find(game: Game, told: (found: List<ChannelFinder.Found>, done: Boolean) -> Unit): CancellationSignal {
        val limit = LiveLimit.of(Profiles.of(app).current())
        val group = choice.group
        val others = feed.games(game.league).flatMap { listOf(it.first, it.second) }.filter { it.known }.distinctBy { it.id }
        return ask(emptyList(), { cancel, tell ->
            ChannelFinder(LiveDb.get(app), limit, group).find(GameMatch(game, others), cancel) { tell(it) }
        }, told)
    }

    /** A channel of the viewer's sports group they watched lately, and what's [on] it now. */
    class Recent(val channel: Channel, val on: String?)

    /** The channels of the group [SportsChoice.group] watched last by this profile, the last first. */
    fun recent(told: (List<Recent>) -> Unit): CancellationSignal {
        val profile = Profiles.of(app).current()
        val limit = LiveLimit.of(profile)
        val group = choice.group
        return ask(emptyList(), { cancel, _ ->
            val db = LiveDb.get(app)
            val members = db.channels(GuideScope.Saved(group), cancel).filter { limit?.allows(it) != false }.associateBy { it.key }
            val seen = db.recent(profile.id).mapNotNull { members[it.key] }.take(SportsRows.MOST)
            val now = System.currentTimeMillis()
            val on = db.programmes(seen, now, now + 1)
            seen.map { c -> Recent(c, on[c.key]?.firstOrNull { it.isOn(now) }?.title) }
        }) { list, _ -> told(list) }
    }

    /** [read] on the thread Live TV search reads on; [told] on this one, unless cancelled meanwhile. [none] when it can't be read. */
    private fun <T> ask(none: T, read: (CancellationSignal, (T) -> Unit) -> T, told: (T, Boolean) -> Unit): CancellationSignal {
        val cancel = CancellationSignal()
        fun tell(x: T, done: Boolean) = main.post { if (!cancel.isCanceled) told(x, done) }
        LiveSearch.worker.execute {
            if (cancel.isCanceled) return@execute
            val got = try {
                read(cancel) { tell(it, false) }
            } catch (e: OperationCanceledException) {
                return@execute
            } catch (e: SQLiteException) {
                none
            }
            tell(got, true)
        }
        return cancel
    }

    companion object {
        private const val THREADS = 2
        private const val CACHE_MOST = 3L shl 20
        private const val CACHE_KEEP = 2L shl 20

        @SuppressLint("StaticFieldLeak") // The application's context.
        private var hub: SportsHub? = null

        fun get(context: Context): SportsHub = hub ?: SportsHub(context.applicationContext).also { hub = it }

        /** For Home's row: null while the profile in use has nothing chosen that would be in it, and nothing is made for it then. */
        fun forHome(context: Context): SportsHub? =
            if (Prefs(context).sports.isEmpty()) null else get(context).takeIf { it.choice.homeNeeds.isNotEmpty() }

        /** What's read is let go of (kept on the TV's storage): no screen that shows it is left. */
        fun letGo() {
            hub?.feed?.rest()
            hub = null
        }
    }

    private class Wait(private val main: Handler) : SportsFeed.Timer {
        private var waiting: Runnable? = null

        override fun start(delayMs: Long, run: Runnable) {
            stop()
            waiting = run
            main.postDelayed(run, delayMs)
        }

        override fun stop() {
            waiting?.let(main::removeCallbacks)
            waiting = null
        }
    }

    /** The feed over the network. An answer read to its end leaves its connection open for the next one. */
    private class Net : SportsFeed.Source {
        /** Counts [cancel]s: what was asked for before the last stops at its next piece. */
        private val turn = AtomicInteger()

        override fun cancel() {
            turn.incrementAndGet()
        }

        override fun <T> get(url: String, read: (Reader) -> T): T {
            val mine = turn.get()
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            var whole = false
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) throw HttpStatus(conn.responseCode)
                val out = Pieces(conn.inputStream) { turn.get() != mine }.reader().use(read)
                whole = true
                return out
            } finally {
                if (!whole) conn.disconnect()
            }
        }
    }

    /** Stops an answer that isn't wanted any more ([stopped]), or that's far larger than any page of games. */
    private class Pieces(input: InputStream, private val stopped: () -> Boolean) : FilterInputStream(input) {
        private var read = 0L

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (stopped()) throw IOException("Not wanted any more")
            val n = super.read(b, off, len)
            if (n > 0) read += n
            if (read > MOST) throw IOException("Answer too large")
            return n
        }

        private companion object { const val MOST = 12L shl 20 }
    }
}
