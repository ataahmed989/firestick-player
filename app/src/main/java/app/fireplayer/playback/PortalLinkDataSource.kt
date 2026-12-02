package app.fireplayer.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.fireplayer.live.stalker.PortalLinks
import app.fireplayer.live.stalker.StalkerFailure
import app.fireplayer.live.stalker.StalkerPortals
import app.fireplayer.live.stalker.StalkerProtocol
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/**
 * A portal failure as the player sees it: only a class name or a machine word, no cause and no stack trace, so
 * Media3's "Playback error" log can't carry a portal address, a MAC, a key or a link.
 */
class PortalIOException(kind: String) : IOException(kind) {
    override fun fillInStackTrace(): Throwable = this
}

/**
 * The live player's network source, with Stalker portal channels added (§5 of docs/stalker/BUILD-SPEC.md).
 *
 * Every request that isn't a portal's goes to [plain], the existing HTTP source, untouched: all of M3U and Xtream.
 * A channel's `stalker://` placeholder is opened here, on Media3's loader thread (never the main or playback thread):
 * a fresh link from the portal at every open (starts, reconnects, Media3's own retries, Multiview pictures), then the
 * stream with a MAG box's agent. Live HLS reloads of a portal playlist, and its segments, are recognised through
 * [PortalLinks]. What a portal stream throws is replaced by an exception that names nothing (§5.3); a portal refusal
 * is an HTTP status the player's refusal rules already read.
 */
@OptIn(UnstableApi::class)
class PortalLinkDataSource private constructor(
    private val plain: DataSource,
    private val magFactory: DataSource.Factory,
    private val portals: StalkerPortals,
    /** Whether http(s) requests may be portal stream requests (false: every one goes to [plain]). */
    private val portalRoutes: Boolean,
) : DataSource {

    /**
     * Made from the live player's HTTP source factory; the MAG source is made only when a portal stream opens.
     * [portalRoutes] is false for a player built with a playlist's own headers (an M3U's User-Agent, Referer...):
     * a portal channel never plays there (its Source has no headers, and a player is reused only across equal
     * headers), so every http(s) request of it goes to the plain source with those headers, whatever played before.
     */
    class Factory(
        context: Context,
        private val http: DefaultHttpDataSource.Factory,
        private val portalRoutes: Boolean = true,
    ) : DataSource.Factory {
        init {
            StalkerPortals.init(context)
        }

        override fun createDataSource(): DataSource =
            PortalLinkDataSource(http.createDataSource(), MAG, StalkerPortals, portalRoutes)

        companion object {
            /** A MAG box's player: same timeouts and redirects as the live HTTP source. */
            private val MAG: DataSource.Factory = DefaultHttpDataSource.Factory()
                .setUserAgent(StalkerProtocol.USER_AGENT)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(10_000)
        }
    }

    private var mag: DataSource? = null
    private val listeners = ArrayList<TransferListener>(2)

    /** The delegate serving the open load (null before open). */
    private var active: DataSource? = null
    /** The playlist whose keep-alive note this open holds (balanced at [close]). */
    private var noted: String? = null
    private var openLength = 0L

    private fun mag(): DataSource = mag ?: magFactory.createDataSource().also { m ->
        for (l in listeners) m.addTransferListener(l)
        mag = m
    }

    override fun addTransferListener(transferListener: TransferListener) {
        plain.addTransferListener(transferListener)
        listeners += transferListener
        mag?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        val links = portals.links
        if (!StalkerProtocol.SCHEME.equals(uri.scheme, ignoreCase = true)) {
            val route = if (portalRoutes) links.route(uri.toString()) else PortalLinks.Route.Plain
            if (route === PortalLinks.Route.Plain) {
                active = plain
                return plain.open(dataSpec)
            }
            val m = mag()
            active = m
            return sanitized {
                val opened = when (route) {
                    is PortalLinks.Route.Reload -> links.openReload(route.link, portals, opener(m, dataSpec))
                    is PortalLinks.Route.Host -> links.openHost(uri.toString(), route.playlistId, portals, opener(m, dataSpec))
                    PortalLinks.Route.Plain -> throw IllegalStateException("plain")
                }
                noted = opened.noted
                openLength
            }
        }
        val m = mag()
        active = m
        return sanitized {
            val placeholder = StalkerProtocol.Placeholder.parse(uri.toString())
                ?: throw HttpDataSource.InvalidResponseCodeException(404, null, null, emptyMap(), SANITIZED, ByteArray(0))
            val opened = links.openPlaceholder(placeholder, portals, opener(m, dataSpec))
            noted = opened.noted
            openLength
        }
    }

    /** Opens [m] at an address in place of [spec]'s (same position, length and headers). */
    private fun opener(m: DataSource, spec: DataSpec) = object : PortalLinks.Opener {
        override fun open(uri: String): String {
            m.close()
            val s = if (uri == spec.uri.toString()) spec else spec.withUri(Uri.parse(uri))
            openLength = m.open(s)
            return m.uri?.toString() ?: uri
        }

        override fun codeOf(e: IOException): Int = (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val a = active ?: throw IllegalStateException("not open")
        if (a === plain) return plain.read(buffer, offset, length)
        return sanitized { a.read(buffer, offset, length) }
    }

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        val a = active
        val id = noted
        active = null
        noted = null
        try {
            if (a === plain) a.close() else if (a != null) sanitized { a.close() }
        } finally {
            if (id != null) portals.noteClose(id)
        }
    }

    /**
     * Runs a portal stream's [block], replacing whatever it throws with an exception that names nothing (§5.3): a
     * refusal keeps only its HTTP status; any other failure only its class name, its error code and its kind. A
     * cancel stays a cancel.
     */
    private inline fun <T> sanitized(block: () -> T): T {
        try {
            return block()
        } catch (e: SocketTimeoutException) {
            throw HttpDataSource.HttpDataSourceException(
                PortalIOException(e.javaClass.simpleName), SANITIZED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: StalkerFailure) {
            throw when (val f = PortalLinks.outcomeOf(e.outcome)) {
                is PortalLinks.Failure.Refusal -> {
                    val code = f.code
                    Log.i(TAG, "Live: portal refused a link ($code)")
                    refusal(code)
                }
                is PortalLinks.Failure.Network -> {
                    val kind = f.kind
                    Log.i(TAG, "Live: portal unreachable ($kind)")
                    HttpDataSource.HttpDataSourceException(
                        PortalIOException(kind), SANITIZED,
                        if (f.timeout) PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                        else PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        HttpDataSource.HttpDataSourceException.TYPE_OPEN,
                    )
                }
            }
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            throw refusal(e.responseCode)
        } catch (e: HttpDataSource.HttpDataSourceException) {
            val cause = e.cause
            if (cause is InterruptedIOException && cause !is SocketTimeoutException) throw cause
            throw HttpDataSource.HttpDataSourceException(
                PortalIOException((cause ?: e).javaClass.simpleName), SANITIZED, e.reason, e.type,
            )
        } catch (e: IOException) {
            throw unspecified(e)
        } catch (e: RuntimeException) {
            throw unspecified(e)
        }
    }

    private fun unspecified(e: Exception) = HttpDataSource.HttpDataSourceException(
        PortalIOException(e.javaClass.simpleName), SANITIZED,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSource.HttpDataSourceException.TYPE_OPEN,
    )

    companion object {
        private const val TAG = "FirePlayerLive"

        /** What a portal failure says it was opening: nothing that names the portal, the channel or a link. */
        private val SANITIZED: DataSpec by lazy { DataSpec(Uri.parse("stalker://portal")) }

        /** A portal refusal as an HTTP status (only "Response code: N"; no message, headers, body or address). */
        fun refusal(code: Int): HttpDataSource.InvalidResponseCodeException =
            HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), SANITIZED, ByteArray(0))
    }
}
