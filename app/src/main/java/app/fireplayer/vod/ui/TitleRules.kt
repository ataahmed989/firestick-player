package app.fireplayer.vod.ui

import app.fireplayer.ui.InfoPods
import app.fireplayer.vod.Callout
import app.fireplayer.vod.Card
import app.fireplayer.vod.Day
import app.fireplayer.vod.Episode
import app.fireplayer.vod.EpisodeRef
import app.fireplayer.vod.KidsVerdict
import app.fireplayer.vod.Kind
import app.fireplayer.vod.LastPlayed
import app.fireplayer.vod.PlayAction
import app.fireplayer.vod.PlayTarget
import app.fireplayer.vod.Position
import app.fireplayer.vod.Season
import app.fireplayer.vod.Title
import app.fireplayer.vod.TitleDetails
import app.fireplayer.vod.data.Captions
import kotlin.math.roundToInt

/**
 * What the title page says (pure, unit-tested; design-brief.md §6.4 and Design-References/redesign-2026-11-19): its
 * facts (one info pod each, or as one line) and the one callout after them, the short cast line, the Play button's
 * words for a film or a show, the season dropdown's seasons, an episode's two lines and the facts while an episode is
 * chosen, Details' facts, and where the D-pad goes inside the action column and between the page's parts.
 * Dates are the [Day]s the data gives (an episode's US air date); [thisYear] decides whether a date says its year.
 */
internal object TitleRules {

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    // ---- Words for numbers and dates ----

    /** "2h 47m", "1h", "47m"; null for none. */
    fun runtime(minutes: Int?): String? {
        if (minutes == null || minutes <= 0) return null
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    /** "Oct 5, 2013". */
    fun dayText(d: Day): String = "${MONTHS[(d.month - 1).coerceIn(0, 11)]} ${d.day}, ${d.year}"

    /** "Dec 3" this year, "Jan 7, 2027" another. */
    fun shortDay(d: Day, thisYear: Int): String =
        if (d.year == thisYear) "${MONTHS[(d.month - 1).coerceIn(0, 11)]} ${d.day}" else dayText(d)

    // ---- The header ----

    /**
     * The facts line, the parts that exist. A film: "2024 · 2h 47m · ★ 8.4 · PG-13 · Action, Adventure, Drama"; a show:
     * "2012–2014 · 4 seasons · Ended · ★ 8.3 · TV-Y7 · Animation, Action, Adventure". The age rating is TMDB's only.
     */
    fun facts(d: TitleDetails): String = InfoPods.Fact.line(factList(d, genresApart = false))

    /**
     * The facts line's facts ([facts]), one info pod each, in its order: the rating a star and its number ("8.4"), the
     * parental rating the details window's badge ("PG-13"), then each genre a pod of its own ("Action", "Adventure",
     * "Drama"), as the owner's concept art has them; [genresApart] false: the genres together in one, as the line has
     * them ("Action, Adventure, Drama").
     */
    fun factList(d: TitleDetails, genresApart: Boolean = true): List<InfoPods.Fact> {
        val t = d.title
        val out = ArrayList<InfoPods.Fact>()
        fun add(words: String?, star: Boolean = false, badge: Boolean = false) {
            if (!words.isNullOrBlank()) out += InfoPods.Fact(if (badge) words.trim() else words, star, badge)
        }
        add(t.year)
        if (t.kind == Kind.MOVIE) {
            add(runtime(d.runtimeMin))
        } else {
            val n = d.seasonCount
            add(if (n <= 0) null else if (n == 1) "1 season" else "$n seasons")
            add(d.status?.takeIf { it.equals("Ended", ignoreCase = true) }?.let { "Ended" })
        }
        add(t.imdbRating, star = true)
        // The parental rating: the details window's badge.
        add(d.ageRating, badge = true)
        val genres = t.genres.filter { it.isNotBlank() }.take(MAX_GENRES)
        if (genresApart) genres.forEach { add(it) } else add(genres.joinToString(", "))
        return out
    }

    /**
     * "Starring A, B, C · Director D" (a film) or "· Created by …" (a show); the parts that exist. The page no longer
     * shows this line (all the cast and crew are in ⋯ › Details); it stays as the short form, checked against the
     * research's fixtures.
     */
    fun castLine(d: TitleDetails): String {
        val cast = d.cast?.value.orEmpty().filter { it.isNotBlank() }.take(CAST_SHOWN)
        val starring = cast.takeIf { it.isNotEmpty() }?.let { "Starring ${it.joinToString(", ")}" }
        val crew = if (d.title.kind == Kind.MOVIE) {
            val dirs = d.directors?.value.orEmpty().filter { it.isNotBlank() }.take(CREW_SHOWN)
            when (dirs.size) {
                0 -> null
                1 -> "Director ${dirs[0]}"
                else -> "Directors ${dirs.joinToString(", ")}"
            }
        } else {
            d.creators?.value.orEmpty().filter { it.isNotBlank() }.take(CREW_SHOWN).takeIf { it.isNotEmpty() }
                ?.let { "Created by ${it.joinToString(", ")}" }
        }
        return listOfNotNull(starring, crew).joinToString(" · ")
    }

    /** The whole story (the header shows 3 lines of it). */
    fun story(d: TitleDetails): String = d.story?.value?.trim().orEmpty()

    /** The words of the one callout, which the repository's [app.fireplayer.vod.data.Callouts.choose] picks. */
    fun calloutText(c: Callout, thisYear: Int): String = when (c) {
        is Callout.Top10 -> "#${c.rank} in Top 10 this week"
        Callout.Watched -> "✓ Watched"
        Callout.WatchedAll -> "✓ Watched all"
        Callout.NewEpisodes -> "New episodes"
        is Callout.UpToDate -> {
            val day = c.next.day?.let { " airs ${shortDay(it, thisYear)}" } ?: " coming"
            "Up to date · ${episodeCode(c.next.ref)}$day"
        }
        is Callout.Oscars -> c.text
    }

    /** Whether every aired regular episode is watched (and at least one has aired): "✓ Watched all". */
    fun allWatched(episodes: List<Episode>, now: Long, watched: (Episode) -> Boolean): Boolean {
        val aired = episodes.filter { it.season > 0 && it.aired(now) }
        return aired.isNotEmpty() && aired.all(watched)
    }

    // ---- The Play button ----

    /**
     * Play's words and state: dimmed and passed by when it can't play yet; [restart] offers Play from beginning.
     * [label] is what the pill says. [compact] is a shorter way to say it, for words wider than the action column has
     * room for ([fitWords]: a pill's words are never cut short). [says] is what's read out: [label], with what the pill
     * leaves to its progress line (an episode's time left).
     */
    data class Play(
        val label: String,
        val progress: Float? = null,
        val enabled: Boolean = true,
        val restart: Boolean = false,
        val compact: String = label,
        val says: String = label,
    )

    /**
     * A film's Play: "Play", "Resume · 42m left" (FirePlayer 1.0: a position past 30 s and not in the last 3 minutes,
     * [LastPlayed.resumable]) with its progress line, or "Coming Mar 6" when it isn't out ([TitleDetails.isOut]).
     */
    fun filmPlay(d: TitleDetails, last: LastPlayed?, now: Long, thisYear: Int): Play {
        if (!d.isOut(now, thisYear)) return Play(coming(d, thisYear), enabled = false)
        if (last != null && last.resumable) {
            val left = last.position.leftMs?.let { Captions.left(it) }
            return Play(listOfNotNull("Resume", left).joinToString(" · "), last.position.fraction, restart = true, compact = "Resume")
        }
        return Play("Play")
    }

    /**
     * The Play a kids profile's title page shows in place of its own ([KidsVerdict]): null (still checking) "Checking…";
     * ALLOWED none (the title's own Play); DENIED "Not available in a kids profile"; UNKNOWN (it couldn't be checked)
     * "Can't check this title right now". Each is dimmed and plays nothing.
     */
    fun kidsPlay(v: KidsVerdict?): Play? = when (v) {
        null -> Play("Checking…", enabled = false, says = "Checking this title for a kids profile")
        KidsVerdict.ALLOWED -> null
        KidsVerdict.DENIED -> Play("Not available in a kids profile", enabled = false, compact = "Not for kids")
        KidsVerdict.UNKNOWN -> Play("Can't check this title right now", enabled = false, compact = "Can't check")
    }

    /** A pill's words as they fit its column: [words], at the buttons' size or ([small]) a size down. */
    data class Fit(val words: String, val small: Boolean)

    /**
     * What a pill of the action column shows, with [room] for its words and [width] measuring them at the buttons'
     * size: [full] when it fits, else [compact]; only words wider than the room in both forms step a size down. So no
     * state's words are cut short, and every pill keeps the one size.
     */
    fun fitWords(full: String, compact: String, room: Float, width: (String) -> Float): Fit = when {
        width(full) <= room -> Fit(full, small = false)
        compact != full && width(compact) <= room -> Fit(compact, small = false)
        else -> Fit(compact, small = true)
    }

    /**
     * The Play pill's words while it waits for the add-ons: "Waiting · 9 s", from the wait's own words ("Waiting for
     * MediaFusion · 9 s"), which the source line shows whole with each add-on's state.
     */
    fun waitWords(label: String): String {
        val at = label.lastIndexOf(SEP)
        return if (at < 0) "Waiting" else "Waiting" + label.substring(at)
    }

    /** Where the quieter part of a button's words starts ("Sources · 18": the dot and the count), or -1 for none. */
    fun quietFrom(label: String): Int = label.indexOf(SEP)

    private const val SEP = " · "

    /** "Coming Mar 6", "Coming Mar 6, 2027", "Coming 2027", or "Coming soon". */
    fun coming(d: TitleDetails, thisYear: Int): String {
        d.released?.let { return "Coming ${shortDay(it, thisYear)}" }
        d.title.year?.take(4)?.toIntOrNull()?.let { return "Coming $it" }
        return "Coming soon"
    }

    /**
     * A show's Play: "Play S1 E1", "Resume S2 E5" (with Play from beginning: this episode again; its time left is the
     * pill's progress line, the episode's pod and, read out, "Resume S2 E5 · 12m left"), "Play S2 E6", "Watch again ·
     * S1 E1"; "Coming Nov 20" when no episode has aired; "Play" while the episodes aren't known.
     * Listed with Specials only ([playTarget] never starts one): "Play" dimmed and passed by, as Sources is left out;
     * the specials play from their cards.
     */
    fun showPlay(d: TitleDetails, target: PlayTarget?, thisYear: Int): Play {
        if (target == null) {
            if (d.episodes.isEmpty()) return Play("Play")
            val first = d.episodes.filter { it.season > 0 }.minWithOrNull(compareBy({ it.season }, { it.episode }))
                ?: return Play("Play", enabled = false)
            val day = first.day?.let { "Coming ${shortDay(it, thisYear)}" } ?: "Coming soon"
            return Play(day, enabled = false)
        }
        val code = episodeCode(target.episode.ref)
        return when (target.action) {
            PlayAction.PLAY -> Play("Play $code")
            PlayAction.WATCH_AGAIN -> Play("Watch again · $code", compact = "Watch again")
            PlayAction.RESUME -> {
                val left = target.position?.leftMs?.let { Captions.left(it) }
                Play(
                    "Resume $code", target.position?.fraction, restart = true,
                    says = listOfNotNull("Resume $code", left).joinToString(" · "),
                )
            }
        }
    }

    // ---- Seasons and episodes ----

    /** "Season 2", "Specials". */
    fun seasonLabel(number: Int): String = if (number == 0) "Specials" else "Season $number"

    /** The dropdown's seasons in order: the regular ones, then Specials last (sorted again to be sure). */
    fun seasonOrder(seasons: List<Season>): List<Season> =
        seasons.sortedWith(compareBy({ it.number == 0 }, { it.number }))

    /** The season dropdown shows only when there's more than one to choose (a season plus Specials is two). */
    fun showsSeasonPicker(seasons: List<Season>): Boolean = seasons.size > 1

    /** "S2 E5"; a special "Special 3". */
    fun episodeCode(ref: EpisodeRef): String = if (ref.season == 0) "Special ${ref.episode}" else "S${ref.season} E${ref.episode}"

    /** The episode card's first line: "E5" (blue) then " · Peacekeepers". */
    fun episodeNumber(ref: EpisodeRef): String = "E${ref.episode}"

    fun episodeNameAfterNumber(ref: EpisodeRef): String = ref.name?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()

    fun episodeLine1(ref: EpisodeRef): String = episodeNumber(ref) + episodeNameAfterNumber(ref)

    /** Minutes for "23m": the length playback found (when it has one), else the show's usual episode length. */
    private fun minutesOf(ep: Episode, position: Position?): Int? =
        position?.durationMs?.takeIf { it > 0 }?.let { (it / 60_000.0).roundToInt() } ?: ep.runtimeMin

    /** The card's second line: "23m · Oct 5, 2013"; not aired: "Airs Dec 3". */
    fun episodeMeta(ep: Episode, position: Position?, now: Long, thisYear: Int): String {
        if (!ep.aired(now)) return airs(ep, thisYear)
        return listOfNotNull(runtime(minutesOf(ep, position)), ep.day?.let { dayText(it) }).joinToString(" · ")
    }

    /** "Airs Dec 3", "Airs Jan 7, 2027", or "Not aired yet" with no date. */
    fun airs(ep: Episode, thisYear: Int): String = ep.day?.let { "Airs ${shortDay(it, thisYear)}" } ?: "Not aired yet"

    /** The facts line while an episode card is chosen: "S2 E5 · Peacekeepers · 23m · Oct 5, 2013 · 12m left". */
    fun episodeFacts(ep: Episode, position: Position?, now: Long, thisYear: Int): String =
        InfoPods.Fact.line(episodeFactList(ep, position, now, thisYear))

    /** The facts while an episode card is chosen ([episodeFacts]), one info pod each, in their order. */
    fun episodeFactList(ep: Episode, position: Position?, now: Long, thisYear: Int): List<InfoPods.Fact> {
        val aired = ep.aired(now)
        val left = position?.takeIf { aired && it.resumable }?.leftMs?.let { Captions.left(it) }
        return listOfNotNull(
            episodeCode(ep.ref),
            ep.name.takeIf { it.isNotBlank() },
            if (aired) runtime(minutesOf(ep, position)) else null,
            if (aired) ep.day?.let { dayText(it) } else airs(ep, thisYear),
            left,
        ).map { InfoPods.Fact(it) }
    }

    /**
     * An episode's card ([app.fireplayer.vod.RowStyle.EPISODE]): its id as the card's title id (focus is kept by it),
     * its still, how far it was watched (a bar while it can be resumed), ✓ when watched, NEW when it aired in the last
     * 7 days, dimmed when it hasn't aired.
     */
    fun episodeCard(show: Title, ep: Episode, watched: Boolean, position: Position?, now: Long, thisYear: Int): Card {
        val aired = ep.aired(now)
        val progress = position?.takeIf { aired && !watched && it.resumable }?.fraction
        return Card(
            title = Title(ep.id, Kind.SERIES, ep.name, background = show.background),
            progress = progress,
            caption = episodeMeta(ep, position, now, thisYear),
            episode = ep.ref,
            badge = if (ep.isNew(now)) VodSizes.NEW_BADGE else null,
            picture = ep.still,
            watched = watched,
            playable = aired,
        )
    }

    /** The card focus goes to in a season's [episodes]: the Play target when it's there, else the first. */
    fun focusIndex(episodes: List<Episode>, target: Episode?): Int =
        episodes.indexOfFirst { target != null && it.id == target.id }.coerceAtLeast(0)

    /** The season the page opens on: the Play target's, else the first regular one, else the first. */
    fun openingSeason(seasons: List<Season>, target: Episode?): Int? {
        if (target != null && seasons.any { it.number == target.season }) return target.season
        return seasons.firstOrNull { it.number > 0 }?.number ?: seasons.firstOrNull()?.number
    }

    // ---- Details (⋯ › Details, a SidePanel window) ----

    /**
     * The line pinned under Details' title, the parts that exist: a film "2009 • 2h 42m"; a show "2017–2019 • 3 seasons
     * • 48 min per episode".
     */
    fun detailsLine(d: TitleDetails): String {
        val year = d.title.year?.takeIf { it.isNotBlank() }
        val parts = if (d.title.kind == Kind.MOVIE) {
            listOf(year, runtime(d.runtimeMin))
        } else {
            val n = d.seasonCount
            listOf(year, if (n <= 0) null else if (n == 1) "1 season" else "$n seasons", perEpisode(d.runtimeMin))
        }
        return parts.filterNotNull().joinToString(app.fireplayer.ui.DetailsLook.SEP)
    }

    /** A show's usual episode length: "48 min per episode", "1h 2m per episode"; null for none. */
    fun perEpisode(minutes: Int?): String? {
        if (minutes == null || minutes <= 0) return null
        return (if (minutes < 60) "$minutes min" else runtime(minutes)) + " per episode"
    }

    /** The parental rating's badge beside Details' title ("TV-14", "PG-13"): TMDB's US rating; null when it has none. */
    fun ratingBadge(d: TitleDetails): String? = d.ageRating?.trim()?.takeIf { it.isNotEmpty() }

    /** One of Details' cast: a name, and the portrait TMDB has of them (null: none). */
    data class Person(val name: String, val picture: String?)

    /** Details' cast, in billing order, at most [DETAILS_CAST] (three rows of three), each with its portrait if any. */
    fun detailsCast(d: TitleDetails): List<Person> {
        val names = d.cast?.value.orEmpty()
        // Portraits pair with the names only when there's one place for each.
        val pictures = d.castPictures.takeIf { it.size == names.size }
        return names.indices
            .mapNotNull { i -> names[i].trim().takeIf { it.isNotEmpty() }?.let { Person(it, pictures?.get(i)?.takeIf { p -> p.isNotBlank() }) } }
            .distinctBy { it.name }
            .take(DETAILS_CAST)
    }

    /** The initials drawn in a portrait's circle when TMDB has no portrait: "Rhenzy Feliz" → "RF", "Zendaya" → "Z". */
    fun initials(name: String): String {
        val words = name.split(' ').mapNotNull { w -> w.firstOrNull { it.isLetter() } }
        return when (words.size) {
            0 -> ""
            1 -> words[0].uppercase()
            else -> "${words.first().uppercase()}${words.last().uppercase()}"
        }
    }

    /**
     * Details' facts, the ones that exist, as label and value. A show: First aired, Genres, Status, IMDb, Country or
     * Countries, Language, Awards; a film: Released, Genres, IMDb, Country or Countries, Language, Awards. Its year,
     * length, seasons and rating are on the lines above, not again here.
     */
    fun detailsFacts(d: TitleDetails): List<Pair<String, String>> {
        val t = d.title
        val show = t.kind == Kind.SERIES
        val out = ArrayList<Pair<String, String>>()
        d.released?.let { out += (if (show) "First aired" else "Released") to dayText(it) }
        t.genres.map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { out += "Genres" to it.joinToString(", ") }
        if (show) d.status?.trim()?.takeIf { it.isNotEmpty() }?.let { out += "Status" to it }
        t.imdbRating?.trim()?.takeIf { it.isNotEmpty() }?.let { out += "IMDb" to "★ $it" }
        d.country?.trim()?.takeIf { it.isNotEmpty() }?.let { c ->
            out += (if (c.split(',').count { it.isNotBlank() } > 1) "Countries" else "Country") to c
        }
        d.language?.trim()?.takeIf { it.isNotEmpty() }?.let { out += "Language" to it }
        d.awards?.let { awardsText(it) }?.let { out += "Awards" to it }
        return out
    }

    /**
     * Details' production, the ones that exist: a film's Director(s), Writer(s) and Studio(s); a show's Creator(s) and
     * Original network(s). Names each once, at most [CREW_LISTED] of each.
     */
    fun detailsProduction(d: TitleDetails): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun add(one: String, many: String, names: List<String>?) {
            val list = names.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(CREW_LISTED)
            if (list.isNotEmpty()) out += (if (list.size == 1) one else many) to list.joinToString(", ")
        }
        if (d.title.kind == Kind.MOVIE) {
            add("Director", "Directors", d.directors?.value)
            add("Writer", "Writers", d.writers?.value)
            add("Studio", "Studios", d.studios)
        } else {
            add("Creator", "Creators", d.creators?.value)
            add("Original network", "Original networks", d.networks)
        }
        return out
    }

    /**
     * Cinemeta's awards line, tidied: "Won 2 Oscars. 126 wins & 375 nominations total" → "Won 2 Oscars • 126 wins & 375
     * nominations"; null when blank.
     */
    fun awardsText(awards: String): String? {
        val parts = awards.split(". ").map { p ->
            p.trim().removeSuffix(".").trim().let { if (it.endsWith(" total")) it.removeSuffix(" total").trim() else it }
        }.filter { it.isNotEmpty() }
        return parts.joinToString(app.fireplayer.ui.DetailsLook.SEP).ifEmpty { null }
    }

    // ---- Where the D-pad goes ----

    enum class Dir { UP, DOWN, LEFT, RIGHT }

    /** The action column's rows, top to bottom: the pills one under another, then the circles side by side. */
    private val COLUMN: List<List<TitleButtons.Which>> = listOf(
        listOf(TitleButtons.Which.PLAY),
        listOf(TitleButtons.Which.RESTART),
        listOf(TitleButtons.Which.SOURCES),
        listOf(TitleButtons.Which.MY_LIST, TitleButtons.Which.TRAILER, TitleButtons.Which.MORE),
    )

    /**
     * The button a D-pad press leads to inside the action column, from [from]: Up and Down to the nearest row above or
     * below with a button that [can] take focus (its first one), Left and Right along the circles' row. Buttons a title
     * doesn't have, and Play while it can't play, are passed by. Null: the press leaves the column (the page says where
     * to: [next], [toRail]).
     */
    fun buttonStep(from: TitleButtons.Which, dir: Dir, can: (TitleButtons.Which) -> Boolean): TitleButtons.Which? {
        val row = COLUMN.indexOfFirst { from in it }
        if (row < 0) return null
        val at = COLUMN[row].indexOf(from)
        return when (dir) {
            Dir.LEFT -> COLUMN[row].take(at).lastOrNull(can)
            Dir.RIGHT -> COLUMN[row].drop(at + 1).firstOrNull(can)
            Dir.UP -> (row - 1 downTo 0).firstNotNullOfOrNull { r -> COLUMN[r].firstOrNull(can) }
            Dir.DOWN -> (row + 1 until COLUMN.size).firstNotNullOfOrNull { r -> COLUMN[r].firstOrNull(can) }
        }
    }

    /**
     * The page's parts: the action column on the left; right of it a show's season dropdown above its episode pods, or
     * a film's More Like This; a show's More Like This under them all.
     */
    enum class Part { BUTTONS, SEASON, EPISODES, MORE }

    /** Which parts a page has now. */
    data class Parts(val season: Boolean, val episodes: Boolean, val more: Boolean)

    /**
     * More Like This known [sinceOpen] ms after the page was first shown: how long it waits before its cards are laid out
     * and their posters asked for, ms (0: at once). Known within the page's first frames (fetched ahead while the card
     * was rested on, or kept from before), it waits until [VodSizes.MORE_AFTER_OPEN_MS], as it did when it came from the
     * network: its cards and posters don't land in the frames that first draw the page and send its backdrop to the
     * graphics chip. Not while focus waits to go back into the row ([restoring]: a page made again), nor once the row
     * shows (a fresh answer after a kept one).
     */
    fun moreWait(sinceOpen: Long, restoring: Boolean = false, shown: Boolean = false): Long =
        if (restoring || shown) 0L else (VodSizes.MORE_AFTER_OPEN_MS - sinceOpen).coerceAtLeast(0L)

    /**
     * Where a D-pad press leads from the edge of [from] (out of the column; Up or Down from a row; Left from a row's
     * first card), as the page is laid out. Null: nowhere (the press is used up), or the rail ([toRail]).
     * - The column: Right to the episodes (a show; the dropdown if it has no pods yet) or More Like This (a film);
     *   Down to a show's More Like This.
     * - The dropdown: Down to the episodes, Left to the column.
     * - The episodes: Up to the dropdown, Down to More Like This, Left to the column.
     * - More Like This: a show's goes Up to the episodes (or the column); a film's goes Left to the column.
     */
    fun next(from: Part, dir: Dir, has: Parts, isShow: Boolean): Part? = when (from) {
        Part.BUTTONS -> when (dir) {
            Dir.RIGHT -> when {
                !isShow -> if (has.more) Part.MORE else null
                has.episodes -> Part.EPISODES
                has.season -> Part.SEASON
                else -> null
            }
            Dir.DOWN -> if (isShow && has.more) Part.MORE else null
            else -> null
        }
        Part.SEASON -> when (dir) {
            Dir.DOWN -> if (has.episodes) Part.EPISODES else if (has.more) Part.MORE else null
            Dir.LEFT -> Part.BUTTONS
            else -> null
        }
        Part.EPISODES -> when (dir) {
            Dir.UP -> if (has.season) Part.SEASON else null
            Dir.DOWN -> if (has.more) Part.MORE else null
            Dir.LEFT -> Part.BUTTONS
            Dir.RIGHT -> null
        }
        Part.MORE -> when {
            isShow && dir == Dir.UP -> if (has.episodes) Part.EPISODES else Part.BUTTONS
            !isShow && dir == Dir.LEFT -> Part.BUTTONS
            else -> null
        }
    }

    /** Whether [dir] from the edge of [from] goes to the tab rail: Left from the column, and from a show's More Like This. */
    fun toRail(from: Part, dir: Dir, isShow: Boolean): Boolean =
        dir == Dir.LEFT && (from == Part.BUTTONS || (from == Part.MORE && isShow))

    /** What Back does with focus in [at]: from anywhere else, back to the buttons; from the buttons, leave the page. */
    fun backLeaves(at: Part): Boolean = at == Part.BUTTONS

    /** Whether a show's page is glided up with focus in [at] (only More Like This needs it). */
    fun glided(at: Part, isShow: Boolean): Boolean = isShow && at == Part.MORE

    private const val MAX_GENRES = 3
    private const val CAST_SHOWN = 3
    private const val CREW_SHOWN = 2
    /** Details' cast: three rows of three portraits. */
    const val DETAILS_CAST = 9
    /** Details' names per production line (writers can be many). */
    const val CREW_LISTED = 4
}
