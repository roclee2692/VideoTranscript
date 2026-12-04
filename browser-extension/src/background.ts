/**
 * VideoTranscript Background Worker / Script (Chrome, Edge & Firefox MV3).
 * - Local zero-backend YouTube caption extraction via InnerTube ANDROID_VR / TV_SIMPLY cascade
 *   (adapted from `yt-transcript`, MIT License, commit c9e5e48).
 * - Local zero-backend Bilibili subtitle & hot/pinned comment extraction via WBI signing
 *   (adapted from `BiliTools`, GPL-3.0 & `CommentMiner`, author-authorized GPL-3.0).
 * - Optional YouTube Data API v3 comment extraction + optional self-hosted backend bridge.
 * - Explicit host-permission / CORS failure reporting; never fabricates data.
 */
import {
  countReadableUnits,
  curateComments,
  deduplicateAndCleanCues,
  parseRawSubtitle,
} from "../../packages/shared-core/src/cleaner.ts";
import type { CommentCollection, TranscriptData, VideoComment, VideoMetadata } from "../../packages/shared-core/src/types.ts";

const extApi: typeof chrome =
  typeof (globalThis as { browser?: typeof chrome }).browser !== "undefined"
    ? (globalThis as unknown as { browser: typeof chrome }).browser
    : chrome;

// ── Minimal pure-JS MD5 for Bilibili WBI signing (WebCrypto lacks MD5) ───────
function md5Hex(input: string): string {
  const bytes = new TextEncoder().encode(input);
  const s = [
    7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
    5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
    4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
    6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
  ];
  const K = Array.from({ length: 64 }, (_, i) => Math.floor(Math.abs(Math.sin(i + 1)) * 0x100000000) >>> 0);
  const bitLen = bytes.length * 8;
  const padLen = (((bytes.length + 8) >> 6) + 1) << 6;
  const buf = new Uint8Array(padLen);
  buf.set(bytes);
  buf[bytes.length] = 0x80;
  const dv = new DataView(buf.buffer);
  dv.setUint32(padLen - 8, bitLen >>> 0, true);
  dv.setUint32(padLen - 4, Math.floor(bitLen / 0x100000000) >>> 0, true);

  let a0 = 0x67452301;
  let b0 = 0xefcdab89;
  let c0 = 0x98badcfe;
  let d0 = 0x10325476;

  for (let offset = 0; offset < padLen; offset += 64) {
    const M = new Uint32Array(16);
    for (let j = 0; j < 16; j++) M[j] = dv.getUint32(offset + j * 4, true);
    let A = a0, B = b0, C = c0, D = d0;
    for (let i = 0; i < 64; i++) {
      let F = 0, g = 0;
      if (i < 16) { F = (B & C) | (~B & D); g = i; }
      else if (i < 32) { F = (D & B) | (~D & C); g = (5 * i + 1) % 16; }
      else if (i < 48) { F = B ^ C ^ D; g = (3 * i + 5) % 16; }
      else { F = C ^ (B | ~D); g = (7 * i) % 16; }
      const sum = (A + F + K[i] + M[g]) >>> 0;
      A = D;
      D = C;
      C = B;
      B = (B + ((sum << s[i]) | (sum >>> (32 - s[i])))) >>> 0;
    }
    a0 = (a0 + A) >>> 0;
    b0 = (b0 + B) >>> 0;
    c0 = (c0 + C) >>> 0;
    d0 = (d0 + D) >>> 0;
  }

  const out = new Uint8Array(16);
  const outDv = new DataView(out.buffer);
  outDv.setUint32(0, a0, true);
  outDv.setUint32(4, b0, true);
  outDv.setUint32(8, c0, true);
  outDv.setUint32(12, d0, true);
  return Array.from(out, (b) => b.toString(16).padStart(2, "0")).join("");
}

const MIXIN_KEY_ENC_TAB = [
  46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49,
  33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40,
  61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11,
  36, 20, 34, 44, 52,
];

async function getBiliMixinKey(): Promise<string> {
  const resp = await fetch("https://api.bilibili.com/x/web-interface/nav", { credentials: "include" });
  const text = await resp.text();
  if (!resp.ok || !text.trim().startsWith("{")) {
    return "";
  }
  const data = JSON.parse(text);
  const imgUrl: string = data?.data?.wbi_img?.img_url ?? "";
  const subUrl: string = data?.data?.wbi_img?.sub_url ?? "";
  const imgKey = imgUrl.split("/").pop()?.split(".")[0] ?? "";
  const subKey = subUrl.split("/").pop()?.split(".")[0] ?? "";
  const raw = imgKey + subKey;
  return MIXIN_KEY_ENC_TAB.map((i) => raw[i] ?? "").join("").slice(0, 32);
}

function signBiliParams(params: Record<string, string | number>, mixinKey: string): string {
  const wts = Math.floor(Date.now() / 1000);
  const all: Record<string, string> = {};
  for (const [k, v] of Object.entries({ ...params, wts })) {
    all[k] = String(v).replace(/[!'()*]/g, "");
  }
  const query = Object.keys(all)
    .sort()
    .map((k) => `${encodeURIComponent(k)}=${encodeURIComponent(all[k])}`)
    .join("&");
  const wRid = md5Hex(query + mixinKey);
  return `${query}&w_rid=${wRid}`;
}

async function extractBilibili(videoId: string, pageNumber: number): Promise<{
  metadata: VideoMetadata;
  transcript?: TranscriptData;
  comments?: CommentCollection;
  warnings: string[];
}> {
  const warnings: string[] = [];
  const avMatch = videoId.match(/^av(\d+)$/i);
  const viewQuery = avMatch ? `aid=${encodeURIComponent(avMatch[1])}` : `bvid=${encodeURIComponent(videoId)}`;
  const viewResp = await fetch(`https://api.bilibili.com/x/web-interface/view?${viewQuery}`, {
    credentials: "include",
  });
  if (!viewResp.ok) throw new Error(`Bilibili 接口返回 HTTP ${viewResp.status}（请检查扩展主机权限）`);
  const viewJson = await viewResp.json();
  if (viewJson.code !== 0 || !viewJson.data) {
    throw new Error(`Bilibili 视频信息获取失败：${viewJson.message ?? viewJson.code}`);
  }
  const d = viewJson.data;
  const canonicalBvid = String(d.bvid || videoId);
  const pages: Array<{ page: number; cid: number; duration?: number }> = d.pages ?? [];
  const targetPage = pages.find((p) => p.page === pageNumber) ?? pages[0];
  const resolvedPage = targetPage?.page ?? Math.max(1, pageNumber || 1);
  const cid = targetPage?.cid ?? d.cid;
  const aid = d.aid;

  const metadata: VideoMetadata = {
    platform: "BILIBILI",
    videoId: canonicalBvid,
    pageNumber: resolvedPage,
    canonicalUrl:
      resolvedPage > 1
        ? `https://www.bilibili.com/video/${canonicalBvid}?p=${resolvedPage}`
        : `https://www.bilibili.com/video/${canonicalBvid}`,
    title: String(d.title ?? canonicalBvid),
    author: String(d.owner?.name ?? ""),
    description: String(d.desc ?? ""),
    thumbnailUrl: String(d.pic ?? ""),
    videoDurationMs: Number(targetPage?.duration ?? d.duration ?? 0) * 1000,
  };

  let transcript: TranscriptData | undefined;
  let comments: CommentCollection | undefined;

  const mixinKey = await getBiliMixinKey();

  // 1. Subtitles via WBI player/v2
  try {
    const qs = signBiliParams({ bvid: canonicalBvid, cid }, mixinKey);
    const playerResp = await fetch(`https://api.bilibili.com/x/player/wbi/v2?${qs}`, { credentials: "include" });
    if (!playerResp.ok) {
      warnings.push(`B 站字幕接口返回 HTTP ${playerResp.status}（可能触发风控或需登录）。`);
    } else {
      const playerJson = await playerResp.json();
      if (playerJson?.code !== 0) {
        warnings.push(`B 站字幕接口返回异常：${playerJson?.message ?? playerJson?.code}`);
      } else {
        const subs: Array<{ lan: string; lan_doc: string; subtitle_url: string; ai_type?: number }> =
          playerJson?.data?.subtitle?.subtitles ?? [];
        const chosen = subs.find((s) => s.lan.startsWith("zh") && !s.lan.startsWith("ai-")) ?? subs[0];
        if (chosen?.subtitle_url) {
          let subUrl = chosen.subtitle_url.trim();
          if (subUrl.startsWith("//")) subUrl = `https:${subUrl}`;
          else if (subUrl.startsWith("http://")) subUrl = `https://${subUrl.slice("http://".length)}`;
          const subResp = await fetch(subUrl);
          if (!subResp.ok) {
            warnings.push(`B 站字幕文件下载失败（HTTP ${subResp.status}）。`);
          } else {
            const subText = await subResp.text();
            const parsed = parseRawSubtitle(subText);
            const { cues, cleanText } = deduplicateAndCleanCues(parsed);
            if (cleanText.trim()) {
              transcript = {
                languageCode: chosen.lan,
                languageName: chosen.lan_doc || chosen.lan,
                isAutoGenerated: chosen.lan.startsWith("ai-") || chosen.ai_type === 1,
                cleanText,
                rawSubtitle: subText,
                cues,
                wordCount: countReadableUnits(cleanText),
              };
            } else {
              warnings.push("B 站字幕文件内容为空或格式无法解析。");
            }
          }
        } else {
          warnings.push("该 B 站视频未返回公开字幕轨道（若视频有 AI 字幕，请先在当前浏览器登录 B 站后再试）。");
        }
      }
    }
  } catch (e) {
    warnings.push(`B 站字幕提取异常：${(e as Error).message}`);
  }

  // 2. Comments via WBI reply/main (hot + pinned)
  try {
    const qs = signBiliParams({ type: 1, oid: aid, mode: 3, pagination_str: JSON.stringify({ offset: "" }) }, mixinKey);
    const repResp = await fetch(`https://api.bilibili.com/x/v2/reply/wbi/main?${qs}`, { credentials: "include" });
    if (!repResp.ok) {
      warnings.push(`B 站评论接口返回 HTTP ${repResp.status}（不影响字幕，保留旧评论缓存）。`);
    } else {
      const repJson = await repResp.json();
      if (repJson?.code !== 0) {
        warnings.push(`B 站评论采集受限（code=${repJson?.code}：${repJson?.message ?? "未知错误"}），不影响字幕。`);
      } else {
        const rawList: VideoComment[] = [];
        const mapReply = (r: any, isPinned = false, parentId?: string, parentAuthor?: string): VideoComment => ({
          commentId: String(r.rpid_str ?? r.rpid ?? ""),
          videoId: canonicalBvid,
          author: String(r.member?.uname ?? "用户"),
          text: String(r.content?.message ?? "").trim(),
          likes: Number(r.like ?? 0),
          replyCount: Number(r.rcount ?? 0),
          parentId,
          parentAuthor,
          publishedAtSec: Number(r.ctime ?? 0),
          isPinned,
          isAuthor: Boolean(r.member?.mid && d.owner?.mid && String(r.member.mid) === String(d.owner.mid)),
        });
        if (repJson?.data?.top?.upper) {
          rawList.push(mapReply(repJson.data.top.upper, true));
        }
        for (const r of repJson?.data?.replies ?? []) {
          const main = mapReply(r, false);
          rawList.push(main);
          for (const sub of (r.replies ?? []).slice(0, 3)) {
            rawList.push(mapReply(sub, false, main.commentId, main.author));
          }
        }
        if (rawList.length > 0) {
          const curated = curateComments(rawList, 40);
          comments = {
            platform: "BILIBILI",
            videoId: canonicalBvid,
            sourceMethod: "浏览器本地 Bilibili WBI 评论采集（免后端）",
            statusNote: `共采集 ${rawList.length} 条，本地规则精选 ${curated.length} 条`,
            rawFetchedCount: rawList.length,
            filteredCount: curated.length,
            fetchedAtMs: Date.now(),
            rawComments: rawList,
            curatedComments: curated,
          };
        }
      }
    }
  } catch (e) {
    warnings.push(`B 站评论采集失败（不影响字幕）：${(e as Error).message}`);
  }

  return { metadata, transcript, comments, warnings };
}

async function fetchWithTimeout(url: string, init: RequestInit, timeoutMs = 25_000): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function extractViaSelfHostedBackend(
  videoUrl: string,
  backendUrl: string,
  backendToken?: string,
): Promise<{ metadata?: VideoMetadata; transcript?: TranscriptData; comments?: CommentCollection; error?: string }> {
  const base = backendUrl.trim().replace(/\/+$/, "");
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (backendToken?.trim()) headers.Authorization = `Bearer ${backendToken.trim()}`;

  const createResp = await fetchWithTimeout(`${base}/api/extract`, {
    method: "POST",
    headers,
    body: JSON.stringify({ url: videoUrl, include_comments: true }),
  });
  if (!createResp.ok) {
    const errText = await createResp.text().catch(() => "");
    return { error: `HTTP ${createResp.status}${errText ? `: ${errText.slice(0, 120)}` : ""}` };
  }
  const created = await createResp.json().catch(() => null);
  if (!created || typeof created !== "object") {
    return { error: "自部署后端返回非 JSON 响应" };
  }
  const taskId: string | undefined = created?.task_id;
  if (!taskId) {
    return { metadata: created?.metadata, transcript: created?.transcript, comments: created?.comments };
  }

  // Poll asynchronous task endpoint GET /api/tasks/{task_id} up to 90s
  const deadline = Date.now() + 90_000;
  while (Date.now() < deadline) {
    await new Promise((r) => setTimeout(r, 1500));
    const stResp = await fetchWithTimeout(`${base}/api/tasks/${encodeURIComponent(taskId)}`, { headers });
    if (!stResp.ok) return { error: `轮询后端任务失败：HTTP ${stResp.status}` };
    const st = await stResp.json().catch(() => null);
    if (!st) return { error: "自部署后端轮询响应解析失败" };
    if (st?.status === "done" && st?.result) {
      return {
        metadata: st.result.metadata,
        transcript: st.result.transcript,
        comments: st.result.comments,
      };
    }
    if (st?.status === "failed" || st?.status === "cancelled") {
      return { error: st?.error || (st.status === "cancelled" ? "后端任务已取消" : "后端提取失败") };
    }
  }
  return { error: "等待自部署后端提取超时（超过 90 秒）" };
}

async function extractYouTube(
  videoId: string,
  youtubeApiKey?: string,
  backendUrl?: string,
  backendToken?: string,
): Promise<{
  metadata: VideoMetadata;
  transcript?: TranscriptData;
  comments?: CommentCollection;
  warnings: string[];
}> {
  const warnings: string[] = [];
  let title = videoId;
  let author = "";
  let description = "";
  let durationMs = 0;
  let transcript: TranscriptData | undefined;
  let comments: CommentCollection | undefined;

  // 1. Local zero-backend YouTube caption extraction via InnerTube cascade (adapted from MIT `yt-transcript`)
  const clients = [
    {
      clientName: "ANDROID_VR",
      clientVersion: "1.62.27",
      androidSdkVersion: 32,
      deviceMake: "Oculus",
      deviceModel: "Quest 3",
      osName: "Android",
      osVersion: "12L",
      hl: "zh-CN",
    },
    {
      clientName: "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
      clientVersion: "2.0",
      hl: "zh-CN",
    },
    {
      clientName: "WEB_EMBEDDED_PLAYER",
      clientVersion: "1.20260330.00.00",
      hl: "zh-CN",
    },
  ];

  for (const client of clients) {
    try {
      const resp = await fetch("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          videoId,
          context: { client, thirdParty: { embedUrl: "https://www.youtube.com" } },
        }),
      });
      if (!resp.ok) continue;
      const data = await resp.json();
      const vd = data?.videoDetails;
      if (vd?.title) title = String(vd.title);
      if (vd?.author) author = String(vd.author);
      if (vd?.shortDescription) description = String(vd.shortDescription);
      if (vd?.lengthSeconds) durationMs = Number(vd.lengthSeconds) * 1000;

      const tracks: Array<{
        baseUrl?: string;
        languageCode: string;
        name?: { simpleText?: string; runs?: Array<{ text?: string }> };
        kind?: string;
      }> = data?.captions?.playerCaptionsTracklistRenderer?.captionTracks ?? [];
      if (tracks.length > 0) {
        const chosen =
          tracks.find((t) => t.languageCode.startsWith("zh") && t.kind !== "asr") ??
          tracks.find((t) => t.languageCode.startsWith("en") && t.kind !== "asr") ??
          tracks.find((t) => t.languageCode.startsWith("zh")) ??
          tracks[0];
        if (!chosen?.baseUrl) continue;
        const normalizedSubUrl = new URL(chosen.baseUrl, "https://www.youtube.com");
        normalizedSubUrl.searchParams.set("fmt", "json3");
        const subResp = await fetch(normalizedSubUrl.toString());
        if (!subResp.ok) continue;
        const subRaw = await subResp.text();
        if (subRaw.trim() && !/^<!doctype\s+html\b|^<html\b/i.test(subRaw.trim())) {
          const parsed = parseRawSubtitle(subRaw);
          const { cues, cleanText } = deduplicateAndCleanCues(parsed);
          const trackName =
            chosen.name?.simpleText ||
            chosen.name?.runs?.map((r) => r.text ?? "").join("").trim() ||
            chosen.languageCode;
          if (cleanText.trim()) {
            transcript = {
              languageCode: chosen.languageCode,
              languageName: trackName,
              isAutoGenerated: chosen.kind === "asr",
              cleanText,
              rawSubtitle: subRaw,
              cues,
              wordCount: countReadableUnits(cleanText),
            };
            break;
          }
        }
      }
    } catch {
      // try next client
    }
  }

  // 2. Comments via official YouTube Data API v3 when key is configured
  if (youtubeApiKey?.trim()) {
    try {
      const u = new URL("https://www.googleapis.com/youtube/v3/commentThreads");
      u.searchParams.set("part", "snippet,replies");
      u.searchParams.set("videoId", videoId);
      u.searchParams.set("maxResults", "60");
      u.searchParams.set("order", "relevance");
      u.searchParams.set("textFormat", "plainText");
      u.searchParams.set("key", youtubeApiKey.trim());
      const cResp = await fetch(u.toString());
      if (!cResp.ok) {
        warnings.push(`YouTube Data API v3 返回 HTTP ${cResp.status}（请检查 Key 是否有效及已启用 Data API v3）`);
      } else {
        const cJson = await cResp.json();
        const rawList: VideoComment[] = [];
        for (const it of cJson?.items ?? []) {
          const top = it?.snippet?.topLevelComment?.snippet;
          if (!top) continue;
          const main: VideoComment = {
            commentId: String(it.id ?? ""),
            videoId,
            author: String(top.authorDisplayName ?? "User"),
            text: String(top.textOriginal ?? "").trim(),
            likes: Number(top.likeCount ?? 0),
            replyCount: Number(it?.snippet?.totalReplyCount ?? 0),
          };
          rawList.push(main);
          for (const rel of (it?.replies?.comments ?? []).slice(0, 3)) {
            const rs = rel?.snippet;
            if (!rs) continue;
            rawList.push({
              commentId: String(rel.id ?? ""),
              videoId,
              author: String(rs.authorDisplayName ?? "User"),
              text: String(rs.textOriginal ?? "").trim(),
              likes: Number(rs.likeCount ?? 0),
              replyCount: 0,
              parentId: main.commentId,
              parentAuthor: main.author,
            });
          }
        }
        const curated = curateComments(rawList, 40);
        comments = {
          platform: "YOUTUBE",
          videoId,
          sourceMethod: "YouTube Data API v3（浏览器本地）",
          statusNote: `共采集 ${rawList.length} 条，本地规则精选 ${curated.length} 条`,
          rawFetchedCount: rawList.length,
          filteredCount: curated.length,
          fetchedAtMs: Date.now(),
          rawComments: rawList,
          curatedComments: curated,
        };
      }
    } catch (e) {
      warnings.push(`YouTube 评论请求失败：${(e as Error).message}`);
    }
  }

  // 3. Optional self-hosted backend fallback whenever subtitle OR comments are still missing
  if (backendUrl?.trim() && (!transcript || !comments)) {
    try {
      const bRes = await extractViaSelfHostedBackend(
        `https://www.youtube.com/watch?v=${videoId}`,
        backendUrl,
        backendToken,
      );
      if (bRes.error) {
        warnings.push(`自部署后端提取失败（${backendUrl}）：${bRes.error}`);
      } else {
        if (!transcript && bRes.transcript) transcript = bRes.transcript;
        if (!comments && bRes.comments) comments = bRes.comments;
        if (bRes.metadata?.title) title = bRes.metadata.title;
        if (!author && bRes.metadata?.author) author = bRes.metadata.author;
        if (!durationMs && bRes.metadata?.videoDurationMs) durationMs = bRes.metadata.videoDurationMs;
      }
    } catch (e) {
      warnings.push(`自部署后端连接失败（${backendUrl}）：${(e as Error).message}`);
    }
  } else if (!youtubeApiKey?.trim() && !backendUrl?.trim()) {
    warnings.push("YouTube 评论在无后端模式下需要填写免费 YouTube Data API v3 Key，或在设置中连接自部署后端；字幕已尝试本地直取。");
  }

  if (!transcript) {
    warnings.push("未能通过无后端 InnerTube 获取 YouTube 字幕（视频可能无字幕或触发地区/风控限制，可连接可选自部署后端）。");
  }

  return {
    metadata: {
      platform: "YOUTUBE",
      videoId,
      pageNumber: 1,
      canonicalUrl: `https://www.youtube.com/watch?v=${videoId}`,
      title,
      author,
      description,
      thumbnailUrl: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
      videoDurationMs: durationMs,
    },
    transcript,
    comments,
    warnings,
  };
}

extApi.runtime.onMessage.addListener((message, _sender, sendResponse) => {
  if (message?.action === "extractVideo") {
    const { platform, videoId, pageNumber, youtubeApiKey, backendUrl, backendToken } = message;
    const runner =
      platform === "BILIBILI"
        ? extractBilibili(videoId, pageNumber || 1)
        : extractYouTube(videoId, youtubeApiKey, backendUrl, backendToken);
    runner
      .then((res) => sendResponse({ ok: true, data: res }))
      .catch((err) => sendResponse({ ok: false, error: (err as Error).message || String(err) }));
    return true;
  }
  return false;
});
