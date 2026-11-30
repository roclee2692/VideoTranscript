/*
 * YouTube comment extraction combining:
 * 1. Official YouTube Data API v3 (ported from CommentMiner `scrapers/youtube.py`,
 *    https://github.com/roclee2692/comment-miner, author-authorized reuse) when user provides an optional API key;
 * 2. Zero-API-key fallback via bundled yt-dlp `--get-comments` with bounded sampling limits.
 * Comment failures are strictly isolated and NEVER break subtitle extraction.
 */
package dev.videotranscript.engine.youtube

import dev.videotranscript.core.model.CommentCollection
import dev.videotranscript.core.model.CommentFetchRequest
import dev.videotranscript.core.model.CommentFetchStatus
import dev.videotranscript.core.model.CommentProvider
import dev.videotranscript.core.model.CommentSourceSort
import dev.videotranscript.core.model.VideoComment
import dev.videotranscript.core.model.VideoPlatform
import dev.videotranscript.core.transcript.CommentProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

fun interface YouTubeApiKeyProvider {
    suspend fun getDataApiKey(): String?
}

data class YouTubeApiKeyTestResult(
    val isValid: Boolean,
    val message: String,
)

class YouTubeCommentProvider(
    private val commandRunner: YtDlpCommandRunner,
    private val apiKeyProvider: YouTubeApiKeyProvider = YouTubeApiKeyProvider { null },
    private val cookiesProvider: YouTubeCookiesProvider = YouTubeCookiesProvider { null },
    private val tempDirProvider: () -> File = { File(System.getProperty("java.io.tmpdir") ?: ".") },
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val dataApiBaseUrl: String = "https://www.googleapis.com/youtube/v3",
) : CommentProvider {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun supports(platform: VideoPlatform): Boolean = platform == VideoPlatform.YOUTUBE

    override suspend fun fetchComments(request: CommentFetchRequest): CommentCollection {
        val link = request.link
        val maxTotal = request.effectiveMaxCount
        val mode = request.samplingMode
        val apiKey = apiKeyProvider.getDataApiKey()?.trim().orEmpty()

        // 1. Prefer official YouTube Data API v3 when user configured an optional API Key
        var apiFallbackReason: String? = null
        if (apiKey.isNotBlank()) {
            request.onProgress("正在通过官方 YouTube Data API v3 采样评论…")
            val apiResult = runCatching {
                fetchViaDataApiV3(link.videoId, apiKey, maxTotal, mode.maxSubReplyParents)
            }
            if (apiResult.isSuccess) {
                val rawList = apiResult.getOrDefault(emptyList())
                return buildCollection(
                    videoId = link.videoId,
                    mode = mode,
                    sourceMethod = "YouTube Data API v3 (相关性+最新+回复)",
                    rawList = rawList,
                )
            }
            val apiErr = apiResult.exceptionOrNull()?.message.orEmpty()
            // Fall back to yt-dlp only if it's not explicitly "commentsDisabled"
            if (apiErr.contains("commentsDisabled", ignoreCase = true)) {
                return CommentCollection(
                    platform = VideoPlatform.YOUTUBE,
                    videoId = link.videoId,
                    samplingMode = mode,
                    sourceMethod = "YouTube Data API v3",
                    status = CommentFetchStatus.DISABLED_OR_EMPTY,
                    statusNote = "该 YouTube 视频已关闭评论区",
                )
            }
            apiFallbackReason = summarizeApiFailure(apiErr)
        }

        // 2. Fallback: zero-key extraction via bundled yt-dlp with player_skip=configs,js speedup
        val fallbackProgress = if (apiFallbackReason != null) {
            "API v3 调用失败（$apiFallbackReason），正在自动回退至本地 yt-dlp 采样…"
        } else {
            "正在通过本地 yt-dlp 免登录采样 YouTube 热门评论（约 12–20 秒）…"
        }
        request.onProgress(fallbackProgress)
        var tempCookieFile: File? = null
        return try {
            // Keep yt-dlp sub-reply continuation depth bounded so mobile fetches stay fast (~12-20s)
            val ytMax = when {
                maxTotal <= 100 -> 50
                maxTotal <= 500 -> 150
                else -> 400
            }
            val ytParents = (ytMax * 0.72).toInt().coerceAtLeast(25)
            val ytRepliesPerParent = if (ytMax <= 50) 3 else 4
            val timeoutMs = if (ytMax <= 50) 75_000L else 120_000L

            val args = mutableListOf(
                "--skip-download",
                "--no-playlist",
                "--no-warnings",
                "--ignore-no-formats-error",
                "--dump-single-json",
                "--get-comments",
                "--extractor-args",
                "youtube:player_skip=configs,js;max_comments=$ytMax,$ytParents,$ytRepliesPerParent,2;comment_sort=top",
                "--socket-timeout", "20",
            )
            val cookiesText = cookiesProvider.getNetscapeCookies()?.trim().orEmpty()
            if (cookiesText.isNotBlank()) {
                tempCookieFile = File.createTempFile("vt_yt_cmt_", ".txt", tempDirProvider()).apply {
                    setReadable(false, false)
                    setWritable(false, false)
                    setReadable(true, true)
                    setWritable(true, true)
                    writeText(cookiesText, Charsets.UTF_8)
                }
                args.add("--cookies")
                args.add(tempCookieFile.absolutePath)
            }
            args.add(link.canonicalUrl)

            val cmd = commandRunner.run(args, timeoutMs = timeoutMs)
            if (cmd.exitCode != 0 || cmd.stdout.isBlank()) {
                return CommentCollection(
                    platform = VideoPlatform.YOUTUBE,
                    videoId = link.videoId,
                    samplingMode = mode,
                    sourceMethod = "yt-dlp --get-comments",
                    status = CommentFetchStatus.FAILED,
                    statusNote = "YouTube 评论采样失败（不影响字幕分析）：${cmd.stderr.lines().lastOrNull()?.take(120) ?: "无输出"}。可重试或选填免费 YouTube Data API v3 Key 提速。",
                )
            }
            val rawList = parseYtDlpComments(cmd.stdout, link.videoId)
            val sourceLabel = if (apiFallbackReason != null) {
                "yt-dlp 兜底采样（已配置的 API v3 失败：$apiFallbackReason）"
            } else {
                "yt-dlp 热门评论采样（免登录/免 API Key）"
            }
            buildCollection(
                videoId = link.videoId,
                mode = mode,
                sourceMethod = sourceLabel,
                rawList = rawList,
            )
        } catch (e: Exception) {
            CommentCollection(
                platform = VideoPlatform.YOUTUBE,
                videoId = link.videoId,
                samplingMode = mode,
                sourceMethod = "yt-dlp --get-comments",
                status = CommentFetchStatus.FAILED,
                statusNote = "YouTube 评论获取异常（不影响字幕使用）：${e.message}",
            )
        } finally {
            tempCookieFile?.let { file ->
                runCatching {
                    file.writeText("")
                    file.delete()
                }
            }
        }
    }

    private suspend fun fetchViaDataApiV3(
        videoId: String,
        apiKey: String,
        maxTotal: Int,
        maxSubParents: Int,
    ): List<VideoComment> = withContext(Dispatchers.IO) {
        val collected = LinkedHashMap<String, VideoComment>()
        val relevanceBudget = (maxTotal * 0.75).toInt().coerceAtLeast(30)

        fetchDataApiOrder(videoId, apiKey, "relevance", relevanceBudget, maxSubParents, collected)
        if (collected.size < maxTotal) {
            fetchDataApiOrder(videoId, apiKey, "time", maxTotal, 0, collected)
        }
        collected.values.toList()
    }

    private fun fetchDataApiOrder(
        videoId: String,
        apiKey: String,
        order: String,
        budget: Int,
        maxSubParents: Int,
        collected: LinkedHashMap<String, VideoComment>,
    ) {
        var pageToken: String? = null
        var subParents = 0
        var pages = 0

        while (collected.size < budget && pages < 6) {
            val urlBuilder = "$dataApiBaseUrl/commentThreads".toHttpUrl().newBuilder()
                .addQueryParameter("part", "snippet,replies")
                .addQueryParameter("videoId", videoId)
                .addQueryParameter("maxResults", minOf(100, budget - collected.size).coerceAtLeast(1).toString())
                .addQueryParameter("order", order)
                .addQueryParameter("textFormat", "plainText")
                .addQueryParameter("key", apiKey)
            if (!pageToken.isNullOrBlank()) urlBuilder.addQueryParameter("pageToken", pageToken)

            val req = Request.Builder().url(urlBuilder.build()).get().build()
            val body = httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("YouTube Data API HTTP ${resp.code}: ${text.take(220)}")
                text
            }

            val root = json.parseToJsonElement(body).jsonObject
            val items = root["items"] as? JsonArray ?: break
            val sourceSort = if (order == "time") CommentSourceSort.LATEST else CommentSourceSort.HOT

            for (el in items) {
                if (collected.size >= budget) break
                val itemObj = el as? JsonObject ?: continue
                val threadId = itemObj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val topSnippet = itemObj["snippet"]?.jsonObject?.get("topLevelComment")?.jsonObject?.get("snippet")?.jsonObject
                    ?: continue
                val totalReplyCount = itemObj["snippet"]?.jsonObject?.get("totalReplyCount")?.jsonPrimitive?.intOrNull ?: 0
                val author = topSnippet["authorDisplayName"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "YouTube User" }
                val text = topSnippet["textOriginal"]?.jsonPrimitive?.contentOrNull
                    ?: topSnippet["textDisplay"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val likes = topSnippet["likeCount"]?.jsonPrimitive?.intOrNull ?: 0
                val publishedSec = parseIsoEpochSec(topSnippet["publishedAt"]?.jsonPrimitive?.contentOrNull)

                val main = VideoComment(
                    commentId = threadId,
                    videoId = videoId,
                    author = author,
                    text = text.trim(),
                    likes = likes,
                    replyCount = totalReplyCount,
                    publishedAtSec = publishedSec,
                    sourceSort = sourceSort,
                    permalink = "https://www.youtube.com/watch?v=$videoId&lc=$threadId",
                )
                collected.putIfAbsent(main.commentId, main)

                // Inline replies returned by part=snippet,replies
                val replyItems = itemObj["replies"]?.jsonObject?.get("comments") as? JsonArray
                if (replyItems != null && subParents < maxSubParents) {
                    subParents++
                    for (rel in replyItems) {
                        if (collected.size >= budget) break
                        val rObj = rel as? JsonObject ?: continue
                        val rId = rObj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val rSnip = rObj["snippet"]?.jsonObject ?: continue
                        val rText = rSnip["textOriginal"]?.jsonPrimitive?.contentOrNull
                            ?: rSnip["textDisplay"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        collected.putIfAbsent(
                            rId,
                            VideoComment(
                                commentId = rId,
                                videoId = videoId,
                                author = rSnip["authorDisplayName"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "User" },
                                text = rText.trim(),
                                likes = rSnip["likeCount"]?.jsonPrimitive?.intOrNull ?: 0,
                                parentId = threadId,
                                parentAuthor = author,
                                publishedAtSec = parseIsoEpochSec(rSnip["publishedAt"]?.jsonPrimitive?.contentOrNull),
                                sourceSort = CommentSourceSort.SUB_REPLY,
                                permalink = "https://www.youtube.com/watch?v=$videoId&lc=$rId",
                            ),
                        )
                    }
                }
            }

            pages++
            pageToken = root["nextPageToken"]?.jsonPrimitive?.contentOrNull
            if (pageToken.isNullOrBlank()) break
        }
    }

    internal fun parseYtDlpComments(jsonOutput: String, videoId: String): List<VideoComment> {
        val root = json.parseToJsonElement(jsonOutput).jsonObject
        val arr = root["comments"] as? JsonArray ?: return emptyList()
        val authorsById = HashMap<String, String>()
        val result = mutableListOf<VideoComment>()

        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val author = obj["author"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "YouTube User" }
            if (id.isNotBlank()) authorsById[id] = author
        }

        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            if (text.isBlank()) continue
            val parentRaw = obj["parent"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val parentId = if (parentRaw.equals("root", ignoreCase = true)) "" else parentRaw
            val isPinned = obj["is_pinned"]?.jsonPrimitive?.booleanOrNull == true
            val isAuthor = obj["author_is_uploader"]?.jsonPrimitive?.booleanOrNull == true
            val likes = obj["like_count"]?.jsonPrimitive?.intOrNull ?: 0
            val ts = obj["timestamp"]?.jsonPrimitive?.longOrNull ?: 0L
            val sort = when {
                isPinned -> CommentSourceSort.PINNED
                parentId.isNotBlank() -> CommentSourceSort.SUB_REPLY
                else -> CommentSourceSort.HOT
            }
            result.add(
                VideoComment(
                    commentId = id.ifBlank { "yt_${result.size}" },
                    videoId = videoId,
                    author = obj["author"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "YouTube User" },
                    text = text,
                    likes = likes,
                    parentId = parentId,
                    parentAuthor = authorsById[parentId].orEmpty(),
                    publishedAtSec = ts,
                    isPinned = isPinned,
                    isAuthor = isAuthor,
                    sourceSort = sort,
                    permalink = if (id.isNotBlank()) "https://www.youtube.com/watch?v=$videoId&lc=$id" else "",
                ),
            )
        }
        return result
    }

    private fun buildCollection(
        videoId: String,
        mode: dev.videotranscript.core.model.CommentSamplingMode,
        sourceMethod: String,
        rawList: List<VideoComment>,
    ): CommentCollection {
        if (rawList.isEmpty()) {
            return CommentCollection(
                platform = VideoPlatform.YOUTUBE,
                videoId = videoId,
                samplingMode = mode,
                sourceMethod = sourceMethod,
                status = CommentFetchStatus.DISABLED_OR_EMPTY,
                statusNote = "该视频暂无公开评论或未返回评论数据",
            )
        }
        val curated = CommentProcessor.curate(
            rawComments = rawList,
            maxCurated = when {
                mode.maxTotalComments <= 100 -> 40
                mode.maxTotalComments <= 500 -> 70
                else -> 120
            },
        )
        return CommentCollection(
            platform = VideoPlatform.YOUTUBE,
            videoId = videoId,
            samplingMode = mode,
            sourceMethod = sourceMethod,
            status = CommentFetchStatus.SUCCESS,
            statusNote = "有限采样（${mode.labelZh}）：共采集 ${rawList.size} 条，本地规则精选 ${curated.size} 条",
            rawFetchedCount = rawList.size,
            filteredCount = curated.size,
            rawComments = rawList,
            curatedComments = curated,
        )
    }

    suspend fun testDataApiKey(
        apiKey: String,
        probeVideoId: String = "jNQXAC9IVRw",
    ): YouTubeApiKeyTestResult = withContext(Dispatchers.IO) {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) {
            return@withContext YouTubeApiKeyTestResult(
                isValid = false,
                message = "尚未配置 YouTube Data API v3 Key，请先点击「配置」粘贴密钥。",
            )
        }
        val url = "$dataApiBaseUrl/commentThreads".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet")
            .addQueryParameter("videoId", probeVideoId)
            .addQueryParameter("maxResults", "1")
            .addQueryParameter("key", trimmed)
            .build()
        try {
            httpClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                when {
                    resp.isSuccessful -> YouTubeApiKeyTestResult(
                        isValid = true,
                        message = "连接成功！YouTube Data API v3 Key 有效且已开通评论读取权限（每天免费 10,000 配额）。",
                    )
                    text.contains("API_KEY_INVALID", ignoreCase = true) || resp.code == 400 -> YouTubeApiKeyTestResult(
                        isValid = false,
                        message = "Key 无效（HTTP 400 API_KEY_INVALID）：该密钥可能已作废或复制不完整，请在 Google Cloud 控制台重新复制或新建 API Key。",
                    )
                    text.contains("accessNotConfigured", ignoreCase = true) ||
                        text.contains("SERVICE_DISABLED", ignoreCase = true) -> YouTubeApiKeyTestResult(
                        isValid = false,
                        message = "尚未启用 YouTube Data API v3（HTTP 403）：请前往 Google Cloud「API 和服务 → 库」启用 YouTube Data API v3。",
                    )
                    text.contains("quotaExceeded", ignoreCase = true) -> YouTubeApiKeyTestResult(
                        isValid = false,
                        message = "今日免费配额已耗尽（HTTP 403 quotaExceeded），明日重置前 App 会自动回退到免 Key 采样。",
                    )
                    text.contains("BLOCKED", ignoreCase = true) || resp.code == 403 -> YouTubeApiKeyTestResult(
                        isValid = false,
                        message = "权限被拒绝（HTTP 403）：请检查是否启用了 YouTube Data API v3，且凭据中「应用限制」需保持为「无」。",
                    )
                    else -> YouTubeApiKeyTestResult(
                        isValid = false,
                        message = "连接失败（HTTP ${resp.code}）：${text.take(120).ifBlank { "Google API 返回异常" }}",
                    )
                }
            }
        } catch (e: Exception) {
            YouTubeApiKeyTestResult(
                isValid = false,
                message = "网络无法访问 googleapis.com（${e.message ?: e.javaClass.simpleName}），请确认代理/VPN 已正常连接。",
            )
        }
    }

    private fun summarizeApiFailure(apiErr: String): String = when {
        apiErr.contains("API_KEY_INVALID", ignoreCase = true) || apiErr.contains("HTTP 400") ->
            "Key 无效(HTTP 400)"
        apiErr.contains("accessNotConfigured", ignoreCase = true) || apiErr.contains("SERVICE_DISABLED", ignoreCase = true) ->
            "未启用 Data API v3(HTTP 403)"
        apiErr.contains("quotaExceeded", ignoreCase = true) ->
            "当日配额已满(HTTP 403)"
        apiErr.contains("403") ->
            "权限受限(HTTP 403)"
        else -> "请求异常"
    }

    private fun parseIsoEpochSec(iso: String?): Long =
        runCatching { if (iso.isNullOrBlank()) 0L else Instant.parse(iso).epochSecond }.getOrDefault(0L)

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
