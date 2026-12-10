package app.fireplayer.vod.play

import app.fireplayer.player.CopyHealth
import app.fireplayer.player.CopyRank
import app.fireplayer.player.MediaSpec
import app.fireplayer.vod.Measured
import app.fireplayer.vod.sources.SourceRank

/**
 * When what a play measured ranks its title's Sources list again ([app.fireplayer.PlayerActivity]'s rememberQuality,
 * as a play keeps its figures; keepHeld, as it finds its HDR10+ wanting): only when something ranking reads of the copy
 * changed ([Facts]), against what was kept of it before this play ([newPlay]) and at each save since. Never for its
 * date, time watched, a rate's last decimals or the picture's rate drifting as the file loads, nor for the same finding
 * twice. Ranking again never changes the copy playing. Main thread.
 */
class MeasuredRerank {
    private var last: Facts? = null

    /**
     * What ranking reads of a copy's record ([SourceRank]): [spec] without what it doesn't (its date, time measured,
     * frame and sample rates, its sound's and picture's own data rates, a profile's words; the file's rate to the
     * Mb/s), whether its picture's measured data is [starved] for its frame, and its health as ranked now: [setAside]
     * (no picture, not the whole film), [buffered] lately, [stuttered] lately.
     */
    data class Facts(
        val spec: MediaSpec?,
        val setAside: Boolean,
        val buffered: Boolean,
        val stuttered: Boolean,
        val starved: Boolean,
    ) {
        companion object {
            fun of(spec: MediaSpec?, health: CopyHealth?, now: Long): Facts {
                val m = Measured(null, health, null)
                return Facts(
                    spec = spec?.copy(playedAt = 0, measuredSecs = 0, fps = 0f, sampleRate = 0, audioBps = 0,
                        audioHow = MediaSpec.How.NONE, videoBps = 0, videoHow = MediaSpec.How.NONE, profile = null,
                        overallBps = Math.round(spec.overallBps / 1_000_000.0) * 1_000_000L),
                    setAside = health?.setAside == true,
                    buffered = health?.buffers == true && SourceRank.troubled(m, now),
                    stuttered = SourceRank.stuttered(m, now),
                    starved = spec != null && spec.videoHow == MediaSpec.How.MEASURED && spec.videoBps > 0 && CopyRank.starved(spec),
                )
            }
        }
    }

    /** Another play began (a copy started, or the same again), [before]: what was kept of the copy then (null: nothing). */
    fun newPlay(before: Facts?) {
        last = before
    }

    /** This play's figures were just kept, [now] as they are: whether the list ranks again (what ranking reads changed). */
    fun kept(now: Facts): Boolean {
        if (now == last) return false
        last = now
        return true
    }

    /**
     * This play just found its HDR10+ wanting ([held], [MediaSpec.hdr10PlusHeld]), kept with the copy at once, before any
     * figure may have been: whether the list ranks again now (once a finding).
     */
    fun held(held: Int): Boolean {
        val l = last ?: Facts(null, setAside = false, buffered = false, stuttered = false, starved = false)
        if (l.spec?.hdr10PlusHeld == held) return false
        last = l.copy(spec = (l.spec ?: MediaSpec()).copy(hdr10PlusHeld = held))
        return true
    }
}
