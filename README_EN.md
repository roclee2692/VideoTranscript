# VideoTranscript

[![Release](https://img.shields.io/github/v/release/roclee2692/VideoTranscript?label=Release)](https://github.com/roclee2692/VideoTranscript/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](./LICENSE)
[![Platforms](https://img.shields.io/badge/Platforms-Android%20%7C%20Chrome%20%7C%20Edge%20%7C%20Firefox%20%7C%20Web%20%2F%20Docker-brightgreen)](https://github.com/roclee2692/VideoTranscript/releases/latest)

[中文文档](./README.md) | [Latest Releases](https://github.com/roclee2692/VideoTranscript/releases/latest) | [Browser Extension Install Guide](./docs/EXTENSION_INSTALL.md) | [Self-Hosting Guide](./docs/SELF_HOSTING.md) | [Contributing](./CONTRIBUTING.md) | [Third-Party Licenses](./THIRD_PARTY_LICENSES.md) | [Test Report](./TEST_REPORT.md)

Free, open-source (**GPL-3.0**), local-first, ad-free, paywall-free video subtitle library, curated comment extractor, and AI watch-decision assistant for **Bilibili** and **YouTube**.

> **Philosophy**: Help you spend less time on low-value videos by extracting clean subtitles & curated comments, organizing them locally, and composing ready-to-paste AI prompts for whichever AI app you already use.

---

## Platform Maintenance Status

| Platform | Status | Notes |
| :--- | :---: | :--- |
| **Android Native App** | **Primary / Active** | Primary daily-driver platform (Kotlin, Jetpack Compose, Room v4 + FTS4, Android Keystore, bundled `yt-dlp` with SHA-256 independent updater). |
| **Browser Extension (Chrome / Edge / Firefox)** | **Experimental Baseline** | Shared TypeScript + React + Dexie.js core. Zero-backend local extraction for Bilibili & YouTube. Because the author is preparing for IELTS, this baseline is community-maintainable (PRs and forks welcome). |
| **Web App + Optional Self-Hosted Backend** | **Experimental Baseline** | Pure-frontend IndexedDB mode (works on static hosts) + `docker compose up -d` full extraction mode (`linux/amd64` & `linux/arm64`). No public developer-funded server or AI quota. |

---

## Key Features (V3)

### Android (Primary)
- **Independent Subtitle Library (Room v4 + FTS4)**: Dedicated `Library` tab driven directly by Room `Flow` — always displays persisted transcripts even before selecting a video on Home; full-text search across titles, tags, and transcripts; sorting by recent extraction, recent usage, title, or word count.
- **Fast Organization & Safe Batch Actions**:
  - Material 3 `SwipeToDismissBox` (swipe left to delete with Snackbar Undo, swipe right to favorite) + visible overflow menu alternative on every card;
  - Long-press multi-select contextual toolbar: batch favorite, watch-later, assign collection, add tags, export JSON, or delete strictly by stable UUID `taskId`;
  - Deleting a collection removes only collection memberships and **never deletes videos**.
- **Multi-Video Joint Processing**: Combine multiple videos or an entire collection with strict per-video attribution (title, URL, part number, transcript, curated comments, timestamps), live character & token estimate (`±20%`), chunked copy, and Markdown/TXT export.
- **LRU Auto-Cleanup (OFF by Default)**: Optional count-based (50/100/200/custom normal records) or age-based (30/60/90/custom days) LRU cleanup inside Room transactions; Favorites, Watch Later, Locked, and active extracting/analyzing/exporting tasks are strictly protected and excluded from the normal cap.
- **Simplified AI Forwarding (Zero API Key Required)**: 11 built-in editable analysis templates combined automatically with subtitles & curated comments for 1-tap copy or direct handoff to native AI apps (Doubao, Qianwen, DeepSeek, Yuanbao, Kimi, ChatGPT, Gemini, Claude, Grok, NotebookLM, System Share), plus optional in-app DeepSeek / OpenAI-compatible API.
- **Unified Cross-Platform Transfer JSON (Schema v1)**: Exchange libraries losslessly across Android, Browser Extension, and Web App without accounts or cloud sync.

### Browser Extension (Chrome, Edge, Firefox)
- Built from one TypeScript + React + Dexie.js codebase into Chromium MV3 (`dist/chromium`) and Firefox MV3 (`dist/firefox`) bundles.
- Local extraction for Bilibili (WBI subtitles + comments) and YouTube (InnerTube caption cascade + optional Data API v3 comments or optional self-hosted backend).
- See [docs/EXTENSION_INSTALL.md](./docs/EXTENSION_INSTALL.md).

### Web App & Self-Hosting
- **Pure Frontend Mode**: Import & clean SRT/VTT/JSON/TXT subtitles & comments, curate comments, manage Dexie.js IndexedDB library, merge multi-video prompts, copy/export, and optionally call CORS-enabled OpenAI-compatible APIs.
- **Self-Hosted Full Mode**: FastAPI + `yt-dlp` + Bilibili WBI backend with strict anti-SSRF host allowlist, task cancellation, timeout control, optional `ACCESS_TOKEN`, and multi-arch Docker (`linux/amd64` + `linux/arm64`) bound to `127.0.0.1:8765` by default.
- See [docs/SELF_HOSTING.md](./docs/SELF_HOSTING.md).

---

## Downloads (Releases)

Grab prebuilt artifacts directly from [GitHub Releases](https://github.com/roclee2692/VideoTranscript/releases/latest):

- **Android ARM64 APK**: `VideoTranscript-v3.0.0-arm64-v8a-release.apk`
- **Chrome / Edge MV3 Extension**: `videotranscript-extension-chromium-v3.0.0.zip`
- **Firefox MV3 Extension**: `videotranscript-extension-firefox-v3.0.0.zip`

---

## Developer, Contributions & Sponsorship

- **Developer**: Raelon Veritas Lee ([@roclee2692](https://github.com/roclee2692))
- **Repository & Share Link**: `https://github.com/roclee2692/VideoTranscript`
- **Contributing**: Issues, template suggestions, and Pull Requests are warmly welcome — see [CONTRIBUTING.md](./CONTRIBUTING.md).
- **Voluntary Sponsorship**: VideoTranscript is permanently free, open-source, ad-free, and paywall-free. If it saves you time, consider starring the repo or supporting development via [GitHub Sponsors](https://github.com/sponsors/roclee2692).

---

## License

Licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](./LICENSE) and [THIRD_PARTY_LICENSES.md](./THIRD_PARTY_LICENSES.md).

---

## Keywords

YouTube Transcript Extractor · YouTube Subtitle Downloader · Bilibili Subtitle Extractor · Bilibili CC & AI Captions · Video to Text · Long Video AI Summary · Comment Curation & Analysis · Multi-Video Comparison Prompt · Clickbait Detector · Android Subtitle Library · Chrome / Edge / Firefox Extension · Self-Hosted `yt-dlp` Web App · Local-First · Open Source (GPL-3.0) · B站字幕提取 · 油管字幕下载 · 视频AI总结助手
