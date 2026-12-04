package dev.videotranscript.app.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores optional user-provided platform cookies (e.g., Bilibili SESSDATA or YouTube Netscape cookies)
 * encrypted at rest using an AES-256-GCM key backed by Android Keystore.
 */
class SecureCredentialStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun saveBilibiliCookie(rawCookie: String) = withContext(Dispatchers.IO) {
        val sanitized = rawCookie
            .replace("\r", "")
            .replace("\n", "")
            .filter { ch -> ch == '\t' || (ch.code in 0x20..0x7E) }
            .trim()
        saveSecret(KEY_BILIBILI_COOKIE, sanitized)
    }

    suspend fun getBilibiliCookie(): String? = withContext(Dispatchers.IO) {
        readSecret(KEY_BILIBILI_COOKIE)
            ?.replace("\r", "")
            ?.replace("\n", "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    suspend fun clearBilibiliCookie() = withContext(Dispatchers.IO) {
        prefs.edit().remove(KEY_BILIBILI_COOKIE).apply()
    }

    suspend fun saveYouTubeCookies(netscapeCookies: String) = withContext(Dispatchers.IO) {
        saveSecret(KEY_YOUTUBE_COOKIES, netscapeCookies.trim())
    }

    suspend fun getYouTubeCookies(): String? = withContext(Dispatchers.IO) {
        readSecret(KEY_YOUTUBE_COOKIES)
    }

    suspend fun clearYouTubeCookies() = withContext(Dispatchers.IO) {
        prefs.edit().remove(KEY_YOUTUBE_COOKIES).apply()
    }

    suspend fun saveLlmApiKey(providerId: String, apiKey: String) = withContext(Dispatchers.IO) {
        saveSecret("${KEY_LLM_API_PREFIX}${providerId.lowercase()}", apiKey.trim())
    }

    suspend fun getLlmApiKey(providerId: String): String? = withContext(Dispatchers.IO) {
        readSecret("${KEY_LLM_API_PREFIX}${providerId.lowercase()}")
    }

    suspend fun clearLlmApiKey(providerId: String) = withContext(Dispatchers.IO) {
        prefs.edit().remove("${KEY_LLM_API_PREFIX}${providerId.lowercase()}").apply()
    }

    fun hasLlmApiKey(providerId: String): Boolean =
        !prefs.getString("${KEY_LLM_API_PREFIX}${providerId.lowercase()}", null).isNullOrBlank()

    suspend fun saveYouTubeDataApiKey(apiKey: String) = withContext(Dispatchers.IO) {
        saveSecret(KEY_YT_DATA_API_KEY, apiKey.trim())
    }

    suspend fun getYouTubeDataApiKey(): String? = withContext(Dispatchers.IO) {
        readSecret(KEY_YT_DATA_API_KEY)
    }

    suspend fun clearYouTubeDataApiKey() = withContext(Dispatchers.IO) {
        prefs.edit().remove(KEY_YT_DATA_API_KEY).apply()
    }

    fun hasYouTubeDataApiKey(): Boolean = !prefs.getString(KEY_YT_DATA_API_KEY, null).isNullOrBlank()

    fun hasBilibiliCookie(): Boolean = !prefs.getString(KEY_BILIBILI_COOKIE, null).isNullOrBlank()

    fun hasYouTubeCookies(): Boolean = !prefs.getString(KEY_YOUTUBE_COOKIES, null).isNullOrBlank()

    suspend fun savePendingOpenRouterVerifier(verifier: String) = withContext(Dispatchers.IO) {
        saveSecret(KEY_OR_PKCE_VERIFIER, verifier.trim())
        prefs.edit().putLong(KEY_OR_PKCE_EXPIRES_MS, System.currentTimeMillis() + PKCE_TTL_MS).apply()
    }

    suspend fun consumePendingOpenRouterVerifier(): String? = withContext(Dispatchers.IO) {
        val expiresAt = prefs.getLong(KEY_OR_PKCE_EXPIRES_MS, 0L)
        val verifier = readSecret(KEY_OR_PKCE_VERIFIER)
        prefs.edit()
            .remove(KEY_OR_PKCE_VERIFIER)
            .remove(KEY_OR_PKCE_EXPIRES_MS)
            .apply()
        if (verifier.isNullOrBlank() || (expiresAt > 0L && System.currentTimeMillis() > expiresAt)) {
            null
        } else {
            verifier
        }
    }

    private fun saveSecret(key: String, plainText: String) {
        if (plainText.isBlank()) {
            prefs.edit().remove(key).apply()
            return
        }
        val secretKey = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(1 + iv.size + ciphertext.size)
        payload[0] = iv.size.toByte()
        System.arraycopy(iv, 0, payload, 1, iv.size)
        System.arraycopy(ciphertext, 0, payload, 1 + iv.size, ciphertext.size)
        val encoded = Base64.encodeToString(payload, Base64.NO_WRAP)
        prefs.edit().putString(key, encoded).apply()
    }

    private fun readSecret(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return runCatching {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size < 14) return null
            val ivLen = payload[0].toInt() and 0xFF
            if (ivLen <= 0 || payload.size <= 1 + ivLen) return null
            val iv = payload.copyOfRange(1, 1 + ivLen)
            val ciphertext = payload.copyOfRange(1 + ivLen, payload.size)
            val secretKey = getOrCreateKeystoreKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "videotranscript_cred_aes_gcm_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFS_NAME = "vt_secure_credentials"
        private const val KEY_BILIBILI_COOKIE = "enc_bili_cookie"
        private const val KEY_YOUTUBE_COOKIES = "enc_yt_cookies"
        private const val KEY_LLM_API_PREFIX = "enc_llm_key_"
        private const val KEY_YT_DATA_API_KEY = "enc_yt_data_api_key"
        private const val KEY_OR_PKCE_VERIFIER = "enc_or_pkce_verifier"
        private const val KEY_OR_PKCE_EXPIRES_MS = "or_pkce_expires_ms"
        private const val PKCE_TTL_MS = 15 * 60 * 1000L
    }
}
