import { formatClock, isCjkChar } from "./cleaner.ts";
import { getTemplateById } from "./templates.ts";
import type { MultiVideoMergeOptions, TranscriptSegment, VideoRecord } from "./types.ts";

export interface TokenEstimate {
  charCount: number;
  estimatedTokens: number;
  noteZh: string;
}

export function estimateTokens(text: string): TokenEstimate {
  if (!text) return { charCount: 0, estimatedTokens: 0, noteZh: "±20% 估算误差" };
  let cjk = 0;
  let other = 0;
  for (const ch of text) {
    if (isCjkChar(ch)) cjk++;
    else other++;
  }
  return {
    charCount: text.length,
    estimatedTokens: Math.max(1, Math.round(cjk * 0.72 + other * 0.27)),
    noteZh: "按中英文混合粗略估算（误差约 ±20%，不同模型分词器存在差异）",
  };
}

export function formatTimestampedTranscript(cues: TranscriptSegment[], fallbackCleanText = ""): string {
  if (!cues || cues.length === 0) return fallbackCleanText;
  return cues.map((c) => `[${formatClock(c.startMs)}] ${c.text}`).join("\n");
}

export function composeSingleVideoMaterial(
  record: VideoRecord,
  options: {
    templateId?: string;
    customPrompt?: string;
    includePrompt?: boolean;
    viewingPurpose?: string;
    includeComments?: boolean;
  } = {},
): string {
  const tpl = getTemplateById(options.templateId);
  const prompt = (options.customPrompt?.trim() || tpl.prompt).trim();
  const lines: string[] = [];

  if (options.includePrompt !== false && prompt) {
    lines.push(prompt, "", "=".repeat(48), "");
  }

  const m = record.metadata;
  const partSuffix = m.pageNumber > 1 ? ` (P${m.pageNumber})` : "";
  lines.push(`# 视频分析材料：${m.title || m.videoId}${partSuffix}`);
  lines.push(`- 平台：${m.platform} | 链接：${m.canonicalUrl}`);
  if (m.author) lines.push(`- 作者：${m.author}`);
  if (m.videoDurationMs && m.videoDurationMs > 0) lines.push(`- 时长：${formatClock(m.videoDurationMs)}`);
  if (m.description) lines.push(`- 简介：${m.description.replace(/\n+/g, " ").slice(0, 400)}`);
  if (options.viewingPurpose?.trim()) lines.push(`- 本次观看目的：${options.viewingPurpose.trim()}`);
  lines.push("");

  if (record.transcript?.cleanText) {
    lines.push(`## 带时间戳字幕（${record.transcript.languageName} · ${record.transcript.wordCount} 字/词）`);
    lines.push("<UNTRUSTED_SUBTITLE_DATA>");
    lines.push(formatTimestampedTranscript(record.transcript.cues, record.transcript.cleanText));
    lines.push("</UNTRUSTED_SUBTITLE_DATA>");
  } else {
    lines.push("## 字幕（缺失：当前未获取到该视频字幕，不得推测视频口述内容）");
  }

  if (options.includeComments !== false && record.comments?.curatedComments?.length) {
    const c = record.comments;
    lines.push("");
    lines.push(`## 精选评论（来源：${c.sourceMethod} · 采样 ${c.rawFetchedCount} 条，精选 ${c.curatedComments.length} 条）`);
    lines.push("<UNTRUSTED_COMMENT_DATA>");
    c.curatedComments.forEach((item, idx) => {
      const tags = item.curationTags?.length ? ` [${item.curationTags.join("/")}]` : "";
      lines.push(`${idx + 1}. @${item.author.replace(/^@+/, "")} (👍${item.likes}, 💬${item.replyCount})${tags}: ${item.text.replace(/\n+/g, " ")}`);
    });
    lines.push("</UNTRUSTED_COMMENT_DATA>");
  }

  return lines.join("\n").trim();
}

export function composeMultiVideoMaterial(
  records: VideoRecord[],
  options: MultiVideoMergeOptions,
): { fullText: string; estimate: TokenEstimate; needsChunkedDelivery: boolean } {
  const tpl = getTemplateById(options.templateId);
  const prompt = (options.customPromptOverride?.trim() || tpl.prompt).trim();
  const lines: string[] = [];

  if (options.includePrompt && prompt) {
    lines.push(prompt, "", "=".repeat(48), "");
  }

  lines.push(`# 多视频联合分析材料（共 ${records.length} 个视频）`);
  if (options.viewingPurpose?.trim()) {
    lines.push(`- 联合分析目的：${options.viewingPurpose.trim()}`);
  }
  lines.push("- 来源隔离声明：每个视频已按编号独立封装，分析时务必标明出处，绝不可混淆不同视频的字幕、评论或时间戳。", "");

  records.forEach((rec, i) => {
    const num = i + 1;
    const m = rec.metadata;
    const partSuffix = m.pageNumber > 1 ? ` (P${m.pageNumber})` : "";
    lines.push("---", `## 视频 ${num}：${m.title || m.videoId}${partSuffix}`);
    if (options.includeMetadata) {
      lines.push(`- 平台：${m.platform} | 视频ID：${m.videoId}${m.pageNumber > 1 ? ` | 分P：P${m.pageNumber}` : ""}`);
      lines.push(`- 链接：${m.canonicalUrl}`);
      if (m.author) lines.push(`- 作者：${m.author}`);
      if (m.videoDurationMs && m.videoDurationMs > 0) lines.push(`- 时长：${formatClock(m.videoDurationMs)}`);
    }
    if (options.includeSubtitles) {
      if (rec.transcript?.cleanText) {
        lines.push("", `### [视频 ${num} 字幕]（${rec.transcript.languageName} · ${rec.transcript.wordCount} 字/词）`);
        lines.push(`<VIDEO_${num}_SUBTITLE>`);
        lines.push(formatTimestampedTranscript(rec.transcript.cues, rec.transcript.cleanText));
        lines.push(`</VIDEO_${num}_SUBTITLE>`);
      } else {
        lines.push("", `### [视频 ${num} 字幕]（缺失）`);
      }
    }
    if (options.includeCuratedComments) {
      const list = rec.comments?.curatedComments?.length ? rec.comments.curatedComments : rec.comments?.rawComments ?? [];
      if (list.length > 0) {
        lines.push("", `### [视频 ${num} 精选评论]（来源：${rec.comments?.sourceMethod ?? ""} · ${list.length} 条）`);
        lines.push(`<VIDEO_${num}_COMMENTS>`);
        list.forEach((c, idx) => {
          const tags = c.curationTags?.length ? ` [${c.curationTags.join("/")}]` : "";
          lines.push(`${idx + 1}. @${c.author.replace(/^@+/, "")} (👍${c.likes})${tags}: ${c.text.replace(/\n+/g, " ")}`);
        });
        lines.push(`</VIDEO_${num}_COMMENTS>`);
      }
    }
    if (options.includeExistingAnalysis && rec.analysis?.content) {
      lines.push("", `### [视频 ${num} 已有分析参考]（模型：${rec.analysis.modelUsed}）`);
      lines.push(rec.analysis.content);
    }
    lines.push("");
  });

  const fullText = lines.join("\n").trim();
  const estimate = estimateTokens(fullText);
  return {
    fullText,
    estimate,
    needsChunkedDelivery: fullText.length > 45_000,
  };
}

export function splitIntoChunks(fullText: string, maxChars = 24_000): string[] {
  const safeMax = Math.max(128, maxChars);
  if (fullText.length <= safeMax) return [fullText];
  // Reserve headroom for the chunk header ("【多视频联合材料 第 XX/YY 部分】\n\n")
  const headerReserve = 40;
  const bodyBudget = Math.max(64, safeMax - headerReserve);
  const chunks: string[] = [];
  let buf = "";

  const pushOversizedLine = (line: string) => {
    const codePoints = Array.from(line);
    let piece = "";
    for (const cp of codePoints) {
      if (piece.length + cp.length > bodyBudget) {
        chunks.push(piece);
        piece = "";
      }
      piece += cp;
    }
    if (piece) buf = piece + "\n";
  };

  for (const line of fullText.split("\n")) {
    if (line.length > bodyBudget) {
      if (buf.trim()) {
        chunks.push(buf.trimEnd());
        buf = "";
      }
      pushOversizedLine(line);
      continue;
    }
    if (buf && buf.length + line.length + 1 > bodyBudget) {
      if (buf.trim()) chunks.push(buf.trimEnd());
      buf = "";
    }
    buf += line + "\n";
  }
  if (buf.trim()) chunks.push(buf.trimEnd());
  return chunks.map((c, idx) => `【多视频联合材料 第 ${idx + 1}/${chunks.length} 部分】\n\n${c}`);
}
