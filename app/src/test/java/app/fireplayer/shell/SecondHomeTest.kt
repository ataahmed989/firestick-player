package app.fireplayer.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondHomeTest {
    private val main = "android.intent.action.MAIN"
    private val launcher = "android.intent.category.LAUNCHER"
    private val leanback = "android.intent.category.LEANBACK_LAUNCHER"

    @Test
    fun aLauncherOpeningASecondHomeOverTheOpenOneClosesIt() {
        // Seen on the TV: opened with LEANBACK_LAUNCHER, then with LAUNCHER, two Homes in one task.
        assertTrue(SecondHome.closes(homesOpen = 1, isTaskRoot = false, action = main, categories = setOf(launcher)))
        assertTrue(SecondHome.closes(homesOpen = 1, isTaskRoot = false, action = main, categories = setOf(leanback)))
        // A launcher that names the screen without a category.
        assertTrue(SecondHome.closes(homesOpen = 1, isTaskRoot = false, action = main, categories = null))
    }

    @Test
    fun theFirstHomeAlwaysOpens() {
        // FirePlayer's first screen, however it's opened.
        assertFalse(SecondHome.closes(homesOpen = 0, isTaskRoot = true, action = main, categories = setOf(leanback)))
        // Over a film Glass Home opened on its own (the player is the task's first screen, no Home yet).
        assertFalse(SecondHome.closes(homesOpen = 0, isTaskRoot = false, action = main, categories = setOf(launcher)))
        // Recreated in place (a profile switch): the old one has gone and the new one is the task's first screen.
        assertFalse(SecondHome.closes(homesOpen = 0, isTaskRoot = true, action = main, categories = setOf(launcher)))
    }

    @Test
    fun theAppsOwnWaysBackToHomeAreLeftAlone() {
        // The player's Search sends its own intent (no action) to the open Home.
        assertFalse(SecondHome.closes(homesOpen = 1, isTaskRoot = false, action = null, categories = null))
        // Anything that isn't a launcher's MAIN.
        assertFalse(SecondHome.closes(homesOpen = 1, isTaskRoot = false, action = "android.intent.action.VIEW", categories = null))
        assertFalse(SecondHome.closes(homesOpen = 1, isTaskRoot = false, action = main, categories = setOf("android.intent.category.HOME")))
    }
}
