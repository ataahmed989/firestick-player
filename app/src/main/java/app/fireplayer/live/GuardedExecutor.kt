package app.fireplayer.live

import android.util.Log
import app.fireplayer.player.SafeLog
import java.util.concurrent.ExecutorService

/**
 * Live TV's background work (the guide's and the settings windows' reads and writes): a task that fails (a full disk,
 * a damaged database) is logged by its kind and dropped, instead of taking the whole app down as a failure on a pool
 * thread does. [execute] only; a Future from submit already holds its task's failure.
 */
class GuardedExecutor(private val inner: ExecutorService, private val tag: String) : ExecutorService by inner {
    override fun execute(command: Runnable) {
        inner.execute {
            try {
                command.run()
            } catch (e: Exception) {
                Log.w(tag, "Background work failed (${SafeLog.kinds(e)})")
            }
        }
    }
}
