package app.fireplayer.data

import app.fireplayer.data.KeyShare.Shared
import app.fireplayer.data.KeyStore.Key
import app.fireplayer.ui.SettingsPanels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TMDB API key shared with Glass Home: typed in either app, both use it; the newer copy wins, an empty one never
 * does, two of the same age go to FirePlayer's, and only Glass Home, signed by its developer, is answered.
 */
class KeyShareTest {
    private val k1 = "0123456789abcdef0123456789abcdef"
    private val k2 = "fedcba9876543210fedcba9876543210"

    @Test
    fun theNewerCopyWinsAndAnEmptyOneNever() {
        assertEquals(k1, KeyShare.winner(Shared(k1, 10), Shared("", 99)).key)
        assertEquals(k2, KeyShare.winner(Shared("", 99), Shared(k2, 1)).key)
        assertEquals("Glass Home's, saved later", k2, KeyShare.winner(Shared(k1, 10), Shared(k2, 20)).key)
        assertEquals("FirePlayer's, saved later", k1, KeyShare.winner(Shared(k1, 30), Shared(k2, 20)).key)
        assertEquals("the same age (two from before sharing): FirePlayer's", k1, KeyShare.winner(Shared(k1, 0), Shared(k2, 0)).key)
        val same = KeyShare.winner(Shared(k1, 10), Shared(k1, 20))
        assertEquals(k1, same.key)
        assertEquals("the same key keeps the later time", 20L, same.at)
        assertFalse(KeyShare.winner(Shared("", 0), Shared("  ", 5)).isSet)
        assertEquals("trimmed", k1, Shared("  $k1\n", 1).key)
        assertEquals("no time before 0", 0L, Shared(k1, -5).at)
    }

    @Test
    fun onlyGlassHomeSignedByItsDeveloperIsAnswered() {
        var asked = 0
        assertTrue(KeyShare.accepts(KeyShare.GLASS_HOME) { asked++; true })
        assertFalse("not signed by Glass Home's developer", KeyShare.accepts(KeyShare.GLASS_HOME) { false })
        assertFalse("another app: its signature isn't even looked at", KeyShare.accepts("com.example.other") { asked++; true })
        assertFalse(KeyShare.accepts(null) { true })
        assertEquals(1, asked)
    }

    @Test
    fun aKeySavedInSettingsIsStampedAndOneSharedKeepsItsTime() {
        var now = 1_000L
        val keys = MemoryPrefs()
        val old = MemoryPrefs()
        val store = KeyStore({ keys }, { old }, clock = { now })
        assertEquals("none yet", 0L, store.savedAt(Key.TMDB))
        assertTrue(store.save(Key.TMDB, " $k1 "))
        assertEquals(k1, store[Key.TMDB])
        assertEquals(1_000L, store.savedAt(Key.TMDB))
        assertEquals("its time beside it", 1_000L, keys.values["tmdb_key_at"])
        now = 9_000L
        assertTrue(store.saveShared(Key.TMDB, k2, 5_000L))
        assertEquals(k2, store[Key.TMDB])
        assertEquals("the time it was saved in Glass Home", 5_000L, store.savedAt(Key.TMDB))
        assertEquals("the old file has it too, for an older version", k2, old.values["tmdb_key"])
        assertFalse("never replaced by nothing", store.saveShared(Key.TMDB, "  ", 99_000L))
        assertEquals(k2, store[Key.TMDB])
        assertEquals(5_000L, store.savedAt(Key.TMDB))
    }

    @Test
    fun aKeyFromBeforeSharingHasNoTime() {
        assertEquals(0L, KeyStore({ MemoryPrefs("tmdb_key" to k1) }, { MemoryPrefs() }).savedAt(Key.TMDB))
        val onlyOld = KeyStore({ MemoryPrefs() }, { MemoryPrefs("tmdb_key" to k1) })
        assertEquals(k1, onlyOld[Key.TMDB])
        assertEquals(0L, onlyOld.savedAt(Key.TMDB))
    }

    @Test
    fun theWinnerIsKeptOnlyWhenItIsNew() {
        val keys = MemoryPrefs()
        val store = KeyStore({ keys }, { MemoryPrefs() })
        val mine = Shared("", 0)
        val got = KeyShare.adoptInto(store, mine, KeyShare.winner(mine, Shared(k1, 40_000L)))
        assertEquals(k1, got?.key)
        assertEquals(k1, store[Key.TMDB])
        assertEquals(40_000L, store.savedAt(Key.TMDB))
        val now = Shared(k1, 40_000L)
        assertNull("the same: nothing written", KeyShare.adoptInto(store, now, KeyShare.winner(now, Shared(k1, 40_000L))))
        assertNull("Glass Home has none: FirePlayer's stays", KeyShare.adoptInto(store, now, KeyShare.winner(now, Shared("", 0))))
        assertEquals(k1, store[Key.TMDB])
    }

    /**
     * Both apps over time, in either order: whichever had the key first, and whichever saved one last, both end with
     * the same key, and it's never lost.
     */
    @Test
    fun bothAppsEndWithTheSameKeyWhicheverWayRound() {
        // FirePlayer has one from before sharing; Glass Home is installed after it, with none.
        var fp = Shared(k1, 0)
        var gh = Shared("", 0)
        var kept = KeyShare.winner(fp, gh)
        fp = kept; gh = kept
        assertEquals(k1, gh.key)
        // A new key typed in Glass Home: FirePlayer takes it.
        gh = Shared(k2, 50_000L)
        kept = KeyShare.winner(fp, gh)
        fp = kept; gh = kept
        assertEquals(k2, fp.key)
        // Then typed again in FirePlayer, later: Glass Home takes it.
        fp = Shared(k1, 60_000L)
        kept = KeyShare.winner(fp, gh)
        assertEquals(k1, kept.key)
        // Glass Home reinstalled, empty: it gets FirePlayer's back.
        assertEquals(k1, KeyShare.winner(kept, Shared("", 0)).key)
        // FirePlayer reinstalled, empty: it gets Glass Home's back.
        assertEquals(k1, KeyShare.winner(Shared("", 0), kept).key)
    }

    @Test
    fun settingsSaysTheKeyIsShared() {
        assertEquals(
            "TMDB key shared with Glass Home: both use it, and a new one typed in either replaces it in both.",
            SettingsPanels.sharedKeyNote(true),
        )
        assertEquals("Glass Home uses the same TMDB key: add it here or in Glass Home, once.", SettingsPanels.sharedKeyNote(false))
    }
}
