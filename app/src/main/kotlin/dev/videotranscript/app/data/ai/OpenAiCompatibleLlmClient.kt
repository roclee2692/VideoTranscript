/*
 * Unified OpenAI-Compatible LLM HTTP client ported & expanded from CommentMiner `llm/client.py`
 * (https://github.com/roclee2692/comment-miner, author-authorized reuse), plus official
 * OpenRouter OAuth PKCE (S256) support.
 */
package dev.videotranscript.app.data.ai

import dev.videotranscript.core.model.LlmProviderPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        },
    )
}

private fun JsonElement?.asStringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

private fun JsonElement?.asIntOrNull(): Int? = (this as? JsonPrimitive)?.intOrNull

private fun extractMessageText(element: JsonElement?): String = when (element) {
    is JsonPrimitive -> element.contentOrNull.orEmpty().trim()
    is JsonArray -> element.mapNotNull { part ->
        when (part) {
            is JsonPrimitive -> part.contentOrNull
            is JsonObject -> part["text"].asStringOrNull()
            else -> null
        }
    }.joinToString("").trim()
    else -> ""
}

data class LlmRequestConfig(
    val preset: LlmProviderPreset = LlmProviderPreset.DEEPSEEK,
    val baseUrl: String = preset.defaultBaseUrl,
    val apiKey: String = "",
    val model: String = preset.defaultModel,
    val temperature: Double = 0.2,
    val maxOutputTokens: Int = 2048,
    val thinkingEnabled: Boolean = false,
    val expectJsonObject: Boolean = true,
)

data class LlmResponse(
    val content: String,
    val modelUsed: String,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
)

enum class LlmErrorCode {
    MISSING_API_KEY,
    UNAUTHORIZED,
    QUOTA_OR_BALANCE_EXCEEDED,
    RATE_LIMITED,
    MODEL_NOT_FOUND,
    NETWORK_ERROR,
    INVALID_RESPONSE,
    BUDGET_LIMIT_REACHED,
}

class LlmException(
    val code: LlmErrorCode,
    override val message: String,
    val httpCode: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

interface LlmGateway {
    suspend fun chatCompletion(
        config: LlmRequestConfig,
        systemPrompt: String,
        userPrompt: String,
    ): LlmResponse

    suspend fun fetchModels(config: LlmRequestConfig, freeOnly: Boolean = false): List<String>

    suspend fun testConnection(config: LlmRequestConfig): String
}

class OpenAiCompatibleLlmClient(
    private val httpClient: OkHttpClient = defaultClient(),
    private val maxRetries: Int = 2,
) : LlmGateway {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun chatCompletion(
        config: LlmRequestConfig,
        systemPrompt: String,
        userPrompt: String,
    ): LlmResponse {
        val baseUrl = config.baseUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) {
            throw LlmException(LlmErrorCode.INVALID_RESPONSE, "API Base URL 不能为空")
        }
        if (config.model.isBlank()) {
            throw LlmException(LlmErrorCode.MODEL_NOT_FOUND, "模型名称不能为空")
        }
        if (config.preset != LlmProviderPreset.OLLAMA && config.apiKey.isBlank()) {
            throw LlmException(
                LlmErrorCode.MISSING_API_KEY,
                "尚未配置 ${config.preset.displayName} 的 API Key。请在「设置 → AI 模型配置」填写，或直接转发到手机已安装的原生 AI 应用。",
            )
        }

        val endpointUrl = resolveChatCompletionsUrl(baseUrl)
        val effectiveMaxTokens = when {
            config.thinkingEnabled -> config.maxOutputTokens.coerceAtLeast(16384).coerceAtMost(32768)
            config.expectJsonObject -> config.maxOutputTokens.coerceAtLeast(6144).coerceAtMost(8192)
            else -> config.maxOutputTokens.coerceIn(16, 16384)
        }
        val initialUseJsonFormat = config.expectJsonObject &&
            !config.thinkingEnabled &&
            config.preset != LlmProviderPreset.OLLAMA

        return try {
            executeChatRequest(
                endpointUrl = endpointUrl,
                baseUrl = baseUrl,
                config = config,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = effectiveMaxTokens,
                thinkingEnabled = config.thinkingEnabled,
                useJsonFormat = initialUseJsonFormat,
            )
        } catch (e: LlmException) {
            val shouldFallbackPlain = e.code == LlmErrorCode.INVALID_RESPONSE &&
                (initialUseJsonFormat || config.thinkingEnabled) &&
                (
                    e.message.contains("空内容") ||
                        (e.httpCode == 400 && (e.message.contains("response_format", true) || e.message.contains("thinking", true) || e.message.contains("json", true)))
                    )
            if (!shouldFallbackPlain) throw e
            // Self-healing fallback: DeepSeek & some OpenAI-compatible models can return empty/whitespace content
            // when `response_format=json_object` or thinking mode is enabled; retry once in plain mode and let
            // VideoAnalyzer's JSON extractor parse the structured output.
            executeChatRequest(
                endpointUrl = endpointUrl,
                baseUrl = baseUrl,
                config = config,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = maxOf(effectiveMaxTokens, 4096),
                thinkingEnabled = false,
                useJsonFormat = false,
            )
        }
    }

    private suspend fun executeChatRequest(
        endpointUrl: String,
        baseUrl: String,
        config: LlmRequestConfig,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        thinkingEnabled: Boolean,
        useJsonFormat: Boolean,
    ): LlmResponse {
        val payloadObj = buildJsonObject {
            put("model", config.model)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", userPrompt)
                        },
                    )
                },
            )
            put("max_tokens", maxTokens)
            if (!(config.preset == LlmProviderPreset.DEEPSEEK && thinkingEnabled)) {
                put("temperature", config.temperature)
            }
            if (config.preset == LlmProviderPreset.DEEPSEEK) {
                put(
                    "thinking",
                    buildJsonObject {
                        put("type", if (thinkingEnabled) "enabled" else "disabled")
                    },
                )
            }
            if (useJsonFormat) {
                put(
                    "response_format",
                    buildJsonObject {
                        put("type", "json_object")
                    },
                )
            }
        }

        var lastNetworkError: Throwable? = null
        for (attempt in 0..maxRetries) {
            try {
                return withContext(Dispatchers.IO) {
                    val reqBuilder = Request.Builder()
                        .url(endpointUrl)
                        .post(payloadObj.toString().toRequestBody(jsonMediaType))
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "VideoTranscript-Android/2.0")
                    if (config.apiKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer ${config.apiKey}")
                    }
                    if (config.preset == LlmProviderPreset.OPENROUTER || baseUrl.contains("openrouter.ai")) {
                        reqBuilder.header("HTTP-Referer", "https://github.com/roclee2692/VideoTranscript")
                        reqBuilder.header("X-Title", "VideoTranscript")
                    }

                    httpClient.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                        val bodyStr = resp.body?.string().orEmpty()
                        when (resp.code) {
                            401 -> throw LlmException(
                                LlmErrorCode.UNAUTHORIZED,
                                "API Key 无效或未授权 (HTTP 401)，请核对设置中的 Key",
                                401,
                            )
                            402 -> throw LlmException(
                                LlmErrorCode.QUOTA_OR_BALANCE_EXCEEDED,
                                "当前模型免费额度或账户余额不足 (HTTP 402)。为防止未经授权扣费，已停止调用；请切换其他免费模型或手动充值。",
                                402,
                            )
                            404 -> throw LlmException(
                                LlmErrorCode.MODEL_NOT_FOUND,
                                "模型「${config.model}」不存在或接口地址错误 (HTTP 404)，请检查模型名称或动态拉取模型列表",
                                404,
                            )
                            429 -> throw LlmException(
                                LlmErrorCode.RATE_LIMITED,
                                "模型请求触发限流或免费额度暂满 (HTTP 429)。已停止调用（不会擅自切至付费模型），请稍后重试或切换其他免费模型。",
                                429,
                            )
                        }
                        if (!resp.isSuccessful) {
                            throw LlmException(
                                LlmErrorCode.INVALID_RESPONSE,
                                "模型服务返回 HTTP ${resp.code}：${extractApiError(bodyStr)}",
                                resp.code,
                            )
                        }

                        val root = runCatching { json.parseToJsonElement(bodyStr).jsonObject }.getOrNull()
                            ?: throw LlmException(
                                LlmErrorCode.INVALID_RESPONSE,
                                "模型返回了无效 JSON：${bodyStr.take(180)}",
                            )

                        root["error"]?.takeUnless { it is JsonNull }?.let { errEl ->
                            throw LlmException(
                                LlmErrorCode.INVALID_RESPONSE,
                                "模型接口错误：${errEl.toString().take(200)}",
                            )
                        }

                        val choices = root["choices"] as? JsonArray
                        val firstChoice = choices?.firstOrNull() as? JsonObject
                        val finishReason = firstChoice?.get("finish_reason").asStringOrNull().orEmpty()
                        val messageObj = firstChoice?.get("message") as? JsonObject
                        val rawContent = extractMessageText(messageObj?.get("content"))
                        val reasoningContent = extractMessageText(messageObj?.get("reasoning_content"))
                        val content = rawContent.ifBlank {
                            if (config.expectJsonObject && reasoningContent.contains('{') && reasoningContent.contains('}')) {
                                reasoningContent
                            } else {
                                ""
                            }
                        }
                        if (content.isBlank()) {
                            val detail = buildString {
                                if (finishReason.isNotBlank()) append("finish_reason=$finishReason")
                                if (reasoningContent.isNotBlank()) {
                                    if (isNotEmpty()) append(", ")
                                    append("reasoning=${reasoningContent.length}字符")
                                }
                            }
                            throw LlmException(
                                LlmErrorCode.INVALID_RESPONSE,
                                if (detail.isNotBlank()) {
                                    "模型返回了空内容（$detail），请重试或更换模型"
                                } else {
                                    "模型返回了空内容，请重试或更换模型"
                                },
                            )
                        }

                        val usageObj = root["usage"] as? JsonObject
                        val promptTok = usageObj?.get("prompt_tokens").asIntOrNull() ?: 0
                        val compTok = usageObj?.get("completion_tokens").asIntOrNull() ?: 0
                        val actualModel = root["model"].asStringOrNull() ?: config.model

                        LlmResponse(
                            content = content,
                            modelUsed = actualModel,
                            promptTokens = promptTok,
                            completionTokens = compTok,
                        )
                    }
                }
            } catch (e: LlmException) {
                throw e
            } catch (e: IOException) {
                lastNetworkError = e
                if (attempt < maxRetries) {
                    delay(800L * (attempt + 1))
                }
            }
        }

        throw LlmException(
            LlmErrorCode.NETWORK_ERROR,
            "无法连接模型服务 (${config.baseUrl})：${lastNetworkError?.message ?: "网络异常"}",
            cause = lastNetworkError,
        )
    }

    override suspend fun fetchModels(config: LlmRequestConfig, freeOnly: Boolean): List<String> =
        withContext(Dispatchers.IO) {
            val baseUrl = config.baseUrl.trim().trimEnd('/')
            if (baseUrl.isBlank() || (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://"))) {
                throw LlmException(LlmErrorCode.INVALID_RESPONSE, "API Base URL 格式无效，请填写 http(s):// 开头的地址")
            }
            val url = resolveModelsUrl(baseUrl)
            val reqBuilder = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", "VideoTranscript-Android/3.1")
            if (config.apiKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${config.apiKey}")
            }
            if (config.preset == LlmProviderPreset.OPENROUTER || baseUrl.contains("openrouter.ai")) {
                reqBuilder.header("HTTP-Referer", "https://github.com/roclee2692/VideoTranscript")
                reqBuilder.header("X-Title", "VideoTranscript")
            }
            httpClient.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw LlmException(
                        LlmErrorCode.INVALID_RESPONSE,
                        "拉取模型列表失败 (HTTP ${resp.code})",
                        resp.code,
                    )
                }
                val root = runCatching { json.parseToJsonElement(bodyStr).jsonObject }.getOrNull()
                    ?: throw LlmException(
                        LlmErrorCode.INVALID_RESPONSE,
                        "模型列表返回了无效 JSON：${bodyStr.take(180)}",
                    )
                val data = root["data"] as? JsonArray ?: return@use emptyList()
                val ids = data.mapNotNull { el ->
                    (el as? JsonObject)?.get("id").asStringOrNull()?.trim()
                }.distinct().sorted()
                if (!freeOnly) {
                    ids
                } else {
                    ids.filter { id ->
                        val lower = id.lowercase()
                        lower.contains(":free") ||
                            lower == "openrouter/free" ||
                            lower.contains("flash-lite") ||
                            lower.contains("glm-z1-9b") ||
                            lower.contains("qwen2.5-7b") ||
                            config.preset == LlmProviderPreset.OLLAMA
                    }
                }
            }
        }

    override suspend fun testConnection(config: LlmRequestConfig): String {
        val resp = chatCompletion(
            config = config.copy(maxOutputTokens = 32, expectJsonObject = false, thinkingEnabled = false),
            systemPrompt = "Reply with OK only.",
            userPrompt = "Ping",
        )
        return "连接成功！模型：${resp.modelUsed}（回复：${resp.content.take(24)}）"
    }

    internal fun resolveChatCompletionsUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/chat/completions") -> clean
            clean.endsWith("/compatible-mode") -> "$clean/v1/chat/completions"
            clean.contains("api.deepseek.com") && !VERSION_SUFFIX_REGEX.containsMatchIn(clean) -> "$clean/chat/completions"
            clean.endsWith("/openai") || VERSION_SUFFIX_REGEX.containsMatchIn(clean) -> "$clean/chat/completions"
            else -> "$clean/v1/chat/completions"
        }
    }

    internal fun resolveModelsUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
        return when {
            clean.endsWith("/models") -> clean
            clean.endsWith("/compatible-mode") -> "$clean/v1/models"
            clean.contains("api.deepseek.com") && !VERSION_SUFFIX_REGEX.containsMatchIn(clean) -> "$clean/models"
            clean.endsWith("/openai") || VERSION_SUFFIX_REGEX.containsMatchIn(clean) -> "$clean/models"
            else -> "$clean/v1/models"
        }
    }

    private fun extractApiError(body: String): String = runCatching {
        val obj = json.parseToJsonElement(body).jsonObject
        val err = obj["error"]
        when (err) {
            is JsonObject -> err["message"].asStringOrNull() ?: body.take(180)
            is JsonPrimitive -> err.contentOrNull ?: body.take(180)
            else -> body.take(180)
        }
    }.getOrDefault(body.take(180))

    companion object {
        private val VERSION_SUFFIX_REGEX = Regex("/v\\d+(?:beta)?(?:/openai)?$", RegexOption.IGNORE_CASE)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(18, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Official OpenRouter OAuth PKCE (S256) flow:
 * https://openrouter.ai/docs/use-cases/oauth-pkce
 * Never handles user passwords; exchanges the temporary auth code for a user-owned `sk-or-v1-...` key.
 */
object OpenRouterOAuthHelper {
    const val CALLBACK_URL = "videotranscript://oauth/openrouter"
    private const val AUTH_ENDPOINT = "https://openrouter.ai/auth"
    private const val KEY_EXCHANGE_URL = "https://openrouter.ai/api/v1/auth/keys"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    data class PkceSession(
        val codeVerifier: String,
        val codeChallenge: String,
        val authUrl: String,
    )

    fun createPkceSession(): PkceSession {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        val encodedCb = URLEncoder.encode(CALLBACK_URL, "UTF-8")
        val url = "$AUTH_ENDPOINT?callback_url=$encodedCb&code_challenge=$challenge&code_challenge_method=S256"
        return PkceSession(verifier, challenge, url)
    }

    suspend fun exchangeCodeForApiKey(
        code: String,
        codeVerifier: String,
        httpClient: OkHttpClient = OpenAiCompatibleLlmClient.defaultClient(),
        exchangeUrl: String = KEY_EXCHANGE_URL,
    ): String = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("code", code)
            put("code_verifier", codeVerifier)
            put("code_challenge_method", "S256")
        }.toString()
        val req = Request.Builder()
            .url(exchangeUrl)
            .post(payload.toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
            .build()
        httpClient.newCall(req).awaitResponse().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw LlmException(
                    LlmErrorCode.UNAUTHORIZED,
                    "OpenRouter OAuth 换取 Key 失败 (HTTP ${resp.code}): ${body.take(160)}",
                    resp.code,
                )
            }
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                ?: throw LlmException(LlmErrorCode.INVALID_RESPONSE, "OpenRouter 返回了无效 JSON")
            val key = root["key"].asStringOrNull().orEmpty()
            if (key.isBlank()) {
                throw LlmException(LlmErrorCode.INVALID_RESPONSE, "OpenRouter 未返回有效 API Key")
            }
            key
        }
    }
}
