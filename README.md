# POTCLIP

POTCLIP is an Android-first video clipping project based on the recoverable KlipAja source archive.

## Current build scope (0.1.0)

- Select and split a video stored on the Android device locally.\n- Submit supported public video URLs to the POTCLIP server for AI-assisted clip selection.
- Choose a target clip length: 30, 45, 60, or 90 seconds.
- Split the source video into sequential MP4 clips locally on the phone.
- Keep the source video on-device; this build does not upload it.
- Save output under the app-specific Movies/POTCLIP folder.

## Important limitations

This is a working-scope MVP, not the full AI clipping pipeline yet.

The recovered KlipAja Python backend contains a separate pipeline for yt-dlp downloading, Faster-Whisper transcription, heuristic highlight scoring, optional OpenCV face crop, and FFmpeg subtitle rendering. That pipeline runs on a Python server and is not embedded in this Android app.

The Android MVP in this repository does **not yet** provide:
- AI highlight detection;
- automatic subtitles;
- 9:16 reframing or face tracking;
- online URL ingestion;
- Gemini/OpenAI integration.

The current native Android build performs sequential, keyframe-based splitting. Actual clip boundaries can shift slightly because MP4 stream-copy cutting is constrained by keyframes. Some codecs or unusual source files may not be supported by Android's media muxer.

## Build

GitHub Actions builds a debug APK on every push to main and on manual workflow dispatch.

1. Open the repository's Actions tab.
2. Select POTCLIP Android Build.
3. Open the latest successful run and download POTCLIP-debug-apk, or open Releases and download the APK asset.
4. Install the debug APK on Android. The debug build is for testing, not Play Store publication.

## Device target

The app uses Android API 26 as its minimum SDK and is configured for API 35. It is intended to be tested on the Samsung Galaxy A33 5G, but device compatibility is not claimed until installation and video tests have been completed on that device.
