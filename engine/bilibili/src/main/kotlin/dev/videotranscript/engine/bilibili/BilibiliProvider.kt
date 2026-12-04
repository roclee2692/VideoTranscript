/*
 * Bilibili video & subtitle API flow adapted from BiliTools
 * (https://github.com/happycola233/BiliTools, GPL-3.0) and
 * bilibili-transcript (https://github.com/DFameMaster/bilibili-transcript, MIT).
 */
package dev.videotranscript.engine.bilibili

import dev.videotranscript.core.model.CompletenessStatus
import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.ExtractionRequest
import dev.videotranscript.core.model.ExtractionStatus
import dev.videotranscript.core.model.LogRedactor
import dev.videotranscript.core.model.RawSubtitleFormat
import dev.videotranscript.core.model.SavedTrackTranscript
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.SubtitleOrigin
import dev.videotranscript.core.model.SubtitleProvider
import dev.videotranscript.core.model.SubtitleTrack
import dev.videotranscript.core.model.TranscriptResult
import dev.videotranscript.core.model.VideoPartInfo
import dev.videotranscript.core.model.VideoPlatform
import dev.videotranscript.core.model.normalizeLanguageFamily
import dev.videotranscript.core.transcript.SubtitleIntegrityValidator
import dev.videotranscript.core.transcript.TranscriptProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

fun interface BilibiliCookieProvider {
    suspend fun getCookieHeader(): String?
}

class BilibiliProvider(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val cookieProvider: BilibiliCookieProvider = BilibiliCookieProvider { null },
    private val apiBaseUrl: String = "https://api.bilibili.com",
    private val maxRetries: Int = 2,
) : SubtitleProvider {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val directFallbackClient: OkHttpClient by lazy {
        BilibiliHttpFactory.directFallbackClient(httpClient)
    }
    @Volatile
    private var guestBuvidCookie: String? = null

    private val wbiSigner = WbiSigner(
        fetchNavJson = {
            getText("$apiBaseUrl/x/web-interface/nav".toHttpUrl(), includeBiliHeaders = true)
        },
    )

    override fun supports(platform: VideoPlatform): Boolean = platform == VideoPlatform.BILIBILI

    override suspend fun extract(request: ExtractionRequest): TranscriptResult {
        val link = request.link
        if (link.platform != VideoPlatform.BILIBILI) {
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.UNRECOGNIZED_LINK,
                userMessage = "非 Bilibili 视频链接",
            )
        }

        request.onProgress("正在获取 B 站视频信息与分 P 元数据…")
        ensureGuestBuvid()

        val viewUrlBuilder = "$apiBaseUrl/x/web-interface/view".toHttpUrl().newBuilder()
        if (link.videoId.startsWith("BV", ignoreCase = true)) {
            viewUrlBuilder.addQueryParameter("bvid", link.videoId)
        } else {
            val aid = link.aid ?: link.videoId.removePrefix("av").removePrefix("AV").toLongOrNull()
                ?: throw SubtitleExtractionException(
                    errorType = SubtitleErrorType.UNRECOGNIZED_LINK,
                    userMessage = "无法解析 B 站视频 ID：${link.videoId}",
                )
            viewUrlBuilder.addQueryParameter("aid", aid.toString())
        }

        val viewBody = getText(viewUrlBuilder.build(), includeBiliHeaders = true)
        val viewResp = parseJson<BiliViewResponse>(viewBody, link.canonicalUrl)
        checkBiliCode(viewResp.code, viewResp.message, link.canonicalUrl)
        val viewData = viewResp.data ?: throw videoUnavailable(link.canonicalUrl, "Empty view data")

        val bvid = viewData.bvid.ifBlank { link.videoId }
        val aid = viewData.aid
        val pages = viewData.pages.ifEmpty { fetchPageListFallback(bvid) }
        val requestedPage = link.pageNumber.coerceAtLeast(1)
        val selectedPage = pages.firstOrNull { it.page == requestedPage }
            ?: pages.getOrNull(requestedPage - 1)
            ?: pages.firstOrNull()
        val cid = selectedPage?.cid ?: viewData.cid
        val durationSec = (selectedPage?.duration?.takeIf { it > 0 } ?: viewData.duration).takeIf { it > 0 }
        val videoDurationMs = durationSec?.let { it * 1000L }

        val title = buildString {
            append(viewData.title.trim())
            if (pages.size > 1 && selectedPage != null && selectedPage.part.isNotBlank()) {
                append(" - P${selectedPage.page} ${selectedPage.part.trim()}")
            }
        }

        request.onProgress("正在查询 B 站字幕轨道…")
        val playerUrl = wbiSigner.signedUrl(
            "$apiBaseUrl/x/player/wbi/v2",
            mapOf("aid" to aid.toString(), "cid" to cid.toString()),
        )
        val playerBody = getText(
            playerUrl,
            includeBiliHeaders = true,
            referer = "https://www.bilibili.com/video/$bvid/",
        )
        val playerResp = parseJson<BiliPlayerV2Response>(playerBody, link.canonicalUrl)
        checkBiliCode(playerResp.code, playerResp.message, link.canonicalUrl)

        val playerData = playerResp.data
        val rawTracks = playerData?.subtitle?.subtitles.orEmpty()
            .ifEmpty { viewData.subtitle?.list.orEmpty() }
            .filter { it.subtitleUrl.isNotBlank() }

        if (rawTracks.isEmpty()) {
            if (playerData?.needLoginSubtitle == true) {
                throw SubtitleExtractionException(
                    errorType = SubtitleErrorType.AUTH_REQUIRED,
                    userMessage = "该 B 站视频需要登录账号（SESSDATA）才可读取 CC / AI 字幕",
                    diagnostic = DiagnosticInfo(
                        errorType = SubtitleErrorType.AUTH_REQUIRED,
                        platform = VideoPlatform.BILIBILI,
                        sanitizedUrl = LogRedactor.describeUrl(link.canonicalUrl),
                        engineVersion = ENGINE_NAME,
                        detail = "x/player/wbi/v2 returned need_login_subtitle=true with 0 public tracks (aid=$aid, cid=$cid)",
                    ),
                )
            }
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.NO_SUBTITLES,
                userMessage = "该 B 站视频未提供可用字幕轨道",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    platform = VideoPlatform.BILIBILI,
                    sanitizedUrl = LogRedactor.describeUrl(link.canonicalUrl),
                    engineVersion = ENGINE_NAME,
                    detail = "x/player/wbi/v2 returned need_login_subtitle=false and 0 subtitle tracks (aid=$aid, cid=$cid)",
                ),
            )
        }

        val tracks = rawTracks.map { item ->
            val isAi = item.aiType != 0 || item.lan.startsWith("ai-", ignoreCase = true)
            val origin = if (isAi) SubtitleOrigin.AUTO_ORIGINAL else SubtitleOrigin.MANUAL
            SubtitleTrack(
                languageCode = item.lan,
                languageName = item.lanDoc.ifBlank { item.lan },
                isAutoGenerated = isAi,
                url = normalizeSubtitleUrl(item.subtitleUrl),
                rawFormat = RawSubtitleFormat.BILIBILI_JSON,
                isOriginalLanguage = !isAi,
                origin = origin,
                languageFamily = normalizeLanguageFamily(item.lan),
            )
        }

        val chosen = selectTrack(
            tracks = tracks,
            preferredLanguage = request.preferredLanguage,
            specificLanguageCode = request.specificLanguageCode,
        )

        request.onProgress("正在下载 B 站字幕（${chosen.languageName}）…")
        val rawSubtitleJson = getText(chosen.url.toHttpUrl(), includeBiliHeaders = false)
        val (cues, cleanText) = TranscriptProcessor.cleanFromRaw(
            rawSubtitleJson,
            RawSubtitleFormat.BILIBILI_JSON,
        )
        if (cleanText.isBlank()) {
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.NO_SUBTITLES,
                userMessage = "字幕轨道内容为空",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    platform = VideoPlatform.BILIBILI,
                    sanitizedUrl = LogRedactor.describeUrl(link.canonicalUrl),
                    engineVersion = ENGINE_NAME,
                    detail = "Downloaded subtitle track ${chosen.languageCode} contained 0 text cues",
                ),
            )
        }

        val integrity = SubtitleIntegrityValidator.validate(
            cues = cues,
            videoDurationMs = videoDurationMs,
        )
        val rawSavedTrack = SavedTrackTranscript(
            languageCode = chosen.languageCode,
            languageName = chosen.languageName,
            languageFamily = chosen.languageFamily,
            origin = chosen.origin,
            rawFormat = RawSubtitleFormat.BILIBILI_JSON,
            cues = cues,
            cleanText = cleanText,
            rawSubtitle = rawSubtitleJson,
            integrity = integrity,
        )
        val persistedTrack = request.onTrackSaved?.invoke(rawSavedTrack) ?: rawSavedTrack
        val finalStatus = if (integrity.completeness == CompletenessStatus.COMPLETE) {
            ExtractionStatus.SUCCESS
        } else {
            ExtractionStatus.PARTIAL_SUCCESS
        }

        return TranscriptResult(
            taskId = request.taskId,
            platform = VideoPlatform.BILIBILI,
            videoId = bvid,
            pageNumber = selectedPage?.page ?: requestedPage,
            canonicalUrl = if ((selectedPage?.page ?: requestedPage) > 1) {
                "https://www.bilibili.com/video/$bvid?p=${selectedPage?.page ?: requestedPage}"
            } else {
                "https://www.bilibili.com/video/$bvid"
            },
            title = title,
            videoDurationMs = videoDurationMs,
            languageCode = persistedTrack.languageCode,
            languageName = persistedTrack.languageName,
            isAutoGenerated = persistedTrack.isAutoGenerated,
            origin = persistedTrack.origin,
            availableTracks = tracks,
            cues = persistedTrack.cues,
            cleanText = persistedTrack.cleanText,
            rawSubtitle = persistedTrack.rawSubtitle,
            rawFormat = RawSubtitleFormat.BILIBILI_JSON,
            engineVersion = ENGINE_NAME,
            extractionStatus = finalStatus,
            integrity = integrity,
            savedTracks = listOf(persistedTrack),
            failedLanguages = emptyList(),
            availableParts = pages.map { p ->
                VideoPartInfo(
                    page = p.page,
                    cid = p.cid,
                    title = p.part.ifBlank { "P${p.page}" },
                    durationSec = p.duration,
                )
            },
            description = viewData.desc.trim(),
            author = viewData.owner?.name.orEmpty().trim(),
            tags = listOfNotNull(viewData.tname.trim().takeIf { it.isNotBlank() }),
        )
    }

    internal fun selectTrack(
        tracks: List<SubtitleTrack>,
        preferredLanguage: String,
        specificLanguageCode: String?,
    ): SubtitleTrack {
        if (!specificLanguageCode.isNullOrBlank()) {
            tracks.firstOrNull { it.languageCode.equals(specificLanguageCode, ignoreCase = true) }
                ?.let { return it }
        }

        val manualTracks = tracks.filter { !it.isAutoGenerated }
        val autoTracks = tracks.filter { it.isAutoGenerated }
        val pref = preferredLanguage.trim().lowercase()

        if (manualTracks.isNotEmpty()) {
            if (pref.isNotEmpty()) {
                matchLanguage(manualTracks, pref)?.let { return it }
            }
            return manualTracks.first()
        }

        if (autoTracks.isNotEmpty()) {
            if (pref.isNotEmpty()) {
                matchLanguage(autoTracks, pref)?.let { return it }
            }
            return autoTracks.first()
        }

        if (pref.isNotEmpty()) {
            matchLanguage(tracks, pref)?.let { return it }
        }
        return tracks.first()
    }

    private fun matchLanguage(tracks: List<SubtitleTrack>, preferred: String): SubtitleTrack? {
        tracks.firstOrNull { it.languageCode.equals(preferred, ignoreCase = true) }?.let { return it }
        tracks.firstOrNull {
            val code = it.languageCode.lowercase().removePrefix("ai-")
            code == preferred || code.startsWith("$preferred-") || preferred.startsWith("$code-")
        }?.let { return it }
        return null
    }

    private suspend fun ensureGuestBuvid() {
        if (!guestBuvidCookie.isNullOrBlank()) return
        runCatching {
            val spiBody = getText("$apiBaseUrl/x/frontend/finger/spi".toHttpUrl(), includeBiliHeaders = true)
            val spi = json.decodeFromString<BiliSpiResponse>(spiBody)
            val b3 = spi.data?.b3.orEmpty()
            val b4 = spi.data?.b4.orEmpty()
            if (b3.isNotBlank()) {
                guestBuvidCookie = buildString {
                    append("buvid3=").append(b3)
                    if (b4.isNotBlank()) append("; buvid4=").append(b4)
                }
            }
        }
    }

    private suspend fun fetchPageListFallback(bvid: String): List<BiliPage> = runCatching {
        val url = "$apiBaseUrl/x/player/pagelist".toHttpUrl().newBuilder()
            .addQueryParameter("bvid", bvid)
            .build()
        val body = getText(url, includeBiliHeaders = true)
        json.decodeFromString<BiliPageListResponse>(body).data.orEmpty()
    }.getOrDefault(emptyList())

    private suspend fun getText(
        url: HttpUrl,
        includeBiliHeaders: Boolean,
        referer: String = "https://www.bilibili.com/",
    ): String {
        var lastException: Throwable? = null
        for (attempt in 0..maxRetries) {
            try {
                return withContext(Dispatchers.IO) {
                    val builder = Request.Builder()
                        .url(url)
                        .get()
                        .header("User-Agent", DESKTOP_UA)
                        .header("Accept", "application/json, text/plain, */*")
                        .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")

                    if (includeBiliHeaders) {
                        builder.header("Referer", referer)
                        builder.header("Origin", "https://www.bilibili.com")
                        val combinedCookie = buildCombinedCookie()
                        if (combinedCookie.isNotBlank()) {
                            builder.header("Cookie", combinedCookie)
                        }
                    }

                    val request = builder.build()
                    val activeClient = if (attempt == maxRetries && !BilibiliHttpFactory.isLocalTestHost(url.host)) {
                        // On final retry, bypass explicit system HTTP proxy in case proxy routes Bilibili abroad
                        directFallbackClient
                    } else {
                        httpClient
                    }

                    activeClient.newCall(request).execute().use { response ->
                        val code = response.code
                        if (code == 412 || code == 429) {
                            // If hit via system HTTP proxy on an earlier attempt, allow falling through to directFallbackClient
                            if (attempt < maxRetries && !BilibiliHttpFactory.isLocalTestHost(url.host)) {
                                throw IOException("HTTP $code from Bilibili API (retrying via direct connection)")
                            }
                            throw SubtitleExtractionException(
                                errorType = SubtitleErrorType.PLATFORM_RATE_LIMITED,
                                userMessage = "B 站触发风控限流 (HTTP $code)。若开启了海外代理/VPN，请在分流规则中将 bilibili.com、bili2233.cn、b23.tv、passport.bilibili.com 设为直连（DIRECT）后重试",
                                diagnostic = DiagnosticInfo(
                                    errorType = SubtitleErrorType.PLATFORM_RATE_LIMITED,
                                    platform = VideoPlatform.BILIBILI,
                                    sanitizedUrl = LogRedactor.describeUrl(url.toString()),
                                    engineVersion = ENGINE_NAME,
                                    httpCode = code,
                                    detail = "HTTP $code from Bilibili API",
                                ),
                            )
                        }
                        if (!response.isSuccessful) {
                            throw IOException("HTTP $code from ${url.host}")
                        }
                        response.body?.string().orEmpty()
                    }
                }
            } catch (e: SubtitleExtractionException) {
                throw e
            } catch (e: IOException) {
                lastException = e
                if (attempt < maxRetries) {
                    delay(400L * (attempt + 1))
                }
            }
        }
        throw SubtitleExtractionException(
            errorType = SubtitleErrorType.NETWORK_ERROR,
            userMessage = "连接 B 站接口失败：${lastException?.message ?: "网络异常"}。若开启了海外代理/VPN，请在分流规则中将 bilibili.com、bili2233.cn、b23.tv 设为直连（DIRECT）",
            diagnostic = DiagnosticInfo(
                errorType = SubtitleErrorType.NETWORK_ERROR,
                platform = VideoPlatform.BILIBILI,
                sanitizedUrl = LogRedactor.describeUrl(url.toString()),
                engineVersion = ENGINE_NAME,
                detail = "${lastException?.javaClass?.simpleName}: ${lastException?.message}",
            ),
            cause = lastException,
        )
    }

    private suspend fun buildCombinedCookie(): String {
        val parts = mutableListOf<String>()
        val userCookie = cookieProvider.getCookieHeader()?.trim().orEmpty()
        if (userCookie.isNotBlank()) parts.add(userCookie)
        val guest = guestBuvidCookie?.trim().orEmpty()
        if (guest.isNotBlank() && !userCookie.contains("buvid3=", ignoreCase = true)) {
            parts.add(guest)
        }
        return parts.joinToString("; ")
    }

    private inline fun <reified T> parseJson(body: String, targetUrl: String): T = try {
        json.decodeFromString<T>(body)
    } catch (e: Exception) {
        throw SubtitleExtractionException(
            errorType = SubtitleErrorType.ENGINE_FAILURE,
            userMessage = "B 站接口返回格式异常",
            diagnostic = DiagnosticInfo(
                errorType = SubtitleErrorType.ENGINE_FAILURE,
                platform = VideoPlatform.BILIBILI,
                sanitizedUrl = LogRedactor.describeUrl(targetUrl),
                engineVersion = ENGINE_NAME,
                detail = "JSON parse failed: ${e.message}",
            ),
            cause = e,
        )
    }

    private fun checkBiliCode(code: Int, message: String, url: String) {
        if (code == 0) return
        when (code) {
            -404, 62002, 62004, 62012, -400 -> throw videoUnavailable(url, "Bilibili API code=$code: $message")
            -101 -> throw SubtitleExtractionException(
                errorType = SubtitleErrorType.AUTH_REQUIRED,
                userMessage = "B 站账号登录态失效或权限不足 ($code)",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.AUTH_REQUIRED,
                    platform = VideoPlatform.BILIBILI,
                    sanitizedUrl = LogRedactor.describeUrl(url),
                    engineVersion = ENGINE_NAME,
                    detail = "Bilibili API code=$code: $message",
                ),
            )
            -412, -352, -799 -> throw SubtitleExtractionException(
                errorType = SubtitleErrorType.PLATFORM_RATE_LIMITED,
                userMessage = "B 站接口限流或触发安全校验 ($code)",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.PLATFORM_RATE_LIMITED,
                    platform = VideoPlatform.BILIBILI,
                    sanitizedUrl = LogRedactor.describeUrl(url),
                    engineVersion = ENGINE_NAME,
                    detail = "Bilibili API code=$code: $message",
                ),
            )
            else -> throw SubtitleExtractionException(
                errorType = SubtitleErrorType.ENGINE_FAILURE,
                userMessage = "B 站接口返回错误 ($code): $message",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.ENGINE_FAILURE,
                    platform = VideoPlatform.BILIBILI,
                    sanitizedUrl = LogRedactor.describeUrl(url),
                    engineVersion = ENGINE_NAME,
                    detail = "Bilibili API code=$code: $message",
                ),
            )
        }
    }

    private fun videoUnavailable(url: String, detail: String): SubtitleExtractionException =
        SubtitleExtractionException(
            errorType = SubtitleErrorType.VIDEO_UNAVAILABLE,
            userMessage = "该 B 站视频不存在、已下架或不可访问",
            diagnostic = DiagnosticInfo(
                errorType = SubtitleErrorType.VIDEO_UNAVAILABLE,
                platform = VideoPlatform.BILIBILI,
                sanitizedUrl = LogRedactor.describeUrl(url),
                engineVersion = ENGINE_NAME,
                detail = detail,
            ),
        )

    private fun normalizeSubtitleUrl(raw: String): String = when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("http://localhost") || raw.startsWith("http://127.0.0.1") -> raw
        raw.startsWith("http://") -> "https://" + raw.removePrefix("http://")
        else -> raw
    }

    companion object {
        const val ENGINE_NAME = "Bilibili-WBI-Native"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"

        fun defaultHttpClient(): OkHttpClient = BilibiliHttpFactory.defaultClient(connectSec = 15, readSec = 30)
    }
}

@Serializable
private data class BiliSpiResponse(
    val code: Int = -1,
    val data: BiliSpiData? = null,
)

@Serializable
private data class BiliSpiData(
    @SerialName("b_3") val b3: String = "",
    @SerialName("b_4") val b4: String = "",
)

@Serializable
private data class BiliViewResponse(
    val code: Int = -1,
    val message: String = "",
    val data: BiliViewData? = null,
)

@Serializable
private data class BiliViewData(
    val bvid: String = "",
    val aid: Long = 0L,
    val cid: Long = 0L,
    val title: String = "",
    val desc: String = "",
    val tname: String = "",
    val owner: BiliOwner? = null,
    val duration: Long = 0L,
    val pages: List<BiliPage> = emptyList(),
    val subtitle: BiliViewSubtitleWrapper? = null,
)

@Serializable
private data class BiliOwner(
    val mid: Long = 0L,
    val name: String = "",
)

@Serializable
private data class BiliPage(
    val cid: Long = 0L,
    val page: Int = 1,
    val part: String = "",
    val duration: Long = 0L,
)

@Serializable
private data class BiliPageListResponse(
    val code: Int = -1,
    val data: List<BiliPage>? = null,
)

@Serializable
private data class BiliViewSubtitleWrapper(
    val list: List<BiliSubtitleItem> = emptyList(),
)

@Serializable
private data class BiliPlayerV2Response(
    val code: Int = -1,
    val message: String = "",
    val data: BiliPlayerV2Data? = null,
)

@Serializable
private data class BiliPlayerV2Data(
    @SerialName("need_login_subtitle") val needLoginSubtitle: Boolean = false,
    val subtitle: BiliPlayerSubtitleWrapper? = null,
)

@Serializable
private data class BiliPlayerSubtitleWrapper(
    val subtitles: List<BiliSubtitleItem> = emptyList(),
)

@Serializable
private data class BiliSubtitleItem(
    val lan: String = "",
    @SerialName("lan_doc") val lanDoc: String = "",
    @SerialName("subtitle_url") val subtitleUrl: String = "",
    @SerialName("ai_type") val aiType: Int = 0,
)
