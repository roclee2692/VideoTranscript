/*
 * Adapted from BiliTools (https://github.com/happycola233/BiliTools),
 * licensed under the GNU General Public License v3.0.
 */
package dev.videotranscript.engine.bilibili

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class WbiSigner(
    private val fetchNavJson: suspend () -> String,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile
    private var cachedMixinKey: String? = null
    @Volatile
    private var lastUpdateMs: Long = 0L

    suspend fun signedUrl(baseUrl: String, params: Map<String, String>): HttpUrl {
        val mixinKey = getMixinKey()
        val wts = (clockMs() / 1000L).toString()
        val merged = params.toMutableMap().apply {
            putIfAbsent("dm_img_str", DEFAULT_DM_IMG_STR)
            putIfAbsent("dm_cover_img_str", DEFAULT_DM_COVER_IMG_STR)
            putIfAbsent("dm_img_list", "[]")
            put("wts", wts)
        }
        val filtered = merged.mapValues { (_, v) -> v.replace(ILLEGAL_CHARS, "") }
        val sortedKeys = filtered.keys.sorted()
        val query = sortedKeys.joinToString("&") { key ->
            val value = filtered[key].orEmpty()
            "${encode(key)}=${encode(value)}"
        }
        val wRid = md5(query + mixinKey)
        val builder = baseUrl.toHttpUrl().newBuilder()
        for (key in sortedKeys) {
            builder.addEncodedQueryParameter(encode(key), encode(filtered[key].orEmpty()))
        }
        builder.addEncodedQueryParameter("w_rid", wRid)
        return builder.build()
    }

    fun invalidateCache() {
        cachedMixinKey = null
        lastUpdateMs = 0L
    }

    private suspend fun getMixinKey(): String {
        val now = clockMs()
        val cached = cachedMixinKey
        if (cached != null && now - lastUpdateMs < TimeUnit.MINUTES.toMillis(10)) {
            return cached
        }
        val body = fetchNavJson()
        val nav = json.decodeFromString<NavResponse>(body)
        val wbiImg = nav.data?.wbiImg
            ?: throw IllegalStateException("Missing wbi_img in Bilibili nav response (code=${nav.code})")
        val imgKey = wbiImg.imgUrl.substringAfterLast("/").substringBefore(".")
        val subKey = wbiImg.subUrl.substringAfterLast("/").substringBefore(".")
        val rawKey = imgKey + subKey
        if (rawKey.length < 64) {
            throw IllegalStateException("Unexpected WBI key length: ${rawKey.length}")
        }
        val mixinKey = MIXIN_KEY_ENC_TAB
            .map { idx -> rawKey[idx] }
            .joinToString("")
            .substring(0, 32)
        cachedMixinKey = mixinKey
        lastUpdateMs = now
        return mixinKey
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    companion object {
        private val ILLEGAL_CHARS = "[!'()*]".toRegex()
        private const val DEFAULT_DM_IMG_STR = "bm8gd2ViZ2"
        private const val DEFAULT_DM_COVER_IMG_STR = "bm8gd2ViZ2wgZXh0ZW5zaW"
        private val MIXIN_KEY_ENC_TAB = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
        )
    }
}

@Serializable
private data class NavResponse(
    val code: Int = -1,
    val message: String = "",
    val data: NavData? = null,
)

@Serializable
private data class NavData(
    @SerialName("wbi_img") val wbiImg: WbiImg? = null,
)

@Serializable
private data class WbiImg(
    @SerialName("img_url") val imgUrl: String = "",
    @SerialName("sub_url") val subUrl: String = "",
)
