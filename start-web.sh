#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
PORT="${PORT:-8765}"

echo "[VideoTranscript] Building web frontend..."
(cd "$ROOT_DIR/web" && npm run build)

echo "[VideoTranscript] Starting local FastAPI backend on http://127.0.0.1:${PORT} ..."
export WEB_DIST_DIR="$ROOT_DIR/web/dist"
cd "$ROOT_DIR/backend"
exec python3 -m uvicorn app.main:app --host 127.0.0.1 --port "$PORT"
