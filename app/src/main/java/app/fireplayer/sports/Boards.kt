package app.fireplayer.sports

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/** One of a competition's schedule pages: a [day] ("yyyyMMdd"), a football [week], or (neither) what the feed calls now. */
data class Page(val day: String = "", val week: Espn.Week? = null) {
    /** What it's kept under. */
    val key: String get() = week?.let { "w${it.type}.${it.number}" } ?: day.ifEmpty { NOW }

    companion object { const val NOW = "now" }
}

/** A schedule page as read at [at]: its games and what it said of the season. */
class Read(val page: Page, val at: Long, val board: Espn.Board)

/**
 * Which schedule pages a competition needs, and how long each stays good. Pure.
 *
 * Shown are the games of today and the two days after it (the viewer's days), and those still on from the night before.
 * The feed's pages are days by New York's clock, so the viewer's days can reach into one more of them. A competition
 * says which days have games: the others aren't asked for. When there's little in those days (a week between rounds, a
 * break), the next round is asked for as well. Football comes by the week: this one, and the next once it's over.
 */
object Boards {

    /** The days shown: today and those after it. */
    const val DAYS = 3
    /** Fewer games to come than this: the next round too. */
    const val FEW = 4
    /** A game this long after its start may still be on. */
    const val LONGEST = 6 * 3600_000L
    /** A game further off than this isn't in a row yet. */
    const val AHEAD = 30 * 24 * 3600_000L

    val NEW_YORK: TimeZone = TimeZone.getTimeZone("America/New_York")

    /** The feed's days ("yyyyMMdd") that the days shown reach into. */
    fun shownDays(now: Long, zone: TimeZone): List<String> {
        val last = feedDay(dayStart(now, zone, DAYS) - 1)
        val out = ArrayList<String>(DAYS + 2)
        var day = feedDay(minOf(dayStart(now, zone, 0), now - LONGEST))
        while (day <= last && out.size <= DAYS + 2) {
            out += day
            day = plusDays(day, 1)
        }
        return out
    }

    /** The start of the day [plus] days after [now]'s, by the clock of [zone]. */
    fun dayStart(now: Long, zone: TimeZone, plus: Int): Long {
        val c = GregorianCalendar(zone)
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_MONTH, plus)
        return c.timeInMillis
    }

    /** The feed's day [at] is in. */
    fun feedDay(at: Long): String = GregorianCalendar(NEW_YORK).let { it.timeInMillis = at; text(it) }

    /** [day] ("yyyyMMdd") moved by [plus] days. */
    fun plusDays(day: String, plus: Int): String {
        val n = day.toInt()
        val c = GregorianCalendar(NEW_YORK)
        c.clear()
        c.set(n / 10000, n / 100 % 100 - 1, n % 100, 12, 0)
        c.add(Calendar.DAY_OF_MONTH, plus)
        return text(c)
    }

    private fun text(c: Calendar): String =
        (c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)).toString()

    /**
     * The pages [league] needs at [now], given what's been [read] of it (by [Page.key]). Asked again after each answer:
     * what one says decides the next. Those already read are in it too; whether they're still good is [freshFor]'s to say.
     */
    fun pages(league: League, read: Map<String, Read>, now: Long, zone: TimeZone): List<Page> = when {
        league.weekly -> weeks(read, now)
        league.tennis -> tennis(read, now)
        else -> days(league, read, now, zone)
    }

    private fun days(league: League, read: Map<String, Read>, now: Long, zone: TimeZone): List<Page> {
        val out = arrayListOf(Page())
        val board = read[Page.NOW]?.board ?: return out
        val shown = shownDays(now, zone)
        val last = shown.last()
        fun played(day: String) = board.days.isEmpty() || day in board.days
        // The page called now is of today, or of the next day with games: then nothing lies between.
        val today = feedDay(now)
        shown.filterTo(out) { it != board.day && played(it) && !(it >= today && it < board.day) }
        if (board.day.isEmpty() || out.any { read[it.key] == null }) return out
        // The next round: the one the page called now is of when that's past the days shown; else, with little in
        // them, the next day with games.
        val from = when {
            board.day > last -> board.day
            out.sumOf { p -> read.getValue(p.key).board.games.count { !it.over } } >= FEW -> return out
            board.days.isNotEmpty() -> board.days.firstOrNull { it > last } ?: return out
            // Nothing says which days have games: only those that go on from one that had some.
            board.day >= today -> board.day
            else -> return out
        }
        val length = if (league.soccer) SOCCER_ROUND else OTHER_ROUND
        for (i in 0..length) plusDays(from, i).let { if (it > last && it != board.day && played(it)) out += Page(it) }
        return out
    }

    private fun List<String>.filterTo(out: MutableList<Page>, take: (String) -> Boolean) {
        for (day in this) if (take(day)) out += Page(day)
    }

    private fun weeks(read: Map<String, Read>, now: Long): List<Page> {
        val out = arrayListOf(Page())
        val board = read[Page.NOW]?.board ?: return out
        if (board.games.any { !it.over }) return out
        val at = board.weeks.indexOf(board.week ?: return out)
        board.weeks.drop(at + 1).firstOrNull { it.end > now && it.start - now < NEXT_WEEK }?.let { out += Page(week = it) }
        return out
    }

    /** Tennis: the tournaments on today; when little is left of them, those of the days ahead. */
    private fun tennis(read: Map<String, Read>, now: Long): List<Page> {
        val today = feedDay(now)
        val out = arrayListOf(Page(today))
        for (ahead in TENNIS_AHEAD) {
            val toCome = out.sumOf { p -> (read[p.key] ?: return out).board.games.count { !it.over } }
            if (toCome >= FEW) break
            out += Page(plusDays(today, ahead))
        }
        return out
    }

    /**
     * The pages of [league]'s last games before those shown, given what's been [read] of it: the recent results on its
     * own page. Empty while that isn't known yet, or when nothing says where they'd be.
     */
    fun before(league: League, read: Map<String, Read>, now: Long, zone: TimeZone): List<Page> {
        if (league.tennis) return feedDay(now).let { today -> (1..TENNIS_BEFORE).map { Page(plusDays(today, -7 * it)) } }
        val board = read[Page.NOW]?.board ?: return emptyList()
        if (league.weekly) return board.weeks.take(board.weeks.indexOf(board.week ?: return emptyList()).coerceAtLeast(0)).takeLast(1).map { Page(week = it) }
        val first = shownDays(now, zone).first()
        val days = if (league.soccer) SOCCER_BEFORE else OTHER_BEFORE
        return when {
            board.days.isNotEmpty() -> board.days.filter { it < first }.takeLast(days).map { Page(it) }
            // Baseball plays every day and says only which it doesn't.
            league.sport == Sport.BASEBALL && board.games.isNotEmpty() -> (1..days).map { Page(plusDays(first, -it)) }
            else -> emptyList()
        }
    }

    /**
     * How long a page stays good after it was read: a minute with a game on or due; until the next one starts, at most
     * half an hour (two hours when that's far off); half a day once its day is past.
     */
    fun freshFor(read: Read, now: Long): Long {
        var next = Long.MAX_VALUE
        for (g in read.board.games) {
            if (g.over) continue
            if (g.live || (g.timed && g.start <= now + LIVE && now - g.start < LONGEST)) return LIVE
            if (g.start > now) next = minOf(next, g.start)
        }
        if (next - now > FAR) {
            val day = read.page.day
            return if (day.isNotEmpty() && day < feedDay(now)) PAST else if (next == Long.MAX_VALUE) SOON else LATER
        }
        return minOf(SOON, maxOf(LIVE, next - read.at))
    }

    /** The games of the pages [read] by their start, each once: of one that two pages have, as read last. */
    fun merge(read: Collection<Read>): List<Game> {
        val out = HashMap<String, Game>()
        for (r in read.sortedBy { it.at }) for (g in r.board.games) out[g.id] = g
        return out.values.sortedWith(BY_START)
    }

    val BY_START: Comparator<Game> = compareBy<Game> { it.start }.thenBy { it.id }

    /**
     * Which games are shown at [now]: those on now, to come within [AHEAD], or over and of the days shown (so called off
     * before it began) or only just over: a late game isn't gone at midnight. One that should have started long ago isn't.
     */
    class Shown(private val now: Long, zone: TimeZone) {
        private val from = minOf(dayStart(now, zone, 0), now - LONGEST)
        private val end = dayStart(now, zone, DAYS)

        fun has(g: Game): Boolean = when {
            g.live -> true
            g.over -> g.start in from until end
            else -> now - g.start < LONGEST && g.start - now < AHEAD
        }
    }

    const val LIVE = 60_000L
    const val SOON = 30 * LIVE
    const val LATER = 2 * 60 * LIVE
    const val PAST = 12 * 60 * LIVE
    private const val FAR = 6 * 60 * LIVE
    /** How many days after its first a round goes on. */
    private const val SOCCER_ROUND = 3
    private const val OTHER_ROUND = 1
    private const val NEXT_WEEK = 10 * 24 * 60 * LIVE
    private val TENNIS_AHEAD = intArrayOf(2, 5)
    /** How many days with games, or weeks back for tennis, a competition's own page adds. */
    private const val SOCCER_BEFORE = 4
    private const val OTHER_BEFORE = 2
    private const val TENNIS_BEFORE = 3
}
