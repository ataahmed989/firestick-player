package app.fireplayer.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistKindTest {
    private val mac = "00:1A:79:AB:CD:EF"

    @Test fun stalkerCodeIsStalker() {
        assertEquals(PlaylistKind.STALKER, PlaylistKind.read("stalker", mac))
        assertEquals(PlaylistKind.STALKER, PlaylistKind.read("stalker", ""))
        assertEquals(PlaylistKind.STALKER, PlaylistKind.of("stalker"))
    }

    @Test fun m3uWithMacHealsToStalker() {
        assertEquals(PlaylistKind.STALKER, PlaylistKind.read("m3u", mac))
    }

    @Test fun m3uWithoutMacStaysM3u() {
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("m3u", ""))
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("m3u", null))
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("m3u", "user"))
        // Only the stored form heals: lower case, dashes or a MAC inside other text are not it.
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("m3u", mac.lowercase()))
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("m3u", mac.replace(':', '-')))
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("m3u", " $mac"))
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("m3u", "$mac\n"))
    }

    @Test fun onlyM3uHeals() {
        assertEquals(PlaylistKind.XTREAM, PlaylistKind.read("xtream", mac))
        assertEquals(PlaylistKind.XTREAM, PlaylistKind.read("xtream", "user"))
    }

    @Test fun unknownCodeIsM3u() {
        assertEquals(PlaylistKind.M3U, PlaylistKind.read("mystery", ""))
        assertEquals(PlaylistKind.M3U, PlaylistKind.read(null, null))
        assertEquals(PlaylistKind.M3U, PlaylistKind.of("mystery"))
        assertEquals(PlaylistKind.M3U, PlaylistKind.of(null))
    }

    @Test fun codesUnchanged() {
        assertEquals("xtream", PlaylistKind.XTREAM.code)
        assertEquals("m3u", PlaylistKind.M3U.code)
        assertEquals("stalker", PlaylistKind.STALKER.code)
    }

    @Test fun stalkerExtraBlank() {
        assertTrue(StalkerExtra().isBlank)
        assertTrue(StalkerExtra(login = " ").isBlank)
        assertFalse(StalkerExtra(serial = "0123456789ABC").isBlank)
        assertFalse(StalkerExtra(signature = "x").isBlank)
    }
}
