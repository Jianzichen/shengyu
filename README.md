<div align="center">

# 声屿 · Shengyu

**简体中文** | [English](README.en.md)

原生安卓无损聚合音乐播放器 — 免登录全网听歌、智能整曲换源与 Sonos／DLNA 局域网投放

[![Version](https://img.shields.io/badge/Version-0.9.7-D95338?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Jianzichen/shengyu/total?label=Downloads&color=3E7C6B&style=flat-square)](https://github.com/Jianzichen/shengyu/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[下载最新正式版 APK (v0.9.7)](https://github.com/Jianzichen/shengyu/releases/latest)

</div>

---

## 界面预览

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01-discover.jpg" width="180" alt="发现页" /><br /><sub><b>发现页 · 聚合榜单</b></sub></td>
    <td align="center"><img src="docs/screenshots/02-player.jpg" width="180" alt="全屏黑胶播放器" /><br /><sub><b>声波黑胶播放器</b></sub></td>
    <td align="center"><img src="docs/screenshots/03-cast.jpg" width="180" alt="Sonos 投放" /><br /><sub><b>Sonos / DLNA 投放</b></sub></td>
    <td align="center"><img src="docs/screenshots/04-settings.jpg" width="180" alt="古风主题设置" /><br /><sub><b>四套古风主题</b></sub></td>
    <td align="center"><img src="docs/screenshots/05-search.jpg" width="180" alt="聚合搜索" /><br /><sub><b>聚合搜索与快捷发现</b></sub></td>
  </tr>
</table>

---

## 核心特性

1. **免登录聚合发现与搜索**
   - 聚合网易云音乐、QQ 音乐、酷我音乐与酷狗音乐四大平台榜单、推荐歌单与免登录搜索。
   - 发现页支持下拉刷新；搜索页自动聚合四平台热门歌曲生成「快捷发现」，并支持搜索历史持久化、单条删除与一键清空。
2. **整曲校验与自动换源**
   - 原平台直连受限或检测到 30 秒试听片段时，自动按平台顺序跨平台匹配同一录音整曲，FLAC 音频自动解析位深与采样率。
   - 直连均不可用时依次尝试已导入的洛雪自定义音源，播放器内亦可随时手动换源。
3. **Sonos／DLNA 局域网投放**
   - 全局顶栏常驻输出胶囊，一键连接已保存的客厅 Sonos 音响，或扫描同一 Wi-Fi 下的设备（支持手动输入局域网 IPv4，默认端口 `1400`）。
   - 支持手机物理音量键远程调节音响音量（非全屏播放器页面自动弹出右侧 2 秒竖向音量浮层）；Sonos 优先筛选 `≤48 kHz` 立体声/单声道 FLAC，并具备三档兼容降级策略。
4. **声波黑胶播放器 & 四套古风诗意主题**
   - 全屏播放器配备旋转圆形黑胶唱盘、64 频段环绕声波动效、可拖动波形进度条与多平台同步滚动歌词（点击封面切歌词、轻点歌词回封面）；底部无边框迷你播放条的播放进度沿外轮廓逆时针环绕一圈走动。
   - 外观支持 **跟随系统 / 白天 / 黑夜** 显示模式，并提供 **朱砂（落墨点朱）、松烟（松烟入画）、青砚（石砚清欢）、夭桃（灼灼夭桃）** 四套东方诗意主题。
5. **收藏、歌单与稳定续播**
   - 支持收藏歌曲、自建跨平台歌单（空歌单自动生成渐变艺术封面）、收藏第三方平台歌单，以及左滑快捷移除／取消收藏。
   - 接入原生 `MediaSession` + `Notification.MediaStyle` 锁屏与通知栏媒体卡片，内置分片断点续传流式缓冲、Sonos 投放静音音轨保活与中途断流自动续播，并支持应用内新版本提醒与分品牌后台播放指南。

---

## 下载安装

直接下载正式签名安装包（包名 `app.shengyu.music`，兼容 Android 8.0 及以上设备）：

- **[GitHub Releases 下载最新正式版 (v0.9.7)](https://github.com/Jianzichen/shengyu/releases/latest)**（`v0.9.7` · `versionCode 47`）

> [!IMPORTANT]
> **关于部分手机安装或扫描提示风险的说明**
>
> **本应用绝非病毒或恶意软件**，全部源码在本仓库完全开源（GNU AGPL-3.0）、**零第三方 SDK、零广告、零数据上报**，且从 `v0.9.6` 起已彻底移除 `REQUEST_INSTALL_PACKAGES` 权限（仅保留基础网络与媒体播放权限）。部分品牌手机因安装包采用个人独立签名、未上架官方应用市场，仍可能弹出常规外部来源提示，可在系统提示中确认信任，或直接拉取本仓库源码自行在本地编译安装。

---

## 本地构建与测试

需要 **JDK 17** 与 **Android SDK 35**（纯原生 Java，零第三方运行时依赖）：

```powershell
# 运行单元测试
.\gradlew.bat testDebugUnitTest

# 构建调试包 / 正式包
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

---

## 许可证与上游致谢

本项目以 [GNU AGPL-3.0](LICENSE) 开源发布。

酷我直连取流的请求构造和音质尝试顺序改写自 [myMusic 的 `KuwoProvider.kt`](https://github.com/mytv-android/myMusic/blob/main/app/src/main/java/com/mytv/mymusic/data/native/KuwoProvider.kt)（上游采用 [GNU AGPL-3.0](https://github.com/mytv-android/myMusic/blob/main/LICENSE)）。
