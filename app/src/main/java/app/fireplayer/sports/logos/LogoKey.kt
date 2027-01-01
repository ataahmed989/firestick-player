package app.fireplayer.sports.logos

import app.fireplayer.sports.League

/**
 * Whose logo one is: a competition's team by the id it has there, or the competition itself ([SELF] in the id's
 * place). Never told by a name: many teams share theirs.
 */
data class LogoKey(val league: League, val id: String = SELF) {

    val self: Boolean get() = id == SELF

    /** As a pack says it: "epl/359", "epl/league". */
    val inPack: String get() = "${league.key}/$id"

    /** As a logo of the viewer's own is kept: a soccer team's is its own in every competition it plays in. */
    val own: String get() = if (self) inPack else league.teamKey(id)

    companion object {
        const val SELF = "league"

        fun of(league: League, id: String): LogoKey? = if (id == SELF || isId(id)) LogoKey(league, id) else null

        /** An id as the feed writes one, and no other way to write the same one ("007"). Asked for every card shown: no Regex. */
        private fun isId(id: String): Boolean =
            id.length in 1..12 && id.all { it in '0'..'9' } && (id[0] != '0' || id.length == 1)

        /** [LogoKey.inPack] read back. */
        fun parse(words: String): LogoKey? = League.of(words.substringBefore('/'))?.let { of(it, words.substringAfter('/', "")) }
    }
}
