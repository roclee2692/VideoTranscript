# VideoTranscript V3 真实测试与验收报告

- **测试日期**：2026-11-29
- **测试主机**：macOS ARM64 (`Darwin 27.2.0`), JDK 17 (`17.0.21.1`), Android SDK API 35/36 (`build-tools 35.0.0`), Gradle `8.13`, AGP `8.13.2`, Kotlin `2.2.10`, Node `v22`, pnpm `v11`, Python `3.13.18`
- **内置引擎**：`yt-dlp 2026.11.23`（SHA-256：`e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256`）+ `io.github.deniscerri:ytdlnis_packages.python:3.14.8`
- **验收真机**：`REDMI K80`（`model:24117RK2CC`, Android 16 / `arm64-v8a`）

---

## 一、已实测通过项（Verified）

### 1.1 Android 全 6 模块单元测试与集成测试（全通过，0 失败）

执行命令：
```bash
./gradlew :core:model:test :core:link:test :core:transcript:test \
  :engine:bilibili:test :engine:youtube:testDebugUnitTest :app:testDebugUnitTest
```

| 模块 | 测试类 | V3 新增 / 覆盖核心场景 | 结果 |
| :--- | :--- | :--- | :--- |
| `:core:model` | `LogRedactorTest` | Cookie/Token/IP/敏感参数脱敏；安全参数保留；脱敏诊断报告 | **通过** |
| `:core:link` | `LinkResolverTest` | B 站短链/分 P/合集、YouTube Shorts/Live 链接识别与错误归因 | **通过** |
| `:core:transcript` | `TranscriptProcessorTest` | B 站 JSON / YouTube VTT 清洗、TXT/MD/SRT/VTT 导出、长视频完整性校验 | **通过** |
| `:core:transcript` | `CommentProcessorTest` | 垃圾/广告过滤；保留纠错/成本/时间戳高价值短评；防提示词注入边界 | **通过** |
| `:engine:bilibili` | `BilibiliProviderTest` / `BilibiliQrAuthClientTest` / `BilibiliCommentProviderTest` | `finger/spi` + WBI 签名、分 P 识别、二维码登录、评论采集与 412 回退 | **通过** |
| `:engine:youtube` | `YouTubeEngineTest` / `YouTubeCommentProviderTest` | 双轨防 429、断点缓存、7 类错误归因、EngineManager 校验、API v3 / yt-dlp 评论采样 | **通过** |
| `:app` | `AppIntegrationTest` / `VideoAnalysisV2Test` | 5 小时字幕持久化恢复、DeepSeek/OpenAI 兼容接口（含思考模式与 JSON 自愈）、原生 AI 应用转发 | **通过** |
| `:app` | `LibraryV3Test`（V3 新增） | 首页未选中视频时资料库仍展示全部历史记录；同视频不同分 P/语言不互覆盖；左滑单条删除 + Snackbar 撤销恢复完整内容；按稳定 `taskId` 批量删除不误删；删除分组保留视频；多标签与正文/标题/标签检索；多视频联合拼接（来源隔离 + Token 估算 + 分段复制）；LRU 自动清理默认关闭且跳过收藏/待看/手动锁定并按 `lastUsedAtMs` 淘汰；跨平台 Schema v1 JSON 导出与无损导入 | **通过** |

### 1.2 Android Release APK 构建与 Redmi K80 真机验证

| 检查项 | 实测结果 |
| :--- | :--- |
| Release ARM64 APK 构建（`:app:assembleRelease` · `v3.0.2`） | **通过** — `app/build/outputs/apk/release/app-arm64-v8a-release.apk`（25 MB，SHA-256：`a9692185a55027d635edeacc2b66efb288468e70edd9c95991d5b2634fd221db`） |
| Room v3 → v4 无损迁移与冷启动 | **通过** — Redmi K80 覆盖安装，冷启动 `267 ms`，`AndroidRuntime:E` / `FATAL:E` 零崩溃，原有 3 条字幕完整保留 |
| 字幕资料库独立数据源修复 | **通过** — 首页未选中任何视频时直接点击底部「资料库」Tab，立即展示 `字幕资料库 (3)`、`含评论` / `AI ✓` / `★ 收藏` / `已锁定` / `待看` 徽标与完整卡片信息，彻底消除“未提取字幕”误显示 |
| 真机全流程交互实测（搜索 / 排序 / 滑动撤销 / 多选 / 分组 / 多视频拼接 / JSON 导出） | **通过（`AndroidRuntime:E` / `FATAL:E` 零崩溃）** — 在 Redmi K80 亮屏逐项实测：<br>1. **全文搜索**：输入 `Claude` 精准过滤出 1 条匹配记录；<br>2. **排序切换**：切「排序:视频标题」立即按标题重排，切回「最近提取」恢复时间序；<br>3. **右滑收藏**：右滑第 3 条卡片直接叠加 `★ 收藏` 且不覆盖原有 `待看`；<br>4. **左滑删除 + Snackbar 撤销**：左滑第 3 条后记录数从 `3 → 2`，弹出 `撤销` 按钮，点击立即恢复 `3` 并提示「已撤销删除」；<br>5. **可见菜单**：点击「更多操作」完整展开 7 项操作（收藏/待看/手动锁定/已处理/分组/标签/删除）；<br>6. **长按多选与批量分组**：长按卡片激活多选（`已选 1 条` → `已选 2 条`），新建分组 `Test Group` 并批量移入 2 条，按分组筛选精准显示 2 条；<br>7. **多视频联合处理**：打开「多视频联合分析材料（已选 2 个）」，完整渲染 11 套内置模板与 4 项内容开关，实时算出 `预计字符：25076 字 · 估算 Token：约 14452（±20%）`，点击「一键复制完整材料」正常；<br>8. **安全删除分组**：点「删除分组（保留视频）」弹出二次确认，确认后提示「已删除分组，所有视频字幕均已完好保留」，`字幕资料库 (3)` 全部 3 条完好无损；<br>9. **Schema v1 JSON 导出 & 详情页**：点击「导出」成功生成 JSON 并拉起系统分享面板；点击卡片进入详情页正常展示「返回资料库」、`字幕 / 评论 (70) / AI 分析 ✓` 与中英双轨切换 |
| 自动清理与存储管理面板 | **通过** — 设置页实测展示 `自动清理与存储管理（LRU · 默认关闭）`、`受保护记录状态（不参与自动清理）` 及实时统计 `约 1.61 MB · 共 3 条（普通 3 条 / 受保护 0 条 / 预计可清理 0 条）` |
| DeepSeek 快速/深度分析与 YouTube 评论 | **通过** — 已在 Redmi K80 真机跑通 YouTube 评论单条一键复制、YouTube API v3 测试连接与配置引导，以及 DeepSeek 快速/深度双模式 JSON 渲染与时间戳跳转 |

### 1.3 共享核心库（`@videotranscript/shared-core`）与跨浏览器扩展

| 检查项 | 实测结果 |
| :--- | :--- |
| 共享核心单元测试（`node --experimental-strip-types --test tests/shared-core.test.ts`） | **通过（5/5）** — 覆盖 11 套内置模板、SRT/VTT/JSON3/YouTube srv3 XML 清洗、WebVTT `NOTE` 注释忽略、单行超长分段切分、`deriveRecordStatus` 取消收藏解除 LRU 保护、`normalizeImportedRecord` 缺省字段兜底与多视频联合材料来源隔离 |
| TypeScript 静态类型检查（`browser-extension` & `web` `tsc --noEmit`） | **通过（0 错误）** |
| Chromium (Chrome / Edge) MV3 扩展打包（`v3.0.2`） | **通过** — `browser-extension/dist/videotranscript-extension-chromium.zip`（SHA-256：`0e55c62e34d5a45018add888f1ed16af747fe9aae63a508ee42baaa61c3902a0`） |
| Firefox MV3 扩展打包（`v3.0.2`） | **通过** — `browser-extension/dist/videotranscript-extension-firefox.zip`（SHA-256：`4930a964a25ef31230058548c5ed2fd117a9e40a055eb397760c94f086314315`） |

### 1.4 Web 端与自部署 FastAPI 后端

| 检查项 | 实测结果 |
| :--- | :--- |
| Web 前端构建（`pnpm run build`） | **通过（739 ms）** — 产出静态包 `web/dist/` |
| 后端单元测试（`PYTHONPATH=. pytest -v tests/test_backend.py`） | **通过（3/3，0.29s）** — 覆盖 URL 白名单与内网/环回 SSRF 拦截、字幕清洗与评论精选过滤、`/api/health` 与非法 URL 400 校验 |
| FastAPI 静态前端托管 & 任务取消接口 | **通过** — `GET /` 返回 HTTP 200（直接托管 `web/dist`），`POST /api/tasks/{id}/cancel` 与 SSRF 防护（拒绝 `127.0.0.1` 与非白名单域名返回 HTTP 400）实测通过 |
| **自部署后端 YouTube 真实视频提取实测**（`https://youtu.be/jKpwmBlrVkM`） | **通过（28.2s）** — 实测同时拉取人工中文字幕与热门评论：返回标题《AI破解黎曼猜想…》、时长 `1695000 ms`（28:15）、`zh` 人工字幕 **6,410 字 / 719 条时间轴**（与 Android 端实测字数完全一致）、以及 **38 条原始 / 38 条精选评论**（`yt-dlp 热门评论采样`） |
| `docker compose config` 编排配置校验 | **通过** — `docker-compose.yml` 语法、默认 `127.0.0.1:8765` 仅本机绑定与数据卷配置全部合法；`Dockerfile` 中 `HEALTHCHECK` 探测 `/api/health` 在开启 `ACCESS_TOKEN` 时亦返回 HTTP 200（`auth_required: true`），受保护提取/任务接口则严格要求 Bearer Token（401 拦截） |

---

## 二、未在本地自动化环境实测项（Unverified — 诚实标注，待对应环境复验）

1. **Docker 守护进程实机构建与 `docker compose up` 运行态**：
   - 本地开发机测试时 Docker Desktop 守护进程处于未启动状态（按安全规范未擅自拉起宿主桌面应用），因此 `Dockerfile` 多架构镜像构建（`linux/amd64` + `linux/arm64`）与容器内 `docker compose up -d` 尚未在本地运行态实测；已提供 `.github/workflows/web-docker-publish.yml` 支持推送标签后由 GitHub Actions 自动完成多架构构建。
2. **Chrome / Edge / Firefox 桌面浏览器实机加载扩展交互**：
   - 两个浏览器扩展构建产物（ZIP 与 unpacked 目录）均已通过 `tsc --noEmit` 与 Vite/esbuild 完整打包并生成图标和合法 MV3 Manifest，但未在桌面 Chrome/Edge/Firefox 图形浏览器中手动加载并点击 YouTube / B 站网页侧边栏进行人工端到端交互测试（详见 `docs/EXTENSION_INSTALL.md` 手动安装验收步骤）。
3. **本机直连 B 站接口（Mac 宿主 VPN 环境限制）**：
   - 本开发机处于全局海外 TUN VPN 路由下，`api.bilibili.com` 从宿主机发起请求会触发 B 站海外 IP HTTP 412 风控；后端已确认能稳定识别 412 并返回清晰错误提示而不崩溃，且保留国内直连优先策略（`trust_env=False` 优先）。国内直连网络或配置 `BILIBILI_SESSDATA` 后的完整 B 站后端实测待在非海外代理环境复验。
