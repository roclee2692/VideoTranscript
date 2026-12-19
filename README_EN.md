# VideoTranscript

[![Release](https://img.shields.io/github/v/release/roclee2692/VideoTranscript?label=Release)](https://github.com/roclee2692/VideoTranscript/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](./LICENSE)
[![Platforms](https://img.shields.io/badge/Platforms-Android%20%7C%20Chrome%20%7C%20Edge%20%7C%20Firefox%20%7C%20Web%20%2F%20Docker-brightgreen)](https://github.com/roclee2692/VideoTranscript/releases/latest)

[中文](./README.md) · [English](./README_EN.md) · [Deutsch](./README_DE.md) | [Latest Releases](https://github.com/roclee2692/VideoTranscript/releases/latest) | [Browser Extension Install Guide](./docs/EXTENSION_INSTALL.md) | [Self-Hosting Guide](./docs/SELF_HOSTING.md) | [Contributing](./CONTRIBUTING.md) | [Third-Party Licenses](./THIRD_PARTY_LICENSES.md) | [Historical Test Report (v3.0.2)](./TEST_REPORT.md)

Free, open-source (**GPL-3.0**), local-first, ad-free, paywall-free video subtitle library, curated comment extractor, and AI watch-decision assistant for **Bilibili** and **YouTube**.

> **Philosophy**: Help you spend less time on low-value videos by extracting clean subtitles & curated comments, organizing them locally, and preparing prompts you can copy to an AI app of your choice.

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
- **Multi-Video Joint Processing**: Combine multiple videos or an entire collection with strict per-video attribution (title, URL, part number, transcript, curated comments, timestamps), character counts, a rough character-based token estimate, length-based chunking, and Markdown/TXT export. Chunking does not enforce the destination model's context limit.
- **LRU Auto-Cleanup (OFF by Default)**: Optional count-based (50/100/200/custom normal records) or age-based (30/60/90/custom days) LRU cleanup inside Room transactions; Favorites, Watch Later, Locked, and active extracting/analyzing/exporting tasks are strictly protected and excluded from the normal cap.
- **Prepare AI input locally (no VideoTranscript account or API key)**: 11 built-in editable analysis templates combined automatically with subtitles & curated comments for 1-tap copy or direct handoff to native AI apps (Doubao, Qianwen, DeepSeek, Yuanbao, Kimi, ChatGPT, Gemini, Claude, Grok, NotebookLM, System Share), plus optional in-app DeepSeek / OpenAI-compatible API. The destination app can still require an account, charge for usage, or impose its own input limits.
- **Unified Cross-Platform Transfer JSON (Schema v1)**: Exchange library records across Android, browser extension, and Web without an account or cloud sync. This is not a full backup: saved AI analyses may not be available after import. Keep the source library and verify analyses on the destination.

- **Android subtitle export:** SRT/WebVTT are generated from cleaned cues; cue boundaries can change. Raw export keeps the source payload, which may be in another format.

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

Find the Android APK and both browser ZIPs under [Assets in the latest release](https://github.com/roclee2692/VideoTranscript/releases/latest):

- **Android**: ARM64 APK, Android 8.0 (API 26) or later.
- **Chrome / Edge**: Extract the Chromium ZIP, then load the folder containing `manifest.json`. The checkout does not include `dist`; a local build is another option.
- **Firefox**: Load the Firefox ZIP temporarily using the [install guide](./docs/EXTENSION_INSTALL.md). Reload it after restarting Firefox.

## Verification scope

Release commit `11fc66e`: [Android CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264687721) · [Extension CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264687813) · [Web / Backend / Docker CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264939683). These runs cover Android tests and packaging, extension tests and packaging, Web build and backend tests, and a two-architecture image build. The [historical Redmi K80 report](./TEST_REPORT.md) covers v3.0.2, not current hands-on acceptance. An image build does not test a running Compose deployment.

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
