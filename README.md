# YT Downloader

An Android application for downloading YouTube videos (up to 8K MP4) and audio (MP3), built with **Java**, **Chaquopy** (embedded Python on Android), **yt-dlp**, **pytubefix**, and **FFmpegKit**, featuring an in-YouTube **Floating Moco Assistant** overlay.

![Version](https://img.shields.io/badge/Version-2026.12-00B894?style=flat)
![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat)
![Java](https://img.shields.io/badge/Java-11-007396?style=flat)
![Python](https://img.shields.io/badge/Python-3.14-3776AB?style=flat)
![Chaquopy](https://img.shields.io/badge/Chaquopy-17.0.0-FF9800?style=flat)

## Features

- **Fast Video Info Extraction** — Sub-second title and thumbnail lookup via YouTube's oEmbed API (with NoEmbed fallback) without downloading full watch pages.
- **High-Resolution MP4 Video Downloads** — Selectable quality options including `highest (Best Available)`, `4320p (8K Ultra HD)`, `2160p (4K Ultra HD)`, `1440p (2K Quad HD)`, `1080p (Full HD)`, `720p (HD)`, `480p`, `360p`, `240p`, and `144p`. Adaptive video and audio streams are merged using `FFmpegKit`.
- **MP3 Audio Extraction** — Convert audio streams to MP3 with selectable bitrates (`320 kbps`, `256 kbps`, `192 kbps`, `128 kbps`, `64 kbps`).
- **Dual Extraction Engine** — Primary downloads powered by `yt-dlp` with automatic multi-client `pytubefix` fallback (`MWEB`, `ANDROID_VR`, `ANDROID_KIDS`, `TV`).
- **Floating Moco Button & Mini Downloader** — Optional overlay service (`FloatingOverlayService`) that automatically appears when YouTube (or YouTube Premium / ReVanced / Vanced) is in the foreground:
  - Draggable floating bubble with edge snapping and position memory.
  - Tap to open an in-YouTube mini downloader popup with clipboard auto-detection, MP4/MP3 toggle, quality chips, and inline progress tracking.
  - Optional `YouTubeAccessibilityService` for best-effort video player, title, and URL detection.
- **YouTube Share & Deep-Link Integration** — Share links directly from the YouTube app (`ACTION_SEND`) or open `youtube.com` / `youtu.be` URLs (`ACTION_VIEW`) to auto-fill and fetch video info.
- **Background Progress & Notifications** — Interactive download progress dialog with a **Hide Progress** option that moves progress into a live notification (tap to reopen), plus completion notifications.
- **Built-in Download History Manager** — Browse saved videos and audio in the History tab with resolution/bitrate badges, saved thumbnails, MediaScanner indexing (for Gallery & Music players), and Play / Share / Delete actions via `FileProvider`.
- **In-App Update Checker** — Automatic and manual update checks powered by Firebase Remote Config with changelog notes and optional force-update support.
- **Modern Floating-Pill Navigation UI** — Animated splash screen (pre-warming Python in the background) and 3-tab navigation (**Home**, **History**, **About Us**).

## Screenshots

| Home UI | Floating Moco Bubble | Mini Downloader Popup |
|---------|----------------------|-----------------------|
| <img src="https://raw.githubusercontent.com/MOCO-SN/YT-DOWNLOADER/main/img/mainUi2.jpeg" width="240"/> | <img src="https://raw.githubusercontent.com/MOCO-SN/YT-DOWNLOADER/main/img/app.jpeg" width="240"/> | <img src="https://raw.githubusercontent.com/MOCO-SN/YT-DOWNLOADER/main/img/fetch1.jpeg" width="240"/> |

| Download History | About Us & Updates |
|------------------|--------------------|
| <img src="https://raw.githubusercontent.com/MOCO-SN/YT-DOWNLOADER/main/img/history.jpeg" width="240"/> | <img src="https://raw.githubusercontent.com/MOCO-SN/YT-DOWNLOADER/main/img/about.jpeg" width="240"/> | <img src="https://raw.githubusercontent.com/MOCO-SN/YT-DOWNLOADER/main/img/folder.jpeg" width="240"/> |

## Tech Stack

| Component | Technology |
|-----------|-----------|
| Android Language | Java 11 |
| Python Integration | Chaquopy 17.0.0 (Python 3.14) |
| Download Engines | `yt-dlp`, `pytubefix` 9.5.1, `Flask` |
| Media Processing | FFmpegKit (`ffmpeg-kit-https:6.0.1`) |
| Image Loading | Glide 4.16.0 |
| UI & Architecture | AndroidX (`AppCompat`, `ConstraintLayout`, `RecyclerView`, `Lifecycle`), Material Components 1.11.0, ViewBinding |
| Cloud & Services | Firebase Remote Config, Firebase Analytics, Firebase Crashlytics, Google Mobile Ads |
| Build System | Gradle 9.4.1, Android Gradle Plugin 9.2.1 (Version Catalog) |

## Architecture

```
app/
├── build.gradle                                   # App Gradle config, Chaquopy, APK naming, dependencies
├── proguard-rules.pro                             # R8 keep rules for Chaquopy callbacks & WorkManager
└── src/main/
    ├── AndroidManifest.xml                        # Permissions, Share/View intents, Services, FileProvider
    ├── java/msn/mocosn/cryo/
    │   ├── App.java                               # PyApplication entry point (Ads & Firebase Remote Config)
    │   ├── SplashActivity.java                    # Animated splash screen & background Python pre-init
    │   ├── MainActivity.java                      # Home downloader, History, About tabs, notifications & controls
    │   ├── FloatingOverlayService.java            # Foreground service for floating bubble & mini downloader popup
    │   ├── AppMonitor.java                        # UsageStats foreground detection & permission helpers
    │   ├── FloatingAssistantState.java            # Shared thread-safe state across services and UI
    │   ├── YouTubeAccessibilityService.java       # Optional best-effort YouTube player/title/URL detection
    │   ├── DownloadItem.java                      # Media item model & multi-tier resolution/bitrate parser
    │   ├── DownloadHistoryAdapter.java            # RecyclerView adapter for downloaded files
    │   ├── UpdateHelper.java                      # Firebase Remote Config version check logic
    │   └── UpdateDialog.java                      # Update available dialog UI
    ├── python/
    │   ├── app.py                                 # Core Python module (oEmbed info, yt-dlp/pytubefix, FFmpegKit)
    │   ├── app_proto.py                           # Prototype/draft module
    │   ├── requirements.txt                       # Python dependencies
    │   └── templates/index.html                   # Web template for standalone Flask usage
    └── res/                                       # Layouts, drawables, fonts, menus, and XML configs
```

The Android layer (`Java`) manages the UI, share/deep-link intents, permissions, download history, notifications, and the floating overlay service. **Chaquopy** embeds Python 3.14 directly into the app so `app.py` can extract streams with `yt-dlp` / `pytubefix` and invoke `FFmpegKit` and Android's `MediaScannerConnection` via Java interop.

## Requirements

- **Android Studio** (compatible with AGP 9.2.1 / Gradle 9.4.1)
- **JDK 11+** (project compiles with Java 11 source/target compatibility)
- **Python 3.14** (configured via `chaquopy.defaultConfig.buildPython` in `app/build.gradle`)
- **Android SDK** with **Compile SDK 36.1** (`release(36)` minor API 1)

## Building

1. Clone the repository and open the project in Android Studio.
2. Update `buildPython` in `app/build.gradle` (line 111) to point to your local Python 3.14 executable if needed.
3. Sync Gradle dependencies.
4. Build and run on an emulator or physical device (`arm64-v8a` or `x86_64`):

```bash
# Debug build (outputs app/build/outputs/apk/debug/YT-Downloader-debug.apk)
./gradlew assembleDebug

# Release build (outputs app/build/outputs/apk/release/YT-Downloader-release.apk)
./gradlew assembleRelease
```

## Configuration

- **Application ID**: `msn.mocosn.cryo` (`msn.mocosn.cryo.debug` for debug builds)
- **Version**: `2026.12` (`versionCode 1`, debug suffix `-Beta`)
- **Min SDK**: 26 (Android 8.0)
- **Target SDK**: 36
- **Compile SDK**: 36.1
- **Python Version**: 3.14
- **Supported ABIs**: `arm64-v8a`, `x86_64`
- **Default Download Location**: `Download/YTDownloader/video/` and `Download/YTDownloader/audio/` (falls back to app-specific external/internal `downloads/` if public storage is unavailable)

## Permissions

- `INTERNET` — Fetch video metadata, thumbnails, remote config, and download streams
- `POST_NOTIFICATIONS` — Show live download progress, completion notifications, and foreground assistant status (Android 13+)
- `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO` — Access downloaded video and audio files (Android 13+)
- `READ_EXTERNAL_STORAGE` (maxSdk 32) / `WRITE_EXTERNAL_STORAGE` (maxSdk 28) — Legacy storage access on older Android versions
- `MANAGE_EXTERNAL_STORAGE` — Save and manage downloads in the public `Download/YTDownloader` folder (Android 11+)
- `SYSTEM_ALERT_WINDOW` — Display the floating Moco button and mini downloader popup over YouTube
- `PACKAGE_USAGE_STATS` — Detect when YouTube is in the foreground to automatically show or hide the floating button
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` — Keep the floating overlay assistant active while monitoring YouTube
- `BIND_ACCESSIBILITY_SERVICE` *(Optional)* — Enables `Moco Video Detection (Optional)` for best-effort detection of the active video title/URL inside YouTube

## Python Dependencies

```
Flask
pytubefix==9.5.1
yt-dlp
```

## License

© 2026 MOCOSN. All rights reserved.

## Developer

- **Portfolio**: [mocosn.in](https://www.mocosn.in/)
- **Website**: [software.mocosn.in](https://software.mocosn.in)
- **GitHub**: [@MOCO-SN](https://github.com/MOCO-SN/)
- **GitHub**: [@Sachin20060102](https://github.com/Sachin20060102/)
- **LinkedIn**: [Sachin Patel](https://www.linkedin.com/in/sachin-patel-b5106a295/)
- **Instagram**: [@_sachin_2006_01](https://www.instagram.com/_sachin_2006_01/)
