package app.fireplayer.vod

import org.junit.rules.ExternalResource
import java.util.TimeZone

/**
 * The TV's time zone while a test runs, put back after it. What's out goes by the day on the TV's clock
 * ([Episode.aired]), so a test of a moment near an episode's day says where its TV is.
 */
class TvZone(private val id: String = NEW_YORK) : ExternalResource() {
    private lateinit var own: TimeZone

    override fun before() {
        own = TimeZone.getDefault()
        moveTo(id)
    }

    override fun after() = TimeZone.setDefault(own)

    fun moveTo(id: String) = TimeZone.setDefault(TimeZone.getTimeZone(id))

    companion object {
        const val NEW_YORK = "America/New_York"
    }
}
