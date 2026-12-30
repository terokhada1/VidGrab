# TriConvert

Open-source Android batch video converter, initially configured for older keypad phones that need a small 3GP video.

## Features
- Select multiple videos using Android's document picker.
- Batch conversion queue (one video at a time to reduce memory pressure).
- 3GP container, H.263 video, 176x144, 15 FPS, AAC mono audio.
- Saves converted videos to `Movies/TriConvert`.
- Offline conversion after installation.

## Target
- Minimum Android: 7.0 (API 24)
- Tested build target: Android 10-compatible APIs
- Intended test device: Tecno Spark 6 Go

## Build APK
Every push to `main`, or manual run from **Actions → Build TriConvert APK → Run workflow**, builds a debug APK.
Download `TriConvert-debug-apk` from the workflow run's Artifacts section.

## Important compatibility note
H.263 and AAC support depends on the FFmpeg build. The exact 3GP profile required by a specific Marcel A26i firmware is not yet verified. Test with a short sample first. Some A26i firmware may require AMR-NB audio or a different frame size.

## License
App source: MIT. FFmpegX-Android and FFmpeg retain their own licenses; see their upstream project for details.
