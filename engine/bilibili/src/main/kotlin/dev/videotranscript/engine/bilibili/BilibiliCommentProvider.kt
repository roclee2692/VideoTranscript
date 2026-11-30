/*
 * Bilibili comment extraction ported from CommentMiner `scrapers/bilibili.py`
 * (https://github.com/roclee2692/comment-miner, author-authorized reuse),
 * reusing VideoTranscript's WbiSigner, BilibiliHttpFactory, and Keystore-backed SESSDATA.
 */
package dev.videotranscript.engine.bilibili

import dev.videotranscript.core.model.CommentCollection
import dev.videotranscript.core.model.CommentFetchRequest
import dev.videotranscript.core.model.CommentFetchStatus
import dev.videotranscript.core.model.CommentProvider
import dev.videotranscript.core.model.CommentSourceSort
import dev.videotranscript.core.model.VideoComment
import dev.videotranscript.core.model.VideoPlatform
import dev.videotranscript.core.transcript.CommentProcessor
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
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class BilibiliCommentProvider(
    private val httpClient: OkHttpClient = BilibiliHttpFactory.defaultClient(connectSec = 12, readSec = 20),
    private val cookieProvider: BilibiliCookieProvider = BilibiliCookieProvider { null },
    private val apiBaseUrl: String = "https://api.bilibili.com",
    private val pageDelayMs: Long = 220L,
) : CommentProvider {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val directFallbackClient: OkHttpClient by lazy {
        BilibiliHttpFactory.directFallbackClient(httpClient)
    }

    @Volatile
    private var guestCookies: String = ""

    private val wbiSigner = WbiSigner(
        fetchNavJson = { getText("$apiBaseUrl/x/web-interface/nav".toHttpUrl()) },
    )

    override fun supports(platform: VideoPlatform): Boolean = platform == VideoPlatform.BILIBILI

    override suspend fun fetchComments(request: CommentFetchRequest): CommentCollection {
        val link = request.link
        val maxTotal = request.effectiveMaxCount
        val mode = request.samplingMode

        return try {
            request.onProgress("正在初始化 B 站评论指纹并获取评论列表…")
            ensureGuestCookiesAndTicket()

            val (aid, bvid, uploaderMid) = resolveAidAndOwner(link.videoId, request.knownAid ?: link.aid)
            val collected = LinkedHashMap<String, VideoComment>()
            var usedFallbackApi = false

            // 1. Hot comments + Author pinned comment (mode=3 on /x/v2/reply/wbi/main)
            val hotTarget = (maxTotal * 0.72).toInt().coerceAtLeast(30)
            var subReplyParentsFetched = 0
            val hotResult = runCatching {
                fetchMainPages(
                    aid = aid,
                    bvid = bvid,
                    uploaderMid = uploaderMid,
                    sortMode = 3,
                    maxPages = mode.maxHotPages,
                    budget = hotTarget,
                    maxSubReplyParents = mode.maxSubReplyParents,
                    collected = collected,
                    onSubParentFetched = { subReplyParentsFetched++ },
                    onProgress = request.onProgress,
                )
            }

            if (hotResult.isFailure) {
                // Fallback to legacy /x/v2/reply if WBI main hits 412 (ported from CommentMiner)
                usedFallbackApi = true
                fetchLegacyPages(
                    aid = aid,
                    bvid = bvid,
                    uploaderMid = uploaderMid,
                    maxPages = mode.maxHotPages.coerceAtMost(8),
                    budget = maxTotal,
                    collected = collected,
                )
            }

            // 2. Latest comments (mode=2) for balanced recency/dissenting viewpoints (not pure top likes)
            if (!usedFallbackApi && collected.size < maxTotal && mode.maxLatestPages > 0) {
                runCatching {
                    fetchMainPages(
                        aid = aid,
                        bvid = bvid,
                        uploaderMid = uploaderMid,
                        sortMode = 2,
                        maxPages = mode.maxLatestPages,
                        budget = maxTotal,
                        maxSubReplyParents = (mode.maxSubReplyParents - subReplyParentsFetched).coerceAtLeast(0),
                        collected = collected,
                        onSubParentFetched = { subReplyParentsFetched++ },
                        onProgress = request.onProgress,
                    )
                }
            }

            val rawList = collected.values.toList()
            if (rawList.isEmpty()) {
                return CommentCollection(
                    platform = VideoPlatform.BILIBILI,
                    videoId = bvid,
                    samplingMode = mode,
                    sourceMethod = if (usedFallbackApi) "Bilibili Legacy Reply API" else "Bilibili WBI Reply API",
                    status = CommentFetchStatus.DISABLED_OR_EMPTY,
                    statusNote = "该视频暂无公开评论或已关闭评论区",
                    rawFetchedCount = 0,
                    filteredCount = 0,
                )
            }

            val curated = CommentProcessor.curate(
                rawComments = rawList,
                maxCurated = when {
                    maxTotal <= 100 -> 40
                    maxTotal <= 500 -> 70
                    else -> 120
                },
            )
            CommentCollection(
                platform = VideoPlatform.BILIBILI,
                videoId = bvid,
                samplingMode = mode,
                sourceMethod = if (usedFallbackApi) "Bilibili Legacy Reply API (412回退)" else "Bilibili WBI Reply API (热门+最新+置顶+楼中楼)",
                status = CommentFetchStatus.SUCCESS,
                statusNote = "有限采样（${mode.labelZh}）：共采集 ${rawList.size} 条，本地规则精选 ${curated.size} 条",
                rawFetchedCount = rawList.size,
                filteredCount = curated.size,
                rawComments = rawList,
                curatedComments = curated,
            )
        } catch (e: Exception) {
            CommentCollection(
                platform = VideoPlatform.BILIBILI,
                videoId = link.videoId,
                samplingMode = mode,
                sourceMethod = "Bilibili WBI Reply API",
                status = CommentFetchStatus.FAILED,
                statusNote = "B 站评论采集失败（不影响字幕使用）：${e.message ?: "网络或风控异常"}",
                rawFetchedCount = 0,
                filteredCount = 0,
            )
        }
    }

    private suspend fun fetchMainPages(
        aid: Long,
        bvid: String,
        uploaderMid: Long,
        sortMode: Int,
        maxPages: Int,
        budget: Int,
        maxSubReplyParents: Int,
        collected: LinkedHashMap<String, VideoComment>,
        onSubParentFetched: () -> Unit,
        onProgress: (String) -> Unit,
    ) {
        var nextOffset = 0L
        var pagesFetched = 0
        var localSubParents = 0

        while (pagesFetched < maxPages && collected.size < budget) {
            val signedUrl = wbiSigner.signedUrl(
                "$apiBaseUrl/x/v2/reply/wbi/main",
                mapOf(
                    "type" to "1",
                    "oid" to aid.toString(),
                    "mode" to sortMode.toString(),
                    "next" to nextOffset.toString(),
                    "ps" to "20",
                ),
            )
            val body = getText(signedUrl, referer = "https://www.bilibili.com/video/$bvid/")
            val parsed = json.decodeFromString<BiliReplyMainResponse>(body)
            if (parsed.code == 12002 || parsed.code == 12061) {
                return // Comments disabled by uploader
            }
            if (parsed.code != 0) {
                throw IOException("Bilibili reply API error (${parsed.code}): ${parsed.message}")
            }
            val data = parsed.data ?: break

            // Capture author pinned comment once
            data.top?.upper?.let { pinned ->
                val mapped = mapReply(pinned, bvid, uploaderMid, CommentSourceSort.PINNED, isPinned = true)
                collected.putIfAbsent(mapped.commentId, mapped)
                pinned.replies.orEmpty().forEach { sub ->
                    val subMapped = mapReply(
                        sub,
                        bvid,
                        uploaderMid,
                        CommentSourceSort.SUB_REPLY,
                        parentId = mapped.commentId,
                        parentAuthor = mapped.author,
                    )
                    collected.putIfAbsent(subMapped.commentId, subMapped)
                }
            }

            val replies = data.replies.orEmpty()
            if (replies.isEmpty()) break

            val sourceSort = if (sortMode == 2) CommentSourceSort.LATEST else CommentSourceSort.HOT
            for (r in replies) {
                if (collected.size >= budget) break
                val main = mapReply(r, bvid, uploaderMid, sourceSort, isPinned = false)
                collected.putIfAbsent(main.commentId, main)

                // Inline preview sub-replies (zero extra network calls)
                r.replies.orEmpty().forEach { sub ->
                    if (collected.size < budget) {
                        val subMapped = mapReply(
                            sub,
                            bvid,
                            uploaderMid,
                            CommentSourceSort.SUB_REPLY,
                            parentId = main.commentId,
                            parentAuthor = main.author,
                        )
                        collected.putIfAbsent(subMapped.commentId, subMapped)
                    }
                }

                // Fetch deeper sub-replies for active discussions
                if (r.rcount > (r.replies?.size ?: 0) &&
                    r.rcount >= 3 &&
                    localSubParents < maxSubReplyParents &&
                    collected.size < budget
                ) {
                    localSubParents++
                    onSubParentFetched()
                    fetchSubReplies(aid, r.rpid, bvid, uploaderMid, main.author, budget, collected)
                }
            }

            pagesFetched++
            onProgress("已采集 B 站评论 ${collected.size} 条…")
            val cursor = data.cursor
            if (cursor == null || cursor.isEnd) break
            nextOffset = cursor.next
            if (pageDelayMs > 0L) delay(pageDelayMs)
        }
    }

    private suspend fun fetchLegacyPages(
        aid: Long,
        bvid: String,
        uploaderMid: Long,
        maxPages: Int,
        budget: Int,
        collected: LinkedHashMap<String, VideoComment>,
    ) {
        for (page in 1..maxPages) {
            if (collected.size >= budget) break
            val url = "$apiBaseUrl/x/v2/reply".toHttpUrl().newBuilder()
                .addQueryParameter("type", "1")
                .addQueryParameter("oid", aid.toString())
                .addQueryParameter("pn", page.toString())
                .addQueryParameter("ps", "20")
                .addQueryParameter("sort", "2")
                .build()
            val body = getText(url, referer = "https://www.bilibili.com/video/$bvid/")
            val parsed = json.decodeFromString<BiliReplyMainResponse>(body)
            if (parsed.code != 0) throw IOException("Legacy reply API error (${parsed.code}): ${parsed.message}")
            val replies = parsed.data?.replies.orEmpty()
            if (replies.isEmpty()) break
            for (r in replies) {
                if (collected.size >= budget) break
                val main = mapReply(r, bvid, uploaderMid, CommentSourceSort.HOT, isPinned = false)
                collected.putIfAbsent(main.commentId, main)
            }
            if (pageDelayMs > 0L) delay(pageDelayMs)
        }
    }

    private suspend fun fetchSubReplies(
        aid: Long,
        rootRpid: Long,
        bvid: String,
        uploaderMid: Long,
        parentAuthor: String,
        budget: Int,
        collected: LinkedHashMap<String, VideoComment>,
    ) {
        val url = "$apiBaseUrl/x/v2/reply/reply".toHttpUrl().newBuilder()
            .addQueryParameter("type", "1")
            .addQueryParameter("oid", aid.toString())
            .addQueryParameter("root", rootRpid.toString())
            .addQueryParameter("ps", "10")
            .addQueryParameter("pn", "1")
            .build()
        runCatching {
            val body = getText(url, referer = "https://www.bilibili.com/video/$bvid/")
            val parsed = json.decodeFromString<BiliReplyMainResponse>(body)
            if (parsed.code == 0) {
                parsed.data?.replies.orEmpty().forEach { sub ->
                    if (collected.size < budget) {
                        val subMapped = mapReply(
                            sub,
                            bvid,
                            uploaderMid,
                            CommentSourceSort.SUB_REPLY,
                            parentId = rootRpid.toString(),
                            parentAuthor = parentAuthor,
                        )
                        collected.putIfAbsent(subMapped.commentId, subMapped)
                    }
                }
            }
        }
    }

    private fun mapReply(
        r: BiliReplyItem,
        bvid: String,
        uploaderMid: Long,
        sort: CommentSourceSort,
        isPinned: Boolean = false,
        parentId: String = "",
        parentAuthor: String = "",
    ): VideoComment {
        val rpidStr = r.rpid.toString()
        val isAuthor = uploaderMid > 0L && r.mid == uploaderMid
        return VideoComment(
            commentId = rpidStr,
            videoId = bvid,
            author = r.member?.uname.orEmpty().ifBlank { "B站用户" },
            text = r.content?.message.orEmpty().trim(),
            likes = r.like,
            replyCount = r.rcount,
            parentId = parentId,
            parentAuthor = parentAuthor,
            publishedAtSec = r.ctime,
            isPinned = isPinned,
            isAuthor = isAuthor,
            sourceSort = sort,
            permalink = "https://www.bilibili.com/video/$bvid/#reply$rpidStr",
        )
    }

    private suspend fun resolveAidAndOwner(videoId: String, knownAid: Long?): Triple<Long, String, Long> {
        val builder = "$apiBaseUrl/x/web-interface/view".toHttpUrl().newBuilder()
        if (videoId.startsWith("BV", ignoreCase = true)) {
            builder.addQueryParameter("bvid", videoId)
        } else {
            val aid = knownAid ?: videoId.removePrefix("av").removePrefix("AV").toLongOrNull()
                ?: throw IOException("无法解析 B 站视频 ID：$videoId")
            builder.addQueryParameter("aid", aid.toString())
        }
        val body = getText(builder.build())
        val resp = json.decodeFromString<BiliCommentViewResponse>(body)
        if (resp.code != 0 || resp.data == null) {
            if (knownAid != null && knownAid > 0) return Triple(knownAid, videoId, 0L)
            throw IOException("获取视频 OID 失败 (${resp.code}): ${resp.message}")
        }
        return Triple(resp.data.aid, resp.data.bvid.ifBlank { videoId }, resp.data.owner?.mid ?: 0L)
    }

    private suspend fun ensureGuestCookiesAndTicket() {
        if (guestCookies.isNotBlank()) return
        val parts = mutableListOf<String>()
        runCatching {
            val spiBody = getText("$apiBaseUrl/x/frontend/finger/spi".toHttpUrl())
            val spi = json.decodeFromString<BiliCommentSpiResponse>(spiBody)
            spi.data?.b3?.takeIf { it.isNotBlank() }?.let { parts.add("buvid3=$it") }
            spi.data?.b4?.takeIf { it.isNotBlank() }?.let { parts.add("buvid4=$it") }
        }
        val fp = UUID.randomUUID().toString().replace("-", "")
        parts.add("buvid_fp=$fp")

        // Generate bili_ticket via HMAC-SHA256 (ported from CommentMiner scrapers/bilibili.py)
        runCatching {
            val ts = System.currentTimeMillis() / 1000L
            val hexSign = hmacSha256Hex(TICKET_HMAC_KEY, "ts$ts")
            val ticketUrl = "$apiBaseUrl/bapis/bilibili.api.ticket.v1.Ticket/GenWebTicket".toHttpUrl()
                .newBuilder()
                .addQueryParameter("key_id", "ec02")
                .addQueryParameter("hexsign", hexSign)
                .addQueryParameter("context[ts]", ts.toString())
                .addQueryParameter("csrf", "")
                .build()
            val req = Request.Builder()
                .url(ticketUrl)
                .post(ByteArray(0).toRequestBody(null))
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://www.bilibili.com/")
                .build()
            withContext(Dispatchers.IO) {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val parsed = json.decodeFromString<BiliTicketResponse>(resp.body?.string().orEmpty())
                        val ticket = parsed.data?.ticket.orEmpty()
                        if (parsed.code == 0 && ticket.isNotBlank()) {
                            parts.add("bili_ticket=$ticket")
                        }
                    }
                }
            }
        }
        guestCookies = parts.joinToString("; ")
    }

    private suspend fun getText(
        url: HttpUrl,
        referer: String = "https://www.bilibili.com/",
    ): String {
        val cookieHeader = buildCombinedCookie()
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Referer", referer)
            .header("Origin", "https://www.bilibili.com")
            .apply { if (cookieHeader.isNotBlank()) header("Cookie", cookieHeader) }
            .build()

        return withContext(Dispatchers.IO) {
            try {
                executeReq(httpClient, req)
            } catch (e: IOException) {
                if (BilibiliHttpFactory.isLocalTestHost(url.host)) throw e
                executeReq(directFallbackClient, req)
            }
        }
    }

    private fun executeReq(client: OkHttpClient, req: Request): String {
        client.newCall(req).execute().use { resp ->
            if (resp.code == 412 || resp.code == 429) {
                throw IOException("HTTP ${resp.code} B站评论限流/风控")
            }
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} from ${req.url.host}")
            }
            return resp.body?.string().orEmpty()
        }
    }

    private suspend fun buildCombinedCookie(): String {
        val parts = mutableListOf<String>()
        val userCookie = cookieProvider.getCookieHeader()?.trim().orEmpty()
        if (userCookie.isNotBlank()) parts.add(userCookie)
        if (guestCookies.isNotBlank()) parts.add(guestCookies)
        return parts.joinToString("; ")
    }

    private fun hmacSha256Hex(key: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TICKET_HMAC_KEY = "XgwSnGZ1p"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"
    }
}

@Serializable
private data class BiliCommentViewResponse(
    val code: Int = -1,
    val message: String = "",
    val data: BiliCommentViewData? = null,
)

@Serializable
private data class BiliCommentViewData(
    val aid: Long = 0L,
    val bvid: String = "",
    val owner: BiliCommentOwner? = null,
)

@Serializable
private data class BiliCommentOwner(
    val mid: Long = 0L,
)

@Serializable
private data class BiliCommentSpiResponse(
    val code: Int = -1,
    val data: BiliCommentSpiData? = null,
)

@Serializable
private data class BiliCommentSpiData(
    @SerialName("b_3") val b3: String = "",
    @SerialName("b_4") val b4: String = "",
)

@Serializable
private data class BiliTicketResponse(
    val code: Int = -1,
    val data: BiliTicketData? = null,
)

@Serializable
private data class BiliTicketData(
    val ticket: String = "",
)

@Serializable
private data class BiliReplyMainResponse(
    val code: Int = -1,
    val message: String = "",
    val data: BiliReplyMainData? = null,
)

@Serializable
private data class BiliReplyMainData(
    val cursor: BiliReplyCursor? = null,
    val top: BiliReplyTop? = null,
    val replies: List<BiliReplyItem>? = null,
)

@Serializable
private data class BiliReplyCursor(
    val next: Long = 0L,
    @SerialName("is_end") val isEnd: Boolean = true,
)

@Serializable
private data class BiliReplyTop(
    val upper: BiliReplyItem? = null,
)

@Serializable
private data class BiliReplyItem(
    val rpid: Long = 0L,
    val mid: Long = 0L,
    val like: Int = 0,
    val rcount: Int = 0,
    val ctime: Long = 0L,
    val member: BiliReplyMember? = null,
    val content: BiliReplyContent? = null,
    val replies: List<BiliReplyItem>? = null,
)

@Serializable
private data class BiliReplyMember(
    val uname: String = "",
)

@Serializable
private data class BiliReplyContent(
    val message: String = "",
)
