<div align="center">

# Shengyu Music · 声屿音乐

[简体中文](README.md) | **English**

A native Android lossless music player — unified 4-platform catalog, on-device login-free recommendations, native EQ, and Sonos / DLNA casting.

[![Version](https://img.shields.io/badge/Version-2.1.4-D94338?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Jianzichen/shengyu/total?label=Downloads&color=3E7C6B&style=flat-square)](https://github.com/Jianzichen/shengyu/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[Download Latest Release APK (v2.1.4)](https://github.com/Jianzichen/shengyu/releases/latest)

</div>

---

## Key Features

1. **Unified 4-Platform Library & Login-Free Discovery**
   - Aggregates NetEase Cloud Music, QQ Music, Kuwo, and Kugou into a single catalog with a local **Continue Listening** 2×2 shortcut grid, real-cover editorial charts (auto-promoting the currently playing card to the front), multi-platform curated playlists, and live animated EQ badges on active entry cards.
   - Dedicated **Category Explore** pages and an **Artist Sheet** aggregating top tracks across platforms.
2. **On-Device Taste Profile & Login-Free Personal Recommendations**
   - Learns locally from completed listens, repeats, favorites, playlist additions, and genuine quick skips (14-day exponential half-life decay, daily anti-drift cap, language & 4 time-of-day affinities) — **zero account required, zero cloud tracking**.
   - **Daily Mix (25 tracks)** powered by 4-way login-free recall (public playlist co-occurrence, similar songs, favorite artist deep cuts, and chart exploration) with version-noise filtering, per-artist diversity caps, transparent recommendation reasons, one-tap refresh, and an 8-style cold-start picker for new users.
   - **Personal Roaming (Infinite Radio)** with a 60-track sliding queue window, **Start Song Radio** from any track, two-level **Dislike** (hide song with instant reserve refill / block artist), and transparent profile management in Settings.
3. **Parallel Search, Strict Deduplication & Clean Grouping**
   - Single-box parallel search with live autocomplete, persistent search history, streaming incremental append, and lightweight shimmer skeletons.
   - Normalizes and merges duplicate recordings while preserving distinct versions (Live / Remix / Cover / Instrumental or >5s duration delta), grouped cleanly into **Top Result / Songs / Artists / Playlists**.
4. **Automatic Full-Track Fallback, Source Switcher & Real Audio Specs**
   - Automatically verifies full track duration and falls back across platforms or LX scripts on preview/restricted streams, with 15-second next-track pre-resolve.
   - Clickable **Source Pill** opens a bottom **Source Switcher Drawer** showing **real audio specifications** (e.g., `FLAC · 44.1 kHz · 16-bit · 920 kbps`) and switches sources while keeping playback position and queue intact.
5. **Native Equalizer EQ, Queue Editing & QuickJS-NG LX Sources**
   - Zero-dependency Android native `Equalizer` + `BassBoost` with **6 presets (Flat / Pop / Vocal / Bass / Classical / Custom), 5-band sliders, and bass boost**.
   - Full queue control: **Play Next**, pin-to-next, remove from queue, save queue as playlist, clear queue, and auto-roam toggle.
   - Embedded **QuickJS-NG** engine (no WebView) for LX custom audio scripts via remote URL or local `.js` import.
6. **Fluid-Mesh Player & Silky Synchronized Lyrics**
   - 64×64 offscreen-rendered 28fps fluid mesh backdrop, horizontal cover swipe-to-skip, full-area pull-down dismiss, frosted-glass mini player, and horizontal swipe across main tabs.
   - **Tap-any-line to seek**, native `OverScroller` fling inertia & rubber-band overscroll, drag-to-seek center guideline, **`±0.5s` offset fine-tuning**, and bilingual translation toggle.
7. **Playlist Link Import, JSON Backup, Casting & Multi-Mirror Updater**
   - One-tap **external playlist link import** (NetEase / QQ / Kuwo share links), in-playlist live filter & sort (Default / Reverse / Title), and **local JSON backup & restore** via Android SAF (no credentials exported).
   - Multi-device **DLNA / Sonos casting** (hardware volume keys + per-room volume memory + 3-tier FLAC negotiation) and **multi-mirror racing + 4-thread Range chunked updater** with mandatory SHA-256 and same-certificate verification.

---

## Download

Install directly on Android 8.0+ devices (`app.shengyu.music`):

- **[Download Latest Release on GitHub Releases (v2.1.2)](https://github.com/Jianzichen/shengyu/releases/latest)** (`v2.1.2` · `versionCode 60`)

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
