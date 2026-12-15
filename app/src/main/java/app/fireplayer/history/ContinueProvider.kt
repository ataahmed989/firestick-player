package app.fireplayer.history

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.util.Log
import app.fireplayer.data.KeyShare
import app.fireplayer.data.Settings
import app.fireplayer.profiles.ProfileData
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import app.fireplayer.titles.TitleService

/**
 * Glass Home's Continue Watching row reads FirePlayer Home's here (content://app.fireplayer.continue/items): the same
 * cards in the same order, at most 15 ([VodContinue.rows], [VodContinue.items]); the videos other apps opened here ([ContinueWatching]) are
 * kept but not listed. Asked with "?lists" (newer Glass Homes: their Movies and TV Shows tabs too), it answers in one
 * go Home's row, then the Movies page's, then the TV Shows page's ([VodContinue.lists]), each row with a "list" column
 * naming its list ("home", "movies", "shows"; a title can be in two). Each is its page's row as that page has it: with
 * the caught-up shows' new episodes where the page's Next Episodes row is off. An older FirePlayer answers it as it
 * answers items, without that column, which is how Glass Home tells. The notice on items covers them all (a page's Next
 * Episodes row switched on or off too). It removes a title from it (…/items/ID). For a show it lists every episode
 * (…/items/ID/episodes, see [ShowEpisodes]): that read blocks and may ask the provider and TMDB, so Glass Home makes it
 * off its main thread. An id of another app's video that Glass Home still has from before (earlier versions listed
 * them) is still answered: its episodes, its Remove, and its play ([ContinueWatching.ACTION_RESUME]). Only Glass Home
 * and FirePlayer itself are answered; anyone else gets nothing, without an error. The rows say what each title is and
 * how far along; never a login, nor where a title plays from.
 *
 * Profiles (…/profiles): each one's id, name, colour, initials, whether it's the first and has a picture, for Glass
 * Home's choice of whose Continue Watching it shows; its notice is told when one is added, edited or deleted. Items,
 * an item's Remove and a show's episodes asked with "?profile=<id>" are that profile's (a missing or unknown id: the
 * first profile's, exactly as before profiles), and each row names it ("profile"). The first profile's changes are
 * told at items, another's at profiles/<id> only, so an older Glass Home is woken by the first's alone. Reading never
 * changes the profile in use. An older FirePlayer answers profiles with an empty items cursor.
 *
 * The TMDB API key (call, method [KeyShare.METHOD]): Glass Home sends its copy and is answered with the one both keep
 * ([KeyShare.answerFrom]); only Glass Home, as its developer signed it, is answered.
 */
class ContinueProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val match = MATCHER.match(uri)
        val lists = match == ITEMS && uri.getQueryParameter(VodContinue.LISTS) != null
        val all = when (match) {
            EPISODES -> ShowEpisodes.COLUMNS
            PROFILES -> VodContinue.PROFILE_COLUMNS
            else -> VodContinue.columns(lists)
        }
        val columns = projection?.filter { it in all }?.toTypedArray()?.takeIf { it.isNotEmpty() } ?: all
        val cursor = MatrixCursor(columns)
        val context = context ?: return cursor
        if (!allowed()) return cursor
        if (match == PROFILES) {
            val rows = try {
                VodContinue.profileRows(Profiles.of(context).list(), columns) { p -> p.pic != 0L && ProfileData.picture(context, p.id).isFile }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't list the profiles: ${e.javaClass.simpleName}")
                emptyList()
            }
            for (row in rows) cursor.addRow(row)
            cursor.setNotificationUri(context.contentResolver, ContinueWatching.PROFILES)
            return cursor
        }
        if (match == EPISODES) {
            val episodes = try {
                val id = uri.pathSegments[1]
                if (LibraryContinue.isLibraryId(id)) VodContinue.episodes(context, id, profileOf(uri)) else ContinueWatching.episodes(context, id)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't list the show's episodes: ${e.javaClass.simpleName}")
                emptyList()
            }
            for (episode in episodes) {
                val values = episode.values()
                cursor.addRow(columns.map { values[it] })
            }
            return cursor
        }
        if (match != ITEMS) return cursor
        // FirePlayer Home's Continue Watching row, card for card; with ?lists, the Movies and TV Shows pages' after it.
        val profile = profileOf(uri)
        for (row in VodContinue.items(context, lists, columns, profile)) cursor.addRow(row)
        cursor.setNotificationUri(context.contentResolver, ContinueWatching.profileUri(profile))
        return cursor
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val context = context ?: return 0
        if (!allowed() || MATCHER.match(uri) != ITEM) return 0
        val id = uri.lastPathSegment ?: return 0
        return try {
            val removed = if (LibraryContinue.isLibraryId(id)) {
                // Never another profile's: a profile no longer listed (deleted while Glass Home showed it) removes nothing.
                val profile = ProfileRules.removalProfile(uri.getQueryParameter(ContinueWatching.PARAM_PROFILE), Profiles.of(context).list())
                profile != null && VodContinue.remove(context, id, profile)
            } else {
                ContinueWatching.remove(context, id)
            }
            if (removed) 1 else 0
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't remove from the watch history: ${e.javaClass.simpleName}")
            0
        }
    }

    override fun getType(uri: Uri): String? = when (MATCHER.match(uri)) {
        ITEMS -> "vnd.android.cursor.dir/vnd.${ContinueWatching.AUTHORITY}.item"
        ITEM -> "vnd.android.cursor.item/vnd.${ContinueWatching.AUTHORITY}.item"
        EPISODES -> "vnd.android.cursor.dir/vnd.${ContinueWatching.AUTHORITY}.episode"
        PROFILES -> "vnd.android.cursor.dir/vnd.${ContinueWatching.AUTHORITY}.profile"
        else -> null
    }

    // Only the player adds to it.
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    /**
     * The title server's starter, in its own process, asking once after an update whether TiviMate titles are on
     * ([app.fireplayer.titles.TitleService.SYNC]): the app starts or stops it from its own settings. FirePlayer only.
     */
    override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle? {
        val own = context ?: return null
        // The TMDB key shared with Glass Home ([KeyShare]): Glass Home alone, as its developer signed it.
        if (method == KeyShare.METHOD) {
            return try {
                KeyShare.answerFrom(own, runCatching { callingPackage }.getOrNull(), extras)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't share the TMDB key: ${e.javaClass.simpleName}")
                null
            }
        }
        if (method == TitleService.SYNC && runCatching { callingPackage }.getOrNull() == own.packageName) {
            Settings.syncTitles(own)
        }
        return null
    }

    /** The profile [uri] asks about ([ContinueWatching.PARAM_PROFILE]): the first when none is named or it isn't listed. */
    private fun profileOf(uri: Uri): String {
        val asked = uri.getQueryParameter(ContinueWatching.PARAM_PROFILE) ?: return ProfileRules.FIRST
        val context = context ?: return ProfileRules.FIRST
        return ProfileRules.resolve(asked, Profiles.of(context).list())
    }

    /** Glass Home, or FirePlayer itself. */
    private fun allowed(): Boolean {
        val caller = runCatching { callingPackage }.getOrNull() ?: return false
        return caller == GLASS_HOME || caller == context?.packageName
    }

    private companion object {
        const val TAG = "FirePlayerContinue"
        const val GLASS_HOME = "app.glasshome.launcher"
        const val ITEMS = 1
        const val ITEM = 2
        const val EPISODES = 3
        const val PROFILES = 4
        val MATCHER = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(ContinueWatching.AUTHORITY, ContinueNotice.PROFILES_PATH, PROFILES)
            addURI(ContinueWatching.AUTHORITY, "items", ITEMS)
            addURI(ContinueWatching.AUTHORITY, "items/*", ITEM)
            addURI(ContinueWatching.AUTHORITY, "items/*/episodes", EPISODES)
        }
    }
}
