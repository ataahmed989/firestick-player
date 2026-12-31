package app.fireplayer.live.ui

import app.fireplayer.live.ChannelKey

/**
 * The channels a launch was chosen from, in the order they were shown: Live TV search's channels, or a game's. Full
 * screen follows it (Channel ▲ / ▼, the list on Left) until the guide opens or Live TV is left ([LaunchNav]). Kept in
 * memory only: never a group, never stored.
 */
class LaunchList private constructor(val label: String, val keys: List<ChannelKey>, val source: Source) {

    enum class Source { SEARCH, GAME }

    /** What it's called over its channels. */
    val header: String get() = if (source == Source.SEARCH) "${OverlayRules.SEARCH} · $label" else label

    companion object {
        /** [keys] as shown when [chosen] was picked, each once; null when it isn't one of them. */
        fun of(label: String, keys: List<ChannelKey>, chosen: ChannelKey, source: Source): LaunchList? =
            keys.distinct().takeIf { chosen in it }?.let { LaunchList(label, it, source) }
    }
}

/** Which launch's list full screen follows (pure, unit-tested). Told of accepted tunes only: a refused one changes nothing. */
class LaunchNav {
    var active: LaunchList? = null
        private set

    /**
     * [key] plays: launched with [list]; or picked in one of the guide's lists ([elsewhere]), which is then the one to
     * follow; or reached some other way (Channel ▲ / ▼, the previous channel), which keeps the list while it's in it.
     */
    fun tuned(key: ChannelKey, list: LaunchList? = null, elsewhere: Boolean = false) {
        active = list ?: active?.takeIf { !elsewhere && key in it.keys }
    }

    /** Forgotten for good (the guide opened, Live TV was left); true when there was one. */
    fun clear(): Boolean = (active != null).also { active = null }
}
