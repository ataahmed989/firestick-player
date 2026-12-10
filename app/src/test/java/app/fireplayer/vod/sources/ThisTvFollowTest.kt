package app.fireplayer.vod.sources

import android.content.ContextWrapper
import app.fireplayer.data.MemoryPrefs
import app.fireplayer.vod.Hdr
import app.fireplayer.vod.SoundFormat
import app.fireplayer.vod.TvCapabilities
import app.fireplayer.vod.TvPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings › This TV following the TV on its own ([ThisTvReader] with [TvRecheck]), on a queue for the main thread. */
class ThisTvFollowTest {

    /** The main thread as a queue on a clock of its own. */
    private class Loop : MainLoop {
        var now = 0L
        private val due = ArrayList<Pair<Long, Runnable>>()
        override fun post(r: Runnable) {
            due += now to r
        }

        override fun postDelayed(r: Runnable, delayMs: Long) {
            due += (now + delayMs) to r
        }

        override fun remove(r: Runnable) {
            due.removeAll { it.second === r }
        }

        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = due.filter { it.first <= end }.minByOrNull { it.first } ?: break
                due.remove(next)
                if (next.first > now) now = next.first
                next.second.run()
            }
            now = end
        }
    }

    private val saved = TvCapabilities(
        setOf(Hdr.HDR10, Hdr.HDR10_PLUS, Hdr.HLG), 3840, 2160, setOf(SoundFormat.AC3, SoundFormat.EAC3), 1L, dv7AsHdr10 = true,
    )

    private class Tv(val loop: Loop, val prefs: MemoryPrefs, val reader: ThisTvReader, val looks: ArrayList<Boolean>) {
        var ranked = 0
        val written: String? get() = prefs.values["caps"] as String?
    }

    /** The TV as each look finds it: [look] may be changed between looks. */
    private var look = ThisTvReader.Look(saved.hdr, 3840, 2160, saved.passthrough, connected = true)

    private fun tv(plan: TvPlan? = null): Tv {
        val loop = Loop()
        val prefs = MemoryPrefs("caps" to TvPlans.writeCaps(saved))
        if (plan != null) prefs.values["plan"] = TvPlans.writePlan(plan)
        val looks = ArrayList<Boolean>()
        val reader = ThisTvReader(ContextWrapper(null), prefs, { 1_000_000L + loop.now }, null, loop = loop, background = null,
            elapsed = { loop.now }, looker = { sound -> looks += sound; look })
        return Tv(loop, prefs, reader, looks).also { t -> reader.onChanged = { t.ranked++ } }
    }

    @Test
    fun aBurstOfDisplayChangesIsOneLookAtTheDisplayAndNothingWritten() {
        val t = tv()
        val before = t.written
        // A refresh-rate switch for a film: several display changes in a second.
        repeat(5) {
            t.reader.displayChanged()
            t.loop.advance(200)
        }
        t.loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(listOf(false), t.looks)
        assertEquals(before, t.written)
        assertEquals(0, t.ranked)
        // The kept reading's time is when it was last seen to be so, in memory only.
        assertTrue(t.reader.capabilities()!!.checkedAt > 1L)
    }

    @Test
    fun aSoundRouteChangeReadsTheSoundAndRanksAgain() {
        val t = tv()
        look = ThisTvReader.Look(saved.hdr, 3840, 2160, setOf(SoundFormat.AC3, SoundFormat.EAC3, SoundFormat.TRUEHD), connected = true)
        t.reader.soundChanged()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(listOf(true), t.looks)
        assertEquals(1, t.ranked)
        assertTrue(SoundFormat.TRUEHD in TvPlans.readCaps(t.written)!!.passthrough)
        assertEquals(setOf(SoundFormat.AC3, SoundFormat.EAC3, SoundFormat.TRUEHD), t.reader.plan().sound)
    }

    @Test
    fun lessIsWrittenOnlyOnceASecondLookSaysTheSame() {
        val t = tv()
        val before = t.written
        look = ThisTvReader.Look(emptySet(), 3840, 2160, saved.passthrough, connected = true)
        t.reader.displayChanged()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(before, t.written)
        assertEquals(0, t.ranked)
        t.loop.advance(TvRecheck.CONFIRM_MS)
        assertEquals(listOf(false, true), t.looks)
        assertTrue(TvPlans.readCaps(t.written)!!.hdr.isEmpty())
        assertEquals(1, t.ranked)
        // No HDR at the TV: SDR first, nothing else.
        assertTrue(t.reader.plan().hdrOrder.isEmpty())
    }

    @Test
    fun lessForAMomentIsNeverWritten() {
        val t = tv()
        val before = t.written
        look = ThisTvReader.Look(emptySet(), 3840, 2160, saved.passthrough, connected = true)
        t.reader.displayChanged()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        // The TV's handshake is over before the second look.
        look = ThisTvReader.Look(saved.hdr, 3840, 2160, saved.passthrough, connected = true)
        t.loop.advance(TvRecheck.CONFIRM_MS)
        assertEquals(2, t.looks.size)
        assertEquals(before, t.written)
        assertEquals(0, t.ranked)
        // And nothing more is looked at after.
        t.loop.advance(60_000L)
        assertEquals(2, t.looks.size)
    }

    @Test
    fun aTvGoneDarkKeepsItsReading() {
        val t = tv()
        val before = t.written
        // The TV off: no HDMI sound output, and its display reading nothing worth having.
        look = ThisTvReader.Look(emptySet(), 1920, 1080, emptySet(), connected = false)
        t.reader.soundChanged()
        t.reader.displayChanged()
        t.loop.advance(ThisTvReader.SETTLE_MS + 60_000L)
        assertEquals(1, t.looks.size)
        assertEquals(before, t.written)
        assertEquals(0, t.ranked)
        assertEquals(saved.hdr, t.reader.capabilities()!!.hdr)
    }

    @Test
    fun nothingIsReadUntilTheAppHasSettledAfterStart() {
        val t = tv()
        t.reader.started()
        // Media3 tells of the sound as it starts watching, and the display may change early too: one look, at the end.
        t.loop.advance(500)
        t.reader.soundChanged()
        t.loop.advance(500)
        t.reader.displayChanged()
        t.loop.advance(ThisTvReader.STARTUP_CHECK_MS - 1_001)
        assertEquals(emptyList<Boolean>(), t.looks)
        t.loop.advance(1)
        assertEquals(listOf(true), t.looks)
        // After that, a change is looked at once it has settled, as always.
        t.reader.displayChanged()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(listOf(true, false), t.looks)
        assertEquals(0, t.ranked)
    }

    @Test
    fun comingBackToTheFrontIsOneLightCheckAMinute() {
        val t = tv()
        t.reader.cameToFront()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        t.reader.cameToFront()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(listOf(true), t.looks)
        t.loop.advance(ThisTvReader.FRONT_GAP_MS)
        t.reader.cameToFront()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(listOf(true, true), t.looks)
        assertEquals(0, t.ranked)
    }

    @Test
    fun theViewersOwnPlanStaysAsTheTvChanges() {
        val custom = TvPlan(false, listOf(setOf(Hdr.HDR10)), 1080, setOf(SoundFormat.AC3), maxMbps = 40)
        val t = tv(custom)
        look = ThisTvReader.Look(saved.hdr, 3840, 2160, setOf(SoundFormat.AC3, SoundFormat.EAC3, SoundFormat.DTS), connected = true)
        t.reader.soundChanged()
        t.loop.advance(ThisTvReader.SETTLE_MS)
        // The reading is written (Settings › This TV shows the TV as it is) but the lists rank by the viewer's plan.
        assertTrue(SoundFormat.DTS in TvPlans.readCaps(t.written)!!.passthrough)
        assertEquals(0, t.ranked)
        val plan = t.reader.plan()
        assertFalse(plan.automatic)
        assertEquals(setOf(SoundFormat.AC3), plan.sound)
        assertEquals(1080, plan.topHeight)
    }

    @Test
    fun aChangeWhileReadingIsLookedAtAgain() {
        val loop = Loop()
        val prefs = MemoryPrefs("caps" to TvPlans.writeCaps(saved))
        val looks = ArrayList<Boolean>()
        // The look runs off the main thread: held here until the test lets it finish.
        val held = ArrayList<Runnable>()
        val reader = ThisTvReader(ContextWrapper(null), prefs, { loop.now }, null, loop = loop,
            background = { held += it }, elapsed = { loop.now }, looker = { sound -> looks += sound; look })
        reader.displayChanged()
        loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(1, held.size)
        // The sound changes while the display is being read.
        reader.soundChanged()
        loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(1, held.size)
        held.removeAt(0).run()
        loop.advance(ThisTvReader.SETTLE_MS)
        assertEquals(1, held.size)
        held.removeAt(0).run()
        loop.advance(1)
        assertEquals(listOf(false, true), looks)
    }
}
