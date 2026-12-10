package app.fireplayer.vod.sources

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Point
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import app.fireplayer.data.Prefs
import app.fireplayer.player.DvBaseLayer
import app.fireplayer.player.TvWatch
import app.fireplayer.vod.Hdr
import app.fireplayer.vod.SoundFormat
import app.fireplayer.vod.ThisTv
import app.fireplayer.vod.TvCapabilities
import app.fireplayer.vod.TvPlan
import java.util.concurrent.Executor

/** The plan "Best for this TV" uses (design-brief §6.5), from a reading of the TV. Pure. */
object TvPlans {

    /**
     * Automatic: Dolby Vision first when the TV has it, then HDR10 and HDR10+ as equals (HDR10+ only when the TV reports
     * it: elsewhere an HDR10+ file shows as HDR10, [SourceRank.shownHdr]), then HLG; no tiers (SDR first) when the TV
     * shows no HDR. The tallest mode it has; the sound it takes as it is; what this Stick does with profile 7.
     */
    fun automatic(caps: TvCapabilities?): TvPlan {
        if (caps == null) return TvPlan(true, listOf(setOf(Hdr.HDR10, Hdr.HDR10_PLUS), setOf(Hdr.HLG)), 2160, emptySet())
        val dv7 = caps.dv7AsHdr10
        val tiers = ArrayList<Set<Hdr>>()
        if (Hdr.DOLBY_VISION in caps.hdr) tiers += setOf(Hdr.DOLBY_VISION)
        if (Hdr.HDR10 in caps.hdr || Hdr.HDR10_PLUS in caps.hdr) {
            tiers += if (Hdr.HDR10_PLUS in caps.hdr) setOf(Hdr.HDR10, Hdr.HDR10_PLUS) else setOf(Hdr.HDR10)
        }
        if (Hdr.HLG in caps.hdr) tiers += setOf(Hdr.HLG)
        val top = when {
            caps.maxHeight >= 2160 -> 2160
            caps.maxHeight >= 1440 -> 1440
            caps.maxHeight >= 1080 || caps.maxHeight <= 0 -> 1080
            else -> 720
        }
        return TvPlan(true, tiers, top, caps.passthrough, dv7AsHdr10 = dv7)
    }

    // One line each, so the reading and the user's plan survive restarts. Names only, no links.

    /** "HDR10,HLG;3840;2160;AC3;1700000000000;1": the last field, profile 7 as HDR10, came later (1, 0, or empty). */
    fun writeCaps(c: TvCapabilities): String =
        listOf(c.hdr.joinToString(",") { it.name }, c.maxWidth, c.maxHeight, c.passthrough.joinToString(",") { it.name }, c.checkedAt,
            c.dv7AsHdr10?.let { if (it) 1 else 0 } ?: "")
            .joinToString(";")

    /** A reading written by [writeCaps], or an older one without its last field ([TvCapabilities.dv7AsHdr10] null). */
    fun readCaps(text: String?): TvCapabilities? {
        val f = text?.split(';') ?: return null
        if (f.size != 5 && f.size != 6) return null
        return TvCapabilities(
            hdr = names(f[0], Hdr.entries),
            maxWidth = f[1].toIntOrNull() ?: return null,
            maxHeight = f[2].toIntOrNull() ?: return null,
            passthrough = names(f[3], SoundFormat.entries),
            checkedAt = f[4].toLongOrNull() ?: 0L,
            dv7AsHdr10 = when (f.getOrNull(5)) {
                "1" -> true
                "0" -> false
                else -> null
            },
        )
    }

    fun writePlan(p: TvPlan): String = listOf(
        p.hdrOrder.joinToString("/") { tier -> tier.joinToString(",") { it.name } },
        p.topHeight,
        p.sound.joinToString(",") { it.name },
        p.maxMbps ?: "",
    ).joinToString(";")

    fun readPlan(text: String?): TvPlan? {
        val f = text?.split(';') ?: return null
        if (f.size != 4) return null
        val tiers = f[0].split('/').filter { it.isNotEmpty() }.map { names(it, Hdr.entries) }.filter { it.isNotEmpty() }
        return TvPlan(false, tiers, f[1].toIntOrNull() ?: return null, names(f[2], SoundFormat.entries), f[3].toIntOrNull())
    }

    private fun <E : Enum<E>> names(text: String, all: List<E>): Set<E> =
        text.split(',').mapNotNull { n -> all.firstOrNull { it.name == n } }.toCollection(LinkedHashSet())
}

/**
 * Settings › This TV: reads what this Stick's TV reports (display HDR types and modes, sound passthrough) and what its
 * Dolby Vision decoders do with profile 7, and keeps the last reading and the user's own plan in [prefs]. The automatic
 * plan follows the last reading; a reading from before profile 7 was read is read again once. IMAX first: always and
 * HDR10+ (Auto or Off) are the viewer's settings ([settings], [Prefs.IMAX_FIRST_KEY], [Prefs.HDR10_PLUS_KEY]). Main
 * thread.
 *
 * The reading keeps itself up to date ([TvWatch]: [displayChanged], [soundChanged], [cameToFront]): once a burst of
 * changes has settled ([SETTLE_MS], on [loop]) the TV is read again off the main thread ([background]; its display, and
 * its sound when that may have changed), and [TvRecheck] decides whether that's the TV's now. Only a change is written,
 * and the lists rank again only when the plan they rank by changes. Profile 7 isn't read again (the Stick's own
 * decoders don't change with the TV). Without [loop], only Check again and the first reading read the TV, as before.
 */
class ThisTvReader(
    private val app: Context,
    private val prefs: SharedPreferences,
    private val clock: () -> Long,
    private val settings: SharedPreferences? = null,
    /** Where the reading's own checks wait for a burst of changes to settle (the main thread). */
    private val loop: MainLoop? = null,
    /** Where they read the TV, off the main thread; at once when null. */
    private val background: Executor? = null,
    /** Monotonic ms, for how far apart two readings are. */
    private val elapsed: () -> Long = { 0L },
    /** How a check reads the TV (sound too, or the display only): this Stick's own when null; tests give their own. */
    private val looker: ((Boolean) -> Look?)? = null,
) : ThisTv, TvWatch.Follower {

    /**
     * One look at the TV for a check: its HDR kinds (null when the display couldn't be read), largest mode, the sound
     * it takes (null when not read this time) and whether it's there at all ([connected]: it has an HDMI sound output;
     * none while the TV is off, asleep or unplugged).
     */
    class Look(val hdr: Set<Hdr>?, val maxWidth: Int, val maxHeight: Int, val sound: Set<SoundFormat>?, val connected: Boolean)

    @Volatile private var caps: TvCapabilities? = TvPlans.readCaps(prefs.getString(CAPS, null))

    /** Read once by [plan] this run already (a reading that can't tell profile 7 isn't read again and again). */
    private var readOnce = false

    private val recheck = TvRecheck()
    /** The coming check reads the sound too (it may have changed, or the app came back to the front). */
    private var soundToo = false
    /** What the coming check is for, for the log. */
    private var why = ""
    /** A check is reading the TV off the main thread; [lookAgain]: something changed while it did. */
    private var looking = false
    private var lookAgain = false
    private var lastLookAt = Long.MIN_VALUE
    /** No look before this ([elapsed]): the app's start is left to settle ([started]). */
    private var quietUntil = 0L
    /** The last check found the TV not there (said once in the log until it's back). */
    private var dark = false
    private val check = Runnable { look() }

    override fun capabilities(): TvCapabilities? = caps

    /** The plan may have changed (a new reading, the user's own plan, back to Automatic): lists in memory rank again. */
    var onChanged: (() -> Unit)? = null

    override fun checkAgain(onDone: (TvCapabilities) -> Unit) {
        val before = planOf(caps)
        val read = readNow()
        recheck.reset()
        onDone(read)
        if (planOf(read) != before) onChanged?.invoke()
    }

    /**
     * Follows the TV from now on ([watch]): its display and sound route, and the app coming back to the front; and one
     * check [STARTUP_CHECK_MS] after this, off the main thread, for a TV changed while the app wasn't running.
     */
    fun follow(watch: TvWatch, sound: Executor) {
        watch.follow(this)
        watch.watchSound(sound)
        started()
    }

    /**
     * The one check after start, [STARTUP_CHECK_MS] on; what changes before then (Media3 tells of the sound as it starts
     * watching) is read by that check, not sooner.
     */
    internal fun started() {
        quietUntil = elapsed() + STARTUP_CHECK_MS
        soon(sound = true, why = "start", delayMs = STARTUP_CHECK_MS)
    }

    // ---- TvWatch.Follower: main thread ----

    /** A refresh-rate switch for a film comes here too: it reads the display only, and finds it the same. */
    override fun displayChanged() = soon(sound = false, why = "display")

    override fun soundChanged() = soon(sound = true, why = "sound")

    /** A light check as the app comes back to the front: one a minute at most. */
    override fun cameToFront() {
        if (lastLookAt != Long.MIN_VALUE && elapsed() - lastLookAt < FRONT_GAP_MS) return
        soon(sound = true, why = "back to the front")
    }

    /** One check, [delayMs] after the last change asked for one (changes come in bursts: one check for a burst). */
    private fun soon(sound: Boolean, why: String, delayMs: Long = SETTLE_MS) {
        val l = loop ?: return
        if (sound) soundToo = true
        if (this.why.isEmpty() || !this.why.contains(why)) this.why = if (this.why.isEmpty()) why else "${this.why}, $why"
        l.remove(check)
        l.postDelayed(check, maxOf(delayMs, quietUntil - elapsed()))
    }

    private fun look() {
        if (looking) {
            lookAgain = true
            return
        }
        looking = true
        // A reading waiting to be read again is read whole.
        val sound = soundToo || recheck.waiting
        val reason = why
        soundToo = false
        why = ""
        lastLookAt = elapsed()
        val work = Runnable {
            val seen = runCatching { (looker ?: ::lookNow)(sound) }.getOrNull()
            val back = Runnable { settle(seen, reason) }
            loop?.post(back) ?: back.run()
        }
        background?.execute(work) ?: work.run()
    }

    private fun settle(seen: Look?, reason: String) {
        looking = false
        val saved = caps
        val hdr = seen?.hdr
        val read = if (seen == null || hdr == null) null else TvCapabilities(
            hdr = hdr,
            maxWidth = seen.maxWidth,
            maxHeight = seen.maxHeight,
            passthrough = seen.sound ?: saved?.passthrough ?: emptySet(),
            checkedAt = clock(),
            dv7AsHdr10 = saved?.dv7AsHdr10,
        )
        when (val step = recheck.judge(saved, read, seen?.connected == true, elapsed(), ::planOf)) {
            TvRecheck.Step.Same -> {
                dark = false
                // When it was last seen to be so, for Settings › This TV; nothing is written.
                caps = saved?.copy(checkedAt = clock())
                Log.i(TAG, "This TV checked ($reason): the same")
            }
            TvRecheck.Step.Unknown -> {
                if (!dark) Log.i(TAG, "This TV checked ($reason): not connected, or its display couldn't be read; its last reading is kept")
                dark = true
            }
            TvRecheck.Step.ReadAgain -> {
                dark = false
                Log.i(TAG, "This TV checked ($reason): reads as less (${read?.let { TvRecheck.change(saved, it) }}); read again in " +
                    "${TvRecheck.CONFIRM_MS / 1_000} s")
                soon(sound = true, why = "again", delayMs = TvRecheck.CONFIRM_MS)
            }
            TvRecheck.Step.GaveUp -> {
                dark = false
                Log.i(TAG, "This TV checked ($reason): its readings kept changing; its last reading is kept")
            }
            is TvRecheck.Step.Take -> {
                dark = false
                caps = step.caps
                prefs.edit().putString(CAPS, TvPlans.writeCaps(step.caps)).apply()
                Log.i(TAG, "This TV changed ($reason): ${TvRecheck.change(saved, step.caps)}; " +
                    if (step.rerank) "the lists rank again" else "the plan the lists rank by is the same")
                if (step.rerank) onChanged?.invoke()
            }
        }
        if (lookAgain) {
            lookAgain = false
            soon(sound = true, why = "changed while reading")
        }
    }

    private fun readNow(): TvCapabilities {
        val read = read()
        caps = read
        prefs.edit().putString(CAPS, TvPlans.writeCaps(read)).apply()
        return read
    }

    override fun plan(): TvPlan {
        // The first reading (or one from before profile 7 was read), while ranking: nothing to rank again for.
        if (!readOnce && caps?.dv7AsHdr10 == null) {
            readOnce = true
            runCatching { readNow() }
        }
        return planOf(caps)
    }

    /** The plan the lists rank by with [c] as the TV's reading: the viewer's own, else the automatic one. */
    private fun planOf(c: TvCapabilities?): TvPlan {
        // What this Stick does with profile 7, and whether HDR10+ reaches the TV, are the TV's, whatever the plan.
        val plus = hdr10PlusReaches()
        TvPlans.readPlan(prefs.getString(PLAN, null))?.let { return it.copy(dv7AsHdr10 = c?.dv7AsHdr10, hdr10PlusReaches = plus) }
        return TvPlans.automatic(c).copy(hdr10PlusReaches = plus)
    }

    override fun imaxAlways(): Boolean = settings?.getBoolean(Prefs.IMAX_FIRST_KEY, false) == true

    override fun setImaxAlways(on: Boolean) {
        val s = settings ?: return
        s.edit().putBoolean(Prefs.IMAX_FIRST_KEY, on).apply()
        onChanged?.invoke()
    }

    override fun hdr10PlusReaches(): Boolean = Prefs.hdr10PlusReachesIn(settings)

    override fun setHdr10PlusReaches(on: Boolean) {
        val s = settings ?: return
        s.edit().putBoolean(Prefs.HDR10_PLUS_KEY, on).apply()
        onChanged?.invoke()
    }

    override fun setPlan(plan: TvPlan) {
        prefs.edit().putString(PLAN, TvPlans.writePlan(plan.copy(automatic = false))).apply()
        onChanged?.invoke()
    }

    override fun useAutomatic() {
        prefs.edit().remove(PLAN).apply()
        onChanged?.invoke()
    }

    private fun read(): TvCapabilities {
        val display = TvWatch.display(app)
        return TvCapabilities(
            hdr = hdrOf(TvWatch.hdrTypes(display)) ?: emptySet(),
            maxWidth = display?.let { largest(it).x } ?: 0,
            maxHeight = display?.let { largest(it).y } ?: 0,
            passthrough = runCatching { passthrough() }.getOrDefault(emptySet()),
            checkedAt = clock(),
            dv7AsHdr10 = runCatching { dv7AsHdr10() }.getOrNull(),
        )
    }

    /** A check's look at the TV (off the main thread): the display, the sound when [sound], whether it's there. */
    private fun lookNow(sound: Boolean): Look {
        val display = TvWatch.display(app)
        val size = display?.let { runCatching { largest(it) }.getOrNull() }
        return Look(
            hdr = hdrOf(TvWatch.hdrTypes(display)),
            maxWidth = size?.x ?: 0,
            maxHeight = size?.y ?: 0,
            sound = if (sound) runCatching { passthrough() }.getOrNull() else null,
            connected = hdmiThere(),
        )
    }

    /**
     * Whether Fire OS has an HDMI sound output just now: none while the TV is off, asleep or unplugged, when what the
     * display and sound read says nothing of the TV. True where it can't be told (before Android 6).
     */
    private fun hdmiThere(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return true
        val outputs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return true
        return outputs.any { it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == HDMI_EARC }
    }

    /**
     * Whether this Stick plays Dolby Vision profile 7 as its HDR10 base layer, from its decoder lists as the film's
     * renderer reads them ([DvBaseLayer.baseLayerInstead]): true when none of its Dolby Vision decoders takes profile 7.
     */
    @OptIn(UnstableApi::class)
    private fun dv7AsHdr10(): Boolean {
        val dv = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false).map { info ->
            val levels = info.capabilities?.profileLevels
            DvBaseLayer.Decoder(info.name, if (levels == null) IntArray(0) else IntArray(levels.size) { levels[it].profile })
        }
        val hevc = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_H265, false, false).size
        return DvBaseLayer.baseLayerInstead(DvBaseLayer.PROFILE, dv, hevc)
    }

    /** [types] (Display.HdrCapabilities) as HDR kinds; null when they couldn't be read. */
    private fun hdrOf(types: IntArray?): Set<Hdr>? {
        if (types == null) return null
        return types.toList().mapNotNull {
            when (it) {
                1 -> Hdr.DOLBY_VISION
                2 -> Hdr.HDR10
                3 -> Hdr.HLG
                4 -> Hdr.HDR10_PLUS
                else -> null
            }
        }.toCollection(LinkedHashSet())
    }

    @SuppressLint("NewApi")
    @Suppress("DEPRECATION")
    private fun largest(display: Display): Point {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val best = display.supportedModes.maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight }
            if (best != null) return Point(best.physicalWidth, best.physicalHeight)
        }
        return Point().also { display.getRealSize(it) }
    }

    @OptIn(UnstableApi::class)
    private fun passthrough(): Set<SoundFormat> {
        val caps = AudioCapabilities.getCapabilities(app, AudioAttributes.DEFAULT, null)
        val out = LinkedHashSet<SoundFormat>()
        if (caps.supportsEncoding(C.ENCODING_AC3)) out += SoundFormat.AC3
        if (caps.supportsEncoding(C.ENCODING_E_AC3)) out += SoundFormat.EAC3
        if (caps.supportsEncoding(C.ENCODING_E_AC3_JOC)) out += SoundFormat.EAC3_JOC
        if (caps.supportsEncoding(C.ENCODING_DOLBY_TRUEHD)) out += SoundFormat.TRUEHD
        if (caps.supportsEncoding(C.ENCODING_DTS)) out += SoundFormat.DTS
        if (caps.supportsEncoding(C.ENCODING_DTS_HD)) out += SoundFormat.DTS_HD
        return out
    }

    companion object {
        const val FILE = "fireplayer_this_tv"
        private const val CAPS = "caps"
        private const val PLAN = "plan"
        private const val TAG = "FirePlayer"

        /** How long a burst of changes is waited out before the TV is read (an HDMI handshake takes about a second). */
        const val SETTLE_MS = 2_000L
        /** The check after the app starts, well after its first screen is up. */
        const val STARTUP_CHECK_MS = 8_000L
        /** Coming back to the front reads the TV once a minute at most. */
        const val FRONT_GAP_MS = 60_000L
        /** AudioDeviceInfo.TYPE_HDMI_EARC (Android 12), by number. */
        private const val HDMI_EARC = 29
    }
}
