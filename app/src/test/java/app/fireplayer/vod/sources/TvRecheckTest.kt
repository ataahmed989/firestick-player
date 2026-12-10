package app.fireplayer.vod.sources

import app.fireplayer.vod.Hdr
import app.fireplayer.vod.SoundFormat
import app.fireplayer.vod.TvCapabilities
import app.fireplayer.vod.TvPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class TvRecheckTest {

    private fun tv(
        hdr: Set<Hdr> = setOf(Hdr.HDR10, Hdr.HDR10_PLUS, Hdr.HLG),
        w: Int = 3840,
        h: Int = 2160,
        sound: Set<SoundFormat> = setOf(SoundFormat.AC3, SoundFormat.EAC3),
        at: Long = 1L,
    ) = TvCapabilities(hdr, w, h, sound, at, dv7AsHdr10 = true)

    private val automatic: (TvCapabilities?) -> TvPlan = { TvPlans.automatic(it).copy(hdr10PlusReaches = true) }

    @Test
    fun theSameTvReadAgainIsNeitherWrittenNorRankedAgain() {
        val r = TvRecheck()
        // Another time, the same values in another order (a TV switching refresh rate for a film reads like this).
        val again = tv(hdr = linkedSetOf(Hdr.HLG, Hdr.HDR10_PLUS, Hdr.HDR10), sound = linkedSetOf(SoundFormat.EAC3, SoundFormat.AC3), at = 99L)
        assertEquals(TvRecheck.Step.Same, r.judge(tv(), again, connected = true, now = 0L, planOf = automatic))
    }

    @Test
    fun aTvThatIsNotThereSaysNothing() {
        val r = TvRecheck()
        val dark = tv(hdr = emptySet(), sound = emptySet())
        assertEquals(TvRecheck.Step.Unknown, r.judge(tv(), dark, connected = false, now = 0L, planOf = automatic))
        // A display that couldn't be read, or nothing read at all.
        assertEquals(TvRecheck.Step.Unknown, r.judge(tv(), tv(w = 0, h = 0), connected = true, now = 0L, planOf = automatic))
        assertEquals(TvRecheck.Step.Unknown, r.judge(tv(), null, connected = true, now = 0L, planOf = automatic))
    }

    @Test
    fun moreIsTakenAtOnceAndRanksAgain() {
        val r = TvRecheck()
        // HDR turned on at the TV's input (Samsung's Input Signal Plus).
        val sdr = tv(hdr = emptySet())
        val step = r.judge(sdr, tv(), connected = true, now = 0L, planOf = automatic)
        assertTrue(step is TvRecheck.Step.Take)
        assertTrue((step as TvRecheck.Step.Take).rerank)
        assertEquals(tv().hdr, step.caps.hdr)
        // A receiver switched on: more sound passes through.
        val more = tv(sound = setOf(SoundFormat.AC3, SoundFormat.EAC3, SoundFormat.EAC3_JOC, SoundFormat.TRUEHD))
        val s2 = r.judge(tv(), more, connected = true, now = 0L, planOf = automatic)
        assertTrue(s2 is TvRecheck.Step.Take && s2.rerank)
    }

    @Test
    fun lessIsTakenOnlyWhenReadAgainLater() {
        val r = TvRecheck(confirmMs = 4_000L)
        val noHdr = tv(hdr = emptySet())
        assertEquals(TvRecheck.Step.ReadAgain, r.judge(tv(), noHdr, connected = true, now = 10_000L, planOf = automatic))
        assertTrue(r.waiting)
        // Too soon: not yet.
        assertEquals(TvRecheck.Step.ReadAgain, r.judge(tv(), noHdr, connected = true, now = 13_999L, planOf = automatic))
        val step = r.judge(tv(), noHdr, connected = true, now = 14_000L, planOf = automatic)
        assertTrue(step is TvRecheck.Step.Take)
        assertTrue((step as TvRecheck.Step.Take).rerank)
        assertTrue(step.caps.hdr.isEmpty())
        assertFalse(r.waiting)
    }

    @Test
    fun lessThatGoesAwayIsNeverTaken() {
        val r = TvRecheck()
        // A TV waking reads as having no HDR for a moment, then as it was.
        assertEquals(TvRecheck.Step.ReadAgain, r.judge(tv(), tv(hdr = emptySet()), connected = true, now = 0L, planOf = automatic))
        assertEquals(TvRecheck.Step.Same, r.judge(tv(), tv(), connected = true, now = 5_000L, planOf = automatic))
        assertFalse(r.waiting)
        // Gone dark between the two readings: the one waiting is dropped too.
        assertEquals(TvRecheck.Step.ReadAgain, r.judge(tv(), tv(hdr = emptySet()), connected = true, now = 10_000L, planOf = automatic))
        assertEquals(TvRecheck.Step.Unknown, r.judge(tv(), tv(hdr = emptySet()), connected = false, now = 15_000L, planOf = automatic))
        assertEquals(TvRecheck.Step.ReadAgain, r.judge(tv(), tv(hdr = emptySet()), connected = true, now = 20_000L, planOf = automatic))
    }

    @Test
    fun readingsThatKeepChangingAreGivenUpOn() {
        val r = TvRecheck(confirmMs = 4_000L, maxRereads = 3)
        val flips = listOf(tv(hdr = emptySet()), tv(sound = emptySet()), tv(h = 1080, w = 1920), tv(hdr = setOf(Hdr.HLG)))
        var now = 0L
        for (i in 0 until 3) {
            assertEquals(TvRecheck.Step.ReadAgain, r.judge(tv(), flips[i], connected = true, now = now, planOf = automatic))
            now += 4_000L
        }
        assertEquals(TvRecheck.Step.GaveUp, r.judge(tv(), flips[3], connected = true, now = now, planOf = automatic))
        assertFalse(r.waiting)
    }

    @Test
    fun theViewersOwnPlanIsKeptAndNotRankedAgain() {
        val r = TvRecheck()
        // A custom plan ranks by itself, whatever the TV reads.
        val custom = TvPlan(false, listOf(setOf(Hdr.HDR10)), 1080, setOf(SoundFormat.AC3), maxMbps = 40)
        val planOf: (TvCapabilities?) -> TvPlan = { custom.copy(dv7AsHdr10 = it?.dv7AsHdr10, hdr10PlusReaches = true) }
        val step = r.judge(tv(hdr = setOf(Hdr.HDR10)), tv(), connected = true, now = 0L, planOf = planOf)
        assertTrue(step is TvRecheck.Step.Take)
        assertFalse((step as TvRecheck.Step.Take).rerank)
    }

    @Test
    fun hdr10PlusOffStaysOffAsTheTvGainsIt() {
        val r = TvRecheck()
        val off: (TvCapabilities?) -> TvPlan = { TvPlans.automatic(it).copy(hdr10PlusReaches = false) }
        val before = tv(hdr = setOf(Hdr.HDR10, Hdr.HLG))
        val step = r.judge(before, tv(), connected = true, now = 0L, planOf = off)
        assertTrue(step is TvRecheck.Step.Take && step.rerank)
        assertFalse(off((step as TvRecheck.Step.Take).caps).hdr10PlusReaches)
    }

    @Test
    fun aChangeThePlanDoesNotSeeIsWrittenWithoutRankingAgain() {
        val r = TvRecheck()
        // 2160 to 2176 lines: the same top resolution in the plan.
        val step = r.judge(tv(), tv(w = 4096, h = 2176), connected = true, now = 0L, planOf = automatic)
        assertTrue(step is TvRecheck.Step.Take)
        assertFalse((step as TvRecheck.Step.Take).rerank)
    }

    @Test
    fun theFirstReadingIsTaken() {
        val step = TvRecheck().judge(null, tv(), connected = true, now = 0L, planOf = automatic)
        assertTrue(step is TvRecheck.Step.Take && step.rerank)
        assertEquals(TvRecheck.Step.Unknown, TvRecheck().judge(null, tv(), connected = false, now = 0L, planOf = automatic))
    }

    @Test
    fun theLogSaysWhatChangedByName() {
        val line = TvRecheck.change(tv(), tv(hdr = setOf(Hdr.HDR10), sound = setOf(SoundFormat.AC3)))
        assertEquals("HDR: HDR (was HDR, HDR10+, HLG); sound: AC3 (was AC3, EAC3)", line)
    }

    /**
     * Held out: random readings of a TV that flickers (gone dark, handshakes, a receiver switching) against the rules.
     * Whatever comes, a reading with less in it is only ever taken when the same values were read connected at least
     * [TvRecheck.CONFIRM_MS] before with nothing taken in between, more is taken at once, and the same is never written.
     */
    @Test
    fun heldOutFlickeringTvsAreFollowedConservatively() {
        val shapes = listOf(
            tv(), tv(hdr = emptySet()), tv(sound = emptySet()), tv(hdr = setOf(Hdr.HDR10)),
            tv(sound = setOf(SoundFormat.AC3, SoundFormat.EAC3, SoundFormat.TRUEHD)), tv(w = 1920, h = 1080),
        )
        var lossesTaken = 0
        var gainsTaken = 0
        for (seed in 0 until 200) {
            val rnd = Random(seed.toLong())
            val r = TvRecheck()
            var saved = tv()
            var now = 0L
            // Each reading seen connected, and when, since the last one taken.
            val seen = ArrayList<Pair<TvCapabilities, Long>>()
            repeat(40) {
                now += 500L + rnd.nextInt(6_000)
                val read = shapes[rnd.nextInt(shapes.size)].copy(checkedAt = now)
                val connected = rnd.nextInt(5) != 0
                when (val step = r.judge(saved, read, connected, now, automatic)) {
                    is TvRecheck.Step.Take -> {
                        assertTrue(connected)
                        assertFalse(TvRecheck.same(saved, step.caps))
                        if (TvRecheck.gainsOnly(saved, step.caps)) {
                            gainsTaken++
                        } else {
                            lossesTaken++
                            val earlier = seen.filter { TvRecheck.same(it.first, step.caps) && now - it.second >= TvRecheck.CONFIRM_MS }
                            assertTrue("seed $seed: a loss taken on one reading", earlier.isNotEmpty())
                        }
                        saved = step.caps
                        seen.clear()
                    }
                    TvRecheck.Step.Same -> assertTrue(connected && TvRecheck.same(saved, read))
                    TvRecheck.Step.Unknown -> {
                        assertFalse(connected)
                        seen.clear()
                    }
                    else -> Unit
                }
                if (connected) seen += read to now
            }
        }
        assertTrue(lossesTaken > 50)
        assertTrue(gainsTaken > 50)
    }
}
