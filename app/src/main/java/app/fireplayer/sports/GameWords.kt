package app.fireplayer.sports

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What the pages say of a game: who plays, when, and how it stands, by the viewer's clock ([zone], [hour24]: the TV's own
 * setting). In English whatever the TV's language, as every page's clock. Main thread; pure but for its formats.
 */
class GameWords(hour24: Boolean, private val zone: TimeZone) {

    private val time = format(if (hour24) "HH:mm" else "h:mm a")
    private val weekday = format("EEE")
    private val date = format("MMM d")
    private val dated = format("MMM d, yyyy")
    private val at = Date()

    private fun format(pattern: String) = SimpleDateFormat(pattern, Locale.US).also { it.timeZone = zone }

    private fun SimpleDateFormat.of(ms: Long): String {
        at.time = ms
        return format(at)
    }

    /** "7:30 PM", or "19:30". */
    fun time(ms: Long): String = time.of(ms)

    /** The starts of the days around the day last asked at, by how many days off: worked out once a day. */
    private val days = LongArray(OFF.size)

    private fun from(plus: Int, now: Long): Long {
        if (now < days[TODAY] || now >= days[TODAY + 1]) for (i in OFF.indices) days[i] = Boards.dayStart(now, zone, OFF[i])
        return days[OFF.indexOf(plus)]
    }

    /** The day of [ms] as said at [now]: "Today", "Tomorrow", "Yesterday", "Sat", "Jan 12". */
    fun day(ms: Long, now: Long): String = when {
        ms >= from(0, now) && ms < from(1, now) -> "Today"
        ms >= from(1, now) && ms < from(2, now) -> "Tomorrow"
        ms >= from(-1, now) && ms < from(0, now) -> "Yesterday"
        ms >= from(-NEAR, now) && ms < from(NEAR + 1, now) -> weekday.of(ms)
        ms >= from(-FAR, now) && ms < from(FAR, now) -> date.of(ms)
        else -> dated.of(ms)
    }

    /** When it starts: "Today 7:30 PM"; its day alone when no time is set, and nothing certain when that isn't either. */
    fun start(g: Game, now: Long): String = when {
        g.timed -> day(g.start, now).let { d -> if (d.any { it.isDigit() }) "$d, " else "$d " } + time(g.start)
        g.league.tennis -> "Time to be set"
        else -> "${day(g.start, now)}, time to be set"
    }

    /**
     * How [g] stands, after the red dot and "LIVE" when it's on now ([Game.live]): "Q3 4:12", "63'". One not started has
     * its start, one that's over "Final" and its day. [asOf]: its score is from then, no newer one could be had.
     */
    fun state(g: Game, now: Long, asOf: Long? = null): String {
        val mark = mark(g)
        return when {
            g.live && asOf != null -> join(g.detail, if (asOf > 0) "as of ${time(asOf)}" else "")
            g.live -> join(mark, g.detail)
            g.over -> join(mark.ifEmpty { g.detail.ifEmpty { "Final" } }, day(g.start, now).takeIf { it != "Today" }.orEmpty())
            mark.isNotEmpty() -> join(mark, start(g, now))
            else -> start(g, now)
        }
    }

    /**
     * What [g]'s card says of how it stands, each in a place of its own: [top] over it ("5:50 - 4th", "Final", or the day
     * it's on), [time] the start of one to come, [foot] the day of one that's over or isn't played when it was to be.
     */
    data class Said(val top: String, val time: String = "", val foot: String = "")

    /** [state] in its card's places. */
    fun card(g: Game, now: Long, asOf: Long? = null): Said {
        val mark = mark(g)
        return when {
            g.live -> Said(state(g, now, asOf))
            g.over -> Said(mark.ifEmpty { g.detail.ifEmpty { "Final" } }, foot = day(g.start, now))
            mark.isNotEmpty() -> Said(mark, foot = start(g, now))
            g.timed -> Said(day(g.start, now), time = time(g.start))
            else -> Said(start(g, now))
        }
    }

    private fun mark(g: Game): String = when (g.mark) {
        Game.Mark.NONE -> ""
        Game.Mark.POSTPONED -> "Postponed"
        Game.Mark.CANCELED -> "Canceled"
        Game.Mark.SUSPENDED -> "Suspended"
        Game.Mark.DELAYED -> "Delayed"
        Game.Mark.RETIRED -> "Retired"
        Game.Mark.WALKOVER -> "Walkover"
        Game.Mark.ABANDONED -> "Abandoned"
        Game.Mark.FORFEIT -> "Forfeit"
    }

    /** What the channel list opened from [g] is headed: who plays, and when it starts here. */
    fun list(g: Game): String = if (g.timed) join(versus(g), time(g.start)) else versus(g)

    companion object {
        /** Days either side of today said by their weekday, and by their date without the year. */
        private const val NEAR = 6
        private const val FAR = 200
        private val OFF = intArrayOf(-FAR, -NEAR, -1, 0, 1, 2, NEAR + 1, FAR)
        private const val TODAY = 3
        const val DOT = " \u00B7 "

        fun join(vararg parts: String): String = parts.filter { it.isNotEmpty() }.joinToString(DOT)

        fun versus(g: Game): String = "${g.first.short} vs ${g.second.short}"

        /** The first side visits the second, who is at home: how the American leagues name a game. */
        private fun visits(g: Game) = !g.league.soccer && !g.league.tennis && !g.neutral

        /** The banner's heading: "Clippers at Cavaliers", "Arsenal vs Chelsea". */
        fun title(g: Game): String = "${g.first.short} ${if (visits(g)) "at" else "vs"} ${g.second.short}"

        /** What stands between the two crests of a game to come. */
        fun between(g: Game): String = if (visits(g)) "@" else "vs"

        /** The line over a game: its competition, and what of it the game is. */
        fun of(g: Game): String = join(g.competition, g.note, g.round, if (g.week > 0 && g.note.isEmpty()) "Week ${g.week}" else "")

        /**
         * What a team game's card says it's part of, the fullest first, for the first that fits whole: its competition
         * where others' games stand beside it ([mixed]), unless what of it the game is names it already ("NHL Winter
         * Classic"), and that.
         */
        fun about(g: Game, mixed: Boolean): List<String> {
            val note = join(g.note, g.round)
            val of = if (mixed) g.competition else ""
            val named = " $note ".contains(" $of ", ignoreCase = true)
            return listOf(if (named) note else join(of, note), note, of).filter { it.isNotEmpty() }.distinct()
        }

        /** A side's name on a card, with its ranking or seed. */
        fun side(s: Side): String = if (s.rank > 0) "${s.rank} ${s.short}" else s.short
    }
}
