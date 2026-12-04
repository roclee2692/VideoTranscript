"""Strict URL validation preventing SSRF / arbitrary proxy abuse on the self-hosted backend."""
from __future__ import annotations

import ipaddress
import re
from urllib.parse import urlparse

ALLOWED_HOST_SUFFIXES = (
    "bilibili.com",
    "b23.tv",
    "bili2233.cn",
    "youtube.com",
    "youtu.be",
)

URL_RE = re.compile(r"https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+", re.IGNORECASE)


def extract_and_validate_video_url(raw_input: str) -> tuple[str, str]:
    """Extracts the first HTTP(S) URL and validates it strictly against Bilibili/YouTube allowlist.

    Returns (clean_url, platform) where platform is 'BILIBILI' or 'YOUTUBE'.
    Raises ValueError for any disallowed host, private IP, or non-HTTP(S) scheme.
    """
    text = (raw_input or "").strip()
    if not text:
        raise ValueError("视频链接不能为空")

    m = URL_RE.search(text)
    url = m.group(0).rstrip(".,;:!?)'\"]") if m else text
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https"):
        raise ValueError("仅支持 http/https 视频链接")

    if parsed.username is not None or parsed.password is not None:
        raise ValueError("出于安全限制，禁止在视频链接中携带用户信息")

    raw_host = (parsed.hostname or "").lower()
    host = raw_host.rstrip(".")
    if not host or "" in host.split("."):
        raise ValueError("无法识别链接域名")

    # Block raw IP literals (prevents SSRF to 127.0.0.1, 169.254.169.254, RFC1918, etc.)
    try:
        ipaddress.ip_address(host)
        raise ValueError("禁止直接请求 IP 地址")
    except ValueError as exc:
        if "禁止直接请求" in str(exc):
            raise

    try:
        port = parsed.port
    except ValueError:
        raise ValueError("无效的链接端口号")
    if port not in (None, 80, 443):
        raise ValueError(f"出于安全限制，禁止非标准端口（拒绝端口：{port}）")

    allowed = any(host == suffix or host.endswith(f".{suffix}") for suffix in ALLOWED_HOST_SUFFIXES)
    if not allowed:
        raise ValueError(f"出于安全限制，仅允许 Bilibili 与 YouTube 官方域名（拒绝：{host}）")

    platform = "BILIBILI" if any(host == s or host.endswith(f".{s}") for s in ("bilibili.com", "b23.tv", "bili2233.cn")) else "YOUTUBE"
    return url, platform
