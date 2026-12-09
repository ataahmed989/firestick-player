package app.fireplayer.player

/**
 * How long what was found of each copy played ([QualitySeen.FILE]) is kept, and what stays whatever its age: the rule
 * of the daily pass ([RetentionPass], docs/next/hdr/dv-hybrid-hdr10plus.md, "Retention"). A copy's three entries (its
 * [MediaSpec] under its key, how it played under "h|", its frame rate under "fps|") go together. A copy not played for
 * [COPY_KEEP_MS] goes (one of no date counts as old); past [MAX_COPIES], the oldest go until [COPIES_AFTER] are left.
 * What Continue Watching has ([Kept]), on any profile, is never one of them. Pure.
 */
object Retention {

    /** The pass runs at most this often. */
    const val EVERY_MS = 24L * 3600_000L
    /** A copy not played for this long goes. */
    const val COPY_KEEP_MS = 365L * EVERY_MS
    const val MAX_COPIES = 1_000
    const val COPIES_AFTER = 800

    private const val HEALTH = "h|"
    private const val FPS = "fps|"
    private const val RELEASE = "rd|"
    private const val VOD = "vod|"

    /**
     * Whether the pass is due, last run at [lastAt] (0: never). A last run ahead of the clock (the TV's clock set back)
     * makes it due, so it isn't put off for as long.
     */
    fun due(lastAt: Long, now: Long): Boolean = lastAt <= 0 || now - lastAt !in 0 until EVERY_MS

    /** The copy an entry of the store is about. */
    fun copyOf(key: String): String = when {
        key.startsWith(HEALTH) -> key.substring(HEALTH.length)
        key.startsWith(FPS) -> key.substring(FPS.length)
        else -> key
    }

    /** Every entry the store may have of [copy]. */
    fun entriesOf(copy: String): List<String> = listOf(copy, HEALTH + copy, FPS + copy)

    /**
     * The copies of [dated] (each with when it last played here, 0 when not known) that go, none of those [kept]: those
     * not played for [COPY_KEEP_MS]; then, while more than [MAX_COPIES] are left, the oldest until [COPIES_AFTER] are.
     */
    fun copiesToDrop(dated: Map<String, Long>, kept: (String) -> Boolean, now: Long): Set<String> {
        val drop = HashSet<String>()
        for ((copy, at) in dated) if ((at <= 0 || now - at > COPY_KEEP_MS) && !kept(copy)) drop += copy
        val left = dated.size - drop.size
        if (left <= MAX_COPIES) return drop
        dated.entries.filter { it.key !in drop && !kept(it.key) }
            .sortedBy { it.value }
            .take(left - COPIES_AFTER)
            .forEach { drop += it.key }
        return drop
    }

    /**
     * What Continue Watching has, on every profile: the copies its films and episodes were left on ([releaseHashes]:
     * releases, any of whose files; [copyKeys]: copies of no release, [app.fireplayer.vod.sources.CopyKey]), and the
     * titles whose subtitles stay ([subtitleTitles]: add-on titles, a show's for any episode; [subtitleVideos]: the
     * provider's films and episodes, by the key their subtitles are kept under).
     */
    class Kept(
        private val copyKeys: Set<String>,
        private val releaseHashes: Set<String>,
        private val subtitleTitles: Set<String>,
        private val subtitleVideos: Set<String>,
    ) {
        /** Whether the copy of [key] (in [QualitySeen.FILE]) stays. */
        fun keepsCopy(key: String): Boolean {
            if (key in copyKeys) return true
            if (!key.startsWith(RELEASE)) return false
            return key.substring(RELEASE.length).substringBefore('|') in releaseHashes
        }

        /**
         * Whether the subtitles kept for [video] ([app.fireplayer.subs.SavedSubtitles.Saved.video]) stay: an add-on
         * title's ("vod|<film or episode>|…") by its title, whichever copy or episode; the provider's by their own key.
         */
        fun keepsSubtitles(video: String): Boolean {
            if (video in subtitleVideos) return true
            if (!video.startsWith(VOD) || subtitleTitles.isEmpty()) return false
            val id = video.substring(VOD.length).substringBefore('|')
            if (id in subtitleTitles) return true
            // An episode's "tt…:S:E": its show's.
            var at = id.indexOf(':')
            while (at > 0) {
                if (id.substring(0, at) in subtitleTitles) return true
                at = id.indexOf(':', at + 1)
            }
            return false
        }
    }
}
