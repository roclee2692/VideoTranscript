/*
 * Subtitle cleaning & comment prefilter/curation logic.
 * Comment prefiltering & curation rules adapted from CommentMiner `stage0_prefilter.py`
 * (https://github.com/roclee2692/comment-miner, author-authorized GPL-3.0 reuse).
 */
import type { TranscriptSegment, VideoComment } from "./types.ts";

export function isCjkChar(ch: string): boolean {
  const code = ch.charCodeAt(0);
  return (
    (code >= 0x4e00 && code <= 0x9fff) ||
    (code >= 0x3400 && code <= 0x4dbf) ||
    (code >= 0x3040 && code <= 0x30ff) ||
    (code >= 0xac00 && code <= 0xd7af)
  );
}

export function countReadableUnits(text: string): number {
  let cjk = 0;
  let inWord = false;
  let asciiWords = 0;
  for (const ch of text) {
    if (isCjkChar(ch)) {
      cjk++;
      inWord = false;
    } else if (/[A-Za-z0-9]/.test(ch)) {
      if (!inWord) {
        asciiWords++;
        inWord = true;
      }
    } else {
      inWord = false;
    }
  }
  return cjk + asciiWords;
}

export function formatClock(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  if (h > 0) {
    return `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  }
  return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
}

function parseTimestampMs(raw: string): number {
  const clean = raw.trim().replace(",", ".");
  const parts = clean.split(":").map(Number);
  if (parts.some((n) => Number.isNaN(n))) return 0;
  if (parts.length === 3) return Math.round((parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000);
  if (parts.length === 2) return Math.round((parts[0] * 60 + parts[1]) * 1000);
  return 0;
}

export function parseRawSubtitle(raw: string): TranscriptSegment[] {
  const trimmed = raw.trim();
  if (!trimmed) return [];

  // 1. JSON (Bilibili body[] or YouTube json3 events[])
  if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
    try {
      const parsed = JSON.parse(trimmed);
      if (Array.isArray(parsed?.body)) {
        return parsed.body
          .map((item: { from?: number; to?: number; content?: string }) => ({
            startMs: Math.round((item.from ?? 0) * 1000),
            endMs: Math.round((item.to ?? item.from ?? 0) * 1000),
            text: String(item.content ?? "").trim(),
          }))
          .filter((c: TranscriptSegment) => c.text.length > 0);
      }
      if (Array.isArray(parsed?.events)) {
        const out: TranscriptSegment[] = [];
        for (const ev of parsed.events) {
          if (!Array.isArray(ev?.segs)) continue;
          const text = ev.segs.map((s: { utf8?: string }) => s.utf8 ?? "").join("").replace(/\s+/g, " ").trim();
          if (!text) continue;
          const startMs = Number(ev.tStartMs ?? 0);
          const durMs = Number(ev.dDurationMs ?? 2000);
          out.push({ startMs, endMs: startMs + durMs, text });
        }
        return out;
      }
    } catch {
      // fall through
    }
  }

  // 2. YouTube XML timedtext (<text start="..." dur="..."> or srv3 <p t="..." d="...">)
  if (trimmed.startsWith("<")) {
    // Reject HTML error documents (e.g. HTTP 403/429 error pages) so they never become fake transcripts
    if (/^<!doctype\s+html\b|^<html\b/i.test(trimmed)) {
      return [];
    }
    const cues: TranscriptSegment[] = [];
    const textTagRe = /<text(?=\s)(?![^>]*\/>)([^>]*)>([\s\S]*?)<\/text>/gi;
    let m: RegExpExecArray | null;
    while ((m = textTagRe.exec(trimmed)) !== null) {
      const attrs = m[1];
      const startMatch = attrs.match(/\bstart="([^"]+)"/i);
      if (!startMatch) continue;
      const startSec = parseFloat(startMatch[1]);
      if (!Number.isFinite(startSec)) continue;
      const durMatch = attrs.match(/\bdur="([^"]+)"/i);
      const parsedDur = durMatch ? parseFloat(durMatch[1]) : NaN;
      const durSec = Number.isFinite(parsedDur) && parsedDur > 0 ? parsedDur : 2;
      const startMs = Math.max(0, Math.round(startSec * 1000));
      const durMs = Math.round(durSec * 1000);
      const text = decodeHtmlEntities(m[2].replace(/<[^>]+>/g, "")).replace(/\s+/g, " ").trim();
      if (text) cues.push({ startMs, endMs: startMs + durMs, text });
    }
    if (cues.length > 0) return cues;

    const pTagRe = /<p(?=\s)(?![^>]*\/>)([^>]*)>([\s\S]*?)<\/p>/gi;
    while ((m = pTagRe.exec(trimmed)) !== null) {
      const attrs = m[1];
      const tMatch = attrs.match(/\bt="(\d+)"/i);
      if (!tMatch) continue;
      const startMs = Number(tMatch[1]);
      if (!Number.isFinite(startMs)) continue;
      const dMatch = attrs.match(/\bd="(\d+)"/i);
      const parsedD = dMatch ? Number(dMatch[1]) : NaN;
      const durMs = Number.isFinite(parsedD) && parsedD > 0 ? parsedD : 2000;
      const text = decodeHtmlEntities(m[2].replace(/<[^>]+>/g, "")).replace(/\s+/g, " ").trim();
      if (text) cues.push({ startMs, endMs: startMs + durMs, text });
    }
    if (cues.length > 0) return cues;
  }

  // 3. SRT / VTT
  const vttTimeRe = /^\s*((?:\d+:)?\d{1,2}:\d{2}(?:[.,]\d{1,3})?)\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}(?:[.,]\d{1,3})?)(?:\s|$)/;
  if (trimmed.includes("-->")) {
    const blocks = trimmed.replace(/\r\n?/g, "\n").split(/\n[ \t]*\n+/);
    const cues: TranscriptSegment[] = [];
    for (const block of blocks) {
      const lines = block.split("\n").map((l) => l.trim()).filter(Boolean);
      if (lines.length === 0) continue;
      const head = lines[0].toUpperCase();
      if (head.startsWith("NOTE") || head.startsWith("STYLE") || head.startsWith("REGION")) continue;
      let match: RegExpMatchArray | null = null;
      let timeIdx = -1;
      for (let i = 0; i < lines.length; i++) {
        const candidate = lines[i].match(vttTimeRe);
        if (candidate) {
          match = candidate;
          timeIdx = i;
          break;
        }
      }
      if (!match || timeIdx < 0) continue;
      const text = decodeHtmlEntities(
        lines
          .slice(timeIdx + 1)
          .join(" ")
          .replace(/<[^>]+>/g, ""),
      )
        .replace(/\s+/g, " ")
        .trim();
      if (!text) continue;
      cues.push({
        startMs: parseTimestampMs(match[1]),
        endMs: parseTimestampMs(match[2]),
        text,
      });
    }
    if (cues.length > 0) return cues;
  }

  // 4. Plain text fallback (split by paragraphs)
  return trimmed
    .replace(/\r\n?/g, "\n")
    .split(/\n+/)
    .map((line, i) => ({ startMs: i * 3000, endMs: (i + 1) * 3000, text: line.trim() }))
    .filter((c) => c.text.length > 0);
}

function isWordBoundary(a: string | undefined, b: string | undefined): boolean {
  if (!a || !b) return true;
  if (isCjkChar(a) || isCjkChar(b)) return true;
  return !/[A-Za-z0-9]/.test(a) || !/[A-Za-z0-9]/.test(b);
}

export function deduplicateAndCleanCues(rawCues: TranscriptSegment[]): {
  cues: TranscriptSegment[];
  cleanText: string;
} {
  const deduped: TranscriptSegment[] = [];
  for (const cue of rawCues) {
    const text = cue.text.replace(/\u00a0/g, " ").replace(/\s+/g, " ").trim();
    if (!text) continue;
    const prev = deduped[deduped.length - 1];
    if (!prev) {
      deduped.push({ ...cue, text });
      continue;
    }
    const textLower = text.toLowerCase();
    const prevLower = prev.text.toLowerCase();
    if (textLower === prevLower) {
      prev.endMs = Math.max(prev.endMs, cue.endMs);
      continue;
    }
    if (
      textLower.startsWith(prevLower) &&
      isWordBoundary(prev.text[prev.text.length - 1], text[prev.text.length]) &&
      cue.startMs - prev.startMs <= 8000
    ) {
      prev.text = text;
      prev.endMs = Math.max(prev.endMs, cue.endMs);
      continue;
    }
    if (
      prevLower.endsWith(textLower) &&
      isWordBoundary(prev.text[prev.text.length - text.length - 1], text[0]) &&
      cue.startMs - prev.startMs <= 8000
    ) {
      continue;
    }
    deduped.push({ ...cue, text });
  }

  const paragraphs: string[] = [];
  let buf = "";
  let prevEnd = deduped[0]?.startMs ?? 0;
  for (const cue of deduped) {
    const gap = cue.startMs - prevEnd;
    if (buf && (gap >= 3000 || (/[。！？.!?]$/.test(buf) && buf.length >= 180))) {
      paragraphs.push(buf.trim());
      buf = "";
    }
    if (!buf) {
      buf = cue.text;
    } else {
      const last = buf[buf.length - 1];
      const first = cue.text[0];
      const needSpace = !isCjkChar(last) && !isCjkChar(first) && !/\s/.test(last) && !/[,.!?;:)\]}]/.test(first);
      buf += (needSpace ? " " : "") + cue.text;
    }
    prevEnd = Math.max(prevEnd, cue.endMs);
  }
  if (buf.trim()) paragraphs.push(buf.trim());
  return { cues: deduped, cleanText: paragraphs.join("\n\n") };
}

function decodeHtmlEntities(str: string): string {
  return str.replace(/&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);/g, (full, ent: string) => {
    switch (ent) {
      case "amp":
        return "&";
      case "lt":
        return "<";
      case "gt":
        return ">";
      case "quot":
        return '"';
      case "apos":
        return "'";
      case "nbsp":
        return " ";
      default: {
        const codePoint = ent.startsWith("#x") || ent.startsWith("#X")
          ? parseInt(ent.slice(2), 16)
          : parseInt(ent.slice(1), 10);
        if (Number.isFinite(codePoint) && codePoint > 0 && codePoint <= 0x10ffff) {
          return String.fromCodePoint(codePoint);
        }
        return full;
      }
    }
  });
}

const AD_PATTERNS = [/加微信|加v|加V|免费领|领资料|点击主页|私信领取|vx[:：]/i, /telegram\.me|t\.me\/|whatsapp/i];
const SPAM_ONLY = /^[\s\p{P}\p{S}\d]+$/u;
const FACT_SIGNALS = /其实|错了|不对|不准确|纠正|实测|亲测|成本|收费|割韭菜|开源|代码|论文|出处|数据|对比|反例|actually|wrong|cost|paid|pricing|correction|benchmark/i;
const TIME_SIGNAL = /\b\d{1,2}:\d{2}\b/;

/**
 * Curates raw comments preserving factual corrections, timestamps, dissenting views,
 * author-pinned clarifications, and high-information low-like comments.
 */
export function curateComments(rawComments: VideoComment[], maxCurated = 40): VideoComment[] {
  const seen = new Set<string>();
  const scored: VideoComment[] = [];

  for (const c of rawComments) {
    const cleanText = c.text.trim();
    if (!cleanText || SPAM_ONLY.test(cleanText)) continue;
    if (AD_PATTERNS.some((re) => re.test(cleanText))) continue;

    const normKey = cleanText.toLowerCase().replace(/\s+/g, "").slice(0, 80);
    if (seen.has(normKey)) continue;
    seen.add(normKey);

    const tags: string[] = [];
    let score = Math.log10(Math.max(1, c.likes + 1)) * 12 + Math.min(20, cleanText.length / 10);
    let hasSignal = false;

    if (c.isPinned) {
      tags.push("作者置顶");
      score += 60;
      hasSignal = true;
    }
    if (c.isAuthor && !c.isPinned) {
      tags.push("作者回复");
      score += 35;
      hasSignal = true;
    }
    if (FACT_SIGNALS.test(cleanText)) {
      tags.push("事实/纠错/成本");
      score += 24;
      hasSignal = true;
    }
    if (TIME_SIGNAL.test(cleanText)) {
      tags.push("含时间戳");
      score += 18;
      hasSignal = true;
    }

    // Filter out tiny low-value comments/replies unless pinned, author, or containing fact/timestamp signals
    if (cleanText.length < 12 && !hasSignal && c.likes < 20) continue;

    if (c.parentId) {
      tags.push("楼中楼补充");
      score += 8;
    }

    scored.push({
      ...c,
      author: c.author.trim().replace(/^@+/, "") || "用户",
      curationTags: tags,
      score: Math.round(score * 10) / 10,
    });
  }

  return scored
    .sort((a, b) => (b.score ?? 0) - (a.score ?? 0))
    .slice(0, maxCurated);
}
