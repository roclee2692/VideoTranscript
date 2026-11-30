package dev.videotranscript.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class EngineChannel(
    val id: String,
    val labelZh: String,
    val releaseApiUrl: String,
) {
    STABLE(
        id = "stable",
        labelZh = "稳定版 (Stable)",
        releaseApiUrl = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest",
    ),
    NIGHTLY(
        id = "nightly",
        labelZh = "测试版 (Nightly)",
        releaseApiUrl = "https://api.github.com/repos/yt-dlp/yt-dlp-nightly-builds/releases/latest",
    );

    companion object {
        fun fromId(id: String?): EngineChannel =
            entries.firstOrNull { it.id == id } ?: STABLE
    }
}

@Serializable
data class EngineStatus(
    val currentVersion: String,
    val bundledVersion: String,
    val channel: EngineChannel = EngineChannel.STABLE,
    val isCustomUpdated: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val lastError: String? = null,
)

sealed interface EngineUpdateResult {
    data class AlreadyUpToDate(val version: String) : EngineUpdateResult
    data class Updated(
        val fromVersion: String,
        val toVersion: String,
        val sha256: String,
    ) : EngineUpdateResult
    data class Failed(
        val reason: String,
        val preservedVersion: String,
        val diagnostic: DiagnosticInfo,
    ) : EngineUpdateResult
}

@Serializable
enum class AiTarget(
    val id: String,
    val displayName: String,
    val packageName: String,
    val webFallbackUrl: String = "",
    val isDomestic: Boolean = false,
) {
    // Domestic Android native AI apps (package names verified on Redmi K80 Android 16)
    DOUBAO("doubao", "豆包", "com.larus.nova", "https://www.doubao.com", true),
    QIANWEN("qianwen", "千问", "com.aliyun.tongyi", "https://tongyi.aliyun.com", true),
    DEEPSEEK_APP("deepseek_app", "DeepSeek", "com.deepseek.chat", "https://chat.deepseek.com", true),
    YUANBAO("yuanbao", "腾讯元宝", "com.tencent.hunyuan.app.chat", "https://yuanbao.tencent.com", true),
    KIMI("kimi", "Kimi", "com.moonshot.kimichat", "https://kimi.moonshot.cn", true),

    // International Android native AI apps
    CHATGPT("chatgpt", "ChatGPT", "com.openai.chatgpt", "https://chatgpt.com", false),
    GEMINI("gemini", "Gemini", "com.google.android.apps.bard", "https://gemini.google.com", false),
    CLAUDE("claude", "Claude", "com.anthropic.claude", "https://claude.ai", false),
    GROK("grok", "Grok", "ai.x.grok", "https://grok.com", false),
    NOTEBOOKLM("notebooklm", "NotebookLM", "com.google.android.apps.labs.language.tailwind", "https://notebooklm.google.com", false),

    // System fallbacks
    SYSTEM_SHARE("system_share", "系统分享菜单", "", "", false),
    CLIPBOARD("clipboard", "仅复制到剪贴板", "", "", false);

    companion object {
        fun fromId(id: String?): AiTarget =
            entries.firstOrNull { it.id == id } ?: CHATGPT
    }
}

@Serializable
enum class WorkMode(val id: String, val labelZh: String) {
    PREVIEW("preview", "预览模式"),
    AUTO_FORWARD("auto_forward", "自动转发模式");

    companion object {
        fun fromId(id: String?): WorkMode =
            entries.firstOrNull { it.id == id } ?: PREVIEW
    }
}

@Serializable
enum class ThemeMode(val id: String, val labelZh: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色"),
    AMOLED("amoled", "AMOLED 纯黑");

    companion object {
        fun fromId(id: String?): ThemeMode =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

@Serializable
data class UserSettings(
    val workMode: WorkMode = WorkMode.PREVIEW,
    val defaultAiTarget: AiTarget = AiTarget.CHATGPT,
    val promptEnabled: Boolean = true,
    val customPrompt: String = DEFAULT_V2_ANALYSIS_PROMPT,
    val preferredLanguage: String = "",
    val engineChannel: EngineChannel = EngineChannel.STABLE,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val saveHistory: Boolean = true,
    val preferFileShareForLongText: Boolean = true,
    // V2: Comment extraction, viewing purpose & BYOK AI analysis settings
    val extractionScope: ExtractionScope = ExtractionScope.BOTH,
    val autoAnalyzeAfterExtract: Boolean = false,
    val commentSamplingMode: CommentSamplingMode = CommentSamplingMode.FAST,
    val defaultViewingPurpose: String = "",
    val aiAnalysisEnabled: Boolean = true,
    val llmProviderPreset: LlmProviderPreset = LlmProviderPreset.DEEPSEEK,
    val llmBaseUrl: String = LlmProviderPreset.DEEPSEEK.defaultBaseUrl,
    val llmModel: String = LlmProviderPreset.DEEPSEEK.defaultModel,
    val llmThinkingEnabled: Boolean = false,
    val llmMaxOutputTokens: Int = 2048,
    val llmDailyRequestLimit: Int = 50,
    val defaultAnalysisMode: AnalysisMode = AnalysisMode.QUICK,
    // V3: Library, Templates & Auto-Cleanup settings
    val defaultTemplateId: String = "default_comprehensive",
    val librarySortOrder: LibrarySortOrder = LibrarySortOrder.RECENT_EXTRACTED,
    val autoCleanupPolicy: AutoCleanupPolicy = AutoCleanupPolicy(),
) {
    companion object {
        const val DEFAULT_PROMPT =
            "请基于以下视频完整字幕，总结核心观点、论证逻辑、重要事实及值得核查的内容。"

        const val DEFAULT_V2_ANALYSIS_PROMPT = AnalysisTemplate.DEFAULT_COMPREHENSIVE_PROMPT
    }
}
