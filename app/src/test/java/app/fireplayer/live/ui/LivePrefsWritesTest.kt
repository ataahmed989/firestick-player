package app.fireplayer.live.ui

import android.content.ContextWrapper
import android.content.SharedPreferences
import app.fireplayer.data.MemoryPrefs
import app.fireplayer.live.ChannelKey
import app.fireplayer.live.GuideScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The guide's focus is held while it moves, not written at every row; remembered groups that are gone are forgotten. */
class LivePrefsWritesTest {

    private val stored = HashMap<String, String>()
    private val writes = ArrayList<Pair<String, String?>>()
    private val held = HeldPref({ stored[it] }, { k, v -> writes += k to v; if (v == null) stored.remove(k) else stored.put(k, v) })

    @Test fun movingWritesNothingAndReadsBackWhereItIs() {
        for (i in 1..50) held.set("focus", "p/$i")
        assertEquals("p/50", held.get("focus"))
        assertEquals(emptyList<Pair<String, String?>>(), writes)
    }

    @Test fun savedOnceWithTheLastAndNotAgainUnchanged() {
        held.set("focus", "p/1")
        held.set("focus", "p/2")
        held.save()
        assertEquals(listOf("focus" to "p/2"), writes)
        held.save()
        held.set("focus", "p/2")
        held.save()
        assertEquals(1, writes.size)
    }

    @Test fun comingBackFindsTheLastOne() {
        stored["focus"] = "p/1"
        held.set("focus", "p/7")
        held.save()
        // A page made again (the activity recreated, the app opened again) reads what was stored.
        assertEquals("p/7", HeldPref({ stored[it] }, { _, _ -> }).get("focus"))
    }

    @Test fun eachProfileKeepsItsOwn() {
        stored["focus@2"] = "q/1"
        held.set("focus", "p/1")
        assertEquals("q/1", held.get("focus@2"))
        // Another profile's moves: the first one's is written before the second's is held.
        held.set("focus@2", "q/2")
        assertEquals(listOf("focus" to "p/1"), writes)
        assertEquals("p/1", held.get("focus"))
        assertEquals("q/2", held.get("focus@2"))
        held.save()
        assertEquals(mapOf("focus" to "p/1", "focus@2" to "q/2"), stored)
    }

    @Test fun noneIsSavedAsNone() {
        stored["focus"] = "p/1"
        held.set("focus", null)
        assertNull(held.get("focus"))
        held.save()
        assertNull(stored["focus"])
        assertEquals(listOf("focus" to null), writes)
    }

    @Test fun goneGroupsAreForgottenTheRestLeft() {
        val saved = MemoryPrefs(
            "zap_group:p/1" to "g|p|news",
            "zap_group:p/2" to "g|p|old",
            "zap_group:q/1" to "all",
            "focus" to "p/1",
            "right_previous_channel" to false,
        )
        var edits = 0
        val prefs = object : SharedPreferences by saved {
            override fun edit(): SharedPreferences.Editor = saved.edit().also { edits++ }
        }
        val context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        }
        val live = LivePrefs(context)
        live.pruneZapGroups(mapOf("p" to setOf("news")))
        assertEquals(mapOf("zap_group:p/1" to "g|p|news", "focus" to "p/1", "right_previous_channel" to false), saved.values)
        assertEquals(GuideScope.Group("p", "news"), live.zapGroupOf(ChannelKey("p", "1")))
        assertNull(live.zapGroupOf(ChannelKey("p", "2")))
        assertEquals(1, edits)
        // Nothing more gone: nothing written.
        live.pruneZapGroups(mapOf("p" to setOf("news")))
        assertEquals(1, edits)
    }

    @Test fun aDeletedOwnGroupIsForgottenToo() {
        val saved = MemoryPrefs("zap_group:p/1" to "s|sports", "zap_group:p/2" to "s|family")
        val context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = saved
        }
        val live = LivePrefs(context)
        live.pruneZapGroups(mapOf("p" to emptySet()), setOf("sports"))
        assertEquals(GuideScope.Saved("sports"), live.zapGroupOf(ChannelKey("p", "1")))
        assertNull(live.zapGroupOf(ChannelKey("p", "2")))
    }
}
