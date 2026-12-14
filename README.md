# POTCLIP

Android-first video clipper with local file splitting and an optional URL + AI server.

## Android app

- Pick a video from the phone and split locally.
- Clip durations: 30, 45, 60, or 90 seconds.
- Local outputs are stored in the app-specific Movies/POTCLIP folder.
- The URL section submits a supported public video URL to the POTCLIP server and downloads the resulting clips and SRT subtitle files.

## URL + AI server

The backend is in `server/`. It uses:
- yt-dlp to retrieve supported public video URLs (not every website);
- Faster-Whisper CPU, `tiny` model by default, for transcription;
- a transparent transcript-based heuristic to rank candidate moments;
- FFmpeg to export MP4 clips and SRT subtitles.

Read [server/README.md](server/README.md). Deploy the server with HTTPS and a strong `POTCLIP_API_KEY`. Enter the HTTPS server address and matching API key in the Android app's URL section.

This is an initial AI-assisted pipeline, not a guarantee of perfect highlights. Private, DRM-protected, login-restricted, geo-blocked, or unsupported sources may fail. Gemini/OpenAI integration is not enabled and no paid API is required.

## Important status

The backend code and Android URL client are committed, but the server has **not** been deployed to a public HTTPS address. Therefore URL processing is not yet ready for end-to-end use. The app also still requires a successful GitHub Actions build and device testing before the APK can be called ready.

## Build

GitHub Actions builds a debug APK on pushes to main and manual workflow dispatch. Download the `POTCLIP-debug-apk` artifact from the latest successful run. The debug APK is for testing, not Play Store publication.

## Device target

Minimum Android API 26, compile/target API 35. Samsung Galaxy A33 5G compatibility must be confirmed by actual installation and video tests.
