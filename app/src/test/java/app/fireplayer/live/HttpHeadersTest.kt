package app.fireplayer.live

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPOutputStream

/**
 * The optional headers and timeouts on [Http]: M3U and Xtream requests must stay exactly as they were. A tiny
 * loopback server records what arrives (the JDK's com.sun HttpServer isn't on the Android unit-test classpath).
 */
class HttpHeadersTest {
    /** Request headers by lower-case name. */
    private class Headers(val map: Map<String, String>) {
        fun getFirst(k: String): String? = map[k.lowercase()]
        fun containsKey(k: String) = k.lowercase() in map
        val keys get() = map.keys
    }

    private class Reply(val code: Int, val headers: List<Pair<String, String>> = emptyList(), val body: ByteArray = ByteArray(0))

    private lateinit var server: ServerSocket
    private val seen = ConcurrentHashMap<String, Headers>()
    private var port = 0
    @Volatile private var running = true

    private fun gz(s: String): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(s.toByteArray()) } }.toByteArray()

    private fun reply(path: String): Reply = when (path) {
        "/cross" -> Reply(302, listOf("Location" to "http://localhost:$port/landed"))
        "/same" -> Reply(302, listOf("Location" to "/landed-same"))
        "/gz" -> Reply(200, listOf("Content-Encoding" to "gzip"), gz("hello gzip"))
        "/gzfile" -> Reply(200, emptyList(), gz("hello file"))
        "/missing" -> Reply(404)
        else -> Reply(200, emptyList(), "ok $path".toByteArray())
    }

    private fun serve(s: Socket) = s.use {
        val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val requestLine = input.readLine() ?: return
        val path = requestLine.split(' ')[1].substringBefore('?')
        val h = LinkedHashMap<String, String>()
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            h.putIfAbsent(line.substringBefore(':').trim().lowercase(), line.substringAfter(':').trim())
        }
        seen[path] = Headers(h)
        val r = reply(path)
        val out = s.getOutputStream()
        val head = StringBuilder("HTTP/1.1 ${r.code} X\r\n")
        for ((k, v) in r.headers) head.append("$k: $v\r\n")
        head.append("Content-Length: ${r.body.size}\r\nConnection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        out.write(r.body)
        out.flush()
    }

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        port = server.localPort
        Thread {
            while (running) {
                val s = try { server.accept() } catch (e: Exception) { break }
                Thread { runCatching { serve(s) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() {
        running = false
        server.close()
    }

    private fun url(path: String) = "http://127.0.0.1:$port$path"

    @Test fun `defaults send exactly what M3U and Xtream always sent`() {
        val (conn, input) = Http.open(url("/plain"))
        input.use { it.readBytes() }
        assertEquals(10_000, conn.connectTimeout)
        assertEquals(30_000, conn.readTimeout)
        assertTrue(conn.instanceFollowRedirects)
        conn.disconnect()
        val h = seen.getValue("/plain")
        assertEquals("FirePlayer/2.0 (Linux; Android)", h.getFirst("User-Agent"))
        assertEquals("gzip", h.getFirst("Accept-Encoding"))
        for (k in listOf("Cookie", "Authorization", "Referer", "X-User-Agent", "SN")) assertFalse(k, h.containsKey(k))
        val ours = h.keys.map { it.lowercase() }.toSet() - setOf("host", "accept", "connection")
        assertEquals(setOf("user-agent", "accept-encoding"), ours)
    }

    @Test fun `text and lines with defaults are unchanged`() {
        assertEquals("ok /t", Http.text(url("/t"), 1_000))
        assertEquals(listOf("ok /l"), Http.lines(url("/l"), 1_000) { it.toList() })
        assertEquals("FirePlayer/2.0 (Linux; Android)", seen.getValue("/l").getFirst("User-Agent"))
        assertFalse(seen.getValue("/t").containsKey("Cookie"))
    }

    @Test fun `extra headers and timeouts are sent`() {
        val (conn, input) = Http.open(url("/extra"), mapOf("User-Agent" to "MAG200", "Cookie" to "mac=1", "Authorization" to "Bearer x", "X-User-Agent" to "Model"), 4_000, 5_000)
        input.close()
        assertEquals(4_000, conn.connectTimeout)
        assertEquals(5_000, conn.readTimeout)
        conn.disconnect()
        val h = seen.getValue("/extra")
        assertEquals("MAG200", h.getFirst("User-Agent"))
        assertEquals("mac=1", h.getFirst("Cookie"))
        assertEquals("Bearer x", h.getFirst("Authorization"))
        assertEquals("Model", h.getFirst("X-User-Agent"))
        assertEquals("gzip", h.getFirst("Accept-Encoding"))
    }

    @Test fun `a cross-host redirect drops the cookie and the bearer`() {
        val text = Http.text(url("/cross"), 1_000, headers = mapOf("Cookie" to "mac=1", "Authorization" to "Bearer x", "SN" to "SERIAL1", "X-User-Agent" to "Model"))
        assertEquals("ok /landed", text)
        val h = seen.getValue("/landed")
        assertNull(h.getFirst("Cookie"))
        assertNull(h.getFirst("Authorization"))
        assertNull("the serial number is a credential too", h.getFirst("SN"))
        assertEquals("Model", h.getFirst("X-User-Agent"))
    }

    @Test fun `a same-host redirect keeps them`() {
        assertEquals("ok /landed-same", Http.text(url("/same"), 1_000, headers = mapOf("Cookie" to "mac=1", "Authorization" to "Bearer x", "SN" to "SERIAL1")))
        val h = seen.getValue("/landed-same")
        assertEquals("SERIAL1", h.getFirst("SN"))
        assertEquals("mac=1", h.getFirst("Cookie"))
        assertEquals("Bearer x", h.getFirst("Authorization"))
    }

    @Test fun `redirects without headers still work`() {
        assertEquals("ok /landed", Http.text(url("/cross"), 1_000))
    }

    @Test fun `gzip decodes by header and by magic bytes`() {
        assertEquals("hello gzip", Http.text(url("/gz"), 1_000))
        assertEquals("hello file", Http.text(url("/gzfile"), 1_000))
        assertEquals("hello gzip", Http.text(url("/gz"), 1_000, headers = mapOf("Cookie" to "mac=1")))
    }

    @Test fun `read hands the answer over as it arrives, as text gives it whole`() {
        assertEquals("ok /r", Http.read(url("/r"), 1_000) { it.readText() })
        assertNull(Http.failure())
        assertEquals("hello gzip", Http.read(url("/gz"), 1_000) { it.readText() })
        assertEquals(5L, Http.read(url("/c"), 1_000) { r -> r.readText(); r.chars })
        // As text: past the limit a failure, never a cut-off answer.
        assertNull(Http.read(url("/long"), 3) { it.readText() })
        assertTrue(Http.failure() is SyncPlan.TooLarge)
        assertNull(Http.read(url("/missing"), 1_000) { it.readText() })
        assertEquals(404, (Http.failure() as SyncPlan.HttpStatus).code)
        // A stop at a safe point goes on to the caller.
        assertThrows(SyncPlan.PutOff::class.java) { Http.read(url("/p"), 1_000, { throw SyncPlan.PutOff() }) { it.readText() } }
        // The reader's own answer comes back as it is: null for a garbled one is no failed download.
        assertNull(Http.read(url("/g"), 1_000) { null })
        assertNull(Http.failure())
        // Sent as Xtream requests always were.
        val h = seen.getValue("/r")
        assertEquals("FirePlayer/2.0 (Linux; Android)", h.getFirst("User-Agent"))
        assertEquals("gzip", h.getFirst("Accept-Encoding"))
        assertFalse(h.containsKey("Cookie"))
    }
}
