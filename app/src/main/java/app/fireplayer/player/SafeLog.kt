package app.fireplayer.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

/**
 * What a failure may put in the log. An exception's message can carry what must never be logged: "failed to connect to
 * <provider>/<its IP> (port 8080) from /<the TV's IP>", a link with a login or an API key in it. So only the kinds of
 * the exception and its causes go in ([kinds]), and text from elsewhere (Media3's own lines) has its links and IP
 * addresses masked ([scrub]). An IPTV server is named by the order it was first seen in ([label]), never by its address.
 */
object SafeLog {

    private const val MAX_CAUSES = 4
    private const val MAX_STEPS = 16
    private val LINK = Regex("""[A-Za-z][A-Za-z0-9+.-]*://\S+""")
    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b""")

    /** "ConnectException", or "HttpDataSourceException < ConnectException" with its causes: class names only. */
    fun kinds(t: Throwable?): String {
        if (t == null) return "none"
        val names = ArrayList<String>(MAX_CAUSES)
        var c: Throwable? = t
        var steps = 0
        while (c != null && names.size < MAX_CAUSES && steps++ < MAX_STEPS) {
            val name = c.javaClass.simpleName.ifEmpty { "Throwable" }
            if (names.lastOrNull() != name) names += name
            c = c.cause?.takeIf { it !== c }
        }
        return names.joinToString(" < ")
    }

    /** [text] with its links and IP addresses masked. */
    fun scrub(text: String): String = text.replace(LINK, "<link>").replace(IPV4, "<ip>")

    /** A log line: [message] scrubbed, then the failure's kinds when there is one. */
    fun line(message: String, t: Throwable?): String =
        scrub(message) + if (t != null) " (${kinds(t)})" else ""

    private val servers = LinkedHashMap<String, Int>()

    /** "provider 1", "provider 2"…: [server] by the order it was first seen in while the app runs. */
    @Synchronized
    fun label(server: String): String = "provider " + servers.getOrPut(server) { servers.size + 1 }

    @Volatile private var installed = false

    /** Media3's own lines go through [line] from now on (its usual logger prints whole causes, addresses and all). */
    @OptIn(UnstableApi::class)
    fun installForMedia3() {
        if (installed) return
        installed = true
        androidx.media3.common.util.Log.setLogger(object : androidx.media3.common.util.Log.Logger {
            override fun d(tag: String, message: String, throwable: Throwable?) { android.util.Log.d(tag, line(message, throwable)) }
            override fun i(tag: String, message: String, throwable: Throwable?) { android.util.Log.i(tag, line(message, throwable)) }
            override fun w(tag: String, message: String, throwable: Throwable?) { android.util.Log.w(tag, line(message, throwable)) }
            override fun e(tag: String, message: String, throwable: Throwable?) { android.util.Log.e(tag, line(message, throwable)) }
        })
    }
}
