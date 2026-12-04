"""Backend unit & API integration tests (SSRF guard, subtitle cleaning, comment curation, FastAPI routes)."""
from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from app.extractors import curate_comments, deduplicate_cues, parse_vtt_or_json3
from app.main import _parse_cors_origins, _tasks, _tasks_lock, app
from app.url_guard import extract_and_validate_video_url


def test_url_guard_allows_official_video_hosts_and_blocks_ssrf() -> None:
    u1, p1 = extract_and_validate_video_url("分享视频 https://www.youtube.com/watch?v=jKpwmBlrVkM 给朋友")
    assert p1 == "YOUTUBE"
    assert "youtube.com" in u1

    u2, p2 = extract_and_validate_video_url("https://b23.tv/VIXY4Lv")
    assert p2 == "BILIBILI"

    # Regression: glued Chinese share text after URL must NOT be captured into URL
    u3, p3 = extract_and_validate_video_url("【超强科普】https://b23.tv/VIXY4Lv复制这段打开B站")
    assert u3 == "https://b23.tv/VIXY4Lv" and p3 == "BILIBILI"

    u4, p4 = extract_and_validate_video_url("推荐看这个https://youtu.be/jKpwmBlrVkM（强烈推荐）")
    assert u4 == "https://youtu.be/jKpwmBlrVkM" and p4 == "YOUTUBE"

    u5, p5 = extract_and_validate_video_url("https://www.bilibili.com/video/av170001，太好看了")
    assert u5 == "https://www.bilibili.com/video/av170001" and p5 == "BILIBILI"

    assert _parse_cors_origins("https://a.com, https://b.com ") == ["https://a.com", "https://b.com"]

    for bad in [
        "http://127.0.0.1:8080/admin",
        "http://169.254.169.254/latest/meta-data/",
        "https://evil.example.com/watch?v=123",
        "file:///etc/passwd",
        "https://youtube.com:8080/watch?v=dQw4w9WgXcQ",
        "http://b23.tv:22/",
        "https://attacker@www.youtube.com/watch?v=dQw4w9WgXcQ",
    ]:
        with pytest.raises(ValueError):
            extract_and_validate_video_url(bad)


def test_subtitle_cleaning_and_comment_curation() -> None:
    vtt = (
        "WEBVTT\n\n"
        "NOTE this arrow A --> B should be ignored\nignored comment body\n\n"
        "00:00:01.000 --> 00:00:03.000\n你好世界\n\n"
        "00:00:02.000 --> 00:00:04.000\n你好世界今天测一下\n\n"
        "Foo --> Bar\nmalformed block\n\n"
        "00:01.000 -->\nempty end timestamp"
    )
    cues, clean = deduplicate_cues(parse_vtt_or_json3(vtt))
    assert len(cues) == 1
    assert "今天测一下" in clean
    assert "ignored comment" not in clean

    curated = curate_comments([
        {"commentId": "1", "text": "25万页是玩笑话", "likes": 200, "isPinned": True, "author": "@Author"},
        {"commentId": "2", "text": "加微信免费领资料", "likes": 999, "author": "Spam"},
        {"commentId": "3", "text": "其实 04:12 的成本数据错了", "likes": 3, "author": "Fact"},
    ])
    assert [c["commentId"] for c in curated] == ["1", "3"]


def test_fastapi_health_and_validation(monkeypatch: pytest.MonkeyPatch) -> None:
    client = TestClient(app)
    r = client.get("/api/health")
    assert r.status_code == 200
    assert r.json()["status"] == "ok"
    assert r.json()["auth_required"] is False

    # Docker HEALTHCHECK must keep succeeding even when ACCESS_TOKEN is set,
    # while protected endpoints strictly require Bearer token.
    monkeypatch.setenv("ACCESS_TOKEN", "test-secret-token")
    r_auth = client.get("/api/health")
    assert r_auth.status_code == 200
    assert r_auth.json()["auth_required"] is True
    assert client.post("/api/extract", json={"url": "https://youtu.be/jKpwmBlrVkM"}).status_code == 401
    assert client.get("/api/tasks/nonexistent").status_code == 401
    assert client.get("/api/tasks/nonexistent", headers={"Authorization": "Bearer test-secret-token"}).status_code == 404
    monkeypatch.delenv("ACCESS_TOKEN", raising=False)

    bad = client.post("/api/extract", json={"url": "http://127.0.0.1:9999/secret"})
    assert bad.status_code == 400
    assert "禁止" in bad.json()["detail"]

    missing = client.get("/api/tasks/nonexistent")
    assert missing.status_code == 404

    # Regression: concurrency cap rejects excess running jobs with HTTP 429
    with _tasks_lock:
        for i in range(3):
            _tasks[f"busy_{i}"] = {"task_id": f"busy_{i}", "status": "running", "created_at": 1.0}
    try:
        busy_resp = client.post("/api/extract", json={"url": "https://youtu.be/jKpwmBlrVkM"})
        assert busy_resp.status_code == 429
    finally:
        with _tasks_lock:
            for i in range(3):
                _tasks.pop(f"busy_{i}", None)
