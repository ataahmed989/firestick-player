package app.fireplayer.playback

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * The live player's network source, with a plain live stream picked up where its provider ends it, or where a
 * connection that was flowing fails ([LiveRejoin]).
 * Only Media3's progressive loader reading a whole stream of unknown length takes part (its requests alone carry
 * [DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN]); an HLS or DASH playlist or piece, and anything of known length, goes
 * to [upstream] untouched. Used on the loading thread only.
 */
@OptIn(UnstableApi::class)
class LiveRejoinDataSource private constructor(private val upstream: DataSource, ahead: () -> Long) : DataSource {

    private var spec: DataSpec? = null

    private val rejoin = LiveRejoin(
        feed = object : LiveRejoin.Feed {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = upstream.read(buffer, offset, length)

            override fun reopen() {
                val s = spec ?: throw IOException("closed")
                upstream.close()
                try {
                    upstream.open(s)
                } catch (e: HttpDataSource.InvalidResponseCodeException) {
                    throw LiveRejoin.Refused(e.responseCode)
                }
            }
        },
        say = { Log.i(TAG, it) },
        now = SystemClock::elapsedRealtime,
        ahead = ahead,
    )

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        val length = upstream.open(dataSpec)
        rejoin.opened(
            LiveRejoin.mayPickUp(
                dataSpec.position, dataSpec.length, length, dataSpec.isFlagSet(DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN),
            ),
        )
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = rejoin.read(buffer, offset, length)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        spec = null
        rejoin.closed()
        upstream.close()
    }

    /** [ahead]: how much the player has loaded ahead now, in ms (on the elapsedRealtime clock; 0 when not known). */
    class Factory(private val upstream: DataSource.Factory, private val ahead: () -> Long = { 0L }) : DataSource.Factory {
        override fun createDataSource(): DataSource = LiveRejoinDataSource(upstream.createDataSource(), ahead)
    }

    private companion object {
        const val TAG = "FirePlayerLive"
    }
}
