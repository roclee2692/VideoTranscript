package dev.videotranscript.core.transcript

import dev.videotranscript.core.model.CompletenessStatus
import dev.videotranscript.core.model.ExportFormat
import dev.videotranscript.core.model.RawSubtitleFormat
import dev.videotranscript.core.model.SubtitleCue
import dev.videotranscript.core.model.SubtitleIntegrityReport
import dev.videotranscript.core.model.TranscriptResult
import dev.videotranscript.core.model.VideoContext
import dev.videotranscript.core.model.isCjkChar

/**
 * Cleans raw subtitle cues into faithful, readable plain text without rewriting,
 * abbreviating, or translating:
 * - Strips timestamps, indices, tags, and redundant whitespace
 * - Deduplicates auto-generated rolling caption overlaps
 * - Merges broken mid-sentence lines cleanly for Chinese, English, and mixed-language text
 */
object TranscriptProcessor {

    fun cleanFromRaw(raw: String, formatHint: RawSubtitleFormat? = null): Pair<List<SubtitleCue>, String> {
        val cues = SubtitleParsers.parse(raw, formatHint)
        val deduped = deduplicateCues(cues)
        val cleanText = buildCleanText(deduped)
        return deduped to cleanText
    }

    /**
     * Merges paginated/segmented subtitle chunks by sorting chronologically, deduplicating
     * cross-segment boundary overlaps, and cleaning into unified faithful text.
     */
    fun mergeSegments(segmentCues: List<List<SubtitleCue>>): Pair<List<SubtitleCue>, String> {
        val flattened = segmentCues
            .flatten()
            .sortedWith(compareBy<SubtitleCue> { it.startMs }.thenBy { it.endMs })
        val deduped = deduplicateCues(flattened)
        val cleanText = buildCleanText(deduped)
        return deduped to cleanText
    }

    fun deduplicateCues(cues: List<SubtitleCue>): List<SubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        val cleaned = mutableListOf<SubtitleCue>()

        for (cue in cues) {
            val normalizedText = normalizeLineWhitespace(cue.text)
            if (normalizedText.isEmpty()) continue

            if (cleaned.isEmpty()) {
                cleaned.add(cue.copy(text = normalizedText))
                continue
            }

            val prev = cleaned.last()
            val prevNorm = prev.text

            // 1. Exact duplicate of previous cue (very common in VTT rolling captions)
            if (normalizedText.equals(prevNorm, ignoreCase = true)) {
                cleaned[cleaned.lastIndex] = prev.copy(endMs = maxOf(prev.endMs, cue.endMs))
                continue
            }

            // 2. Previous cue is a strict prefix of the current progressive cue (incremental ASR reveal)
            if (normalizedText.startsWith(prevNorm, ignoreCase = true) &&
                cue.startMs - prev.startMs <= ROLLING_WINDOW_MS
            ) {
                cleaned[cleaned.lastIndex] = prev.copy(
                    endMs = maxOf(prev.endMs, cue.endMs),
                    text = normalizedText,
                )
                continue
            }

            // 3. Current cue is already wholly contained at the end of previous cue
            if (prevNorm.endsWith(normalizedText, ignoreCase = true) &&
                cue.startMs - prev.startMs <= ROLLING_WINDOW_MS
            ) {
                continue
            }

            // 4. Suffix/prefix overlap between consecutive rolling lines
            val overlapLen = findSuffixPrefixOverlap(prevNorm, normalizedText)
            if (overlapLen >= MIN_OVERLAP_CHARS) {
                val remainder = normalizedText.substring(overlapLen).trimStart()
                if (remainder.isNotEmpty()) {
                    cleaned.add(cue.copy(text = remainder))
                }
                continue
            }

            cleaned.add(cue.copy(text = normalizedText))
        }
        return cleaned
    }

    fun buildCleanText(cues: List<SubtitleCue>): String {
        if (cues.isEmpty()) return ""
        val paragraphs = mutableListOf<String>()
        val current = StringBuilder()
        var prevEndMs = cues.first().startMs

        for (cue in cues) {
            val segment = cue.text.trim()
            if (segment.isEmpty()) continue

            val gapMs = cue.startMs - prevEndMs
            val shouldStartNewParagraph = current.isNotEmpty() && (
                gapMs >= PARAGRAPH_PAUSE_MS ||
                    (endsWithSentenceBoundary(current) && current.length >= TARGET_PARAGRAPH_LENGTH)
                )

            if (shouldStartNewParagraph) {
                paragraphs.add(current.toString().trim())
                current.setLength(0)
            }

            appendSmartJoin(current, segment)
            prevEndMs = maxOf(prevEndMs, cue.endMs)
        }

        if (current.isNotEmpty()) {
            paragraphs.add(current.toString().trim())
        }

        return paragraphs
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
    }

    private fun appendSmartJoin(sb: StringBuilder, next: String) {
        if (sb.isEmpty()) {
            sb.append(next)
            return
        }
        val lastChar = sb[sb.length - 1]
        val firstChar = next[0]

        val needsSpace = when {
            lastChar.isWhitespace() || firstChar.isWhitespace() -> false
            isCjkChar(lastChar) && isCjkChar(firstChar) -> false
            lastChar in CJK_PUNCTUATION || firstChar in CJK_PUNCTUATION -> false
            firstChar in CLOSING_ASCII_PUNCTUATION -> false
            lastChar in OPENING_ASCII_PUNCTUATION -> false
            !isCjkChar(lastChar) && !isCjkChar(firstChar) -> true
            else -> false
        }

        if (needsSpace) sb.append(' ')
        sb.append(next)
    }

    private fun endsWithSentenceBoundary(sb: CharSequence): Boolean {
        if (sb.isEmpty()) return false
        return sb[sb.length - 1] in SENTENCE_ENDINGS
    }

    private fun findSuffixPrefixOverlap(previous: String, current: String): Int {
        val maxCheck = minOf(previous.length, current.length)
        for (len in maxCheck downTo MIN_OVERLAP_CHARS) {
            val suffix = previous.substring(previous.length - len)
            if (current.startsWith(suffix, ignoreCase = true)) {
                val firstOfSuffix = suffix.first()
                val beforeSuffix = previous.getOrNull(previous.length - len - 1)
                val afterPrefix = current.getOrNull(len)
                val cjk = isCjkChar(firstOfSuffix)
                val leftBoundary = cjk || beforeSuffix == null || !beforeSuffix.isLetterOrDigit()
                val rightBoundary = cjk || afterPrefix == null || !afterPrefix.isLetterOrDigit()
                if (leftBoundary && rightBoundary) {
                    return len
                }
            }
        }
        return 0
    }

    private fun normalizeLineWhitespace(text: String): String =
        MULTI_SPACE_REGEX.replace(text.replace('\u00A0', ' ').trim(), " ")

    private const val ROLLING_WINDOW_MS = 8_000L
    private const val PARAGRAPH_PAUSE_MS = 3_000L
    private const val TARGET_PARAGRAPH_LENGTH = 180
    private const val MIN_OVERLAP_CHARS = 4

    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val SENTENCE_ENDINGS = setOf('。', '！', '？', '.', '!', '?')
    private val CJK_PUNCTUATION = setOf(
        '，', '。', '！', '？', '、', '；', '：', '（', '）', '《', '》', '「', '」', '【', '】', '“', '”', '‘', '’',
    )
    private val CLOSING_ASCII_PUNCTUATION = setOf(',', '.', '!', '?', ';', ':', ')', ']', '}')
    private val OPENING_ASCII_PUNCTUATION = setOf('(', '[', '{')
}

/**
 * Validates subtitle timeline coverage, segment completeness, and anomalous gaps so
 * partial or truncated tracks are never silently marked as complete.
 */
object SubtitleIntegrityValidator {

    fun validate(
        cues: List<SubtitleCue>,
        videoDurationMs: Long? = null,
        missingSegments: Int = 0,
        hasFailedSiblingLanguages: Boolean = false,
    ): SubtitleIntegrityReport {
        if (cues.isEmpty()) {
            return SubtitleIntegrityReport(
                completeness = CompletenessStatus.INCOMPLETE_TIMELINE,
                videoDurationMs = videoDurationMs,
                cueCount = 0,
                missingSegments = missingSegments,
                summaryNote = "未解析到任何有效字幕条目",
            )
        }

        val sorted = cues.sortedBy { it.startMs }
        val firstStart = sorted.first().startMs
        val lastEnd = sorted.maxOf { maxOf(it.startMs, it.endMs) }
        var maxGap = 0L
        var prevEnd = sorted.first().endMs
        for (i in 1 until sorted.size) {
            val gap = (sorted[i].startMs - prevEnd).coerceAtLeast(0L)
            if (gap > maxGap) maxGap = gap
            prevEnd = maxOf(prevEnd, sorted[i].endMs)
        }

        val coverageShort = videoDurationMs != null &&
            videoDurationMs >= LONG_VIDEO_CHECK_THRESHOLD_MS &&
            lastEnd < (videoDurationMs * 0.70).toLong()

        val anomalousGap = videoDurationMs != null &&
            videoDurationMs >= LONG_VIDEO_CHECK_THRESHOLD_MS &&
            maxGap >= ANOMALOUS_GAP_MS

        val completeness = when {
            missingSegments > 0 -> CompletenessStatus.INCOMPLETE_TIMELINE
            coverageShort -> CompletenessStatus.INCOMPLETE_TIMELINE
            hasFailedSiblingLanguages -> CompletenessStatus.PARTIAL_TRACKS
            else -> CompletenessStatus.COMPLETE
        }

        val note = buildString {
            when {
                missingSegments > 0 -> append("存在 $missingSegments 个分段缺失，当前为不完整字幕")
                coverageShort -> append(
                    "字幕仅覆盖至 ${formatClock(lastEnd)}（视频总长 ${formatClock(videoDurationMs!!)}），疑似不完整",
                )
                anomalousGap -> append(
                    "字幕覆盖至 ${formatClock(lastEnd)}，中间存在最长 ${formatClock(maxGap)} 空白段",
                )
                videoDurationMs != null && videoDurationMs > 0 -> append(
                    "时间轴校验通过（${formatClock(firstStart)} – ${formatClock(lastEnd)} / 总长 ${formatClock(videoDurationMs)}）",
                )
                else -> append("时间轴校验通过（共 ${sorted.size} 条，覆盖至 ${formatClock(lastEnd)}）")
            }
            if (hasFailedSiblingLanguages) {
                append("；另有部分语言未能获取，可单独重试")
            }
        }

        return SubtitleIntegrityReport(
            completeness = completeness,
            videoDurationMs = videoDurationMs,
            firstCueStartMs = firstStart,
            lastCueEndMs = lastEnd,
            cueCount = sorted.size,
            maxGapMs = maxGap,
            missingSegments = missingSegments,
            summaryNote = note,
        )
    }

    fun formatClock(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L)) / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private const val LONG_VIDEO_CHECK_THRESHOLD_MS = 10 * 60_000L
    private const val ANOMALOUS_GAP_MS = 15 * 60_000L
}

data class TranscriptChunk(
    val index: Int,
    val total: Int,
    val content: String,
)

/**
 * Optional lossless splitter for very long transcripts when a target AI cannot ingest
 * the entire file in one message. Splits only at paragraph boundaries and never drops text.
 */
object ChunkedTranscriptSplitter {
    fun split(
        title: String,
        canonicalUrl: String,
        fullCleanText: String,
        maxCharsPerPart: Int = 18_000,
    ): List<TranscriptChunk> {
        val safeLimit = maxCharsPerPart.coerceAtLeast(2_000)
        val paragraphs = fullCleanText.split("\n\n").filter { it.isNotBlank() }
        if (paragraphs.isEmpty()) return emptyList()

        val rawParts = mutableListOf<String>()
        val current = StringBuilder()

        for (para in paragraphs) {
            if (current.isNotEmpty() && current.length + para.length + 2 > safeLimit) {
                rawParts.add(current.toString().trim())
                current.setLength(0)
            }
            if (para.length > safeLimit) {
                // Hard split an extraordinarily long single paragraph without losing any character
                var offset = 0
                while (offset < para.length) {
                    val end = minOf(offset + safeLimit, para.length)
                    rawParts.add(para.substring(offset, end))
                    offset = end
                }
            } else {
                if (current.isNotEmpty()) current.append("\n\n")
                current.append(para)
            }
        }
        if (current.isNotEmpty()) rawParts.add(current.toString().trim())

        val total = rawParts.size
        return rawParts.mapIndexed { idx, body ->
            val header = buildString {
                append("# ").append(title).append(" [分段 ${idx + 1}/$total]\n")
                append("原视频链接：").append(canonicalUrl).append("\n\n")
            }
            TranscriptChunk(
                index = idx + 1,
                total = total,
                content = header + body,
            )
        }
    }
}

object TranscriptExporter {

    fun export(result: TranscriptResult, format: ExportFormat): String = when (format) {
        ExportFormat.PLAIN_TEXT -> buildString {
            append(result.title.ifBlank { result.videoId }).append('\n')
            append(result.canonicalUrl).append("\n\n")
            append(result.cleanText)
        }
        ExportFormat.MARKDOWN -> buildString {
            append("# ").append(result.title.ifBlank { result.videoId }).append("\n\n")
            append("- 平台：").append(result.platform.displayName).append('\n')
            append("- 链接：").append(result.canonicalUrl).append('\n')
            append("- 字幕语言：").append(result.languageName.ifBlank { result.languageCode })
            append("（").append(result.origin.labelZh).append("）\n")
            append("- 完整性：").append(result.integrity.completeness.labelZh)
            append(" — ").append(result.integrity.summaryNote).append('\n')
            append("- 字词统计：").append(result.wordCount).append("\n\n")
            append("---\n\n")
            append(result.cleanText)
        }
        ExportFormat.SRT -> toSrt(result.cues)
        ExportFormat.VTT -> toVtt(result.cues)
        ExportFormat.RAW -> result.rawSubtitle
    }

    fun toSrt(cues: List<SubtitleCue>): String = buildString {
        cues.forEachIndexed { index, cue ->
            append(index + 1).append('\n')
            append(formatSrtTime(cue.startMs))
            append(" --> ")
            append(formatSrtTime(maxOf(cue.endMs, cue.startMs + 100L)))
            append('\n')
            append(cue.text)
            append("\n\n")
        }
    }.trimEnd()

    fun toVtt(cues: List<SubtitleCue>): String = buildString {
        append("WEBVTT\n\n")
        cues.forEach { cue ->
            append(formatVttTime(cue.startMs))
            append(" --> ")
            append(formatVttTime(maxOf(cue.endMs, cue.startMs + 100L)))
            append('\n')
            append(cue.text)
            append("\n\n")
        }
    }.trimEnd()

    fun formatSrtTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000
        val minutes = (safe % 3_600_000) / 60_000
        val seconds = (safe % 60_000) / 1_000
        val millis = safe % 1_000
        return "%02d:%02d:%02d,%03d".format(hours, minutes, seconds, millis)
    }

    fun formatVttTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000
        val minutes = (safe % 3_600_000) / 60_000
        val seconds = (safe % 60_000) / 1_000
        val millis = safe % 1_000
        return "%02d:%02d:%02d.%03d".format(hours, minutes, seconds, millis)
    }

    fun composeForAi(
        result: TranscriptResult,
        prompt: String,
        promptEnabled: Boolean,
        includeVideoHeader: Boolean = true,
    ): String {
        val header = if (includeVideoHeader) {
            "视频标题：${result.title.ifBlank { result.videoId }}\n视频链接：${result.canonicalUrl}\n字幕语言：${result.languageName}（${result.origin.labelZh}）\n\n"
        } else {
            ""
        }
        return composeForAi(header + result.cleanText, prompt, promptEnabled)
    }

    fun composeForAi(transcriptText: String, prompt: String, promptEnabled: Boolean): String {
        val cleanTranscript = transcriptText.trim()
        val cleanPrompt = prompt.trim()
        return if (promptEnabled && cleanPrompt.isNotEmpty()) {
            "$cleanPrompt\n\n$cleanTranscript"
        } else {
            cleanTranscript
        }
    }

    /**
     * Renders timestamped transcript lines (`[MM:SS] ...`) grouped into readable windows so AI models
     * can cite verifiable start/end timestamps without hallucinating time offsets.
     */
    fun formatTimestampedTranscript(cues: List<SubtitleCue>, windowMs: Long = 20_000L): String {
        if (cues.isEmpty()) return ""
        val out = StringBuilder()
        var bucketStart = cues.first().startMs
        val bucketText = StringBuilder()

        fun flushBucket() {
            val content = bucketText.toString().trim()
            if (content.isNotEmpty()) {
                out.append('[').append(SubtitleIntegrityValidator.formatClock(bucketStart)).append("] ")
                out.append(content).append('\n')
            }
            bucketText.setLength(0)
        }

        for (cue in cues) {
            val cleaned = cue.text.replace(Regex("\\s+"), " ").trim()
            if (cleaned.isEmpty()) continue
            if (bucketText.isNotEmpty() && (cue.startMs - bucketStart >= windowMs || bucketText.length > 220)) {
                flushBucket()
                bucketStart = cue.startMs
            }
            if (bucketText.isNotEmpty()) {
                val prev = bucketText.last()
                val next = cleaned.first()
                if (!dev.videotranscript.core.model.isCjkChar(prev) || !dev.videotranscript.core.model.isCjkChar(next)) {
                    bucketText.append(' ')
                }
            }
            bucketText.append(cleaned)
        }
        flushBucket()
        return out.toString().trim()
    }

    /**
     * Composes a complete, readable Markdown package combining video metadata, user viewing purpose,
     * cleaned/timestamped transcript, curated comments, and the V2 decision prompt for native AI apps.
     */
    fun composeV2AnalysisMaterial(
        context: VideoContext,
        prompt: String,
        promptEnabled: Boolean = true,
        maxComments: Int = 25,
    ): String = buildString {
        if (promptEnabled && prompt.isNotBlank()) {
            append(prompt.trim()).append("\n\n---\n\n")
        }
        append("# 视频信息\n")
        append("- 标题：").append(context.title.ifBlank { context.videoId }).append('\n')
        append("- 平台：").append(context.platform.displayName).append('\n')
        append("- 链接：").append(context.canonicalUrl).append('\n')
        if (context.author.isNotBlank()) append("- 作者：").append(context.author).append('\n')
        context.videoDurationMs?.takeIf { it > 0 }?.let {
            append("- 时长：").append(SubtitleIntegrityValidator.formatClock(it)).append('\n')
        }
        if (context.viewingPurpose.isNotBlank()) {
            append("- 本次观看目的：").append(context.viewingPurpose.trim()).append('\n')
        }
        if (context.description.isNotBlank()) {
            append("- 简介：").append(context.description.trim().take(400)).append('\n')
        }
        append('\n')

        val transcript = context.transcript
        if (transcript != null && transcript.cleanText.isNotBlank()) {
            append("# 完整字幕（").append(transcript.languageName).append(" · ")
                .append(transcript.origin.labelZh).append("）\n\n")
            val timestamped = formatTimestampedTranscript(transcript.cues)
            append(if (timestamped.isNotBlank()) timestamped else transcript.cleanText)
            append("\n\n")
        } else {
            append("# 字幕状态\n未获取到字幕正文，请勿假设或编造视频画面与口述内容。\n\n")
        }

        val comments = context.comments
        if (comments != null && (comments.curatedComments.isNotEmpty() || comments.rawComments.isNotEmpty())) {
            val list = comments.curatedComments.ifEmpty { comments.rawComments }.take(maxComments)
            append("# 精选评论（采样 ${comments.rawFetchedCount} 条，本地规则精选 ${comments.filteredCount} 条，展示前 ${list.size} 条）\n\n")
            list.forEachIndexed { idx, c ->
                val tags = if (c.curationTags.isNotEmpty()) " [${c.curationTags.joinToString("/")}]" else ""
                val reply = if (c.parentId.isNotBlank()) " ↩@${c.parentAuthor}" else ""
                append("${idx + 1}. @${c.author}$reply (👍${c.likes}, 💬${c.replyCount})$tags: ${c.text.replace('\n', ' ')}\n")
            }
        }
    }.trim()
}
