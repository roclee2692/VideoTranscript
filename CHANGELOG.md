# Changelog

## [3.0.2] - 2026-12-04

### Deep 3-Round Audit Fixes
- **Android Storage & Lifecycle**:
  - Added `HistoryRepository.purgeSnapshotArtifacts` and wired `MainActivity` Snackbar dismissal / overwrite in `MainViewModel` so swipe-deleted records whose Undo window expires no longer leak durable files or orphaned comment/analysis cache rows.
  - Cleared all in-memory UI states (`currentTranscript`, `currentVideoContext`, `currentAnalysis`, `multiVideoBundlePreview`, `pendingUndoSnapshot`) in `clearAllHistory()`.
  - Updated `lastUsedAtMs` on `copyTranscriptText`, `sendToAi`, `shareFileToAi`, and `exportChunkedTranscript` for accurate LRU tracking.
- **Web & Cross-Browser Extension UX & Data Integrity**:
  - Added per-record and batch "移入分组" (Assign to Collection) UI in both Web App and Browser Extension libraries.
  - Decoupled clickable video titles from `<label>` checkboxes (no accidental multi-select toggle when opening a video), pruned `selectedIds` & `activeRecord` on single-record delete, and refreshed DB immediately after `lastUsedAtMs` updates.
  - Added shared `deriveRecordStatus` & `normalizeImportedRecord` so un-favoriting / unlocking Android-imported records properly lifts LRU cleanup protection and records missing optional arrays never crash filters.
  - Hardened Web polling against HTTP 404/500 infinite loops and overlapping intervals, added `auth_required` banner notice, reset `<input type="file">` values for repeatable uploads, replaced Extension `window.prompt()` JSON import with an inline file+textarea panel, and guarded Bilibili `/nav` HTTP 412 HTML responses.
- **Backend Parsing, Concurrency & Docs**:
  - Restricted `url_guard.py` `URL_RE` to ASCII URL characters so glued Chinese share copy (`https://b23.tv/xxx复制打开B站`, `https://youtu.be/xxx（推荐）`) parses cleanly.
  - Added Bilibili `av` ID support alongside `BV` IDs in `extract_bilibili`.
  - Trimmed whitespace in `CORS_ORIGINS`, added configurable `MAX_CONCURRENT_TASKS` (default 3, returning HTTP 429 on overload), and updated `docs/SELF_HOSTING.md` `yt-dlp` upgrade instructions for the non-root container image.

## [3.0.1] - 2026-12-04

### Bug Fixes & Hardening (Post-V3 Audit)
- **Android CI Fix**: Replaced obsolete `android-actions/setup-android@v3` (`sdkmanager tools` failure) with direct runner `$ANDROID_HOME` license acceptance and `platforms;android-36` + `build-tools;35.0.0` verification.
- **Cross-Platform Schema v1 Import Fix (Web/Extension → Android)**: Introduced `TransferTranscriptData` and flexible `analysis: JsonElement?` with `coerceInputValues = true` in `HistoryRepository` so Web/Extension Schema v1 JSON bundles import cleanly into Android without `MissingFieldException`, while preserving `lastUsedAtMs` and Android-to-Android lossless roundtrips.
- **Browser Extension Self-Hosted Backend Bridge & SPA Injection**: Fixed `background.ts` to properly poll asynchronous `GET /api/tasks/{task_id}` with optional `ACCESS_TOKEN` header; broadened `content_scripts.matches` to `*.youtube.com/*` & `*.bilibili.com/*` and added direct `tab.url` fallback for YouTube/Bilibili SPA navigation.
- **Backend SSRF, Healthcheck & VTT Parser Hardening**:
  - Blocked URL userinfo (`@`) and non-standard ports in `url_guard.py`; validated every Bilibili shortlink redirect hop without cookies and restricted `SESSDATA` strictly to `api.bilibili.com`.
  - Kept `/api/health` accessible (reporting `auth_required`) so Docker `HEALTHCHECK` stays healthy when `ACCESS_TOKEN` is enabled, while protecting `/api/extract` and `/api/tasks/*` with timing-safe `hmac.compare_digest`.
  - Replaced loose `-->` splitting with strict VTT/SRT timestamp regex and `NOTE`/`STYLE`/`REGION` block skipping (preventing `ValueError`/`IndexError` crashes).
- **Shared Core & Android Chunking / Full-Text Search**: Fixed `splitIntoChunks` & `splitIntoCopyChunks` to split oversized single lines safely on code-point boundaries; added YouTube srv3 XML `<p t="..." d="...">` parsing and WebVTT `NOTE` filtering in `cleaner.ts`; expanded Android `searchableText` limit from 24k to 500k chars, escaped SQLite `LIKE` wildcards, and preserved tag search in FTS fallback.
- **Test Report Accuracy**: Aligned `TEST_REPORT.md` port (`8765`), Docker healthcheck details, and updated `v3.0.1` artifact checksums.

## [3.0.0] - 2026-11-29

### P0 Android — Subtitle Library, Batch Management, Multi-Video Merge, LRU Auto-Cleanup & Simplified AI
- **Fixed Subtitle Page vs Home Data Inconsistency**: Replaced the temporary detail-only `字幕` tab with an independent Room `Flow`-driven `资料库` (`LibraryScreen`), ensuring all persisted transcripts display immediately even when no video is selected on Home, with dedicated detail navigation (`← 返回资料库`).
- **Room v4 Lossless Upgrade (`MIGRATION_3_4`)**: Added Room FTS4 virtual table (`transcript_fts`), relational collections & tags tables (`library_collections`, `library_tags`, cross-refs), protection flags (`isFavorite`, `isWatchLater`, `isLocked`, `recordStatus`), `lastUsedAtMs` LRU tracking, and comment/analysis badges while preserving all existing transcripts and caches.
- **Library Gestures & Batch Management**: Added Material 3 `SwipeToDismissBox` (swipe left to delete with Snackbar Undo; swipe right to toggle favorite), visible overflow menus, long-press multi-select toolbar, collection creation/deletion (preserving videos), multi-tag management, and stable-UUID batch deletion.
- **Multi-Video Joint Processing (`MultiVideoComposer`)**: Merge multiple videos or an entire collection with strict per-video source isolation, character/token estimator (`±20%` error note), chunked copy, TXT/Markdown export, and native AI app forwarding.
- **LRU Auto-Cleanup & Storage Management**: Added default-OFF automatic cleanup (max normal count 50/100/200/custom or max age 30/60/90/custom days, LRU or extraction time) with strict protection for Favorites, Watch Later, Locked, optional Processed, and active tasks (excluded from normal cap), plus live storage usage statistics.
- **Simplified AI Interaction & 11 Built-in Templates**: Elevated zero-API prompt composition + copy/native AI client forwarding with 11 editable templates; retained optional DeepSeek / OpenAI-compatible API with DeepSeek empty-content & deep-thinking JSON self-healing recovery, YouTube Data API v3 live connection test + setup guide, single-comment 1-tap copy + text selection, and `@@` handle deduplication.
- **Cross-Platform Transfer Protocol (Schema v1)**: Lossless JSON export/import shared across Android, Browser Extension, and Web App.

### P1 Cross-Browser Extension (`packages/shared-core` + `browser-extension/`)
- Created shared TypeScript core (unified types, 11 templates, subtitle parser/cleaner, comment curator, multi-video composer, Dexie.js IndexedDB storage, optional LLM client).
- Built Chrome/Edge MV3 and Firefox MV3 extensions supporting zero-backend Bilibili WBI + YouTube InnerTube caption extraction, local library, collections, multi-video prompt copy, TXT/MD/JSON export, and optional self-hosted backend bridge.

### P2 Web App & Self-Hosted Deployment (`web/` + `backend/` + Docker)
- Built responsive React + Dexie.js Web App supporting both zero-backend Pure Frontend Mode and Self-Hosted Full Mode.
- Added lightweight GPL-3.0 FastAPI backend (`yt-dlp` + Bilibili WBI + strict anti-SSRF URL allowlist + task cancellation/timeout + optional `ACCESS_TOKEN`).
- Added multi-arch (`linux/amd64`, `linux/arm64`) `Dockerfile`, localhost-safe `docker-compose.yml`, `.env.example`, `start-web.sh`, GitHub Actions CI workflows, bilingual READMEs, extension install guide, and self-hosting guide.

## [2.0.0] - 2026-11-29
- Added Bilibili & YouTube comment extraction, local rule-based comment curation, joint subtitle+comment AI watch-decision reports with clickable verified timestamps, video Q&A, single-phone Bilibili WebView/App-jump login, and 10 domestic + global native AI app targets.

## [1.0.0] - 2026-11-28
- Initial Android release with strictly isolated Bilibili native WBI + YouTube bundled Python 3.14 / `yt-dlp` subtitle extraction, SHA-256 independent engine updater, long-video checkpointing, and durable storage.
