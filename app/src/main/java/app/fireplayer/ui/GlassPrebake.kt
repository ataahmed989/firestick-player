package app.fireplayer.ui

import android.os.Handler
import android.os.Looper
import android.os.Process
import app.fireplayer.playback.SpareRoom
import java.util.concurrent.Executors

/**
 * Spare time only ([SpareRoom]), Glass look only: the title page's buttons' glass drawings (its pills and its round
 * buttons, plain and chosen) are baked ahead on a thread of their own, so the first title page opened doesn't bake
 * them while it opens (some 17 ms on a Fire TV Stick 4K Max). [shapes] says which: each kind and its size in px,
 * worked out where the buttons are laid out. A drawing is only put where none is yet and only if it fits without
 * pushing a real one out ([GlassBakes.putAhead]); the ones nothing drew go when spare time ends ([spareOff]), and are
 * baked again in the next spare time (after a film, say, whose start let go of them). Main thread, but the baking.
 */
class GlassPrebake(
    private val density: Float,
    private val shapes: () -> List<Triple<Glass.Kind, Int, Int>>,
) : SpareRoom.Extra {
    override val what = "glass"

    private val main = Handler(Looper.getMainLooper())
    /** Moves on at every busy edge: a drawing baked for spare time that has ended isn't put. */
    private var round = 0
    private var baking = false

    private val task = Runnable { start() }

    override fun spareOn() {
        if (Glass.on) SpareRoom.whenQuiet(task)
    }

    override fun spareOff(): Int {
        round++
        return GlassBakes.dropPrebaked()
    }

    private fun start() = Perf.trace("glass prebake") {
        if (!Glass.on || baking || !SpareRoom.spare) return@trace
        val todo = ArrayList<GlassBakes.Ahead>(4)
        for ((kind, w, h) in shapes()) {
            if (w <= 0 || h <= 0) continue
            for (focused in booleanArrayOf(false, true)) {
                val a = GlassBakes.ahead(kind, focused, w, h, density, GlassBakes.CALM)
                if (!GlassBakes.has(a)) todo += a
            }
        }
        if (todo.isEmpty()) return@trace
        val at = round
        baking = true
        worker.execute {
            for (a in todo) {
                val bitmap = try {
                    Perf.trace("glass prebake") { GlassBakes.bakeAhead(a) }
                } catch (e: Throwable) {
                    null
                }
                main.post {
                    if (bitmap != null && at == round && SpareRoom.spare) GlassBakes.putAhead(a, bitmap)
                }
            }
            main.post { baking = false }
        }
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor { r ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "FirePlayerPrebake").apply { isDaemon = true }
        }
    }
}
