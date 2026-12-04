# VideoTranscript Web 自部署指南（本地电脑 / NAS / 自有服务器 / 静态演示）

> **维护与费用声明**：开发者不长期运营公共提取后端，也不承担用户 AI API 费用。你可以零成本部署纯前端静态版，或用一条 `docker compose up -d` 在本地电脑、NAS 或自有服务器上运行完整提取服务。

---

## 1. 两种运行模式对比

| 模式 | 需要后端？ | 支持能力 | 推荐部署方式 |
| :--- | :---: | :--- | :--- |
| **纯前端模式** | 不需要 | 导入 SRT/VTT/JSON/TXT 字幕与评论、文本清洗、评论规则精选、Dexie.js 本地资料库、收藏/分组、多视频联合提示词拼接、一键复制、跨端 JSON 导入导出、可选支持 CORS 的 AI API | GitHub Pages / Cloudflare Pages / 任意静态托管 |
| **自部署完整模式** | 需要 | 包含纯前端全部功能 + **直接粘贴 B站/YouTube 链接自动提取真实字幕与评论**、任务取消、超时控制与防 SSRF 域名白名单 | Docker Compose / 本地 Python 启动脚本 |

> 注意：纯前端静态演示页**受浏览器跨域限制，无法直接拉取 YouTube/B站 原始接口**，界面会明确标注当前模式，绝不使用模拟数据冒充提取成功。

---

## 2. 一键 Docker Compose 部署（推荐 · 支持 linux/amd64 & linux/arm64）

### 2.1 本地电脑（macOS / Linux / Windows WSL2）
```bash
git clone https://github.com/roclee2692/VideoTranscript.git
cd VideoTranscript
cp .env.example .env
# 按需编辑 .env（例如修改端口或填入可选 YOUTUBE_API_KEY）
docker compose up -d
```
启动后，在浏览器打开：**http://127.0.0.1:8765**

### 2.2 NAS 部署（群晖 Synology / 威联通 QNAP / Unraid / 飞牛 fnOS）
1. 将项目目录上传到 NAS（或通过 Docker Compose / Portainer 堆栈导入 `docker-compose.yml`）。
2. 如需局域网内其他设备（手机/平板）访问，可将 `docker-compose.yml` 中的端口映射从 `127.0.0.1:8765:8765` 改为 `8765:8765`，并强烈建议在 `.env` 中设置 `ACCESS_TOKEN=你的随机高强度密码`。
3. 在 NAS 数据目录挂载 `/data` 持久化卷。

### 2.3 自有服务器 / 云平台部署（含公网 HTTPS 与访问控制）
⚠️ **安全铁律**：**切勿在未配置 `ACCESS_TOKEN` 与 HTTPS 的情况下把服务直接暴露到公网！**
1. 在 `.env` 设置强密码：`ACCESS_TOKEN=replace-with-32-char-random-secret`。
2. 保持 `docker-compose.yml` 仅监听 `127.0.0.1:8765`。
3. 使用 **Caddy** 或 **Nginx** 配置 HTTPS 反向代理（Caddy 示例）：
   ```caddyfile
   vt.yourdomain.com {
       reverse_proxy 127.0.0.1:8765
   }
   ```
4. 在 Web 端「设置与清理」页填入相同的 `ACCESS_TOKEN`，所有 `/api/*` 请求会自动携带 `Bearer` 认证头。
5. 后端内置严格 URL 白名单（`url_guard.py`）：仅放行 `bilibili.com`、`b23.tv`、`bili2233.cn`、`youtube.com`、`youtu.be`，直接拒绝任何内网 IP、回环地址或其他域名，防止被滥用为 SSRF 代理。

---

## 3. 不用 Docker：本地脚本一键启动

需提前安装 Node.js 20+ 与 Python 3.11+：
```bash
cd packages/shared-core && npm install
cd ../../web && npm install
cd ../backend && pip install -r requirements.txt
cd .. && ./start-web.sh
```
默认运行在 `http://127.0.0.1:8765`。

---

## 4. 常用运维操作

- **修改端口**：在 `.env` 修改 `PORT=9000`，重启 `docker compose up -d`。
- **配置 B站 / YouTube 可选凭据**：
  - `YOUTUBE_API_KEY`：填入 Google Cloud 免费 YouTube Data API v3 Key，彻底避开节点评论风控。
  - `BILIBILI_SESSDATA`：仅在需要读取需登录的 B站 AI/CC 字幕时选填。
- **数据备份与恢复**：
  - 浏览器本地资料库存在 IndexedDB 中，直接在 Web「资料库」页点 **「导出跨端 JSON (Schema v1)」** 即可备份，并在 Android / 浏览器扩展 / 其他浏览器点 **「导入跨端 JSON」** 无损恢复。
- **更新 yt-dlp 解析引擎**（镜像以非 root 用户 `appuser` 运行，推荐重建镜像以持久更新）：
  ```bash
  docker compose build --no-cache && docker compose up -d
  ```
  > 如需在运行中临时热更新（容器重建后会还原）：`docker compose exec -u root videotranscript pip install --no-cache-dir -U yt-dlp && docker compose restart`
- **日志排查**：
  ```bash
  docker compose logs -f --tail=100
  ```
- **升级与卸载**：
  ```bash
  # 升级
  git pull && docker compose up -d --build
  # 彻底卸载（含数据卷）
  docker compose down -v
  ```

---

## 5. 纯前端静态版部署（GitHub Pages / Cloudflare Pages）

```bash
cd packages/shared-core && npm install
cd ../../web && npm install && npm run build
# 将 web/dist 目录部署到 GitHub Pages 或 Cloudflare Pages 即可
```
