# Changelog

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
