package app.fireplayer.ui

import app.fireplayer.ui.PhoneStream.Event
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ConnectException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Over real connections to this machine: what a phone's browser asks for, in and out of order. */
class PhoneStreamTest {

    private val into = File.createTempFile("sent", null).apply { delete(); deleteOnExit() }
    private val events = LinkedBlockingQueue<Event>()
    private val open = ArrayList<PhoneStream>()
    private var port = 0

    private fun stream(
        refuses: (Long) -> String? = { if (it > 10_000_000) "Too large." else null },
        received: (String) -> Unit = {},
        busy: () -> Boolean = { false },
        ports: IntRange = 0..0,
        expires: Long = 60_000,
    ): PhoneStream {
        val s = PhoneStream("<p>page</p>", into, refuses, received, busy, ports, expires) { events.put(it) }
        open += s
        thread { s.run() }
        val first = next()
        if (first is Event.Open) port = first.port
        return s
    }

    @After fun close() = open.forEach { it.close() }

    private fun next(): Event = events.poll(10, TimeUnit.SECONDS) ?: error("nothing happened")
    private inline fun <reified T : Event> until(): T {
        while (true) next().let { if (it is T) return it }
    }

    private class Answer(val code: Int, val body: String, val head: String)

    private fun ask(line: String, key: String? = null, body: ByteArray = ByteArray(0), length: Int = body.size): Answer = Socket("127.0.0.1", port).use { s ->
        s.soTimeout = 10_000
        val fields = (if (key != null) "X-Key: $key\r\n" else "") + "Content-Length: $length\r\n"
        s.getOutputStream().apply { write("$line HTTP/1.1\r\nHost: tv\r\n$fields\r\n".toByteArray()); write(body); flush() }
        if (length > body.size) s.shutdownOutput()
        val text = String(s.getInputStream().readBytes())
        Answer(text.split(' ').getOrElse(1) { "0" }.toInt(), text.substringAfter("\r\n\r\n", ""), text.substringBefore("\r\n\r\n"))
    }

    private fun gone(): Boolean = try { Socket("127.0.0.1", port).use { it.soTimeout = 2000; it.getInputStream().read() < 0 } } catch (e: java.io.IOException) { true }

    private val file = ByteArray(3_000_000) { (it * 31 / 7).toByte() }

    @Test fun aPhoneWithTheLinkSendsAFile() {
        var name = ""
        val s = stream(received = { name = it })
        assertEquals("<p>page</p>", ask("GET /?k=${s.key}").body)
        assertEquals(200, ask("POST /ready", s.key).code)
        assertEquals(200, ask("POST /ready?size=${file.size}", s.key).code)
        val a = ask("POST /upload?name=My%20logos%2B1.zip", s.key, file)
        assertEquals(200, a.code)
        assertTrue(a.head.contains("Cache-Control: no-store"))
        assertEquals("My logos+1.zip", until<Event.Coming>().name)
        until<Event.Here>()
        assertEquals("My logos+1.zip", name)
        assertArrayEquals(file, into.readBytes())
        // Nothing listens any more, however good the link was.
        assertTrue(gone())
    }

    @Test fun withoutTheKeyNothingButThePage() {
        val s = stream()
        assertEquals(200, ask("GET /").code)
        assertEquals("<p>page</p>", ask("GET /../../etc/passwd").body)
        for (key in listOf(null, "", "0".repeat(32), s.key.dropLast(1), s.key.uppercase() + "0")) {
            assertEquals(403, ask("POST /upload?name=a.zip", key, ByteArray(10)).code)
            assertEquals(403, ask("POST /ready?size=1", key).code)
        }
        // In the address it isn't one: only the page's own requests can carry it.
        assertEquals(403, ask("POST /upload?name=a.zip&k=${s.key}", null, ByteArray(10)).code)
        assertFalse(into.exists())
        assertTrue(events.isEmpty())
        assertEquals(404, ask("POST /etc/passwd", s.key).code)
    }

    @Test fun theNumberOnTheTvGivesTheKey() {
        val s = stream()
        assertTrue(Regex("[0-9]{6}").matches(s.code))
        val wrong = if (s.code == "123456") "654321" else "123456"
        assertEquals(403, ask("POST /code", body = wrong.toByteArray()).code)
        assertEquals(403, ask("POST /code", body = ByteArray(0)).code)
        val a = ask("POST /code", body = s.code.toByteArray())
        assertEquals(200, a.code)
        assertEquals(s.key, a.body)
        // Two wrong ones so far. After five even the right one is no use; the link still is.
        repeat(3) { assertEquals(403, ask("POST /code", body = wrong.toByteArray()).code) }
        val last = ask("POST /code", body = s.code.toByteArray())
        assertEquals(403, last.code)
        assertTrue(last.body.contains("Too many"))
        assertEquals(200, ask("POST /ready", s.key).code)
    }

    @Test fun eachWindowHasItsOwnKey() {
        val first = stream()
        first.close()
        assertTrue(gone())
        val second = stream()
        assertNotEquals(first.key, second.key)
        // The old code, scanned again.
        val a = ask("POST /ready", first.key)
        assertEquals(403, a.code)
        assertTrue(a.body.contains("no longer good"))
    }

    @Test fun whatIsntWantedIsSaidAndAnotherMayCome() {
        var bad = true
        val s = stream(received = { if (bad) throw Refused("That zip isn't a logo pack.") })
        assertEquals("Too large.", ask("POST /ready?size=20000000", s.key).body)
        // The TV says so too, before anything was sent.
        assertEquals("Too large.", until<Event.Failed>().words)
        val a = ask("POST /upload?name=a.zip", s.key, ByteArray(1000))
        assertEquals(400, a.code)
        assertEquals("That zip isn't a logo pack.", a.body)
        assertEquals(a.body, until<Event.Failed>().words)
        assertFalse(into.exists())
        assertEquals(400, ask("POST /upload?name=a.zip", s.key).code)
        until<Event.Failed>()
        bad = false
        assertEquals(200, ask("POST /upload?name=b.zip", s.key, ByteArray(1000)).code)
        until<Event.Here>()
        assertEquals(1000L, into.length())
    }

    /** A file nobody thought of: the phone hears that, the app goes on, and another may come. */
    @Test fun aFileThatTripsTheReaderUpIsOnlyRefused() {
        var bad = true
        val s = stream(received = { if (bad) throw IndexOutOfBoundsException("41") })
        val a = ask("POST /upload?name=a.zip", s.key, ByteArray(1000))
        assertEquals(400, a.code)
        assertEquals("That file couldn't be read.", a.body)
        assertEquals(a.body, until<Event.Failed>().words)
        assertFalse(into.exists())
        bad = false
        assertEquals(200, ask("POST /upload?name=b.zip", s.key, ByteArray(1000)).code)
        until<Event.Here>()
    }

    @Test fun aTransferThatBreaksOff() {
        val s = stream()
        // The phone's Wi-Fi goes, or its Cancel is pressed, halfway.
        ask("POST /upload?name=a.zip", s.key, ByteArray(100_000), length = 200_000)
        assertTrue(until<Event.Failed>().words.contains("stopped sending"))
        assertFalse(into.exists())
        assertEquals(200, ask("POST /upload?name=a.zip", s.key, file).code)
        until<Event.Here>()
        assertArrayEquals(file, into.readBytes())
    }

    @Test fun closingTheWindowEndsATransfer() {
        val s = stream()
        val phone = Socket("127.0.0.1", port)
        phone.soTimeout = 10_000
        phone.getOutputStream().apply { write("POST /upload?name=a.zip HTTP/1.1\r\nX-Key: ${s.key}\r\nContent-Length: 1000000\r\n\r\n".toByteArray()); write(ByteArray(70_000)); flush() }
        until<Event.Coming>()
        s.close()
        val ended = try { phone.getInputStream().read() } catch (e: java.io.IOException) { -1 }
        assertEquals(-1, ended)
        phone.close()
        assertTrue(gone())
        val end = System.nanoTime() + 5_000_000_000
        while (into.exists() && System.nanoTime() < end) Thread.sleep(10)
        assertFalse(into.exists())
        // It was the viewer's doing: nothing went wrong.
        assertTrue(events.none { it is Event.Failed || it is Event.Shut || it is Event.Here })
    }

    @Test fun oneFileAtATimeAndIdleConnectionsHoldNothingUp() {
        val hold = LinkedBlockingQueue<Unit>()
        val s = stream(received = { hold.poll(10, TimeUnit.SECONDS) })
        // As a phone's browser does, two connections it says nothing on.
        val idle = List(2) { Socket("127.0.0.1", port) }
        val first = thread { ask("POST /upload?name=a.zip", s.key, ByteArray(1000)) }
        until<Event.Coming>()
        val second = ask("POST /upload?name=b.zip", s.key, ByteArray(1000))
        assertEquals(409, second.code)
        hold.put(Unit)
        first.join()
        until<Event.Here>()
        idle.forEach { it.close() }
    }

    @Test fun runsOutUnused() {
        val s = stream(expires = 300)
        assertEquals(200, ask("POST /ready", s.key).code)
        assertTrue(until<Event.Shut>().words.contains("run out"))
        assertTrue(gone())
    }

    @Test fun doesntRunOutWhileAFileComes() {
        val s = stream(expires = 300)
        val phone = Socket("127.0.0.1", port)
        phone.getOutputStream().apply {
            write("POST /upload?name=a.zip HTTP/1.1\r\nX-Key: ${s.key}\r\nContent-Length: 10\r\n\r\n".toByteArray())
            repeat(10) { write(it); flush(); Thread.sleep(80) }
        }
        until<Event.Here>()
        phone.close()
        assertEquals(10L, into.length())
    }

    @Test fun aBusyPortAndTheNext() {
        ServerSocket(0).use { taken ->
            val p = taken.localPort
            stream(ports = p..p)
            assertTrue(open.isNotEmpty() && port == 0)
        }
        ServerSocket(0).use { taken ->
            stream(ports = taken.localPort..taken.localPort + 20)
            assertTrue(port > taken.localPort)
            assertEquals(200, ask("GET /").code)
        }
    }

    @Test fun givesWayToPlayback() {
        var asked = 0
        val s = stream(busy = { asked++ < 4 })
        val start = System.nanoTime()
        assertEquals(200, ask("POST /upload?name=a.zip", s.key, ByteArray(1000)).code)
        assertTrue((System.nanoTime() - start) / 1_000_000 >= 350)
    }

    @Test fun theFilesNameIsOnlyShown() {
        val s = stream()
        assertEquals(200, ask("POST /upload?name=" + "..%2F..%2Fdata%2F%0A" + "x".repeat(100) + ".zip", s.key, ByteArray(5)).code)
        val shown = until<Event.Coming>().name
        assertTrue(shown.length <= 40 && shown.none { it < ' ' })
        until<Event.Here>()
        assertEquals(5L, into.length())
    }
}
