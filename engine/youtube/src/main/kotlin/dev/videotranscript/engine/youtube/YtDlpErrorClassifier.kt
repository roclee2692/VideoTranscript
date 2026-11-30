package dev.videotranscript.engine.youtube

import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.LogRedactor
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.VideoPlatform

/**
 * Accurately maps yt-dlp stderr and HTTP errors into the 7 user-facing error categories
 * without lumping every failure into "client version expired".
 */
object YtDlpErrorClassifier {

    fun classify(
        stderr: String,
        url: String,
        engineVersion: String,
        httpCode: Int? = null,
    ): SubtitleExtractionException {
        val lower = stderr.lowercase()
        val type = when {
            lower.contains("sign in to confirm your age") ||
                lower.contains("members-only") ||
                lower.contains("join this channel to get access") ||
                lower.contains("requires payment") ||
                lower.contains("login required") -> SubtitleErrorType.AUTH_REQUIRED

            lower.contains("not a bot") ||
                lower.contains("confirm you're not a bot") ||
                lower.contains("confirm you’re not a bot") ||
                lower.contains("http error 429") ||
                lower.contains("too many requests") ||
                httpCode == 429 -> SubtitleErrorType.PLATFORM_RATE_LIMITED

            lower.contains("authentication") -> SubtitleErrorType.AUTH_REQUIRED

            lower.contains("private video") ||
                lower.contains("video unavailable") ||
                lower.contains("this video is unavailable") ||
                lower.contains("has been removed") ||
                lower.contains("is not available in your country") ||
                lower.contains("premieres in") ||
                lower.contains("live event will begin") ||
                httpCode == 404 || httpCode == 410 -> SubtitleErrorType.VIDEO_UNAVAILABLE

            lower.contains("unsupported url") ||
                lower.contains("is not a valid url") -> SubtitleErrorType.UNRECOGNIZED_LINK

            lower.contains("unable to download webpage") ||
                lower.contains("connection timed out") ||
                lower.contains("timed out") ||
                lower.contains("temporary failure in name resolution") ||
                lower.contains("failed to resolve") ||
                lower.contains("nodename nor servname") ||
                lower.contains("connectionreseterror") ||
                lower.contains("sslerror") ||
                lower.contains("proxyerror") ||
                lower.contains("network is unreachable") -> SubtitleErrorType.NETWORK_ERROR

            else -> SubtitleErrorType.ENGINE_FAILURE
        }

        val lastMeaningfulLine = stderr.lines()
            .map { it.trim() }
            .lastOrNull { it.isNotEmpty() }
            ?.take(260)
            .orEmpty()

        val message = when (type) {
            SubtitleErrorType.PLATFORM_RATE_LIMITED ->
                "YouTube 触发限流或人机验证（如代理节点被风控），请切换网络节点、稍后重试或导入可选 Cookie。"
            SubtitleErrorType.AUTH_REQUIRED ->
                "该 YouTube 视频受年龄或会员权限限制，需授权账号后访问。"
            SubtitleErrorType.VIDEO_UNAVAILABLE ->
                "该 YouTube 视频不可访问、已设为私密或已删除。"
            SubtitleErrorType.NETWORK_ERROR ->
                "连接 YouTube 失败，请检查网络连接或代理配置。"
            SubtitleErrorType.UNRECOGNIZED_LINK ->
                "无法识别该 YouTube 视频链接。"
            SubtitleErrorType.NO_SUBTITLES ->
                "该视频未提供可用字幕。"
            SubtitleErrorType.ENGINE_FAILURE ->
                "yt-dlp 解析引擎执行失败，请在设置中更新引擎至最新版本后重试。"
        }

        return SubtitleExtractionException(
            errorType = type,
            userMessage = message,
            diagnostic = DiagnosticInfo(
                errorType = type,
                platform = VideoPlatform.YOUTUBE,
                sanitizedUrl = LogRedactor.describeUrl(url),
                engineVersion = "yt-dlp $engineVersion",
                httpCode = httpCode,
                detail = LogRedactor.redact(lastMeaningfulLine.ifBlank { stderr.take(260) }),
            ),
        )
    }
}
