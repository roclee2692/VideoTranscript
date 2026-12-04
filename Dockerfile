# Multi-stage, multi-architecture (linux/amd64 & linux/arm64) Dockerfile for VideoTranscript Web + Backend
# Stage 1: Build responsive React/Dexie Web Frontend
FROM node:22-slim AS web-builder
WORKDIR /build
COPY packages/shared-core ./packages/shared-core
COPY web ./web
RUN cd packages/shared-core && npm install --no-audit --no-fund && \
    cd /build/web && npm install --no-audit --no-fund && npm run build

# Stage 2: Lightweight Python + FastAPI + yt-dlp runtime (non-root)
FROM python:3.12-slim AS runtime
WORKDIR /app

RUN apt-get update && \
    apt-get install -y --no-install-recommends ca-certificates curl && \
    rm -rf /var/lib/apt/lists/*

COPY backend/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt

COPY backend/app ./app
COPY --from=web-builder /build/web/dist ./web/dist

RUN useradd -m -u 1000 appuser && mkdir -p /data && chown -R appuser:appuser /app /data
USER appuser

ENV PORT=8765
ENV WEB_DIST_DIR=/app/web/dist
VOLUME ["/data"]
EXPOSE 8765

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
  CMD curl -fsS http://127.0.0.1:${PORT}/api/health || exit 1

CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8765}"]
