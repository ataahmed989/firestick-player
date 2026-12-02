package app.fireplayer.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** All playlists › Favorites within one playlist: by its groups in the viewer's order, then by channel position. */
class FavoritesOrderTest {

    private fun ch(id: String, group: String?, position: Int) =
        Channel("p", id, number = position + 1, name = id, logo = null, groupId = group, url = "", epgRef = null, position = position, favorite = true)

    // Given in the viewer's order (Manage groups), not the provider's: News first though its position is later.
    private val groups = listOf(ChannelGroup("p", "news", "News", 5), ChannelGroup("p", "kids", "Kids", 1))

    private fun ids(list: List<Channel>) = list.map { it.id }

    @Test fun byTheGroupsArrangedOrderThenPosition() {
        // In the order they were starred.
        val favs = listOf(ch("kidsA", "kids", 3), ch("newsB", "news", 9), ch("newsA", "news", 2), ch("kidsB", "kids", 1))
        assertEquals(listOf("newsA", "newsB", "kidsB", "kidsA"), ids(FavoritesOrder.arrange(favs, groups)))
    }

    @Test fun hiddenUnlistedOrNoGroupGoLastByPosition() {
        val favs = listOf(
            ch("hidden", "hidden", 7), ch("kids", "kids", 50), ch("none", null, 2),
            ch("gone", "gone", 4), ch("news", "news", 60),
        )
        assertEquals(listOf("news", "kids", "none", "gone", "hidden"), ids(FavoritesOrder.arrange(favs, groups)))
    }

    @Test fun noGroupsAtAllIsByPosition() {
        val favs = listOf(ch("c", "x", 3), ch("a", null, 1), ch("b", "y", 2))
        assertEquals(listOf("a", "b", "c"), ids(FavoritesOrder.arrange(favs, emptyList())))
    }

    @Test fun tiesKeepTheirOrder() {
        val favs = listOf(ch("second", "news", 4), ch("first", "news", 4))
        assertEquals(listOf("second", "first"), ids(FavoritesOrder.arrange(favs, groups)))
    }

    @Test fun emptyAndSingleAreUnchanged() {
        val none = emptyList<Channel>()
        assertSame(none, FavoritesOrder.arrange(none, groups))
        val one = listOf(ch("a", "kids", 3))
        assertSame(one, FavoritesOrder.arrange(one, groups))
    }
}
