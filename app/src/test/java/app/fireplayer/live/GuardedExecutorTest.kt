package app.fireplayer.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class GuardedExecutorTest {

    @Test
    fun aFailingDatabaseTaskIsDroppedNotFatalAndLaterWorkStillRuns() {
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val pool = Executors.newSingleThreadExecutor { r ->
            Thread(r).apply { setUncaughtExceptionHandler { _, e -> uncaught += e } }
        }
        val io = GuardedExecutor(pool, "test")
        val done = CountDownLatch(1)
        io.execute { throw IllegalStateException("database or disk is full") }
        io.execute { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        io.shutdown()
        assertTrue(io.awaitTermination(5, TimeUnit.SECONDS))
        assertEquals(emptyList<Throwable>(), uncaught.toList())
    }
}
