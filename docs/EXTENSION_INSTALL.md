# VideoTranscript 浏览器扩展安装与使用指南（Chrome / Edge / Firefox）

> **维护状态声明**：浏览器扩展为社区可接手的**实验性基础版本**（Android 端为主要维护平台）。核心提取与资料库均在浏览器本地运行，不依赖开发者公共服务器，不上传浏览记录。

---

## 1. 获取构建产物

你可以直接从本仓库的构建产物目录获取预编译扩展包，或自行从源码构建：

- **Chrome / Edge（Chromium 内核）**：
  - 解压目录：`browser-extension/dist/chromium/`
  - 压缩包：`browser-extension/dist/videotranscript-extension-chromium.zip`
- **Firefox（115+）**：
  - 解压目录：`browser-extension/dist/firefox/`
  - 压缩包：`browser-extension/dist/videotranscript-extension-firefox.zip`

### 从源码自行构建
```bash
cd packages/shared-core && npm install
cd ../../browser-extension && npm install && npm run build
```

---

## 2. Chrome / Edge 手动安装步骤

1. 打开浏览器，地址栏输入：
   - **Chrome**：`chrome://extensions/`
   - **Edge**：`edge://extensions/`
2. 打开页面右上角（或左侧）的 **「开发者模式」** 开关。
3. 点击 **「加载已解压的扩展程序」**（Edge 为「加载解压缩的扩展」）。
4. 选择目录：`browser-extension/dist/chromium`（包含 `manifest.json` 的文件夹）。
5. 建议点击地址栏右侧拼图图标，将 **VideoTranscript** 固定到工具栏（支持弹窗与侧边栏双视图）。

---

## 3. Firefox 手动安装步骤

1. 地址栏输入 `about:debugging#/runtime/this-firefox`。
2. 点击 **「临时载入附加组件…」**（Load Temporary Add-on）。
3. 选择 `browser-extension/dist/firefox/manifest.json` 或 `videotranscript-extension-firefox.zip`。
4. 若需持久安装未签名版本，可使用 Firefox Developer Edition / Nightly 并在 `about:config` 中将 `xpinstall.signatures.required` 设为 `false`，或通过 Mozilla AMO 自行签名。

---

## 4. 无独立后端时的功能边界（诚实说明）

| 功能 | Bilibili | YouTube |
| :--- | :--- | :--- |
| 识别当前视频与分 P | ✅ 原生支持 | ✅ 原生支持（含 SPA 切页） |
| 真实字幕提取 | ✅ 原生支持（登录态下支持 AI/CC 字幕） | ✅ 通过 InnerTube 级联免后端提取；若视频无字幕或遭遇严格风控，可连接可选自部署后端 |
| 评论区采集与本地精选 | ✅ 原生 WBI 采集（热评/置顶/楼中楼） | ⚠️ 无后端时需填入免费 **YouTube Data API v3 Key**，或连接可选自部署后端 |
| 资料库 / 分组 / 多视频联合拼接 | ✅ 本地 Dexie.js IndexedDB 持久化 | ✅ 本地 Dexie.js IndexedDB 持久化 |
| 11 套模板一键复制 / TXT·MD·JSON 导出 | ✅ 零 API 费用完整可用 | ✅ 零 API 费用完整可用 |

---

## 5. 权限与隐私说明

- 仅申请最小权限：`storage`、`activeTab`、`sidePanel`（仅 Chromium）及 Bilibili/YouTube 官方 API 主机权限。
- 仅在用户主动点击「提取」时读取当前标签页视频，不监听或收集无关网页，不抓取任何 AI 网站登录凭证。
- 若浏览器提示主机权限不足或网络被拦截，扩展界面会明确展示真实错误，绝不伪造提取结果。
