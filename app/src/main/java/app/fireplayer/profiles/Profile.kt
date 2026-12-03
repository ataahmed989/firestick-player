package app.fireplayer.profiles

/**
 * One person's profile: their own Continue Watching, My List, watched marks, services order, rail shortcuts and Live TV
 * recents ([ProfileRules] has where each is kept). [color] is one of [ProfileRules.COLORS]; [initials] whether the
 * initials are drawn on the circle; [pic] when the picture was saved (0: none), which also stamps its cache.
 *
 * [kids]: a kids profile, which sees only titles [app.fireplayer.vod.data.KidsRules] allows. It and [liveGroups] are
 * kept apart from the list ([ProfileRules.encodeKids]), so an older FirePlayer rewriting the list never drops them.
 */
data class Profile(
    val id: String,
    val name: String,
    val color: Int = 0,
    val initials: Boolean = true,
    val pic: Long = 0L,
    val kids: Boolean = false,
    /** A kids profile's Live TV: null = Hidden; a list (even empty) = "Chosen groups". Ignored unless [kids]. */
    val liveGroups: List<GroupRef>? = null,
)

/** A Live TV group a kids profile may watch: a playlist's id and the group's id in it. */
data class GroupRef(val playlistId: String, val groupId: String)

/** What changed in [Profiles]: the current profile ([CURRENT]), the list ([LIST]: added, edited, removed), or [START]. */
data class ProfileChange(val what: What, val id: String?) {
    enum class What { CURRENT, LIST, START }
}
