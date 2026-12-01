package app.fireplayer.playback

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveEventsTest {

    @Test fun cuesAloneDoesNotPublish() = assertFalse(LiveEvents.publishes(Player.EVENT_CUES))

    @Test fun metadataAloneDoesNotPublish() = assertFalse(LiveEvents.publishes(Player.EVENT_METADATA))

    @Test fun stateAndLoadingAndTracksPublish() {
        for (t in listOf(
            Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_IS_LOADING_CHANGED,
            Player.EVENT_TRACKS_CHANGED, Player.EVENT_VIDEO_SIZE_CHANGED, Player.EVENT_PLAYER_ERROR, Player.EVENT_TIMELINE_CHANGED,
        )) assertTrue("$t", LiveEvents.publishes(t))
    }

    @Test fun unknownTypePublishes() = assertTrue(LiveEvents.publishes(99))
}
