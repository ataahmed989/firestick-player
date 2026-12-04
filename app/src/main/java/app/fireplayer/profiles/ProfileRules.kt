package app.fireplayer.profiles

import app.fireplayer.vod.ui.TitleRules
import org.json.JSONArray
import org.json.JSONObject

/**
 * Profiles' rules, with no Android in them. The first profile ([FIRST]) keeps every file, table and key FirePlayer had
 * before profiles, so an older version still reads it; another profile's are new ones beside them ([key], [vodDbName],
 * [keptFile]), which older versions never look at.
 */
object ProfileRules {
    const val FIRST = "1"
    const val MAX = 5
    const val COLORS = 8
    const val NAME_MAX = 20

    /** The first profile as it is until anything about it is edited. */
    val implicitFirst = Profile(FIRST, "Profile 1", 0, true, 0L)

    /**
     * The list kept in the settings ([encode]'s). Tolerant: bad entries are skipped, the first profile is always there and
     * always first. Nothing or garbage gives the first profile alone.
     */
    fun decode(json: String?): List<Profile> {
        val array = json?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return listOf(implicitFirst)
        val out = ArrayList<Profile>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            if (!validId(id) || out.any { it.id == id }) continue
            val name = o.optString("name", "").trim().take(NAME_MAX).ifEmpty { if (id == FIRST) implicitFirst.name else "Profile $id" }
            val color = o.optInt("color", 0).takeIf { it in 0 until COLORS } ?: 0
            out += Profile(id, name, color, o.optBoolean("initials", true), o.optLong("pic", 0L).coerceAtLeast(0L))
        }
        val first = out.firstOrNull { it.id == FIRST } ?: implicitFirst
        return (listOf(first) + out.filter { it.id != FIRST }).take(MAX)
    }

    fun encode(list: List<Profile>): String {
        val array = JSONArray()
        for (p in list) {
            array.put(
                JSONObject().put("id", p.id).put("name", p.name).put("color", p.color).put("initials", p.initials).put("pic", p.pic),
            )
        }
        return array.toString()
    }

    /**
     * Which profiles are kids profiles, and each one's Live TV ([Profiles.KIDS]'s text, [encodeKids]'s):
     * `{"2":{}, "3":{"live":[["p1","g7"],["p1","g9"]]}}`. An id listed is a kids profile; without a "live" array its
     * Live TV is Hidden (null), with one it's those groups ("Chosen groups", even none). Pairs that aren't two non-blank
     * texts are skipped and unknown fields ignored. Nothing or garbage gives no kids profiles. Kept apart from [encode]'s
     * list, which an older FirePlayer rewrites with only the fields it knows.
     */
    fun decodeKids(text: String?): Map<String, List<GroupRef>?> {
        val o = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyMap()
        val out = LinkedHashMap<String, List<GroupRef>?>()
        for (id in o.keys()) {
            val entry = o.optJSONObject(id) ?: continue
            val live = entry.optJSONArray("live")
            out[id] = live?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val pair = a.optJSONArray(i) ?: return@mapNotNull null
                    val pid = pair.opt(0) as? String
                    val gid = pair.opt(1) as? String
                    if (pair.length() != 2 || pid.isNullOrBlank() || gid.isNullOrBlank()) null else GroupRef(pid, gid)
                }.distinct()
            }
        }
        return out
    }

    /** [decodeKids]' text for [list]'s kids profiles, in order, each one's groups once; null when there are none. */
    fun encodeKids(list: List<Profile>): String? {
        val kids = list.filter { it.kids }
        if (kids.isEmpty()) return null
        val o = JSONObject()
        for (p in kids) {
            val entry = JSONObject()
            p.liveGroups?.let { groups ->
                entry.put("live", JSONArray().apply { groups.distinct().forEach { put(JSONArray().put(it.playlistId).put(it.groupId)) } })
            }
            o.put(p.id, entry)
        }
        return o.toString()
    }

    /** [list] with [kids]' (from [decodeKids]) flags and Live TV groups; ids not listed are left out. */
    fun withKids(list: List<Profile>, kids: Map<String, List<GroupRef>?>): List<Profile> =
        if (kids.isEmpty()) list else list.map { p -> if (p.id in kids) p.copy(kids = true, liveGroups = kids[p.id]) else p }

    /** What a profile's kids settings are, to notice a change: "" when not a kids profile. */
    fun kidsState(p: Profile): String =
        if (!p.kids) "" else "k|" + (p.liveGroups?.joinToString(",") { "${it.playlistId}/${it.groupId}" } ?: "-")

    /**
     * The part of [kidsState] the film pages, the rail and Search's pills go by: whether it's a kids profile, and
     * whether its Live TV is hidden (Hidden, or Chosen groups with none). A change of its chosen groups alone leaves
     * them as they are: only Live TV and Home's recent channels follow it.
     */
    fun kidsPagesState(p: Profile): String = when {
        !p.kids -> ""
        p.liveGroups.isNullOrEmpty() -> "k|no-live"
        else -> "k|live"
    }

    /** Edit profile's "Live TV" value for a kids profile. */
    fun liveValue(p: Profile): String {
        val groups = p.liveGroups ?: return "Hidden"
        return when (groups.size) {
            0 -> "No groups chosen"
            1 -> "1 group"
            else -> "${groups.size} groups"
        }
    }

    /** An id as [Profiles.add] makes them: digits, never "0". */
    fun validId(id: String?): Boolean = !id.isNullOrEmpty() && id.length <= 9 && id.all { it in '0'..'9' } && id[0] != '0'

    /** A setting's key: the first profile's is today's [base], another's [base]@id. */
    fun key(base: String, id: String): String = if (id == FIRST) base else "$base@$id"

    /** Of [keys], profile [id]'s own ([key]: base@id), what goes when it's deleted; none for the first (today's keys). */
    fun ownKeys(keys: Collection<String>, id: String): List<String> =
        if (id == FIRST) emptyList() else "@$id".let { suffix -> keys.filter { it.endsWith(suffix) } }

    /** The database with a profile's library. */
    fun vodDbName(id: String): String = if (id == FIRST) "vod.db" else "vod_p$id.db"

    /** The file with the sound and subtitles kept with each title's copy. */
    fun keptFile(id: String): String = if (id == FIRST) "resume_tracks" else "resume_tracks_p$id"

    /**
     * The profile a removal from Glass Home acts on: the first when none is named (an older Glass Home), the named one
     * when it's listed, else none, so a stale or unknown id never removes from another profile's list.
     */
    fun removalProfile(asked: String?, list: List<Profile>): String? =
        if (asked == null) FIRST else asked.takeIf { a -> list.any { it.id == a } }

    /** [id] when it's listed, else the first profile. */
    fun resolve(id: String?, list: List<Profile>): String = if (id != null && list.any { it.id == id }) id else FIRST

    /** The profile to start with: null for none set ("Ask every time") or one no longer listed. */
    fun resolveStart(start: String?, list: List<Profile>): String? = start?.takeIf { s -> list.any { it.id == s } }

    /** A name as typed: trimmed and cut to [NAME_MAX]; blank gives "Profile [count]". */
    fun cleanName(raw: String?, count: Int): String = raw.orEmpty().trim().take(NAME_MAX).trim().ifEmpty { "Profile $count" }

    /** The first colour no profile has, else the first. */
    fun nextColor(list: List<Profile>): Int = (0 until COLORS).firstOrNull { c -> list.none { it.color == c } } ?: 0

    /** "Anna Lee" → "AL". */
    fun initialsOf(name: String): String = TitleRules.initials(name)

    /** Whether the picker asks who's watching: only at a cold start, with two or more profiles and none to start with. */
    fun asksAtStart(coldStart: Boolean, count: Int, start: String?, list: List<Profile>): Boolean =
        coldStart && count >= 2 && resolveStart(start, list) == null

    /**
     * The [COLORS] colours a profile's circle can have, behind white initials: clear, distinct and mid-toned, so the
     * initials read on each of them.
     */
    val COLOR_VALUES = intArrayOf(
        0xFF3D7BF2.toInt(), // blue
        0xFF14A89A.toInt(), // teal
        0xFF2FA84F.toInt(), // green
        0xFFE8920C.toInt(), // orange
        0xFFE0457B.toInt(), // pink
        0xFF8B5CF0.toInt(), // purple
        0xFFD9503F.toInt(), // red
        0xFF5C6B7A.toInt(), // slate
    )

    /** Colour [index]'s value (the first for one out of range). */
    fun colorValue(index: Int): Int = COLOR_VALUES[index.takeIf { it in COLOR_VALUES.indices } ?: 0]

    /** Whether the picker and Manage profiles offer "Add profile": not once there are [MAX]. */
    fun canAdd(count: Int): Boolean = count < MAX

    /** Where focus starts in the picker: on the profile in use (the first when it isn't listed). */
    fun firstFocus(list: List<Profile>, current: String?): Int = list.indexOfFirst { it.id == current }.coerceAtLeast(0)

    /** A pick in the picker switches only when it is another profile than the one in use. */
    fun isSwitch(picked: String, current: String?): Boolean = picked != current

    /**
     * Whether Home has to apply profile [current]: it shows another ([applied]), or the library is on another ([library]:
     * null when none is made yet) after a switch made elsewhere (a Glass Home resume, the profile in use deleted).
     */
    fun needsApply(current: String, applied: String?, library: String?): Boolean =
        isSwitch(current, applied) || (library != null && library != current)
}
