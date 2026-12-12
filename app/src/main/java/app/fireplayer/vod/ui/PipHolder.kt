package app.fireplayer.vod.ui

import android.graphics.RectF

/**
 * A page the live picture can be on ([app.fireplayer.live.ui.PipRules]): a film page ([VodPage]) or the Settings tab
 * ([SettingsPip]). The shell puts the picture where the page says, in the pages' frame, and tells it what plays.
 */
interface PipHolder {
    /** The picture comes to this page ([on]) or goes; [muted]: its sound is off. */
    fun setPip(on: Boolean, muted: Boolean)

    /** The picture leaves this page; focus on its strip moves first ([closed]: its Close). */
    fun pipOff(closed: Boolean)

    fun pipMuted(muted: Boolean)

    /** The channel's [name] and what's on it now, for the strip. */
    fun pipInfo(name: String, programme: String?)

    /** Where the picture goes, in this page's coordinates; null while it isn't here. */
    fun pipSpot(): RectF?

    /** [pipSpot] into [out], nothing made; false while the picture isn't here. */
    fun pipSpotNow(out: RectF): Boolean

    /** The picture's corners. */
    fun pipRadius(): Float

    /** Something covers the picture's place, or the page is hidden: it plays on unseen. */
    fun pipCovered(): Boolean

    /** Whether a held Back here is the picture's (full screen): the page itself is in front. */
    fun pipInFront(): Boolean

    /** A short notice about the picture's channel (where the page has a place for one). */
    fun showNotice(text: String)
}
