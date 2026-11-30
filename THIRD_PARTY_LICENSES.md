# Third-Party Licenses & Open-Source Attribution

VideoTranscript is licensed under the **GNU General Public License v3.0 (GPL-3.0)**, in compliance with the GPLv3-licensed open-source projects and runtime libraries reused in this repository.

## Reused & Referenced Open-Source Projects (Audited with Exact Commits & Licenses)

### V1 Core Subtitle & Engine Foundations
| Project | Repository | Audited Commit | License | Actual Usage & Modification Record |
| :--- | :--- | :---: | :--- | :--- |
| **YTDLnis** | https://github.com/deniscerri/ytdlnis | `0c2fd4e` | GPL-3.0 | Android Python/yt-dlp runtime bootstrap (`PythonYtDlpRuntime`, `ZipExtractor`), independent `yt-dlp` update channel design (`EngineManager`), and stable-ID history deletion safety (`HistoryDao.kt` reference). |
| **ytdlnis-packages (Python)** | https://github.com/deniscerri/ytdlnis-packages | `3.14.8` | GPL-3.0 | Native Python 3.14 Android runtime dependency (`io.github.deniscerri:ytdlnis_packages.python:3.14.8`). |
| **youtubedl-android** | https://github.com/yausername/youtubedl-android | `d725d5c` | GPL-3.0 | Reference for Android yt-dlp process execution & packaging architecture. |
| **yt-dlp** | https://github.com/yt-dlp/yt-dlp | `da452a5` (`2026.11.23`) | The Unlicense | Bundled & independently updatable subtitle/comment extraction engine (SHA-256 verified on Android; installed in optional Web backend). |
| **BiliTools** | https://github.com/happycola233/BiliTools | `8ca7212` | GPL-3.0 | Bilibili WBI signing (`WbiSigner`, ported to Kotlin & TS), `x/player/wbi/v2` subtitle extraction (`BilibiliProvider`), official QR auth (`BilibiliQrAuthClient`), and diagnostic redaction (`LogRedactor`). |
| **TranscriptAI** | https://github.com/1abhishekpandey/TranscriptAI | `e93682d` | MIT | Share-intent UX and native AI client forwarding fallback strategy (`AIForwarder`, `ShareReceiver`). |
| **bilibili-transcript** | https://github.com/DFameMaster/bilibili-transcript | `f28aa8a` | MIT | Bilibili subtitle JSON format handling and `x/web-interface/view` fallback reference. |

### V2 Comment Extraction, Curated Filtering & AI Decision References
| Project | Repository | Audited Commit | License | Actual Usage & Modification Record |
| :--- | :--- | :---: | :--- | :--- |
| **CommentMiner** | https://github.com/roclee2692/comment-miner | `39b3a87` | CC BY-NC 4.0 (Owner-authorized GPL-3.0 dual-licensed reuse by copyright holder `roclee2692`) | Ported & adapted: `scrapers/base.py`, `scrapers/bilibili.py`, `scrapers/youtube.py` → Kotlin (`BilibiliCommentProvider.kt`, `YouTubeCommentProvider.kt`), TypeScript (`browser-extension/src/background.ts`), Python (`backend/app/extractors.py`); `stage0_prefilter.py` → upgraded in `CommentProcessor.kt` & `packages/shared-core/src/cleaner.ts`; `extension/manifest*.json` & `content.js` → multi-browser extension structure; `llm/client.py` → `OpenAiCompatibleLlmClient.kt` & `packages/shared-core/src/llm.ts`. |
| **MoonDigest** | https://github.com/PathGao/MoonDigest | audited | GPL-3.0 | Referenced `docs/TRIAGE.md` design for `deepseek-flash` default selection, missing-subtitle fallback caveats, and cache-bypass re-analysis UX. |
| **browsa** | https://github.com/xiaohuzai/browsa | audited | MIT | Referenced clickable `[mm:ss]` video timestamp notes and video Q&A panel design. |
| **ChatGPTBox** | https://github.com/ChatGPTBox-dev/chatGPTBox | audited | MIT | Referenced unified OpenAI-compatible multi-provider adapter structure. |
| **Video AI Assistant** | https://github.com/Irvinghua/video-assistant | audited | NOASSERTION (**Design inspiration only; zero code copied**) | Studied 3-tab layout and JSON parsing retry concept; independently implemented. |

### V3 Subtitle Library, Browser Extension & Self-Hosted Web References
| Project | Repository | Audited Commit | License | Actual Usage & Modification Record |
| :--- | :--- | :---: | :--- | :--- |
| **Seal** | https://github.com/JunkFood02/Seal | `5a4f5fb` | GPL-3.0 | Referenced `VideoListPage.kt` Jetpack Compose multi-select contextual action bar and batch operation UX in `LibraryScreen.kt`. |
| **yt-transcript** | https://github.com/ANcpLua/yt-transcript | `c9e5e48` | MIT | Adapted zero-backend YouTube InnerTube `ANDROID_VR` / `TVHTML5_SIMPLY_EMBEDDED_PLAYER` / `WEB_EMBEDDED_PLAYER` caption extraction cascade in `browser-extension/src/background.ts`. |
| **yt-transcript-studio** | https://github.com/krishnakanthb13/yt-transcript-studio | `7feb32d` | GPL-3.0 | Referenced sidebar transcript cue search, timestamp click-to-seek, and export panel UX in `browser-extension/src/panel/App.tsx`. |
| **Karakeep** | https://github.com/karakeep-app/karakeep | `abcfb14` | AGPL-3.0 (**Design inspiration only; zero code copied**) | Studied relational collection & multi-tag cross-ref schema design; independently implemented in Room v4 (`HistoryDatabase.kt`) and Dexie.js (`storage.ts`). |
| **MeTube** | https://github.com/alexta69/metube | `76f93e0` | AGPL-3.0 (**Design inspiration only; zero code copied**) | Studied multi-stage Node + Python + `yt-dlp` multi-architecture (`linux/amd64`, `linux/arm64`) Docker architecture; independently implemented our lightweight GPL-3.0 FastAPI backend (`backend/`) and `Dockerfile`. |
| **Dexie.js** | https://github.com/dexie/Dexie.js | `^4.0.11` | Apache-2.0 | IndexedDB local database used in `packages/shared-core/src/storage.ts` for Browser Extension and Web App. |

## Core Library Dependencies

| Ecosystem | Artifacts | License |
| :--- | :--- | :--- |
| **Android** | Kotlin 2.2.10, Coroutines 1.10.2, kotlinx.serialization 1.8.1, Jetpack Compose BOM 2025.05.00, Material 3, Room 2.7.2 (with FTS4), DataStore 1.1.4, OkHttp 4.12.0, Apache Commons Compress 1.27.1, ZXing Core 3.5.3 | Apache-2.0 |
| **Android Test** | JUnit 4.13.2 | EPL-1.0 |
| **TS / Extension / Web** | React 19, Vite 6, TypeScript 5.8, esbuild 0.25, Dexie 4 | MIT / Apache-2.0 |
| **Optional Web Backend** | FastAPI, Uvicorn, Pydantic, HTTPX, pytest, yt-dlp | MIT / BSD-3-Clause / Unlicense |

## License Compliance Notes

- **Zero code copied** from AGPL-3.0 (`MeTube`, `Karakeep`) or unlicensed (`Irvinghua/video-assistant`) repositories; only high-level architecture ideas were studied and independently implemented under GPL-3.0.
- Full text of the GNU General Public License v3.0 is included in [`LICENSE`](./LICENSE).
