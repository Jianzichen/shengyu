<div align="center">

# 声屿音乐 · Shengyu Music

**简体中文** | [English](README.en.md)

原生安卓无损聚合音乐播放器 — 四平台统一曲库、智能整曲换源与 Sonos／DLNA 局域网投放

[![Version](https://img.shields.io/badge/Version-2.0.2-D95338?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Jianzichen/shengyu/total?label=Downloads&color=3E7C6B&style=flat-square)](https://github.com/Jianzichen/shengyu/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[下载最新正式版 APK (v2.0.2)](https://github.com/Jianzichen/shengyu/releases/latest)

</div>

---

## 核心特性

1. **四平台统一曲库与免登录发现**
   - 聚合网易云音乐、QQ 音乐、酷我音乐与酷狗音乐四大平台曲库，首页以统一货架交错呈现编辑推荐榜单（含抖音热歌榜）、多平台推荐歌单与当下热播，并标注各自来源。
   - 内置「分类探索」专属详情页与**歌手详情面板**（播放页点击歌手名直接聚合该歌手全网热门单曲）。
2. **并行搜索、严格去重与 Spotify 风格分组**
   - 单框并行查询已启用平台，输入时支持实时联想词与搜索历史（支持单条删除与一键清空）。
   - 按「歌名 + 歌手 + 版本」归一化去重合并（Live / 翻唱 / DJ / 伴奏等不同版本或时长差超过 5 秒的不合并），多平台异步返回时只追加不重排并展示「搜索中…」提示。
   - 顶部支持按平台筛选，结果分组覆盖 **最佳结果 / 单曲 / 歌手 / 专辑 / 歌单**；歌曲行以克制的单色小标签展示可用平台（仅无损音质上色）。
3. **自动整曲兜底 + 播放页来源切换抽屉**
   - 原平台受限或检测到 30 秒试听片段时，自动按优先级跨平台匹配同一录音整曲（支持外语/双语括号副标题智能匹配），歌曲播至最后 15 秒自动预热下一首音源与歌词。
   - 播放页歌名下方提供可点击的**来源胶囊**（如 `网易云 · 320k ▾`），点击弹出底部来源切换抽屉，实时列出各平台同名版本的时长、音质与可播状态；手动切换来源完整保持当前播放进度与队列，收藏与自建歌单自动记忆首选来源。
4. **洛雪自定义音源（原生 QuickJS-NG 引擎）**
   - 底层采用嵌入式 **QuickJS-NG** 原生引擎（零隐藏 WebView），支持 **URL 导入**与**手机本地 `.js` 文件导入**，并提供**一键更新远程脚本**与**单源测速诊断**。
5. **DLNA / Sonos 多设备音乐投放**
   - 发现页与播放页顶栏常驻输出胶囊，支持局域网自动发现并**同时保存多台 DLNA / Sonos 音响或电视**（支持手动输入 IP/端口），自动记忆各房间音量。
   - 支持手机物理音量键远程调节音响音量（非全屏播放页自动弹出 2 秒竖向音量浮层）；Sonos 自动协商 `≤48 kHz` FLAC 并具备三档兼容降级策略。
6. **沉浸式流光播放页、滑动定位歌词与定时关闭**
   - 全屏播放页采用**封面四象限动态流光背景**、纯粹大圆角方封面（暂停微缩呼吸动效）、极细拖拽进度条与底部悬浮毛玻璃迷你播放器（支持底部极细进度线、左右滑切歌、上滑展开）。
   - 支持左对齐大字号同步歌词与外语双语翻译自动补充：轻点封面切歌词、轻点歌词或「封面」胶囊返回，**上下滑动歌词可呼出中线时间戳与定位播放键快速跳转进度**。
   - 顶栏内置**定时关闭**（15 / 30 / 60 分钟与播完本曲后停止），到点后本地播放与 DLNA 远程投放均可准确停止；外观提供纯净的 **跟随系统 / 白天 / 黑夜** 显示模式。
7. **「我的」曲库、来源管理、边听边存与音质策略**
   - 精简为 **发现 / 搜索 / 我的** 3-Tab 架构，「我的」页整合「我喜欢的音乐」「最近播放」双快捷卡与「我的歌单」（支持全部 / 自建 / 收藏筛选与 2 列大封面网格，直接新建自建歌单）。
   - 设置页新增**「来源管理」**（平台开关、优先级上下排序与默认音质策略），并内置**边听边存（磁盘 LRU 缓存）**、**Wi-Fi / 移动网络分档音质策略**、原生 `MediaSession` 锁屏控制、应用内检查更新（支持应用内下载安装与浏览器下载）与分品牌后台播放指南。

---

## 下载安装

直接下载正式签名安装包（包名 `app.shengyu.music`，兼容 Android 8.0 及以上设备）：

- **[GitHub Releases 下载最新正式版 (v2.0.2)](https://github.com/Jianzichen/shengyu/releases/latest)**（`v2.0.2` · `versionCode 54`）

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
