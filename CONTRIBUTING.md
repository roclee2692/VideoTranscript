# 参与开源贡献 / Contributing to VideoTranscript

感谢你关注 **VideoTranscript**！这是一个免费、开源（**GPL-3.0**）、本地优先、无广告、无付费墙的视频字幕资料库与 AI 观看决策工具。

无论是修复一个小 Bug、补充测试、改进提示词模板、完善浏览器扩展/Web 端适配，还是改进文档与多语言翻译，都非常欢迎提交 Issue 和 Pull Request！

---

## 一、开发与维护说明

- **开发者**：Raelon Veritas Lee ([@roclee2692](https://github.com/roclee2692))
- **Android 端（主力维护）**：Kotlin + Jetpack Compose + Room v4 (FTS4) + Android Keystore + 内置 `yt-dlp`
- **浏览器扩展（`browser-extension/`，欢迎社区共建）**：TypeScript + React + Dexie.js（Chromium MV3 & Firefox MV3）
- **Web 端 & 自部署后端（`web/` + `backend/`，欢迎社区共建）**：React + Dexie.js + FastAPI + `yt-dlp`

---

## 二、提交 PR 的推荐流程

1. **Fork 本仓库** 并创建特性/修复分支：
   ```bash
   git checkout -b feat/your-feature-name
   # 或 fix/your-bug-fix
   ```
2. **保持改动聚焦与最小化**，不要在同一个 PR 中混入无关的大范围重构。
3. **运行对应模块的自动化测试**（提交 PR 前请确保测试通过）：
   - **Android 端**：
     ```bash
     ./gradlew :core:model:test :core:link:test :core:transcript:test \
       :engine:bilibili:test :engine:youtube:testDebugUnitTest :app:testDebugUnitTest
     ```
   - **共享核心库与扩展 / Web**：
     ```bash
     cd packages/shared-core && npm test
     cd ../../browser-extension && npx tsc --noEmit && npm run build
     cd ../web && npx tsc --noEmit && npm run build
     ```
   - **自部署后端**：
     ```bash
     cd backend && PYTHONPATH=. pytest -v tests/test_backend.py
     ```
4. **隐私与安全底线**：
   - 严禁提交任何个人 API Key、Cookie、`.env`、Keystore 签名文件或真实用户历史记录。
   - 不得引入任何广告、遥测追踪、付费墙或绕过 DRM/付费会员内容的逻辑。
5. **许可证合规**：
   - 本项目遵循 **GNU General Public License v3.0 (GPL-3.0)**；提交的代码默认以 GPL-3.0 授权。
   - 严禁直接复制 GPL-3.0 不兼容（如 AGPL-3.0 或闭源协议）项目的源码；参考设计思路后请独立编写实现，并在必要时更新 `THIRD_PARTY_LICENSES.md`。

---

## 三、赞助与支持

如果你没有时间写代码，但觉得 VideoTranscript 帮你省下了大量看视频的时间，欢迎通过以下方式支持项目：

- 给仓库点一个 **Star** 并分享给需要的朋友：[https://github.com/roclee2692/VideoTranscript](https://github.com/roclee2692/VideoTranscript)
- 通过 **GitHub Sponsors** 自愿捐赠支持持续维护：[https://github.com/sponsors/roclee2692](https://github.com/sponsors/roclee2692)
