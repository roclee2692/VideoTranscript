/*
 * Bilibili official web QR login flow adapted from BiliTools AuthRepository.kt
 * (https://github.com/happycola233/BiliTools, GPL-3.0).
 */
package dev.videotranscript.engine.bilibili

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

data class BiliQrSession(
    val loginUrl: String,
    val qrcodeKey: String,
)

enum class BiliQrPollState {
    WAITING,
    SCANNED,
    CONFIRMED,
    EXPIRED,
    ERROR,
}

data class BiliQrPollResult(
    val state: BiliQrPollState,
    val message: String,
    val cookieHeader: String? = null,
)

data class BiliAccountProfile(
    val isLoggedIn: Boolean,
    val username: String = "",
    val mid: Long = 0L,
)

/**
 * Implements Bilibili's official passport QR login so users can authorize subtitle access
 * without manually copying cookies from a browser. Credentials are never logged.
 */
class BilibiliQrAuthClient(
    private val httpClient: OkHttpClient = defaultAuthClient(),
    private val passportBaseUrl: String = "https://passport.bilibili.com",
    private val apiBaseUrl: String = "https://api.bilibili.com",
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun generateQr(): BiliQrSession = withContext(Dispatchers.IO) {
        val url = "$passportBaseUrl/x/passport-login/web/qrcode/generate".toHttpUrl()
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://www.bilibili.com/")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} generating Bilibili QR")
            val body = resp.body?.string().orEmpty()
            val parsed = json.decodeFromString<QrGenerateResponse>(body)
            if (parsed.code != 0 || parsed.data == null || parsed.data.url.isBlank() || parsed.data.qrcodeKey.isBlank()) {
                throw IOException("Bilibili QR generate error (code=${parsed.code}): ${parsed.message}")
            }
            BiliQrSession(loginUrl = parsed.data.url, qrcodeKey = parsed.data.qrcodeKey)
        }
    }

    suspend fun pollQr(qrcodeKey: String): BiliQrPollResult = withContext(Dispatchers.IO) {
        val url = "$passportBaseUrl/x/passport-login/web/qrcode/poll".toHttpUrl().newBuilder()
            .addQueryParameter("qrcode_key", qrcodeKey)
            .build()
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://www.bilibili.com/")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return@withContext BiliQrPollResult(BiliQrPollState.ERROR, "HTTP ${resp.code}")
            }
            val body = resp.body?.string().orEmpty()
            val parsed = runCatching { json.decodeFromString<QrPollResponse>(body) }.getOrNull()
                ?: return@withContext BiliQrPollResult(BiliQrPollState.ERROR, "响应解析失败")
            val data = parsed.data
                ?: return@withContext BiliQrPollResult(BiliQrPollState.ERROR, parsed.message.ifBlank { "空响应" })

            when (data.code) {
                86101 -> BiliQrPollResult(BiliQrPollState.WAITING, "等待 B 站 App 扫码…")
                86090 -> BiliQrPollResult(BiliQrPollState.SCANNED, "已扫码，请在 B 站 App 中点击确认登录")
                86038 -> BiliQrPollResult(BiliQrPollState.EXPIRED, "二维码已过期，请重新生成")
                0 -> {
                    val cookieMap = LinkedHashMap<String, String>()
                    // 1. Extract from Set-Cookie headers
                    for (header in resp.headers("Set-Cookie")) {
                        val pair = header.substringBefore(";").trim().split("=", limit = 2)
                        if (pair.size == 2 && pair[0].isNotBlank() && pair[1].isNotBlank()) {
                            cookieMap[pair[0].trim()] = pair[1].trim()
                        }
                    }
                    // 2. Fallback: extract raw encoded values from cross-domain redirect URL query params (preserve %2C / + in SESSDATA)
                    data.url.toHttpUrlOrNull()?.encodedQuery?.let { encQuery ->
                        val rawPairs = encQuery.split('&').mapNotNull { seg ->
                            val idx = seg.indexOf('=')
                            if (idx > 0) seg.substring(0, idx) to seg.substring(idx + 1) else null
                        }.toMap()
                        for (key in listOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5")) {
                            val v = rawPairs[key]?.trim()
                            if (!v.isNullOrBlank()) cookieMap.putIfAbsent(key, v)
                        }
                    }
                    val headerStr = cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    if (cookieMap["SESSDATA"].isNullOrBlank()) {
                        BiliQrPollResult(BiliQrPollState.ERROR, "登录确认成功但未获取到 SESSDATA")
                    } else {
                        BiliQrPollResult(
                            state = BiliQrPollState.CONFIRMED,
                            message = "B 站授权登录成功",
                            cookieHeader = headerStr,
                        )
                    }
                }
                else -> BiliQrPollResult(
                    BiliQrPollState.ERROR,
                    data.message.ifBlank { "登录失败 (${data.code})" },
                )
            }
        }
    }

    suspend fun verifyAccount(cookieHeader: String): BiliAccountProfile = withContext(Dispatchers.IO) {
        val sanitizedCookie = cookieHeader
            .replace("\r", "")
            .replace("\n", "")
            .filter { ch -> ch == '\t' || (ch.code in 0x20..0x7E) }
            .trim()
        if (sanitizedCookie.isBlank()) return@withContext BiliAccountProfile(isLoggedIn = false)
        runCatching {
            val url = "$apiBaseUrl/x/web-interface/nav".toHttpUrl()
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://www.bilibili.com/")
                .header("Cookie", sanitizedCookie)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use BiliAccountProfile(isLoggedIn = false)
                val parsed = json.decodeFromString<NavProfileResponse>(resp.body?.string().orEmpty())
                val d = parsed.data
                BiliAccountProfile(
                    isLoggedIn = parsed.code == 0 && d?.isLogin == true,
                    username = d?.uname.orEmpty(),
                    mid = d?.mid ?: 0L,
                )
            }
        }.getOrDefault(BiliAccountProfile(isLoggedIn = false))
    }

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"

        fun defaultAuthClient(): OkHttpClient = BilibiliHttpFactory.defaultClient(connectSec = 12, readSec = 15)
    }
}

@Serializable
private data class QrGenerateResponse(
    val code: Int = -1,
    val message: String = "",
    val data: QrGenerateData? = null,
)

@Serializable
private data class QrGenerateData(
    val url: String = "",
    @SerialName("qrcode_key") val qrcodeKey: String = "",
)

@Serializable
private data class QrPollResponse(
    val code: Int = -1,
    val message: String = "",
    val data: QrPollData? = null,
)

@Serializable
private data class QrPollData(
    val code: Int = -1,
    val message: String = "",
    val url: String = "",
)

@Serializable
private data class NavProfileResponse(
    val code: Int = -1,
    val data: NavProfileData? = null,
)

@Serializable
private data class NavProfileData(
    val isLogin: Boolean = false,
    val uname: String = "",
    val mid: Long = 0L,
)
