/*
 * Engine update flow inspired by YTDLnis YTDLUpdater.kt (https://github.com/deniscerri/ytdlnis, GPL-3.0),
 * enhanced with strict origin validation, SHA2-256SUMS verification, and atomic rollback on failure.
 */
package dev.videotranscript.engine.youtube

import android.content.Context
import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.EngineChannel
import dev.videotranscript.core.model.EngineStatus
import dev.videotranscript.core.model.EngineUpdateResult
import dev.videotranscript.core.model.LogRedactor
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.VideoPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class EngineManager(
    private val cacheDirProvider: () -> File,
    private val runtime: YtDlpRuntimePort,
    private val httpClient: OkHttpClient = defaultUpdateClient(),
    private val trustedUrlValidator: (String) -> Boolean = YtDlpReleaseVerifier::isTrustedUpdateUrl,
) {
    constructor(
        appContext: Context,
        runtime: PythonYtDlpRuntime,
        httpClient: OkHttpClient = defaultUpdateClient(),
        trustedUrlValidator: (String) -> Boolean = YtDlpReleaseVerifier::isTrustedUpdateUrl,
    ) : this(
        cacheDirProvider = { appContext.cacheDir },
        runtime = runtime,
        httpClient = httpClient,
        trustedUrlValidator = trustedUrlValidator,
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun getStatus(channel: EngineChannel): EngineStatus = EngineStatus(
        currentVersion = runtime.installedVersionSync(),
        bundledVersion = PythonYtDlpRuntime.BUNDLED_YTDLP_VERSION,
        channel = channel,
        isCustomUpdated = runtime.isCustomUpdatedSync(),
        lastUpdatedMs = runtime.lastUpdatedMsSync(),
    )

    suspend fun updateEngine(
        channel: EngineChannel,
        forceReinstall: Boolean = false,
        releaseApiUrlOverride: String? = null,
    ): EngineUpdateResult = withContext(Dispatchers.IO) {
        val currentVersion = runCatching { runtime.currentVersion() }
            .getOrDefault(PythonYtDlpRuntime.BUNDLED_YTDLP_VERSION)
        val apiUrl = releaseApiUrlOverride ?: channel.releaseApiUrl

        if (!trustedUrlValidator(apiUrl)) {
            return@withContext fail(
                reason = "更新来源未通过安全域名校验",
                preservedVersion = currentVersion,
                url = apiUrl,
                detail = "Untrusted release API URL",
            )
        }

        val release = try {
            val releaseJson = fetchString(apiUrl)
            json.decodeFromString<GitHubRelease>(releaseJson)
        } catch (e: Exception) {
            return@withContext fail(
                reason = "无法获取最新引擎版本信息：${e.message ?: "网络异常"}",
                preservedVersion = currentVersion,
                url = apiUrl,
                detail = "Release metadata fetch error: ${e.javaClass.simpleName}: ${e.message}",
            )
        }

        val remoteVersion = release.tagName.trim()
        if (remoteVersion.isBlank()) {
            return@withContext fail(
                reason = "远程发布信息缺少版本号",
                preservedVersion = currentVersion,
                url = apiUrl,
                detail = "Missing tag_name in release JSON",
            )
        }

        if (!forceReinstall && remoteVersion == currentVersion) {
            return@withContext EngineUpdateResult.AlreadyUpToDate(currentVersion)
        }

        val binaryAsset = release.assets.firstOrNull { it.name == "yt-dlp" }
            ?: return@withContext fail(
                reason = "发布包中未找到 yt-dlp 资产",
                preservedVersion = currentVersion,
                url = apiUrl,
                detail = "Asset 'yt-dlp' missing in release $remoteVersion",
            )

        val checksumAsset = release.assets.firstOrNull { it.name == "SHA2-256SUMS" }
            ?: return@withContext fail(
                reason = "发布包缺少官方 SHA2-256SUMS 校验文件，已中止更新以保护旧版本",
                preservedVersion = currentVersion,
                url = apiUrl,
                detail = "Asset 'SHA2-256SUMS' missing in release $remoteVersion",
            )

        if (!trustedUrlValidator(binaryAsset.downloadUrl) ||
            !trustedUrlValidator(checksumAsset.downloadUrl)
        ) {
            return@withContext fail(
                reason = "更新文件下载地址不在官方信任域名范围内，已中止更新",
                preservedVersion = currentVersion,
                url = binaryAsset.downloadUrl,
                detail = "Untrusted download URL host",
            )
        }

        val expectedSha256 = try {
            val sumsText = fetchString(checksumAsset.downloadUrl)
            YtDlpReleaseVerifier.parseExpectedSha256(sumsText, "yt-dlp")
                ?: return@withContext fail(
                    reason = "无法从官方校验文件中解析 yt-dlp 的 SHA-256 哈希",
                    preservedVersion = currentVersion,
                    url = checksumAsset.downloadUrl,
                    detail = "No SHA2-256SUMS entry matched 'yt-dlp'",
                )
        } catch (e: Exception) {
            return@withContext fail(
                reason = "下载官方校验文件失败：${e.message ?: "网络异常"}",
                preservedVersion = currentVersion,
                url = checksumAsset.downloadUrl,
                detail = "${e.javaClass.simpleName}: ${e.message}",
            )
        }

        var stagedFile: File? = null
        try {
            val file = File.createTempFile("ytdlp_stage_", ".bin", cacheDirProvider().apply { mkdirs() })
            stagedFile = file
            downloadToFile(binaryAsset.downloadUrl, file)

            if (!YtDlpReleaseVerifier.isPlausibleYtDlpZipapp(file)) {
                return@withContext fail(
                    reason = "下载的引擎文件结构异常，已保留旧版本",
                    preservedVersion = currentVersion,
                    url = binaryAsset.downloadUrl,
                    detail = "Downloaded file failed zipapp magic/size check (size=${file.length()})",
                )
            }

            val actualSha256 = YtDlpReleaseVerifier.computeSha256(file)
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                return@withContext fail(
                    reason = "文件 SHA-256 完整性校验不匹配，已拒绝安装并保留旧版本",
                    preservedVersion = currentVersion,
                    url = binaryAsset.downloadUrl,
                    detail = "SHA-256 mismatch expected=$expectedSha256 actual=$actualSha256",
                )
            }

            val verifiedVersion = runtime.atomicReplaceYtDlp(file, remoteVersion)
            EngineUpdateResult.Updated(
                fromVersion = currentVersion,
                toVersion = verifiedVersion,
                sha256 = actualSha256,
            )
        } catch (e: Exception) {
            fail(
                reason = "更新安装失败，已自动回滚并保留旧版本（$currentVersion）：${e.message ?: "未知错误"}",
                preservedVersion = currentVersion,
                url = binaryAsset.downloadUrl,
                detail = "${e.javaClass.simpleName}: ${e.message}",
            )
        } finally {
            stagedFile?.delete()
        }
    }

    private fun fetchString(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "VideoTranscript-Android")
            .header("Accept", "application/vnd.github+json")
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun downloadToFile(url: String, destination: File) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "VideoTranscript-Android")
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Empty download body")
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    input.copyTo(output)
                }
            }
        }
    }

    private fun fail(
        reason: String,
        preservedVersion: String,
        url: String,
        detail: String,
    ): EngineUpdateResult.Failed = EngineUpdateResult.Failed(
        reason = reason,
        preservedVersion = preservedVersion,
        diagnostic = DiagnosticInfo(
            errorType = SubtitleErrorType.ENGINE_FAILURE,
            platform = VideoPlatform.YOUTUBE,
            sanitizedUrl = LogRedactor.describeUrl(url),
            engineVersion = "yt-dlp $preservedVersion",
            detail = detail,
        ),
    )

    companion object {
        fun defaultUpdateClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }
}

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
private data class GitHubAsset(
    val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
)
