/*
 * Share forwarding flow inspired by TranscriptAI AIShareRepositoryImpl.kt
 * (https://github.com/1abhishekpandey/TranscriptAI, MIT License).
 */
package dev.videotranscript.app.forward

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.ExportFormat
import dev.videotranscript.core.model.TranscriptResult
import dev.videotranscript.core.model.VideoContext
import dev.videotranscript.core.transcript.ChunkedTranscriptSplitter
import dev.videotranscript.core.transcript.TranscriptExporter
import java.io.File

sealed interface ForwardOutcome {
    data class SentDirectly(val target: AiTarget) : ForwardOutcome
    data class SentAsFile(val target: AiTarget, val file: File) : ForwardOutcome
    data class CopiedAndOpenedApp(val target: AiTarget) : ForwardOutcome
    data class OpenedWebFallback(val target: AiTarget, val url: String) : ForwardOutcome
    data object CopiedToClipboard : ForwardOutcome
    data object OpenedSystemShare : ForwardOutcome
    data class TargetNotInstalled(val target: AiTarget) : ForwardOutcome
    data class Failed(val reason: String) : ForwardOutcome
}

/**
 * Forwards cleaned transcript (+ optional user prompt, title & link) to ChatGPT, Gemini,
 * Claude, NotebookLM, Android System Share Sheet, or Clipboard without Accessibility Services
 * or AI API keys. Automatically supports FileProvider TXT/MD file sharing for long transcripts
 * to avoid Android Binder / clipboard truncation limits.
 */
class AIForwarder(
    private val context: Context,
) {

    fun isTargetInstalled(target: AiTarget): Boolean {
        if (target.packageName.isBlank()) return true
        return runCatching {
            context.packageManager.getPackageInfo(target.packageName, 0)
            true
        }.getOrDefault(false)
    }

    fun installedNativeAiTargets(): List<AiTarget> =
        AiTarget.entries.filter { it.packageName.isNotBlank() && isTargetInstalled(it) }

    fun openTimestampUrl(url: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun forwardV2Bundle(
        videoContext: VideoContext,
        prompt: String,
        promptEnabled: Boolean,
        target: AiTarget,
        preferFileForLongText: Boolean = true,
    ): ForwardOutcome {
        val payload = TranscriptExporter.composeV2AnalysisMaterial(
            context = videoContext,
            prompt = prompt,
            promptEnabled = promptEnabled,
        )
        if (payload.isBlank()) return ForwardOutcome.Failed("当前没有可发送的视频分析材料")

        if (preferFileForLongText &&
            payload.length > LONG_TEXT_FILE_THRESHOLD &&
            target != AiTarget.CLIPBOARD
        ) {
            return shareRawTextAsFileToAi(
                videoId = videoContext.videoId,
                title = videoContext.title.ifBlank { videoContext.videoId },
                content = payload,
                format = ExportFormat.MARKDOWN,
                target = target,
            )
        }
        return forwardPayloadText(payload, target)
    }

    fun forwardRawTextToAi(
        title: String,
        fileBaseName: String,
        payload: String,
        target: AiTarget,
        preferFileForLongText: Boolean = true,
    ): ForwardOutcome {
        if (payload.isBlank()) return ForwardOutcome.Failed("没有可发送的内容")
        if (preferFileForLongText &&
            payload.length > LONG_TEXT_FILE_THRESHOLD &&
            target != AiTarget.CLIPBOARD
        ) {
            return shareRawTextAsFileToAi(
                videoId = fileBaseName,
                title = title,
                content = payload,
                format = ExportFormat.MARKDOWN,
                target = target,
            )
        }
        return forwardPayloadText(payload, target)
    }

    fun exportAndShareRawFile(
        fileName: String,
        mimeType: String,
        subject: String,
        content: String,
    ): Result<File> = runCatching {
        val exportDir = prepareExportDir()
        val safeName = sanitizeExportSegment(fileName)
        val outFile = File(exportDir, safeName).apply { writeText(content, Charsets.UTF_8) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "导出文件（$safeName）").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        outFile
    }

    private fun shareRawTextAsFileToAi(
        videoId: String,
        title: String,
        content: String,
        format: ExportFormat,
        target: AiTarget,
    ): ForwardOutcome {
        val effectiveFormat = resolveSupportedFileFormat(format, target)
        val outFile = runCatching {
            val exportDir = prepareExportDir()
            val safeId = sanitizeExportSegment(videoId)
            File(exportDir, "${safeId}_analysis.${effectiveFormat.extension}").apply {
                writeText(content, Charsets.UTF_8)
            }
        }.getOrElse {
            return ForwardOutcome.Failed("生成分析材料文件失败：${it.message}")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        if (target.packageName.isNotBlank()) {
            if (!isTargetInstalled(target)) return ForwardOutcome.TargetNotInstalled(target)
            val targeted = Intent(Intent.ACTION_SEND).apply {
                type = effectiveFormat.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                clipData = ClipData.newRawUri(title, uri)
                setPackage(target.packageName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (targeted.resolveActivity(context.packageManager) != null) {
                return runCatching {
                    context.startActivity(targeted)
                    ForwardOutcome.SentAsFile(target, outFile)
                }.getOrElse {
                    shareFileViaChooser(uri, effectiveFormat, title, outFile)
                }
            }
        }
        return shareFileViaChooser(uri, effectiveFormat, title, outFile)
    }

    fun copyPlainText(text: String, label: String = "VideoTranscript", showToast: Boolean = true) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (showToast) {
            Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
        }
    }

    fun forward(
        transcriptText: String,
        prompt: String,
        promptEnabled: Boolean,
        target: AiTarget,
    ): ForwardOutcome {
        val payload = TranscriptExporter.composeForAi(transcriptText, prompt, promptEnabled)
        if (payload.isBlank()) {
            return ForwardOutcome.Failed("没有可发送的字幕内容")
        }
        return forwardPayloadText(payload, target)
    }

    /**
     * Smart forwarding for a full [TranscriptResult]:
     * - Carries video title, canonical URL, language & optional prompt
     * - For very long transcripts (> [LONG_TEXT_FILE_THRESHOLD] chars) with [preferFileForLongText],
     *   shares a complete TXT/Markdown file via FileProvider to avoid Binder/Intent truncation!
     */
    fun forwardResult(
        result: TranscriptResult,
        prompt: String,
        promptEnabled: Boolean,
        target: AiTarget,
        preferFileForLongText: Boolean = true,
    ): ForwardOutcome {
        val payload = TranscriptExporter.composeForAi(
            result = result,
            prompt = prompt,
            promptEnabled = promptEnabled,
            includeVideoHeader = true,
        )
        if (payload.isBlank()) return ForwardOutcome.Failed("没有可发送的字幕内容")

        if (preferFileForLongText &&
            payload.length > LONG_TEXT_FILE_THRESHOLD &&
            target != AiTarget.CLIPBOARD
        ) {
            return shareFileToAi(
                result = result,
                format = ExportFormat.MARKDOWN,
                prompt = prompt,
                promptEnabled = promptEnabled,
                target = target,
            )
        }

        return forwardPayloadText(payload, target)
    }

    /**
     * Shares a complete TXT or Markdown file (carrying prompt, video title, link, and full unmodified
     * transcript) via FileProvider to an AI app or the Android System Share Sheet.
     */
    fun shareFileToAi(
        result: TranscriptResult,
        format: ExportFormat = ExportFormat.MARKDOWN,
        prompt: String = "",
        promptEnabled: Boolean = false,
        target: AiTarget = AiTarget.SYSTEM_SHARE,
    ): ForwardOutcome {
        val effectiveFormat = resolveSupportedFileFormat(format, target)
        val outFile = runCatching {
            val baseBody = TranscriptExporter.export(result, effectiveFormat)
            val finalContent = if (promptEnabled && prompt.isNotBlank() &&
                (effectiveFormat == ExportFormat.PLAIN_TEXT || effectiveFormat == ExportFormat.MARKDOWN)
            ) {
                "${prompt.trim()}\n\n$baseBody"
            } else {
                baseBody
            }
            val exportDir = prepareExportDir()
            val safeId = sanitizeExportSegment(result.videoId)
            val safeLang = sanitizeExportSegment(result.languageCode.ifBlank { "default" })
            val ext = if (effectiveFormat == ExportFormat.RAW) result.rawFormat.extension else effectiveFormat.extension
            File(exportDir, "${safeId}_${safeLang}.$ext").apply {
                writeText(finalContent, Charsets.UTF_8)
            }
        }.getOrElse {
            return ForwardOutcome.Failed("生成字幕文件失败：${it.message}")
        }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)

        if (target.packageName.isNotBlank()) {
            if (!isTargetInstalled(target)) {
                return ForwardOutcome.TargetNotInstalled(target)
            }
            val targeted = Intent(Intent.ACTION_SEND).apply {
                type = effectiveFormat.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, result.title)
                clipData = ClipData.newRawUri(result.title, uri)
                if (promptEnabled && prompt.isNotBlank()) {
                    putExtra(Intent.EXTRA_TEXT, prompt.trim())
                }
                setPackage(target.packageName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (targeted.resolveActivity(context.packageManager) != null) {
                return runCatching {
                    context.startActivity(targeted)
                    ForwardOutcome.SentAsFile(target, outFile)
                }.getOrElse {
                    shareFileViaChooser(uri, effectiveFormat, result.title, outFile)
                }
            }
        }

        return shareFileViaChooser(uri, effectiveFormat, result.title, outFile)
    }

    /**
     * Verified on Android 16 (Redmi K80): ChatGPT and Claude accept `text/markdown`, whereas
     * Gemini and NotebookLM only declare `ACTION_SEND` for `text/plain`. Automatically fall back
     * from Markdown to `.txt` (`text/plain`) when the target app does not resolve `text/markdown`.
     */
    private fun resolveSupportedFileFormat(requested: ExportFormat, target: AiTarget): ExportFormat {
        if (target.packageName.isBlank() || requested != ExportFormat.MARKDOWN) return requested
        val probe = Intent(Intent.ACTION_SEND).apply {
            type = requested.mimeType
            setPackage(target.packageName)
        }
        return if (probe.resolveActivity(context.packageManager) != null) {
            requested
        } else {
            ExportFormat.PLAIN_TEXT
        }
    }

    private fun shareFileViaChooser(
        uri: Uri,
        format: ExportFormat,
        subject: String,
        outFile: File,
    ): ForwardOutcome {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "以文件分享完整字幕（${format.label}）").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            context.startActivity(chooser)
            ForwardOutcome.SentAsFile(AiTarget.SYSTEM_SHARE, outFile)
        }.getOrElse {
            ForwardOutcome.Failed("无法打开文件分享菜单：${it.message}")
        }
    }

    private fun forwardPayloadText(payload: String, target: AiTarget): ForwardOutcome = when (target) {
        AiTarget.CLIPBOARD -> {
            copyPlainText(payload, label = "VideoTranscript", showToast = true)
            ForwardOutcome.CopiedToClipboard
        }
        AiTarget.SYSTEM_SHARE -> {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, payload)
            }
            val chooser = Intent.createChooser(shareIntent, "发送字幕给 AI 或其他应用").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                context.startActivity(chooser)
                ForwardOutcome.OpenedSystemShare
            }.getOrElse {
                ForwardOutcome.Failed("无法打开系统分享菜单：${it.message}")
            }
        }
        AiTarget.DOUBAO,
        AiTarget.QIANWEN,
        AiTarget.DEEPSEEK_APP,
        AiTarget.YUANBAO,
        AiTarget.KIMI,
        AiTarget.CHATGPT,
        AiTarget.GEMINI,
        AiTarget.CLAUDE,
        AiTarget.GROK,
        AiTarget.NOTEBOOKLM,
        -> forwardToAiApp(payload, target)
    }

    private fun forwardToAiApp(payload: String, target: AiTarget): ForwardOutcome {
        if (!isTargetInstalled(target)) {
            Toast.makeText(
                context,
                "未安装 ${target.displayName}，请先安装或在设置中切换默认目标",
                Toast.LENGTH_LONG,
            ).show()
            return ForwardOutcome.TargetNotInstalled(target)
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, payload)
            setPackage(target.packageName)
            when (target) {
                AiTarget.CHATGPT ->
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                AiTarget.CLAUDE ->
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    )
                else -> addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        if (sendIntent.resolveActivity(context.packageManager) != null) {
            return runCatching {
                context.startActivity(sendIntent)
                ForwardOutcome.SentDirectly(target)
            }.getOrElse {
                fallbackCopyAndOpen(payload, target)
            }
        }

        return fallbackCopyAndOpen(payload, target)
    }

    private fun fallbackCopyAndOpen(payload: String, target: AiTarget): ForwardOutcome {
        copyPlainText(payload, label = target.displayName, showToast = false)
        val launchIntent = context.packageManager.getLaunchIntentForPackage(target.packageName)
            ?: return ForwardOutcome.Failed("已复制字幕，但无法启动 ${target.displayName}")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            Toast.makeText(
                context,
                "${target.displayName} 暂不支持直接接收分享文本，已复制全文到剪贴板，请直接粘贴",
                Toast.LENGTH_LONG,
            ).show()
            ForwardOutcome.CopiedAndOpenedApp(target)
        }.getOrElse {
            ForwardOutcome.Failed("已复制字幕，但打开 ${target.displayName} 失败：${it.message}")
        }
    }

    /**
     * YouTube extraction fallback path (V1.1 Section 7):
     * Copies the video URL and opens Gemini or NotebookLM (installed app or official web page)
     * without ever faking direct import or substituting summaries for original subtitles.
     */
    fun openYouTubeFallback(videoUrl: String, target: AiTarget): ForwardOutcome {
        copyPlainText(videoUrl, label = "YouTube Video Link", showToast = false)
        if (target.packageName.isNotBlank() && isTargetInstalled(target)) {
            val launch = context.packageManager.getLaunchIntentForPackage(target.packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching {
                    context.startActivity(launch)
                    Toast.makeText(
                        context,
                        "已复制视频链接并打开 ${target.displayName}，请在应用中手动粘贴链接",
                        Toast.LENGTH_LONG,
                    ).show()
                    return ForwardOutcome.CopiedAndOpenedApp(target)
                }
            }
        }
        val fallbackWeb = target.webFallbackUrl.ifBlank { "https://notebooklm.google.com" }
        return runCatching {
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackWeb)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(browserIntent)
            Toast.makeText(
                context,
                "已复制视频链接，正在浏览器打开 ${target.displayName}，请手动粘贴链接",
                Toast.LENGTH_LONG,
            ).show()
            ForwardOutcome.OpenedWebFallback(target, fallbackWeb)
        }.getOrElse {
            ForwardOutcome.CopiedToClipboard
        }
    }

    fun exportAndShareFile(result: TranscriptResult, format: ExportFormat): Result<File> = runCatching {
        val content = TranscriptExporter.export(result, format)
        val exportDir = prepareExportDir()
        val safeTitle = sanitizeExportSegment(result.videoId)
        val safeLang = sanitizeExportSegment(result.languageCode.ifBlank { "default" })
        val ext = if (format == ExportFormat.RAW) result.rawFormat.extension else format.extension
        val outFile = File(exportDir, "${safeTitle}_${safeLang}.$ext")
        outFile.writeText(content, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, result.title)
            clipData = ClipData.newRawUri(result.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "导出字幕（${format.label}）").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        outFile
    }

    /**
     * Optional lossless chunked export for extraordinarily long multi-hour transcripts
     * when a target AI cannot process the entire text in a single message.
     */
    fun exportChunkedFiles(
        result: TranscriptResult,
        maxCharsPerPart: Int = 18_000,
    ): Result<List<File>> = runCatching {
        val chunks = ChunkedTranscriptSplitter.split(
            title = result.title.ifBlank { result.videoId },
            canonicalUrl = result.canonicalUrl,
            fullCleanText = result.cleanText,
            maxCharsPerPart = maxCharsPerPart,
        )
        val rootExport = prepareExportDir()
        val safeTask = sanitizeExportSegment(result.taskId.take(8))
        val exportDir = File(rootExport, "chunks_$safeTask").apply { mkdirs() }
        val safeId = sanitizeExportSegment(result.videoId)
        val safeLang = sanitizeExportSegment(result.languageCode.ifBlank { "default" })
        val files = chunks.map { chunk ->
            File(exportDir, "${safeId}_${safeLang}_part${chunk.index}of${chunk.total}.md").apply {
                writeText(chunk.content, Charsets.UTF_8)
            }
        }
        val uris = ArrayList<Uri>(
            files.map { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) },
        )
        val clip = uris.firstOrNull()?.let { first ->
            ClipData.newRawUri(result.title, first).apply {
                for (i in 1 until uris.size) {
                    addItem(ClipData.Item(uris[i]))
                }
            }
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/markdown"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "${result.title} (共 ${files.size} 段)")
            if (clip != null) clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分段导出字幕（共 ${files.size} 个文件）").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        files
    }

    private fun prepareExportDir(): File {
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        runCatching {
            val cutoff = System.currentTimeMillis() - EXPORT_RETENTION_MS
            val entries = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
            entries.forEachIndexed { idx, f ->
                if (idx >= MAX_EXPORT_ENTRIES || f.lastModified() < cutoff) {
                    f.deleteRecursively()
                }
            }
        }
        return dir
    }

    private fun sanitizeExportSegment(raw: String): String {
        val cleaned = raw
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .take(80)
        return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") "export" else cleaned
    }

    companion object {
        const val LONG_TEXT_FILE_THRESHOLD = 60_000
        private const val MAX_EXPORT_ENTRIES = 30
        private const val EXPORT_RETENTION_MS = 24L * 60L * 60L * 1000L
    }
}
