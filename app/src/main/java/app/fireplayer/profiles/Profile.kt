package app.fireplayer.profiles

/**
 * One person's profile: their own Continue Watching, My List, watched marks, services order, rail shortcuts and Live TV
 * recents ([ProfileRules] has where each is kept). [color] is one of [ProfileRules.COLORS]; [initials] whether the
 * initials are drawn on the circle; [pic] when the picture was saved (0: none), which also stamps its cache.
 */
data class Profile(
    val id: String,
    val name: String,
    val color: Int = 0,
    val initials: Boolean = true,
    val pic: Long = 0L,
)

/** What changed in [Profiles]: the current profile ([CURRENT]), the list ([LIST]: added, edited, removed), or [START]. */
data class ProfileChange(val what: What, val id: String?) {
    enum class What { CURRENT, LIST, START }
}
