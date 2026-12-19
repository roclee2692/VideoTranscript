# VideoTranscript

[![Release](https://img.shields.io/github/v/release/roclee2692/VideoTranscript?label=Release)](https://github.com/roclee2692/VideoTranscript/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](./LICENSE)
[![Platforms](https://img.shields.io/badge/Platforms-Android%20%7C%20Chrome%20%7C%20Edge%20%7C%20Firefox%20%7C%20Web%20%2F%20Docker-brightgreen)](https://github.com/roclee2692/VideoTranscript/releases/latest)

[中文](./README.md) · [English](./README_EN.md) · [Deutsch](./README_DE.md) | [发行版下载 (Releases)](https://github.com/roclee2692/VideoTranscript/releases/latest) | [浏览器扩展安装指南](./docs/EXTENSION_INSTALL.md) | [Web 自部署指南](./docs/SELF_HOSTING.md) | [参与贡献](./CONTRIBUTING.md) | [第三方许可清单](./THIRD_PARTY_LICENSES.md) | [历史测试报告（v3.0.2）](./TEST_REPORT.md)

免费、开源（GPL-3.0）、本地优先、无广告、无付费墙的视频字幕提取、资料库管理与 AI 观看决策助手。

> **核心理念**：不是鼓励你看更多视频，而是帮你以最低的时间成本判断「值不值得看、该看哪几分钟」，再把清洗后的字幕与精选评论整理成可复制的 AI 提示词。

---

## 维护状态与平台定位（透明说明）

| 平台 | 状态 | 定位与维护说明 |
| :--- | :---: | :--- |
| **Android 原生客户端** | **主力维护（稳定可用）** | 日常主力平台（Kotlin + Jetpack Compose + Room v4 FTS4 + Android Keystore + 内置 yt-dlp 独立更新），持续优先保证稳定性与体验。 |
| **跨浏览器扩展（Chrome / Edge / Firefox）** | **实验性基础版** | 基于共享 TypeScript + React + Dexie.js 核心，无后端本地提取 B站/YouTube 字幕与评论。因开发者近期专注准备 IELTS 考试，完成基础可用版后暂缓高频迭代，欢迎社区 PR 或自维护分支。 |
| **通用 Web 版 + 自部署后端** | **实验性基础版** | 支持纯前端静态运行（导入清洗/资料库/多视频拼接）与 `docker compose up -d` 自部署完整提取（linux/amd64 + linux/arm64）。开发者不承担长期公共服务器与用户 AI 费用。 |

---

## V3 核心能力一览

### 1. Android 端（P0 主力平台）
- **独立字幕资料库（Room v4 + FTS4 全文检索）**：底部「资料库」页直接驱动于 Room `Flow`，即使首页未点选任何视频也完整展示所有历史记录；支持按标题、标签、字幕正文全文检索，以及按最近提取 / 最近使用 / 标题 / 字数排序；同视频不同分 P 与语言轨道独立识别不覆盖。
- **高效整理与安全批量管理**：
  - 左滑删除（Snackbar 一键撤销）、右滑重点收藏；每条卡片提供可见 `⋮` 菜单作为手势替代；
  - 长按进入多选模式：支持全选/反选、批量收藏、批量待看、批量移入分组、批量打标签、批量导出与基于稳定 UUID 的精确批量删除（绝不因排序变化误删）；
  - 删除分组默认**只删分组关系、绝不删视频字幕**。
- **多视频联合处理**：选中多个视频或整组，自由勾选字幕/精选评论/元数据/已有分析/模板，严格隔离每个视频的标题、链接、分 P 与时间戳；显示字符数与基于字符数的粗略 Token 估计；分批复制按文本长度切分，不保证符合目标模型的上下文限制；支持 Markdown/TXT 导出。
- **LRU 自动清理与存储保护（默认关闭）**：
  - 支持永久保留、按普通记录上限（50 / 100 / 200 / 自定义）或按保存期限（30 / 60 / 90 天 / 自定义）清理；
  - 重点收藏、待看、手动锁定及正在提取/分析/导出的记录默认受保护，**不计入普通记录上限**；
  - 仅在用户真实查看、复制、编辑、导出或分析时更新 `lastUsedAtMs`，列表刷新绝不污染 LRU。
- **在本地整理 AI 输入（无需 VideoTranscript 账号或 API Key）**：
  - 内置 **11 套可编辑分析模板**（默认综合决策、核心总结、深度分析、精选评论、事实核查、标题党识别、观看价值、目的匹配、关键片段、多视频对比、学习笔记）；
  - 一键拼接提示词 + 字幕 + 精选评论 → 直接分享或复制并跳转本机原生 AI 客户端（豆包、千问、DeepSeek、腾讯元宝、Kimi、ChatGPT、Gemini、Claude、Grok、NotebookLM、系统分享）；长文本可尝试文件分享；目标应用仍可能需要登录、付费或限制输入。
  - 保留**可选**应用内 DeepSeek / OpenAI 兼容 API 直连（带连接测试、错误自愈与每日调用上限）。
- **跨端 JSON 资料交换（Schema v1）**：在 Android、浏览器扩展与 Web 端之间交换资料库记录，无需账号或云同步。这不是完整备份：跨端迁移时既有 AI 分析可能无法查看或使用，请保留原库并在目标端单独核对。

- **Android 字幕导出**：SRT/WebVTT 从清洗后的字幕生成，时间段边界可能变化；原始导出保留源载荷，格式不一定是 SRT/WebVTT。

### 2. 跨浏览器扩展（P1 · `browser-extension/`）
- 单套 TypeScript + React + Dexie.js 源码同时构建 **Chrome/Edge MV3** 与 **Firefox MV3** 安装包；
- 本地提取 B站（WBI 字幕 + 评论）与 YouTube（InnerTube 字幕 + 可选 Data API v3 评论 / 可选自部署后端）；
- 支持时间戳点击跳转播放、本地资料库、分组、多视频联合拼接、11 套模板一键复制、TXT/MD/JSON 导出及可选 API 调用。
- 详见 [浏览器扩展安装指南](./docs/EXTENSION_INSTALL.md)。

### 3. 通用 Web 版与自部署（P2 · `web/` + `backend/`）
- **纯前端模式**：零后端即可导入 SRT/VTT/JSON/TXT 字幕与评论、自动清洗去重、规则精选、Dexie.js 本地存储、多视频联合提示词拼接与跨端 JSON 导入导出；
- **自部署完整模式**：FastAPI + `yt-dlp` + B站 WBI 后端，内置防 SSRF 域名白名单、任务取消与超时控制、可选 `ACCESS_TOKEN` 鉴权；一条 `docker compose up -d` 本地启动（默认仅绑定 `127.0.0.1:8765`）。
- 详见 [Web 自部署指南](./docs/SELF_HOSTING.md)。

---

## 快速开始

### Android 构建
```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

### 浏览器扩展构建
```bash
cd packages/shared-core && npm install && npm test
cd ../../browser-extension && npm install && npm run build
# 产物：browser-extension/dist/videotranscript-extension-chromium.zip
#      browser-extension/dist/videotranscript-extension-firefox.zip
```

### Web 自部署一键启动
```bash
cp .env.example .env
docker compose up -d
# 打开 http://127.0.0.1:8765
```

---

## 发行版下载（Releases）

在 [最新发行版的 Assets](https://github.com/roclee2692/VideoTranscript/releases/latest) 下载：

- **Android**：ARM64 APK，最低 Android 8.0（API 26）。
- **Chrome / Edge**：下载 Chromium ZIP，解压后加载包含 `manifest.json` 的目录。源码检出不带 `dist`；也可先在本地构建。
- **Firefox**：下载 Firefox ZIP，按[安装指南](./docs/EXTENSION_INSTALL.md)临时加载；重启浏览器后需重新加载。

## 验证范围

发布提交 `11fc66e` 的检查：[Android CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264687721) · [Extension CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264687813) · [Web / Backend / Docker CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264939683)。覆盖 Android 测试与打包、扩展测试与打包、Web 构建与后端测试、双架构镜像构建。[历史真机报告](./TEST_REPORT.md)测试的是 Redmi K80 上的 v3.0.2，不是新版真机或浏览器验收。镜像构建不等于 Compose 运行测试。

---

## 开发者、开源贡献与捐赠支持

- **开发者**：Raelon Veritas Lee ([@roclee2692](https://github.com/roclee2692))
- **项目主页与分享链接**：`https://github.com/roclee2692/VideoTranscript`
- **欢迎参与开源共建**：欢迎提交 Issue、分享优质提示词模板，或直接提交 Pull Request（详见 [CONTRIBUTING.md](./CONTRIBUTING.md)）。
- **自愿捐赠支持**：本软件永久免费开源、无广告、无付费墙。如果它帮你省下了不少时间，欢迎点亮 Star 或通过 [GitHub Sponsors](https://github.com/sponsors/roclee2692) 自愿赞助支持持续维护。

---

## 许可证

本项目遵循 **GNU General Public License v3.0 (GPL-3.0)** 开源协议，详见 [LICENSE](./LICENSE) 与 [THIRD_PARTY_LICENSES.md](./THIRD_PARTY_LICENSES.md)。

---

## 相关关键词 / Keywords

B站字幕提取 · Bilibili 字幕下载 · YouTube 字幕提取 · 油管字幕下载 · 视频字幕资料库 · 视频转文字 · 长视频 AI 总结 · 视频评论区提取与分析 · 多视频对比总结 · 标题党识别 · 免费开源安卓字幕软件 · 浏览器字幕扩展 · 自部署字幕提取 · `yt-dlp` Android · YouTube Transcript Extractor · Bilibili Subtitle Downloader · AI Video Summarizer · Local-First Video Knowledge Library
