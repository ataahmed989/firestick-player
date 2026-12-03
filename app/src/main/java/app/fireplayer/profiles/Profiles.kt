package app.fireplayer.profiles

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import app.fireplayer.data.Settings
import app.fireplayer.history.ContinueNotice
import app.fireplayer.history.ContinueWatching
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The profiles, kept in the settings file ([Settings.FILE], already read at the app's start): the list ([LIST]), the next
 * id ([NEXT_ID]), the profile to start with ([START]), the current one ([CURRENT]) and the kids profiles ([KIDS], apart
 * from the list so an older FirePlayer rewriting it never drops them). With one profile none of these keys exists, and
 * nothing is ever written by reading: the first profile is implied until it's edited.
 *
 * Every write is one change of the settings file. [listeners] are told on the main thread ([onMain]).
 */
class Profiles(
    private val sp: SharedPreferences,
    /** Whether files a profile of this id once had are still there ([ProfileData.hasLeftovers]): such an id is skipped. */
    private val leftover: (String) -> Boolean = { false },
    private val onMain: (() -> Unit) -> Unit = { it() },
) {
    private val listeners = CopyOnWriteArrayList<(ProfileChange) -> Unit>()

    /** The list as last decoded, and the texts it came from ([LIST], [KIDS]): decoded again only when one changes. */
    @Volatile private var cached: Triple<String?, String?, List<Profile>> = Triple(null, null, listOf(ProfileRules.implicitFirst))

    /** Every profile, the first first. */
    fun list(): List<Profile> {
        val text = sp.getString(LIST, null)
        val kids = sp.getString(KIDS, null)
        val c = cached
        if (c.first == text && c.second == kids) return c.third
        return ProfileRules.withKids(ProfileRules.decode(text), ProfileRules.decodeKids(kids)).also { cached = Triple(text, kids, it) }
    }

    /** The profile in use: the one last chosen, the first when that's gone. */
    fun current(): Profile {
        val all = list()
        val id = ProfileRules.resolve(sp.getString(CURRENT, null), all)
        return all.first { it.id == id }
    }

    /** The profile to start with, or null for "Ask every time" (or one deleted). */
    fun start(): String? = ProfileRules.resolveStart(sp.getString(START, null), list())

    /** Whether a profile was ever added on this TV (the next id is kept from then on). */
    fun everAdded(): Boolean = sp.contains(NEXT_ID)

    /** A per-profile setting's key for the current profile ([ProfileRules.key]). */
    fun key(base: String): String = ProfileRules.key(base, current().id)

    /** Makes [id] the current profile (the first when it isn't listed). Nothing is written when it already is. */
    fun setCurrent(id: String) {
        val resolved = ProfileRules.resolve(id, list())
        if (resolved == current().id) return
        sp.edit().apply { if (resolved == ProfileRules.FIRST) remove(CURRENT) else putString(CURRENT, resolved) }.apply()
        tell(ProfileChange(ProfileChange.What.CURRENT, resolved))
    }

    /** A new profile named [name] ([ProfileRules.cleanName]) with the first colour free; null when there are [ProfileRules.MAX]. */
    fun add(name: String?): Profile? {
        val all = list()
        if (all.size >= ProfileRules.MAX) return null
        var next = sp.getInt(NEXT_ID, 2).coerceAtLeast(2)
        // Never an id used before: one listed, or one whose files are still there (the next id lost with a restore).
        while (all.any { it.id == next.toString() } || leftover(next.toString())) next++
        val made = Profile(next.toString(), ProfileRules.cleanName(name, all.size + 1), ProfileRules.nextColor(all), true, 0L)
        sp.edit().putString(LIST, ProfileRules.encode(all + made)).putInt(NEXT_ID, next + 1).apply()
        tell(ProfileChange(ProfileChange.What.LIST, made.id))
        return made
    }

    /** Stores [profile]'s name, colour, initials, picture and kids settings. A profile not listed is left alone. */
    fun update(profile: Profile) {
        val all = list()
        if (all.none { it.id == profile.id }) return
        val fixed = profile.copy(
            name = ProfileRules.cleanName(profile.name, all.indexOfFirst { it.id == profile.id } + 1),
            color = profile.color.takeIf { it in 0 until ProfileRules.COLORS } ?: 0,
        )
        val next = all.map { if (it.id == fixed.id) fixed else it }
        if (next == all) return
        sp.edit().putString(LIST, ProfileRules.encode(next)).putKids(next).apply()
        tell(ProfileChange(ProfileChange.What.LIST, fixed.id))
    }

    /** The profile to start with; null: "Ask every time". */
    fun setStart(id: String?) {
        val resolved = ProfileRules.resolveStart(id, list())
        if (resolved == sp.getString(START, null)) return
        sp.edit().apply { if (resolved == null) remove(START) else putString(START, resolved) }.apply()
        tell(ProfileChange(ProfileChange.What.START, resolved))
    }

    /**
     * Takes [id] off the list (never the first). The current profile and the one to start with fall back to the first and
     * to "Ask every time" when they were it. Its data goes with [ProfileData.delete]. False when nothing was removed.
     */
    fun remove(id: String): Boolean {
        val all = list()
        if (id == ProfileRules.FIRST || all.none { it.id == id }) return false
        val wasCurrent = current().id == id
        val left = all.filter { it.id != id }
        val e = sp.edit().putString(LIST, ProfileRules.encode(left))
        e.putKids(left)
        if (sp.getString(CURRENT, null) == id) e.remove(CURRENT)
        if (sp.getString(START, null) == id) e.remove(START)
        e.apply()
        tell(ProfileChange(ProfileChange.What.LIST, id))
        if (wasCurrent) tell(ProfileChange(ProfileChange.What.CURRENT, ProfileRules.FIRST))
        return true
    }

    /** Told of every change, on the main thread. [Profiles.of] lives as long as the app: remove what's added. */
    fun addListener(listener: (ProfileChange) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (ProfileChange) -> Unit) {
        listeners.remove(listener)
    }

    /** [KIDS] as [list]'s kids profiles have it ([ProfileRules.encodeKids]), or gone when there are none. */
    private fun SharedPreferences.Editor.putKids(list: List<Profile>): SharedPreferences.Editor =
        ProfileRules.encodeKids(list)?.let { putString(KIDS, it) } ?: if (sp.contains(KIDS)) remove(KIDS) else this

    private fun tell(change: ProfileChange) {
        if (listeners.isEmpty()) return
        onMain { listeners.forEach { it(change) } }
    }

    companion object {
        const val LIST = "profiles"
        const val NEXT_ID = "profiles_next_id"
        const val START = "profile_start"
        const val CURRENT = "profile_current"
        /** The kids profiles and their Live TV groups ([ProfileRules.decodeKids]); absent when there are none. */
        const val KIDS = "profile_kids"

        @Volatile private var instance: Profiles? = null

        /** The app's, over its settings file. */
        fun of(context: Context): Profiles = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val main = Handler(Looper.getMainLooper())
                Profiles(
                    Settings.of(app),
                    leftover = { id -> ProfileData.hasLeftovers(app, id) },
                    onMain = { run -> if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run) },
                ).also { profiles ->
                    // Glass Home's choice of profile hears of an added, edited or deleted one (history/ContinueProvider).
                    ContinueNotice.attachProfiles(profiles) { path ->
                        app.contentResolver.notifyChange(Uri.parse("content://${ContinueWatching.AUTHORITY}/$path"), null)
                    }
                    instance = profiles
                }
            }
        }
    }
}
