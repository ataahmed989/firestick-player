package app.fireplayer.vod.play

/**
 * When what a play measured ranks its title's Sources list again ([app.fireplayer.PlayerActivity]'s rememberQuality):
 * as it's first kept in a play (the picture's rate, measured), once more if the file's size comes only after that, and
 * once more if the play then finds its HDR10+ wanting (a frame without it, a broken message: the copy is HDR10 from
 * there); every play, whatever an earlier play kept of the file (its rate and record may have changed since). Main thread.
 */
class MeasuredRerank {
    private var rate = false
    private var size = false
    private var held = 0

    /** Another play began (a copy started, or the same again): its figures rank the list afresh. */
    fun newPlay() {
        rate = false
        size = false
        held = 0
    }

    /**
     * This play just found its HDR10+ wanting ([held]), kept with the copy at once, before any figure may have been:
     * whether the list ranks again now (once a finding).
     */
    fun held(held: Int): Boolean {
        if (held == this.held) return false
        this.held = held
        return true
    }

    /**
     * This play's figures were just kept, the file's size with them or not yet ([sized]), and why its HDR10+ isn't used
     * ([held], [app.fireplayer.player.MediaSpec.hdr10PlusHeld]): whether the list ranks again now.
     */
    fun kept(sized: Boolean, held: Int = 0): Boolean {
        if (rate && (size || !sized) && held == this.held) return false
        rate = true
        if (sized) size = true
        this.held = held
        return true
    }
}
