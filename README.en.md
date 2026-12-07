<div align="center">

# Shengyu Music · 声屿音乐

[简体中文](README.md) | **English**

A native Android music player crafted for login-free multi-platform listening, instant source fallback, and Sonos / DLNA casting.

[![Version](https://img.shields.io/badge/Version-2.0.0-D95338?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Jianzichen/shengyu/total?label=Downloads&color=3E7C6B&style=flat-square)](https://github.com/Jianzichen/shengyu/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[Download Latest Release APK (v2.0.0)](https://github.com/Jianzichen/shengyu/releases/latest)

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

1. **Login-Free Discovery, Artist Sheet & Unified Search**
   - Aggregates charts (including Douyin trending charts on NetEase & Kuwo), curated playlists, and unified search across NetEase Cloud Music, QQ Music, Kuwo, and Kugou without requiring login.
   - Search tab features **Recent Plays** (with latest-track cover art), persistent search history, and cross-platform hot-track chips; tapping the artist name in the player opens an **Artist Sheet** aggregating top tracks across platforms.
2. **Full-Track Verification, Bilingual Matching & Next-Track Pre-Resolve**
   - Verifies actual audio duration (via FLAC headers and Range probing) to skip 30-second previews, matches bilingual/parenthetical foreign titles across platforms, and remembers verified cross-platform direct routes.
   - Pre-resolves the next track's audio route and prefetches lyrics 15 seconds before track end for seamless transitions.
3. **LX Music Custom Sources (Native QuickJS-NG Engine)**
   - Powered by an embedded **QuickJS-NG** engine (zero hidden WebView), supporting **remote URL import**, **local `.js` file import**, **one-tap script updates**, and **per-source speed/health diagnostics**.
4. **Multi-Device DLNA & Sonos Casting**
   - Persistent top output pill and **DLNA Music Casting** manager supporting SSDP discovery and **saving multiple DLNA / Sonos speakers or TVs** (plus manual LAN IP/port entry), room volume memory, and occupancy detection.
   - Hardware volume keys control remote speaker volume (with a 2-second vertical HUD outside the fullscreen player) and 3-tier Sonos FLAC negotiation (`≤48 kHz` FLAC → 16-bit FLAC → compatible lossy).
5. **Vinyl Resonance Player, Drag-to-Seek Lyrics & Sleep Timer**
   - Fullscreen player features a rotating circular vinyl disc, 64-bar radial audio-reactive visualizer, waveform seek bar, and perimeter-tracing floating mini player.
   - Multi-platform synced lyrics with automatic bilingual translation enrichment: tap cover for lyrics, tap lyrics to return, and **drag lyrics to reveal a center timestamp guideline with a one-tap seek button**.
   - Built-in **Sleep Timer** (`15 / 30 / 60 min` with custom clock-hand icons or stop after current track) with a live breathing `mm:ss` countdown badge that cleanly stops both local playback and DLNA/Sonos casting.
   - Supports **System / Light / Dark** modes and four poetic themes: **Cinnabar (朱砂)**, **Pine Ink (松烟)**, **Slate Inkstone (青砚)**, and **Peach Blossom (夭桃)**.
6. **External Playlist Import, Play-While-Caching & Quality Policy**
   - Supports favorites, custom cross-platform playlists, third-party playlist bookmarking, and **one-tap playlist import from NetEase / QQ / Kuwo share links (including short links)**.
   - Built-in **disk LRU audio cache** (`Off / 500 MB / 1 GB / 2 GB` + one-tap clear for instant offline-ready replays) and separate **Wi-Fi vs Cellular quality policies** (`Lossless / 320k / 128k`).
   - Native `MediaSession` + `Notification.MediaStyle` controls, resilient chunked HTTP Range streaming, in-app update reminders, and OEM-specific background playback guides.

---

## Download

Install directly on Android 8.0+ devices (`app.shengyu.music`):

- **[Download Latest Release on GitHub Releases (v1.0.0)](https://github.com/Jianzichen/shengyu/releases/latest)** (`v1.0.0` · `versionCode 50`)

> [!IMPORTANT]
> **About Sideload / Security Notices on Some Devices**
>
> **Shengyu is NOT a virus or malware.** It is 100% open-source under GNU AGPL-3.0 with **zero ads and zero telemetry**, requesting only standard network and media-playback permissions. Because the APK is distributed outside vendor app stores as a multi-platform music aggregator, some OEM installers (e.g., Huawei HarmonyOS) may show a risk notice; you can tap **Understand Risks → Install Anyway** or compile the APK yourself from this repository.

---

## Build & Test

Requires **JDK 17** and **Android SDK 35** (native Java with embedded QuickJS-NG for LX scripts):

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
