package dev.videotranscript.core.transcript

import dev.videotranscript.core.model.AnalysisTemplate
import dev.videotranscript.core.model.MultiVideoMergeOptions
import dev.videotranscript.core.model.VideoAnalysisReport
import dev.videotranscript.core.model.VideoContext
import dev.videotranscript.core.model.isCjkChar

data class MultiVideoMaterialItem(
    val index: Int,
    val context: VideoContext,
    val existingAnalysis: VideoAnalysisReport? = null,
)

data class TokenEstimate(
    val charCount: Int,
    val estimatedTokens: Int,
    val noteZh: String = "按中英文混合粗略估算（误差约 ±20%，不同模型分词器存在差异）",
)

data class ComposedMultiVideoBundle(
    val fullText: String,
    val videoCount: Int,
    val estimate: TokenEstimate,
    val needsChunkedDelivery: Boolean,
)

/**
 * Composes strictly isolated multi-video AI analysis material preserving each video's title,
 * canonical URL, part number, transcript source, comments source, and timestamps without ever
 * silently truncating transcripts or mixing attribution across videos.
 */
object MultiVideoComposer {

    const val LONG_BUNDLE_CHAR_THRESHOLD = 45_000

    fun estimateTokens(text: String): TokenEstimate {
        if (text.isEmpty()) return TokenEstimate(0, 0)
        var cjkChars = 0
        var otherChars = 0
        for (ch in text) {
            if (isCjkChar(ch)) cjkChars++ else otherChars++
        }
        // Typical BPE tokenizers (DeepSeek / GPT / Claude / Gemini): ~0.65–0.85 tokens per CJK char, ~0.25 tokens per ASCII char
        val est = ((cjkChars * 0.72) + (otherChars * 0.27)).toInt().coerceAtLeast(1)
        return TokenEstimate(
            charCount = text.length,
            estimatedTokens = est,
        )
    }

    fun compose(
        items: List<MultiVideoMaterialItem>,
        options: MultiVideoMergeOptions,
    ): ComposedMultiVideoBundle {
        val ordered = items.sortedBy { it.index }
        val template = AnalysisTemplate.byId(options.templateId)
        val effectivePrompt = options.customPromptOverride.trim().ifBlank { template.prompt }

        val fullText = buildString {
            if (options.includePrompt && effectivePrompt.isNotBlank()) {
                appendLine(effectivePrompt)
                appendLine()
                appendLine("=".repeat(48))
                appendLine()
            }

            appendLine("# 多视频联合分析材料（共 ${ordered.size} 个视频）")
            if (options.viewingPurpose.isNotBlank()) {
                appendLine("- 本次联合分析目的：${options.viewingPurpose.trim()}")
            }
            appendLine("- 数据隔离声明：以下每个视频均已按编号独立分隔，请严格保留各自来源、观点、评论与时间戳，切勿交叉混淆。")
            appendLine()

            ordered.forEachIndexed { idx, item ->
                val num = idx + 1
                val ctx = item.context
                val partLabel = if (ctx.pageNumber > 1) " (P${ctx.pageNumber})" else ""
                appendLine("---")
                appendLine("## 视频 $num：${ctx.title.ifBlank { ctx.videoId }}$partLabel")
                if (options.includeMetadata) {
                    appendLine("- 平台：${ctx.platform.displayName} | 视频ID：${ctx.videoId}${if (ctx.pageNumber > 1) " | 分P：P${ctx.pageNumber}" else ""}")
                    appendLine("- 链接：${ctx.canonicalUrl}")
                    if (ctx.author.isNotBlank()) appendLine("- 作者：${ctx.author}")
                    ctx.videoDurationMs?.takeIf { it > 0L }?.let {
                        appendLine("- 时长：${SubtitleIntegrityValidator.formatClock(it)}")
                    }
                    if (ctx.description.isNotBlank()) {
                        appendLine("- 简介：${ctx.description.replace('\n', ' ').take(360)}")
                    }
                }

                if (options.includeSubtitles) {
                    val tr = ctx.transcript
                    if (tr != null && tr.cleanText.isNotBlank()) {
                        appendLine()
                        appendLine("### [视频 $num 字幕]（语言：${tr.languageName} · ${tr.origin.labelZh} · ${tr.wordCount} 字/词 · ${tr.integrity.completeness.labelZh}）")
                        appendLine("<VIDEO_${num}_SUBTITLE>")
                        val tsText = TranscriptExporter.formatTimestampedTranscript(tr.cues)
                        appendLine(tsText.ifBlank { tr.cleanText })
                        appendLine("</VIDEO_${num}_SUBTITLE>")
                    } else {
                        appendLine()
                        appendLine("### [视频 $num 字幕]（缺失：当前未获取到该视频字幕，不得推测其口述内容）")
                    }
                }

                if (options.includeCuratedComments) {
                    val col = ctx.comments
                    val commentList = col?.curatedComments?.ifEmpty { col.rawComments }.orEmpty()
                    if (commentList.isNotEmpty()) {
                        appendLine()
                        appendLine("### [视频 $num 精选评论]（来源：${col?.sourceMethod.orEmpty()} · 采样 ${col?.rawFetchedCount ?: commentList.size} 条，精选 ${commentList.size} 条）")
                        appendLine("<VIDEO_${num}_COMMENTS>")
                        commentList.forEachIndexed { cIdx, c ->
                            val cleanAuthor = c.author.trim().trimStart('@').ifBlank { "用户" }
                            val tags = if (c.curationTags.isNotEmpty()) " [${c.curationTags.joinToString("/")}]" else ""
                            appendLine("${cIdx + 1}. @$cleanAuthor (👍${c.likes}, 💬${c.replyCount})$tags: ${c.text.replace('\n', ' ')}")
                        }
                        appendLine("</VIDEO_${num}_COMMENTS>")
                    } else {
                        appendLine()
                        appendLine("### [视频 $num 精选评论]（未采集或暂无公开评论）")
                    }
                }

                if (options.includeExistingAnalysis && item.existingAnalysis != null) {
                    val rep = item.existingAnalysis
                    appendLine()
                    appendLine("### [视频 $num 已有本地分析参考]（模型：${rep.modelUsed}）")
                    appendLine("- 一句话总结：${rep.oneLineSummary}")
                    appendLine("- 观看建议：${rep.watchDecision.labelZh}（${rep.watchDecisionReason}）")
                    if (rep.corePoints.isNotEmpty()) {
                        appendLine("- 核心观点：${rep.corePoints.joinToString("；")}")
                    }
                }
                appendLine()
            }
        }.trim()

        val estimate = estimateTokens(fullText)
        return ComposedMultiVideoBundle(
            fullText = fullText,
            videoCount = ordered.size,
            estimate = estimate,
            needsChunkedDelivery = fullText.length > LONG_BUNDLE_CHAR_THRESHOLD,
        )
    }

    fun splitIntoCopyChunks(fullText: String, maxCharsPerChunk: Int = 24_000): List<String> {
        val safeMax = maxCharsPerChunk.coerceAtLeast(128)
        if (fullText.length <= safeMax) return listOf(fullText)
        val headerReserve = 40
        val bodyBudget = (safeMax - headerReserve).coerceAtLeast(64)
        val lines = fullText.lines()
        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        fun flushOversizedLine(line: String) {
            var offset = 0
            while (offset < line.length) {
                var end = (offset + bodyBudget).coerceAtMost(line.length)
                if (end < line.length && Character.isHighSurrogate(line[end - 1])) {
                    end = (end - 1).coerceAtLeast(offset + 1)
                }
                val slice = line.substring(offset, end)
                if (end < line.length) {
                    chunks.add(slice)
                } else {
                    current.append(slice).append('\n')
                }
                offset = end
            }
        }

        for (line in lines) {
            if (line.length > bodyBudget) {
                if (current.isNotEmpty()) {
                    chunks.add(current.toString().trimEnd())
                    current.setLength(0)
                }
                flushOversizedLine(line)
                continue
            }
            if (current.isNotEmpty() && current.length + line.length + 1 > bodyBudget) {
                chunks.add(current.toString().trimEnd())
                current.setLength(0)
            }
            current.append(line).append('\n')
        }
        if (current.isNotEmpty()) chunks.add(current.toString().trimEnd())
        return chunks.mapIndexed { idx, body ->
            "【多视频联合材料 第 ${idx + 1}/${chunks.size} 部分】\n\n$body"
        }
    }
}
