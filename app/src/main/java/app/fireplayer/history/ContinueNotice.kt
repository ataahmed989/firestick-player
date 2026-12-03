package app.fireplayer.history

import app.fireplayer.profiles.ProfileChange
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import app.fireplayer.vod.VodRepository
import app.fireplayer.vod.data.DefaultVodRepository
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Glass Home's word that Continue Watching may have changed ([ContinueProvider]'s lists, [ContinueWatching.ITEMS], which
 * covers each title's own address too): one notice per burst of library changes. The first change of a burst posts
 * the notice ([post]: on the main thread, after whatever is queued there); the changes made before it goes out ride
 * on it, so Glass Home asks once. A change after it starts the next. Nothing else is done here: Glass Home asks for
 * the list itself, when it wants it (at once while its row is in front; while a film plays it only marks it to ask).
 * [notify] failing (FirePlayer being stopped) is let go of: the next change tries again. Any thread.
 */
class ContinueNotice(private val post: (Runnable) -> Unit, private val notify: () -> Unit) {
    private val pending = AtomicBoolean(false)

    private val send = Runnable {
        pending.set(false)
        runCatching { notify() }
    }

    /** The library changed. */
    fun changed() {
        if (pending.compareAndSet(false, true)) post(send)
    }

    companion object {
        /**
         * Glass Home told of every change of [repo]'s library ([VodRepository.addLibraryListener]: on FirePlayer's main
         * thread), once per burst: [post] puts the notice on that thread after the changes queued there, [notify] tells.
         */
        fun attach(repo: VodRepository, post: (Runnable) -> Unit, notify: () -> Unit): ContinueNotice =
            ContinueNotice(post, notify).also { notice -> repo.addLibraryListener { notice.changed() } }

        /** The address of the profiles ([ContinueWatching.PROFILES]): told when one is added, edited or deleted. */
        const val PROFILES_PATH = "profiles"

        /**
         * Where Glass Home hears of profile [id]'s Continue Watching: "items" for the first profile, as before profiles
         * (an older Glass Home is woken by it alone), "profiles/<id>" for another.
         */
        fun pathOf(id: String): String = if (id == ProfileRules.FIRST) "items" else "$PROFILES_PATH/$id"

        /**
         * Glass Home told of every change of each profile's library ([DefaultVodRepository.addAnyLibraryListener]: on the
         * main thread), once per burst and per profile, at that profile's address ([pathOf]) only.
         */
        fun attachAll(repo: DefaultVodRepository, post: (Runnable) -> Unit, notify: (path: String) -> Unit) {
            val notices = HashMap<String, ContinueNotice>()
            repo.addAnyLibraryListener { id ->
                notices.getOrPut(id) { ContinueNotice(post) { notify(pathOf(id)) } }.changed()
            }
        }

        /**
         * Glass Home told when a profile is added, renamed, given another colour or picture, or deleted ([PROFILES_PATH]);
         * and, at its own address ([pathOf]: "items" for the first, which an older Glass Home's rows watch alone), when a
         * profile becomes a kids profile or stops being one: its rows then hold other titles. Main thread.
         */
        fun attachProfiles(profiles: Profiles, notify: (path: String) -> Unit) {
            val kids = HashMap<String, Boolean>()
            profiles.list().forEach { kids[it.id] = it.kids }
            profiles.addListener { change ->
                if (change.what != ProfileChange.What.LIST) return@addListener
                notify(PROFILES_PATH)
                for (p in profiles.list()) {
                    val was = kids.put(p.id, p.kids)
                    if (was != null && was != p.kids) notify(pathOf(p.id))
                }
            }
        }
    }
}
