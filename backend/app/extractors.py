"""Self-hosted subtitle & comment extraction services (GPL-3.0).

Combines:
- Official `yt-dlp` subprocess extraction for YouTube (with cancellation, timeout & temp cleanup)
- Native Bilibili WBI subtitle & comment APIs (adapted from BiliTools & author-authorized CommentMiner)
- Rule-based comment curation preserving pinned/factual/dissenting comments
"""
from __future__ import annotations

import hashlib
import json
import math
import os
import re
import shutil
import signal
import subprocess
import tempfile
import threading
import time
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlencode, urljoin, urlparse

import httpx

from .url_guard import extract_and_validate_video_url

VTT_TIME_LINE_RE = re.compile(
    r"^\s*((?:\d{1,2}:)?\d{1,2}:\d{2}(?:[.,]\d{1,3})?)\s*-->\s*((?:\d{1,2}:)?\d{1,2}:\d{2}(?:[.,]\d{1,3})?)(?:\s|$)"
)

MIXIN_KEY_ENC_TAB = [
    46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49,
    33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40,
    61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11,
    36, 20, 34, 44, 52,
]

AD_RE = re.compile(r"加微信|加[vV]|免费领|领资料|点击主页|私信领取|vx[:：]|t\.me/", re.IGNORECASE)
FACT_RE = re.compile(r"其实|错了|不对|纠正|实测|亲测|成本|收费|开源|论文|出处|数据|对比|actually|wrong|cost|paid|correction", re.IGNORECASE)
TIME_RE = re.compile(r"\b\d{1,2}:\d{2}\b")


def count_readable_units(text: str) -> int:
    cjk = sum(1 for ch in text if "\u4e00" <= ch <= "\u9fff" or "\u3400" <= ch <= "\u4dbf")
    ascii_words = len(re.findall(r"[A-Za-z0-9]+", text))
    return cjk + ascii_words


def curate_comments(raw_comments: list[dict[str, Any]], max_curated: int = 40) -> list[dict[str, Any]]:
    seen: set[str] = set()
    scored: list[dict[str, Any]] = []
    for c in raw_comments:
        text = str(c.get("text") or "").strip()
        if not text or AD_RE.search(text):
            continue
        norm = re.sub(r"\s+", "", text.lower())[:80]
        if norm in seen:
            continue
        seen.add(norm)

        likes = int(c.get("likes") or 0)
        tags: list[str] = []
        score = math.log10(max(1, likes + 1)) * 12 + min(20.0, len(text) / 10.0)
        has_signal = False
        if c.get("isPinned"):
            tags.append("作者置顶")
            score += 60
            has_signal = True
        if c.get("isAuthor") and not c.get("isPinned"):
            tags.append("作者回复")
            score += 35
            has_signal = True
        if FACT_RE.search(text):
            tags.append("事实/纠错/成本")
            score += 24
            has_signal = True
        if TIME_RE.search(text):
            tags.append("含时间戳")
            score += 18
            has_signal = True
        if len(text) < 12 and not has_signal and likes < 20:
            continue
        if c.get("parentId"):
            tags.append("楼中楼补充")
            score += 8

        item = dict(c)
        item["author"] = str(c.get("author") or "用户").strip().lstrip("@") or "用户"
        item["curationTags"] = tags
        item["score"] = round(score, 1)
        scored.append(item)

    scored.sort(key=lambda x: x["score"], reverse=True)
    return scored[:max_curated]


def parse_vtt_or_json3(raw: str) -> list[dict[str, Any]]:
    trimmed = raw.strip()
    if not trimmed:
        return []
    if trimmed.startswith("{"):
        try:
            obj = json.loads(trimmed)
            if isinstance(obj.get("events"), list):
                out = []
                for ev in obj["events"]:
                    segs = ev.get("segs")
                    if not isinstance(segs, list):
                        continue
                    txt = re.sub(r"\s+", " ", "".join(str(s.get("utf8") or "") for s in segs)).strip()
                    if not txt:
                        continue
                    st = int(ev.get("tStartMs") or 0)
                    dur = int(ev.get("dDurationMs") or 2000)
                    out.append({"startMs": st, "endMs": st + dur, "text": txt})
                return out
            if isinstance(obj.get("body"), list):
                return [
                    {
                        "startMs": int(float(b.get("from", 0)) * 1000),
                        "endMs": int(float(b.get("to", b.get("from", 0))) * 1000),
                        "text": str(b.get("content") or "").strip(),
                    }
                    for b in obj["body"]
                    if str(b.get("content") or "").strip()
                ]
        except Exception:
            pass

    cues = []
    for block in re.split(r"\n\n+", trimmed.replace("\r\n", "\n")):
        lines = [ln.strip() for ln in block.split("\n") if ln.strip()]
        if not lines:
            continue
        first_upper = lines[0].upper()
        if first_upper.startswith(("NOTE", "STYLE", "REGION")):
            continue
        match = None
        idx = -1
        for i, ln in enumerate(lines):
            m = VTT_TIME_LINE_RE.match(ln)
            if m:
                match = m
                idx = i
                break
        if match is None or idx < 0:
            continue
        txt = re.sub(r"<[^>]+>", "", " ".join(lines[idx + 1 :]))
        txt = re.sub(r"\s+", " ", txt).strip()
        if not txt:
            continue
        cues.append({"startMs": _ts_ms(match.group(1)), "endMs": _ts_ms(match.group(2)), "text": txt})
    return cues


def _ts_ms(raw: str) -> int:
    clean = raw.replace(",", ".")
    nums = [float(x) for x in clean.split(":") if x]
    if len(nums) == 3:
        return int((nums[0] * 3600 + nums[1] * 60 + nums[2]) * 1000)
    if len(nums) == 2:
        return int((nums[0] * 60 + nums[1]) * 1000)
    return 0


def deduplicate_cues(raw_cues: list[dict[str, Any]]) -> tuple[list[dict[str, Any]], str]:
    deduped: list[dict[str, Any]] = []
    for c in raw_cues:
        txt = re.sub(r"\s+", " ", str(c["text"]).replace("\u00a0", " ")).strip()
        if not txt:
            continue
        if not deduped:
            deduped.append({**c, "text": txt})
            continue
        prev = deduped[-1]
        if txt.lower() == prev["text"].lower():
            prev["endMs"] = max(prev["endMs"], c["endMs"])
            continue
        if txt.lower().startswith(prev["text"].lower()) and c["startMs"] - prev["startMs"] <= 8000:
            prev["text"] = txt
            prev["endMs"] = max(prev["endMs"], c["endMs"])
            continue
        deduped.append({**c, "text": txt})
    clean_text = "\n\n".join(c["text"] for c in deduped)
    return deduped, clean_text


def _bili_sign(params: dict[str, Any], mixin_key: str) -> dict[str, Any]:
    signed = {k: re.sub(r"[!'()*]", "", str(v)) for k, v in {**params, "wts": int(time.time())}.items()}
    query = urlencode(sorted(signed.items()))
    signed["w_rid"] = hashlib.md5((query + mixin_key).encode("utf-8")).hexdigest()
    return signed


def extract_bilibili(url: str, include_comments: bool, cancel_event: threading.Event, progress_cb) -> dict[str, Any]:
    base_headers = {
        "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/131.0 Safari/537.36",
        "Referer": "https://www.bilibili.com/",
    }
    sessdata = os.environ.get("BILIBILI_SESSDATA", "").strip()
    cookie_header = (f"SESSDATA={sessdata}" if "SESSDATA=" not in sessdata else sessdata) if sessdata else ""

    # Try direct connection first for Bilibili (avoids overseas VPN/proxy HTTP 412), fallback to env proxy.
    # Only send Bilibili Cookie to official api.bilibili.com endpoints (never across arbitrary redirects or CDNs).
    def _bili_get(
        client_direct: httpx.Client,
        client_proxy: httpx.Client,
        target_url: str,
        params: dict | None = None,
        allow_cookie: bool = True,
    ) -> httpx.Response:
        req_headers = {}
        if allow_cookie and cookie_header and (urlparse(target_url).hostname or "").lower() == "api.bilibili.com":
            req_headers["Cookie"] = cookie_header
        try:
            r = client_direct.get(target_url, params=params, headers=req_headers)
            if r.is_success and (not target_url.startswith("https://api.bilibili.com") or r.text.strip().startswith("{")):
                return r
        except Exception:
            pass
        return client_proxy.get(target_url, params=params, headers=req_headers)

    def _resolve_shortlink_safely(short_url: str) -> str:
        """Follows at most 5 shortlink hops without cookies and validates EVERY redirect target against SSRF allowlist."""
        current = short_url
        with httpx.Client(headers=base_headers, follow_redirects=False, timeout=15.0, trust_env=False) as c_direct, \
                httpx.Client(headers=base_headers, follow_redirects=False, timeout=15.0, trust_env=True) as c_proxy:
            for _ in range(5):
                if cancel_event.is_set():
                    raise InterruptedError("任务已取消")
                status_code = 0
                location = ""
                try:
                    with c_direct.stream("GET", current) as resp:
                        status_code = resp.status_code
                        location = (resp.headers.get("location") or "").strip()
                except Exception:
                    with c_proxy.stream("GET", current) as resp:
                        status_code = resp.status_code
                        location = (resp.headers.get("location") or "").strip()
                if status_code in (301, 302, 303, 307, 308) and location:
                    next_url = urljoin(current, location)
                    validated, next_plat = extract_and_validate_video_url(next_url)
                    if next_plat != "BILIBILI":
                        raise ValueError("短链重定向到非 Bilibili 域名，已拒绝")
                    current = validated
                    continue
                return current
            raise ValueError("B 站短链重定向次数过多（超过 5 次）")

    with httpx.Client(headers=base_headers, follow_redirects=False, timeout=20.0, trust_env=False) as client_direct, \
            httpx.Client(headers=base_headers, follow_redirects=False, timeout=20.0, trust_env=True) as client_proxy:
        progress_cb("正在解析 Bilibili 视频链接与分 P 信息…")
        resolved_url = url
        initial_host = (urlparse(url).hostname or "").lower().strip(".")
        if initial_host in ("b23.tv", "bili2233.cn") or initial_host.endswith((".b23.tv", ".bili2233.cn")):
            resolved_url = _resolve_shortlink_safely(url)
        if cancel_event.is_set():
            raise InterruptedError("任务已取消")

        m_bv = re.search(r"(BV[A-Za-z0-9]{10,12})", resolved_url)
        m_av = None if m_bv else re.search(r"(?<![A-Za-z0-9])[aA][vV](\d+)", resolved_url)
        if not m_bv and not m_av:
            raise ValueError("未能从 B 站链接中识别出 BV 号或 av 号")
        qs = parse_qs(urlparse(resolved_url).query)
        try:
            page_num = max(1, int((qs.get("p", ["1"])[0] or "1").strip()))
        except ValueError:
            page_num = 1

        view_query = f"bvid={m_bv.group(1)}" if m_bv else f"aid={m_av.group(1)}"
        view_resp = _bili_get(client_direct, client_proxy, f"https://api.bilibili.com/x/web-interface/view?{view_query}")
        if not view_resp.is_success or not view_resp.text.strip().startswith("{"):
            raise RuntimeError(f"B 站接口被风控或返回异常（HTTP {view_resp.status_code}）")
        view = view_resp.json()
        if view.get("code") != 0 or not view.get("data"):
            raise RuntimeError(f"B 站视频信息获取失败：{view.get('message')}")
        d = view["data"]
        bvid = str(d.get("bvid") or (m_bv.group(1) if m_bv else f"av{m_av.group(1)}"))
        pages = d.get("pages") or []
        target_p = next((p for p in pages if p.get("page") == page_num), pages[0] if pages else {})
        resolved_page = int(target_p.get("page") or page_num or 1)
        cid = target_p.get("cid") or d.get("cid")
        aid = d.get("aid")

        mixin_key = ""
        try:
            nav_resp = _bili_get(client_direct, client_proxy, "https://api.bilibili.com/x/web-interface/nav")
            nav = nav_resp.json() if (nav_resp.is_success and nav_resp.text.strip().startswith("{")) else {}
            wbi = ((nav.get("data") or {}).get("wbi_img") or {})
            img_url = str(wbi.get("img_url") or "")
            sub_url = str(wbi.get("sub_url") or "")
            raw_k = (img_url.split("/")[-1].split(".")[0] if img_url else "") + (sub_url.split("/")[-1].split(".")[0] if sub_url else "")
            mixin_key = "".join(raw_k[i] for i in MIXIN_KEY_ENC_TAB if i < len(raw_k))[:32]
        except Exception:
            mixin_key = ""

        transcript_data = None
        progress_cb("正在提取 Bilibili 字幕轨道…")
        try:
            player_resp = _bili_get(client_direct, client_proxy, "https://api.bilibili.com/x/player/wbi/v2", params=_bili_sign({"bvid": bvid, "cid": cid}, mixin_key))
            if player_resp.is_success and player_resp.text.strip().startswith("{"):
                player = player_resp.json()
                subs = ((player.get("data") or {}).get("subtitle") or {}).get("subtitles") or []
                chosen = next((s for s in subs if str(s.get("lan", "")).startswith("zh") and not str(s.get("lan", "")).startswith("ai-")), subs[0] if subs else None)
                if chosen and chosen.get("subtitle_url"):
                    surl = str(chosen["subtitle_url"]).strip()
                    if surl.startswith("//"):
                        surl = "https:" + surl
                    elif surl.startswith("http://"):
                        surl = "https://" + surl[len("http://"):]
                    sub_resp = _bili_get(client_direct, client_proxy, surl, allow_cookie=False)
                    if sub_resp.is_success and sub_resp.text.strip():
                        raw_sub = sub_resp.text
                        cues, clean_text = deduplicate_cues(parse_vtt_or_json3(raw_sub))
                        if clean_text.strip():
                            transcript_data = {
                                "languageCode": chosen.get("lan", "zh"),
                                "languageName": chosen.get("lan_doc") or chosen.get("lan", "中文"),
                                "isAutoGenerated": str(chosen.get("lan", "")).startswith("ai-") or chosen.get("ai_type") == 1,
                                "cleanText": clean_text,
                                "rawSubtitle": raw_sub,
                                "cues": cues,
                                "wordCount": count_readable_units(clean_text),
                            }
        except Exception:
            transcript_data = None

        comments_data = None
        if include_comments and not cancel_event.is_set():
            progress_cb("正在采集并精选 Bilibili 评论区…")
            try:
                rep_resp = _bili_get(
                    client_direct,
                    client_proxy,
                    "https://api.bilibili.com/x/v2/reply/wbi/main",
                    params=_bili_sign({"type": 1, "oid": aid, "mode": 3, "pagination_str": json.dumps({"offset": ""})}, mixin_key),
                )
                rep = rep_resp.json() if (rep_resp.is_success and rep_resp.text.strip().startswith("{")) else {}
                if not (rep.get("data") or {}).get("replies"):
                    legacy_resp = _bili_get(
                        client_direct,
                        client_proxy,
                        "https://api.bilibili.com/x/v2/reply",
                        params={"type": 1, "oid": aid, "sort": 2, "pn": 1, "ps": 30},
                    )
                    if legacy_resp.is_success and legacy_resp.text.strip().startswith("{"):
                        rep = legacy_resp.json()
                raw_list = []
                top_upper = ((rep.get("data") or {}).get("top") or {}).get("upper")
                if top_upper:
                    raw_list.append(_map_bili_reply(top_upper, bvid, True))
                for r in (rep.get("data") or {}).get("replies") or []:
                    main = _map_bili_reply(r, bvid, False)
                    raw_list.append(main)
                    for sub in (r.get("replies") or [])[:3]:
                        raw_list.append(_map_bili_reply(sub, bvid, False, main["commentId"], main["author"]))
                if raw_list:
                    curated = curate_comments(raw_list, 40)
                    comments_data = {
                        "platform": "BILIBILI",
                        "videoId": bvid,
                        "sourceMethod": "自部署后端 Bilibili 评论采集",
                        "statusNote": f"共采集 {len(raw_list)} 条，本地精选 {len(curated)} 条",
                        "rawFetchedCount": len(raw_list),
                        "filteredCount": len(curated),
                        "fetchedAtMs": int(time.time() * 1000),
                        "rawComments": raw_list,
                        "curatedComments": curated,
                    }
            except Exception:
                comments_data = None

        return {
            "metadata": {
                "platform": "BILIBILI",
                "videoId": bvid,
                "pageNumber": resolved_page,
                "canonicalUrl": f"https://www.bilibili.com/video/{bvid}" + (f"?p={resolved_page}" if resolved_page > 1 else ""),
                "title": d.get("title") or bvid,
                "author": (d.get("owner") or {}).get("name") or "",
                "description": d.get("desc") or "",
                "thumbnailUrl": d.get("pic") or "",
                "videoDurationMs": int(target_p.get("duration") or d.get("duration") or 0) * 1000,
            },
            "transcript": transcript_data,
            "comments": comments_data,
        }


def _map_bili_reply(r: dict[str, Any], bvid: str, is_pinned: bool, parent_id: str | None = None, parent_author: str | None = None) -> dict[str, Any]:
    return {
        "commentId": str(r.get("rpid_str") or r.get("rpid") or ""),
        "videoId": bvid,
        "author": str((r.get("member") or {}).get("uname") or "用户"),
        "text": str((r.get("content") or {}).get("message") or "").strip(),
        "likes": int(r.get("like") or 0),
        "replyCount": int(r.get("rcount") or 0),
        "parentId": parent_id,
        "parentAuthor": parent_author,
        "publishedAtSec": int(r.get("ctime") or 0),
        "isPinned": is_pinned,
    }


def _terminate_proc_group(proc: subprocess.Popen[str]) -> None:
    if proc.poll() is not None:
        return
    try:
        if os.name == "posix":
            os.killpg(os.getpgid(proc.pid), signal.SIGTERM)
        else:
            proc.terminate()
    except Exception:
        try:
            proc.terminate()
        except Exception:
            pass
    try:
        proc.wait(timeout=3)
        return
    except subprocess.TimeoutExpired:
        pass
    try:
        if os.name == "posix":
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
        else:
            proc.kill()
    except Exception:
        try:
            proc.kill()
        except Exception:
            pass
    try:
        proc.wait(timeout=5)
    except Exception:
        pass


def extract_youtube(url: str, include_comments: bool, cancel_event: threading.Event, progress_cb) -> dict[str, Any]:
    raw_timeout = os.environ.get("REQUEST_TIMEOUT_SEC", "90").strip()
    try:
        timeout_sec = max(10, int(raw_timeout)) if raw_timeout else 90
    except ValueError:
        timeout_sec = 90
    tmp_dir = Path(tempfile.mkdtemp(prefix="vt_yt_"))
    proc: subprocess.Popen[str] | None = None
    try:
        progress_cb("正在通过自部署 yt-dlp 解析 YouTube 字幕与元数据…")
        args = [
            "yt-dlp",
            "--no-simulate",
            "--skip-download",
            "--no-playlist",
            "--playlist-items",
            "1",
            "--ignore-no-formats-error",
            "--write-subs",
            "--write-auto-subs",
            "--sub-langs",
            "zh-Hans,zh-CN,zh,en",
            "--sub-format",
            "json3/vtt",
            "--dump-single-json",
            "-o",
            str(tmp_dir / "%(id)s.%(ext)s"),
        ]
        yt_api_key = os.environ.get("YOUTUBE_API_KEY", "").strip()
        if include_comments and not yt_api_key:
            args.extend([
                "--get-comments",
                "--extractor-args",
                "youtube:max_comments=50,35,3,2;comment_sort=top",
            ])
        args.extend(["--", url])

        stdout_path = tmp_dir / "yt_stdout.json"
        stderr_path = tmp_dir / "yt_stderr.log"
        deadline = time.time() + timeout_sec
        with open(stdout_path, "w", encoding="utf-8") as out_f, open(stderr_path, "w", encoding="utf-8") as err_f:
            proc = subprocess.Popen(
                args,
                stdout=out_f,
                stderr=err_f,
                text=True,
                start_new_session=(os.name == "posix"),
            )
            while proc.poll() is None:
                if cancel_event.is_set():
                    _terminate_proc_group(proc)
                    raise InterruptedError("任务已取消")
                if time.time() > deadline:
                    _terminate_proc_group(proc)
                    raise TimeoutError(f"yt-dlp 执行超过 {timeout_sec} 秒超时")
                time.sleep(0.25)

        stdout = stdout_path.read_text(encoding="utf-8", errors="ignore")
        stderr = stderr_path.read_text(encoding="utf-8", errors="ignore")
        if proc.returncode != 0 or not stdout.strip():
            last_err = (stderr.strip().splitlines() or ["未知错误"])[-1][:200]
            raise RuntimeError(f"yt-dlp 提取失败：{last_err}")

        info = json.loads(stdout)
        vid = str(info.get("id") or "")
        manual_subs = info.get("subtitles") or {}
        auto_subs = info.get("automatic_captions") or {}
        preferred_langs = ["zh-Hans", "zh-CN", "zh", "zh-Hant", "en", "en-US"]

        sub_files = sorted(tmp_dir.glob("*.json3")) + sorted(tmp_dir.glob("*.vtt"))
        transcript_data = None
        if sub_files:
            def _sub_rank(p: Path) -> tuple[int, int]:
                parts = p.name.split(".")
                lang = parts[1] if len(parts) >= 3 else ""
                is_manual = 0 if lang in manual_subs else 1
                lang_idx = preferred_langs.index(lang) if lang in preferred_langs else len(preferred_langs)
                return (is_manual, lang_idx)

            chosen_file = sorted(sub_files, key=_sub_rank)[0]
            raw_sub = chosen_file.read_text(encoding="utf-8", errors="ignore")
            cues, clean_text = deduplicate_cues(parse_vtt_or_json3(raw_sub))
            lang = chosen_file.name.split(".")[1] if len(chosen_file.name.split(".")) >= 3 else "auto"
            if clean_text.strip():
                transcript_data = {
                    "languageCode": lang,
                    "languageName": lang,
                    "isAutoGenerated": lang not in manual_subs and lang in auto_subs,
                    "cleanText": clean_text,
                    "rawSubtitle": raw_sub,
                    "cues": cues,
                    "wordCount": count_readable_units(clean_text),
                }

        if transcript_data is None and (manual_subs or auto_subs):
            fallback_deadline = min(deadline + 30.0, time.time() + 30.0)
            with httpx.Client(timeout=12.0, follow_redirects=True) as client:
                for is_auto, pool in ((False, manual_subs), (True, auto_subs)):
                    # Cap candidate languages to preferred langs + at most 2 native/other tracks (never scan 150+ auto-translated tracks)
                    non_pref = [k for k in pool.keys() if k not in preferred_langs and (not is_auto or k.endswith("-orig"))]
                    if not non_pref:
                        non_pref = [k for k in pool.keys() if k not in preferred_langs]
                    ordered = [k for k in preferred_langs if k in pool] + non_pref[:2]
                    for lang in ordered:
                        if cancel_event.is_set():
                            raise InterruptedError("任务已取消")
                        if time.time() > fallback_deadline:
                            break
                        tracks = pool.get(lang) or []
                        chosen_track = next((t for t in tracks if t.get("ext") == "json3" and t.get("url")), None) or \
                                       next((t for t in tracks if t.get("ext") == "vtt" and t.get("url")), None)
                        if not chosen_track:
                            continue
                        try:
                            r = client.get(chosen_track["url"])
                            if r.is_success and r.text.strip():
                                cues, clean_text = deduplicate_cues(parse_vtt_or_json3(r.text))
                                if clean_text.strip():
                                    transcript_data = {
                                        "languageCode": lang,
                                        "languageName": chosen_track.get("name") or lang,
                                        "isAutoGenerated": is_auto,
                                        "cleanText": clean_text,
                                        "rawSubtitle": r.text,
                                        "cues": cues,
                                        "wordCount": count_readable_units(clean_text),
                                    }
                                    break
                        except Exception:
                            continue
                    if transcript_data is not None or time.time() > fallback_deadline:
                        break

        comments_data = None
        if include_comments and not cancel_event.is_set():
            raw_list: list[dict[str, Any]] = []
            source_method = "yt-dlp 热门评论采样"
            if yt_api_key and vid:
                progress_cb("正在通过 YouTube Data API v3 采样评论…")
                try:
                    with httpx.Client(timeout=20.0) as client:
                        r = client.get(
                            "https://www.googleapis.com/youtube/v3/commentThreads",
                            params={"part": "snippet,replies", "videoId": vid, "maxResults": 60, "order": "relevance", "textFormat": "plainText", "key": yt_api_key},
                        )
                        if r.is_success:
                            source_method = "YouTube Data API v3"
                            for it in (r.json().get("items") or []):
                                top = ((it.get("snippet") or {}).get("topLevelComment") or {}).get("snippet") or {}
                                main = {
                                    "commentId": str(it.get("id") or ""),
                                    "videoId": vid,
                                    "author": str(top.get("authorDisplayName") or "User"),
                                    "text": str(top.get("textOriginal") or "").strip(),
                                    "likes": int(top.get("likeCount") or 0),
                                    "replyCount": int((it.get("snippet") or {}).get("totalReplyCount") or 0),
                                }
                                raw_list.append(main)
                except Exception:
                    raw_list = []
            if not raw_list and isinstance(info.get("comments"), list):
                for c in info["comments"]:
                    raw_list.append({
                        "commentId": str(c.get("id") or ""),
                        "videoId": vid,
                        "author": str(c.get("author") or "User"),
                        "text": str(c.get("text") or "").strip(),
                        "likes": int(c.get("like_count") or 0),
                        "replyCount": 0,
                        "parentId": None if c.get("parent") == "root" else c.get("parent"),
                        "isPinned": bool(c.get("is_pinned")),
                        "isAuthor": bool(c.get("author_is_uploader")),
                    })
            if raw_list:
                curated = curate_comments(raw_list, 40)
                comments_data = {
                    "platform": "YOUTUBE",
                    "videoId": vid,
                    "sourceMethod": source_method,
                    "statusNote": f"共采集 {len(raw_list)} 条，本地精选 {len(curated)} 条",
                    "rawFetchedCount": len(raw_list),
                    "filteredCount": len(curated),
                    "fetchedAtMs": int(time.time() * 1000),
                    "rawComments": raw_list,
                    "curatedComments": curated,
                }

        return {
            "metadata": {
                "platform": "YOUTUBE",
                "videoId": vid,
                "pageNumber": 1,
                "canonicalUrl": f"https://www.youtube.com/watch?v={vid}",
                "title": info.get("title") or vid,
                "author": info.get("uploader") or "",
                "description": (info.get("description") or "")[:600],
                "thumbnailUrl": info.get("thumbnail") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg",
                "videoDurationMs": int(info.get("duration") or 0) * 1000,
            },
            "transcript": transcript_data,
            "comments": comments_data,
        }
    finally:
        if proc is not None and proc.poll() is None:
            _terminate_proc_group(proc)
        shutil.rmtree(tmp_dir, ignore_errors=True)
