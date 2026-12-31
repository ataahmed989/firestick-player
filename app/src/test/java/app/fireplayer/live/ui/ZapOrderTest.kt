package app.fireplayer.live.ui

import app.fireplayer.live.ChannelKey
import app.fireplayer.live.GuideScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Channel ▲ / ▼ within the playing channel's group. */
class ZapOrderTest {

    private val keys = listOf("a", "b", "c").map { ChannelKey("p", it) }
    private fun next(from: String?, delta: Int) = ZapOrder.next(keys, from?.let { ChannelKey("p", it) }, delta) { it }?.channelId

    @Test fun upGoesOnDownTheListAndDownBack() {
        assertEquals("b", next("a", +1))
        assertEquals("a", next("b", -1))
    }

    @Test fun roundAtTheEnds() {
        assertEquals("a", next("c", +1))
        assertEquals("c", next("a", -1))
    }

    @Test fun heldKeysAddUpAndWrap() {
        assertEquals("b", next("a", +4))
        assertEquals("b", next("a", -5))
    }

    @Test fun aChannelOutsideTheListCountsFromTheFirst() {
        assertEquals("b", next("zz", +1))
        assertEquals("c", next(null, -1))
    }

    @Test fun anEmptyListGoesNowhere() {
        assertNull(ZapOrder.next(emptyList<ChannelKey>(), keys[0], 1) { it })
        assertEquals(-1, ZapOrder.nextIndex(0, 0, 1))
    }

    @Test fun theListStartedFromComesFirstThenTheLastThenItsOwnGroup() {
        val fav = GuideScope.Favorites("p")
        val last = GuideScope.Group("p", "news")
        assertEquals(listOf(fav, GuideScope.Group("p", "g"), GuideScope.AllChannels("p")), ZapOrder.candidates(fav, last, "p", "g"))
        assertEquals(listOf(last, GuideScope.Group("p", "g"), GuideScope.AllChannels("p")), ZapOrder.candidates(null, last, "p", "g"))
        assertEquals(listOf(GuideScope.Group("p", "g"), GuideScope.AllChannels("p")), ZapOrder.candidates(null, null, "p", "g"))
    }

    @Test fun noRepeatsAndNoGroupWithoutOne() {
        assertEquals(listOf(GuideScope.Group("p", "g"), GuideScope.AllChannels("p")), ZapOrder.candidates(GuideScope.Group("p", "g"), null, "p", "g"))
        assertEquals(listOf(GuideScope.AllChannels("p")), ZapOrder.candidates(null, null, "p", null))
        assertEquals(listOf(GuideScope.AllPlaylists, GuideScope.AllChannels("p")), ZapOrder.candidates(GuideScope.AllPlaylists, null, "p", null))
    }

    @Test fun everyPlaylistsFavoritesIsAGroupLikeAnyOther() {
        val all = GuideScope.AllFavorites
        val then = listOf(all, GuideScope.Group("p", "g"), GuideScope.AllChannels("p"))
        assertEquals(then, ZapOrder.candidates(all, null, "p", "g"))
        assertEquals(then, ZapOrder.candidates(null, all, "p", "g"))
        // Started from elsewhere: that list first.
        assertEquals(listOf(GuideScope.Group("p", "news"), GuideScope.Group("p", "g"), GuideScope.AllChannels("p")),
            ZapOrder.candidates(GuideScope.Group("p", "news"), all, "p", "g"))
    }

    @Test fun rememberedGroupsThatAreGoneAreForgottenEveryOtherKept() {
        val stored = mapOf(
            "zap_group:p/1" to "g|p|news",
            "zap_group:p/2" to "g|p|gone",
            "zap_group:p/3" to "g|p|hidden",
            "zap_group:p/4" to "p|p",
            "zap_group:p/5" to "f|p",
            "zap_group:q/1" to "p|q",
            "zap_group:q/2" to "all",
            "zap_group:p/6" to "all",
            "zap_group:p/7" to "fav",
            "zap_group:p/8" to "g|q|x",
            "zap_group:p/9" to "zz|unknown",
            "focus" to "q/2",
            "last_channel" to "q/2",
            "tried:p:q" to 5L,
        )
        // Playlist q was deleted; p has its groups, a hidden one too (still there, only hidden).
        val groups = mapOf("p" to setOf("news", "hidden"))
        val gone = setOf("zap_group:p/2", "zap_group:q/1", "zap_group:q/2", "zap_group:p/8")
        assertEquals(gone, ZapOrder.gone(stored, groups).toSet())
        // Nothing else gone: nothing to forget.
        assertEquals(emptyList<String>(), ZapOrder.gone(stored - gone, groups))
        // A playlist without groups still has its own lists.
        assertEquals(emptyList<String>(), ZapOrder.gone(mapOf("zap_group:m/1" to "p|m", "zap_group:m/2" to "f|m"), mapOf("m" to emptySet())))
    }

    @Test fun aSavedGroupIsRememberedUntilItsDeleted() {
        val fam = GuideScope.Saved("fam")
        assertEquals(listOf(fam, GuideScope.Group("p", "g"), GuideScope.AllChannels("p")), ZapOrder.candidates(null, fam, "p", "g"))
        val stored = mapOf("zap_group:p/1" to "s|fam", "zap_group:p/2" to "s|old", "zap_group:q/1" to "s|fam")
        val groups = mapOf("p" to emptySet<String>())
        // The group is gone, or the channel's playlist is.
        assertEquals(setOf("zap_group:p/2", "zap_group:q/1"), ZapOrder.gone(stored, groups, setOf("fam")).toSet())
    }
}
