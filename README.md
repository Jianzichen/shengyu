<div align="center">

# 声屿音乐 · Shengyu Music

**简体中文** | [English](README.en.md)

原生安卓无损聚合音乐播放器 — 免登录全网听歌、智能整曲换源与 Sonos／DLNA 局域网投放

[![Version](https://img.shields.io/badge/Version-2.0.0-D95338?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Jianzichen/shengyu/total?label=Downloads&color=3E7C6B&style=flat-square)](https://github.com/Jianzichen/shengyu/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[下载最新正式版 APK (v2.0.0)](https://github.com/Jianzichen/shengyu/releases/latest)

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

1. **免登录聚合发现、歌手页与搜索**
   - 聚合网易云音乐、QQ 音乐、酷我音乐与酷狗音乐四大平台榜单（含网易云抖音排行榜与酷我抖音热歌榜）、推荐歌单与免登录搜索。
   - 搜索页提供**最近播放**（左侧显示最新播放歌曲封面）、搜索历史持久化（支持单条删除与一键清空）与跨平台「快捷发现」；播放器内点击歌手名可直接打开**歌手详情面板**聚合该歌手全网热门单曲。
2. **整曲校验、双语智能换源与下一首无缝预热**
   - 原平台直连受限或检测到 30 秒试听片段时，自动按平台顺序跨平台匹配同一录音整曲（支持外语/双语括号副标题智能匹配并自动记住有效直连路线），FLAC 音频自动解析位深与采样率。
   - 歌曲播至最后 15 秒时后台自动预解析下一首音源并预取歌词，切歌更顺滑；支持播放器内随时手动换源。
3. **洛雪自定义音源（原生 QuickJS-NG 引擎）**
   - 底层采用嵌入式 **QuickJS-NG** 原生引擎（彻底移除隐藏 WebView），支持 **URL 导入**与**手机本地 `.js` 文件导入**，并提供**一键更新远程脚本**与**单源测速诊断**。
4. **DLNA 音乐投放（支持多设备保存）**
   - 全局顶栏常驻输出胶囊，支持扫描局域网下任意 DLNA / Sonos 音响与电视并**同时保存多台设备**（支持手动输入局域网 IP/端口与单独移除），自动记忆各房间上次音量与占用状态。
   - 支持手机物理音量键远程调节音响音量（非全屏播放器页面自动弹出右侧 2 秒竖向音量浮层）；Sonos 优先筛选 `≤48 kHz` 立体声/单声道 FLAC，并具备三档兼容降级策略。
5. **声波黑胶播放器、滑动定位歌词与定时关闭**
   - 全屏播放器配备旋转圆形黑胶唱盘、64 频段环绕声波动效与可拖动波形进度条；底部无边框迷你播放条的播放进度沿外轮廓逆时针环绕一圈走动。
   - 支持多平台同步滚动歌词与**外语双语翻译自动补充**：轻点封面切歌词、轻点歌词回封面，**上下滑动歌词可呼出中线时间戳与定位播放键快速跳转进度**。
   - 顶栏内置**定时关闭**（15 / 30 / 60 分钟专属分针表盘图标、播完当前歌曲自动停止），开启后显示醒目呼吸倒计时动效，到点后本地播放与 DLNA 远程投放均可准确停止。
   - 外观支持 **跟随系统 / 白天 / 黑夜** 显示模式，并提供 **朱砂（落墨点朱）、松烟（松烟入画）、青砚（石砚清欢）、夭桃（灼灼夭桃）** 四套东方诗意主题。
6. **歌单导入、边听边存缓存与音质策略**
   - 支持收藏歌曲、自建跨平台歌单（空歌单自动生成渐变艺术封面）、收藏第三方平台歌单，以及**粘贴网易云 / QQ 音乐 / 酷我歌单分享链接（含短链）一键导入为本地歌单**。
   - 内置**边听边存（磁盘 LRU 缓存）**（可设关闭 / 500 MB / 1 GB / 2 GB 上限与一键清理，重播已缓存曲目免流量秒开）与 **Wi-Fi / 移动网络分档音质策略**（无损优先 / 高品 320k / 省流 128k）。
   - 接入原生 `MediaSession` + `Notification.MediaStyle` 锁屏与通知栏媒体卡片，内置分片断点续传流式缓冲、中途断流自动续播、应用内新版本提醒与分品牌后台播放指南。

---

## 下载安装

直接下载正式签名安装包（包名 `app.shengyu.music`，兼容 Android 8.0 及以上设备）：

- **[GitHub Releases 下载最新正式版 (v1.0.0)](https://github.com/Jianzichen/shengyu/releases/latest)**（`v1.0.0` · `versionCode 50`）

> [!IMPORTANT]
> **关于部分手机安装或扫描提示风险的说明**
>
> **本应用绝非病毒或恶意软件**，全部源码在本仓库完全开源（GNU AGPL-3.0）、**零广告、零数据上报**，仅保留基础网络与媒体播放权限。部分品牌手机（如华为鸿蒙）对未上架官方应用市场的第三方聚合音乐软件可能提示「含不良信息」或外部来源风险，点击提示底部的 **「了解风险 → 仍然安装」** 即可正常使用，也可直接拉取本仓库源码自行在本地编译安装。

---

## 本地构建与测试

需要 **JDK 17** 与 **Android SDK 35**（原生 Java 架构，仅内置 QuickJS-NG 用于洛雪脚本运行）：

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
