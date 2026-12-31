package app.fireplayer.live.stalker

import android.os.SystemClock
import app.fireplayer.live.Channel
import app.fireplayer.live.ParsedPlaylist
import app.fireplayer.live.Playlist
import app.fireplayer.live.SyncPlan
import app.fireplayer.live.stalker.StalkerProtocol.Kind
import java.io.Reader
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/**
 * The update's portal steps, for [app.fireplayer.live.LiveSync]: the channel list (groups, then every channel at once,
 * or a page at a time where the portal can't), the stream format when the playlist leaves it to the app, the guide's
 * stream, and the plain words for what went wrong. Blocks: the update thread only.
 *
 * Nothing here logs; what it returns for the playlist's status is fixed text, plus the portal's own reason for a
 * refused device, redacted ([StalkerProtocol.redact]).
 */
object StalkerSync {

    /**
     * What reading a portal's lists gave: [parsed] its groups and channels, or null when an answer failed or was
     * garbled ([why], when known), never "no channels". [bytes] read from the all-at-once list (0 when paged), the time
     * until its answer started ([listMs]) and reading it, or the pages ([readMs]). [missingOf]: how many channels the
     * portal counts when its pages broke off before that ([StalkerParser.Paging.cutShort]); 0 when the list is whole.
     */
    class Listing(
        val parsed: ParsedPlaylist?, val why: Throwable?, val bytes: Long, val listMs: Long, val readMs: Long, val missingOf: Int = 0,
    ) {
        override fun toString() = "Listing(${parsed?.channels?.size})"
    }

    /** The playlist's stream format as the channel rules take it: "ts" and "m3u8" force one, anything else is "auto". */
    fun outputOf(p: Playlist): String = if (p.output == "ts" || p.output == "m3u8") p.output else "auto"

    /**
     * Groups (`itv.get_genres`), then every channel (`itv.get_all_channels`, streamed); where that answers nothing
     * usable, the channels a page at a time (`itv.get_ordered_list`). Both lists or nothing. [check] runs at each
     * safe point (a [SyncPlan.PutOff] from it goes on, as does a cancel); a refused sign-in on the way ends the
     * listing at once (asking page after page would only be refused again).
     */
    fun channels(
        s: StalkerSession,
        p: Playlist,
        check: (() -> Unit)?,
        make: ((Reader) -> JsonIn)? = null,
        now: () -> Long = { SystemClock.elapsedRealtime() },
    ): Listing {
        val t0 = now()
        var t1 = t0
        var bytes = 0L
        try {
            val genres = s.genres(check)
            val base = s.base ?: return Listing(null, null, 0, now() - t0, 0)
            val rules = StalkerParser.ChannelRules(p.id, base, genres.mapTo(HashSet()) { it.id }, outputOf(p))
            var why: Throwable? = null
            // Every channel at once; null when the portal doesn't list them that way (js false, an error, garbled).
            val all: List<Channel>? = try {
                val stream = s.allChannels(check)
                t1 = now()
                try {
                    if (make != null) stream.read(make) { StalkerParser.channels(it, rules) }
                    else stream.read { StalkerParser.channels(it, rules) }
                } finally {
                    bytes = stream.bytes
                }
            } catch (e: Exception) {
                if (ends(e)) throw e
                why = e
                null
            }
            if (t1 == t0) t1 = now()
            if (!all.isNullOrEmpty()) return Listing(ParsedPlaylist(genres, all), null, bytes, t1 - t0, now() - t1)
            // A page at a time.
            val paged = try {
                pages(s, rules, check)
            } catch (e: Exception) {
                if (ends(e)) throw e
                return Listing(null, e, bytes, t1 - t0, now() - t1)
            }
            val channels = paged?.channels?.list ?: all ?: return Listing(null, why, bytes, t1 - t0, now() - t1)
            val missingOf = if (paged?.cutShort == true) paged.total else 0
            return Listing(ParsedPlaylist(genres, channels), null, bytes, t1 - t0, now() - t1, missingOf)
        } catch (e: SyncPlan.PutOff) {
            throw e
        } catch (e: PortalCancelled) {
            throw e
        } catch (e: Exception) {
            return Listing(null, e, bytes, t1 - t0, now() - t1)
        }
    }

    /**
     * Every page of `itv.get_ordered_list` into channels ([StalkerParser.Paging] says when to stop); null when the
     * portal has no such list. A failed or garbled page is asked once more, then fails the whole listing (throws). One
     * that comes back empty long before the portal's own count is asked for again too ([EMPTY_RETRY_MS]: a portal can
     * tire of a long listing); still empty, the list is cut short and says so ([Listing.missingOf]).
     */
    internal fun pages(s: StalkerSession, rules: StalkerParser.ChannelRules, check: (() -> Unit)?): StalkerParser.Paging? {
        val paging = StalkerParser.Paging(rules)
        var n = 1
        var answered = false
        var empty = 0
        while (true) {
            check?.invoke()
            val page = page(s, n, check)
            if (page != null) answered = true
            if (paging.accept(page)) {
                n++
                empty = 0
            } else {
                if (!paging.emptyEarly || empty == EMPTY_RETRY_MS.size) break
                s.pause(EMPTY_RETRY_MS[empty++])
            }
        }
        return if (answered) paging else null
    }

    /**
     * Page [n]: null when the portal says there is no list (`js` false: none at all, or past the end). A failed page
     * is asked again after [PAGE_RETRY_MS] (a portal that throttles a burst of pages gets a breath).
     */
    private fun page(s: StalkerSession, n: Int, check: (() -> Unit)?): StalkerParser.Page? {
        var last: Exception? = null
        repeat(2) { attempt ->
            if (attempt > 0) s.pause(PAGE_RETRY_MS)
            try {
                val ans = s.orderedPage(n, check)
                when (ans.kind) {
                    Kind.OK -> StalkerParser.page(ans.root)?.let { return it }
                    Kind.UNSUPPORTED -> return null
                    else -> Unit
                }
                last = StalkerFailure(Outcome.PortalError(ans.error ?: "not_json"))
            } catch (e: Exception) {
                if (ends(e)) throw e
                last = e
            }
        }
        throw last!!
    }

    /** The wait before a failed page is asked again. */
    const val PAGE_RETRY_MS = 1_000L

    /** The waits before a page that came back empty before its time is asked again. */
    val EMPTY_RETRY_MS = longArrayOf(PAGE_RETRY_MS, 5_000L)

    /**
     * Failures that end the listing at once, no other way tried: a stop or a cancel, a refused device or sign-in, the
     * portal's host not there at all.
     */
    private fun ends(e: Exception): Boolean = e is SyncPlan.PutOff || e is PortalCancelled ||
        e is UnknownHostException || e is ConnectException || e is NoRouteToHostException ||
        (e is StalkerFailure && signInOutcome(e.outcome))

    private fun signInOutcome(o: Outcome): Boolean = o === Outcome.NoEndpoint || o === Outcome.LoginNeeded ||
        o === Outcome.LoginRejected || o === Outcome.AuthRejected || o is Outcome.Blocked

    /**
     * The stream format of channels that get a fresh link at every open and whose command doesn't show one, when the
     * playlist leaves the format to the app ([output] "auto"): a link is asked for (each by [deadline], on the
     * session's clock) and its address read, no stream opened; `.m3u8` (or `extension=m3u8`) makes them HLS, any
     * other address TS. A channel the portal gives no link for (dead, `limit`) is passed over for the next, up to
     * [FORMAT_SAMPLES]; a portal that is slow, unreachable or refuses the sign-in isn't asked again. With no link at
     * all the format is unknown, never "TS": each channel keeps the format it was stored with ([previous]: the
     * playlist's stored channel addresses, read only then), a new one takes the format most stored channels of its
     * kind have, and only a portal with none stored falls back to TS. Returns [channels] with those placeholders rewritten.
     */
    fun autoFormat(
        s: StalkerSession,
        output: String,
        channels: List<Channel>,
        deadline: () -> Long,
        previous: () -> Collection<String> = { emptyList() },
    ): List<Channel> {
        if (output == "ts" || output == "m3u8") return channels
        val samples = ArrayList<StalkerProtocol.Placeholder>(FORMAT_SAMPLES)
        val seen = HashSet<String>()
        for (c in channels) {
            val ph = StalkerProtocol.Placeholder.parse(c.url) ?: continue
            if (ph.needsLink && StalkerProtocol.formatHint(ph.cmd) == null && seen.add(ph.cmd)) {
                samples += ph
                if (samples.size == FORMAT_SAMPLES) break
            }
        }
        if (samples.isEmpty()) return channels
        var found: String? = null
        for (sample in samples) {
            found = try {
                if (StalkerProtocol.formatHint(s.link(sample.cmd, deadline())) == "m3u8") "m3u8" else "ts"
            } catch (e: PortalCancelled) {
                throw e
            } catch (e: StalkerFailure) {
                // No link for this channel: another may have one. Anything else is the portal's, not the channel's.
                if (e.outcome is Outcome.Refused || e.outcome is Outcome.PortalError) null else break
            } catch (e: Exception) {
                break
            }
            if (found != null) break
        }
        val stored: Map<String, String> = if (found == null) storedFormats(previous()) else emptyMap()
        val usual = found ?: stored.values.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "ts"
        return channels.map { c ->
            val ph = StalkerProtocol.Placeholder.parse(c.url)
            if (ph == null || !ph.needsLink || StalkerProtocol.formatHint(ph.cmd) != null) return@map c
            val ext = found ?: stored[ph.channelId] ?: usual
            if (ph.ext == ext) c else c.copy(url = ph.copy(ext = ext).encode())
        }
    }

    /** Channel id → stored format, of the stored placeholders ([urls]) whose format came from a link. */
    internal fun storedFormats(urls: Collection<String>): Map<String, String> {
        val out = HashMap<String, String>()
        for (u in urls) {
            val ph = StalkerProtocol.Placeholder.parse(u) ?: continue
            if (ph.needsLink && StalkerProtocol.formatHint(ph.cmd) == null) out[ph.channelId] = ph.ext
        }
        return out
    }

    /** Channels asked for a link at most, to learn the stream format. */
    const val FORMAT_SAMPLES = 3

    /** The portal's guide (`itv.get_epg_info`, 24 hours ahead), open for streaming; [check] at every read. */
    fun epg(s: StalkerSession, check: (() -> Unit)?): PortalStream = s.epg(check)

    // ---- Plain words for the playlist's status --------------------------------------------------------------------

    /** Why the sign-in (or any step) failed, for the playlist's status: the portal's refusals, else the network's. */
    fun failureText(t: Throwable?): String {
        val o = (t as? StalkerFailure)?.outcome ?: return "Couldn't update: ${SyncPlan.describe(t)}"
        return signInText(o) ?: "Couldn't update: the portal's answer couldn't be read"
    }

    /** Why the channel list couldn't be read: a refused sign-in on the way in its own words. */
    fun listFailureText(t: Throwable?): String {
        val o = (t as? StalkerFailure)?.outcome
        if (o != null) return signInText(o) ?: "Couldn't load the channel list"
        return if (t != null) "Couldn't load the channel list: ${SyncPlan.describe(t)}" else "Couldn't load the channel list"
    }

    /** Why the portal's guide couldn't be read. */
    fun epgFailureText(t: Throwable?): String {
        if (t is SyncPlan.Empty) return NO_GUIDE
        val o = (t as? StalkerFailure)?.outcome ?: return "Couldn't update: ${SyncPlan.describe(t)}"
        return signInText(o) ?: NO_GUIDE
    }

    /** What an empty portal guide says. */
    const val NO_GUIDE = "The portal has no TV guide: add an XMLTV link under Own EPG"

    private fun signInText(o: Outcome): String? = when (o) {
        Outcome.NoEndpoint -> "Couldn't find a portal at that address"
        Outcome.LoginNeeded -> "This portal asks for a login: add it under Sign-in"
        Outcome.LoginRejected -> "Couldn't sign in: check the login and password"
        Outcome.AuthRejected -> "Signed out by the portal: this MAC address may be in use on another device"
        is Outcome.Blocked ->
            if (o.message.isBlank()) "The portal refused this device: check the MAC address with your provider"
            else "The portal refused this device: ${o.message}"
        else -> null
    }

    /** What to log for a failure: the outcome's fixed name, or the exception's class name. Never its message. */
    fun logWord(t: Throwable?): String = when (t) {
        null -> "none"
        is StalkerFailure -> t.outcome.name
        else -> t.javaClass.simpleName
    }
}
