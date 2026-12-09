package app.fireplayer.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Live TV search leaves out what the guide leaves out, by the viewer's group choices as they stand now. */
class LiveSearchVisibleTest {

    @Test fun `a group hidden and shown again is found again`() {
        val rule = LiveSearch.VISIBLE
        // Hidden is what Manage groups set last: the group's own row in group_pref, as the guide's lists read it.
        assertTrue(rule.contains("SELECT 1 FROM group_pref gp WHERE gp.playlist_id = c.playlist_id AND gp.group_id = c.group_id AND gp.hidden = 1"))
        // Version 5 kept "hidden" on the provider's group row (channel_group.blocked). Version 6 copied it to group_pref
        // and left it set, so a group hidden then and shown since still has it: never read.
        assertFalse(rule.contains("channel_group"))
        assertFalse(rule.contains("blocked = 1"))
    }

    @Test fun `blocked channels and hidden groups stay out`() {
        val rule = LiveSearch.VISIBLE
        assertTrue(rule.startsWith("c.blocked = 0 AND "))
        assertTrue(rule.contains("c.group_id IS NULL OR NOT EXISTS"))
    }
}
