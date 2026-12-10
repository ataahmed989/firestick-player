#!/bin/sh
# Fails the build when R8's seeds.txt lacks a name that FirePlayer or a library reaches by reflection, JNI or the
# manifest, so a library update that moves one is caught at build time, not on the TV.
# Usage: sh app/r8/check-seeds.sh app/build/outputs/mapping/release/seeds.txt
seeds="$1"
[ -f "$seeds" ] || { echo "R8 check: no seeds file at $seeds"; exit 1; }
missing=0
need() {
    if ! grep -qxF "$1" "$seeds"; then
        echo "R8 check: not kept: $1"
        missing=$((missing + 1))
    fi
}
v=androidx.media3.exoplayer.video
# VsyncFix (app/r8/rules.pro, 1).
need "$v.MediaCodecVideoRenderer: $v.VideoFrameReleaseControl videoFrameReleaseControl"
need "$v.VideoFrameReleaseControl"
need "$v.VideoFrameReleaseControl: $v.VideoFrameReleaseHelper frameReleaseHelper"
need "$v.VideoFrameReleaseHelper"
need "$v.VideoFrameReleaseHelper: long vsyncDurationNs"
need "$v.VideoFrameReleaseHelper: long vsyncOffsetNs"
# ass-media's embedded ASS in MKV (app/r8/rules.pro, 2).
m=androidx.media3.extractor.mkv.MatroskaExtractor
need "$m: androidx.media3.extractor.ExtractorOutput extractorOutput"
need "$m: androidx.media3.common.util.ParsableByteArray subtitleSample"
# FFmpeg (its own rules and Media3's): the JNI, its one call back into Java, and the renderer Media3 loads by name.
f=androidx.media3.decoder.ffmpeg
need "$f.FfmpegAudioDecoder: java.nio.ByteBuffer growOutputBuffer(androidx.media3.decoder.SimpleDecoderOutputBuffer,int)"
need "$f.FfmpegAudioDecoder: long ffmpegInitialize(java.lang.String,byte[],boolean,int,int)"
need "$f.FfmpegAudioDecoder: int ffmpegDecode(long,java.nio.ByteBuffer,int,androidx.media3.decoder.SimpleDecoderOutputBuffer,java.nio.ByteBuffer,int)"
need "$f.FfmpegLibrary: boolean ffmpegHasDecoder(java.lang.String)"
need "$f.FfmpegAudioRenderer: FfmpegAudioRenderer(android.os.Handler,androidx.media3.exoplayer.audio.AudioRendererEventListener,androidx.media3.exoplayer.audio.AudioSink)"
# ML Kit finds its parts by class name in the manifest's meta-data.
need "com.google.mlkit.common.internal.CommonComponentRegistrar"
need "com.google.mlkit.vision.common.internal.VisionCommonRegistrar"
need "com.google.mlkit.vision.text.internal.TextRegistrar"
# libass's JNI (ass-kt's own rules).
for c in Ass AssEvent AssFrame AssRender AssTex AssTrack; do need "io.github.peerless2012.ass.$c"; done
# The manifest's components (AAPT2's rules): Glass Home's provider, the title service and its starter, the updater's.
need "app.fireplayer.HomeActivity"
need "app.fireplayer.PlayerActivity"
need "app.fireplayer.history.ContinueProvider"
need "app.fireplayer.titles.TitleService"
need "app.fireplayer.titles.TitleService\$Starter"
need "androidx.core.content.FileProvider"
if [ "$missing" -gt 0 ]; then
    echo "R8 check: $missing name(s) missing from $seeds"
    exit 1
fi
echo "R8 check: every reflective, JNI and manifest name is kept"
