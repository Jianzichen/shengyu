<div align="center">

# Shengyu Music · 声屿音乐

[简体中文](README.md) | **English**

A native Android music player crafted for login-free unified multi-platform listening, instant source fallback, and Sonos / DLNA casting.

[![Version](https://img.shields.io/badge/Version-2.0.2-D95338?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Jianzichen/shengyu/total?label=Downloads&color=3E7C6B&style=flat-square)](https://github.com/Jianzichen/shengyu/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[Download Latest Release APK (v2.0.2)](https://github.com/Jianzichen/shengyu/releases/latest)

</div>

---

## Key Features

1. **Unified Multi-Platform Library & Login-Free Discovery**
   - Aggregates NetEase Cloud Music, QQ Music, Kuwo, and Kugou into a single unified catalog: Discover presents interleaved editorial charts (including Douyin trending charts), curated platform playlists with source labels, and hot tracks without switching tabs.
   - Dedicated **Category Explore** detail pages and an **Artist Sheet** (tap any artist in the player to browse top tracks across platforms).
2. **Parallel Search, Strict Deduplication & Spotify-Style Grouping**
   - Single-box parallel search across all enabled platforms with live autocomplete suggestions and persistent search history (single-item delete & clear all).
   - Normalizes and merges duplicate recordings by title + artist + version (keeping distinct versions like Live / Remix / Cover / Instrumental or tracks differing by >5 seconds separate), appending asynchronously without reordering existing results.
   - Top platform filter chips with **Top Result / Songs / Artists / Albums / Playlists** grouping; song rows show restrained monochrome platform tags (only lossless is accented).
3. **Automatic Full-Track Fallback + Manual Source Switcher Drawer**
   - Automatically verifies full track duration and falls back across platforms or LX scripts when a track is restricted or preview-only, with 15-second next-track pre-resolve and lyrics prefetch.
   - Clickable **Source Pill** right under the player title (e.g., `NetEase · 320k ▾`) opens a bottom **Source Switcher Drawer** listing matching versions across platforms with duration, quality, and playability — switching sources preserves current playback position and queue, and remembers your preferred source in favorites and playlists.
4. **LX Music Custom Sources (Native QuickJS-NG Engine)**
   - Powered by an embedded **QuickJS-NG** engine (zero hidden WebView), supporting **remote URL import**, **local `.js` file import**, **one-tap script updates**, and **per-source speed/health diagnostics**.
5. **Multi-Device DLNA & Sonos Casting**
   - Persistent top output pill and **DLNA Music Casting** manager supporting SSDP discovery and **saving multiple DLNA / Sonos speakers or TVs** (plus manual LAN IP/port entry) with per-room volume memory.
   - Hardware volume keys control remote speaker volume (with a 2-second vertical HUD outside the fullscreen player) and 3-tier Sonos FLAC negotiation (`≤48 kHz` FLAC → 16-bit FLAC → compatible lossy).
6. **Fluid-Mesh Player, Drag-to-Seek Lyrics & Sleep Timer**
   - Fullscreen player features a 4-quadrant cover-extracted animated fluid mesh backdrop, pure large-rounded square cover art, hairline seek bar, and a floating frosted-glass mini player (bottom hairline progress, horizontal swipe to skip, upward swipe to expand).
   - Left-aligned large-typography synced lyrics with automatic bilingual translation enrichment and a **drag-to-seek center timestamp guideline**.
   - Built-in **Sleep Timer** (`15 / 30 / 60 min` or after current track) that cleanly stops both local playback and DLNA/Sonos casting; clean **System / Light / Dark** appearance modes.
7. **Mine Library, Source Manager, Play-While-Caching & Quality Policy**
   - Streamlined 3-Tab navigation (**Discover / Search / Mine**) with **Liked Songs** & **Recent Plays** shortcut cards, **All / Owned / Saved** playlist filters, and a 2-column cover grid.
   - Settings includes a dedicated **Source Manager** (platform toggles, priority ordering, and default quality policies), **disk LRU audio cache**, native `MediaSession` controls, in-app update download & install (with browser fallback), and OEM background playback guides.

---

## Download

Install directly on Android 8.0+ devices (`app.shengyu.music`):

- **[Download Latest Release on GitHub Releases (v2.0.2)](https://github.com/Jianzichen/shengyu/releases/latest)** (`v2.0.2` · `versionCode 54`)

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
