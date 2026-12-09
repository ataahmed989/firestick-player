package app.fireplayer.history

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.fireplayer.player.SafeLog
import app.fireplayer.profiles.Profile
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import app.fireplayer.vod.Card
import app.fireplayer.vod.Episode
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Page
import app.fireplayer.vod.PlayRequest
import app.fireplayer.vod.Title
import app.fireplayer.vod.Sources
import app.fireplayer.vod.sources.DefaultSourcesRepository
import app.fireplayer.vod.TitleDetails
import app.fireplayer.vod.data.DefaultVodRepository
import app.fireplayer.vod.data.Progress
import app.fireplayer.vod.data.VodLibrary
import app.fireplayer.vod.data.VodRepositories
import app.fireplayer.vod.play.VodLaunch
import app.fireplayer.vod.ui.RowRules
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Films & Shows' Continue Watching for Glass Home ([ContinueProvider]): its rows ([LibraryContinue]) for its Home row
 * ([rows]) and its Movies and TV Shows tabs ([lists]), taking one off, a show's episodes, and the play a row starts
 * (Glass Home's RESUME and PLAY_EPISODE), which is a Continue card's on Home: the same file, its add-on asked first,
 * from where it stopped, no title page and no question. Logs say only the kind of a failure, never an add-on, a
 * release or a link.
 */
object VodContinue {
    private const val TAG = "FirePlayerContinue"
    /** The longest Glass Home's Episodes window waits for a show's details (stored ones come at once). */
    private const val DETAILS_WAIT_S = 8L

    /** The names of Glass Home's lists ([lists]), as the provider's "list" column has them. */
    const val HOME = "home"
    const val MOVIES = "movies"
    const val SHOWS = "shows"
    /** The provider's items asked with this query parameter (any value): Glass Home's three lists ([items]). */
    const val LISTS = "lists"
    /**
     * The columns of the provider's items rows, as the Glass Homes on the TVs (1.0.43, 1.0.45) read them (by name), then
     * "profile": the profile whose rows they are (a profile asked for and not listed answers with the first).
     */
    val COLUMNS = arrayOf(
        "id", "kind", "title", "year", "season", "episode", "episode_title", "tmdb_id", "position_ms", "duration_ms",
        "last_watched", "source", "has_episodes", "profile",
    )

    /**
     * The columns of the provider's profiles rows, in FirePlayer's order: "color" is the circle's colour (ARGB),
     * "initials" the letters drawn on it ("" when hidden), "first" 1 for the first profile, "has_picture" 1 when its own
     * picture is on this TV.
     */
    val PROFILE_COLUMNS = arrayOf("id", "name", "color", "initials", "first", "has_picture")

    /** The provider's profiles answer: each profile's values of [columns], in [list]'s order. */
    fun profileRows(list: List<Profile>, columns: Array<String>, hasPicture: (Profile) -> Boolean): List<Array<Any?>> =
        list.map { p ->
            val values = mapOf(
                "id" to p.id,
                "name" to p.name,
                "color" to ProfileRules.colorValue(p.color),
                "initials" to if (p.initials) ProfileRules.initialsOf(p.name) else "",
                "first" to if (p.id == ProfileRules.FIRST) 1 else 0,
                "has_picture" to if (hasPicture(p)) 1 else 0,
            )
            Array(columns.size) { values[columns[it]] }
        }
    /** items?lists' columns: [COLUMNS], then "list", naming the row's list ([HOME], [MOVIES], [SHOWS]). */
    val LIST_COLUMNS = COLUMNS + "list"

    /** The columns of the provider's items answer: [LIST_COLUMNS] asked with ?lists, else [COLUMNS]. */
    fun columns(lists: Boolean): Array<String> = if (lists) LIST_COLUMNS else COLUMNS

    /** The provider's items answer ([items]), read from [profile]'s library; empty when it can't be read. */
    fun items(context: Context, lists: Boolean, columns: Array<String>, profile: String): List<Array<Any?>> = try {
        val repo = VodRepositories.repository(context)
        items(repo, lists, columns, profile, libraryFor(repo, profile))
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read Films & Shows' Continue Watching: ${e.javaClass.simpleName}")
        emptyList()
    }

    /**
     * The provider's answer to items: Home's row ([rows]); asked with ?lists ([lists] true), Glass Home's three lists
     * ([lists]), Home's first, each row naming its list. Each row holds the values of [columns] (of [columns] ([lists])),
     * in that order. Read from [profile]'s library ([library]), whatever profile is in use, which it never changes. A
     * kids profile's hold only titles it may see by what's stored here ([DefaultVodRepository.kidsAllowedStored]).
     */
    internal fun items(
        repo: DefaultVodRepository,
        lists: Boolean,
        columns: Array<String>,
        profile: String = ProfileRules.FIRST,
        library: VodLibrary = repo.libraryOf(profile),
    ): List<Array<Any?>> {
        val keep: (Title) -> Boolean = if (repo.isKids(profile)) repo::kidsAllowedStored else { _ -> true }
        val answer = if (lists) lists(repo, library, keep) else listOf(HOME to rows(repo, library, keep))
        return answer.flatMap { (list, rows) ->
            rows.map { r ->
                val values = mapOf(
                    "list" to list,
                    "profile" to profile,
                    "id" to r.id,
                    "kind" to r.kind.code,
                    "title" to r.title,
                    "year" to r.year,
                    "season" to r.season,
                    "episode" to r.episode,
                    "episode_title" to r.episodeTitle,
                    "tmdb_id" to r.tmdbId,
                    "position_ms" to r.positionMs,
                    "duration_ms" to r.durationMs,
                    "last_watched" to r.lastWatched,
                    "source" to r.source,
                    "has_episodes" to if (r.hasEpisodes) 1 else 0,
                )
                Array(columns.size) { values[columns[it]] }
            }
        }
    }

    /**
     * Glass Home's row: FirePlayer Home's Continue Watching row as it is now, and nothing else (not the videos other
     * apps opened here: their history stays, unlisted). Made as Home's row is: the library's Continue Watching for films
     * and series (Source.ContinueWatching(null), [app.fireplayer.vod.data.VodLibrary.continueEntries]: taken out,
     * marked watched, a show gone on to its next episode, a caught-up show's new episode while Home's Next Episodes row
     * is off), the cards that row shows of it ([RowRules.shown]: the first 15). The same titles in the same order, at
     * the same episode and place; read from the library each time, never a copy kept. The first profile's unless
     * [library] is another's.
     */
    internal fun rows(
        repo: DefaultVodRepository,
        library: VodLibrary = repo.libraryOf(ProfileRules.FIRST),
        keep: (Title) -> Boolean = { true },
    ): List<WatchHistory.Row> =
        shown(library.continueEntries(null, withNew = repo.newInContinue(Page.HOME)), keep)

    /**
     * Glass Home's three lists ([ContinueProvider]'s items?lists), by name: Home's row ([rows]), then the Movies page's
     * and the TV Shows page's Continue Watching rows (movies.continue, shows.continue), each made as its row is: the
     * library's Continue Watching of that kind (Source.ContinueWatching(Kind.MOVIE), (Kind.SERIES)), with the
     * caught-up shows' new episodes where that page's Next Episodes row is off ([DefaultVodRepository.newInContinue]),
     * the cards the row shows of it ([RowRules.shown]). Read from the library each time (the first profile's unless
     * [library] is another's).
     */
    internal fun lists(
        repo: DefaultVodRepository,
        library: VodLibrary = repo.libraryOf(ProfileRules.FIRST),
        keep: (Title) -> Boolean = { true },
    ): List<Pair<String, List<WatchHistory.Row>>> =
        lists(library, homeNew = repo.newInContinue(Page.HOME), showsNew = repo.newInContinue(Page.SHOWS), keep)

    /**
     * [lists] from [library]: Home's with the caught-up shows' new episodes when [homeNew], the TV Shows page's when
     * [showsNew]. All three from one reading of the library's Continue Watching ([VodLibrary.continueLists]), so each
     * show's episodes are read once, at one moment, whether the two pages' Next Episodes rows agree or not: a kind's
     * entries in it are continueEntries(kind)'s, in the same order (each is worked out from its own record and its own
     * show's episodes alone). Films have no new episodes: the Movies list is Home's films either way.
     */
    internal fun lists(
        library: VodLibrary,
        homeNew: Boolean,
        showsNew: Boolean,
        keep: (Title) -> Boolean = { true },
    ): List<Pair<String, List<WatchHistory.Row>>> {
        val withNew = listOf(homeNew, showsNew).distinct()
        val read = library.continueLists(null, withNew)
        val home = read[withNew.indexOf(homeNew)]
        val shows = read[withNew.indexOf(showsNew)]
        return listOf(
            HOME to shown(home, keep),
            MOVIES to shown(home.filter { it.title.kind == Kind.MOVIE }, keep),
            SHOWS to shown(shows.filter { it.title.kind == Kind.SERIES }, keep),
        )
    }

    /**
     * The cards a Continue Watching row shows of [entries] ([RowRules.shown]), as Glass Home rows; those [keep] takes
     * (a kids profile's: as its row hides the others after taking its cards).
     */
    private fun shown(entries: List<Progress>, keep: (Title) -> Boolean): List<WatchHistory.Row> =
        RowRules.shown(entries).filter { keep(it.title) }.mapNotNull { LibraryContinue.row(it) }

    /**
     * Takes a library row's title out of [profile]'s Continue Watching (its resume point stays); false for no such row.
     */
    fun remove(context: Context, id: String, profile: String): Boolean {
        val repo = VodRepositories.repository(context)
        return remove(libraryFor(repo, profile), id)
    }

    /** [remove] from the first profile's library. */
    internal fun remove(repo: DefaultVodRepository, id: String): Boolean = remove(repo.libraryOf(ProfileRules.FIRST), id)

    /**
     * Glass Home's Remove on library row [id]: the title leaves [library]'s Continue Watching as Remove on its card does
     * (a show's row takes the show out, Next Episodes too), until it's played again; FirePlayer's pages and Glass Home are
     * told (the library's listeners). Another profile's library is left as it is. False for no such row.
     */
    internal fun remove(library: VodLibrary, id: String): Boolean {
        val (_, titleId) = LibraryContinue.parse(id) ?: return false
        if (!library.inContinueWatching(titleId)) return false
        library.removeFromContinueWatching(titleId)
        return true
    }

    /**
     * The play of library row [id] of [profile]'s Continue Watching: where it stopped, or with [episodeId] another
     * episode of its show (from where that one stopped, else its start). Null when there's no such row, or the episode
     * can't be named. [profile] must be the one in use ([DefaultVodRepository.useProfile]), as the play records into
     * it. Main thread.
     */
    fun request(context: Context, id: String?, episodeId: String? = null, profile: String = ProfileRules.FIRST): PlayRequest? {
        val (kind, titleId) = LibraryContinue.parse(id) ?: return null
        val repo = VodRepositories.repository(context)
        val entry = repo.libraryOf(profile).continueEntry(kind, titleId) ?: return null
        // A kids profile's row Glass Home kept from before (or one it shouldn't have): never played ([notForKids]).
        if (!kidsMay(repo, profile, entry.title)) return null
        val episode = if (episodeId == null) entry.episode else {
            if (kind != Kind.SERIES) return null
            LibraryContinue.parseEpisodeId(episodeId) ?: return null
        }
        val library = try {
            Sources.get(context).let { (it as? DefaultSourcesRepository)?.libraryFor(profile) ?: it.library }
        } catch (e: RuntimeException) {
            null
        }
        // As OK on the Continue card; no page to bring back, so no film mode (the player is alone in its task).
        return VodLaunch.fromContinueCard(Card(title = entry.title, episode = episode), repo, library)
    }

    /**
     * Glass Home's play of library row [id] is coming ([request], once the player's screen is made): what working it
     * out reads from storage (its show's stored episodes) is read now, in the background, in the library of [profile]
     * (the intent's, as [request] will have it), so [request] finds it in memory. Only when the repository is made
     * already: at a cold start, [request] reads it as before. Main thread.
     */
    fun readAhead(context: Context, id: String?, profile: String?) {
        if (!LibraryContinue.isLibraryId(id)) return
        val repo = VodRepositories.existing() ?: return
        try {
            readAhead(repo, id, ProfileRules.resolve(profile, Profiles.of(context).list()))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Glass Home's play not read ahead: ${SafeLog.kinds(e)}")
        }
    }

    /** [readAhead] in [repo], [profile] being the row's own. */
    internal fun readAhead(repo: DefaultVodRepository, id: String?, profile: String) {
        val (kind, titleId) = LibraryContinue.parse(id) ?: return
        repo.readAhead(kind, titleId, profile)
    }

    /**
     * Whether library row [id] of [profile]'s Continue Watching is a title that profile, a kids profile, may not see by
     * what's stored here ([DefaultVodRepository.kidsAllowedStored]): Glass Home's row from before the profile became one,
     * or not checked yet. Its play ([request]) is null then. Main thread.
     */
    fun notForKids(context: Context, id: String?, profile: String): Boolean {
        val (kind, titleId) = LibraryContinue.parse(id) ?: return false
        val repo = VodRepositories.repository(context)
        val entry = repo.libraryOf(profile).continueEntry(kind, titleId) ?: return false
        return !kidsMay(repo, profile, entry.title)
    }

    /** Whether [profile] may see [title]: any profile but a kids profile, which by what's stored only. */
    internal fun kidsMay(repo: DefaultVodRepository, profile: String, title: Title): Boolean =
        !repo.isKids(profile) || repo.kidsAllowedStored(title)

    /**
     * Every aired episode of library row [id]'s show in [profile]'s Continue Watching, from its details (stored ones at
     * once, else Cinemeta's, waited for up to [DETAILS_WAIT_S]), each where [profile] left it; empty for no such row,
     * none to be had, or a show that profile, a kids profile, may not see ([kidsMay]). Blocks: never on the main thread.
     */
    fun episodes(context: Context, id: String, profile: String): List<ShowEpisodes.Row> {
        return try {
            val (kind, titleId) = LibraryContinue.parse(id) ?: return emptyList()
            if (kind != Kind.SERIES) return emptyList()
            val repo = VodRepositories.repository(context)
            val library = libraryFor(repo, profile)
            val entry = library.continueEntry(kind, titleId) ?: return emptyList()
            // A kids profile's row Glass Home kept from before (or one it shouldn't have): no episodes ([notForKids]).
            if (!kidsMay(repo, profile, entry.title)) return emptyList()
            val got = CountDownLatch(1)
            var details: TitleDetails? = null
            val cancel = repo.details(entry.title) { d, _ ->
                if (d.episodes.isNotEmpty()) {
                    details = d
                    got.countDown()
                }
            }
            try {
                got.await(DETAILS_WAIT_S, TimeUnit.SECONDS)
            } finally {
                cancel.cancel()
            }
            val episodes = details?.episodes ?: return emptyList()
            episodeRows(library, episodes, entry.episode, System.currentTimeMillis())
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't list the show's episodes: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /** [episodes]' rows of a show's [episodes], each at [library]'s place in it, [own] being the row's episode. */
    internal fun episodeRows(library: VodLibrary, episodes: List<Episode>, own: app.fireplayer.vod.EpisodeRef?, now: Long): List<ShowEpisodes.Row> =
        LibraryContinue.episodeRows(episodes, own, now) { e: Episode -> library.positionOf(e)?.positionMs ?: 0L }

    /** How many profiles' libraries a read here keeps loaded, at most, when it loads another's ([forgetUnused]). */
    private const val KEEP_LOADED = 2

    /** The main thread, where a library no longer needed is let go of ([libraryFor]). */
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /**
     * [profile]'s library for one of Glass Home's reads. Loading one that isn't loaded yet (Glass Home showing a profile
     * other than the one in use) lets go of the oldest one neither in use nor just asked for ([forgetUnused]), so no more
     * than a few stay open. The profile in use never changes here.
     */
    private fun libraryFor(repo: DefaultVodRepository, profile: String): VodLibrary {
        val fresh = profile !in repo.loadedProfiles()
        val library = repo.libraryOf(profile)
        if (fresh) {
            main.post {
                for (id in forgetUnused(repo.loadedProfiles(), repo.profile, profile)) repo.forgetProfile(id)
            }
        }
        return library
    }

    /**
     * The profiles whose library to let go of after Glass Home's read of [asked] ([loaded]: the oldest first): the oldest
     * while more than [KEEP_LOADED] are loaded, never the one in use ([active]), the one just asked for, nor the first
     * profile (its database also holds the ids, and stays open).
     */
    internal fun forgetUnused(loaded: List<String>, active: String, asked: String, keep: Int = KEEP_LOADED): List<String> {
        var over = loaded.size - keep
        if (over <= 0) return emptyList()
        val out = ArrayList<String>()
        for (id in loaded) {
            if (over <= 0) break
            if (id == active || id == asked || id == ProfileRules.FIRST) continue
            out += id
            over--
        }
        return out
    }
}
