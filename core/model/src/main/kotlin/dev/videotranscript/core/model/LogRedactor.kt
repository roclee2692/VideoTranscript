/*
 * Adapted in part from BiliTools (https://github.com/happycola233/BiliTools),
 * licensed under the GNU General Public License v3.0.
 */
package dev.videotranscript.core.model

import java.net.URI
import java.net.URLDecoder

/**
 * Redacts cookies, auth tokens, sensitive query parameters, and IP addresses
 * before exposing diagnostic reports to the user or clipboard.
 */
object LogRedactor {
    private val QUERY_ALLOWLIST = setOf(
        "v", "bvid", "aid", "avid", "cid", "p", "list", "t", "lang",
    )
    private val SAFE_ID = Regex("[a-zA-Z0-9_-]+")
    private val URL_REGEX = Regex("https?://[^\\s<>\"'\\\\]+", RegexOption.IGNORE_CASE)
    private val HEADER_REGEX = Regex("(?im)\\b(Cookie|Set-Cookie|Authorization)[\"']?\\s*[:=]\\s*(?:(?!\\s+(?:GET|POST|PUT|DELETE|HEAD|https?://))[^\\r\\n])*")
    private val SECRET_REGEX = Regex(
        "(?i)\\b(SESSDATA|bili_jct|DedeUserID__ckMd5|DedeUserID|buvid3|buvid4|sid|refresh_token|access_key|access_token|csrf|token|cookie|password|api_key|key)([\"']?\\s*[:=]\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s;,&}\\]\"']+)",
    )
    private val IPV4_REGEX = Regex("(?<![\\w.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\w.])")
    private val IPV6_REGEX = Regex("(?i)(?<![\\w:])(?:[0-9a-f]{0,4}:){2,}[0-9a-f]{0,4}(?:%[\\w]+)?(?![\\w:])")

    fun describeUrl(value: String): String {
        val uri = try {
            URI(value.replace("\\u0026", "&"))
        } catch (_: Exception) {
            return "<invalid-url>"
        }
        val host = uri.host?.lowercase() ?: return "<invalid-url>"
        val path = uri.rawPath.orEmpty()
        val rebuilt = buildString {
            append(uri.scheme ?: "https")
            append("://")
            append(host)
            append(path)
            uri.rawQuery?.let { query ->
                append('?')
                append(
                    query.split('&').joinToString("&") { param ->
                        val name = param.substringBefore('=')
                        val decodedName = decode(name)
                        val rawVal = param.substringAfter('=', "")
                        val keep = decodedName in QUERY_ALLOWLIST && SAFE_ID.matches(decode(rawVal))
                        "$name=${if (keep) rawVal else "<redacted>"}"
                    },
                )
            }
        }
        return hideIp(rebuilt)
    }

    fun redact(text: String): String {
        var result = URL_REGEX.replace(text) { describeUrl(it.value) }
        result = HEADER_REGEX.replace(result) { "${it.groupValues[1]}: <redacted>" }
        result = SECRET_REGEX.replace(result) { "${it.groupValues[1]}${it.groupValues[2]}<redacted>" }
        return hideIp(result)
    }

    private fun hideIp(text: String): String {
        val noV4 = IPV4_REGEX.replace(text, "<ip>")
        return IPV6_REGEX.replace(noV4) { match ->
            if (match.value.count { it == ':' } >= 4 || "::" in match.value) "<ip>" else match.value
        }
    }

    private fun decode(text: String): String = try {
        URLDecoder.decode(text, "UTF-8")
    } catch (_: IllegalArgumentException) {
        ""
    }
}
