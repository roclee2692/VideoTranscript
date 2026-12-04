package dev.videotranscript.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ExtractionScope(val id: String, val labelZh: String) {
    BOTH("both", "字幕 + 评论"),
    SUBTITLES_ONLY("subtitles_only", "仅字幕"),
    COMMENTS_ONLY("comments_only", "仅评论");

    companion object {
        fun fromId(id: String?): ExtractionScope =
            entries.firstOrNull { it.id == id } ?: BOTH
    }
}

@Serializable
enum class CommentSamplingMode(
    val id: String,
    val labelZh: String,
    val maxTotalComments: Int,
    val maxHotPages: Int,
    val maxLatestPages: Int,
    val maxSubReplyParents: Int,
) {
    FAST("fast", "快速 (50–100条)", 80, 3, 1, 8),
    STANDARD("standard", "标准 (200–500条)", 300, 10, 3, 20),
    DEEP("deep", "深度 (1000条)", 1000, 30, 8, 45);

    companion object {
        fun fromId(id: String?): CommentSamplingMode =
            entries.firstOrNull { it.id == id } ?: FAST
    }
}

@Serializable
enum class CommentSourceSort(val labelZh: String) {
    PINNED("作者置顶"),
    HOT("热门"),
    LATEST("最新"),
    SUB_REPLY("楼中楼"),
}

/**
 * Unified comment entity ported & expanded from CommentMiner `scrapers/base.py`
 * (https://github.com/roclee2692/comment-miner, author-authorized reuse).
 */
@Serializable
data class VideoComment(
    val commentId: String,
    val videoId: String,
    val author: String,
    val text: String,
    val likes: Int = 0,
    val replyCount: Int = 0,
    val parentId: String = "",
    val parentAuthor: String = "",
    val publishedAtSec: Long = 0L,
    val isPinned: Boolean = false,
    val isAuthor: Boolean = false,
    val sourceSort: CommentSourceSort = CommentSourceSort.HOT,
    val permalink: String = "",
    val curationScore: Double = 0.0,
    val curationTags: List<String> = emptyList(),
)

@Serializable
enum class CommentFetchStatus(val labelZh: String) {
    SUCCESS("已采集"),
    PARTIAL("部分采集"),
    DISABLED_OR_EMPTY("无评论或已关闭"),
    FAILED("采集失败"),
    NOT_REQUESTED("未请求"),
}

@Serializable
data class CommentCollection(
    val platform: VideoPlatform,
    val videoId: String,
    val samplingMode: CommentSamplingMode = CommentSamplingMode.FAST,
    val sourceMethod: String = "",
    val status: CommentFetchStatus = CommentFetchStatus.NOT_REQUESTED,
    val statusNote: String = "",
    val rawFetchedCount: Int = 0,
    val filteredCount: Int = 0,
    val rawComments: List<VideoComment> = emptyList(),
    val curatedComments: List<VideoComment> = emptyList(),
    val fetchedAtMs: Long = System.currentTimeMillis(),
)

data class CommentFetchRequest(
    val link: ResolvedVideoLink,
    val samplingMode: CommentSamplingMode = CommentSamplingMode.FAST,
    val customMaxCount: Int? = null,
    val knownAid: Long? = null,
    val onProgress: (String) -> Unit = {},
) {
    val effectiveMaxCount: Int
        get() = (customMaxCount ?: samplingMode.maxTotalComments).coerceIn(20, 3000)
}

interface CommentProvider {
    fun supports(platform: VideoPlatform): Boolean
    suspend fun fetchComments(request: CommentFetchRequest): CommentCollection
}

/**
 * Unified video context combining metadata, timestamped subtitles, comments, and user viewing purpose.
 */
@Serializable
data class VideoContext(
    val platform: VideoPlatform,
    val videoId: String,
    val pageNumber: Int = 1,
    val canonicalUrl: String,
    val title: String,
    val description: String = "",
    val author: String = "",
    val tags: List<String> = emptyList(),
    val videoDurationMs: Long? = null,
    val transcript: TranscriptResult? = null,
    val comments: CommentCollection? = null,
    val viewingPurpose: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    val videoKey: String get() = "${platform.name}:$videoId:p$pageNumber"
    val hasTranscript: Boolean get() = transcript != null && transcript.cleanText.isNotBlank()
    val hasComments: Boolean get() = comments != null &&
        (comments.curatedComments.isNotEmpty() || comments.rawComments.isNotEmpty())
}

@Serializable
enum class LlmProviderPreset(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val supportsThinkingToggle: Boolean = false,
    val isFreeTierFriendly: Boolean = false,
    val noteZh: String = "",
) {
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek API (推荐)",
        defaultBaseUrl = "https://api.deepseek.com",
        defaultModel = "deepseek-flash",
        supportsThinkingToggle = true,
        isFreeTierFriendly = false,
        noteZh = "默认 deepseek-flash（DeepSeek-V4.1-Flash），低成本高速度，深度模式可手动开启思考模式",
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter (含免费/OAuth)",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "openrouter/free",
        supportsThinkingToggle = false,
        isFreeTierFriendly = true,
        noteZh = "支持官方 OAuth PKCE 一键登录，含 openrouter/free 每日免费额度",
    ),
    GEMINI_OPENAI(
        id = "gemini_openai",
        displayName = "Google Gemini (OpenAI兼容)",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-2.5-flash-lite",
        supportsThinkingToggle = false,
        isFreeTierFriendly = true,
        noteZh = "Google AI Studio 提供免费额度，支持动态拉取最新 Flash-Lite 模型",
    ),
    SILICONFLOW(
        id = "siliconflow",
        displayName = "硅基流动 SiliconFlow",
        defaultBaseUrl = "https://api.siliconflow.cn/v1",
        defaultModel = "THUDM/GLM-Z1-9B-0414",
        supportsThinkingToggle = false,
        isFreeTierFriendly = true,
        noteZh = "国内直连，提供 GLM-Z1-9B 等免费轻量模型",
    ),
    QWEN_DASHSCOPE(
        id = "qwen_dashscope",
        displayName = "阿里千问 DashScope",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultModel = "qwen-flash",
        supportsThinkingToggle = false,
        isFreeTierFriendly = false,
        noteZh = "阿里云百炼 OpenAI 兼容接口",
    ),
    VOLCENGINE(
        id = "volcengine",
        displayName = "火山方舟 / 豆包 API",
        defaultBaseUrl = "https://ark.cn-beijing.volces.com/api/v3",
        defaultModel = "doubao-seed-1-6-flash",
        supportsThinkingToggle = false,
        isFreeTierFriendly = true,
        noteZh = "新用户含免费试用额度，模型名可填推理接入点 ID",
    ),
    OLLAMA(
        id = "ollama",
        displayName = "Ollama 本地模型",
        defaultBaseUrl = "http://127.0.0.1:11434/v1",
        defaultModel = "qwen3:8b",
        supportsThinkingToggle = false,
        isFreeTierFriendly = true,
        noteZh = "局域网或本机零 API 费用（无需填写 API Key）",
    ),
    CUSTOM(
        id = "custom",
        displayName = "自定义 OpenAI 兼容",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        supportsThinkingToggle = false,
        isFreeTierFriendly = false,
        noteZh = "可接入任意 OpenAI Compatible 服务",
    );

    companion object {
        fun fromId(id: String?): LlmProviderPreset =
            entries.firstOrNull { it.id == id } ?: DEEPSEEK
    }
}

@Serializable
enum class AnalysisMode(val id: String, val labelZh: String) {
    QUICK("quick", "快速分析"),
    DEEP("deep", "深度分析");

    companion object {
        fun fromId(id: String?): AnalysisMode =
            entries.firstOrNull { it.id == id } ?: QUICK
    }
}

@Serializable
enum class ClickbaitVerdict(val labelZh: String) {
    CONSISTENT("标题与内容基本一致"),
    SLIGHT_EXAGGERATION("存在一定夸大"),
    SEVERE_CLICKBAIT("疑似严重标题党"),
    INSUFFICIENT_EVIDENCE("信息不足，无法判断");

    companion object {
        fun fromRaw(raw: String?): ClickbaitVerdict {
            val s = raw.orEmpty().trim().uppercase()
            return when {
                s == "CONSISTENT" || s.contains("一致") -> CONSISTENT
                s == "SEVERE_CLICKBAIT" || s.contains("严重标题党") -> SEVERE_CLICKBAIT
                s == "SLIGHT_EXAGGERATION" || s.contains("夸大") -> SLIGHT_EXAGGERATION
                else -> INSUFFICIENT_EVIDENCE
            }
        }
    }
}

@Serializable
enum class WatchDecision(val labelZh: String) {
    WATCH_FULL("值得完整观看"),
    WATCH_KEY_SEGMENTS("建议只看关键片段"),
    READ_SUMMARY_ONLY("阅读总结即可"),
    SKIP_MISMATCH("与观看目的不符，建议跳过"),
    INSUFFICIENT_INFO("信息不足，无法可靠判断");

    companion object {
        fun fromRaw(raw: String?): WatchDecision {
            val s = raw.orEmpty().trim().uppercase()
            return when {
                s == "WATCH_FULL" || s.contains("完整观看") -> WATCH_FULL
                s == "WATCH_KEY_SEGMENTS" || s.contains("关键片段") -> WATCH_KEY_SEGMENTS
                s == "READ_SUMMARY_ONLY" || s.contains("阅读总结") -> READ_SUMMARY_ONLY
                s == "SKIP_MISMATCH" || s.contains("跳过") || s.contains("不符") -> SKIP_MISMATCH
                else -> INSUFFICIENT_INFO
            }
        }
    }
}

@Serializable
data class KeySegmentRecommendation(
    val startSec: Long,
    val endSec: Long,
    val startLabel: String,
    val endLabel: String,
    val topic: String,
    val reason: String,
    val verifiedAgainstTranscript: Boolean = true,
    val jumpUrl: String = "",
)

@Serializable
data class CommentCitation(
    val commentId: String = "",
    val author: String = "",
    val likes: Int = 0,
    val quote: String = "",
    val note: String = "",
)

@Serializable
data class CommentAnalysisSection(
    val mainstreamViews: List<String> = emptyList(),
    val controversies: List<String> = emptyList(),
    val knowledgeSupplements: List<String> = emptyList(),
    val potentialErrors: List<String> = emptyList(),
    val userExperiences: List<String> = emptyList(),
    val featuredCitations: List<CommentCitation> = emptyList(),
)

@Serializable
data class VideoAnalysisReport(
    val cacheKey: String,
    val videoKey: String,
    val mode: AnalysisMode,
    val viewingPurpose: String = "",
    val modelUsed: String = "",
    val promptVersion: String = PROMPT_VERSION,
    val hasTranscript: Boolean = true,
    val hasComments: Boolean = false,
    val oneLineSummary: String = "",
    val corePoints: List<String> = emptyList(),
    val keyConclusions: List<String> = emptyList(),
    val factsAndLogic: String = "",
    val informationGain: String = "",
    val unansweredQuestions: List<String> = emptyList(),
    val commentSummary: CommentAnalysisSection = CommentAnalysisSection(),
    val clickbaitVerdict: ClickbaitVerdict = ClickbaitVerdict.INSUFFICIENT_EVIDENCE,
    val clickbaitReason: String = "",
    val clickbaitEvidence: List<String> = emptyList(),
    val visualLimitationNote: String = "",
    val purposeMatchSummary: String = "",
    val watchDecision: WatchDecision = WatchDecision.INSUFFICIENT_INFO,
    val watchDecisionReason: String = "",
    val suggestedWatchMinutes: Int? = null,
    val keySegments: List<KeySegmentRecommendation> = emptyList(),
    val uncertainties: List<String> = emptyList(),
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val fromCache: Boolean = false,
    val generatedAtMs: Long = System.currentTimeMillis(),
) {
    companion object {
        const val PROMPT_VERSION = "v2.0"
    }
}

@Serializable
data class VideoQaTurn(
    val question: String,
    val answer: String,
    val citedTimestamps: List<String> = emptyList(),
    val modelUsed: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
)

@Serializable
data class LlmUsageStats(
    val todayDateIso: String = "",
    val todayRequests: Int = 0,
    val todayPromptTokens: Int = 0,
    val todayCompletionTokens: Int = 0,
    val totalRequests: Int = 0,
)
