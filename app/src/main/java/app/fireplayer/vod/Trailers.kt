package app.fireplayer.vod

/**
 * A title's trailer: a YouTube video, from Cinemeta's list ([TitleDetails.trailer]). It plays in SmartTube, the YouTube
 * app for TVs ([app.fireplayer.vod.play.SmartTube]); FirePlayer plays nothing from YouTube itself. Pure.
 */
object Trailers {

    /** Whether [s] is a YouTube video's id (11 letters, digits, - and _): nothing else goes into a [link]. */
    fun isId(s: String): Boolean = ID.matches(s)

    /** The address video [id] is opened by. */
    fun link(id: String): String = "https://www.youtube.com/watch?v=$id"

    /**
     * Whether a title page has the Trailer button: the title has a [trailer], SmartTube is on this TV ([app]), and it's
     * not a [kids] profile's (SmartTube has all of YouTube, one Back or search away).
     */
    fun shown(trailer: String?, app: Boolean, kids: Boolean): Boolean = trailer != null && app && !kids

    private val ID = Regex("[A-Za-z0-9_-]{11}")
}
