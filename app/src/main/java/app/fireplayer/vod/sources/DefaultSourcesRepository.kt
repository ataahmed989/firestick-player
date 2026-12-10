package app.fireplayer.vod.sources

import app.fireplayer.data.Prefs
import app.fireplayer.data.Settings
import app.fireplayer.data.SettingsWriter
import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import app.fireplayer.player.CopyHealth
import app.fireplayer.player.CopyLanguage
import app.fireplayer.player.FilmRoom
import app.fireplayer.player.MediaSpec
import app.fireplayer.player.TvWatch
import app.fireplayer.vod.Addon
import app.fireplayer.vod.AddonSettings
import app.fireplayer.vod.AddonState
import app.fireplayer.vod.BestWhy
import app.fireplayer.vod.Cancel
import app.fireplayer.vod.LookupWhy
import app.fireplayer.vod.Measured
import app.fireplayer.vod.PlayRequest
import app.fireplayer.vod.PlaybackLibrary
import app.fireplayer.vod.PlaybackSource
import app.fireplayer.vod.ReleaseKey
import app.fireplayer.vod.SecretUrl
import app.fireplayer.vod.SourceList
import app.fireplayer.vod.SourceSession
import app.fireplayer.vod.SourceTarget
import app.fireplayer.vod.SourcesRepository
import app.fireplayer.vod.ThisTv
import app.fireplayer.vod.TitleDetails
import app.fireplayer.vod.TvPlan
import app.fireplayer.vod.data.VodRepositories
import app.fireplayer.profiles.ProfileRules
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.EnumMap
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** The main thread as the engine uses it (a Handler on the device, a queue in tests). */
interface MainLoop {
    fun post(r: Runnable)
    fun postDelayed(r: Runnable, delayMs: Long)
    fun remove(r: Runnable)
}

/**
 * The sources engine (design-brief §6.4-6.5, r3_prefetch §2): asks the add-ons for a film's or episode's streams,
 * reads, merges and ranks them ("Best for this TV"), keeps them in memory (10 minutes, 6 titles; an empty answer 60 s)
 * and hands plays to [DefaultSourceSession]. Automatic look-ups wait first (1.5 s, 0.5 s) and keep to [Budget]; one
 * request per add-on per title at a time, joined by later asks; a newer automatic look-up cancels an older automatic
 * one on the same add-on. Each add-on has its answer limit counted from the first ask; a late answer still joins.
 * Everything runs on the main thread except fetching and reading ([io]) and merging and ranking ([work]).
 * Links never leave memory; failures are kept as plain words.
 */
class DefaultSourcesRepository(
    override val addons: AddonSettings,
    private val links: (Addon) -> SecretUrl?,
    override val thisTv: ThisTv,
    override val library: PlaybackLibrary,
    private val http: StreamsHttp,
    internal val linkCheck: LinkCheck,
    private val budget: Budget,
    private val measured: (String) -> Measured?,
    private val language: () -> String,
    internal val main: MainLoop,
    internal val io: Executor,
    private val work: Executor,
    internal val elapsed: () -> Long,
    internal val wall: () -> Long,
    internal val online: () -> Boolean,
    /** Settings › Playback › Preferred bitrate, Mb/s ([RankInput.preferredMbps]). */
    private val preferredMbps: () -> Double = { SourceRank.PREFERRED_MBPS.toDouble() },
    /** The add-ons' statuses: real use notes in them what it finds ([noted]). */
    override val checks: AddonChecks? = null,
    /** The language a title was made in, from what's stored of it ([app.fireplayer.vod.VodRepository.originalLanguage]); any thread. */
    private val originalLanguage: (app.fireplayer.vod.Title) -> String? = { null },
    /** The viewer's subtitle language ("en"); null when subtitles are off. */
    private val subtitles: () -> String? = { null },
    /** The viewer's moves of films' copies between 4K IMAX and 4K ([moveImax]). */
    private val moves: ImaxMoves? = null,
    /**
     * How many episodes a show's season has, from what's stored of the show on this TV (never fetched: any thread,
     * quick; [app.fireplayer.vod.VodRepository.seasonEpisodes]); null when not known. Asked only for a season pack's size.
     */
    private val seasonEpisodes: (app.fireplayer.vod.Title, Int) -> Int? = { _, _ -> null },
    /** The engine's few log lines ([SourceLog]: fingerprints, never a link or a key); Log.i on the device. */
    private val log: (String) -> Unit = { android.util.Log.i(SourceLog.TAG, it) },
    /** A film's player is up ([app.fireplayer.player.FilmRoom.film]): no link is checked ahead then ([prepare]). */
    private val filmPlays: () -> Boolean = { false },
    /** The profile in use ([app.fireplayer.vod.data.DefaultVodRepository.profile]): a session keeps the one it began in. */
    private val activeProfile: () -> String = { ProfileRules.FIRST },
    /** What a play records into, for each profile ([libraryFor]); [library] for every one where there are no profiles. */
    private val profileLibrary: ((String) -> PlaybackLibrary)? = null,
) : SourcesRepository {

    /** The profile in use now: a session ([DefaultSourceSession.profile]) takes it once, when it's made. */
    fun profile(): String = activeProfile()

    /** Where a play begun in [profile] records, whatever profile is in use by the time it does. */
    fun libraryFor(profile: String): PlaybackLibrary = profileLibrary?.invoke(profile) ?: library

    private class Answer(val parsed: ParsedAnswer, val keepUntil: Long)

    private inner class Call(val entry: Entry, val addon: Addon, val automatic: Boolean, val why: LookupWhy) {
        var user = !automatic
        var cancelled = false
        val handle = CallHandle()
        var deadline: Runnable? = null
    }

    private class Sub(val why: LookupWhy, val only: Addon?, val onList: (SourceList) -> Unit) {
        var cancelled = false
        var start: Runnable? = null
    }

    private inner class Entry(target: SourceTarget) {
        /**
         * What the list is for. The first look-up's, keeping the richest runtime any look-up of the same key brought
         * since ([enrich]): Search may hand over a title before its details are known, and the add-ons' sizes are
         * ranked by size over runtime ([SourceMerge.mergeKeyed]).
         */
        var target: SourceTarget = target
        val answers = EnumMap<Addon, Answer>(Addon::class.java)
        val states = EnumMap<Addon, AddonState>(Addon::class.java)
        val failedAt = EnumMap<Addon, Long>(Addon::class.java)
        val calls = EnumMap<Addon, Call>(Addon::class.java)
        /** The add-ons in the order they answered, so rows keep their keys as answers join. */
        val order = ArrayList<Addon>()
        val subs = ArrayList<Sub>()
        var ranked: List<PlaybackSource> = emptyList()
        var best: PlaybackSource? = null
        var lastUsed: PlaybackSource? = null
        /** The profile [lastUsed] is for: the one in use when it was worked out ([lastUsedOf]) or its copy started. */
        var lastUsedFor: String? = null
        var why: BestWhy? = null
        /** What it was last ranked for: this TV's plan and the sound languages wanted. */
        var plan: TvPlan? = null
        var wanted: List<String> = emptyList()
        /** The row each release went into (merged copies), and each copy of no release known ([Offer.copyKey]). */
        var rowOf: Map<String, String> = emptyMap()
        /** It was ranked knowing the title's own language ([originalLanguage]). */
        var originalKnown = false
        var version = 0
        /** The add-ons whose answers are in [ranked]; one answered but not yet ranked still counts as looking. */
        var rankedFrom: Set<Addon> = emptySet()
        /**
         * The runtime became known (or changed) and the answers held rank again by it ([enrich]): until that rank is in,
         * the list says it is still looking and names no Best, so nothing plays the pick ranked by the old runtime.
         */
        var runtimeRank = false
    }

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private val automaticCalls = EnumMap<Addon, Call>(Addon::class.java)

    /** Titles (IMDb id) where the user was already asked whether the debrid service should fetch a source (once per title). */
    internal val fetchAsked = HashSet<String>()

    /** When FirePlayer last opened a link (it may have added a torrent to the debrid service): the "just added" rule. */
    internal var lastAddAt = Long.MIN_VALUE / 2

    /** The link of the one copy OK would play, checked while the viewer rests on it ([prepare]). */
    internal val prep = LinkPrep(this, filmPlays, log)

    // ---- SourcesRepository ----

    override fun cached(target: SourceTarget): SourceList? {
        val entry = entries[target.key] ?: return null
        enrich(entry, target)
        expire(entry)
        if (entry.answers.isEmpty() && entry.calls.isEmpty() && entry.failedAt.isEmpty()) return null
        forProfile(entry)
        return listOf(entry)
    }

    /**
     * Whether [target]'s list is held in memory now, just as it was last shown: some add-on's answer is kept (a title
     * page's look-up, a play's, one kept from a recent look) and nothing of it has run out. A link is checked ahead only
     * from such a list ([LinkPrep]): nothing is looked up for it. Read only: a list partly run out isn't held (dropping
     * that part would rank it again and change what a title page shows, with nothing asking that add-on again).
     */
    internal fun holds(target: SourceTarget): Boolean {
        val entry = entries[target.key] ?: return false
        return entry.answers.isNotEmpty() && !runOut(entry)
    }

    override fun lookUp(target: SourceTarget, why: LookupWhy, only: Addon?, onList: (SourceList) -> Unit): Cancel {
        val entry = entryFor(target)
        val sub = Sub(why, only, onList)
        entry.subs += sub
        // A pick for a link checked ahead reads the list as it's held ([holds]), later too: it drops nothing.
        if (why != LookupWhy.AHEAD) {
            expire(entry)
            forProfile(entry)
        }
        onList(listOf(entry))
        val start = Runnable {
            sub.start = null
            if (!sub.cancelled) ask(entry, why, only)
        }
        val dwell = dwellMs(why)
        if (dwell > 0) {
            sub.start = start
            main.postDelayed(start, dwell)
        } else {
            start.run()
        }
        return Cancel {
            sub.cancelled = true
            sub.start?.let { main.remove(it) }
            sub.start = null
            entry.subs.remove(sub)
        }
    }

    override fun session(request: PlayRequest): SourceSession {
        // A play begins: it picks for itself; a link checked ahead for it waits to be taken, another title's goes.
        val session = DefaultSourceSession(request, this)
        prep.handOver(request.target, session)
        return session
    }

    override fun prepare(request: PlayRequest): Cancel = prep.start(request)

    override fun forget() {
        // Links are tied to the connection and the add-ons that made them.
        prep.drop()
        for (entry in entries.values.toList()) {
            entry.calls.values.toList().forEach { cancelCall(it, notify = false) }
            entry.answers.clear()
            entry.states.clear()
            entry.failedAt.clear()
            entry.order.clear()
            entry.ranked = emptyList()
            entry.best = null
            entry.lastUsed = null
            entry.rankedFrom = emptySet()
            entry.runtimeRank = false
            entry.version++
            // A pick for a link checked ahead asks nothing ([LookupWhy.AHEAD]): only the others' look-ups go on.
            val live = entry.subs.filterNot { it.cancelled || it.start != null || it.why == LookupWhy.AHEAD }
            if (live.isEmpty()) {
                if (entry.subs.isEmpty()) entries.remove(entry.target.key)
                continue
            }
            val user = live.firstOrNull { !it.why.automatic }
            val only = live.map { it.only }.distinct().singleOrNull()
            notify(entry)
            ask(entry, (user ?: live.first()).why, only)
        }
    }

    /** This TV's plan changed: the lists in memory rank again from the answers they have (nothing is asked again). */
    fun rerank() {
        for (entry in entries.values.toList()) if (entry.answers.isNotEmpty()) rebuild(entry)
    }

    override fun moveImax(target: SourceTarget, source: PlaybackSource, imax: Boolean) {
        if (target.episode != null) return
        moves?.save(target.title.id, source, imax)
        rerank(target)
    }

    /**
     * Only [target]'s list ranks again (a file of it played here and its exact size is known: its rows merge anew). For
     * an episode it says in the log what each row of a file of no index was looked up by ([SourceLog.rankLines]).
     */
    fun rerank(target: SourceTarget) {
        entries[target.key]?.takeIf { it.answers.isNotEmpty() }?.let { rebuild(it, said = true) }
    }

    /**
     * A title's own language was stored (TMDB's details came after the add-ons' answers, or for a title never opened):
     * the lists ranked without it rank again, so copies in it aren't left below the viewer's dub.
     */
    fun languageLearnt() {
        for (entry in entries.values.toList()) if (entry.answers.isNotEmpty() && !entry.originalKnown) rebuild(entry)
    }

    // ---- For the session ----

    /** Drops [addon]'s kept answer for [target] (a link expired: refresh it once). */
    internal fun dropAnswer(target: SourceTarget, addon: Addon) {
        val entry = entries[target.key] ?: return
        if (entry.answers.remove(addon) != null) {
            entry.states.remove(addon)
            entry.order.remove(addon)
            rebuild(entry)
        }
    }

    internal fun link(addon: Addon): SecretUrl? = links(addon)

    /**
     * What real use found about [addon] ([AddonCheck]), for its status in Settings › Add-ons; null notes nothing.
     * [fromList]: a streams list's (it can't see a debrid problem that shows only when a link is opened).
     */
    internal fun noted(addon: Addon, outcome: AddonCheck.Outcome?, fromList: Boolean = false) {
        if (outcome != null) checks?.noted(addon, outcome, fromList)
    }

    /** The key of [target]'s row holding [release], also when it was merged into another release's row (×N). */
    internal fun rowKeyOf(target: SourceTarget, release: ReleaseKey): String? = entries[target.key]?.rowOf?.get(release.storeKey)

    /** The key of [target]'s row holding the copy of no release known [copyKey] ([Offer.copyKey]), merged or not. */
    internal fun rowKeyOf(target: SourceTarget, copyKey: String): String? = entries[target.key]?.rowOf?.get(copyKey)

    /**
     * The size to the byte of the file kept under [key] (a release's measured key or a copy's [CopyKey]) as a play here
     * measured it ("quality_seen"); null when never. Read only for a resume of a copy of no release known ([CopyLeft]).
     */
    internal fun measuredSize(key: String): Long? =
        runCatching { measured(key) }.getOrNull()?.spec?.sizeBytes?.takeIf { it > 0 }

    /**
     * [key]'s row of [target], its [file], started playing: it is Last used now, in the lists shown (not only once they
     * rank again, when it is found as the library keeps it: [lastUsedOf]). The row holding that file when [key]'s isn't in
     * the list any more (merged or keyed anew since); a copy of no release known by its [copy] key. Nothing when the play
     * began in a [profile] other than the one in use now: its own lists find it as they rank.
     */
    internal fun usedNow(
        target: SourceTarget,
        key: String,
        file: ReleaseKey? = null,
        copy: String? = null,
        profile: String = activeProfile(),
    ) {
        if (profile != activeProfile()) return
        val entry = entries[target.key] ?: return
        val row = entry.ranked.firstOrNull { it.key == key }
            ?: file?.let { f -> entry.rowOf[f.storeKey]?.let { k -> entry.ranked.firstOrNull { it.key == k } } }
            ?: copy?.let { c -> entry.rowOf[c]?.let { k -> entry.ranked.firstOrNull { it.key == k } } }
            ?: return
        if (entry.lastUsed?.key == row.key && entry.lastUsedFor == profile) return
        entry.lastUsed = row
        entry.lastUsedFor = profile
        notify(entry)
    }

    // ---- Asking ----

    private fun dwellMs(why: LookupWhy): Long = when (why) {
        LookupWhy.PAGE -> PAGE_DWELL_MS
        LookupWhy.PAGE_SOON -> SOON_DWELL_MS
        else -> 0L
    }

    private fun entryFor(target: SourceTarget): Entry {
        entries[target.key]?.let {
            enrich(it, target)
            return it
        }
        val entry = Entry(target)
        entries[target.key] = entry
        trim()
        return entry
    }

    /**
     * [target], a later look-up of [entry]'s key, may know the runtime the first didn't (Search hands over a title, its
     * details come after): a valid runtime is kept with the entry, and the answers held rank again by it, asking the
     * add-ons nothing ([rebuild]: sizes over the runtime, [SourceMerge.mergeKeyed]). Only when the runtime the list
     * ranks by changes; one without a runtime never takes away a known one.
     */
    private fun enrich(entry: Entry, target: SourceTarget) {
        val now = TitleDetails.runtimeMinutes(target.title.runtime) ?: return
        val had = TitleDetails.runtimeMinutes(entry.target.title.runtime)
        if (now == had) return
        entry.target = entry.target.copy(title = entry.target.title.copy(runtime = target.title.runtime))
        if (entry.answers.isEmpty()) return
        entry.runtimeRank = true
        rebuild(entry)
    }

    /** At most [KEEP] titles: the least recently used without listeners or requests go first. */
    private fun trim() {
        if (entries.size <= KEEP) return
        val it = entries.values.iterator()
        var over = entries.size - KEEP
        while (it.hasNext() && over > 0) {
            val e = it.next()
            if (e.subs.isEmpty() && e.calls.isEmpty()) {
                it.remove()
                over--
            }
        }
    }

    private fun ask(entry: Entry, why: LookupWhy, only: Addon?) {
        // A pick for a link checked ahead follows only the list held ([LinkPrep]): nothing is asked for it.
        if (why == LookupWhy.AHEAD) return
        expire(entry)
        var changed = false
        for (addon in Addon.entries) {
            if (only != null && addon != only) continue
            val link = links(addon)
            if (link == null) {
                if (entry.states[addon] != AddonState.NotSet) changed = true
                entry.states[addon] = AddonState.NotSet
                continue
            }
            if (entry.answers.containsKey(addon)) continue
            val state = entry.states[addon]
            if (state is AddonState.Failed || state is AddonState.Busy) continue
            entry.calls[addon]?.let { call ->
                if (!why.automatic) call.user = true
                continue
            }
            if (!budget.mayAsk(addon, why)) {
                val until = budget.busyUntil(addon)
                if (until > 0) {
                    entry.states[addon] = AddonState.Busy(elapsed() + (until - wall()))
                    changed = true
                }
                continue
            }
            if (why.automatic) {
                automaticCalls[addon]?.takeIf { it.entry !== entry && !it.user }?.let { cancelCall(it, notify = true) }
            }
            send(entry, addon, link, why)
            changed = true
        }
        if (changed) notify(entry)
    }

    private fun send(entry: Entry, addon: Addon, link: SecretUrl, why: LookupWhy) {
        val since = elapsed()
        val call = Call(entry, addon, why.automatic, why)
        entry.states[addon] = AddonState.Asking(since, since + addon.answerLimitMs)
        entry.failedAt.remove(addon)
        entry.calls[addon] = call
        if (why.automatic) automaticCalls[addon] = call
        budget.asked(addon, why)
        val deadline = Runnable {
            call.deadline = null
            if (entry.calls[addon] === call && entry.states[addon] is AddonState.Asking) {
                entry.states[addon] = AddonState.Failed("didn't answer in ${addon.answerLimitMs / 1000} s")
                entry.failedAt[addon] = elapsed()
                notify(entry)
            }
        }
        call.deadline = deadline
        main.postDelayed(deadline, addon.answerLimitMs)
        val runtime = TitleDetails.runtimeMinutes(entry.target.title.runtime)
        val episode = entry.target.episode != null
        val timeout = (addon.answerLimitMs + LATE_MS).toInt()
        io.execute {
            val result: Result<ParsedAnswer> = try {
                if (call.cancelled) throw IOException("cancelled")
                val json = http.get(link, entry.target, timeout, call.handle)
                Result.success(StreamParser.parse(addon, json, runtime, episode, entry.target.streamId))
            } catch (t: Throwable) {
                Result.failure(t)
            }
            main.post { arrived(call, result) }
        }
    }

    private fun arrived(call: Call, result: Result<ParsedAnswer>) {
        if (call.cancelled) return
        val entry = call.entry
        val addon = call.addon
        if (entry.calls[addon] === call) entry.calls.remove(addon)
        if (automaticCalls[addon] === call) automaticCalls.remove(addon)
        call.deadline?.let { main.remove(it) }
        call.deadline = null
        val now = elapsed()
        val parsed = result.getOrNull()
        noted(addon, AddonCheck.fromLookup(parsed, result.exceptionOrNull(), online()), fromList = true)
        when {
            parsed == null -> {
                val e = result.exceptionOrNull()
                if (e is StreamsHttp.Busy) {
                    busy(entry, addon)
                } else {
                    entry.states[addon] = AddonState.Failed(why(e))
                    entry.failedAt[addon] = now
                }
            }
            parsed.busy -> busy(entry, addon)
            parsed.streams.isEmpty() && parsed.notice != null -> {
                entry.states[addon] = AddonState.Failed(FailureWords.addonFailed(addon, parsed.notice).substringAfter(" · "))
                entry.failedAt[addon] = now
            }
            else -> {
                val keep = when {
                    parsed.streams.isEmpty() -> EMPTY_KEEP_MS
                    call.why == LookupWhy.NEXT_EPISODE -> NEXT_KEEP_MS
                    else -> KEEP_MS
                }
                entry.answers[addon] = Answer(parsed, now + keep)
                entry.states[addon] = AddonState.Answered(parsed.streams.size)
                entry.failedAt.remove(addon)
                entry.order.remove(addon)
                entry.order += addon
                rebuild(entry)
                return
            }
        }
        notify(entry)
    }

    private fun busy(entry: Entry, addon: Addon) {
        budget.busy(addon)
        entry.states[addon] = AddonState.Busy(elapsed() + Budget.SKIP_MS)
    }

    private fun why(e: Throwable?): String = when {
        !online() -> "no internet"
        e is SocketTimeoutException -> "didn't answer in time"
        e is UnknownHostException -> "couldn't be reached"
        e is StreamsHttp.Status -> "answered with an error (HTTP ${e.code})"
        e is IOException -> "couldn't be reached"
        else -> "answered with something unreadable"
    }

    private fun cancelCall(call: Call, notify: Boolean) {
        call.cancelled = true
        call.handle.cancel()
        call.deadline?.let { main.remove(it) }
        call.deadline = null
        val entry = call.entry
        if (entry.calls[call.addon] === call) {
            entry.calls.remove(call.addon)
            if (entry.states[call.addon] is AddonState.Asking) entry.states.remove(call.addon)
        }
        if (automaticCalls[call.addon] === call) automaticCalls.remove(call.addon)
        if (notify) notify(entry)
    }

    /** Drops answers past their time; a failure counts as final for [FAILED_FINAL_MS], a busy add-on until its time. */
    private fun expire(entry: Entry) {
        val now = elapsed()
        var dropped = false
        for (addon in Addon.entries) {
            entry.answers[addon]?.let { a ->
                if (now >= a.keepUntil) {
                    entry.answers.remove(addon)
                    entry.order.remove(addon)
                    if (entry.calls[addon] == null) entry.states.remove(addon)
                    dropped = true
                }
            }
            entry.failedAt[addon]?.let { at ->
                if (now - at >= FAILED_FINAL_MS && entry.calls[addon] == null) {
                    entry.failedAt.remove(addon)
                    entry.states.remove(addon)
                }
            }
            (entry.states[addon] as? AddonState.Busy)?.let { if (now >= it.until) entry.states.remove(addon) }
        }
        if (dropped) rebuild(entry)
    }

    /** Whether [expire] would drop or end anything of [entry] now (read only). */
    private fun runOut(entry: Entry): Boolean {
        val now = elapsed()
        return entry.answers.values.any { now >= it.keepUntil } ||
            entry.failedAt.any { (addon, at) -> now - at >= FAILED_FINAL_MS && entry.calls[addon] == null } ||
            entry.states.values.any { it is AddonState.Busy && now >= it.until }
    }

    // ---- The list ----

    /** [said]: a rank asked for by a play's figures ([rerank]), whose lookups the log says. */
    private fun rebuild(entry: Entry, said: Boolean = false) {
        val v = ++entry.version
        val from = entry.order.filterTo(EnumSet.noneOf(Addon::class.java)) { entry.answers.containsKey(it) }
        val answers = entry.order.mapNotNull { entry.answers[it]?.parsed?.streams }
        val target = entry.target
        val plan = thisTv.plan()
        val imaxAlways = runCatching { thisTv.imaxAlways() }.getOrDefault(false)
        val aimMbps = runCatching { preferredMbps() }.getOrDefault(SourceRank.PREFERRED_MBPS.toDouble())
        val preferred = runCatching { language() }.getOrDefault("en")
        val subs = runCatching { subtitles() }.getOrNull()
        val moved = moves?.takeIf { target.episode == null }?.of(target.title.id)
        val now = wall()
        work.execute {
            // Always posted, so an answer never stays "looking" (a rank that throws keeps the list it had).
            val made = runCatching {
                // The film's own language, from what's stored of it (read here, off the main thread).
                val original = runCatching { originalLanguage(target.title) }.getOrNull()
                val input = RankInput(
                    plan = plan,
                    wanted = CopyLanguage.wanted(original, preferred),
                    measured = measured,
                    runtimeMin = TitleDetails.runtimeMinutes(target.title.runtime),
                    episode = target.episode != null,
                    imaxAlways = imaxAlways,
                    subtitles = subs,
                    now = now,
                    imaxMove = moved ?: { null },
                    preferredMbps = aimMbps,
                    episodeRef = target.episode,
                )
                // The same file from two add-ons is one row: by the exact size a play here measured, too (an index-less
                // file's under this episode's own key: a season pack's other episodes measured other files). A torrent of
                // one episode file (Torrentio gave it no index) still reads what an earlier version kept of it.
                val episode = target.episode
                val singles = if (episode == null) emptySet() else answers.flatMapTo(HashSet()) { a ->
                    a.mapNotNull { p -> p.release?.takeIf { it.fileIdx == null && ReleaseKey.indexesEveryFile(p.offer.addon) } }
                }
                // A season pack's size is shared by its season's episodes, as stored of the show (read only for one).
                val count = { episode?.let { seasonEpisodes(target.title, it.season) } }
                // A copy of no release known (MediaFusion's of no info hash): under its own key ([CopyKey]).
                val copySize = { k: String -> measured(k)?.spec?.sizeBytes?.takeIf { it > 0 } }
                val merged = SourceMerge.mergeKeyed(answers, input.runtimeMin, episode != null, count, copySize) { r ->
                    (measured(r.measuredKey(episode)) ?: r.earlierKey(episode, r in singles)?.let { measured(it) })
                        ?.spec?.sizeBytes?.takeIf { it > 0 }
                }
                // Each copy's facts worked out once: its row, its place, the Best and why.
                val ranking = SourceRank.ranking(merged.sources, input)
                val ranked = ranking.sources
                if (said && episode != null) SourceLog.rankLines(ranked, episode) { measured(it) != null }.forEach(log)
                // Read here first, so the library's store is loaded off the main thread (Last used is worked out there).
                runCatching { library.lastRelease(target.title, target.episode) }
                Ranked(merged.rowOf, ranked, ranking.best, ranking.why, input.wanted, original != null)
            }.getOrNull()
            main.post {
                if (entry.version != v) return@post
                entry.runtimeRank = false
                entry.rankedFrom = from
                if (made != null) {
                    entry.rowOf = made.rowOf
                    entry.ranked = made.sources
                    entry.best = made.best
                    // On the main thread, as it is now: a copy that started while this ranked is the one kept, not the
                    // one read before it ([usedNow] doesn't wait for a rank).
                    entry.lastUsed = lastUsedOf(target, made.rowOf, made.sources)
                    entry.lastUsedFor = activeProfile()
                    entry.why = made.why
                    entry.plan = plan
                    entry.wanted = made.wanted
                    entry.originalKnown = made.originalKnown
                }
                notify(entry)
            }
        }
    }

    private fun listOf(entry: Entry): SourceList {
        val states = EnumMap<Addon, AddonState>(Addon::class.java)
        for (addon in Addon.entries) {
            val state = if (links(addon) == null) AddonState.NotSet else entry.states[addon] ?: AddonState.NotAsked
            // Answered, but its sources are still being ranked: not final yet, or another add-on's failure would make
            // the list "complete" without them (the rank's post brings the answer in).
            states[addon] = if (state is AddonState.Answered && (addon !in entry.rankedFrom || entry.runtimeRank)) {
                val now = elapsed()
                AddonState.Asking(now, now + addon.answerLimitMs)
            } else {
                state
            }
        }
        // Only the profile in use's own Last used ([forProfile]).
        val lastUsed = entry.lastUsed?.takeIf { entry.lastUsedFor == activeProfile() }
        // Ranking again by a runtime just learnt ([enrich]): the rows and Best by the old one aren't offered meanwhile.
        if (entry.runtimeRank) return SourceList(entry.target, states, emptyList(), null, lastUsed, null, entry.plan, entry.wanted)
        return SourceList(entry.target, states, entry.ranked, entry.best, lastUsed, entry.why, entry.plan, entry.wanted)
    }

    /**
     * [entry]'s Last used was worked out in another profile than the one in use (switched while its answers are kept):
     * the answers rank again, as they are, for this one ([lastUsedOf] reads its library). Until then it names none.
     */
    private fun forProfile(entry: Entry) {
        val was = entry.lastUsedFor ?: return
        if (was == activeProfile() || entry.answers.isEmpty()) return
        entry.lastUsedFor = null
        rebuild(entry)
    }

    private class Ranked(
        val rowOf: Map<String, String>,
        val sources: List<PlaybackSource>,
        val best: PlaybackSource?,
        val why: BestWhy?,
        val wanted: List<String>,
        val originalKnown: Boolean,
    )

    /**
     * The row of [ranked] holding the copy [target] last played from ([PlaybackLibrary.lastRelease]): by its release, or a
     * copy of no release known by its key (the row it joined since, too: [SourceMerge.Merged.rowOf]); null when none. A
     * copy of no release known that its add-on didn't list this time (failing, slow, another answer): the row holding
     * its file from another add-on ([CopyLeft]), the one a resume plays.
     */
    private fun lastUsedOf(target: SourceTarget, rowOf: Map<String, String>, ranked: List<PlaybackSource>): PlaybackSource? {
        val last = runCatching { library.lastRelease(target.title, target.episode) }.getOrNull() ?: return null
        last.key?.let { rowOf[it] }?.let { key -> return ranked.firstOrNull { it.key == key } }
        val bytes = CopyLeft.bytes(last, target.streamId, ::measuredSize) ?: return null
        return ranked.firstOrNull { s -> s.offers.any { CopyLeft.sameFile(last, s, it, bytes) } }
    }

    private fun notify(entry: Entry) {
        if (entry.subs.isEmpty()) return
        val list = listOf(entry)
        for (sub in entry.subs.toList()) if (!sub.cancelled) sub.onList(list)
    }

    companion object {
        const val PAGE_DWELL_MS = 1_500L
        const val SOON_DWELL_MS = 500L
        /** A request may run this long past its add-on's limit, so a late answer joins Sources and Next source. */
        const val LATE_MS = 20_000L
        const val KEEP_MS = 10 * 60_000L
        const val EMPTY_KEEP_MS = 60_000L
        /** The next episode's list: until it starts, or about 15 minutes after this one ends. */
        const val NEXT_KEEP_MS = 20 * 60_000L
        /** A failed add-on counts as answered (the waiting rule) for this long, then is asked again. */
        const val FAILED_FINAL_MS = 2 * 60_000L
        const val KEEP = 6

        /** The app's engine: the add-on vault, This TV, the library, its own threads; dropped on a network change. */
        fun create(app: Context): DefaultSourcesRepository {
            val handler = Handler(Looper.getMainLooper())
            val loop = object : MainLoop {
                override fun post(r: Runnable) {
                    handler.post(r)
                }

                override fun postDelayed(r: Runnable, delayMs: Long) {
                    handler.postDelayed(r, delayMs)
                }

                override fun remove(r: Runnable) = handler.removeCallbacks(r)
            }
            val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val online = { isOnline(connectivity) }
            val quality = app.getSharedPreferences("quality_seen", Context.MODE_PRIVATE)
            val budgetPrefs = app.getSharedPreferences("fireplayer_sources", Context.MODE_PRIVATE)
            var engine: DefaultSourcesRepository? = null
            val vault = AddonVault.of(app).also { it.changed = { engine?.forget() } }
            val checks = AddonChecks(
                records = Settings.records(app),
                links = vault::link,
                manifest = AddonChecks.URL_MANIFEST,
                streams = StreamsHttp.URL_STREAMS,
                background = AddonChecks.THREAD,
                main = loop,
                wall = System::currentTimeMillis,
                online = online,
            )
            val vod = VodRepositories.repository(app)
            // Merging and ranking's thread; This TV's own checks read the TV on it too (a few calls, now and then).
            val work = Executors.newSingleThreadExecutor(VodRepositories.threads("FirePlayerSourcesRank", Process.THREAD_PRIORITY_BACKGROUND))
            val tv = ThisTvReader(app, app.getSharedPreferences(ThisTvReader.FILE, Context.MODE_PRIVATE), System::currentTimeMillis,
                Settings.of(app), loop = loop, background = work, elapsed = SystemClock::elapsedRealtime)
            val viewer = Prefs(app)
            val made = DefaultSourcesRepository(
                addons = vault,
                links = vault::link,
                thisTv = tv,
                // The profile in use's library, whichever it is at the time of each call (Continue cards, title pages).
                library = ActiveRecordedLibrary(vod),
                http = StreamsHttp.URL_STREAMS,
                linkCheck = LinkCheck(LinkCheck.URL_HOP, online, SystemClock::elapsedRealtime),
                budget = Budget(object : Budget.Store {
                    override fun read(): String? = budgetPrefs.getString("budget", null)
                    override fun write(text: String) = budgetPrefs.edit().putString("budget", text).apply()
                }, System::currentTimeMillis),
                measured = { key ->
                    val spec = quality.getString(key, null)?.let { MediaSpec.decode(it) }
                    val health = CopyHealth.decode(quality.getString("h|$key", null))
                    // When it last played here: "✓ played" in Sources.
                    val at = spec?.playedAt?.takeIf { it > 0 } ?: health?.at?.takeIf { it > 0 }
                    if (spec == null && health == null) null else Measured(spec, health, at)
                },
                // The sound FirePlayer is set to (Settings › Playback), after the film's own language.
                language = { viewer.audioLanguage.ifEmpty { Locale.getDefault().language.ifEmpty { "en" } } },
                originalLanguage = { title -> vod.originalLanguage(title) },
                seasonEpisodes = { title, season -> vod.seasonEpisodes(title, season) },
                subtitles = { viewer.subtitleLanguage.ifEmpty { null } },
                moves = ImaxMoves(Settings.records(app)) { SettingsWriter.shared.flush(it) },
                main = loop,
                io = Executors.newFixedThreadPool(3, VodRepositories.threads("FirePlayerSources", Process.THREAD_PRIORITY_BACKGROUND)),
                work = work,
                elapsed = SystemClock::elapsedRealtime,
                wall = System::currentTimeMillis,
                online = online,
                preferredMbps = { viewer.preferredMbps.toDouble() },
                checks = checks,
                filmPlays = { FilmRoom.film != null },
                activeProfile = { vod.profile },
                profileLibrary = { id -> RecordedLibrary(vod.libraryOf(id)) },
            )
            engine = made
            // A new plan for this TV (Settings › This TV): the lists kept in memory rank again; and as a title's own
            // language becomes known.
            tv.onChanged = { loop.post { made.rerank() } }
            // The TV is followed from now on (its display, its sound route, the app coming back to the front), so
            // a TV changed while the app ran, or while it wasn't running, is found without Check again.
            handler.post { tv.follow(TvWatch.of(app), work) }
            vod.setOnOriginalLanguage { made.languageLearnt() }
            watchNetwork(connectivity, loop) { made.forget() }
            return made
        }

        @Suppress("DEPRECATION")
        @SuppressLint("MissingPermission")
        private fun isOnline(cm: ConnectivityManager?): Boolean {
            cm ?: return true
            return runCatching { cm.activeNetworkInfo?.isConnected == true }.getOrDefault(true)
        }

        /** Links are tied to the connection that fetched them (ElfHosted; Torrentio passes the IP on): drop all on a change. */
        @SuppressLint("MissingPermission")
        private fun watchNetwork(cm: ConnectivityManager?, loop: MainLoop, onChange: () -> Unit) {
            cm ?: return
            val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            var current: Network? = null
            runCatching {
                cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        loop.post {
                            val before = current
                            current = network
                            if (before != null && before != network) onChange()
                        }
                    }

                    override fun onLost(network: Network) {
                        loop.post { if (current == network) onChange() }
                    }
                })
            }
        }
    }
}

/**
 * What the pages read of the copies last played (Continue cards, title pages): the library of the profile in use at the
 * time of each call ([app.fireplayer.vod.data.DefaultVodRepository.library]). A play records through the library of the
 * profile it began in instead ([DefaultSourcesRepository.libraryFor]).
 */
internal class ActiveRecordedLibrary(private val vod: app.fireplayer.vod.data.DefaultVodRepository) : PlaybackLibrary {
    /** The recorder of the library last asked for, kept while that library is the one in use. */
    @Volatile private var last: Pair<app.fireplayer.vod.data.VodLibrary, RecordedLibrary>? = null

    private fun now(): RecordedLibrary {
        val lib = vod.library
        last?.takeIf { it.first === lib }?.let { return it.second }
        return RecordedLibrary(lib).also { last = lib to it }
    }

    override fun lastRelease(title: app.fireplayer.vod.Title, episode: app.fireplayer.vod.EpisodeRef?) = now().lastRelease(title, episode)

    override fun recordRelease(title: app.fireplayer.vod.Title, episode: app.fireplayer.vod.EpisodeRef?, release: app.fireplayer.vod.LastRelease) =
        now().recordRelease(title, episode, release)

    override fun forgetReleases(title: app.fireplayer.vod.Title) = now().forgetReleases(title)

    override fun forgetRelease(title: app.fireplayer.vod.Title, episode: app.fireplayer.vod.EpisodeRef?) = now().forgetRelease(title, episode)

    override fun recordPlayback(
        title: app.fireplayer.vod.Title, episode: app.fireplayer.vod.EpisodeRef?, positionMs: Long, durationMs: Long,
        creditsAtMs: Long?, sceneAtMs: Long?,
    ) = now().recordPlayback(title, episode, positionMs, durationMs, creditsAtMs, sceneAtMs)
}
