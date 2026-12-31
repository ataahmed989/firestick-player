package app.fireplayer.sports.logos

import app.fireplayer.ui.Turns
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Takes every pack in the folder LOGO_PACKS names, one over the other as a viewer would, and says what each did: a
 * check of a real pack before it's sent to a TV. Real logos stay out of the project.
 */
class PacksOnHand {

    @Test fun each() {
        val folder = System.getenv("LOGO_PACKS")
        assumeTrue("set LOGO_PACKS to run", folder != null)
        val dir = Packs.folder()
        val store = LogoStore(dir)
        for (file in File(folder!!).listFiles { f -> f.name.endsWith(".zip") }!!.sorted()) {
            System.gc()
            val start = System.nanoTime()
            val staged = store.staging()
            var most = 0L
            val draft = LogoPack.open(file).use { p ->
                LogoIntake(store, staged, Turns({ false })) { _, _ -> null }.use { it.take(p) { _, _ -> most = maxOf(most, Runtime.getRuntime().run { totalMemory() - freeMemory() }) } }
            }
            val looked = System.nanoTime()
            store.commit(draft.index, staged)
            val done = System.nanoTime()
            println("PACK ${file.name}: ${draft.added} new, ${draft.replaced} replaced, ${draft.same} the same, ${draft.missing} missing, ${draft.rejected} not usable, ${draft.bytes} bytes; looked ${(looked - start) / 1_000_000} ms, kept ${(done - looked) / 1_000_000} ms; heap at most ${most shr 20} MB")
            val now = LogoStore(dir).read()
            assertEquals(now.marks.size, File(dir, "marks").list()!!.size)
            println("PACK now ${now.size} logos, ${now.marks.size} pictures, ${File(dir, "marks").listFiles()!!.sumOf { it.length() }} bytes, index ${File(dir, "index").length()} bytes; lion ${now.mark(LogoKey.parse("epl/league")!!)}")
        }
    }
}
