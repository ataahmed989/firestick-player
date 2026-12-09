package app.fireplayer.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What one copy of a film or episode is made of: its picture and sound as the file declares them, and how much data
 * each carries. Every number says where it came from ([How]); what nobody said is left unknown (0 or null), never
 * guessed. No score: copies are compared on what was measured or stated (see [CopyRank]).
 */
data class MediaSpec(
    /** "HEVC", "H.264", "AV1", "VP9", "MPEG-2", "VC-1". */
    val videoCodec: String? = null,
    /** The codec's profile as the file has it: "Main 10", "High". */
    val profile: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f,
    /** 8, 10 or 12; 0 when the file doesn't say. */
    val bitDepth: Int = 0,
    /** "Dolby Vision", "HDR10", "HLG", or "SDR" (only when the file says which). */
    val hdr: String? = null,
    /** The picture's own data rate, bits a second. */
    val videoBps: Long = 0,
    val videoHow: How = How.NONE,
    /** "TrueHD", "DD+", "DD", "DTS-HD MA", "DTS-HD", "DTS:X", "DTS", "AC-4", "AAC", "FLAC", "Opus", "PCM", "MP3". */
    val audioCodec: String? = null,
    /** Dolby Atmos, as the stream (E-AC-3 JOC) or its track says. */
    val atmos: Boolean = false,
    val channels: Int = 0,
    val sampleRate: Int = 0,
    val audioBps: Long = 0,
    val audioHow: How = How.NONE,
    /** The whole file's average data rate (picture, sound and the rest), bits a second. */
    val overallBps: Long = 0,
    val sizeBytes: Long = 0,
    /** How much of the film the measured rates were counted over, in seconds (all plays together). */
    val measuredSecs: Long = 0,
    /** The languages of its sound tracks and of the subtitles inside the file, ISO 639-1, comma-separated ("en,fr"). */
    val audioLangs: String = "",
    val subLangs: String = "",
    /**
     * The Dolby Vision profile whose HDR10 base layer is what this TV played ([DvBaseLayer]: 7, its [hdr] then "HDR10");
     * 0 when it played as the file has it.
     */
    val dvBaseLayer: Int = 0,
    /** The Dolby Vision profile of the track ("dvhe.08.06": 8); 0 when it isn't Dolby Vision or doesn't say. */
    val dvProfile: Int = 0,
    /** Which kind of decoder played the picture ([Decoder.PLAIN]: a Dolby Vision file on the HEVC decoder). */
    val decoder: Decoder = Decoder.UNKNOWN,
    /** HDR10+ dynamic metadata was seen in the picture ([PlayFacts.Stream.hdr10PlusSeen]). */
    val hdr10Plus: Boolean = false,
    /**
     * Whether HDR10's static brightness data (mastering display, MaxCLL) went to the TV with an HDR picture, the file's
     * own or the generic data FirePlayer gives a Dolby Vision picture it plays as HDR10: true or false when known, null
     * when not known or not HDR. A picture without it is tone-mapped blind by the TV.
     */
    val hdrInfo: Boolean? = null,
    /** When it last played here (epoch ms; the "✓ played" date); 0 when not known. */
    val playedAt: Long = 0,
    /**
     * A Dolby Vision file's base layer as read when it played ([DvBaseLayer.baseSignal]): [DvBaseLayer.SIGNAL_HDR10],
     * [DvBaseLayer.SIGNAL_SDR], [DvBaseLayer.SIGNAL_HLG], [DvBaseLayer.SIGNAL_BLU_RAY]; 0 when not known.
     */
    val dvSignal: Int = 0,
    /**
     * Why the HDR10+ in the file ([hdr10Plus]) isn't given to this TV, for a reason of the file's own that its play here
     * found ([PlayFacts.Stream.hdr10PlusHeld]): [Hdr10PlusWatch.HYBRID] (added to a Dolby Vision file the HEVC decoder plays,
     * not 8.1), [Hdr10PlusWatch.MALFORMED], [Hdr10PlusWatch.GAPS]. The TV gets the steady HDR10 inside, so the copy is ranked and
     * named as HDR10 here ([app.fireplayer.vod.sources.SourceRank.asPlayedHere]). 0 when its HDR10+ is used wherever the
     * TV takes it. The numbers are kept between plays: they never change.
     */
    val hdr10PlusHeld: Int = 0,
) {
    /** The kind of video decoder that played it. */
    enum class Decoder {
        UNKNOWN,
        /** A Dolby Vision decoder: the picture was shown as Dolby Vision. */
        DOLBY_VISION,
        /** A plain one (HEVC, AVC, AV1): a Dolby Vision file showed the HDR10 (or SDR) picture inside it. */
        PLAIN,
    }

    /** Where a number came from. */
    enum class How(val label: String) {
        NONE(""),
        /** Counted by FirePlayer from the film as it loaded. */
        MEASURED("measured"),
        /** Written in the file by the tool that made it (MKV statistics) or by the provider's probe of it. */
        STATED("stated"),
        /** The whole file's rate less its sound's: close, not exact. */
        ESTIMATED("about"),
    }

    /**
     * How many bits of picture each pixel of each frame gets: the same codec at a higher figure has more to draw it
     * with. Only for comparing copies of one codec; 0 when any number it needs is unknown.
     */
    val bitsPerPixel: Double get() =
        if (videoBps > 0 && width > 0 && height > 0 && fps > 0) videoBps / (width.toDouble() * height * fps) else 0.0

    /** "HEVC · 10-bit · HDR10 · 19.8 Mb/s": the compact pod's line, of what is known. */
    fun pictureLine(): String? = listOfNotNull(
        videoCodec,
        bitDepth.takeIf { it > 8 }?.let { "$it-bit" },
        hdr?.takeIf { it != "SDR" },
        videoBps.takeIf { it > 0 }?.let { mbps(it) },
    ).joinToString(" · ").ifEmpty { null }

    /**
     * Picture & sound's "Range": "HDR10", "SDR", or, on a TV that reports no HDR ([hdrScreen] false), "HDR10 · shown as
     * SDR (TV reports no HDR)": the Fire TV turns the picture into SDR for it, so its HDR isn't what's seen. Dolby Vision
     * played as its base layer says so: "HDR10 (Dolby Vision profile 7 base layer)"; a Dolby Vision file the HEVC
     * decoder played ([Decoder.PLAIN], not profile 5) is the picture inside it, as its record or picture says
     * ([dvSignal]): "HDR10 (Dolby Vision profile 8 file)", "HLG (…)", "SDR (…)", the Sources window's words; "Dolby
     * Vision profile 8 file" while that isn't known. HDR10+ seen in the picture ([hdr10Plus]) is said as what the TV
     * gets of it: "HDR10+ in the file · TV gets HDR10" ("… · TV gets HDR10 (Dolby Vision profile 7 base layer)"), as
     * on the user's Sticks, where it never reached the TV from FirePlayer; "HDR10+" only where Settings › This TV says it
     * reaches the TV ([plusReaches]); and HDR10+ kept from the TV for a reason of the file's own ([hdr10PlusHeld]) says
     * so whatever the setting: "HDR10+ in the file, not used · TV gets HDR10 (Dolby Vision profile 8 file)".
     */
    fun rangeLine(hdrScreen: Boolean, plusReaches: Boolean = false): String {
        val plainDv = hdr == "Dolby Vision" && decoder == Decoder.PLAIN && dvProfile != 5
        // What the TV is sent of the picture.
        val tv = when {
            dvBaseLayer > 0 -> DvBaseLayer.words(dvBaseLayer)
            plainDv -> {
                val file = "Dolby Vision " + (if (dvProfile > 0) "profile $dvProfile " else "") + "file"
                when (dvSignal) {
                    DvBaseLayer.SIGNAL_HDR10, DvBaseLayer.SIGNAL_BLU_RAY -> "HDR10 ($file)"
                    DvBaseLayer.SIGNAL_HLG -> "HLG ($file)"
                    DvBaseLayer.SIGNAL_SDR -> "SDR ($file)"
                    else -> file
                }
            }
            else -> hdr
        }
        val shown = when {
            tv == null || !hdr10Plus || !hdrScreen || !tv.startsWith("HDR10") -> tv
            hdr10PlusHeld != 0 -> "HDR10+ in the file, not used · TV gets $tv"
            plusReaches -> "HDR10+" + tv.removePrefix("HDR10")
            else -> "HDR10+ in the file · TV gets $tv"
        }
        return when {
            shown == null -> "Not stated by the file"
            hdr != "SDR" && !hdrScreen -> "$shown · shown as SDR (TV reports no HDR)"
            else -> shown
        }
    }

    /** "TrueHD Atmos 7.1", "DD+ 5.1", "Stereo": the sound pod. */
    fun soundLine(): String? {
        val layout = channelsLabel(channels)
        val name = audioCodec?.let { if (atmos) "$it Atmos" else it }
        return listOfNotNull(name, layout).joinToString(" ").ifEmpty { null }
    }

    companion object {
        /**
         * [spec] as one line of text, to keep between plays ([decode] reads it back). Field 25 stays empty: it held a
         * measured picture shape once (records with it, and with the shape's looks after the date, still read). Field 27,
         * the Dolby Vision base signal, came later: a record without it (or with those looks there) reads 0, and an older
         * version ignores it. Field 28, why its HDR10+ isn't used ([hdr10PlusHeld]), later still, the same way.
         */
        fun encode(spec: MediaSpec): String = listOf(
            spec.videoCodec.orEmpty(), spec.profile.orEmpty(), spec.width, spec.height, spec.fps, spec.bitDepth,
            spec.hdr.orEmpty(), spec.videoBps, spec.videoHow.name, spec.audioCodec.orEmpty(), if (spec.atmos) 1 else 0,
            spec.channels, spec.sampleRate, spec.audioBps, spec.audioHow.name, spec.overallBps, spec.sizeBytes,
            spec.measuredSecs, spec.audioLangs, spec.subLangs, spec.dvBaseLayer, spec.dvProfile, spec.decoder.name,
            if (spec.hdr10Plus) 1 else 0, spec.hdrInfo?.let { if (it) 1 else 0 } ?: "", "", spec.playedAt, spec.dvSignal,
            spec.hdr10PlusHeld,
        ).joinToString(SEP) { it.toString().replace(SEP, " ") }

        fun decode(text: String): MediaSpec? {
            val f = text.split(SEP)
            if (f.size < 17) return null
            fun s(i: Int) = f[i].ifEmpty { null }
            fun l(i: Int) = f[i].toLongOrNull() ?: 0L
            fun how(i: Int) = runCatching { How.valueOf(f[i]) }.getOrDefault(How.NONE)
            return MediaSpec(
                videoCodec = s(0), profile = s(1), width = l(2).toInt(), height = l(3).toInt(),
                fps = f[4].toFloatOrNull() ?: 0f, bitDepth = l(5).toInt(), hdr = s(6), videoBps = l(7), videoHow = how(8),
                audioCodec = s(9), atmos = f[10] == "1", channels = l(11).toInt(), sampleRate = l(12).toInt(),
                audioBps = l(13), audioHow = how(14), overallBps = l(15), sizeBytes = l(16),
                measuredSecs = if (f.size > 17) l(17) else 0L,
                audioLangs = f.getOrNull(18).orEmpty(),
                subLangs = f.getOrNull(19).orEmpty(),
                dvBaseLayer = f.getOrNull(20)?.toIntOrNull() ?: 0,
                dvProfile = f.getOrNull(21)?.toIntOrNull() ?: 0,
                decoder = f.getOrNull(22)?.let { d -> Decoder.entries.firstOrNull { it.name == d } } ?: Decoder.UNKNOWN,
                hdr10Plus = f.getOrNull(23) == "1",
                hdrInfo = when (f.getOrNull(24)) {
                    "1" -> true
                    "0" -> false
                    else -> null
                },
                playedAt = f.getOrNull(26)?.toLongOrNull() ?: 0L,
                dvSignal = f.getOrNull(27)?.toIntOrNull() ?: 0,
                hdr10PlusHeld = heldRead(f.getOrNull(28)?.toIntOrNull(), f.getOrNull(27)?.toIntOrNull() ?: 0),
            )
        }

        /**
         * What was measured of a copy before ([kept]) and in this play ([now]), as one: each rate weighted by how much
         * film it was counted over, so a copy's figure firms up every time it's played instead of following one scene.
         * A record whose rates were counted over no film yet ([measuredSecs] 0: a finding kept the moment it's made, a
         * save in a play's first seconds) leaves the other's rates as they are, and what either one knows that the other
         * doesn't (a field of [now]'s left unknown) is kept, so a partial record never wipes out a whole one.
         */
        fun merged(kept: MediaSpec?, now: MediaSpec): MediaSpec {
            if (kept == null) return now
            val a = kept.measuredSecs.coerceAtLeast(0L)
            val b = now.measuredSecs.coerceAtLeast(0L)
            fun mix(x: Long, y: Long) = if (x > 0 && y > 0) (x * a + y * b) / (a + b) else maxOf(x, y)
            // The rates: both plays' weighted together; else those of the one counted over film; else whichever says.
            val videoBps: Long
            val audioBps: Long
            val videoHow: How
            val audioHow: How
            when {
                a > 0 && b > 0 -> {
                    videoBps = mix(kept.videoBps, now.videoBps)
                    audioBps = mix(kept.audioBps, now.audioBps)
                    videoHow = if (now.videoBps > 0) now.videoHow else kept.videoHow
                    audioHow = if (now.audioBps > 0) now.audioHow else kept.audioHow
                }
                a > 0 -> {
                    videoBps = kept.videoBps.takeIf { it > 0 } ?: now.videoBps
                    audioBps = kept.audioBps.takeIf { it > 0 } ?: now.audioBps
                    videoHow = if (kept.videoBps > 0) kept.videoHow else now.videoHow
                    audioHow = if (kept.audioBps > 0) kept.audioHow else now.audioHow
                }
                else -> {
                    videoBps = now.videoBps.takeIf { it > 0 } ?: kept.videoBps
                    audioBps = now.audioBps.takeIf { it > 0 } ?: kept.audioBps
                    videoHow = if (now.videoBps > 0) now.videoHow else kept.videoHow
                    audioHow = if (now.audioBps > 0) now.audioHow else kept.audioHow
                }
            }
            // What the file is: the newest that says; HDR10+ once seen.
            val video = now.videoCodec != null
            val audio = now.audioCodec != null
            return MediaSpec(
                videoCodec = now.videoCodec ?: kept.videoCodec,
                profile = now.profile ?: kept.profile,
                width = now.width.takeIf { it > 0 } ?: kept.width,
                height = now.height.takeIf { it > 0 } ?: kept.height,
                fps = now.fps.takeIf { it > 0f } ?: kept.fps,
                bitDepth = now.bitDepth.takeIf { it > 0 } ?: kept.bitDepth,
                hdr = now.hdr ?: kept.hdr,
                videoBps = videoBps,
                videoHow = videoHow,
                audioCodec = now.audioCodec ?: kept.audioCodec,
                atmos = if (audio) now.atmos else kept.atmos,
                channels = now.channels.takeIf { it > 0 } ?: kept.channels,
                sampleRate = now.sampleRate.takeIf { it > 0 } ?: kept.sampleRate,
                audioBps = audioBps,
                audioHow = audioHow,
                overallBps = now.overallBps.takeIf { it > 0 } ?: kept.overallBps,
                sizeBytes = now.sizeBytes.takeIf { it > 0 } ?: kept.sizeBytes,
                measuredSecs = (a + b).coerceAtMost(MAX_MEASURED_SECS),
                audioLangs = now.audioLangs.ifEmpty { kept.audioLangs },
                subLangs = now.subLangs.ifEmpty { kept.subLangs },
                dvBaseLayer = if (video) now.dvBaseLayer else kept.dvBaseLayer,
                dvProfile = now.dvProfile.takeIf { it > 0 } ?: kept.dvProfile,
                decoder = now.decoder.takeIf { it != Decoder.UNKNOWN } ?: kept.decoder,
                hdr10Plus = now.hdr10Plus || kept.hdr10Plus,
                hdrInfo = now.hdrInfo ?: kept.hdrInfo,
                playedAt = maxOf(now.playedAt, kept.playedAt),
                dvSignal = now.dvSignal.takeIf { it > 0 } ?: kept.dvSignal,
                hdr10PlusHeld = heldAfter(kept, now),
            )
        }

        /**
         * Why a copy's HDR10+ isn't used ([hdr10PlusHeld]) after a play ([now]) of one whose earlier plays said [kept]:
         * what this play found; else nothing once a play on the HEVC decoder that saw its HDR10+ no longer held it for
         * being added to a Dolby Vision file; else what was found before, which a short play, one on a TV that takes no
         * HDR10+ at all, or one on a Dolby Vision decoder (which shows the file's Dolby Vision, its HDR10+ unused:
         * [app.fireplayer.vod.sources.SourceRank.asPlayedHere] doesn't count the finding then) doesn't look for again.
         */
        private fun heldAfter(kept: MediaSpec, now: MediaSpec): Int = when {
            now.hdr10PlusHeld != 0 -> now.hdr10PlusHeld
            kept.hdr10PlusHeld == Hdr10PlusWatch.HYBRID && now.hdr10Plus && now.decoder != Decoder.DOLBY_VISION -> 0
            else -> kept.hdr10PlusHeld
        }

        /** The reasons a record may hold ([hdr10PlusHeld]): the film's own, never the TV's or the setting's. */
        private val HELD = setOf(Hdr10PlusWatch.HYBRID, Hdr10PlusWatch.MALFORMED, Hdr10PlusWatch.GAPS)

        /**
         * A record's [hdr10PlusHeld] ([why]) as it holds now: added to a Dolby Vision file ([Hdr10PlusWatch.HYBRID]),
         * kept by 1.0.437 and earlier for a profile 8.1 copy too ([signal] [DvBaseLayer.SIGNAL_HDR10]), holds no longer
         * there: that HDR10+ goes to the TV now, until a play finds it wanting. A number this version doesn't know: 0.
         */
        private fun heldRead(why: Int?, signal: Int): Int = when {
            why == null || why !in HELD -> 0
            why == Hdr10PlusWatch.HYBRID && signal == DvBaseLayer.SIGNAL_HDR10 -> 0
            else -> why
        }

        /** [hdr10PlusHeld] in a few words, for a source's Details. */
        fun heldWords(why: Int): String = when (why) {
            Hdr10PlusWatch.HYBRID -> "added to a Dolby Vision file"
            Hdr10PlusWatch.MALFORMED -> "its values are broken"
            else -> "not on every frame"
        }

        /** Past this much film, older plays count as much as new ones never more. */
        private const val MAX_MEASURED_SECS = 4 * 3600L

        private const val SEP = "|"

        /** "19.8 Mb/s", "850 kb/s". */
        fun mbps(bps: Long): String = when {
            bps >= 10_000_000 -> String.format(Locale.US, "%.0f Mb/s", bps / 1e6)
            bps >= 1_000_000 -> String.format(Locale.US, "%.1f Mb/s", bps / 1e6)
            else -> "${(bps / 1000.0).roundToInt()} kb/s"
        }

        /** "6.57 GB", "870 MB". */
        fun size(bytes: Long): String = when {
            bytes >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", bytes / 1e9)
            else -> "${(bytes / 1e6).roundToInt()} MB"
        }

        fun channelsLabel(channels: Int): String? = when (channels) {
            1 -> "Mono"
            2 -> "Stereo"
            3 -> "2.1"
            6 -> "5.1"
            7 -> "6.1"
            8 -> "7.1"
            in 4..16 -> "$channels ch"
            else -> null
        }

        /**
         * The picture and sound tracks playing, as the file declares them (no bitrates: those are measured). [baseLayer]:
         * the video is Dolby Vision played as its HDR10 base layer ([DvBaseLayer.playedAsBase]), so HDR10 is what's seen.
         * [decoderMime]: the video decoder's MIME type ([PlayFacts.Stream.decoderMime]); [hdr10Plus]: HDR10+ seen in the
         * picture ([PlayFacts.Stream.hdr10PlusSeen]); [hdr10PlusHeld]: why it isn't given to the TV, for a reason of the file's
         * own ([PlayFacts.Stream.hdr10PlusHeld]), counted only with HDR10+ seen.
         */
        @OptIn(UnstableApi::class)
        fun of(
            video: Format?,
            audio: Format?,
            baseLayer: Boolean = false,
            decoderMime: String? = null,
            hdr10Plus: Boolean = false,
            hdr10PlusHeld: Int = 0,
        ): MediaSpec {
            val v = video
            val codecs = v?.codecs
            val mime = v?.sampleMimeType
            val color = v?.colorInfo
            val depth = color?.lumaBitdepth?.takeIf { it in 8..16 } ?: bitDepthIn(codecs)
            val dv = mime == MimeTypes.VIDEO_DOLBY_VISION || codecs?.let { DV_CODECS.containsMatchIn(it) } == true
            val dvBase = if (baseLayer && dv) DvBaseLayer.profileOf(codecs) ?: 0 else 0
            // What its base layer is (8.1 HDR10, 8.4 HLG, 8.2 SDR): read once per format, from its record or picture.
            val signal = if (dv && v != null) DvBaseLayer.baseSignal(v) else 0
            val hlgOrSdr = signal == DvBaseLayer.SIGNAL_HLG || signal == DvBaseLayer.SIGNAL_SDR
            val decoder = when {
                dvBase > 0 -> Decoder.PLAIN
                decoderMime == null || v == null -> Decoder.UNKNOWN
                decoderMime == MimeTypes.VIDEO_DOLBY_VISION -> Decoder.DOLBY_VISION
                else -> Decoder.PLAIN
            }
            val pq = color?.colorTransfer == C.COLOR_TRANSFER_ST2084
            val hdr = when {
                dvBase > 0 -> "HDR10"
                dv -> "Dolby Vision"
                color?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
                color?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
                color?.colorTransfer == C.COLOR_TRANSFER_SDR -> "SDR"
                else -> null
            }
            val a = audio
            val label = a?.label.orEmpty()
            val audioMime = a?.sampleMimeType
            return MediaSpec(
                videoCodec = videoName(mime, codecs),
                profile = profileIn(codecs),
                width = v?.width?.takeIf { it > 0 } ?: 0,
                height = v?.height?.takeIf { it > 0 } ?: 0,
                fps = v?.frameRate?.takeIf { it > 0 } ?: 0f,
                bitDepth = depth,
                hdr = hdr,
                videoBps = v?.averageBitrate?.takeIf { it > 0 }?.toLong() ?: 0,
                videoHow = if ((v?.averageBitrate ?: 0) > 0) How.STATED else How.NONE,
                audioCodec = audioName(audioMime, a?.codecs, label),
                atmos = audioMime == MimeTypes.AUDIO_E_AC3_JOC || label.contains("atmos", ignoreCase = true),
                channels = a?.channelCount?.takeIf { it > 0 } ?: 0,
                sampleRate = a?.sampleRate?.takeIf { it > 0 } ?: 0,
                audioBps = a?.averageBitrate?.takeIf { it > 0 }?.toLong() ?: a?.bitrate?.takeIf { it > 0 }?.toLong() ?: 0,
                audioHow = if ((a?.averageBitrate ?: 0) > 0 || (a?.bitrate ?: 0) > 0) How.STATED else How.NONE,
                dvBaseLayer = dvBase,
                dvProfile = if (dv) DvBaseLayer.profileOf(codecs) ?: 0 else 0,
                decoder = decoder,
                hdr10Plus = hdr10Plus,
                hdr10PlusHeld = if (hdr10Plus && hdr10PlusHeld in HELD) hdr10PlusHeld else 0,
                // What reaches the TV: FirePlayer gives generic data where the file has none to a base layer
                // ([DvBaseLayer.hdr10]) and to a profile 8 track on the HEVC decoder ([DvBaseLayer.hevcColour]); the
                // file's own otherwise.
                hdrInfo = when {
                    dvBase > 0 -> true
                    // An HLG or SDR base has no HDR10 brightness data to send.
                    dv && hlgOrSdr -> null
                    dv && DvBaseLayer.hevcColour(mime, codecs, decoderMime, color, v?.initializationData, signal) != null -> true
                    pq || (dv && color != null) -> color?.hdrStaticInfo != null
                    else -> null
                },
                dvSignal = signal,
            )
        }

        private val DV_CODECS = Regex("""^(dvhe|dvh1|dvav|dva1|dav1)\.""")

        fun videoName(mime: String?, codecs: String?): String? = when {
            mime == MimeTypes.VIDEO_H265 -> "HEVC"
            mime == MimeTypes.VIDEO_H264 -> "H.264"
            mime == MimeTypes.VIDEO_AV1 -> "AV1"
            mime == MimeTypes.VIDEO_VP9 -> "VP9"
            mime == MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            mime == MimeTypes.VIDEO_VC1 -> "VC-1"
            // Dolby Vision rides on HEVC (dvhe/dvh1), AVC (dvav/dva1) or AV1 (dav1).
            mime == MimeTypes.VIDEO_DOLBY_VISION -> when {
                codecs == null -> null
                codecs.startsWith("dvav") || codecs.startsWith("dva1") -> "H.264"
                codecs.startsWith("dav1") -> "AV1"
                else -> "HEVC"
            }
            else -> null
        }

        /** "Main 10" from "hvc1.2.4.L153.B0", "High" from "avc1.640028". */
        fun profileIn(codecs: String?): String? {
            val c = codecs ?: return null
            val parts = c.split('.')
            return when {
                c.startsWith("hvc1") || c.startsWith("hev1") -> when (parts.getOrNull(1)?.trimStart('A', 'B', 'C')) {
                    "1" -> "Main"
                    "2" -> "Main 10"
                    "4" -> "Range extensions"
                    else -> null
                }
                c.startsWith("avc1") || c.startsWith("avc3") -> when (parts.getOrNull(1)?.take(2)?.uppercase()) {
                    "42" -> "Baseline"
                    "4D" -> "Main"
                    "64" -> "High"
                    "6E" -> "High 10"
                    else -> null
                }
                else -> null
            }
        }

        /** The bit depth a codec string gives away: HEVC Main 10, AVC High 10, AV1's own field. 0 when it doesn't. */
        fun bitDepthIn(codecs: String?): Int {
            val c = codecs ?: return 0
            val parts = c.split('.')
            return when {
                c.startsWith("hvc1") || c.startsWith("hev1") -> when (parts.getOrNull(1)?.trimStart('A', 'B', 'C')) {
                    "1" -> 8
                    "2" -> 10
                    else -> 0
                }
                c.startsWith("av01") -> parts.getOrNull(3)?.toIntOrNull()?.takeIf { it in 8..12 } ?: 0
                c.startsWith("avc1") || c.startsWith("avc3") -> if (parts.getOrNull(1)?.take(2)?.uppercase() == "6E") 10 else 0
                // Dolby Vision profiles 5, 7 and 8 are 10-bit.
                c.startsWith("dvhe") || c.startsWith("dvh1") -> if (parts.getOrNull(1)?.toIntOrNull() in setOf(5, 7, 8)) 10 else 0
                else -> 0
            }
        }

        fun audioName(mime: String?, codecs: String?, label: String): String? {
            val l = label.lowercase(Locale.ROOT)
            return when (mime) {
                MimeTypes.AUDIO_TRUEHD -> "TrueHD"
                MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "DD+"
                MimeTypes.AUDIO_AC3 -> "DD"
                MimeTypes.AUDIO_AC4 -> "AC-4"
                // DTS-HD covers both High Resolution and Master Audio: only a track's name tells them apart.
                MimeTypes.AUDIO_DTS_HD -> if ("ma" in l.split(' ', '-', '.') || "master" in l) "DTS-HD MA" else "DTS-HD"
                MimeTypes.AUDIO_DTS_X -> "DTS:X"
                MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
                MimeTypes.AUDIO_DTS -> "DTS"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_FLAC -> "FLAC"
                MimeTypes.AUDIO_OPUS -> "Opus"
                MimeTypes.AUDIO_VORBIS -> "Vorbis"
                MimeTypes.AUDIO_MPEG -> "MP3"
                MimeTypes.AUDIO_RAW -> "PCM"
                null -> null
                else -> codecs?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)
            }
        }

        /**
         * A copy as the provider's probe of the file describes it (its get_vod_info or episode "info"): [video] and
         * [audio] are its streams' fields, flattened ("codec_name", "tags.BPS", "side_data" for the kinds of side
         * data), [overallKbps] the whole file's rate in kb/s.
         */
        fun fromProvider(video: Map<String, String>, audio: Map<String, String>, overallKbps: Long): MediaSpec {
            fun Map<String, String>.long(vararg keys: String): Long =
                keys.firstNotNullOfOrNull { k -> this[k]?.trim()?.toLongOrNull()?.takeIf { it > 0 } } ?: 0L
            val vCodec = when (video["codec_name"]?.lowercase(Locale.ROOT)) {
                "hevc", "h265" -> "HEVC"
                "h264", "avc" -> "H.264"
                "av1" -> "AV1"
                "vp9" -> "VP9"
                "mpeg2video" -> "MPEG-2"
                "vc1" -> "VC-1"
                else -> null
            }
            val pix = video["pix_fmt"].orEmpty()
            val depth = video.long("bits_per_raw_sample").toInt().takeIf { it in 8..16 }
                ?: when {
                    pix.contains("p12") -> 12
                    pix.contains("p10") -> 10
                    pix.startsWith("yuv") || pix.startsWith("nv12") -> 8
                    else -> 0
                }
            val transfer = video["color_transfer"].orEmpty()
            val side = video["side_data"].orEmpty().lowercase(Locale.ROOT)
            val hdr = when {
                side.contains("dovi") || side.contains("dolby vision") -> "Dolby Vision"
                side.contains("hdr10+") || side.contains("hdr dynamic metadata smpte2094-40") -> "HDR10+"
                transfer == "smpte2084" -> "HDR10"
                transfer == "arib-std-b67" -> "HLG"
                transfer == "bt709" || transfer == "smpte170m" || transfer == "bt470bg" -> "SDR"
                else -> null
            }
            val (aCodec, aAtmos) = providerAudio(audio)
            val audioStated = audio.long("tags.BPS", "tags.BPS-eng", "bit_rate")
            val videoStated = video.long("tags.BPS", "tags.BPS-eng", "bit_rate")
            val overall = overallKbps * 1000
            val (videoBps, videoHow) = when {
                videoStated > 0 -> videoStated to How.STATED
                overall > 0 && audioStated in 1 until overall -> (overall - audioStated) to How.ESTIMATED
                else -> 0L to How.NONE
            }
            return MediaSpec(
                videoCodec = vCodec,
                profile = video["profile"]?.takeIf { it.isNotBlank() },
                width = video.long("width").toInt(),
                height = video.long("height").toInt(),
                fps = rate(video["avg_frame_rate"]) ?: rate(video["r_frame_rate"]) ?: 0f,
                bitDepth = depth,
                hdr = hdr,
                videoBps = videoBps,
                videoHow = videoHow,
                audioCodec = aCodec,
                atmos = aAtmos,
                channels = audio.long("channels").toInt(),
                sampleRate = audio.long("sample_rate").toInt(),
                audioBps = audioStated,
                audioHow = if (audioStated > 0) How.STATED else How.NONE,
                overallBps = overall,
            )
        }

        private fun providerAudio(audio: Map<String, String>): Pair<String?, Boolean> {
            val profile = audio["profile"].orEmpty()
            val title = audio["tags.title"].orEmpty()
            val atmos = profile.contains("atmos", true) || title.contains("atmos", true)
            val name = when (audio["codec_name"]?.lowercase(Locale.ROOT)) {
                "truehd" -> "TrueHD"
                "eac3" -> "DD+"
                "ac3" -> "DD"
                "ac4" -> "AC-4"
                "dts" -> when {
                    profile.contains("MA", false) -> "DTS-HD MA"
                    profile.contains("DTS:X", true) -> "DTS:X"
                    profile.contains("HD", false) -> "DTS-HD"
                    else -> "DTS"
                }
                "aac" -> "AAC"
                "flac" -> "FLAC"
                "opus" -> "Opus"
                "vorbis" -> "Vorbis"
                "mp3" -> "MP3"
                null, "" -> null
                else -> if (audio["codec_name"].orEmpty().startsWith("pcm")) "PCM" else audio["codec_name"]?.uppercase(Locale.ROOT)
            }
            return name to atmos
        }

        /** "24000/1001" → 23.976. */
        private fun rate(text: String?): Float? {
            val t = text?.trim() ?: return null
            val parts = t.split('/')
            val n = parts[0].toDoubleOrNull() ?: return null
            val d = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.0
            if (n <= 0 || d <= 0) return null
            return (n / d).toFloat().takeIf { it in 1f..300f }
        }
    }
}
