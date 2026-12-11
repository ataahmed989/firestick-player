package app.fireplayer.live.ui

/**
 * The live picture on the app's pages (automatic picture-in-picture; Design-References/search-pip-2026-11-19/
 * DECISIONS.md, the user's answers, and those of 2026-12-11): its rules, without Android, so they're unit-tested.
 *
 * - Leaving a playing channel on Live TV for any other page keeps it playing there, top right, in the same place on
 *   every page however far it scrolls ([keepsPicture], [spot]): in Recent channels' place on Home, Movies, TV Shows,
 *   My List and a service's or studio's page, and where Search has always had it on Search and Settings. Going back to
 *   Live TV carries on with it in the guide's miniature ([whenGoingTo]); opening a title closes it. Settings ›
 *   Picture-in-picture can switch it off ([keepOnLeavingLive]): leaving Live TV then stops the channel, as before.
 * - Recent channels shows on Home, Movies and TV Shows only ([recentChannels]).
 * - The slim strip under the picture (the channel and programme, Volume, Full screen and Close) shows only while one
 *   of its buttons has focus ([stripShown]). Focus arrives on Volume ([ARRIVES_ON]); the arrows move along the
 *   buttons, and out of the strip Left from Volume and Down from any ([step]).
 * - Back from the strip goes back to where focus was on the page; Back held anywhere on the page while the picture
 *   plays opens it full screen on Live TV ([back]).
 * - Close stops the channel; on Home, Recent channels comes back with focus on its first channel ([focusAfterClose]).
 */
object PipRules {

    /** The app's pages (the rail's tabs). */
    enum class Page { SEARCH, HOME, MOVIES, TV_SHOWS, MY_LIST, LIVE, SETTINGS }

    /** Whether [page] shows the live picture: every page but Live TV itself (which has it in its guide). */
    fun keepsPicture(page: Page): Boolean = page != Page.LIVE

    /** Where the picture is on a page. */
    enum class Spot {
        /** In Recent channels' place, beside the banner (narrowed beside it). */
        TOP_RIGHT,
        /** Where Search has it, at the top right above the bar. */
        SEARCH,
    }

    fun spot(page: Page): Spot = if (page == Page.SEARCH || page == Page.SETTINGS) Spot.SEARCH else Spot.TOP_RIGHT

    /**
     * Recent channels, at the top right of Home, Movies and TV Shows (not a service's or a studio's page,
     * [servicePage]): only where Live TV can be reached ([liveShown]: not a kids profile's hidden Live TV) and
     * Settings › Picture-in-picture › Recent channels is on ([liveOnHome]); off, the page's banner is across it.
     */
    fun recentChannels(page: Page, servicePage: Boolean, liveShown: Boolean, liveOnHome: Boolean): Boolean =
        !servicePage && (page == Page.HOME || page == Page.MOVIES || page == Page.TV_SHOWS) && homeCorner(liveShown, liveOnHome)

    /** How a page's banner meets the live picture's window at the top right ([banner]). */
    enum class Banner {
        /** It narrows beside the window, as beside Recent channels. */
        NARROWS,
        /** It keeps its whole width, the window over its right part. */
        UNDER,
        /** The page has no banner. */
        NONE,
    }

    /**
     * How [page]'s banner meets the live picture (the user's request of 2026-12-11): Home's, Movies' and TV Shows' (a
     * Continue Watching row right under it) narrow beside its window, Recent channels shown or not; My List's, a
     * service's and a studio's ([servicePage]) keep their whole width under it. Search, Settings and Live TV have none.
     */
    fun banner(page: Page, servicePage: Boolean): Banner = when {
        page == Page.SEARCH || page == Page.SETTINGS || page == Page.LIVE -> Banner.NONE
        servicePage || page == Page.MY_LIST -> Banner.UNDER
        else -> Banner.NARROWS
    }

    /** Recent channels can show at all: Live TV can be reached ([liveShown]) and the setting is on ([liveOnHome]). */
    fun homeCorner(liveShown: Boolean, liveOnHome: Boolean): Boolean = liveShown && liveOnHome

    /**
     * Leaving Live TV for [to]: whether the channel carries on there in the picture. Only with the setting on
     * ([enabled]), a channel [playing] in the one live player (Multiview's pictures never follow: it ends as Live TV
     * is left) and a page that shows the picture. A channel the viewer [paused] doesn't follow either: it would sit
     * still in the corner with nothing there to start it again (the strip has no Play, and Play/Pause isn't Home's),
     * so it stops, remembered, as leaving Live TV always did.
     */
    fun keepOnLeavingLive(enabled: Boolean, to: Page, playing: Boolean, multiview: Boolean, paused: Boolean): Boolean =
        enabled && playing && !paused && !multiview && keepsPicture(to)

    /** What the picture does as the viewer goes to another page while it plays. */
    enum class Move {
        /** It goes along (every page but Live TV). */
        KEEP,
        /** Live TV: the channel carries on in the guide's miniature, with its sound. */
        LIVE,
    }

    fun whenGoingTo(to: Page): Move = if (to == Page.LIVE) Move.LIVE else Move.KEEP

    /** The strip's buttons, left to right. */
    enum class Button { VOLUME, FULL_SCREEN, CLOSE }

    /** Focus coming to the picture lands here (the user's answer 3). */
    val ARRIVES_ON = Button.VOLUME

    /** The strip shows only while focus is on one of its buttons (eased in and out). */
    fun stripShown(focusInStrip: Boolean): Boolean = focusInStrip

    enum class Arrow { LEFT, RIGHT, UP, DOWN }

    /** Where an arrow on one of the strip's buttons goes. */
    sealed class Step {
        /** Another of the strip's buttons. */
        data class To(val button: Button) : Step()
        /** Out of the strip to the left: back to where focus came from (the banner's Details, Search's bin). */
        object OutLeft : Step()
        /** Out of the strip downwards: the page under the picture (Home's first row; Search's results or history). */
        object OutDown : Step()
        /** Nowhere: focus stays (Up, and Right from the last button). */
        object Stay : Step()
    }

    fun step(from: Button, arrow: Arrow): Step = when (arrow) {
        Arrow.LEFT -> if (from.ordinal == 0) Step.OutLeft else Step.To(Button.entries[from.ordinal - 1])
        Arrow.RIGHT -> Button.entries.getOrNull(from.ordinal + 1)?.let { Step.To(it) } ?: Step.Stay
        Arrow.UP -> Step.Stay
        Arrow.DOWN -> Step.OutDown
    }

    /** What a Back does while the picture is on the page. */
    enum class BackAct {
        /** Not the picture's: the page's own Back (or the shell's) as usual. */
        PAGE,
        /** Focus goes back to where it was on the page before the strip. */
        RETURN_FOCUS,
        /** The picture opens full screen on Live TV. */
        FULL_SCREEN,
    }

    /**
     * A Back on a page with the picture: [held] (it has repeated, the remote's Back held down), [inStrip] (focus on
     * the strip), [playing] (the picture is on the page) and [pageInFront] (nothing over the page: no title page, See
     * all, small window or settings window, and the press didn't just close one).
     */
    fun back(held: Boolean, inStrip: Boolean, playing: Boolean, pageInFront: Boolean): BackAct = when {
        held && playing && pageInFront -> BackAct.FULL_SCREEN
        !held && inStrip && playing -> BackAct.RETURN_FOCUS
        else -> BackAct.PAGE
    }

    /** Where focus goes after Close. */
    enum class AfterClose {
        /** Home, Movies, TV Shows: Recent channels takes the picture's place, its first channel focused. */
        FIRST_RECENT,
        /** The other pages: back to where it came from (Search's bin, the banner's Details), else the page's first place. */
        WHERE_IT_WAS,
    }

    fun focusAfterClose(page: Page): AfterClose =
        if (page == Page.HOME || page == Page.MOVIES || page == Page.TV_SHOWS) AfterClose.FIRST_RECENT else AfterClose.WHERE_IT_WAS

    /**
     * Whether the picture shows on its page now, rather than playing on under the page's wallpaper (its sound on as it
     * was): only while its box is on screen and nothing covers it ([covered]: a title page, See all, the settings
     * window), and, where the screen can't move a picture with the page ([canFollow] false: Android 6 and older), only
     * while the page is at rest at its top ([shift] 0).
     */
    fun pictureShows(covered: Boolean, shift: Float, canFollow: Boolean): Boolean =
        !covered && (canFollow || shift == 0f)

    /** The picture starts with its sound off when Settings › Picture-in-picture › Start with sound is off. */
    fun mutedAtStart(startWithSound: Boolean): Boolean = !startWithSound

    /**
     * A setting changed while the picture plays on [page]: whether it stops now. Off, Keep live TV playing stops it
     * anywhere ([keep]); Recent channels on or off stops nothing (the picture keeps its place either way). Nothing else
     * is touched: a channel on Live TV itself, or in the player, isn't the picture's.
     */
    @Suppress("UNUSED_PARAMETER")
    fun stopsAfterChange(pipOn: Boolean, page: Page, keep: Boolean): Boolean = pipOn && !keep

    // Settings › Picture-in-picture: its rows and their defaults.
    /** Recent channels at the top right of Home, Movies and TV Shows: on, as Home's always was. */
    const val HOME_LABEL = "Recent channels on Home, Movies and TV Shows"
    const val HOME_DEFAULT = true
    const val KEEP_LABEL = "Keep live TV playing on other pages"
    const val SOUND_LABEL = "Start with sound"
    const val KEEP_DEFAULT = true
    const val SOUND_DEFAULT = true
}
