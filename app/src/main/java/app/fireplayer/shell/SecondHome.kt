package app.fireplayer.shell

/**
 * FirePlayer opened again from a launcher while its Home is open. When the launcher's intent differs from the one
 * that first opened the app (another launcher, or the other launcher category), Android puts a second Home on top of
 * the first. Two Homes keep two copies of every page and share one live player, so a channel started in one could keep
 * playing after it closed. The second Home closes at once, and the open task (its Home, or a film over it) shows.
 */
object SecondHome {
    private const val MAIN = "android.intent.action.MAIN"
    private const val LAUNCHER = "android.intent.category.LAUNCHER"
    private const val LEANBACK_LAUNCHER = "android.intent.category.LEANBACK_LAUNCHER"

    /**
     * Whether a Home being created closes at once: another Home is open ([homesOpen]), this one isn't the first screen
     * of its task, and a launcher opened it (MAIN, with a launcher category or none).
     */
    fun closes(homesOpen: Int, isTaskRoot: Boolean, action: String?, categories: Set<String>?): Boolean {
        if (homesOpen <= 0 || isTaskRoot || action != MAIN) return false
        val c = categories.orEmpty()
        return c.isEmpty() || LAUNCHER in c || LEANBACK_LAUNCHER in c
    }
}
