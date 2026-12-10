# FirePlayer's own R8 rules: only the reflection the audit found (docs/next/r8-experiment.md).
# Each rule names exact members; none keeps a whole package. The libraries' JNI, ML Kit's registrars, Media3's
# reflective loads (FfmpegAudioRenderer, HLS/DASH factories) and the manifest's components and layout views are kept
# by the libraries' own rules and AAPT2's. r8/check-seeds.sh fails the build if any of them goes missing.

# Crash traces keep files and lines; each CI build keeps its mapping.txt to retrace them.
-keepattributes SourceFile,LineNumberTable

# 1. VsyncFix (player/VsyncFix.kt) finds Media3's frame-timing fields by name and sets the vsync ones.
#    Kept, so they're neither renamed nor treated as constants. Lost, film and live pacing silently lose VsyncFix.
-keepclassmembers class androidx.media3.exoplayer.video.MediaCodecVideoRenderer {
    androidx.media3.exoplayer.video.VideoFrameReleaseControl videoFrameReleaseControl;
}
-keep class androidx.media3.exoplayer.video.VideoFrameReleaseControl {
    androidx.media3.exoplayer.video.VideoFrameReleaseHelper frameReleaseHelper;
}
-keep class androidx.media3.exoplayer.video.VideoFrameReleaseHelper {
    long vsyncDurationNs;
    long vsyncOffsetNs;
}

# 2. ass-media's AssMatroskaExtractor reads these two MatroskaExtractor fields by name, and ass-media ships no rules.
#    Lost, embedded ASS/SSA subtitles in MKV files stop working.
-keepclassmembers class androidx.media3.extractor.mkv.MatroskaExtractor {
    androidx.media3.extractor.ExtractorOutput extractorOutput;
    androidx.media3.common.util.ParsableByteArray subtitleSample;
}
