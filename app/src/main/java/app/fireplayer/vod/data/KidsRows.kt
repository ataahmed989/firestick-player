package app.fireplayer.vod.data

import app.fireplayer.vod.Kind
import app.fireplayer.vod.Page
import app.fireplayer.vod.RowSpec
import app.fireplayer.vod.RowStyle
import app.fireplayer.vod.Source

/**
 * A kids profile's rows (pure). Home, Movies and TV Shows keep the profile's own Continue Watching, My List and Next
 * Episodes (as Settings › Rows has them, filtered by [KidsRules] as they load) and show TMDB's family, animated and kids
 * titles in place of every other row ([browse]). Films come rated G or PG by the query itself ([trusted]); TMDB's
 * discover has no such filter for shows, so each show is checked.
 *
 * Left out: Top 10, Cinemeta's catalogs and genres, the streaming services and Disney+'s brands. Their lists carry no
 * rating, so every card would need a look-up, and most would then be hidden.
 */
object KidsRows {

    private fun discover(kind: Kind, genres: String, without: String? = null) =
        Source.Discover(kind, provider = 0, genres = genres, withoutGenres = without, paged = true, kids = true)

    /** Family films that aren't animated (TMDB's genres 10751, not 16). */
    private val FAMILY_MOVIES = discover(Kind.MOVIE, "10751", "16")
    private val ANIMATED_MOVIES = discover(Kind.MOVIE, "16")
    /** TMDB's Kids genre (10762). */
    private val KIDS_SHOWS = discover(Kind.SERIES, "10762")
    /** Animated and family ("," is and). */
    private val ANIMATED_FAMILY_SHOWS = discover(Kind.SERIES, "16,10751")

    private fun row(key: String, label: String, source: Source) = RowSpec(key, label, RowStyle.POSTER, source)

    /** [page]'s kids rows. The same source on two pages shares its pages and look-ups. */
    fun browse(page: Page): List<RowSpec> = when (page) {
        Page.HOME -> listOf(
            row("home.kids_family_movies", "Family Movies", FAMILY_MOVIES),
            row("home.kids_shows", "Kids Shows", KIDS_SHOWS),
            row("home.kids_animated_movies", "Animated Movies", ANIMATED_MOVIES),
        )
        Page.MOVIES -> listOf(
            row("movies.kids_family", "Family Movies", FAMILY_MOVIES),
            row("movies.kids_animated", "Animated Movies", ANIMATED_MOVIES),
        )
        Page.SHOWS -> listOf(
            row("shows.kids", "Kids Shows", KIDS_SHOWS),
            row("shows.kids_animated_family", "Animated Family Shows", ANIMATED_FAMILY_SHOWS),
        )
    }

    /** The profile's own rows a kids profile keeps: Continue Watching, My List and Next Episodes (the library's). */
    fun keeps(source: Source): Boolean =
        source is Source.ContinueWatching || source is Source.MyList || source is Source.MyListOf || source is Source.NextEpisodes

    /** A kids profile's rows on [page]: the library rows of [normal] (Settings › Rows', in order), then [browse]'s. */
    fun rows(page: Page, normal: List<RowSpec>): List<RowSpec> = normal.filter { keeps(it.source) } + browse(page)

    /** Whether a row's titles pass by its query alone: a kids row of films (rated G or PG by the query). */
    fun trusted(source: Source): Boolean = source is Source.Discover && source.kids && source.kind == Kind.MOVIE

    /** Where a kids profile's header takes its [kind]'s titles from. */
    fun headerSource(kind: Kind): Source.Discover = if (kind == Kind.MOVIE) FAMILY_MOVIES else KIDS_SHOWS
}
