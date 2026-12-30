# TriConvert

Open-source, offline Android batch video converter for creating small 3GP files for older feature phones.

## Final stage
- Version 1.0.1.
- APK ABI filtering for 32-bit and 64-bit ARM Android phones to reduce download size.

## Stage 3
- Persistent recent-conversion history (last 10 batch results).
- Per-video Saved/Failed status while the queue runs.
- Kotlin 2.2.10 aligned with the FFmpegX dependency metadata.

## Stage 2
- Multi-select videos with Android Storage Access Framework.
- Sequential batch queue to limit RAM use.
- Two 3GP presets: Marcel A26i low-resolution and 320×240.
- H.263 video, AAC mono audio.
- Overall progress, cancel action, per-file success/failure count.
- Exports to Movies/TriConvert on Android 10+.
- Uses legacy MediaStore export path on Android 7–9.

## Build
Pushes to main build a debug APK using GitHub Actions. Download the `TriConvert-debug-apk` artifact from the workflow run. The APK is restricted to `armeabi-v7a` and `arm64-v8a` to reduce size while covering common 32-bit and 64-bit Android phones.

## Device compatibility
Build minimum is Android 7.0 (API 24); intended test phone is Tecno Spark 6 Go on Android 10. The Marcel A26i's exact playback profile is not confirmed: test a short sample first. If its player rejects AAC audio, a later preset can try AMR-NB after verifying that the bundled FFmpeg build contains an AMR-NB encoder.

## License
Application source is MIT. FFmpeg and FFmpegX-Android retain their upstream licenses; see the dependency project for details.
