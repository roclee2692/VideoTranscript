package dev.videotranscript.core.link

import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.LogRedactor
import dev.videotranscript.core.model.ResolvedVideoLink
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.VideoPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

interface RedirectResolver {
    /**
     * Resolves a single HTTP hop without auto-following redirects.
     * Returns the absolute Location target if a 3xx redirect is returned, or null if no redirect.
     */
    suspend fun resolveSingleHop(url: String): String?
}

private object PreferIpv4Dns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val all = Dns.SYSTEM.lookup(hostname)
        val ipv4 = all.filterIsInstance<Inet4Address>()
        return if (ipv4.isNotEmpty()) ipv4 + all.filterNot { it is Inet4Address } else all
    }
}

class OkHttpRedirectResolver(
    baseClient: OkHttpClient = defaultNoRedirectClient(),
) : RedirectResolver {

    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val directClient: OkHttpClient = baseClient.newBuilder()
        .proxy(Proxy.NO_PROXY)
        .dns(PreferIpv4Dns)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun resolveSingleHop(url: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        val isBiliShort = url.contains("bili2233.cn", ignoreCase = true) ||
            url.contains("b23.tv", ignoreCase = true) ||
            url.contains("acg.tv", ignoreCase = true)

        try {
            executeSingleHop(client, request)
        } catch (firstErr: IOException) {
            if (!isBiliShort) throw firstErr
            // Retry directly bypassing explicit system HTTP proxy for Bilibili domestic short hosts
            try {
                executeSingleHop(directClient, request)
            } catch (_: IOException) {
                throw firstErr
            }
        }
    }

    private fun executeSingleHop(httpClient: OkHttpClient, request: Request): String? {
        httpClient.newCall(request).execute().use { response ->
            if (response.code in REDIRECT_CODES) {
                val location = response.header("Location")?.trim()
                if (!location.isNullOrEmpty()) {
                    return response.request.url.resolve(location)?.toString()
                }
            }
            return null
        }
    }

    companion object {
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"

        fun defaultNoRedirectClient(): OkHttpClient = OkHttpClient.Builder()
            .dns(PreferIpv4Dns)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

/**
 * Extracts, resolves (via real HTTP redirects), cleans tracking parameters,
 * and canonicalizes Bilibili and YouTube links from raw URLs or full share copy.
 */
class LinkResolver(
    private val redirectResolver: RedirectResolver = OkHttpRedirectResolver(),
) {

    suspend fun resolve(rawInput: String): ResolvedVideoLink {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            throw unrecognized(rawInput, "Empty input")
        }

        // 1. Try extracting URLs embedded in share text (including Chinese copy glued to URLs).
        // Skip non-video platform URLs (e.g. channel/space links) before failing so later video URLs succeed.
        val candidates = extractUrlCandidates(trimmed)
        var firstNetworkError: SubtitleExtractionException? = null
        for (candidate in candidates) {
            val httpUrl = normalizeScheme(candidate).toHttpUrlOrNull() ?: continue
            val host = httpUrl.host.lowercase()
            if (isBilibiliShortHost(host) || isBilibiliHost(host) || isYouTubeHost(host)) {
                try {
                    return resolveUrl(httpUrl, trimmed)
                } catch (e: SubtitleExtractionException) {
                    if (e.errorType == SubtitleErrorType.UNRECOGNIZED_LINK) {
                        continue
                    }
                    if (firstNetworkError == null) firstNetworkError = e
                }
            }
        }

        // 2. Fallback: direct BV or AV identifier in plain text (e.g. "BV1xx411c7mD" or "av170001")
        extractDirectBilibiliId(trimmed)?.let { direct ->
            return direct.copy(rawInput = trimmed)
        }

        if (firstNetworkError != null) throw firstNetworkError
        throw unrecognized(trimmed, "No supported Bilibili or YouTube URL/ID found in input")
    }

    private suspend fun resolveUrl(initialUrl: HttpUrl, rawInput: String): ResolvedVideoLink {
        var currentUrl = initialUrl
        val chain = mutableListOf(initialUrl.toString())

        // Fast-path: short links carrying explicit BV/AV IDs (e.g. b23.tv/BV1xx411c7mD) need no network hop
        tryParseCanonical(currentUrl, rawInput, chain)?.let { return it }

        // Follow real HTTP redirects hop-by-hop ONLY while on short/redirect hosts.
        // Crucially, do NOT replace bili2233.cn with b23.tv and do NOT keep fetching www.bilibili.com HTML
        // once a canonical video URL is already obtained (avoids Bilibili WAF HTTP 412).
        var hops = 0
        while (isRedirectHost(currentUrl.host.lowercase()) && hops < MAX_REDIRECT_HOPS) {
            val nextUrlStr = try {
                redirectResolver.resolveSingleHop(currentUrl.toString())
            } catch (e: IOException) {
                // If short link path already contains an explicit BV/AV ID (e.g. b23.tv/BV1xx411c7mD),
                // check whether network failed; for opaque short codes we must fail as NETWORK_ERROR.
                val isBili = isBilibiliShortHost(currentUrl.host.lowercase())
                val splitHint = if (isBili) {
                    " 若已开启海外代理/VPN，请在代理分流规则中将 bili2233.cn、b23.tv、bilibili.com 设为直连（DIRECT）。"
                } else {
                    ""
                }
                throw SubtitleExtractionException(
                    errorType = SubtitleErrorType.NETWORK_ERROR,
                    userMessage = "短链接重定向失败：${e.message ?: "网络连接异常"}。$splitHint",
                    diagnostic = DiagnosticInfo(
                        errorType = SubtitleErrorType.NETWORK_ERROR,
                        platform = if (isBili) VideoPlatform.BILIBILI else VideoPlatform.YOUTUBE,
                        sanitizedUrl = LogRedactor.describeUrl(currentUrl.toString()),
                        detail = "Short link redirect error (${currentUrl.host}): ${e.javaClass.simpleName}: ${e.message}",
                    ),
                    cause = e,
                )
            }

            if (nextUrlStr == null) {
                // No further redirect returned by server; stop hopping and attempt parsing current URL.
                break
            }

            val nextUrl = nextUrlStr.toHttpUrlOrNull() ?: break
            chain.add(nextUrl.toString())
            currentUrl = nextUrl
            hops++

            // Stop immediately once we land on a canonical platform host with a parseable video URL.
            if (isBilibiliHost(currentUrl.host.lowercase()) || isYouTubeHost(currentUrl.host.lowercase())) {
                tryParseCanonical(currentUrl, rawInput, chain)?.let { return it }
            }
        }

        tryParseCanonical(currentUrl, rawInput, chain)?.let { return it }

        throw unrecognized(
            rawInput,
            "Unsupported or non-video link after redirect resolution: ${LogRedactor.describeUrl(currentUrl.toString())}",
        )
    }

    private fun tryParseCanonical(
        url: HttpUrl,
        rawInput: String,
        chain: List<String>,
    ): ResolvedVideoLink? {
        val host = url.host.lowercase()
        return when {
            isBilibiliHost(host) || isBilibiliShortHost(host) -> parseBilibiliUrl(url, rawInput, chain)
            isYouTubeHost(host) -> parseYouTubeUrl(url, rawInput, chain)
            else -> null
        }
    }

    private fun parseBilibiliUrl(
        url: HttpUrl,
        rawInput: String,
        chain: List<String>,
    ): ResolvedVideoLink? {
        val page = url.queryParameter("p")?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val segments = url.pathSegments.filter { it.isNotBlank() }

        // Check path segments for BV or av IDs (supports /video/BV..., /s/video/BV..., /BV..., etc.)
        for (segment in segments) {
            BV_EXACT_REGEX.matchEntire(segment)?.let { match ->
                val bvid = match.value
                return ResolvedVideoLink(
                    platform = VideoPlatform.BILIBILI,
                    canonicalUrl = buildBilibiliCanonical(bvid, page),
                    videoId = bvid,
                    aid = null,
                    pageNumber = page,
                    rawInput = rawInput,
                    redirectChain = chain,
                )
            }
            AV_EXACT_REGEX.matchEntire(segment)?.let { match ->
                val aid = match.groupValues[1].toLongOrNull()?.takeIf { it > 0L } ?: return@let
                val avId = "av$aid"
                return ResolvedVideoLink(
                    platform = VideoPlatform.BILIBILI,
                    canonicalUrl = buildBilibiliCanonical(avId, page),
                    videoId = avId,
                    aid = aid,
                    pageNumber = page,
                    rawInput = rawInput,
                    redirectChain = chain,
                )
            }
        }

        // Check query parameters (e.g. festival or watchlater ?bvid=... or ?aid=...)
        url.queryParameter("bvid")?.let { qBvid ->
            if (BV_EXACT_REGEX.matches(qBvid)) {
                return ResolvedVideoLink(
                    platform = VideoPlatform.BILIBILI,
                    canonicalUrl = buildBilibiliCanonical(qBvid, page),
                    videoId = qBvid,
                    aid = null,
                    pageNumber = page,
                    rawInput = rawInput,
                    redirectChain = chain,
                )
            }
        }
        url.queryParameter("aid")?.toLongOrNull()?.takeIf { it > 0L }?.let { aid ->
            val avId = "av$aid"
            return ResolvedVideoLink(
                platform = VideoPlatform.BILIBILI,
                canonicalUrl = buildBilibiliCanonical(avId, page),
                videoId = avId,
                aid = aid,
                pageNumber = page,
                rawInput = rawInput,
                redirectChain = chain,
            )
        }

        return null
    }

    private fun parseYouTubeUrl(
        url: HttpUrl,
        rawInput: String,
        chain: List<String>,
    ): ResolvedVideoLink? {
        val host = url.host.lowercase()
        val segments = url.pathSegments.filter { it.isNotBlank() }

        val rawVideoId: String? = when {
            host == "youtu.be" || host == "www.youtu.be" -> segments.firstOrNull()
            segments.firstOrNull().equals("watch", ignoreCase = true) -> url.queryParameter("v")
            segments.firstOrNull()?.lowercase() in setOf("shorts", "live", "embed", "v") ->
                segments.getOrNull(1)
            else -> url.queryParameter("v")
        }

        val videoId = rawVideoId?.takeIf { YOUTUBE_ID_REGEX.matches(it) } ?: return null
        return ResolvedVideoLink(
            platform = VideoPlatform.YOUTUBE,
            canonicalUrl = "https://www.youtube.com/watch?v=$videoId",
            videoId = videoId,
            pageNumber = 1,
            rawInput = rawInput,
            redirectChain = chain,
        )
    }

    private fun extractDirectBilibiliId(text: String): ResolvedVideoLink? {
        BV_INLINE_REGEX.find(text)?.let { match ->
            val bvid = match.value
            val p = PAGE_PARAM_REGEX.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 1
            return ResolvedVideoLink(
                platform = VideoPlatform.BILIBILI,
                canonicalUrl = buildBilibiliCanonical(bvid, p),
                videoId = bvid,
                pageNumber = p,
            )
        }
        AV_INLINE_REGEX.find(text)?.let { match ->
            val aid = match.groupValues[1].toLongOrNull()?.takeIf { it > 0L } ?: return@let
            val avId = "av$aid"
            val p = PAGE_PARAM_REGEX.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 1
            return ResolvedVideoLink(
                platform = VideoPlatform.BILIBILI,
                canonicalUrl = buildBilibiliCanonical(avId, p),
                videoId = avId,
                aid = aid,
                pageNumber = p,
            )
        }
        return null
    }

    private fun buildBilibiliCanonical(id: String, page: Int): String =
        if (page > 1) {
            "https://www.bilibili.com/video/$id?p=$page"
        } else {
            "https://www.bilibili.com/video/$id"
        }

    private fun extractUrlCandidates(text: String): List<String> {
        val found = LinkedHashSet<String>()
        URL_WITH_SCHEME_REGEX.findAll(text).forEach { match ->
            found.add(trimTrailingPunctuation(match.value))
        }
        KNOWN_DOMAIN_WITHOUT_SCHEME_REGEX.findAll(text).forEach { match ->
            found.add(trimTrailingPunctuation(match.value))
        }
        return found.toList()
    }

    private fun trimTrailingPunctuation(raw: String): String =
        raw.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'', '>', '。', '，', '！', '？', '】', '」')

    private fun normalizeScheme(candidate: String): String =
        if (candidate.startsWith("http://", ignoreCase = true) ||
            candidate.startsWith("https://", ignoreCase = true)
        ) {
            candidate
        } else {
            "https://$candidate"
        }

    private fun isBilibiliHost(host: String): Boolean =
        host == "bilibili.com" || host.endsWith(".bilibili.com")

    private fun isBilibiliShortHost(host: String): Boolean =
        host == "b23.tv" || host == "bili2233.cn" || host == "acg.tv"

    private fun isYouTubeHost(host: String): Boolean =
        host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtu.be" ||
            host == "www.youtu.be"

    private fun isRedirectHost(host: String): Boolean =
        isBilibiliShortHost(host)

    private fun unrecognized(rawInput: String, detail: String): SubtitleExtractionException =
        SubtitleExtractionException(
            errorType = SubtitleErrorType.UNRECOGNIZED_LINK,
            userMessage = SubtitleErrorType.UNRECOGNIZED_LINK.titleZh,
            diagnostic = DiagnosticInfo(
                errorType = SubtitleErrorType.UNRECOGNIZED_LINK,
                sanitizedUrl = LogRedactor.redact(rawInput.take(200)),
                detail = detail,
            ),
        )

    companion object {
        private const val MAX_REDIRECT_HOPS = 6

        private val URL_WITH_SCHEME_REGEX = Regex(
            "https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+",
            RegexOption.IGNORE_CASE,
        )
        private val KNOWN_DOMAIN_WITHOUT_SCHEME_REGEX = Regex(
            "(?<![A-Za-z0-9._:/-])" +
                "(?:(?:[A-Za-z0-9-]+\\.)*bilibili\\.com|b23\\.tv|bili2233\\.cn|acg\\.tv|(?:[A-Za-z0-9-]+\\.)*youtube\\.com|youtu\\.be)" +
                "/[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+",
            RegexOption.IGNORE_CASE,
        )
        private val BV_EXACT_REGEX = Regex("^BV[0-9A-Za-z]{10}$")
        private val AV_EXACT_REGEX = Regex("^[aA][vV](\\d+)$")
        private val BV_INLINE_REGEX = Regex("(?<![A-Za-z0-9])BV[0-9A-Za-z]{10}(?![A-Za-z0-9])")
        private val AV_INLINE_REGEX = Regex("(?<![A-Za-z0-9])[aA][vV](\\d+)(?![A-Za-z0-9])")
        private val PAGE_PARAM_REGEX = Regex("[?&]p=(\\d+)")
        private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    }
}
