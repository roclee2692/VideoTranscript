package dev.videotranscript.engine.youtube

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Verifies yt-dlp update origin URLs and SHA-256 integrity against official SHA2-256SUMS.
 */
object YtDlpReleaseVerifier {

    private val ALLOWED_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    fun isTrustedUpdateUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase()
        return host in ALLOWED_HOSTS
    }

    /**
     * Parses yt-dlp's official SHA2-256SUMS text and returns the 64-char lowercase hex digest for [assetName].
     */
    fun parseExpectedSha256(checksumsContent: String, assetName: String = "yt-dlp"): String? {
        for (rawLine in checksumsContent.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"), limit = 2)
            if (parts.size == 2) {
                val hash = parts[0].lowercase()
                val file = parts[1].removePrefix("*").trim()
                if (file == assetName && SHA256_HEX_REGEX.matches(hash)) {
                    return hash
                }
            }
        }
        return null
    }

    fun computeSha256(file: File): String = file.inputStream().use { computeSha256(it) }

    fun computeSha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Sanity-checks that the downloaded yt-dlp zipapp starts with a valid shebang (#!) or ZIP header (PK).
     */
    fun isPlausibleYtDlpZipapp(file: File): Boolean {
        if (!file.exists() || file.length() < 100_000L) return false
        val header = ByteArray(4)
        val read = file.inputStream().use { it.read(header) }
        if (read < 2) return false
        val isShebang = header[0] == '#'.code.toByte() && header[1] == '!'.code.toByte()
        val isZip = header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
        return isShebang || isZip
    }

    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
}
