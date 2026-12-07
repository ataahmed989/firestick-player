package app.fireplayer.subs

import java.util.Locale

/**
 * Subtitles like last episode's: when the last episode watched of a show had downloaded subtitles that auto sync lined
 * up, this episode's file of the same kind (the same release group, source or uploader) is found, put first in Find
 * subtitles, and offered or put on at the start, with last episode's delay in at once. The rules, pure: what's kept of
 * the last episode ([Last]), when to look ([wanted]) and which file it is ([pick]). The player does the rest.
 */
object LikeLast {

    /** What happens at an episode's start (Settings: Subtitles like last episode's). */
    enum class Mode(val key: String, val label: String) {
        ASK("ask", "Ask"),
        AUTO("auto", "Automatically"),
        OFF("off", "Off");

        companion object {
            /** As kept in the settings; Ask when it was never set (or can't be read). */
            fun of(key: String?): Mode = entries.firstOrNull { it.key == key } ?: ASK
        }
    }

    /**
     * The subtitles the show's last episode watched had on, kept per show: a downloaded file ([downloaded]) or not (the
     * film's own subtitles, or none), whether auto sync lined it up ([synced]; not when it gave up, nor with a delay set by
     * hand), and the delay it started with ([delayMs]).
     */
    data class Last(
        val season: Int,
        val number: Int,
        val downloaded: Boolean,
        val synced: Boolean,
        val language: String?,
        /** The release the file was made for, as OpenSubtitles names it. */
        val release: String,
        val uploader: String?,
        val delayMs: Long,
    ) {
        /** One line, tab separated; [decode] reads it back (and any later version's, which only adds to the end). */
        fun encode(): String = listOf(
            season, number, if (downloaded) 1 else 0, if (synced) 1 else 0, language.orEmpty(), clean(release),
            clean(uploader.orEmpty()), delayMs,
        ).joinToString("\t")

        companion object {
            /** An episode watched with the film's own subtitles, or none. */
            fun none(season: Int, number: Int) = Last(season, number, false, false, null, "", null, 0L)

            /** What [encode] wrote; null for nothing, or anything that can't be read. */
            fun decode(text: String?): Last? {
                val p = text?.split('\t') ?: return null
                if (p.size < 8) return null
                fun flag(s: String) = when (s) {
                    "1" -> true
                    "0" -> false
                    else -> null
                }
                return Last(
                    season = p[0].toIntOrNull() ?: return null,
                    number = p[1].toIntOrNull() ?: return null,
                    downloaded = flag(p[2]) ?: return null,
                    synced = flag(p[3]) ?: return null,
                    language = p[4].ifEmpty { null },
                    release = p[5],
                    uploader = p[6].ifEmpty { null },
                    delayMs = p[7].toLongOrNull() ?: return null,
                )
            }

            private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
        }
    }

    /** Why a file is the same kind as last episode's: its release group, its uploader, or its source alone. */
    enum class How { GROUP, UPLOADER, SOURCE }

    /** The file like last episode's, why, and what to call that ("NTb", "subsmith", "1080p web"). */
    class Pick(val result: OpenSubtitles.Result, val how: How, val shown: String)

    /**
     * Whether to look for this episode's file like last episode's: the last episode watched ([last]) had a downloaded file
     * that auto sync lined up, it was another episode than this one ([season], [number]), the film has none of its own
     * subtitles in that file's language ([embedded]: the languages of its subtitle tracks, forced ones left out), and none
     * was downloaded for it in that language before ([saved]: one an episode, kept on or turned off since).
     */
    fun wanted(last: Last?, season: Int, number: Int, embedded: List<String?>, saved: List<String?>): Boolean =
        whyNot(last, season, number, embedded, saved) == null

    /** Why this episode's file like last episode's isn't wanted ([wanted]), for the log; null when it is. */
    fun whyNot(last: Last?, season: Int, number: Int, embedded: List<String?>, saved: List<String?>): String? {
        if (last == null) return "nothing kept for the show"
        if (!last.downloaded) return "last episode had no downloaded subtitles"
        if (!last.synced) return "S${last.season} E${last.number}'s file wasn't lined up"
        if (last.season == season && last.number == number) return "it's the episode they were for"
        val language = last.language ?: return "the language of last episode's file isn't known"
        if (embedded.any { it != null && primary(it) == primary(language) }) return "the film has its own ${named(language)} subtitles"
        if (saved.any { it != null && primary(it) == primary(language) }) return "${named(language)} subtitles were downloaded for it before"
        // A file whose language isn't known might be it.
        if (saved.any { it == null }) return "subtitles were downloaded for it before"
        return null
    }

    /** A language for people ("English"), or its code when it has no name. */
    private fun named(code: String): String = Locale.forLanguageTag(primary(code)).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }

    /**
     * Of [results] (in the order they're shown, best first), the one for exactly [season] and [number] that's the same
     * kind as [last]'s file: the same release group, the same uploader, or (neither said) the same source; in its
     * language, not machine translated. Where several are, the one most alike (group and uploader both, then group and
     * source), then the first. Null when none is.
     */
    fun pick(results: List<OpenSubtitles.Result>, last: Last, season: Int, number: Int): Pick? {
        if (season <= 0 || number <= 0) return null
        val mine = Name.of(last.release)
        val uploader = uploaderOf(last.uploader)
        var best: Pick? = null
        var bestScore = 0
        for (r in results) {
            if (r.season != season || r.number != number || r.machine) continue
            if (last.language != null && language(r.language) != language(last.language)) continue
            val theirs = Name.of(r.release)
            if (!theirs.isEpisode(season, number)) continue
            val group = theirs.groups.firstOrNull { g -> mine.groups.any { it.equals(g, ignoreCase = true) } }
            val sameUploader = uploader != null && uploaderOf(r.uploader)?.equals(uploader, ignoreCase = true) == true
            val sameSource = mine.source != null && mine.source == theirs.source
            val score = (if (group != null) 4 else 0) + (if (sameUploader) 3 else 0) + (if (sameSource) 2 else 0)
            if (score <= bestScore) continue
            bestScore = score
            best = when {
                group != null -> Pick(r, How.GROUP, group)
                sameUploader -> Pick(r, How.UPLOADER, r.uploader.trim())
                else -> Pick(r, How.SOURCE, written(theirs.source.orEmpty(), r.release))
            }
        }
        return best
    }

    /** A source's words ([AutoSync.sourceOf]'s, "webrip nf") as [release] writes them ("WEBRip NF"). */
    private fun written(source: String, release: String): String = source.split(' ').joinToString(" ") { word ->
        Regex("(?i)(?<![a-z0-9])" + Regex.escape(word) + "(?![a-z0-9])").find(release)?.value ?: word
    }

    /** An uploader worth matching: not an anonymous upload, nor the site's own import. */
    private fun uploaderOf(name: String?): String? =
        name?.trim()?.takeIf { it.isNotEmpty() && it.lowercase(Locale.ROOT) !in NO_UPLOADER }

    private val NO_UPLOADER = setOf("anonymous", "opensubtitles")

    private fun language(code: String): String = code.lowercase(Locale.ROOT).replace('_', '-')

    private fun primary(code: String): String = language(code).substringBefore('-')

    /** What a release's name says: its groups, its source (as [AutoSync.sourceOf] puts it), and the episodes it names. */
    private class Name(val groups: List<String>, val source: String?, private val episodes: List<Pair<Int, Int>>,
                       private val seasons: List<Int>, private val several: Boolean) {

        /** Names [season] and [number] only, or no episode at all (the site's numbers then go). */
        fun isEpisode(season: Int, number: Int): Boolean {
            if (several) return false
            if (episodes.any { it.first != season || it.second != number }) return false
            return seasons.all { it == season }
        }

        companion object {
            // S02E04, s2e4, S02 E04; "E05" or "-E05" or "-05" straight after it: two episodes in one file.
            private val SXE = Regex("""(?i)\bS(\d{1,2})[ ._]?E(\d{1,3})(?=(\s*-?\s*E\d{1,3}|-\d{1,3}(?!\d|p))?)""")
            // 2x04 (not a resolution such as 1920x1080).
            private val NXN = Regex("""(?i)(?<![\dx])(\d{1,2})x(\d{2,3})(?![\dp])""")
            // A season alone: S03.
            private val SEASON = Regex("""(?i)\bS(\d{1,2})\b(?![ ._]?E\d)""")
            // A group: after a hyphen, ending the name (or one of several), before a site's tag or a file's extension.
            private val GROUP = Regex("""-([A-Za-z0-9]{2,15})(?=$|[\s,/|\[(])""")
            private val TAGS = Regex("""\s*[\[(][^\])]*[\])]""")
            private val EXTENSION = Regex("""(?i)\.(srt|ass|ssa|sub|vtt|txt|mkv|mp4|avi)$""")
            private val NOT_GROUPS = setOf("dl", "rip", "264", "265", "hevc", "x264", "x265", "eng", "en", "srt", "sub", "web", "hdtv")
            // Addic7ed's way ("Show - 04x10 - Title.LOL.English.C.orig.Addic7ed.com"): the groups between the title's last
            // word and the language, between dots (several joined by + or -).
            private val LANGUAGE_WORD = Regex(
                """(?i)\.(english|arabic|french|spanish|portuguese|brazilian|german|italian|dutch|turkish|greek|hebrew|russian|polish|""" +
                    """romanian|swedish|danish|norwegian|finnish|czech|hungarian|croatian|serbian|bulgarian|chinese|japanese|korean|""" +
                    """indonesian|malay|vietnamese|thai|persian|hindi)(?=$|[.\s])"""
            )
            private val TECHISH = Regex(
                """(?i)\d{3,4}[pi]|hdtv|pdtv|web|webrip|webdl|dl|rip|bluray|bdrip|brrip|dvdrip|hdrip|amzn|nf|hulu|dsnp|hmax|atvp|pcok|""" +
                    """[xh]26[45]|hevc|xvid|avc|remux|ddp?\d*|aac\d*|ac3|atmos|truehd|dts|hdr|dv|10bit|repack|proper|internal|hi|sdh"""
            )

            /** The groups named between dots before the language, in what follows the episode's number ([tail]). */
            private fun dotGroups(tail: String): List<String> {
                val language = LANGUAGE_WORD.find(tail) ?: return emptyList()
                // From the title's last word (after the last space), less that word.
                val release = tail.substring(0, language.range.first).substringAfterLast(' ').split('.').drop(1)
                return release.flatMap { it.split('+', '-') }.filter { g ->
                    g.length in 2..15 && g.all { it.isLetterOrDigit() } && g.any { it.isLetter() } &&
                        !TECHISH.matches(g) && g.lowercase(Locale.ROOT) !in NOT_GROUPS
                }
            }

            fun of(release: String): Name {
                var name = release.trim()
                while (true) {
                    val shorter = name.replace(EXTENSION, "").trim()
                    if (shorter == name) break
                    name = shorter
                }
                val episodes = ArrayList<Pair<Int, Int>>()
                var several = false
                var firstAt = -1
                SXE.findAll(name).forEach { m ->
                    episodes += m.groupValues[1].toInt() to m.groupValues[2].toInt()
                    if (m.groupValues[3].isNotEmpty()) several = true
                    if (firstAt < 0 || m.range.last + 1 < firstAt) firstAt = m.range.last + 1
                }
                NXN.findAll(name).forEach { m ->
                    episodes += m.groupValues[1].toInt() to m.groupValues[2].toInt()
                    if (firstAt < 0 || m.range.last + 1 < firstAt) firstAt = m.range.last + 1
                }
                val seasons = ArrayList<Int>()
                SEASON.findAll(name).forEach { m ->
                    seasons += m.groupValues[1].toInt()
                    if (firstAt < 0 || m.range.last + 1 < firstAt) firstAt = m.range.last + 1
                }
                // Groups only after the episode's (or season's) number, so a hyphen in the show's name isn't one.
                val tail = if (firstAt >= 0) name.substring(firstAt) else name
                val groups = (GROUP.findAll(tail).map { it.groupValues[1] }
                    .filter { g -> g.any { it.isLetter() } && g.lowercase(Locale.ROOT) !in NOT_GROUPS }.toList() + dotGroups(tail)).distinct()
                // The source without a site's tags ("-KILLERS[ettv]" is KILLERS' release).
                val source = AutoSync.sourceOf(name.replace(TAGS, "")).takeIf { it != "any" }
                return Name(groups, source, episodes.distinct(), seasons, several)
            }
        }
    }
}
