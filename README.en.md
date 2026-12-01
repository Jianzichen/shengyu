<div align="center">

# Shengyu · 声屿

[简体中文](README.md) | **English**

A native Android music player crafted for login-free multi-platform listening, instant source fallback, and Sonos / DLNA casting.

[![Version](https://img.shields.io/badge/Version-0.9.5-D95338?style=flat-square)](releases/shengyu-0.9.5-release.apk)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](releases/shengyu-0.9.5-release.apk)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[Download Latest Release APK (v0.9.5)](releases/shengyu-0.9.5-release.apk)

</div>

---

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01-discover.jpg" width="180" alt="Discover" /><br /><sub><b>Discover & Charts</b></sub></td>
    <td align="center"><img src="docs/screenshots/02-player.jpg" width="180" alt="Vinyl Player" /><br /><sub><b>Vinyl Resonance Player</b></sub></td>
    <td align="center"><img src="docs/screenshots/03-cast.jpg" width="180" alt="Sonos Casting" /><br /><sub><b>Sonos / DLNA Casting</b></sub></td>
    <td align="center"><img src="docs/screenshots/04-settings.jpg" width="180" alt="Poetic Themes" /><br /><sub><b>Four Poetic Themes</b></sub></td>
    <td align="center"><img src="docs/screenshots/05-search.jpg" width="180" alt="Unified Search" /><br /><sub><b>Unified Search & Hot Chips</b></sub></td>
  </tr>
</table>

---

## Key Features

1. **Login-Free Multi-Platform Discovery & Search**
   - Aggregates charts, curated playlists, and unified search across NetEase Cloud Music, QQ Music, Kuwo, and Kugou without requiring login.
   - Supports pull-to-refresh on Discover, persistent search history with single/bulk deletion, and cross-platform hot-track quick chips.
2. **Full-Track Verification & Automatic Source Fallback**
   - Verifies actual audio duration (via FLAC headers and Range probing) to filter out 30-second previews and seamlessly switch to another platform's full recording.
   - Supports optional LX Music custom JS scripts as a final fallback, along with manual in-player source switching.
3. **First-Class Sonos / DLNA Casting**
   - Persistent top output pill for one-tap switching to saved Sonos speakers, SSDP LAN discovery, or manual IPv4 entry (default port `1400`).
   - Supports hardware volume keys for remote speaker control (with a 2-second vertical HUD outside the fullscreen player) and 3-tier Sonos quality negotiation (`≤48 kHz` FLAC → 16-bit FLAC → compatible lossy).
4. **Vinyl Resonance Player & Four Poetic Themes**
   - Fullscreen player features a rotating circular vinyl disc, 64-bar radial audio-reactive visualizer, interactive waveform seek bar, and multi-platform synced scrolling lyrics (tap cover for lyrics, tap lyrics to return); the borderless floating mini player traces progress counter-clockwise around its perimeter.
   - Supports **System / Light / Dark** display modes with four poetic themes: **Cinnabar (朱砂)**, **Pine Ink (松烟)**, **Slate Inkstone (青砚)**, and **Peach Blossom (夭桃)**.
5. **Library, Resilience & Session Resume**
   - Supports favorite tracks, custom cross-platform playlists (with generative art covers for empty lists), third-party playlist bookmarking, and smooth swipe-to-remove gestures.
   - Integrates native `MediaSession` + `Notification.MediaStyle` lockscreen controls, chunked auto-reconnecting HTTP Range streaming, silent `AudioTrack` keepalive for Sonos background casting, in-app update reminders, and OEM-specific background playback guides.

---

## Download

Install directly on Android 8.0+ devices (`com.shengyu.music`):

- **[shengyu-0.9.5-release.apk](releases/shengyu-0.9.5-release.apk)** (`v0.9.5` · `versionCode 45`)

> [!IMPORTANT]
> **False-Positive Security Warnings on Some Devices (e.g., `a.gray.BulimiaTGen.f`)**
>
> **Shengyu is NOT a virus or malware.** It is 100% open-source under GNU AGPL-3.0 with **zero third-party SDKs, zero ads, and zero telemetry**. Some OEM security scanners (notably Huawei / HarmonyOS Phone Manager's built-in Tencent heuristic engine) may display a medium-risk / unwanted-app alert during installation or scanning for two reasons:
> 1. **Sideloaded Distribution**: The APK is signed with an independent release key and is not distributed through vendor app stores;
> 2. **Built-In In-App Updater**: To let users download new releases and launch the Android installer directly inside the app without switching to a browser, the app declares `REQUEST_INSTALL_PACKAGES`. Heuristic scanners generically flag this "self-downloading APK" pattern on sideloaded apps under the `a.gray.*` (grayware) label.
>
> **What to do**: You can safely mark Shengyu as trusted in **Phone Manager → Virus Scan / Risk Management**, or inspect the source code and compile the APK yourself from this repository.

---

## Build & Test

Requires **JDK 17** and **Android SDK 35** (pure native Java, zero third-party runtime dependencies):

```powershell
# Run unit tests
.\gradlew.bat testDebugUnitTest

# Assemble debug / release APK
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

---

## License & Attribution

Licensed under the [GNU AGPL-3.0](LICENSE).

Kuwo direct-stream request construction and quality fallback ordering are adapted from [`KuwoProvider.kt` in myMusic](https://github.com/mytv-android/myMusic/blob/main/app/src/main/java/com/mytv/mymusic/data/native/KuwoProvider.kt) (upstream licensed under [GNU AGPL-3.0](https://github.com/mytv-android/myMusic/blob/main/LICENSE)).
