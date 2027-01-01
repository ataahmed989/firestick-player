package app.fireplayer.ui

import app.fireplayer.profiles.ProfileRules

/**
 * Simple / Advanced Mode (user spec): a layer each profile has of its own that trims what the players' rows and menus
 * and two places in Settings show. Simple Mode keeps FirePlayer's own buttons, menus, fonts, icons and order and only
 * leaves things out; nothing it hides is switched off, reset or forgotten, and Advanced Mode shows it all again at once.
 * Switching never touches the film or channel playing: it changes what's shown, never the player.
 *
 * Pure, so it's unit-tested; the screens ask it and draw.
 */
object ModeRules {

    /** The row under App's header (Settings › App and the players' menus) that switches between the two. */
    const val LABEL = "Simple / Advanced Mode"
    const val SIMPLE = "Simple"
    const val ADVANCED = "Advanced"

    /** Every profile, new or already there, opens in Simple Mode until it's switched (and then keeps its choice). */
    const val SIMPLE_DEFAULT = true

    /** The row's value. */
    fun label(simple: Boolean): String = if (simple) SIMPLE else ADVANCED

    /**
     * Where profile [profileId]'s mode is saved: its own key ([ProfileRules.key]), the first profile's as it always was.
     * Settings › App switches the profile in use's; Settings › Profiles › a profile's own row switches that profile's.
     */
    fun key(profileId: String): String = ProfileRules.key(KEY, profileId)

    private const val KEY = "simple_mode"

    // ---- The players' Extra rows (Down ▾) -------------------------------------------------------------------------

    /** The VOD player's Extra row in Simple Mode, in its order: Audio delay and Settings left out. */
    val VOD_EXTRA = listOf("subDelay", "style", "display", "dim", "sleep")

    /** Live TV's Extra row in Simple Mode, in its order: External PiP, Audio delay and Settings left out. */
    val LIVE_EXTRA = listOf("multiview", "audio", "subStyle", "display", "dim", "sleep")

    /** Whether the Extra row's [key] shows: every one in Advanced Mode, Simple's own in Simple Mode. */
    fun showsExtra(simple: Boolean, live: Boolean, key: String): Boolean =
        !simple || key in (if (live) LIVE_EXTRA else VOD_EXTRA)

    /**
     * Where focus goes when the item it's on ([at] in [keys], the row's order) is no longer shown: the next one shown
     * to its right, else the nearest to its left; null when it's still shown, or none is.
     */
    fun focusAfterHiding(keys: List<String>, at: String?, shown: (String) -> Boolean): String? {
        val i = keys.indexOf(at)
        if (i < 0 || shown(keys[i])) return null
        for (j in i + 1 until keys.size) if (shown(keys[j])) return keys[j]
        for (j in i - 1 downTo 0) if (shown(keys[j])) return keys[j]
        return null
    }

    // ---- Info pods ------------------------------------------------------------------------------------------------

    /** The five info pods by their keys ([app.fireplayer.data.Prefs.hiddenChips]). */
    val PODS = listOf("quality", "fps", "format", "sound", "source")

    /** Simple Mode's pods start hidden, all five, until changed in Settings › Look (kept apart from Advanced Mode's). */
    val SIMPLE_PODS_HIDDEN: Set<String> = PODS.toSet()

    /** The pods' saved choice for each mode: never one for both, so switching resets neither. */
    const val PODS_KEY_ADVANCED = "chips_hidden"
    const val PODS_KEY_SIMPLE = "chips_hidden_simple"

    fun podsKey(simple: Boolean): String = if (simple) PODS_KEY_SIMPLE else PODS_KEY_ADVANCED

    /** The pods hidden in a mode, from what's saved for it ([saved] null: nothing saved yet). */
    fun hiddenPods(simple: Boolean, saved: Set<String>?): Set<String> =
        saved ?: if (simple) SIMPLE_PODS_HIDDEN else emptySet()

    // ---- Settings -------------------------------------------------------------------------------------------------

    /**
     * Whether the Settings tab and Search and App Settings list [category]: all of them but TiviMate titles in Simple
     * Mode (hidden, its titles keep working as they were set), and Sports in a [kids] profile, which has none.
     */
    fun showsCategory(simple: Boolean, category: SettingsCategory, kids: Boolean = false): Boolean =
        !(simple && category == SettingsCategory.TITLES) && !(kids && category == SettingsCategory.SPORTS)

    /** Whether the Settings tab ends with Open a link: not in Simple Mode. */
    fun showsOpenLink(simple: Boolean): Boolean = !simple

    /** Whether the title page says which source Play would start, and how it's made (its technical line). */
    fun showsSourceDetails(simple: Boolean): Boolean = !simple

    /**
     * Whether what Home made for one mode ([applied]: its Settings tab's rows; null before they're made) is made again
     * when Home comes back: the mode ([current]) was switched in a player's menu while Home waited behind it.
     */
    fun needsReapply(applied: Boolean?, current: Boolean): Boolean = applied != null && applied != current
}
