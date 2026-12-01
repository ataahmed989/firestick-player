package app.fireplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SameInstanceTest {
    private class Key(val v: Int) {
        override fun equals(other: Any?) = other is Key && other.v == v
        override fun hashCode() = v
    }

    @Test fun sameInstanceComputesOnce() {
        var made = 0
        val s = SameInstance<Key, String> { made++; "v${it.v}" }
        val k = Key(1)
        val first = s.of(k)
        assertSame(first, s.of(k))
        assertEquals(1, made)
    }

    @Test fun newInstanceRecomputes() {
        var made = 0
        val s = SameInstance<Key, String> { made++; "v${it.v}" }
        s.of(Key(1))
        // Equal, but another object: the lists are made again (Tracks are compared by identity).
        assertEquals("v1", s.of(Key(1)))
        assertEquals(2, made)
    }

    @Test fun clearForgetsOldKey() {
        var made = 0
        val s = SameInstance<Key, String> { made++; "v${it.v}" }
        val k = Key(2)
        s.of(k)
        s.clear()
        assertEquals("v2", s.of(k))
        assertEquals(2, made)
        // Nothing of the first key is held after a clear: the field holding it is null.
        s.clear()
        val held = SameInstance::class.java.getDeclaredField("key").apply { isAccessible = true }.get(s)
        assertEquals(null, held)
    }
}
