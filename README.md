# 声屿 · Shengyu

> 原名「听合（Tinghe）」。原生安卓无损聚合音乐播放器，专为免登录全网听歌、自动换源与客厅 Sonos／DLNA 投放而设计。  
> Formerly *Tinghe*. A native Android music player crafted for login-free multi-platform playback, instant source fallback, and Sonos / DLNA casting.

---

## 中文说明

### 核心特性
1. **免登录聚合发现与搜索**：支持网易云音乐、QQ 音乐、酷我音乐与酷狗音乐四大平台榜单、推荐歌单与聚合搜索；发现页支持下拉刷新，搜索页提供自动换行的搜索历史管理与四平台热门歌曲「快捷发现」。
2. **整曲校验与自动换源**：原平台直连受限或检测到 30 秒试听片段时，自动按平台顺序跨平台匹配同一录音整曲，并支持读取 FLAC 音频头显示位深与采样率；直连均不可用时依次尝试已导入的洛雪自定义音源，播放器内亦可随时手动换源。
3. **Sonos／DLNA 局域网投放**：全局顶栏常驻输出胶囊，一键连接已保存的客厅 Sonos 音响或扫描同一 Wi-Fi 下的设备（支持手动输入局域网 IPv4，默认端口 `1400`）；支持手机物理音量键控制音响音量（非播放器页面自动弹出右侧竖向音量浮层），Sonos 优先筛选 `≤48 kHz` 立体声/单声道 FLAC 并具备三档兼容降级策略。
4. **声波黑胶播放器 & 四套古风主题**：
   - 全屏播放器采用圆形旋转黑胶唱盘、64 频段环绕声波动效与可拖动声波进度条；底部悬浮迷你播放条去除边框，进度沿外轮廓逆时针环绕一圈走动。
   - 外观支持 **跟随系统 / 白天 / 黑夜** 分段显示模式，并提供 **朱砂（落墨点朱）、松烟（松烟入画）、青砚（石砚清欢）、夭桃（灼灼夭桃）** 四套东方诗意主题。
5. **收藏、歌单与续播保活**：
   - 支持收藏歌曲、自建跨平台歌单（空歌单自动生成渐变艺术封面）、以及收藏第三方平台歌单，列表支持左滑快捷移除／取消收藏。
   - 接入原生 `MediaSession` + `Notification.MediaStyle` 锁屏与通知栏媒体卡片、持有 `WifiLock` 防后台断流、支持断网重连自动续播，并在结束进程重启后记忆上次播放歌曲与进度。

### 构建与测试
需要 **JDK 17** 与 **Android SDK 35**（最低兼容 Android 8.0 / API 26，零第三方运行时依赖）：

```powershell
# 运行单元测试
.\gradlew.bat testDebugUnitTest

# 构建调试包 / 正式包
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

---

## English

### Highlights
1. **Login-Free Multi-Platform Discovery & Search**: Aggregates charts, curated playlists, and unified search across NetEase Cloud Music, QQ Music, Kuwo, and Kugou. Features pull-to-refresh on Discover, persistent search history with single/bulk deletion, and cross-platform hot-track quick chips.
2. **Full-Track Verification & Automatic Source Fallback**: Verifies actual audio duration (via FLAC headers and Range probing) to filter out 30-second previews, automatically switching across platforms for the same recording. Supports optional LX Music custom JS sources as a final fallback, plus manual in-player source switching.
3. **First-Class Sonos / DLNA Casting**: Persistent global output pill for one-tap switching to saved Sonos speakers, SSDP LAN discovery, or manual IPv4 entry (default port `1400`). Supports hardware volume keys for remote speaker volume (with a 2-second vertical HUD outside the fullscreen player) and 3-tier Sonos quality negotiation (`≤48 kHz` FLAC → 16-bit FLAC → compatible lossy).
4. **Vinyl Resonance Player & Four Poetic Themes**:
   - Fullscreen player features a rotating circular vinyl disc, 64-bar radial audio-reactive visualizer, and interactive waveform seek bar; the borderless floating mini player traces playback progress counter-clockwise around its perimeter.
   - Supports **System / Light / Dark** display modes alongside four poetic themes: **Cinnabar (朱砂)**, **Pine Ink (松烟)**, **Slate Inkstone (青砚)**, and **Peach Blossom (夭桃)**.
5. **Library, Resilience & Session Resume**:
   - Supports favorite tracks, custom cross-platform playlists (with generative art covers for empty lists), and bookmarking third-party platform playlists, all with swipe-to-remove gestures.
   - Integrates native `MediaSession` + `Notification.MediaStyle` lockscreen controls, `WifiLock` background keep-alive, automatic playback resume upon network recovery, and persistent track/position restoration across process restarts.

### Build & Test
Requires **JDK 17** and **Android SDK 35** (`minSdk 26`, zero third-party runtime dependencies):

```powershell
# Run unit tests
.\gradlew.bat testDebugUnitTest

# Assemble debug / release APK
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

---

## 许可证与上游来源 · License & Attribution

本项目以 [GNU AGPL-3.0](LICENSE) 发布。  
Licensed under the [GNU AGPL-3.0](LICENSE).

酷我直连取流的请求构造和音质尝试顺序改写自 [myMusic 的 `KuwoProvider.kt`](https://github.com/mytv-android/myMusic/blob/main/app/src/main/java/com/mytv/mymusic/data/native/KuwoProvider.kt)（上游采用 [GNU AGPL-3.0](https://github.com/mytv-android/myMusic/blob/main/LICENSE)）。  
Kuwo direct-stream request construction and quality fallback ordering are adapted from [`KuwoProvider.kt` in myMusic](https://github.com/mytv-android/myMusic/blob/main/app/src/main/java/com/mytv/mymusic/data/native/KuwoProvider.kt) (upstream licensed under [GNU AGPL-3.0](https://github.com/mytv-android/myMusic/blob/main/LICENSE)).
