package app.fireplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Multiview's pictures are let go of one per message, each once, and new streams wait for all of them (CORRECTIONS 1). */
class RetiringTest {

    /** The main thread's messages, delivered by hand. */
    private val messages = ArrayList<Runnable>()
    private val retiring = Retiring { messages += it }

    private fun deliver(i: Int = 0) = messages.removeAt(i).run()

    @Test fun eachPlayerIsLetGoOfInItsOwnMessage() {
        val ran = ArrayList<String>()
        retiring.add { ran += "a" }
        retiring.add { ran += "b" }
        retiring.add { ran += "c" }
        assertTrue(ran.isEmpty())
        assertEquals(3, messages.size)
        assertTrue(retiring.busy)
        deliver()
        assertEquals(listOf("a"), ran)
        assertTrue(retiring.busy)
        deliver()
        assertEquals(listOf("a", "b"), ran)
        assertTrue(retiring.busy)
        deliver()
        assertEquals(listOf("a", "b", "c"), ran)
        assertFalse(retiring.busy)
    }

    @Test fun aPlayerIsReleasedExactlyOnce() {
        var a = 0
        var b = 0
        var opens = 0
        val first = Retiring { messages += it }
        first.add { a++ }
        first.add { b++ }
        assertTrue(first.deferred("picture", { true }) { opens++ })
        first.flush()
        assertEquals(1, a)
        assertEquals(1, b)
        assertEquals(1, opens)
        // The messages still come, one of them twice: nothing runs again.
        val posted = ArrayList(messages)
        messages.clear()
        posted[0].run()
        posted[1].run()
        posted[1].run()
        assertEquals(1, a)
        assertEquals(1, b)
        assertEquals(1, opens)
        assertFalse(first.busy)
    }

    @Test fun anOpenWaitsForEveryEarlierRelease() {
        var opens = 0
        assertFalse(retiring.deferred("picture", { true }) { opens++ })
        assertTrue(messages.isEmpty())
        val released = ArrayList<Int>()
        retiring.add { released += 1 }
        retiring.add { released += 2 }
        assertTrue(retiring.deferred("picture", { true }) { opens++; assertEquals(listOf(1, 2), released) })
        deliver()
        assertEquals(0, opens)
        // The open runs in the same message as the last release.
        deliver()
        assertEquals(1, opens)
        assertTrue(messages.isEmpty())
    }

    @Test fun anObsoleteOpenIsDroppedButCleanupCompletes() {
        val opened = ArrayList<String>()
        var released = 0
        retiring.add { released++ }
        retiring.add { released++ }
        val a = Any()
        val b = Any()
        val c = Any()
        val d = Any()
        retiring.deferred(a, { true }) { opened += "s1" }
        retiring.deferred(d, { true }) { opened += "d" }
        retiring.deferred(b, { true }) { opened += "b" }
        retiring.deferred(a, { true }) { opened += "s2" }
        retiring.cancel(b)
        retiring.deferred(c, { false }) { opened += "c" }
        while (messages.isNotEmpty()) deliver()
        assertEquals(2, released)
        assertEquals(listOf("s2", "d"), opened)
    }
}
