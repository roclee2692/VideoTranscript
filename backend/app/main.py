"""VideoTranscript Optional Self-Hosted FastAPI Server (GPL-3.0).

Default deployment binds to localhost only (127.0.0.1:8765). When exposed remotely,
set ACCESS_TOKEN in `.env` and place behind HTTPS reverse proxy (Caddy/Nginx).
"""
from __future__ import annotations

import functools
import hmac
import os
import platform
import subprocess
import threading
import time
import uuid
from pathlib import Path
from typing import Any

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from .extractors import extract_bilibili, extract_youtube
from .url_guard import extract_and_validate_video_url

APP_VERSION = "3.1.0"

app = FastAPI(title="VideoTranscript Self-Hosted API", version=APP_VERSION)


def _parse_int_env(name: str, default: int, minimum: int = 1) -> int:
    raw = os.environ.get(name, "").strip()
    if not raw:
        return default
    try:
        return max(minimum, int(raw))
    except ValueError:
        return default


def _parse_cors_origins(raw: str | None) -> list[str]:
    """Parses comma-separated CORS origins. Empty/unset disables cross-origin access (same-origin only)."""
    if not raw or not raw.strip():
        return []
    return [o.strip() for o in raw.split(",") if o.strip()]


_cors_origins = _parse_cors_origins(os.environ.get("CORS_ORIGINS", ""))
if _cors_origins:
    app.add_middleware(
        CORSMiddleware,
        allow_origins=_cors_origins,
        allow_methods=["GET", "POST", "OPTIONS"],
        allow_headers=["*"],
    )


class ExtractRequest(BaseModel):
    url: str
    include_comments: bool = True


_tasks_lock = threading.Lock()
_tasks: dict[str, dict[str, Any]] = {}
_cancel_events: dict[str, threading.Event] = {}
MAX_TASKS = 50
MAX_CONCURRENT_TASKS = _parse_int_env("MAX_CONCURRENT_TASKS", 3, minimum=1)


def require_access_token(authorization: str | None = Header(default=None)) -> None:
    expected = os.environ.get("ACCESS_TOKEN", "").strip()
    if not expected:
        return
    provided = (authorization or "").strip()
    if not hmac.compare_digest(provided, f"Bearer {expected}"):
        raise HTTPException(status_code=401, detail="缺少或无效的访问令牌 (ACCESS_TOKEN)")


@functools.lru_cache(maxsize=1)
def _ytdlp_version() -> str:
    try:
        out = subprocess.check_output(["yt-dlp", "--version"], text=True, timeout=5).strip()
        return out
    except Exception:
        return "unavailable"


def _prune_old_tasks() -> None:
    if len(_tasks) <= MAX_TASKS:
        return
    removable = sorted(
        (t for t in _tasks.values() if t["status"] != "running"),
        key=lambda x: x["created_at"],
    )
    while len(_tasks) > MAX_TASKS and removable:
        old = removable.pop(0)
        _tasks.pop(old["task_id"], None)
        _cancel_events.pop(old["task_id"], None)


@app.get("/api/health")
def health() -> dict[str, Any]:
    return {
        "status": "ok",
        "version": APP_VERSION,
        "auth_required": bool(os.environ.get("ACCESS_TOKEN", "").strip()),
        "yt_dlp_version": _ytdlp_version(),
        "arch": platform.machine(),
    }


@app.post("/api/extract")
def start_extract(req: ExtractRequest, _: None = Depends(require_access_token)) -> dict[str, Any]:
    try:
        clean_url, plat = extract_and_validate_video_url(req.url)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))

    task_id = uuid.uuid4().hex[:12]
    cancel_ev = threading.Event()
    with _tasks_lock:
        running_count = sum(1 for t in _tasks.values() if t["status"] == "running")
        if running_count >= MAX_CONCURRENT_TASKS:
            raise HTTPException(status_code=429, detail=f"当前并发提取任务已达上限（{MAX_CONCURRENT_TASKS}），请稍候再试")
        _prune_old_tasks()
        _tasks[task_id] = {
            "task_id": task_id,
            "platform": plat,
            "url": clean_url,
            "status": "running",
            "stage": "任务已创建，正在准备提取…",
            "result": None,
            "error": None,
            "created_at": time.time(),
        }
        _cancel_events[task_id] = cancel_ev

    def _run() -> None:
        def _progress(msg: str) -> None:
            with _tasks_lock:
                if task_id in _tasks:
                    _tasks[task_id]["stage"] = msg

        try:
            if plat == "BILIBILI":
                res = extract_bilibili(clean_url, req.include_comments, cancel_ev, _progress)
            else:
                res = extract_youtube(clean_url, req.include_comments, cancel_ev, _progress)
            with _tasks_lock:
                if cancel_ev.is_set():
                    _tasks[task_id]["status"] = "cancelled"
                    _tasks[task_id]["stage"] = "已取消"
                else:
                    _tasks[task_id]["status"] = "done"
                    _tasks[task_id]["stage"] = "提取完成"
                    _tasks[task_id]["result"] = res
        except InterruptedError:
            with _tasks_lock:
                _tasks[task_id]["status"] = "cancelled"
                _tasks[task_id]["stage"] = "已取消"
        except Exception as exc:
            with _tasks_lock:
                if cancel_ev.is_set():
                    _tasks[task_id]["status"] = "cancelled"
                    _tasks[task_id]["stage"] = "已取消"
                else:
                    _tasks[task_id]["status"] = "failed"
                    _tasks[task_id]["stage"] = "提取失败"
                    _tasks[task_id]["error"] = str(exc)

    threading.Thread(target=_run, daemon=True).start()
    return {"task_id": task_id, "status": "running", "platform": plat}


@app.get("/api/tasks/{task_id}")
def get_task(task_id: str, _: None = Depends(require_access_token)) -> dict[str, Any]:
    with _tasks_lock:
        task = _tasks.get(task_id)
        if not task:
            raise HTTPException(status_code=404, detail="任务不存在或已过期")
        return dict(task)


@app.post("/api/tasks/{task_id}/cancel")
def cancel_task(task_id: str, _: None = Depends(require_access_token)) -> dict[str, Any]:
    with _tasks_lock:
        ev = _cancel_events.get(task_id)
        task = _tasks.get(task_id)
        if not ev or not task:
            raise HTTPException(status_code=404, detail="任务不存在")
        ev.set()
        if task["status"] == "running":
            task["stage"] = "正在取消任务…"
    return {"task_id": task_id, "cancelling": True}


# Serve built responsive Web frontend automatically when present
_web_dist = Path(os.environ.get("WEB_DIST_DIR", Path(__file__).resolve().parents[2] / "web" / "dist"))
if _web_dist.exists():
    app.mount("/", StaticFiles(directory=str(_web_dist), html=True), name="web")
