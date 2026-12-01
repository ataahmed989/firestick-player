package app.fireplayer.playback

import androidx.media3.common.Player

/**
 * Which of a live player's events change what the screen is told ([PlayerHost.Status], a Multiview picture). Captions
 * and timed metadata arrive many times a second on some channels and change nothing there (captions go to the screen
 * on their own path), so a batch holding only those publishes nothing. Pure.
 */
object LiveEvents {
    fun publishes(type: Int): Boolean = type != Player.EVENT_CUES && type != Player.EVENT_METADATA
}
