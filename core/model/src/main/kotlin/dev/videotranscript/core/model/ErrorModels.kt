package dev.videotranscript.core.model

import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
enum class SubtitleErrorType(val titleZh: String, val guidanceZh: String) {
    UNRECOGNIZED_LINK(
        titleZh = "链接无法识别",
        guidanceZh = "请确认输入包含有效的 Bilibili 或 YouTube 视频链接（支持 b23.tv、bili2233.cn、BV/AV 号、youtu.be、Shorts 等）。",
    ),
    NETWORK_ERROR(
        titleZh = "网络连接失败",
        guidanceZh = "请检查网络连接、代理设置或稍后重试。",
    ),
    VIDEO_UNAVAILABLE(
        titleZh = "视频不可访问",
        guidanceZh = "该视频可能已被删除、设为私密、仅限地区访问或链接已失效。",
    ),
    NO_SUBTITLES(
        titleZh = "视频无字幕",
        guidanceZh = "平台未提供该视频的人工或自动字幕，本工具不会用简介、弹幕或摘要冒充完整字幕。",
    ),
    AUTH_REQUIRED(
        titleZh = "账户授权不足",
        guidanceZh = "平台要求登录后才能访问该视频的字幕轨道，可在「设置 → 平台授权」中配置可选 Cookie（本地 Keystore 加密存储）。",
    ),
    PLATFORM_RATE_LIMITED(
        titleZh = "平台限流或风控拦截",
        guidanceZh = "平台触发了频率限制或人机验证（如 YouTube 机器人验证 / HTTP 412 / 429），请切换网络节点、稍后重试或配置可选 Cookie。",
    ),
    ENGINE_FAILURE(
        titleZh = "解析引擎异常",
        guidanceZh = "请前往「设置 → 引擎管理」检查并更新 yt-dlp 解析引擎至最新版本后重试。",
    ),
}

@Serializable
data class DiagnosticInfo(
    val errorType: SubtitleErrorType,
    val platform: VideoPlatform? = null,
    val sanitizedUrl: String = "",
    val engineVersion: String = "",
    val httpCode: Int? = null,
    val detail: String = "",
    val timestampIso: String = Instant.now().toString(),
) {
    fun toCopyableReport(): String = buildString {
        appendLine("=== VideoTranscript 脱敏诊断信息 ===")
        appendLine("时间: $timestampIso")
        appendLine("错误类型: ${errorType.name} (${errorType.titleZh})")
        platform?.let { appendLine("平台: ${it.displayName}") }
        if (sanitizedUrl.isNotBlank()) appendLine("目标链接(已脱敏): ${LogRedactor.redact(sanitizedUrl)}")
        if (engineVersion.isNotBlank()) appendLine("解析引擎: $engineVersion")
        httpCode?.let { appendLine("HTTP 状态码: $it") }
        if (detail.isNotBlank()) appendLine("详细原因(已脱敏): ${LogRedactor.redact(detail)}")
    }.trim()
}

class SubtitleExtractionException(
    val errorType: SubtitleErrorType,
    val userMessage: String = errorType.titleZh,
    val diagnostic: DiagnosticInfo = DiagnosticInfo(errorType = errorType, detail = userMessage),
    cause: Throwable? = null,
) : Exception(userMessage, cause)
