<div align="center">

# 声屿音乐 · Shengyu Music

**简体中文** | [English](README.en.md)

原生安卓无损聚合音乐播放器 — 四平台统一曲库、端侧免登录个性推荐、原生均衡器 EQ 与 Sonos／DLNA 局域网投放

[![Version](https://img.shields.io/badge/Version-2.1.2-D94338?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Jianzichen/shengyu/total?label=Downloads&color=3E7C6B&style=flat-square)](https://github.com/Jianzichen/shengyu/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3E7C6B?style=flat-square)](https://github.com/Jianzichen/shengyu/releases/latest)
[![License](https://img.shields.io/badge/License-AGPL--3.0-525B66?style=flat-square)](LICENSE)

[下载最新正式版 APK (v2.1.2)](https://github.com/Jianzichen/shengyu/releases/latest)

</div>

---

## 核心特性

1. **四平台统一曲库与免登录发现**
   - 聚合网易云音乐、QQ 音乐、酷我音乐与酷狗音乐四大平台曲库，首页以统一货架交错呈现「继续聆听」本地快捷回访、编辑推荐榜单（含真封面与正在播放自动置顶）、多平台推荐歌单与当下热播，并实时标记当前正在播放的入口卡片。
   - 内置「分类探索」专属详情页与**歌手详情面板**（播放页或歌曲菜单点击歌手即可聚合全网热门单曲）。
2. **本地口味画像与免登录个性推荐（零云端上传）**
   - 纯端侧学习你的完播、循环、收藏、加歌单与主动跳过习惯（14 天指数半衰期衰减、防挂机软上限、语种与 4 时段亲和度），**无需注册账号，不上传任何隐私数据**。
   - 发现页内置 **「为你推荐」每日 25 首**（公开歌单共现 + 相似歌曲 + 常听歌手遗珠 + 探索四路召回，内置伴奏/杂版净化与单歌手打散，每首附带可解释推荐理由，支持「换一批」与新用户 8 风格冷启动）。
   - 支持 **「私人漫游」无限续播电台**（60 首滑动窗口防膨胀）与歌曲菜单 **「以此曲开启漫游」**；提供两级 **「不喜欢 / 减少推荐」**（单曲屏蔽原地补位 / 屏蔽歌手）及设置页透明画像管理。
3. **并行搜索、严格去重与 Spotify 风格分组**
   - 单框并行查询已启用平台，输入时支持实时联想词与搜索历史（支持单条删除与一键清空）。
   - 按「歌名 + 歌手 + 版本」归一化去重合并（Live / 翻唱 / DJ / 伴奏等不同版本或时长差超过 5 秒的不合并），多平台异步返回时尾部增量追加不跳滚动条，并配备轻量流光骨架屏。
   - 顶部支持按平台筛选，结果分组收敛为 **最佳结果 / 单曲 / 歌手 / 歌单**；歌曲行以克制的单色小标签展示可用平台（仅无损音质上色）。
4. **自动整曲兜底 + 播放页来源切换与真实音频规格**
   - 原平台受限或检测到 30 秒试听片段时，自动按优先级跨平台匹配同一录音整曲（支持外语/双语括号副标题智能匹配），歌曲播至最后 15 秒自动预热下一首音源与歌词。
   - 播放页歌名下方提供可点击的**来源胶囊**（如 `酷我 · FLAC ▾`），点击弹出底部来源切换抽屉，顶部展示**真实音频规格**（如 `FLAC · 44.1 kHz · 16-bit · 920 kbps`），实时列出各平台同名版本并支持无感切源（保持当前播放进度与队列）。
5. **原生均衡器 EQ、队列编辑与洛雪自定义音源**
   - 零依赖挂载 Android 原生 `Equalizer` + `BassBoost`，提供 **6 档精选预设（原声/流行/人声/重低音/古典/自定义）+ 5 段推子 + 低音增强**。
   - 歌曲菜单支持 **「下一首播放」**、「查看歌手」、「切换音源」、「以此曲开启漫游」；播放队列抽屉支持单曲置顶为下一首、移出队列、一键存为歌单、清空队列与「自动漫游」开关。
   - 底层采用嵌入式 **QuickJS-NG** 原生引擎（零隐藏 WebView），支持洛雪脚本 **URL 导入**、**本地 `.js` 文件导入**、**一键更新**与**单源测速诊断**。
6. **沉浸式流光播放页与丝滑歌词体验**
   - 封面四象限动态流光背景采用 **64×64 离屏渲染 + 28fps 节流**（极低功耗）；支持**封面左右滑切歌**、**全区跟手下拉收起**、底部悬浮毛玻璃迷你播放器（左右滑切歌 / 上滑展开）与底栏左右滑切页。
   - 歌词支持**轻点任意行直跳播放**、**`OverScroller` 惯性滑行与越界回弹**、拖动中线时间戳定位、底部 **`±0.5s` 时间偏移微调** 与 **「译」双语开关**。
   - 顶栏内置**定时关闭**（15 / 30 / 60 分钟与播完本曲后停止）；外观提供 **跟随系统 / 白天 / 黑夜** 显示模式。
7. **「我的」曲库、外部歌单导入、JSON 备份与 DLNA / Sonos 投放**
   - 精简为 **发现 / 搜索 / 我的** 3-Tab 架构，「我的」页支持 **粘贴链接一键导入网易云 / QQ / 酷我歌单（含短链）**；自建歌单与「我喜欢的音乐」支持**歌单内实时筛选与排序**（默认 / 倒序 / 按歌名）。
   - 设置页支持 **本地 JSON 一键备份与恢复**（覆盖收藏、自建歌单、收藏歌单、口味画像、平台优先级与音质偏好，不含任何敏感凭证）、边听边存 LRU 磁盘缓存、Wi-Fi / 流量分档音质策略、**多设备 DLNA / Sonos 投放**（实体音量键远控 + 房间音量记忆 + FLAC 自动协商）及**多源并发测速 + 4 线程分片校验自更新引擎**。

---

## 下载安装

直接下载正式签名安装包（包名 `app.shengyu.music`，兼容 Android 8.0 及以上设备）：

- **[GitHub Releases 下载最新正式版 (v2.1.2)](https://github.com/Jianzichen/shengyu/releases/latest)**（`v2.1.2` · `versionCode 60`）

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
