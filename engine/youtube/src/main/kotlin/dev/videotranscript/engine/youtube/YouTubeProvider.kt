package dev.videotranscript.engine.youtube

import dev.videotranscript.core.model.CompletenessStatus
import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.ExtractionRequest
import dev.videotranscript.core.model.ExtractionStatus
import dev.videotranscript.core.model.FailedLanguageAttempt
import dev.videotranscript.core.model.LogRedactor
import dev.videotranscript.core.model.RawSubtitleFormat
import dev.videotranscript.core.model.SavedTrackTranscript
import dev.videotranscript.core.model.SubtitleCue
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.SubtitleProvider
import dev.videotranscript.core.model.SubtitleTrack
import dev.videotranscript.core.model.TranscriptResult
import dev.videotranscript.core.model.VideoPlatform
import dev.videotranscript.core.transcript.SubtitleIntegrityValidator
import dev.videotranscript.core.transcript.SubtitleParsers
import dev.videotranscript.core.transcript.TranscriptProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

fun interface YouTubeCookiesProvider {
    suspend fun getNetscapeCookies(): String?
}

/**
 * Extracts YouTube subtitles safely without downloading video/audio or bursting 12+ tracks:
 * - Targets Chinese (`zh`) & English (`en`) ONLY by default, at most ONE best track per language.
 * - Fetches tracks strictly sequentially with polite pacing and HTTP 429 Retry-After backoff.
 * - Persists each succeeded language immediately via [ExtractionRequest.onTrackSaved] so a 429 on
 *   the second language NEVER wipes the first succeeded language (`ExtractionStatus.PARTIAL_SUCCESS`).
 * - Supports segmented/HLS subtitle playlists (`#EXTM3U`) with per-chunk disk checkpointing & resume
 *   and timeline integrity verification for 1h / 3h / 5h+ long videos.
 */
class YouTubeProvider(
    private val commandRunner: YtDlpCommandRunner,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val cookiesProvider: YouTubeCookiesProvider = YouTubeCookiesProvider { null },
    private val tempDirProvider: () -> File = { File(System.getProperty("java.io.tmpdir") ?: ".") },
    private val checkpointRootProvider: () -> File = { File(tempDirProvider(), "vt_checkpoints") },
    private val maxRetries: Int = 2,
    private val interTrackDelayMs: Long = 650L,
    private val maxRetryAfterMs: Long = 15_000L,
) : SubtitleProvider {

    override fun supports(platform: VideoPlatform): Boolean = platform == VideoPlatform.YOUTUBE

    override suspend fun extract(request: ExtractionRequest): TranscriptResult {
        val link = request.link
        if (link.platform != VideoPlatform.YOUTUBE) {
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.UNRECOGNIZED_LINK,
                userMessage = "非 YouTube 视频链接",
            )
        }

        val engineVersion = runCatching { commandRunner.currentVersion() }.getOrDefault("unknown")
        val cookiesText = cookiesProvider.getNetscapeCookies()?.trim().orEmpty()
        var tempCookieFile: File? = null

        try {
            request.onProgress("正在通过 yt-dlp 查询可用字幕轨道（不下载视频）…")
            val args = mutableListOf(
                "--skip-download",
                "--no-playlist",
                "--no-warnings",
                "--dump-single-json",
                "--socket-timeout", "20",
            )
            if (cookiesText.isNotBlank()) {
                tempCookieFile = File.createTempFile("vt_yt_c_", ".txt", tempDirProvider()).apply {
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

            var cmdResult = runWithRetry(args)
            if (cmdResult.exitCode != 0 || cmdResult.stdout.isBlank()) {
                val initialError = YtDlpErrorClassifier.classify(
                    stderr = cmdResult.stderr.ifBlank { "Exit code ${cmdResult.exitCode} with empty output" },
                    url = link.canonicalUrl,
                    engineVersion = engineVersion,
                )
                // Only attempt a single alternate client fallback on extractor/engine glitches (never on 429/auth/private)
                if (initialError.errorType == SubtitleErrorType.ENGINE_FAILURE) {
                    request.onProgress("默认客户端解析异常，正在尝试备用客户端提取轨道…")
                    val fallbackArgs = args.dropLast(1) + listOf(
                        "--extractor-args", "youtube:player_client=android_vr,tv_simply",
                        link.canonicalUrl,
                    )
                    val fallbackResult = commandRunner.run(fallbackArgs)
                    if (fallbackResult.exitCode == 0 && fallbackResult.stdout.isNotBlank()) {
                        cmdResult = fallbackResult
                    } else {
                        throw initialError
                    }
                } else {
                    throw initialError
                }
            }

            val metadata = try {
                YouTubeTrackSelector.parseMetadata(cmdResult.stdout)
            } catch (e: Exception) {
                throw SubtitleExtractionException(
                    errorType = SubtitleErrorType.ENGINE_FAILURE,
                    userMessage = "解析 YouTube 字幕元信息失败，请尝试更新解析引擎",
                    diagnostic = DiagnosticInfo(
                        errorType = SubtitleErrorType.ENGINE_FAILURE,
                        platform = VideoPlatform.YOUTUBE,
                        sanitizedUrl = LogRedactor.describeUrl(link.canonicalUrl),
                        engineVersion = "yt-dlp $engineVersion",
                        detail = "JSON parse error: ${e.message}",
                    ),
                    cause = e,
                )
            }

            val targetTracks = YouTubeTrackSelector.selectTargetTracks(
                metadata = metadata,
                targetFamilies = request.targetLanguageFamilies,
                preferredLanguage = request.preferredLanguage,
                specificLanguageCode = request.specificLanguageCode,
            )

            if (targetTracks.isEmpty()) {
                throw SubtitleExtractionException(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    userMessage = "该 YouTube 视频未提供人工或自动生成字幕",
                    diagnostic = DiagnosticInfo(
                        errorType = SubtitleErrorType.NO_SUBTITLES,
                        platform = VideoPlatform.YOUTUBE,
                        sanitizedUrl = LogRedactor.describeUrl(link.canonicalUrl),
                        engineVersion = "yt-dlp $engineVersion",
                        detail = "subtitles=0, automatic_captions=0 for video ${metadata.id}",
                    ),
                )
            }

            val savedTracks = mutableListOf<SavedTrackTranscript>()
            val failedLanguages = mutableListOf<FailedLanguageAttempt>()
            var lastFatalError: SubtitleExtractionException? = null

            // Fetch selected tracks STRICTLY SEQUENTIALLY (max ~2 tracks: zh + en) to avoid HTTP 429 bursts.
            targetTracks.forEachIndexed { index, track ->
                if (index > 0 && interTrackDelayMs > 0L) {
                    delay(interTrackDelayMs)
                }
                request.onProgress(
                    "正在提取 ${track.languageName}（${track.origin.labelZh}）[${index + 1}/${targetTracks.size}]…",
                )
                try {
                    val fetched = fetchSingleTrack(
                        taskId = request.taskId,
                        track = track,
                        videoDurationMs = metadata.durationMs,
                        engineVersion = engineVersion,
                    )
                    // Persist immediately BEFORE requesting the next language!
                    val persisted = request.onTrackSaved?.invoke(fetched) ?: fetched
                    savedTracks.add(persisted)
                } catch (e: SubtitleExtractionException) {
                    lastFatalError = e
                    failedLanguages.add(
                        FailedLanguageAttempt(
                            languageFamily = track.languageFamily,
                            languageCode = track.languageCode,
                            errorType = e.errorType,
                            reason = e.userMessage,
                            httpCode = e.diagnostic.httpCode,
                        ),
                    )
                }
            }

            if (savedTracks.isEmpty()) {
                throw lastFatalError ?: SubtitleExtractionException(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    userMessage = "未能获取到任何有效字幕内容",
                    diagnostic = DiagnosticInfo(
                        errorType = SubtitleErrorType.NO_SUBTITLES,
                        platform = VideoPlatform.YOUTUBE,
                        sanitizedUrl = LogRedactor.describeUrl(link.canonicalUrl),
                        engineVersion = "yt-dlp $engineVersion",
                        detail = "All ${targetTracks.size} selected tracks failed or returned empty cues",
                    ),
                )
            }

            // Re-evaluate primary track integrity considering whether any sibling language failed
            val primaryRaw = savedTracks.first()
            val primaryIntegrity = if (failedLanguages.isNotEmpty() &&
                primaryRaw.integrity.completeness == CompletenessStatus.COMPLETE
            ) {
                SubtitleIntegrityValidator.validate(
                    cues = primaryRaw.cues,
                    videoDurationMs = metadata.durationMs,
                    missingSegments = primaryRaw.integrity.missingSegments,
                    hasFailedSiblingLanguages = true,
                )
            } else {
                primaryRaw.integrity
            }

            val extractionStatus = when {
                failedLanguages.isNotEmpty() -> ExtractionStatus.PARTIAL_SUCCESS
                primaryIntegrity.completeness != CompletenessStatus.COMPLETE -> ExtractionStatus.PARTIAL_SUCCESS
                else -> ExtractionStatus.SUCCESS
            }

            return TranscriptResult(
                taskId = request.taskId,
                platform = VideoPlatform.YOUTUBE,
                videoId = metadata.id.ifBlank { link.videoId },
                pageNumber = 1,
                canonicalUrl = link.canonicalUrl,
                title = metadata.title.ifBlank { link.videoId },
                videoDurationMs = metadata.durationMs,
                languageCode = primaryRaw.languageCode,
                languageName = primaryRaw.languageName,
                isAutoGenerated = primaryRaw.isAutoGenerated,
                origin = primaryRaw.origin,
                availableTracks = (metadata.allSelectableTracks + targetTracks)
                    .distinctBy { it.languageCode.lowercase() },
                cues = primaryRaw.cues,
                cleanText = primaryRaw.cleanText,
                rawSubtitle = primaryRaw.rawSubtitle,
                rawFormat = primaryRaw.rawFormat,
                engineVersion = "yt-dlp $engineVersion",
                extractionStatus = extractionStatus,
                integrity = primaryIntegrity,
                savedTracks = savedTracks,
                failedLanguages = failedLanguages,
                description = metadata.description,
                author = metadata.author,
                tags = metadata.tags,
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

    private suspend fun fetchSingleTrack(
        taskId: String,
        track: SubtitleTrack,
        videoDurationMs: Long?,
        engineVersion: String,
    ): SavedTrackTranscript {
        val rawPayload = downloadWith429Backoff(track.url, engineVersion)

        // Support segmented HLS/M3U8 subtitle playlists with checkpoint caching & resume
        if (rawPayload.trimStart().startsWith("#EXTM3U", ignoreCase = true)) {
            return fetchSegmentedPlaylistTrack(
                taskId = taskId,
                track = track,
                playlistText = rawPayload,
                videoDurationMs = videoDurationMs,
                engineVersion = engineVersion,
            )
        }

        val (cues, cleanText) = TranscriptProcessor.cleanFromRaw(rawPayload, track.rawFormat)
        if (cleanText.isBlank()) {
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.NO_SUBTITLES,
                userMessage = "字幕轨道（${track.languageName}）内容为空",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    platform = VideoPlatform.YOUTUBE,
                    sanitizedUrl = LogRedactor.describeUrl(track.url),
                    engineVersion = "yt-dlp $engineVersion",
                    detail = "Track ${track.languageCode} (${track.rawFormat}) yielded 0 cues",
                ),
            )
        }

        val integrity = SubtitleIntegrityValidator.validate(
            cues = cues,
            videoDurationMs = videoDurationMs,
        )
        return SavedTrackTranscript(
            languageCode = track.languageCode,
            languageName = track.languageName,
            languageFamily = track.languageFamily,
            origin = track.origin,
            rawFormat = track.rawFormat,
            cues = cues,
            cleanText = cleanText,
            rawSubtitle = rawPayload,
            integrity = integrity,
        )
    }

    /**
     * Fetches segmented subtitle playlists sequentially with durable checkpoint caching per segment,
     * merging chronologically, deduplicating boundaries, and accurately reporting missing segments.
     */
    private suspend fun fetchSegmentedPlaylistTrack(
        taskId: String,
        track: SubtitleTrack,
        playlistText: String,
        videoDurationMs: Long?,
        engineVersion: String,
    ): SavedTrackTranscript {
        val baseUrl = track.url.toHttpUrlOrNull()
        val segmentUrls = playlistText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { entry ->
                if (entry.startsWith("http://") || entry.startsWith("https://")) {
                    entry
                } else {
                    baseUrl?.resolve(entry)?.toString()
                }
            }

        val checkpointDir = File(checkpointRootProvider(), "${taskId}_${track.languageCode}").apply { mkdirs() }
        val segmentCues = mutableListOf<List<SubtitleCue>>()
        val rawMerged = StringBuilder()
        var missingSegments = 0

        segmentUrls.forEachIndexed { idx, segUrl ->
            val segFile = File(checkpointDir, "seg_%05d.sub".format(idx))
            val segContent = if (segFile.exists() && segFile.length() > 0L) {
                segFile.readText(Charsets.UTF_8)
            } else {
                try {
                    val downloaded = downloadWith429Backoff(segUrl, engineVersion)
                    if (downloaded.isNotBlank()) {
                        segFile.writeText(downloaded, Charsets.UTF_8)
                    }
                    downloaded
                } catch (_: SubtitleExtractionException) {
                    missingSegments++
                    ""
                }
            }
            if (segContent.isNotBlank()) {
                rawMerged.append(segContent).append("\n\n")
                segmentCues.add(SubtitleParsers.parse(segContent))
            }
        }

        val (mergedCues, cleanText) = TranscriptProcessor.mergeSegments(segmentCues)
        if (cleanText.isBlank()) {
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.NO_SUBTITLES,
                userMessage = "分段字幕解析为空",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    platform = VideoPlatform.YOUTUBE,
                    sanitizedUrl = LogRedactor.describeUrl(track.url),
                    engineVersion = "yt-dlp $engineVersion",
                    detail = "Segmented playlist had ${segmentUrls.size} segments, $missingSegments missing, 0 cues",
                ),
            )
        }

        // Clean up checkpoint dir only when all segments succeeded cleanly
        if (missingSegments == 0) {
            runCatching { checkpointDir.deleteRecursively() }
        }

        val integrity = SubtitleIntegrityValidator.validate(
            cues = mergedCues,
            videoDurationMs = videoDurationMs,
            missingSegments = missingSegments,
        )
        return SavedTrackTranscript(
            languageCode = track.languageCode,
            languageName = track.languageName,
            languageFamily = track.languageFamily,
            origin = track.origin,
            rawFormat = RawSubtitleFormat.VTT,
            cues = mergedCues,
            cleanText = cleanText,
            rawSubtitle = rawMerged.toString().trim(),
            integrity = integrity,
        )
    }

    private suspend fun runWithRetry(args: List<String>): YtDlpCommandResult {
        var lastResult: YtDlpCommandResult? = null
        for (attempt in 0..maxRetries) {
            val result = commandRunner.run(args)
            lastResult = result
            if (result.exitCode == 0 && result.stdout.isNotBlank()) return result
            val lower = result.stderr.lowercase()
            val isTransientNetwork = lower.contains("timed out") ||
                lower.contains("temporary failure") ||
                lower.contains("connectionreset")
            if (!isTransientNetwork || attempt >= maxRetries) return result
            delay(500L * (attempt + 1))
        }
        return lastResult ?: YtDlpCommandResult(-1, "", "No execution result")
    }

    /**
     * Downloads a single subtitle resource while respecting HTTP 429 `Retry-After` headers
     * or bounded exponential backoff.
     */
    private suspend fun downloadWith429Backoff(url: String, engineVersion: String): String {
        var lastError: Throwable? = null
        var lastHttp429 = false
        for (attempt in 0..maxRetries) {
            try {
                val (statusCode, retryAfterMs, bodyText) = withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url(url)
                        .get()
                        .header("User-Agent", DESKTOP_UA)
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val retryMs = parseRetryAfterMs(resp.header("Retry-After"))
                        Triple(resp.code, retryMs, resp.body?.string().orEmpty())
                    }
                }

                if (statusCode == 429) {
                    lastHttp429 = true
                    if (attempt < maxRetries) {
                        val waitMs = (retryAfterMs ?: (1_500L * (1 shl attempt)))
                            .coerceIn(200L, maxRetryAfterMs)
                        delay(waitMs)
                        continue
                    }
                    throw YtDlpErrorClassifier.classify("HTTP Error 429: Too Many Requests", url, engineVersion, 429)
                }

                if (statusCode !in 200..299) {
                    throw IOException("HTTP $statusCode downloading subtitle track")
                }
                return bodyText
            } catch (e: SubtitleExtractionException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt < maxRetries) delay(500L * (attempt + 1))
            }
        }

        if (lastHttp429) {
            throw YtDlpErrorClassifier.classify("HTTP Error 429: Too Many Requests", url, engineVersion, 429)
        }
        throw SubtitleExtractionException(
            errorType = SubtitleErrorType.NETWORK_ERROR,
            userMessage = "下载 YouTube 字幕文件失败：${lastError?.message ?: "网络异常"}",
            diagnostic = DiagnosticInfo(
                errorType = SubtitleErrorType.NETWORK_ERROR,
                platform = VideoPlatform.YOUTUBE,
                sanitizedUrl = LogRedactor.describeUrl(url),
                engineVersion = "yt-dlp $engineVersion",
                detail = "${lastError?.javaClass?.simpleName}: ${lastError?.message}",
            ),
            cause = lastError,
        )
    }

    private fun parseRetryAfterMs(headerValue: String?): Long? {
        val seconds = headerValue?.trim()?.toLongOrNull() ?: return null
        return (seconds * 1000L).coerceAtLeast(200L)
    }

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .build()
    }
}
