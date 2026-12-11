package app.fireplayer.vod.ui

import app.fireplayer.ui.DetailsLook
import app.fireplayer.ui.InfoPods
import app.fireplayer.ui.InfoPods.Fact
import app.fireplayer.vod.Day
import app.fireplayer.vod.Episode
import app.fireplayer.vod.Kind
import app.fireplayer.vod.Position
import app.fireplayer.vod.Title
import app.fireplayer.vod.ui.TitleFixtures.NOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The title page's and the banner's facts as info pods: the facts of their lines, one pod each, in the same order. */
class TitlePodsTest {

    private val expected = TitleFixtures.expected()

    private fun detailsFor(case: String, ageRating: String?) =
        TitleFixtures.details(case.substringBefore(" + ").substringBefore(" without"), ageRating)

    @Test
    fun everyFixturesPodsAreItsFactsLine() {
        for (kind in listOf("films", "shows")) {
            val cases = expected.getJSONObject(kind)
            for (case in cases.keys()) {
                val e = cases.getJSONObject(case)
                val line = e.getString("facts")
                val age = if (e.isNull("age_rating")) null else e.getString("age_rating")
                val pods = TitleRules.factList(detailsFor(case, age), genresApart = false)
                // The pods read as the line; the line, split, gives the same pods (the line doesn't say which is the
                // parental rating's badge).
                assertEquals(case, line, Fact.line(pods))
                assertEquals(case, pods.map { it.copy(badge = false) }, Fact.of(line))
                // On the page each genre is a pod of its own (the concept's): the line's genres pod, split.
                val shown = TitleRules.factList(detailsFor(case, age))
                assertEquals(case, pods.flatMap { p -> if (p.text.contains(", ") && !p.star && !p.badge) p.text.split(", ").map { Fact(it) } else listOf(p) }, shown)
                // The parental rating, when there is one, is the one badge (the details window's).
                assertEquals(case, listOfNotNull(age?.trim()?.takeIf { it.isNotEmpty() }), pods.filter { it.badge }.map { it.text })
                // The rating is a star and its number; no pod's words carry the star or a fact's separator.
                assertEquals(case, "★" in line, pods.any { it.star })
                assertTrue(case, pods.none { "★" in it.text || Fact.BETWEEN in it.text })
            }
        }
    }

    @Test
    fun aFilmsGenresAreAPodEach() {
        val d = TitleFixtures.details("cinemeta_meta_film.json", "PG-13")
        // As the owner's concept art: "2025", "2h 48m", a star and "7.8", the "PG-13" badge, "Sci-Fi", "Adventure".
        assertEquals(
            listOf(
                Fact("2024"), Fact("2h 47m"), Fact("8.4", star = true), Fact("PG-13", badge = true),
                Fact("Action"), Fact("Adventure"), Fact("Drama"),
            ),
            TitleRules.factList(d),
        )
        // The facts line keeps them together.
        assertEquals("2024 · 2h 47m · ★ 8.4 · PG-13 · Action, Adventure, Drama", TitleRules.facts(d))
    }

    @Test
    fun aShowsSeasonsAndEndAreOnePodEach() {
        val d = TitleFixtures.details("cinemeta_meta_show_unsorted.json")
        assertEquals(
            listOf(Fact("2008–2013"), Fact("5 seasons"), Fact("Ended"), Fact("9.5", star = true), Fact("Crime"), Fact("Drama"), Fact("Thriller")),
            TitleRules.factList(d),
        )
    }

    @Test
    fun anEpisodesFactsArePodsToo() {
        val ep = Episode("tt1:2:5", 2, 5, "Peacekeepers", released = NOW - 400L * 86_400_000, day = Day(2013, 10, 5), runtimeMin = 23)
        val pos = Position(11 * 60_000L, 23 * 60_000L, NOW)
        val pods = TitleRules.episodeFactList(ep, pos, NOW, 2026)
        assertEquals(listOf("S2 E5", "Peacekeepers", "23m", "Oct 5, 2013", "12m left"), pods.map { it.text })
        assertFalse(pods.any { it.star })
        assertEquals(TitleRules.episodeFacts(ep, pos, NOW, 2026), Fact.line(pods))
        assertEquals(pods, Fact.of(TitleRules.episodeFacts(ep, pos, NOW, 2026)))
    }

    @Test
    fun theBannersFactsArePodsWithAPodPerGenre() {
        val t = Title("tt1", Kind.SERIES, "Show", year = "2014–2019", genres = listOf("Drama", "Crime", "Thriller"), imdbRating = "8.4", runtime = "49 min")
        // As the owner's concept banner: "S2 E4", "41m left", "2025", "TV-14", "Sci-Fi", "Thriller", the first two genres.
        assertEquals(
            listOf(Fact("S2 E5"), Fact("12m left"), Fact("2014–2019"), Fact("Drama"), Fact("Crime"), Fact("8.4", star = true), Fact("49 min")),
            RowRules.factList(t, "S2 E5 · 12m left"),
        )
        assertEquals(listOf(Fact("2014–2019"), Fact("Drama"), Fact("Crime"), Fact("8.4", star = true), Fact("49 min")), RowRules.factList(t, null))
        // Its line reads the same, the genres apart there too.
        assertEquals("2014–2019 · Drama · Crime · ★ 8.4 · 49 min", RowRules.facts(t, null))
        assertEquals(RowRules.facts(t, null), Fact.line(RowRules.factList(t, null)))
        // Nothing to say: no pods.
        assertEquals(emptyList<Fact>(), RowRules.factList(Title("tt2", Kind.MOVIE, "Bare", imdbRating = "", genres = listOf(" ")), " "))
    }

    @Test
    fun theBannersParentalRatingIsABadgeAfterTheYear() {
        val t = Title("tt1", Kind.SERIES, "Show", year = "2014–2019", genres = listOf("Drama", "Crime"), imdbRating = "8.4", runtime = "49 min")
        assertEquals(
            listOf(
                Fact("S2 E5"), Fact("12m left"), Fact("2014–2019"), Fact("TV-MA", badge = true), Fact("Drama"), Fact("Crime"),
                Fact("8.4", star = true), Fact("49 min"),
            ),
            RowRules.factList(t, "S2 E5 · 12m left", ageRating = "TV-MA"),
        )
        // Not known yet, or none at all (""): no badge, the rest as they were.
        assertEquals(RowRules.factList(t, null), RowRules.factList(t, null, ageRating = null))
        assertEquals(RowRules.factList(t, null), RowRules.factList(t, null, ageRating = ""))
        assertEquals(RowRules.factList(t, null), RowRules.factList(t, null, ageRating = " "))
        // Read out as any fact.
        assertEquals("2014–2019 · TV-MA · Drama · Crime · ★ 8.4 · 49 min", Fact.line(RowRules.factList(t, null, ageRating = "TV-MA")))
        // With no year it comes first.
        assertEquals(Fact("PG", badge = true), RowRules.factList(t.copy(year = null), null, ageRating = "PG").first())
    }

    @Test
    fun podsAreRoundedBoxesAndTheRatingIsTheDetailsWindowsBadge() {
        // Rounded rectangles, as the concept's (not capsules): the details window's badge's corners, a fifth of a pod's
        // height or less.
        for (spec in listOf(VodSizes.HEADER_PODS, TitleHeader.PODS)) {
            assertEquals(DetailsLook.BADGE_CORNER_DP, spec.corner, 0f)
            assertTrue(spec.corner > 0f && spec.corner <= spec.height / 5f)
        }
        // The badge: the details window's outline, its colour and width, and no fill; its words bold.
        assertEquals(DetailsLook.BADGE_STROKE, InfoPods.BADGE_RIM)
        assertEquals(DetailsLook.BADGE_STROKE_DP, InfoPods.BADGE_RIM_DP, 0f)
    }
}
