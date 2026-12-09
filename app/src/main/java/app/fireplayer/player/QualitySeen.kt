package app.fireplayer.player

import android.content.SharedPreferences
import android.net.Uri

/**
 * Writing what was measured and found of each copy played ([FILE]: its [MediaSpec] under its key, how it played
 * ([CopyHealth]) under "h|" and its frame rate under "fps|"), one copy's record at a time: a write never clears or
 * reads the whole store, so Continue Watching's frame rates and HDR findings, on every profile, stay with their copies.
 */
object QualitySeen {

    /** The store's file, app-wide. */
    const val FILE = "quality_seen"

    /** The key a provider's film or episode at [uri] is kept under ("<portal>|m|<id>", "<portal>|s|<id>"); null when it has none. */
    fun providerKey(uri: Uri): String? {
        val portal = NextEpisode.portal(uri) ?: return null
        val id = Copies.idIn(uri) ?: return null
        return "$portal|${if (NextEpisode.isEpisodeLink(uri)) "s" else "m"}|$id"
    }

    /** Keeps [text] under [key]; false when it was kept already (nothing written). */
    fun keep(store: SharedPreferences, key: String, text: String): Boolean {
        if (store.getString(key, null) == text) return false
        store.edit().putString(key, text).apply()
        return true
    }

    /**
     * Keeps that a play found the HDR10+ of the copy of [key] wanting ([why]: [Hdr10PlusWatch.MALFORMED],
     * [Hdr10PlusWatch.GAPS]), as it's found: added to what is kept of it, nothing else changed, whatever has been
     * measured. False when it was kept already.
     */
    fun keepHeld(store: SharedPreferences, key: String, why: Int): Boolean {
        val kept = store.getString(key, null)?.let { MediaSpec.decode(it) }
        if (kept != null && kept.hdr10PlusHeld == why) return false
        return keep(store, key, MediaSpec.encode(MediaSpec.merged(kept, MediaSpec(hdr10Plus = true, hdr10PlusHeld = why))))
    }
}
