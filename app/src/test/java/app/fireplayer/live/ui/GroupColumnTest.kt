package app.fireplayer.live.ui

import app.fireplayer.live.ChannelGroup
import app.fireplayer.live.GuideScope
import app.fireplayer.live.Playlist
import app.fireplayer.live.PlaylistKind
import app.fireplayer.live.SavedGroup
import app.fireplayer.live.ui.GroupColumn.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The playlists-and-groups list the guide's column and the list over the picture both show. */
class GroupColumnTest {

    private fun playlist(id: String, name: String) = Playlist(id, name, PlaylistKind.M3U, "")

    private val home = playlist("p", "Home")
    private val sports = playlist("q", "Sports")
    private val groups = mapOf(
        "p" to listOf(ChannelGroup("p", "kids", "Kids", 1), ChannelGroup("p", "news", "News", 0)),
        "q" to listOf(ChannelGroup("q", "foot", "Football", 0)),
    )

    @Test fun everyPlaylistIsAHeadingInTheViewersOrderWithItsListsUnderItWhileOpen() {
        val folds = GroupColumn.Folds().apply { open("p") }
        val items = GroupColumn.items(listOf(sports, home), groups, folds)
        assertEquals(
            listOf(
                Item.Head(GroupColumn.ALL_KEY, "All playlists", false),
                Item.Head(sports, false),
                Item.Head(home, true),
                Item.Entry(GuideScope.Favorites("p"), "Favorites"),
                Item.Entry(GuideScope.AllChannels("p"), "All channels"),
                // The groups in the order they were read in (the viewer's, from Manage groups), not sorted again.
                Item.Entry(GuideScope.Group("p", "kids"), "Kids"),
                Item.Entry(GuideScope.Group("p", "news"), "News"),
            ),
            items,
        )
        assertEquals(listOf("All playlists", "Sports", "Home", "Favorites", "All channels", "Kids", "News"), items.map { GroupColumn.labelOf(it) })
        // All playlists is a heading, folded: it lists nothing itself.
        assertNull(GroupColumn.scopeOf(items[0]))
        assertNull(GroupColumn.scopeOf(items[1]))
        assertEquals(GuideScope.Group("p", "kids"), GroupColumn.scopeOf(items[5]))
        assertEquals(Item.Head("q", "Sports", false), items[1])
        assertTrue((items[0] as Item.Head).isAll)
        assertFalse((items[1] as Item.Head).isAll)
    }

    @Test fun theAllHeadingOpensToEveryPlaylistsFavoritesThenAllChannels() {
        val folds = GroupColumn.Folds().apply { open(GroupColumn.ALL_KEY) }
        val items = GroupColumn.items(listOf(sports, home), groups, folds)
        assertEquals(
            listOf(
                Item.Head(GroupColumn.ALL_KEY, "All playlists", true),
                Item.Entry(GuideScope.AllFavorites, "Favorites"),
                Item.Entry(GuideScope.AllPlaylists, "All channels"),
                Item.Head(sports, false),
                Item.Head(home, false),
            ),
            items,
        )
        assertEquals(listOf("All playlists", "Favorites", "All channels", "Sports", "Home"), items.map { GroupColumn.labelOf(it) })
        assertEquals(listOf(null, GuideScope.AllFavorites, GuideScope.AllPlaylists, null, null), items.map { GroupColumn.scopeOf(it) })
        // Opening it opens no playlist, and the other way round.
        assertFalse(folds.isOpen("p"))
        assertFalse(GroupColumn.Folds().apply { open("p") }.isOpen(GroupColumn.ALL_KEY))
    }

    @Test fun aPlaylistWithoutGroupsStillHasFavoritesAndAllChannels() {
        val folds = GroupColumn.Folds().apply { open("p") }
        val items = GroupColumn.items(listOf(home), emptyMap(), folds)
        assertEquals(listOf("All playlists", "Home", "Favorites", "All channels"), items.map { GroupColumn.labelOf(it) })
    }

    @Test fun foldsOpenAndFoldAndAreSharedByWhoeverHoldsThem() {
        val folds = GroupColumn.Folds()
        assertFalse(folds.isOpen("p"))
        assertTrue(folds.toggle("p"))
        assertTrue(folds.isOpen("p"))
        assertFalse(folds.open("p"))
        assertFalse(folds.toggle("p"))
        assertFalse(folds.isOpen("p"))
        assertTrue(folds.open("p"))
        // Two lists built from the same folds are the same list.
        assertEquals(GroupColumn.items(listOf(home, sports), groups, folds), GroupColumn.items(listOf(home, sports), groups, folds))
    }

    @Test fun theListStartsWithTheShownGroupsPlaylistOpen() {
        val both = listOf(home, sports)
        val folds = GroupColumn.Folds()
        assertTrue(folds.starting(both, GuideScope.Group("q", "foot")))
        assertTrue(folds.isOpen("q"))
        assertFalse(folds.isOpen("p"))
        // Open already: nothing changes.
        assertFalse(folds.starting(both, GuideScope.Favorites("q")))
        // That playlist's lists aren't All playlists': its heading stays folded.
        assertFalse(folds.isOpen(GroupColumn.ALL_KEY))
        // All playlists' lists open its heading, and no playlist among several.
        val none = GroupColumn.Folds()
        assertTrue(none.starting(both, GuideScope.AllPlaylists))
        assertTrue(none.isOpen(GroupColumn.ALL_KEY))
        assertFalse(none.isOpen("p"))
        assertFalse(none.starting(both, null))
        // An only playlist opens by itself (All playlists open or not).
        assertTrue(none.starting(listOf(home), GuideScope.AllPlaylists))
        assertTrue(none.isOpen("p"))
        val favs = GroupColumn.Folds()
        assertTrue(favs.starting(both, GuideScope.AllFavorites))
        assertTrue(favs.isOpen(GroupColumn.ALL_KEY))
        assertFalse(favs.isOpen("p"))
        assertFalse(favs.isOpen("q"))
        val only = GroupColumn.Folds()
        assertTrue(only.starting(listOf(home), GuideScope.AllFavorites))
        assertTrue(only.isOpen(GroupColumn.ALL_KEY))
        assertTrue(only.isOpen("p"))
        // Nothing shown yet, with an only playlist: that playlist, not All playlists.
        val first = GroupColumn.Folds()
        assertTrue(first.starting(listOf(home), null))
        assertTrue(first.isOpen("p"))
        assertFalse(first.isOpen(GroupColumn.ALL_KEY))
    }

    @Test fun aScopesPlaylist() {
        assertNull(GroupColumn.playlistOf(GuideScope.AllPlaylists))
        assertNull(GroupColumn.playlistOf(GuideScope.AllFavorites))
        assertEquals("p", GroupColumn.playlistOf(GuideScope.AllChannels("p")))
        assertEquals("p", GroupColumn.playlistOf(GuideScope.Favorites("p")))
        assertEquals("q", GroupColumn.playlistOf(GuideScope.Group("q", "foot")))
    }

    @Test fun aScopesHeading() {
        assertEquals(GroupColumn.ALL_KEY, GroupColumn.foldOf(GuideScope.AllPlaylists))
        assertEquals(GroupColumn.ALL_KEY, GroupColumn.foldOf(GuideScope.AllFavorites))
        assertEquals("p", GroupColumn.foldOf(GuideScope.AllChannels("p")))
        assertEquals("p", GroupColumn.foldOf(GuideScope.Favorites("p")))
        assertEquals("q", GroupColumn.foldOf(GuideScope.Group("q", "foot")))
    }

    @Test fun theHeaderNamesThePlaylistTheGroupShownIsIn() {
        val both = listOf(home, sports)
        assertEquals("Sports · Football", GroupColumn.header(both, groups, GuideScope.Group("q", "foot")))
        assertEquals("Home · News", GroupColumn.header(both, groups, GuideScope.Group("p", "news")))
        assertEquals("Sports · Favorites", GroupColumn.header(both, groups, GuideScope.Favorites("q")))
        assertEquals("Home · All channels", GroupColumn.header(both, groups, GuideScope.AllChannels("p")))
        assertEquals("All playlists · All channels", GroupColumn.header(both, groups, GuideScope.AllPlaylists))
        assertEquals("All playlists · Favorites", GroupColumn.header(both, groups, GuideScope.AllFavorites))
        assertEquals("All playlists · Favorites", GroupColumn.header(emptyList(), emptyMap(), GuideScope.AllFavorites))
        // A group that isn't listed (hidden, or not read yet): the playlist alone.
        assertEquals("Home", GroupColumn.header(both, groups, GuideScope.Group("p", "hidden")))
        assertEquals("Home", GroupColumn.header(both, emptyMap(), GuideScope.Group("p", "news")))
        // A playlist that's gone: the list's own name.
        assertEquals("All channels", GroupColumn.header(both, groups, GuideScope.AllChannels("gone")))
    }

    private val saved = listOf(SavedGroup(SavedGroup.SPORTS, "Sports"), SavedGroup("fam", "Family"))

    @Test fun theViewersGroupsComeUnderFavoritesBeforeThePlaylists() {
        val folds = GroupColumn.Folds().apply { open(GroupColumn.ALL_KEY) }
        val items = GroupColumn.items(listOf(home), groups, folds, saved)
        assertEquals(
            listOf(
                Item.Head(GroupColumn.ALL_KEY, "All playlists", true),
                Item.Entry(GuideScope.AllFavorites, "Favorites"),
                Item.Entry(GuideScope.Saved(SavedGroup.SPORTS), "Sports"),
                Item.Entry(GuideScope.Saved("fam"), "Family"),
                Item.Entry(GuideScope.AllPlaylists, "All channels"),
                Item.Head(home, false),
            ),
            items,
        )
        // Folded with the heading, and in no playlist's part.
        assertEquals(listOf("All playlists", "Home"), GroupColumn.items(listOf(home), groups, GroupColumn.Folds(), saved).map { GroupColumn.labelOf(it) })
    }

    @Test fun aSavedGroupIsUnderAllPlaylists() {
        val fam = GuideScope.Saved("fam")
        assertNull(GroupColumn.playlistOf(fam))
        assertEquals(GroupColumn.ALL_KEY, GroupColumn.foldOf(fam))
        assertTrue(GroupColumn.Folds().apply { starting(listOf(home, sports), fam) }.isOpen(GroupColumn.ALL_KEY))
        assertEquals("All playlists · Family", GroupColumn.header(listOf(home), groups, fam, saved))
        // Deleted meanwhile: the heading alone.
        assertEquals("All playlists", GroupColumn.header(listOf(home), groups, GuideScope.Saved("gone"), saved))
    }
}
