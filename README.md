# POTCLIP

Android-first video clipper with local file splitting and an optional URL + AI server. The backend now uses the KlipAja source pipeline as the foundation for URL processing.

## Android app
- Pick a video from the phone and split locally.
- Clip durations: 30, 45, 60, or 90 seconds.
- Local outputs are stored in the app-specific Movies/POTCLIP folder.
- The URL section submits a supported public video URL to the POTCLIP server and downloads MP4 clips and SRT subtitle files.

## URL + AI server
The backend is in server/. It uses:
- yt-dlp to retrieve supported public video URLs (not every website);
- Faster-Whisper CPU, tiny model by default, for transcription and word timestamps;
- transcript-scoring heuristics to rank candidate moments (not an LLM viral-prediction model);
- OpenCV face detection for a per-clip crop position, with center-crop fallback;
- FFmpeg to export 9:16 1080×1920 MP4 clips with burned-in karaoke subtitles, plus separate SRT files;
- a single worker and JSON job persistence on the configured data volume.

Read server/README.md. Deploy the server with HTTPS, a persistent disk, and a strong POTCLIP_API_KEY. Enter the HTTPS server address and matching API key in the Android app's URL section.

Private, DRM-protected, login-restricted, geo-blocked, or unsupported sources may fail. Gemini/OpenAI integration is not enabled; the current pipeline uses local CPU Whisper and heuristic ranking.

## Important status
The backend changes are committed, but the server has not yet been deployed to a public HTTPS address. URL processing is therefore not yet ready for end-to-end use. GitHub Actions must complete the next build and the APK must still be tested on a physical Samsung A33 5G before it can be called ready.

## Build
GitHub Actions builds a debug APK on pushes to main and manual workflow dispatch. Download the POTCLIP-debug-apk artifact from the latest successful run. The debug APK is for testing, not Play Store publication.

## Device target
Minimum Android API 26, compile/target API 35. Samsung Galaxy A33 5G compatibility must be confirmed by actual installation and video tests.
