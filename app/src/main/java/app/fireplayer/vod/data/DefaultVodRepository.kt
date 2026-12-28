package app.fireplayer.vod.data

import android.util.Log
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.subs.Tmdb
import app.fireplayer.vod.Cancel
import app.fireplayer.vod.Card
import app.fireplayer.vod.CuratedTitle
import app.fireplayer.vod.Episode
import app.fireplayer.vod.EpisodeRef
import app.fireplayer.vod.HeaderFeed
import app.fireplayer.vod.KidsVerdict
import app.fireplayer.vod.Kind
import app.fireplayer.vod.LastPlayed
import app.fireplayer.vod.Page
import app.fireplayer.vod.Position
import app.fireplayer.vod.RowSpec
import app.fireplayer.vod.Source
import app.fireplayer.vod.Title
import app.fireplayer.vod.TitleDetails
import app.fireplayer.vod.VodRepository
import app.fireplayer.vod.hasImdbId
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Films & Shows' data: rows from Cinemeta, Top 10 from TMDB's trending lists with the user's key, and the library kept
 * on this TV ([VodLibrary]). Answers come from the cache on disk at once and are refreshed in the background (Cinemeta
 * pages about 4 h, the manifest and metas a day, Top 10 6 h).
 *
 * The title page (step 2): a title's details from Cinemeta's meta (kept about 4 h) and, with a usable key, one TMDB
 * details call (kept about 24 h) whose appended lists also make More Like This; without a key More Like This comes from
 * Cinemeta (a film's director, the main genre). Stored answers come first, fresh ones after.
 *
 * Threads: [io] (one thread) reads the cache and the database and writes the database; [net] fetches; [lookups] runs
 * TMDB's id lookups and Cinemeta metas for a Top 10 side by side, and a title page's TMDB details beside its meta; every
 * callback goes through [main] and is dropped once its [Cancel] is called. The same page, list, meta or details asked
 * for by several at once is fetched once.
 *
 * Kids profiles ([kidsOf]): their rows are [KidsRows]', and every title they're shown has passed [KidsRules], its US
 * rating looked up once (on [ratings], at most [KidsRules.askFor] per answer, only for the cards in it) and kept for
 * every profile ([RatingMap]). Nothing of this runs for any other profile.
 *
 * Privacy: no address is logged (TMDB's carries the key), only what kind of failure it was.
 */
class DefaultVodRepository(
    private val http: Http,
    private val tmdb: TmdbSource,
    private val tmdbKey: () -> String,
    private val cache: JsonCache,
    idStore: IdStore,
    libraryStore: LibraryStore,
    private val main: Executor,
    private val io: Executor,
    private val net: Executor,
    private val lookups: Executor,
    private val clock: () -> Long = System::currentTimeMillis,
    rowStore: RowLayoutStore = RowLayoutStore.Memory(),
    /** Kept for each film or episode beside the copy it was left on, and forgotten with it ([VodLibrary]). */
    keptWithCopy: KeptWithCopy? = null,
    /**
     * Each profile's library store and what's kept with its copies ([libraryOf]); [libraryStore] and [keptWithCopy] are
     * the first profile's.
     */
    private val stores: (id: String) -> Pair<LibraryStore, KeptWithCopy?> = { libraryStore to keptWithCopy },
    /** The profile in use at first ([useProfile]). */
    startProfile: String = ProfileRules.FIRST,
    /** Where kids profiles' ratings are kept, for every profile ([RatingMap]). */
    ratingStore: RatingStore = RatingStore.NONE,
    /** Kids profiles' rating look-ups for rows: threads of their own, so they never hold up Top 10 or a title page. */
    private val ratings: Executor = lookups,
    /** Whether profile [id] is a kids profile. */
    private val kidsOf: (id: String) -> Boolean = { false },
) : VodRepository {

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Told of a change of any profile's library, with its id ([addAnyLibraryListener]); main thread. */
    private val anyLibraryListeners = CopyOnWriteArrayList<(String) -> Unit>()

    /** The first profile's store: never closed here (it also keeps the ids, [IdMap]). */
    private val firstStore = libraryStore

    /** [libraryVersion]: one up per library change. */
    private val libraryVersion = AtomicLong()

    /** Shows whose meta Continue Watching has asked for while the app runs ([showEpisodes]): once each, unless it failed. */
    private val metaAsked = AskedOnce(META_RETRY_MS)

    /**
     * The library; also for later steps (playback records where it stopped with [VodLibrary.recordProgress]). A show's
     * place in Continue Watching follows its stored episodes ([showEpisodes]); a caught-up show's new episode is in it
     * on a page whose Next Episodes row is off ([newInContinue]; any page's, for questions about a title alone).
     */
    val library: VodLibrary get() = libraryOf(profile)

    /** The profile whose library [library] is, and the pages show ([useProfile]). */
    @Volatile var profile: String = startProfile
        private set

    /** Each profile's library loaded so far, with its store, in the order they were loaded; guarded by itself. */
    private val libraries = LinkedHashMap<String, Pair<VodLibrary, LibraryStore>>()

    /** The profiles whose library is loaded ([libraryOf]), the oldest first. Any thread. */
    fun loadedProfiles(): List<String> = synchronized(libraries) { libraries.keys.toList() }

    init {
        // As before profiles: the library in use is made with the repository, its first read queued on io at once.
        libraryOf(startProfile)
    }

    /**
     * Profile [id]'s library: made the first time it's asked for (its stored rows read on [io] then), the same one after.
     * Any thread. Reading it never changes the profile in use.
     */
    fun libraryOf(id: String): VodLibrary = synchronized(libraries) {
        libraries[id]?.first ?: run {
            val (store, kept) = stores(id)
            val made = VodLibrary(store, clock, io, { showEpisodes(it) }, kept, { anyNewInContinue() }) { libraryChanged(id) }
            libraries[id] = made to store
            made
        }
    }

    /**
     * The pages show profile [id]'s library from now on: it's loaded if it isn't (one read on [io]) and the library's
     * listeners told once, as for a change. Nothing when it's the one in use. Main thread.
     */
    fun useProfile(id: String) {
        if (id == profile) return
        profile = id
        libraryOf(id)
        // Home's services order is the profile's own: read again however the switch came (Home, a Glass Home resume).
        rowSettings.forgetServices()
        libraryChanged(id)
    }

    /**
     * Lets go of profile [id]'s library (a deleted profile; never the first): its database is closed on [io] after its
     * writes still queued there, then [then] runs on [io]. The profile in use goes back to the first if it was [id].
     */
    fun forgetProfile(id: String, then: (() -> Unit)? = null) {
        if (id == ProfileRules.FIRST) return
        if (profile == id) useProfile(ProfileRules.FIRST)
        val gone = synchronized(libraries) { libraries.remove(id) }
        io.execute {
            gone?.second?.takeIf { it !== firstStore }?.let { store -> runCatching { (store as? AutoCloseable)?.close() } }
            then?.invoke()
        }
    }

    /** [listener] is told of a change of any profile's library, with the profile's id (main thread). */
    fun addAnyLibraryListener(listener: (String) -> Unit) {
        anyLibraryListeners.addIfAbsent(listener)
    }

    fun removeAnyLibraryListener(listener: (String) -> Unit) {
        anyLibraryListeners.remove(listener)
    }

    /** Settings › Rows: each page's rows as the viewer set them (main thread); a change is also [rowsChanged]'s. */
    val rowSettings = RowSettings(rowStore) { newYear(it) }.also { it.addListener { rowsChanged() } }

    /** Each page's [newInContinue] when Settings › Rows last changed ([rowsChanged]); null before that. */
    @Volatile private var newInContinueSeen: List<Boolean>? = null

    private val ids = IdMap(idStore, clock, io)
    private val ratingMap = RatingMap(ratingStore, clock, io)
    private val pages = Lru<String, Stored<Cinemeta.Page>>(PAGES_KEPT)
    private val byId = Lru<String, Title>(TITLES_KEPT)
    private val byTmdb = Lru<String, Title>(TITLES_KEPT)
    private val top10 = ConcurrentHashMap<Kind, Stored<List<Card>>>()
    /** The Search tab's answers by address, in memory only. */
    private val found = Lru<String, Stored<List<Title>>>(SEARCHES_KEPT)
    private val metas = Lru<String, Stored<CinemetaDetails.Meta>>(DETAILS_KEPT)
    private val tmdbDetails = Lru<String, Stored<TmdbDetails.Extras?>>(DETAILS_KEPT)
    private val running = ConcurrentHashMap<String, FutureTask<*>>()
    @Volatile private var manifest: Stored<Cinemeta.Manifest>? = null
    @Volatile private var refusedKey: String? = null
    @Volatile private var tmdbPausedUntil = 0L
    /** Kids look-ups wait until then: TMDB couldn't be reached lately ([KidsRules.UNREACHABLE_RETRY_MS]). */
    @Volatile private var ratingsPausedUntil = 0L

    init {
        io.execute {
            cache.read(REFUSED)?.takeIf { it.isFresh(clock()) }?.let { refusedKey = it.data.optString("key").ifEmpty { null } }
            storedManifest()
            cache.trim()
        }
    }

    // ---- Rows ----

    override fun rows(page: Page): List<RowSpec> {
        val m = manifest
        if (m == null || !m.isFresh(clock())) refreshManifest()
        val normal = rowSettings.rows(page)
        return if (kidsOn()) KidsRows.rows(page, normal) else normal
    }

    override fun addRowsListener(listener: () -> Unit) = rowSettings.addListener(listener)

    override fun removeRowsListener(listener: () -> Unit) = rowSettings.removeListener(listener)

    override fun setServiceOrder(order: List<Service>) = rowSettings.setServiceOrder(order)

    override fun load(row: RowSpec, skip: Int, limit: Int, onCards: (cards: List<Card>, fresh: Boolean) -> Unit): Cancel =
        load(row, skip, limit, Req(), onCards)

    override fun loadAhead(row: RowSpec, limit: Int, onCards: (cards: List<Card>, fresh: Boolean) -> Unit): Cancel =
        load(row, 0, limit, Req(ahead = true), onCards)

    private fun load(row: RowSpec, skip: Int, limit: Int, req: Req, onCards: (cards: List<Card>, fresh: Boolean) -> Unit): Cancel {
        val posted: (List<Card>, Boolean) -> Unit = { cards, fresh -> post(req) { onCards(cards, fresh) } }
        val kids = kidsOn()
        val sink = if (kids && KidsRules.gated(row.source)) kidsSink(req, KidsRules.askFor(limit), posted) else posted
        when (val s = row.source) {
            is Source.Catalog -> catalogCards(resolve(s), skip, limit, req) { titles, fresh -> sink(titles.map { Card(it) }, fresh) }
            is Source.Trending -> s.kind?.let { trendingCards(it, skip, limit, req, sink) } ?: trendingBoth(skip, limit, req, sink)
            is Source.ContinueWatching -> {
                // With the caught-up shows' new episodes where the row's page has its Next Episodes row off.
                val withNew = RowLayouts.pageOf(row.key)?.let { newInContinue(it) } ?: false
                libraryCards(req, skip, limit, posted, kids) { library.continueWatching(s.kind, withNew) }
            }
            Source.MyList -> libraryCards(req, skip, limit, posted, kids) { library.myList().map { Card(it) } }
            is Source.MyListOf -> libraryCards(req, skip, limit, posted, kids) { library.myList().filter { it.kind == s.kind }.map { Card(it) } }
            is Source.Search -> searchCards(s, skip, limit, req, sink)
            is Source.NextEpisodes -> libraryCards(req, skip, limit, posted, kids) { nextEpisodes() }
            // Chips come from genres().
            is Source.Genres -> local(req, skip, limit, sink) { emptyList() }
            // The title page fills these rows itself (details(), moreLikeThis()).
            is Source.Fixed -> local(req, skip, limit, sink) { emptyList() }
            is Source.Discover -> discoverCards(s, skip, limit, req, sink)
            is Source.Curated -> curatedCards(s, skip, limit, req, sink)
            // In the viewer's order, read here (main thread) for the disk thread.
            Source.Services -> rowSettings.serviceOrder().let { order -> local(req, skip, limit, sink) { Services.cards(order) } }
            Source.Brands -> local(req, skip, limit, sink) { Services.brandCards() }
        }
        return req
    }

    override fun genres(kind: Kind, onGenres: (List<String>) -> Unit): Cancel {
        val req = Req()
        io.execute {
            if (req.cancelled) return@execute
            val stored = storedManifest()
            val first = Cinemeta.genres(stored?.value, kind)
            post(req) { onGenres(first) }
            if (stored != null && stored.isFresh(clock())) return@execute
            net.execute {
                if (req.cancelled) return@execute
                val list = Cinemeta.genres(fetchManifest()?.value ?: return@execute, kind)
                if (list != first) post(req) { onGenres(list) }
            }
        }
        return req
    }

    override fun header(page: Page, onFeed: (HeaderFeed) -> Unit): Cancel = header(page, Req(), onFeed)

    override fun headerAhead(page: Page, onFeed: (HeaderFeed) -> Unit): Cancel = header(page, Req(ahead = true), onFeed)

    private fun header(page: Page, req: Req, onFeed: (HeaderFeed) -> Unit): Cancel {
        val kinds = when (page) {
            Page.HOME -> listOf(Kind.MOVIE, Kind.SERIES)
            Page.MOVIES -> listOf(Kind.MOVIE)
            Page.SHOWS -> listOf(Kind.SERIES)
        }
        val mix = HeaderMix(kinds) { feed -> post(req) { onFeed(feed) } }
        if (kidsOn()) {
            // A kids profile's: its family films and kids shows, each checked as its rows' are.
            for (kind in kinds) {
                val sink = kidsSink(req, KidsRules.MAX_ASK) { cards, fresh ->
                    mix.update(kind, cards.map { it.title }.filter { it.hasImdbId }, fresh)
                }
                discoverCards(KidsRows.headerSource(kind), 0, TmdbTrending.WANTED, req, sink)
            }
            return req
        }
        for (kind in kinds) headerTitles(kind, req) { titles, fresh -> mix.update(kind, titles, fresh) }
        return req
    }

    override fun headerTitle(title: Title, onTitle: (Title) -> Unit): Cancel {
        val req = Req()
        if (!TitleFacts.lacks(title)) {
            if (TitleFacts.lacksStory(title)) io.execute { if (!req.cancelled) storyTo(req, title, title, onTitle) }
            return req
        }
        val kind = title.kind
        io.execute {
            if (req.cancelled) return@execute
            val imdb = imdbOf(title, fetch = false)
            // Known here (Cinemeta's pages, a title page's meta, an earlier answer): at once.
            val known = imdb?.let { knownFacts(kind, it) }
            if (known != null) return@execute factsTo(req, title, known, onTitle)
            net.execute {
                if (req.cancelled) return@execute
                val id = imdb ?: imdbOf(title, fetch = true) ?: return@execute
                // Fetched through the title page's store (one download, shared with it), else an older copy.
                val meta = fetchMeta(kind, id)?.value?.title
                    ?: cache.read(Cinemeta.metaUrl(kind, id))?.let { TitleJson.read(it.data.optJSONObject("title")) }
                if (meta != null && !req.cancelled) factsTo(req, title, meta, onTitle)
            }
        }
        return req
    }

    override fun ageRating(title: Title, onRating: (String) -> Unit): Cancel {
        val req = Req()
        // Kept for every profile once known ([ratingMap], read from its store here); else one look-up, as a row's.
        lookups.execute {
            if (req.cancelled) return@execute
            val rating = ratingOf(title) ?: return@execute
            post(req) { onRating(rating) }
        }
        return req
    }

    /** [title] completed from [meta] (and [storyTo], when Cinemeta has no story), to [onTitle] when that added anything. */
    private fun factsTo(req: Req, title: Title, meta: Title, onTitle: (Title) -> Unit) {
        val whole = TitleFacts.complete(title, meta)
        if (TitleFacts.lacksStory(whole)) return storyTo(req, title, whole, onTitle)
        if (whole != title) post(req) { onTitle(whole) }
    }

    /**
     * [whole] ([title] with its facts) given the story its title page shows, to [onTitle] when anything was added:
     * TMDB's from its details stored here (as opening the page left them), else Cinemeta's if it has one by now, else
     * TMDB's details asked for ([tmdbFor]: once a day, the page's too). On [io] or [net].
     */
    private fun storyTo(req: Req, title: Title, whole: Title, onTitle: (Title) -> Unit) {
        val kind = title.kind
        fun tell(story: String?) {
            val told = if (story == null) whole else whole.copy(description = story)
            if (told != title) post(req) { onTitle(told) }
        }
        val known = whole.tmdbId ?: MoreLikeThis.tmdbIdOfStandIn(title.id) ?: tmdbIdKnown(kind, title.id)
            ?: tmdbIdOf(kind, title.id, fetch = false)
        val here = known?.let { storedExtras(kind, it) }?.value?.overview ?: knownFacts(kind, title.id)?.description
        if (here != null) return tell(here)
        net.execute {
            if (req.cancelled) return@execute
            val tmdbId = known ?: tmdbIdOf(kind, title.id, fetch = true)
            tell(tmdbId?.let { tmdbFor(kind, it, req) }?.overview)
        }
    }

    /** A title's facts as known here without asking: Cinemeta's pages, a title page's meta, a stored meta. */
    private fun knownFacts(kind: Kind, imdb: String): Title? =
        byId["${kind.type}|$imdb"]?.takeIf { !TitleFacts.lacks(it) }
            ?: storedMeta(kind, imdb)?.value?.title
            ?: cache.read(Cinemeta.metaUrl(kind, imdb))?.takeIf { it.isFresh(clock()) }?.let { TitleJson.read(it.data.optJSONObject("title")) }

    /**
     * [title]'s IMDb id: its own, or a stand-in's as known here ([knownImdb], stored TMDB details) or, with [fetch],
     * from TMDB's details (the call its title page makes anyway). Null when TMDB has none.
     */
    private fun imdbOf(title: Title, fetch: Boolean): String? {
        if (title.hasImdbId) return title.id
        val kind = title.kind
        val tmdbId = title.tmdbId ?: MoreLikeThis.tmdbIdOfStandIn(title.id) ?: return null
        return when (val k = knownImdb(kind, tmdbId)) {
            is TmdbTrending.Known.Hit -> k.imdb
            TmdbTrending.Known.Miss -> null
            TmdbTrending.Known.Unknown -> storedExtras(kind, tmdbId)?.value?.imdbId
                ?: if (fetch) fetchExtras(kind, tmdbId)?.value?.imdbId else null
        }
    }

    override fun hasTmdbKey(): Boolean = usableKey()

    // ---- Kids profiles ----

    private fun kidsOn(): Boolean = kidsOf(profile)

    override fun kidsProfile(): Boolean = kidsOn()

    override fun kidsPassed(title: Title): Boolean = !kidsOn() || kidsMay(title, memoryOnly = true)

    override fun kidsRated(title: Title): Boolean = !kidsOn() || verdictStored(title, memoryOnly = true) == KidsVerdict.ALLOWED

    override fun kidsRetry() {
        if (!kidsOn()) return
        ratingMap.clearFailed()
        ratingsPausedUntil = 0L
    }

    override fun kidsWaiting(): Boolean = kidsOn() && clock().let { it < ratingsPausedUntil || it < tmdbPausedUntil }

    /** Whether profile [profileId] is a kids profile (Glass Home's rows, [app.fireplayer.history.VodContinue]). */
    fun isKids(profileId: String): Boolean = kidsOf(profileId)

    /**
     * Whether a kids profile may see [title] by what's stored here alone (Glass Home's rows and plays): never a look-up,
     * so a title not checked yet is left out until FirePlayer checks it. Any thread.
     */
    fun kidsAllowedStored(title: Title): Boolean = kidsMay(title, memoryOnly = false)

    /**
     * Whether [title] may show by what's known: its rating says yes; or none is known now and a kids row let it through
     * (its rating said yes then) while the app runs. A rating that says no always wins over a row's pass. [memoryOnly]:
     * never a read of the store.
     */
    private fun kidsMay(title: Title, memoryOnly: Boolean): Boolean = when (verdictStored(title, memoryOnly)) {
        KidsVerdict.ALLOWED -> true
        KidsVerdict.DENIED -> false
        KidsVerdict.UNKNOWN -> ratingMap.passed(title)
    }

    override fun kidsCheck(title: Title, onVerdict: (KidsVerdict, Boolean) -> Unit): Cancel {
        if (!kidsOn()) {
            onVerdict(KidsVerdict.ALLOWED, true)
            return Cancel {}
        }
        val req = Req()
        io.execute {
            if (req.cancelled) return@execute
            val stored = verdictStored(title)
            if (stored != KidsVerdict.UNKNOWN) return@execute post(req) { onVerdict(stored, true) }
            // A kids row let it through this session (its rating said yes then): playable now, still looked up.
            val passed = ratingMap.passed(title)
            if (passed) post(req) { onVerdict(KidsVerdict.ALLOWED, false) }
            lookups.execute {
                if (req.cancelled) return@execute
                pageRating(title)
                val v = verdictStored(title)
                // A look-up that failed doesn't take a row's pass back; a rating that says no does.
                post(req) { onVerdict(if (v == KidsVerdict.UNKNOWN && passed) KidsVerdict.ALLOWED else v, true) }
            }
        }
        return req
    }

    /**
     * A kids profile's gate in front of [out] for one load: each answer's cards whose stored rating passes go on at
     * once; those not checked yet are looked up on [ratings] (at most [ask]), the cards allowed so far sent again as they
     * pass ([KidsRules.Batch], not fresh), and the answer once more, as fresh as it came, when they all have been. No
     * row's query is taken for a rating: TMDB's G-to-PG filter for films matches any of a film's US releases, not the
     * theatrical one [KidsRules] reads. A newer answer supersedes an older one's look-ups. Never blocks; called on
     * worker threads.
     */
    private fun kidsSink(req: Req, ask: Int, out: (List<Card>, Boolean) -> Unit): (List<Card>, Boolean) -> Unit {
        val serial = AtomicInteger()
        val lock = Any()
        return { cards, fresh ->
            val my = serial.incrementAndGet()
            val live = { !req.cancelled && my == serial.get() }
            val split = KidsRules.split(cards, ask) { verdictStored(it) }
            split.allowed.forEach { ratingMap.pass(it.title) }
            val first = KidsRules.firstSend(split, fresh)
            first?.let { (c, f) -> synchronized(lock) { if (live()) out(c, f) } }
            if (split.unknown.isNotEmpty()) {
                val started = clock()
                val batch = KidsRules.Batch(split.unknown.size, sent = first != null)
                for (t in split.unknown) {
                    ratings.execute {
                        var rating: String? = null
                        if (live()) rating = ratingOf(t)
                        val step = batch.end(passed = rating != null && KidsRules.allows(t.kind, rating), read = rating != null)
                        if (step == KidsRules.Batch.Step.NONE) return@execute
                        synchronized(lock) {
                            // A send that lost the race to the last one stays unsent: the whole answer is out already.
                            if (!live() || (step == KidsRules.Batch.Step.SEND && batch.done)) return@synchronized
                            val again = KidsRules.split(cards, ask) { verdictStored(it) }
                            again.allowed.forEach { ratingMap.pass(it.title) }
                            // Titles that couldn't be checked stay hidden.
                            out(again.allowed, step == KidsRules.Batch.Step.LAST && fresh)
                            if (step == KidsRules.Batch.Step.LAST) {
                                Log.i(TAG, "Kids: ${split.unknown.size} titles checked, ${batch.notRead} not read, ${clock() - started} ms")
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * A library row's cards ([cards]) to [out]: as they are, cut to [skip] and [limit]; a kids profile's ([kids]) go
     * through [kidsSink] whole first and are cut after, so the row's count, See all and the grid's pages go by the
     * titles that can show (its look-ups reach as far as the cut). A partial answer whose cut is still empty isn't sent.
     */
    private fun libraryCards(req: Req, skip: Int, limit: Int, out: (List<Card>, Boolean) -> Unit, kids: Boolean, cards: () -> List<Card>) {
        if (!kids) return local(req, skip, limit, out, cards)
        val gate = kidsSink(req, KidsRules.askFor(skip.coerceAtLeast(0) + limit)) { allowed, fresh ->
            val cut = allowed.window(skip, limit)
            if (cut.isNotEmpty() || fresh) out(cut, fresh)
        }
        io.execute { if (!req.cancelled) gate(cards(), true) }
    }

    /**
     * What's stored of whether a kids profile may see [title]: never a look-up. [memoryOnly]: what's in memory alone
     * (the main thread's), never a read of the store.
     */
    private fun verdictStored(title: Title, memoryOnly: Boolean = false): KidsVerdict {
        val keys = KidsRules.keys(title)
        if (keys.isEmpty()) return KidsVerdict.DENIED
        for (k in keys) (if (memoryOnly) ratingMap.peek(k) else ratingMap.get(k))?.let { return KidsRules.verdict(title.kind, it) }
        return KidsVerdict.UNKNOWN
    }

    /** Whether a look-up for [keys] may go to TMDB now. */
    private fun mayLookUp(keys: List<String>): Boolean =
        keys.none { ratingMap.failedLately(it) } && usableKey() && clock() >= tmdbPausedUntil && clock() >= ratingsPausedUntil

    /**
     * A look-up for [keys] failed: they wait [retryMs] ([KidsRules.retryAfter]). TMDB not reached by a look-up, every
     * look-up waits a moment as well ([tmdbFailed]), so the rest of an answer's titles don't each wait for their own
     * timeout.
     */
    private fun ratingFailed(keys: List<String>, retryMs: Long) {
        keys.forEach { ratingMap.failed(it, retryMs) }
    }

    /**
     * [title]'s US rating ("" for none), looked up when it isn't kept and stored for every profile; null when it
     * couldn't be checked (no usable key, TMDB paused or failing, offline), tried again after a while. Once per title
     * however many ask. On [ratings] or [lookups].
     */
    private fun ratingOf(title: Title): String? {
        val keys = KidsRules.keys(title)
        if (keys.isEmpty()) return ""
        for (k in keys) ratingMap.get(k)?.let { return it }
        if (!mayLookUp(keys)) return null
        return single("rating|${KidsRules.titleKey(title)}") { lookUpRating(title, keys) }
    }

    /**
     * A title page's look-up of [title]'s rating: through its TMDB details when its id is known (the page asks for them
     * too, and one request answers both), else as a row's ([ratingOf]). On [lookups].
     */
    private fun pageRating(title: Title): String? {
        val keys = KidsRules.keys(title)
        val tmdbId = title.tmdbId ?: MoreLikeThis.tmdbIdOfStandIn(title.id)
        if (tmdbId != null && keys.none { ratingMap.get(it) != null } && mayLookUp(keys)) {
            val stored = storedExtras(title.kind, tmdbId)
            val usable = stored != null && (stored.value?.let { TmdbDetails.current(it) } ?: stored.isFresh(clock()))
            // Fetched, a kids profile's rating is kept with them ([fetchExtras]).
            if (!usable && fetchExtras(title.kind, tmdbId) == null) {
                // Not read (offline, TMDB failing): tried again shortly.
                ratingFailed(keys, KidsRules.UNREACHABLE_RETRY_MS)
                return null
            }
        }
        return ratingOf(title)
    }

    private fun lookUpRating(title: Title, keys: List<String>): String? {
        for (k in keys) ratingMap.get(k)?.let { return it }
        val kind = title.kind
        val imdb = title.id.takeIf { it.startsWith("tt") }
        val tmdbId = title.tmdbId ?: MoreLikeThis.tmdbIdOfStandIn(title.id)
            ?: imdb?.let { tmdbIdKnown(kind, it) }
            ?: imdb?.let { tt ->
                tmdbIdOf(kind, tt, fetch = true) ?: run {
                    // TMDB's find answered lately and has no such title: none. Nothing stored: the find failed.
                    if (cache.read(TmdbDetails.findKey(tt))?.isFresh(clock()) == true) {
                        ratingMap.put(keys, "")
                        return ""
                    }
                    ratingFailed(keys, KidsRules.UNREACHABLE_RETRY_MS)
                    return null
                }
            }
        if (tmdbId == null) {
            ratingMap.put(keys, "")
            return ""
        }
        val stored = storedExtras(kind, tmdbId)
        val rating = when {
            stored != null && stored.value == null && stored.isFresh(clock()) -> ""
            stored?.value != null && TmdbDetails.current(stored.value) -> stored.value.ageRating.orEmpty()
            else -> try {
                val text = tmdb.rating(kind, tmdbId)
                if (text == null) {
                    ""
                } else {
                    val o = JSONObject(text)
                    if (o.optBoolean("adult")) "" else TmdbDetails.ageRating(o, kind).orEmpty()
                }
            } catch (t: Throwable) {
                tmdbFailed(t, rating = true)
                ratingFailed(keys, KidsRules.retryAfter(t))
                return null
            }
        }
        val known = imdb ?: (knownImdb(kind, tmdbId) as? TmdbTrending.Known.Hit)?.imdb
        ratingMap.put((keys + KidsRules.keys(kind, tmdbId, known)).distinct(), rating)
        return rating
    }

    /** A title's TMDB id as known here without asking: Cinemeta's pages, a stored meta. */
    private fun tmdbIdKnown(kind: Kind, imdb: String): Int? =
        byId["${kind.type}|$imdb"]?.tmdbId ?: storedMeta(kind, imdb)?.value?.title?.tmdbId

    // ---- Library ----

    override fun inMyList(id: String) = library.inMyList(id)
    override fun setInMyList(title: Title, inList: Boolean) = library.setInMyList(title, inList)
    override fun isWatched(id: String) = library.isWatched(id)
    override fun setWatched(title: Title, watched: Boolean) = library.setWatched(title, watched)

    override fun hasHistory(title: Title): Boolean = library.hasHistory(title)
    override fun removeFromContinueWatching(id: String) = library.removeFromContinueWatching(id)

    override fun addLibraryListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun removeLibraryListener(listener: () -> Unit) {
        listeners -= listener
    }

    override fun libraryVersion(): Long = libraryVersion.get()

    override fun continueCard(title: Title): Card? = library.continueCard(title.kind, title.id)

    /**
     * Whether [page]'s Continue Watching has the caught-up shows' new episodes, from their start: its Next Episodes row
     * is off ([RowSettings.newInContinue]); with it on they're there instead, never both. Glass Home's row is Home's.
     * Any thread.
     */
    fun newInContinue(page: Page): Boolean = rowSettings.newInContinue(page)

    /** Some page's Continue Watching has the new episodes ([newInContinue]): the title's place in it, page aside. */
    private fun anyNewInContinue(): Boolean = Page.entries.any { newInContinue(it) }

    /**
     * Settings › Rows changed: when a page's Next Episodes row went on or off ([newInContinue] changed), the library's
     * listeners are told, so the pages' Continue Watching rows and Glass Home's row (Home's) take or give back the new
     * episodes at once. Main thread.
     */
    private fun rowsChanged() {
        val now = Page.entries.map { newInContinue(it) }
        val seen = newInContinueSeen
        newInContinueSeen = now
        if (seen != now) sharedChanged()
    }

    // ---- Title page (step 2) ----

    override fun details(title: Title, onDetails: (details: TitleDetails, fresh: Boolean) -> Unit): Cancel {
        val req = Req()
        io.execute {
            if (req.cancelled) return@execute
            val kind = title.kind
            val meta = storedMeta(kind, title.id)
            val key = usableKey()
            val knownTmdb = title.tmdbId ?: meta?.value?.title?.tmdbId ?: if (key) tmdbIdOf(kind, title.id, fetch = false) else null
            val extras = if (key && knownTmdb != null) storedExtras(kind, knownTmdb) else null
            // Chosen once for the visit, so the backdrop never changes: TMDB's (smaller) when its details are stored.
            val background = extras?.value?.backdrop?.let(VodArt::tmdbBackdrop) ?: title.background
                ?: meta?.value?.title?.background ?: VodArt.background(title.id)
            val now = clock()
            // A More Like This stand-in has no meta to ask for (the page resolves it first; TMDB's id still works).
            // One stored before the trailer was kept with it is fetched again once ([CinemetaDetails.current]).
            val metaFresh = !title.hasImdbId || (meta != null && meta.isFresh(now) && CinemetaDetails.current(meta.value))
            val tmdbSettled = !key || now < tmdbPausedUntil || (extras != null && extras.isFreshForPage(now))
            val job = DetailsJob(title, background, req, onDetails)
            job.start(meta?.value, extras?.value, metaPending = !metaFresh, tmdbPending = !tmdbSettled)
            if (!metaFresh) {
                net.execute {
                    val got = if (req.cancelled) null else fetchMeta(kind, title.id)
                    job.meta(got?.value)
                    if (!tmdbSettled && knownTmdb == null) {
                        // TMDB waited for the meta's TMDB id (or, without one, TMDB's find).
                        val id = if (req.cancelled) null else (got ?: meta)?.value?.title?.tmdbId ?: tmdbIdOf(kind, title.id, fetch = true)
                        job.tmdb(id?.let { tmdbFor(kind, it, req) })
                    }
                }
            } else if (!tmdbSettled && knownTmdb == null) {
                lookups.execute {
                    val id = if (req.cancelled) null else tmdbIdOf(kind, title.id, fetch = true)
                    job.tmdb(id?.let { tmdbFor(kind, it, req) })
                }
            }
            if (!tmdbSettled && knownTmdb != null) lookups.execute { job.tmdb(tmdbFor(kind, knownTmdb, req)) }
        }
        return req
    }

    /**
     * One [details] request: the parts known so far, passed on (merged) each time one arrives; the last call fresh once
     * nothing is pending. A part that couldn't be fetched (null) keeps what was there.
     */
    private inner class DetailsJob(
        private val asked: Title,
        private val background: String,
        private val req: Req,
        private val onDetails: (TitleDetails, Boolean) -> Unit,
    ) {
        private var meta: CinemetaDetails.Meta? = null
        private var extras: TmdbDetails.Extras? = null
        private var metaPending = false
        private var tmdbPending = false
        private var sent: TitleDetails? = null
        private var done = false

        @Synchronized
        fun start(meta: CinemetaDetails.Meta?, extras: TmdbDetails.Extras?, metaPending: Boolean, tmdbPending: Boolean) {
            this.meta = meta
            this.extras = extras
            this.metaPending = metaPending
            this.tmdbPending = tmdbPending
            update()
        }

        @Synchronized
        fun meta(got: CinemetaDetails.Meta?) {
            metaPending = false
            if (got != null) meta = got
            update()
        }

        @Synchronized
        fun tmdb(got: TmdbDetails.Extras?) {
            tmdbPending = false
            if (got != null) extras = got
            update()
        }

        private fun update() {
            if (done || req.cancelled) return
            val fresh = !metaPending && !tmdbPending
            // Nothing stored: wait for the first part (with nothing at all, the one call is the title alone).
            if (!fresh && meta == null && extras == null) return
            val details = DetailsMerge.compose(asked, meta, extras, background, top10Rank(asked.kind, asked.id))
            if (!fresh && details == sent) return
            sent = details
            if (fresh) done = true
            post(req) { onDetails(details, fresh) }
        }
    }

    override fun moreLikeThis(title: Title, onCards: (cards: List<Card>, fresh: Boolean) -> Unit): Cancel =
        moreLikeThis(title, Req(), onCards)

    override fun moreLikeThisAhead(title: Title, onCards: (cards: List<Card>, fresh: Boolean) -> Unit): Cancel =
        moreLikeThis(title, Req(ahead = true), onCards)

    private fun moreLikeThis(title: Title, req: Req, onCards: (cards: List<Card>, fresh: Boolean) -> Unit): Cancel {
        val posted: (List<Card>, Boolean) -> Unit = { cards, fresh -> post(req) { onCards(cards, fresh) } }
        // A kids profile's: only titles that pass, as a row's.
        val out = if (kidsOn()) kidsSink(req, KidsRules.MAX_ASK, posted) else posted
        io.execute {
            if (req.cancelled) return@execute
            val stored = Parts(fetch = false, req)
            val first = similarCards(title, stored)
            if (stored.allFresh) {
                out(first, true)
                return@execute
            }
            // Built from stored parts that are only old: shown at once. With a part never stored (a first visit: no meta,
            // no TMDB details), the fresh answer would replace it (the director's films first, TMDB's picks): it waits.
            if (first.isNotEmpty() && !stored.missing) out(first, false)
            net.execute {
                if (req.cancelled) return@execute
                val cards = similarCards(title, Parts(fetch = true, req))
                out(cards, true)
            }
        }
        return req
    }

    /** More Like This from the parts [parts] gives (stored only, or fetched when old or missing). */
    private fun similarCards(title: Title, parts: Parts): List<Card> {
        val kind = title.kind
        var metaAsked = false
        var meta: CinemetaDetails.Meta? = null
        val metaOf = {
            if (!metaAsked) {
                metaAsked = true
                if (title.hasImdbId) meta = parts.get(storedMeta(kind, title.id)) { fetchMeta(kind, title.id) }
            }
            meta
        }
        var tmdbCards = emptyList<Card>()
        if (usableKey()) {
            val tmdbId = title.tmdbId ?: metaOf()?.title?.tmdbId
                ?: if (title.hasImdbId) tmdbIdOf(kind, title.id, parts.fetch) else null
            val extras = tmdbId?.let { id -> parts.get(storedExtras(kind, id)) { fetchExtras(kind, id) } }
            if (extras != null) {
                tmdbCards = MoreLikeThis.fromTmdb(extras, title.id, Dates.isoDay(clock()), ::knownImdb)
                    .map { pick -> MoreLikeThis.card(pick, pick.imdb?.let { byId["${pick.item.kind.type}|$it"] }) }
            }
        }
        if (tmdbCards.size >= MoreLikeThis.FEW || parts.cancelled) return MoreLikeThis.join(title, tmdbCards, emptyList())
        return MoreLikeThis.join(title, tmdbCards, cinemetaSimilar(title, metaOf(), tmdbCards, parts))
    }

    /**
     * Cinemeta's More Like This (no key, TMDB failing or giving few): a film's director's films, then the main
     * genre's Popular ranked by genres shared.
     */
    private fun cinemetaSimilar(title: Title, meta: CinemetaDetails.Meta?, already: List<Card>, parts: Parts): List<Card> {
        val kind = title.kind
        val out = ArrayList<Title>()
        if (kind == Kind.MOVIE) {
            meta?.directors?.firstOrNull()?.let { director ->
                val url = Cinemeta.searchUrl(Kind.MOVIE, director)
                val found = parts.get(storedPage(url, learn = false, keep = parts.keep)) { fetchSearch(url, parts.keep) }?.titles.orEmpty()
                out += MoreLikeThis.byDirector(found, director, title.id, currentYear())
            }
        }
        val genres = (meta?.title?.genres ?: title.genres).ifEmpty { title.genres }
        genres.firstOrNull()?.let { genre ->
            val q = Query(kind, Cinemeta.TOP, genre)
            val page = parts.get(storedPage(q.url(0), keep = parts.keep)) { fetchPage(q, 0, parts.keep) }
            val exclude = HashSet<String>().apply {
                add(title.id)
                already.forEach { add(it.title.id) }
                out.forEach { add(it.id) }
            }
            out += MoreLikeThis.byGenre(page?.titles.orEmpty(), genres, exclude, MoreLikeThis.MAX - already.size - out.size)
        }
        return out.map { Card(it) }
    }

    /**
     * What a lookup uses: stored parts, fresh or not ([fetch] false: [allFresh] says whether all were, [missing] whether
     * one was never stored), or fetched when old or missing ([fetch] true; a failed fetch keeps the stored copy).
     */
    private inner class Parts(val fetch: Boolean, private val req: Req) {
        /** Catalog pages read or fetched are kept in memory (not for a lookup made ahead: [Req.ahead]). */
        val keep: Boolean get() = !req.ahead
        var allFresh = true
            private set
        var missing = false
            private set
        val cancelled: Boolean get() = req.cancelled

        fun <T> get(stored: Stored<T>?, fetcher: () -> Stored<T>?): T? {
            if (stored != null && stored.isFresh(clock())) return stored.value
            if (!fetch || req.cancelled) {
                allFresh = false
                if (stored == null) missing = true
                return stored?.value
            }
            return (fetcher() ?: stored)?.value
        }
    }

    override fun resolve(title: Title, onTitle: (Title?) -> Unit): Cancel {
        val req = Req()
        if (title.hasImdbId) {
            post(req) { onTitle(title) }
            return req
        }
        val kind = title.kind
        val tmdbId = title.tmdbId ?: MoreLikeThis.tmdbIdOfStandIn(title.id)
        if (tmdbId == null) {
            post(req) { onTitle(null) }
            return req
        }
        io.execute {
            if (req.cancelled) return@execute
            when (val k = knownImdb(kind, tmdbId)) {
                is TmdbTrending.Known.Hit -> return@execute post(req) { onTitle(resolved(title, k.imdb, tmdbId)) }
                TmdbTrending.Known.Miss -> return@execute post(req) { onTitle(null) }
                TmdbTrending.Known.Unknown -> Unit
            }
            val stored = storedExtras(kind, tmdbId)
            stored?.value?.imdbId?.let { tt -> return@execute post(req) { onTitle(resolved(title, tt, tmdbId)) } }
            // TMDB answered lately and had no IMDb id (or no such title).
            if (stored != null && stored.isFresh(clock())) return@execute post(req) { onTitle(null) }
            // The details call the opened page makes anyway: no extra request.
            net.execute {
                if (req.cancelled) return@execute
                val tt = fetchExtras(kind, tmdbId)?.value?.imdbId
                post(req) { onTitle(tt?.let { resolved(title, it, tmdbId) }) }
            }
        }
        return req
    }

    /**
     * A More Like This title with its IMDb id found: Cinemeta's when known here, else the card's with metahub's poster
     * and logo (one poster per IMDb id); the card's backdrop and TMDB id kept.
     */
    private fun resolved(card: Title, imdb: String, tmdbId: Int): Title {
        val base = byId["${card.kind.type}|$imdb"]
            ?: card.copy(id = imdb, poster = VodArt.poster(imdb), logo = VodArt.logo(imdb))
        return base.copy(
            background = card.background ?: base.background ?: VodArt.background(imdb),
            description = base.description ?: card.description,
            tmdbId = tmdbId,
        )
    }

    /** What's known here of a TMDB title's IMDb id: Cinemeta's index, then the id map (which may read the database). */
    private fun knownImdb(kind: Kind, tmdbId: Int): TmdbTrending.Known =
        byTmdb["${kind.type}#$tmdbId"]?.let { TmdbTrending.Known.Hit(it.id) } ?: ids.known(kind, tmdbId)

    override fun isEpisodeWatched(episode: Episode): Boolean = library.isEpisodeWatched(episode)

    override fun setEpisodesWatched(episodes: List<Episode>, watched: Boolean) = library.setEpisodesWatched(episodes, watched)

    override fun markWatchedUpTo(details: TitleDetails, upTo: Episode) =
        library.setEpisodesWatched(EpisodeMarks.upTo(details.episodes, upTo, clock()), true)

    override fun markUnwatchedUpTo(details: TitleDetails, upTo: Episode) {
        val episodes = EpisodeMarks.upTo(details.episodes, upTo, clock())
        if (episodes.isNotEmpty()) library.unwatchEpisodes(episodes, upTo)
    }

    override fun inContinueWatching(id: String): Boolean = library.inContinueWatching(id)

    override fun lastPlayed(title: Title): LastPlayed? = library.lastPlayed(title.kind, title.id)

    override fun upNext(title: Title): EpisodeRef? = library.upNext(title)

    override fun readAhead(title: Title) = readAhead(title.kind, title.id)

    /**
     * Reads now, on [io], what working out where [kind]/[id]'s show goes on reads from storage in [profile]'s library:
     * its stored episodes, once the episode it was left in is over ([showEpisodes], kept in memory a while). A play about
     * to start (Watch now's [upNext], a Glass Home resume's [VodLibrary.continueEntry]) then finds them there instead of
     * reading them on the main thread; one asking before this is done reads them itself, as before. Nothing for a film.
     * Main thread.
     */
    fun readAhead(kind: Kind, id: String, profile: String = this.profile) {
        if (kind != Kind.SERIES) return
        // Had here, not on io: a library first made in an io task would wait there for its own first read, queued after.
        val library = libraryOf(profile)
        io.execute { runCatching { library.progressOf(kind, id)?.let { library.upNext(it.title) } } }
    }

    override fun positionOf(episode: Episode): Position? = library.positionOf(episode)

    override fun recordProgress(title: Title, episode: EpisodeRef?, positionMs: Long, durationMs: Long) =
        library.recordProgress(title, episode, positionMs, durationMs)

    /**
     * Next Episodes (§6.2): shows caught up on that have a new episode since ([VodLibrary.nextEpisodes]), from the
     * shows' stored episodes; the latest played first. On [io].
     */
    private fun nextEpisodes(): List<Card> = library.nextEpisodes().map { (title, ep) ->
        Card(title = title, caption = "S${ep.season} E${ep.episode}", episode = ep.ref, picture = ep.still)
    }

    /**
     * A show's episodes for the library's Continue Watching: from its stored meta (in memory, else on disk), as the title
     * page stored it. None stored (never opened here, or trimmed away): null for now, and the meta is fetched once in
     * the background (once per show while the app runs, again [META_RETRY_MS] after a fetch that failed), the library's
     * listeners then called so the rows work out where the show goes on. Any thread.
     */
    private fun showEpisodes(title: Title): List<Episode>? {
        storedMeta(Kind.SERIES, title.id)?.let { return it.value.episodes }
        if (title.hasImdbId && metaAsked.ask(title.id, clock())) {
            net.execute {
                if (fetchMeta(Kind.SERIES, title.id) != null) sharedChanged()
                // Not answered (asked at the TV's start before the network was up, say): asked again a while later, so
                // the row doesn't stay on the episode that ended till the app restarts.
                else metaAsked.failed(title.id, clock())
            }
        }
        return null
    }

    /**
     * Profile [id]'s library changed. The profile in use's: the version goes up at once, on the changing thread, and the
     * listeners are told on the main thread. Any profile's: [anyLibraryListeners] are told, on the main thread.
     */
    private fun libraryChanged(id: String) {
        val active = id == profile
        if (active) libraryVersion.incrementAndGet()
        if (!active && anyLibraryListeners.isEmpty()) return
        main.execute {
            if (active) listeners.forEach { it() }
            anyLibraryListeners.forEach { it(id) }
        }
    }

    /**
     * What every library's rows depend on changed (Settings › Rows, a show's episodes learnt): as a change of the library
     * in use, and [anyLibraryListeners] told of each library loaded.
     */
    private fun sharedChanged() {
        libraryVersion.incrementAndGet()
        val loaded = synchronized(libraries) { libraries.keys.toList() }
        main.execute {
            listeners.forEach { it() }
            for (id in loaded) anyLibraryListeners.forEach { it(id) }
        }
    }

    // ---- Details: Cinemeta's meta and TMDB's details, stored and fetched ----

    private fun storedMeta(kind: Kind, id: String): Stored<CinemetaDetails.Meta>? {
        val key = CinemetaDetails.key(kind, id)
        metas[key]?.let { return it }
        val entry = cache.read(key) ?: return null
        val meta = CinemetaDetails.read(entry.data) ?: return null
        return Stored(meta, entry.at, entry.freshMs).also { metas[key] = it }
    }

    /** A title's meta, fetched (once, however many ask meanwhile), stored trimmed; its ids learnt. Null on failure. */
    private fun fetchMeta(kind: Kind, id: String): Stored<CinemetaDetails.Meta>? {
        val key = CinemetaDetails.key(kind, id)
        return single(key) {
            try {
                val meta = CinemetaDetails.parse(http.get(Cinemeta.metaUrl(kind, id)), kind, id)
                if (meta == null) {
                    Log.w(TAG, "Cinemeta details: no meta")
                    return@single null
                }
                val now = clock()
                cache.write(key, CinemetaDetails.write(meta), CinemetaDetails.FRESH_MS, now)
                index(listOf(meta.title))
                ids.learn(listOf(meta.title))
                Stored(meta, now, CinemetaDetails.FRESH_MS).also { metas[key] = it }
            } catch (t: Throwable) {
                Log.w(TAG, "Cinemeta details not read: ${t.javaClass.simpleName}")
                null
            }
        }
    }

    @Volatile private var onOriginalLanguage: (() -> Unit)? = null

    override fun setOnOriginalLanguage(listener: (() -> Unit)?) {
        onOriginalLanguage = listener
    }

    override fun originalLanguage(title: Title): String? = runCatching {
        val kind = title.kind
        val id = title.tmdbId ?: storedMeta(kind, title.id)?.value?.title?.tmdbId ?: tmdbIdOf(kind, title.id, fetch = false)
        id?.let { storedExtras(kind, it)?.value?.originalLanguage }
    }.getOrNull()

    override fun seasonEpisodes(title: Title, season: Int): Int? = runCatching {
        val all = storedMeta(Kind.SERIES, title.id)?.value?.episodes?.filter { it.season == season }.orEmpty()
        val now = clock()
        val aired = all.count { it.aired(now) }
        (if (aired > 0) aired else all.size).takeIf { it > 0 }
    }.getOrNull()

    /** TMDB's stored details; a stored null value: TMDB had no such title lately. */
    private fun storedExtras(kind: Kind, tmdbId: Int): Stored<TmdbDetails.Extras?>? {
        val key = TmdbDetails.key(kind, tmdbId)
        tmdbDetails[key]?.let { return it }
        val entry = cache.read(key) ?: return null
        val value = if (entry.data.optBoolean(MISSING)) null else TmdbDetails.read(entry.data) ?: return null
        return Stored(value, entry.at, entry.freshMs).also { tmdbDetails[key] = it }
    }

    /**
     * TMDB's details fetched (once, however many ask meanwhile) and stored trimmed; the IMDb id it gives is learnt. A
     * stored null value: TMDB has no such title. Null: not fetched (no usable key, paused after "too many requests",
     * or a failure, which [tmdbFailed] handles).
     */
    private fun fetchExtras(kind: Kind, tmdbId: Int): Stored<TmdbDetails.Extras?>? {
        if (!usableKey() || clock() < tmdbPausedUntil) return null
        val key = TmdbDetails.key(kind, tmdbId)
        return single(key) {
            try {
                val text = tmdb.details(kind, tmdbId)
                val now = clock()
                if (text == null) {
                    cache.write(key, JSONObject().put(MISSING, true), TmdbDetails.MISSING_MS, now)
                    if (kidsOn()) ratingMap.put(KidsRules.keys(kind, tmdbId, null), "")
                    return@single Stored<TmdbDetails.Extras?>(null, now, TmdbDetails.MISSING_MS).also { tmdbDetails[key] = it }
                }
                val got = TmdbDetails.parse(text, kind) ?: return@single null
                // A kids profile keeps the rating it came with: no look-up of its own later.
                if (kidsOn()) ratingMap.put(KidsRules.keys(kind, tmdbId, got.imdbId), got.ageRating.orEmpty())
                cache.write(key, TmdbDetails.write(got), TmdbDetails.FRESH_MS, now)
                if (got.originalLanguage != null) onOriginalLanguage?.let { main.execute(it) }
                when {
                    got.imdbId != null -> ids.found(kind, tmdbId, got.imdbId)
                    ids.known(kind, tmdbId) == TmdbTrending.Known.Unknown -> ids.missed(kind, tmdbId)
                }
                Stored<TmdbDetails.Extras?>(got, now, TmdbDetails.FRESH_MS).also { tmdbDetails[key] = it }
            } catch (t: Throwable) {
                tmdbFailed(t)
                null
            }
        }
    }

    /**
     * Stored TMDB details a title page takes as they are: fresh, and stored in the current form ([TmdbDetails.current]).
     * Details stored before Details' parts were kept are fetched again once when a title page opens (one request, as
     * the daily refresh); every other use takes them as they are.
     */
    private fun Stored<TmdbDetails.Extras?>.isFreshForPage(now: Long) = isFresh(now) && TmdbDetails.current(value)

    /** TMDB's details for a [details] request: stored when still fresh, else fetched; null when neither. */
    private fun tmdbFor(kind: Kind, tmdbId: Int, req: Req): TmdbDetails.Extras? {
        val stored = storedExtras(kind, tmdbId)
        if (stored != null && stored.isFreshForPage(clock())) return stored.value
        if (req.cancelled) return null
        return (fetchExtras(kind, tmdbId) ?: stored)?.value
    }

    /**
     * The TMDB id of a title whose meta has none (rare): TMDB's find by IMDb id, kept a month. Without [fetch], only
     * a stored answer.
     */
    private fun tmdbIdOf(kind: Kind, imdb: String, fetch: Boolean): Int? {
        if (!imdb.startsWith("tt")) return null
        val key = TmdbDetails.findKey(imdb)
        val stored = cache.read(key)
        if (stored != null && (stored.isFresh(clock()) || !fetch)) return stored.data.optInt(kind.type, 0).takeIf { it > 0 }
        if (!fetch || !usableKey() || clock() < tmdbPausedUntil) return null
        return single(key) {
            try {
                val text = tmdb.find(imdb)
                val found = Kind.entries.associateWith { TmdbDetails.idFromFind(text, it) }
                cache.write(key, JSONObject().apply { found.forEach { (k, v) -> put(k.type, v ?: 0) } }, TmdbDetails.FIND_FRESH_MS)
                found[kind]?.also { ids.found(kind, it, imdb) }
            } catch (t: Throwable) {
                tmdbFailed(t)
                null
            }
        }
    }

    /**
     * A director search (More Like This without a key), fetched once however many ask, kept as Cinemeta says: on disk,
     * and in memory unless not to [keep].
     */
    private fun fetchSearch(url: String, keep: Boolean = true): Stored<Cinemeta.Page>? {
        val got = single(url) {
            try {
                val page = Cinemeta.parseSearch(http.get(url), Kind.MOVIE)
                val now = clock()
                cache.write(url, JSONObject().put("titles", TitleJson.writeTitles(page.titles)).put("hasMore", false), page.maxAgeMs, now)
                Stored(page, now, page.maxAgeMs)
            } catch (t: Throwable) {
                Log.w(TAG, "Cinemeta search not read: ${t.javaClass.simpleName}")
                null
            }
        } ?: return null
        if (keep) pages[url] = got
        return got
    }

    /**
     * The Search tab's titles for [s], one answer (fresh = true) to [sink] on a background thread: kept in memory
     * [Cinemeta.SEARCH_FRESH_MS] (a few minutes, never on disk), else fetched; a failed fetch gives the older answer, else
     * none. A request cancelled before its turn (the viewer typed on) is never sent.
     */
    private fun searchCards(s: Source.Search, skip: Int, limit: Int, req: Req, sink: (List<Card>, Boolean) -> Unit) {
        val query = s.query.trim()
        if (query.isEmpty()) {
            local(req, skip, limit, sink) { emptyList() }
            return
        }
        val url = Cinemeta.searchUrl(s.kind, query)
        val stored = found[url]
        if (stored != null && stored.isFresh(clock())) {
            local(req, skip, limit, sink) { stored.value.map { Card(it) } }
            return
        }
        net.execute {
            if (req.cancelled) return@execute
            val titles = fetchFound(url, s.kind)?.value ?: stored?.value.orEmpty()
            if (!req.cancelled) sink(titles.map { Card(it) }.window(skip, limit), true)
        }
    }

    /** A Search tab answer, fetched once however many ask; null on failure. Its titles aren't learned (they're thin). */
    private fun fetchFound(url: String, kind: Kind): Stored<List<Title>>? = single("found|$url") {
        try {
            val titles = Cinemeta.parseSearch(http.get(url), kind).titles
            Stored(titles, clock(), Cinemeta.SEARCH_FRESH_MS).also { found[url] = it }
        } catch (t: Throwable) {
            Log.w(TAG, "Cinemeta search not read: ${t.javaClass.simpleName}")
            null
        }
    }

    /**
     * This week's Top 10 place of [id] (1..10) from the stored list, kept for a day; null without a usable key or
     * outside it. Never stored with the details.
     */
    private fun top10Rank(kind: Kind, id: String): Int? {
        if (!usableKey()) return null
        val stored = storedTop10(kind) ?: return null
        if (clock() - stored.at !in 0 until RANK_KEPT_MS) return null
        return stored.value.firstOrNull { it.title.id == id }?.rank
    }

    // ---- Cinemeta catalogs ----

    /** A catalog with its genre settled ("New" always asks for a year). */
    private data class Query(val kind: Kind, val catalog: String, val genre: String?) {
        fun url(base: Int) = Cinemeta.catalogUrl(kind, catalog, genre, base)
    }

    private fun resolve(s: Source.Catalog) =
        Query(s.kind, s.catalog, if (s.catalog == Cinemeta.YEAR) s.genre ?: newYear(s.kind).toString() else s.genre)

    /**
     * Titles at [skip] until [skip] + [limit] of [q], to [sink] on a background thread: stored pages at once (fresh
     * when they all still are), then the fetched ones. A page that can't be fetched keeps its stored copy.
     */
    private fun catalogCards(q: Query, skip: Int, limit: Int, req: Req, sink: (List<Title>, Boolean) -> Unit) {
        val bases = Paging.bases(skip, limit)
        io.execute {
            if (req.cancelled) return@execute
            // A page made ahead's: read and fetched without being kept in memory ([Req.ahead]).
            val keep = !req.ahead
            val stored = bases.map { storedPage(q.url(it), keep = keep) }
            val cut = { pages: List<Cinemeta.Page?> -> Paging.slice(bases, pages, skip, limit) }
            val now = clock()
            if (Paging.allFresh(stored, { it.isFresh(now) }, { !it.value.hasMore })) {
                sink(cut(stored.map { it?.value }), true)
                return@execute
            }
            if (stored.any { it != null }) sink(cut(stored.map { it?.value }), false)
            net.execute {
                if (req.cancelled) return@execute
                val got = ArrayList<Cinemeta.Page?>()
                var ended = false
                for ((i, base) in bases.withIndex()) {
                    val old = stored[i]
                    val page = when {
                        ended -> null
                        old != null && old.isFresh(clock()) -> old.value
                        else -> fetchPage(q, base, keep)?.value ?: old?.value
                    }
                    got += page
                    if (page != null && !page.hasMore) ended = true
                }
                sink(cut(got), true)
            }
        }
    }

    /**
     * The page as stored in memory or on disk (read from disk: kept in memory, unless not to [keep], and its titles
     * indexed, unless [learn] is false: a name search's titles are thinner than a catalog's); null when never fetched.
     */
    private fun storedPage(url: String, learn: Boolean = true, keep: Boolean = true): Stored<Cinemeta.Page>? {
        pages[url]?.let { return it }
        val entry = cache.read(url) ?: return null
        val page = Cinemeta.Page(
            TitleJson.readTitles(entry.data.optJSONArray("titles")),
            entry.data.optBoolean("hasMore", true),
            entry.freshMs,
        )
        return Stored(page, entry.at, entry.freshMs).also {
            if (!keep) return@also
            pages[url] = it
            if (learn) index(page.titles)
        }
    }

    /**
     * Fetches a page (once, however many ask meanwhile) and stores it trimmed on disk; with [keep], also in memory, its
     * titles indexed and their ids learnt (without, the ids go to the store alone: [IdMap.learn]). Null on failure.
     */
    private fun fetchPage(q: Query, base: Int, keep: Boolean = true): Stored<Cinemeta.Page>? {
        val url = q.url(base)
        val got = single(url) {
            try {
                val page = Cinemeta.parseCatalog(http.get(url), q.kind, q.catalog, q.genre, currentYear())
                val now = clock()
                cache.write(url, JSONObject().put("titles", TitleJson.writeTitles(page.titles)).put("hasMore", page.hasMore), page.maxAgeMs, now)
                Stored(page, now, page.maxAgeMs)
            } catch (t: Throwable) {
                Log.w(TAG, "Cinemeta catalog not read: ${t.javaClass.simpleName}")
                null
            }
        } ?: return null
        // Each asker as it asked (one fetch may serve a page made ahead and one shown).
        if (keep) {
            index(got.value.titles)
            pages[url] = got
        }
        ids.learn(got.value.titles, remember = keep)
        return got
    }

    private fun index(titles: List<Title>) {
        for (t in titles) {
            byId["${t.kind.type}|${t.id}"] = t
            t.tmdbId?.let { byTmdb["${t.kind.type}#$it"] = t }
        }
    }

    // ---- Manifest ----

    private fun storedManifest(): Stored<Cinemeta.Manifest>? {
        manifest?.let { return it }
        val entry = cache.read(Cinemeta.manifestUrl()) ?: return null
        return Stored(readManifest(entry.data), entry.at, entry.freshMs).also { manifest = it }
    }

    private fun refreshManifest() {
        io.execute {
            val stored = storedManifest()
            if (stored == null || !stored.isFresh(clock())) net.execute { fetchManifest() }
        }
    }

    private fun fetchManifest(): Stored<Cinemeta.Manifest>? = single("manifest") {
        try {
            val m = Cinemeta.parseManifest(http.get(Cinemeta.manifestUrl()))
            val now = clock()
            cache.write(Cinemeta.manifestUrl(), writeManifest(m), Cinemeta.MANIFEST_FRESH_MS, now)
            Stored(m, now, Cinemeta.MANIFEST_FRESH_MS).also { manifest = it }
        } catch (t: Throwable) {
            Log.w(TAG, "Cinemeta manifest not read: ${t.javaClass.simpleName}")
            null
        }
    }

    private fun newYear(kind: Kind) = Cinemeta.newYear(manifest?.value?.years?.get(kind), currentYear())

    private fun currentYear() = Calendar.getInstance().apply { timeInMillis = clock() }.get(Calendar.YEAR)

    // ---- Top 10 (TMDB) ----

    /** A Top 10 slice to [sink]; empty without a usable key. Stored list at once, then the refreshed one. */
    private fun trendingCards(kind: Kind, skip: Int, limit: Int, req: Req, sink: (List<Card>, Boolean) -> Unit) {
        io.execute {
            if (req.cancelled) return@execute
            if (!usableKey()) {
                sink(emptyList(), true)
                return@execute
            }
            val stored = storedTop10(kind)
            if (stored != null && stored.isFresh(clock())) {
                sink(stored.value.window(skip, limit), true)
                return@execute
            }
            if (stored != null) sink(stored.value.window(skip, limit), false)
            net.execute {
                if (req.cancelled) return@execute
                val fresh = refreshTop10(kind)
                sink((fresh ?: stored?.value.orEmpty()).window(skip, limit), true)
            }
        }
    }

    /** Films' and series' Top 10 in turn, ranked 1 to 10 together (a Top 10 row added for both). */
    private fun trendingBoth(skip: Int, limit: Int, req: Req, sink: (List<Card>, Boolean) -> Unit) {
        val mix = TopMix { cards, fresh -> sink(cards.window(skip, limit), fresh) }
        for (kind in Kind.entries) trendingCards(kind, 0, TmdbTrending.WANTED, req) { cards, fresh -> mix.update(kind, cards, fresh) }
    }

    /**
     * Puts films' and series' Top 10 together as each answers: films and series in turn, ranked again from 1. Passed
     * on once both have answered, again when it changes, and last with fresh = true once both are fresh.
     */
    internal class TopMix(private val emit: (List<Card>, Boolean) -> Unit) {
        private val cards = HashMap<Kind, List<Card>>()
        private val settled = HashSet<Kind>()
        private var sent: List<Card>? = null
        private var sentFresh = false

        @Synchronized
        fun update(kind: Kind, list: List<Card>, fresh: Boolean) {
            cards[kind] = list
            if (fresh) settled += kind
            if (!Kind.entries.all { it in cards }) return
            val mixed = TmdbTrending.interleave(cards[Kind.MOVIE].orEmpty(), cards[Kind.SERIES].orEmpty())
                .mapIndexed { i, c -> c.copy(rank = i + 1) }
            val done = Kind.entries.all { it in settled }
            if (mixed == sent && (sentFresh || !done)) return
            sent = mixed
            sentFresh = done
            emit(mixed, done)
        }
    }

    private fun storedTop10(kind: Kind): Stored<List<Card>>? {
        top10[kind]?.let { return it }
        val entry = cache.read(top10Key(kind)) ?: return null
        val cards = TitleJson.readCards(entry.data.optJSONArray("cards"))
        return Stored(cards, entry.at, entry.freshMs).also { top10[kind] = it }
    }

    /** A new Top 10 (once, however many ask meanwhile); empty when TMDB refuses the key, null to keep the stored one. */
    private fun refreshTop10(kind: Kind): List<Card>? = single("top10|${kind.type}") { buildTop10(kind) }

    private fun buildTop10(kind: Kind): List<Card>? {
        if (!usableKey()) return emptyList()
        if (clock() < tmdbPausedUntil) return null
        // Cinemeta's Popular page carries the TMDB id of each of its titles: most of the Top 10 costs no lookup.
        val popular = Query(kind, Cinemeta.TOP, null)
        if (storedPage(popular.url(0)) == null) fetchPage(popular, 0)

        val candidates = try {
            TmdbTrending.parse(tmdb.trending(kind), kind)
        } catch (t: Throwable) {
            return tmdbFailed(t)
        }
        val known = { c: TmdbTrending.Candidate ->
            byTmdb["${kind.type}#${c.tmdbId}"]?.let { TmdbTrending.Known.Hit(it.id) } ?: ids.known(kind, c.tmdbId)
        }
        var partial = false
        while (true) {
            val ask = TmdbTrending.toAsk(candidates, known)
            if (ask.isEmpty()) break
            val failure = lookUp(kind, ask) ?: continue
            if (failure is Tmdb.HttpError && (failure.code == 401 || failure.code == 403)) return tmdbFailed(failure)
            if (failure is Tmdb.HttpError && failure.code == 429) tmdbFailed(failure)
            else Log.w(TAG, "TMDB ids not read: ${failure.javaClass.simpleName}")
            // What's known makes this Top 10 for now; the rest is asked again in a few minutes.
            partial = true
            break
        }
        val ranked = TmdbTrending.ranked(candidates, known)
        val metas = ranked.filter { (_, imdb) -> byId["${kind.type}|$imdb"] == null }
            .associate { (_, imdb) -> imdb to FutureTask { metaTitle(kind, imdb) }.also(lookups::execute) }
        val cards = ranked.mapIndexed { i, (c, imdb) ->
            val cinemeta = byId["${kind.type}|$imdb"] ?: metas[imdb]?.let { runCatching { it.get() }.getOrNull() }
            Card(TmdbTrending.title(c, imdb, cinemeta), rank = i + 1)
        }
        val now = clock()
        val freshMs = if (partial || cards.isEmpty()) RETRY_MS else TmdbTrending.FRESH_MS
        cache.write(top10Key(kind), JSONObject().put("cards", TitleJson.writeCards(cards)), freshMs, now)
        top10[kind] = Stored(cards, now, freshMs)
        return cards
    }

    // ---- Streaming services (TMDB Discover) ----

    /**
     * A service's titles at [skip] until [skip] + [limit] to [sink], once, fresh; empty without a usable key. Only the
     * TMDB pages those positions need are read: a row's is the first alone, a collection's ([Source.Discover.full]) go
     * on as the grid asks. Pages are kept [Discover.FRESH_MS]; one that can't be fetched keeps its stored copy.
     */
    private fun discoverCards(s: Source.Discover, skip: Int, limit: Int, req: Req, sink: (List<Card>, Boolean) -> Unit) {
        val kinds = s.kind?.let { listOf(it) } ?: Kind.entries.toList()
        val pages = if (s.full || s.paged) Discover.pages(skip, limit, kinds.size) else 1..1
        io.execute {
            if (req.cancelled) return@execute
            if (!usableKey()) {
                sink(emptyList(), true)
                return@execute
            }
            val got = HashMap<String, Discover.Page>()
            val cut = {
                Discover.slice(pages, kinds, skip, limit) { k, p -> got[Discover.key(s, k, p)]?.items }.mapNotNull(::discoverCard)
            }
            var missing = false
            for (k in kinds) for (p in pages) {
                val key = Discover.key(s, k, p)
                val page = storedDiscover(key, fresh = true)
                if (page == null) missing = true else got[key] = page
                if (page == null || page.last) break
            }
            if (!missing) {
                sink(cut(), true)
                return@execute
            }
            net.execute {
                if (req.cancelled) return@execute
                for (k in kinds) for (p in pages) {
                    val key = Discover.key(s, k, p)
                    val page = got[key] ?: fetchDiscover(s, k, p) ?: storedDiscover(key, fresh = false) ?: break
                    got[key] = page
                    if (page.last) break
                }
                sink(cut(), true)
            }
        }
    }

    /**
     * A chosen list's titles at [skip] until [skip] + [limit] to [sink], once, fresh; empty without a usable key. The
     * list is walked in its order, a few titles side by side (each kept [Discover.FRESH_MS]; one that can't be fetched
     * keeps its stored copy), only as far as those positions need: the titles the service carries in the US count.
     */
    private fun curatedCards(s: Source.Curated, skip: Int, limit: Int, req: Req, sink: (List<Card>, Boolean) -> Unit) {
        net.execute {
            if (req.cancelled) return@execute
            if (!usableKey() || limit <= 0) {
                sink(emptyList(), true)
                return@execute
            }
            val from = skip.coerceAtLeast(0)
            val shown = ArrayList<Card>()
            for (chunk in s.titles.chunked(Curated.SIDE_BY_SIDE)) {
                if (req.cancelled) return@execute
                if (shown.size >= from + limit) break
                val tasks = chunk.map { pick -> FutureTask { curatedEntry(s, pick) }.also(lookups::execute) }
                for ((pick, task) in chunk.zip(tasks)) {
                    val entry = try {
                        task.get()
                    } catch (e: ExecutionException) {
                        null
                    } catch (e: InterruptedException) {
                        null
                    }
                    if (entry == null || !entry.on || !Curated.matches(pick, entry.item)) continue
                    // Its IMDb id came with it: the card is the whole title.
                    if (entry.imdb != null && knownImdb(s.kind, pick.tmdbId) !is TmdbTrending.Known.Hit) ids.found(s.kind, pick.tmdbId, entry.imdb)
                    discoverCard(entry.item)?.let { shown += it }
                }
            }
            sink(shown.window(from, limit), true)
        }
    }

    /** One chosen title as TMDB has it: the stored copy while fresh, else fetched else the old copy. */
    private fun curatedEntry(s: Source.Curated, pick: CuratedTitle): Curated.Entry? {
        val key = Curated.key(s.kind, s.provider, pick.tmdbId)
        val stored = cache.read(key)
        if (stored != null && stored.isFresh(clock())) return Curated.read(stored.data)
        val fetched = single(key) {
            if (clock() < tmdbPausedUntil) return@single null
            try {
                val entry = tmdb.curated(s.kind, pick.tmdbId)?.let { Curated.parse(it, s.kind, s.provider) } ?: return@single null
                cache.write(key, Curated.write(entry), Discover.FRESH_MS)
                entry
            } catch (t: Throwable) {
                tmdbFailed(t)
                null
            }
        }
        return fetched ?: stored?.let { Curated.read(it.data) }
    }

    private fun storedDiscover(key: String, fresh: Boolean): Discover.Page? {
        val entry = cache.read(key)?.takeIf { !fresh || it.isFresh(clock()) } ?: return null
        return Discover.Page(TmdbDetails.readItems(entry.data.optJSONArray("items")), entry.data.optBoolean("last", false))
    }

    /**
     * Fetches a Discover page (once, however many ask meanwhile) and stores it. A row's titles get their IMDb ids
     * looked up as a Top 10's do (kept for good), so its cards and the header are whole titles; a collection's wait
     * until one is opened ([resolve]). Null on failure.
     */
    private fun fetchDiscover(s: Source.Discover, kind: Kind, page: Int): Discover.Page? = single(Discover.key(s, kind, page)) {
        if (clock() < tmdbPausedUntil) return@single null
        try {
            val got = Discover.parse(tmdb.discover(kind, Discover.params(s, kind, page)), kind, page)
            if (!s.full) {
                val ask = got.items.filter { knownImdb(it.kind, it.tmdbId) == TmdbTrending.Known.Unknown }
                    .map { TmdbTrending.Candidate(it.tmdbId, it.kind, it.name, it.year, it.overview, it.backdrop) }
                if (ask.isNotEmpty()) lookUp(kind, ask)?.let { Log.w(TAG, "TMDB ids not read: ${it.javaClass.simpleName}") }
            }
            cache.write(
                Discover.key(s, kind, page),
                JSONObject().put("items", TmdbDetails.writeItems(got.items)).put("last", got.last),
                Discover.FRESH_MS,
            )
            got
        } catch (t: Throwable) {
            tmdbFailed(t)
            null
        }
    }

    /** A Discover title's card: the title itself when its IMDb id is known, else a stand-in; none when TMDB has no id. */
    private fun discoverCard(item: TmdbDetails.Item): Card? {
        if (item.adult) return null
        val imdb = when (val k = knownImdb(item.kind, item.tmdbId)) {
            is TmdbTrending.Known.Hit -> k.imdb
            TmdbTrending.Known.Miss -> return null
            TmdbTrending.Known.Unknown -> null
        }
        return MoreLikeThis.card(MoreLikeThis.Pick(item, imdb), imdb?.let { byId["${item.kind.type}|$it"] })
    }

    /** Asks TMDB for the IMDb ids of [ask] side by side and keeps the answers; the first failure, if any. */
    private fun lookUp(kind: Kind, ask: List<TmdbTrending.Candidate>): Throwable? {
        val tasks = ask.map { c -> c to FutureTask { tmdb.externalIds(kind, c.tmdbId)?.let(TmdbTrending::imdbOf) }.also(lookups::execute) }
        var failure: Throwable? = null
        for ((c, task) in tasks) {
            try {
                val imdb = task.get()
                if (imdb != null) ids.found(kind, c.tmdbId, imdb) else ids.missed(kind, c.tmdbId)
            } catch (e: ExecutionException) {
                if (failure == null) failure = e.cause ?: e
            } catch (e: InterruptedException) {
                if (failure == null) failure = e
            }
        }
        return failure
    }

    /** A Cinemeta meta for a Top 10 title not on its pages (kept a day): rating, genres, runtime, a series' years. */
    private fun metaTitle(kind: Kind, id: String): Title? {
        val url = Cinemeta.metaUrl(kind, id)
        cache.read(url)?.takeIf { it.isFresh(clock()) }?.let { return TitleJson.read(it.data.optJSONObject("title")) }
        return try {
            val title = Cinemeta.parseMeta(http.get(url), kind)?.takeIf { it.id == id } ?: return null
            cache.write(url, JSONObject().put("title", TitleJson.write(title)), Cinemeta.META_FRESH_MS)
            title.also { index(listOf(it)) }
        } catch (t: Throwable) {
            Log.w(TAG, "Cinemeta meta not read: ${t.javaClass.simpleName}")
            null
        }
    }

    /**
     * What a TMDB failure means: a refused key is remembered (no Top 10, age ratings or TMDB More Like This until it
     * changes), 429 pauses TMDB, and TMDB not reached by a kids profile's rating look-up ([rating]) pauses the others a
     * moment (a failure of another request, Top 10's or a title page's, doesn't). Only the code or the kind of failure
     * is logged, never an address.
     */
    private fun tmdbFailed(t: Throwable, rating: Boolean = false): List<Card>? {
        val code = (t as? Tmdb.HttpError)?.code
        Log.w(TAG, "TMDB not read: ${code ?: t.javaClass.simpleName}")
        // Not reached: the rest of a kids profile's look-ups wait a moment, not each for its own timeout.
        if (rating && KidsRules.unreachable(t)) ratingsPausedUntil = clock() + KidsRules.UNREACHABLE_RETRY_MS
        when (code) {
            401, 403 -> {
                val hash = keyHash(tmdbKey())
                refusedKey = hash
                cache.write(REFUSED, JSONObject().put("key", hash), REFUSED_KEPT_MS)
                return emptyList()
            }
            429 -> tmdbPausedUntil = clock() + RETRY_MS
        }
        return null
    }

    /** A key is set and TMDB hasn't refused it (a refused key counts as none until it changes, or for a day). */
    private fun usableKey(): Boolean {
        val key = tmdbKey()
        return key.isNotEmpty() && keyHash(key) != refusedKey
    }

    // ---- Header ----

    /** A kind's titles for the header: its Top 10, else (no key, or none) Cinemeta Popular's first 10. */
    private fun headerTitles(kind: Kind, req: Req, sink: (List<Title>, Boolean) -> Unit) {
        trendingCards(kind, 0, TmdbTrending.WANTED, req) { cards, fresh ->
            when {
                cards.isNotEmpty() -> sink(cards.map { it.title }, fresh)
                fresh -> catalogCards(Query(kind, Cinemeta.TOP, null), 0, TmdbTrending.WANTED, req, sink)
            }
        }
    }

    /**
     * Puts a page's header feed together from its kinds' titles (Home: films and series in turn) and passes it on
     * when it changes, once every kind has answered. An empty feed only once every kind has its final answer.
     */
    internal class HeaderMix(private val kinds: List<Kind>, private val emit: (HeaderFeed) -> Unit) {
        private val titles = HashMap<Kind, List<Title>>()
        private val settled = HashSet<Kind>()
        private var sent: List<Title>? = null

        @Synchronized
        fun update(kind: Kind, list: List<Title>, fresh: Boolean) {
            titles[kind] = list
            if (fresh) settled += kind
            if (!kinds.all { it in titles }) return
            val feed = if (kinds.size == 1) {
                titles.getValue(kinds[0]).take(TmdbTrending.WANTED)
            } else {
                TmdbTrending.interleave(titles[Kind.MOVIE].orEmpty(), titles[Kind.SERIES].orEmpty())
            }
            if (feed.isEmpty() && !kinds.all { it in settled }) return
            if (feed == sent) return
            sent = feed
            emit(HeaderFeed(feed))
        }
    }

    // ---- Plumbing ----

    private fun local(req: Req, skip: Int, limit: Int, sink: (List<Card>, Boolean) -> Unit, cards: () -> List<Card>) {
        io.execute { if (!req.cancelled) sink(cards().window(skip, limit), true) }
    }

    private fun post(req: Req, action: () -> Unit) = main.execute { if (!req.cancelled) action() }

    /** Runs [work] once for [key] however many threads ask at the same time; the others wait for its answer. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> single(key: String, work: () -> T): T {
        val mine = FutureTask<T> { work() }
        val other = running.putIfAbsent(key, mine) as FutureTask<T>?
        if (other != null) return other.get()
        try {
            mine.run()
        } finally {
            running.remove(key, mine)
        }
        return mine.get()
    }

    /** One request; [ahead]: for something made ahead in spare time, whose catalog pages aren't kept in memory. */
    private class Req(val ahead: Boolean = false) : Cancel {
        @Volatile var cancelled = false
        override fun cancel() {
            cancelled = true
        }
    }

    /** A value and how long it stays fresh from [at]. */
    private class Stored<T>(val value: T, val at: Long, val freshMs: Long) {
        fun isFresh(now: Long) = now >= at && now - at < freshMs
    }

    /** A small least-recently-used map, safe from any thread. */
    private class Lru<K, V>(private val max: Int) {
        private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }

        @Synchronized operator fun get(key: K): V? = map[key]

        @Synchronized operator fun set(key: K, value: V) {
            map[key] = value
        }
    }

    private fun <T> List<T>.window(skip: Int, limit: Int) = drop(skip.coerceAtLeast(0)).take(limit.coerceAtLeast(0))

    companion object {
        private const val TAG = "FirePlayerVod"
        /** How long after a failed fetch Continue Watching may ask for a show's episodes again ([showEpisodes]). */
        private const val META_RETRY_MS = 5 * 60_000L
        private const val PAGES_KEPT = 24
        private const val TITLES_KEPT = 1500
        /** Search answers kept in memory (both kinds of the last few queries). */
        private const val SEARCHES_KEPT = 16
        /** A Top 10 made while TMDB failed part-way, or a pause after "too many requests": asked again after this. */
        const val RETRY_MS = 10 * 60_000L
        const val REFUSED_KEPT_MS = 24 * 3600_000L
        private const val REFUSED = "tmdb|refused"
        /** Metas and TMDB details kept in memory: the 3-page stack and a few returns. */
        private const val DETAILS_KEPT = 6
        /** How long a stored Top 10 still gives a title page its "#4 in Top 10 this week". */
        const val RANK_KEPT_MS = 24 * 3600_000L
        /** A stored TMDB answer meaning "no such title". */
        private const val MISSING = "missing"

        private fun top10Key(kind: Kind) = "tmdb|trending|${kind.type}|week"

        private fun writeManifest(m: Cinemeta.Manifest) = JSONObject().apply {
            put("genres", JSONObject().apply { m.genres.forEach { (k, v) -> put(k.type, JSONArray(v)) } })
            put("years", JSONObject().apply { m.years.forEach { (k, v) -> put(k.type, JSONArray(v)) } })
        }

        private fun readManifest(o: JSONObject): Cinemeta.Manifest {
            fun lists(name: String) = Kind.entries.associateWith { o.optJSONObject(name)?.optJSONArray(it.type).texts() }
                .filterValues { it.isNotEmpty() }
            return Cinemeta.Manifest(lists("genres"), lists("years"))
        }

        /** Enough of a key's SHA-256 to tell keys apart; the key itself is never stored here. */
        internal fun keyHash(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }
    }
}
