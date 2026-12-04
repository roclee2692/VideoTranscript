package dev.videotranscript.app.coordinator

import dev.videotranscript.app.data.history.AnalysisRepository
import dev.videotranscript.app.data.history.DurableTranscriptStore
import dev.videotranscript.app.data.history.HistoryRepository
import dev.videotranscript.core.link.LinkResolver
import dev.videotranscript.core.model.CommentCollection
import dev.videotranscript.core.model.CommentFetchRequest
import dev.videotranscript.core.model.CommentFetchStatus
import dev.videotranscript.core.model.CommentProvider
import dev.videotranscript.core.model.CommentSamplingMode
import dev.videotranscript.core.model.CompletenessStatus
import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.ExtractionRequest
import dev.videotranscript.core.model.ExtractionScope
import dev.videotranscript.core.model.ExtractionStatus
import dev.videotranscript.core.model.ResolvedVideoLink
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.SubtitleProvider
import dev.videotranscript.core.model.TranscriptResult
import dev.videotranscript.core.model.VideoContext
import dev.videotranscript.core.model.VideoPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.UUID

data class CombinedExtractionOutcome(
    val videoContext: VideoContext,
    val subtitleError: SubtitleExtractionException? = null,
)

class SubtitleCoordinator(
    private val linkResolver: LinkResolver,
    private val bilibiliProviderFactory: () -> SubtitleProvider,
    private val youtubeProviderFactory: () -> SubtitleProvider,
    private val historyRepository: HistoryRepository,
    private val durableStore: DurableTranscriptStore,
    private val bilibiliCommentProviderFactory: (() -> CommentProvider)? = null,
    private val youtubeCommentProviderFactory: (() -> CommentProvider)? = null,
    private val analysisRepository: AnalysisRepository? = null,
) {
    suspend fun extractFromRawInput(
        rawInput: String,
        preferredLanguage: String,
        specificLanguageCode: String? = null,
        targetLanguageFamilies: List<String> = listOf("zh", "en"),
        existingTaskId: String? = null,
        saveToHistory: Boolean = true,
        onStageChanged: (String) -> Unit = {},
    ): TranscriptResult {
        onStageChanged("正在识别并解析视频链接…")
        val resolvedLink = linkResolver.resolve(rawInput)
        return extractFromResolvedLink(
            link = resolvedLink,
            preferredLanguage = preferredLanguage,
            specificLanguageCode = specificLanguageCode,
            targetLanguageFamilies = targetLanguageFamilies,
            existingTaskId = existingTaskId,
            saveToHistory = saveToHistory,
            onStageChanged = onStageChanged,
        )
    }

    suspend fun extractFromResolvedLink(
        link: ResolvedVideoLink,
        preferredLanguage: String,
        specificLanguageCode: String? = null,
        targetLanguageFamilies: List<String> = listOf("zh", "en"),
        existingTaskId: String? = null,
        saveToHistory: Boolean = true,
        onStageChanged: (String) -> Unit = {},
    ): TranscriptResult {
        // Strict platform isolation: Bilibili NEVER touches YouTube/yt-dlp runtime!
        val provider: SubtitleProvider = when (link.platform) {
            VideoPlatform.BILIBILI -> bilibiliProviderFactory()
            VideoPlatform.YOUTUBE -> youtubeProviderFactory()
        }

        val previous = historyRepository.findLatestForVideo(link.platform, link.videoId, link.pageNumber)
        val taskId = existingTaskId ?: previous?.taskId ?: UUID.randomUUID().toString()

        if (saveToHistory) {
            runCatching { historyRepository.markProcessing(taskId, link) }
        }

        val rawResult = try {
            onStageChanged("正在从 ${link.platform.displayName} 提取完整字幕…")
            provider.extract(
                ExtractionRequest(
                    taskId = taskId,
                    link = link,
                    preferredLanguage = preferredLanguage,
                    specificLanguageCode = specificLanguageCode,
                    targetLanguageFamilies = targetLanguageFamilies,
                    onTrackSaved = { track ->
                        // Immediately persist & verify file on durable filesDir AND write Room incrementally!
                        val verified = durableStore.persistAndVerifyTrack(taskId, track)
                        if (saveToHistory) {
                            withContext(NonCancellable) {
                                runCatching {
                                    historyRepository.saveIncrementalTrack(
                                        taskId = taskId,
                                        link = link,
                                        track = verified,
                                        engineVersion = if (link.platform == VideoPlatform.BILIBILI) {
                                            "Bilibili-WBI-Native"
                                        } else {
                                            "yt-dlp"
                                        },
                                    )
                                }
                            }
                        }
                        verified
                    },
                    onProgress = onStageChanged,
                ),
            )
        } catch (ce: CancellationException) {
            if (saveToHistory) {
                withContext(NonCancellable) {
                    runCatching {
                        historyRepository.markTerminalFailureOrCancel(
                            taskId = taskId,
                            link = link,
                            status = ExtractionStatus.CANCELLED,
                            reasonPreview = "已取消提取",
                        )
                    }
                }
            }
            throw ce
        } catch (e: Throwable) {
            if (saveToHistory) {
                withContext(NonCancellable) {
                    runCatching {
                        historyRepository.markTerminalFailureOrCancel(
                            taskId = taskId,
                            link = link,
                            status = ExtractionStatus.FAILED,
                            reasonPreview = e.message ?: "提取失败",
                        )
                    }
                }
            }
            throw e
        }

        // Verification gate: verify every claimed saved track exists on disk & has non-empty content
        val verifiedTracks = rawResult.savedTracks.map { track ->
            if (track.cleanFilePath.isBlank() || !durableStore.verifyTrackFilesExist(track)) {
                durableStore.persistAndVerifyTrack(taskId, track)
            } else {
                track
            }
        }
        if (verifiedTracks.isEmpty() || rawResult.cleanText.isBlank()) {
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.NO_SUBTITLES,
                userMessage = "字幕持久化校验未通过：未读取到有效字幕内容",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    platform = link.platform,
                    sanitizedUrl = link.canonicalUrl,
                    engineVersion = rawResult.engineVersion,
                    detail = "Verification gate rejected empty savedTracks for taskId=$taskId",
                ),
            )
        }

        val verifiedResult = rawResult.copy(
            taskId = taskId,
            savedTracks = verifiedTracks,
        )

        return if (saveToHistory) {
            historyRepository.save(verifiedResult)
        } else {
            verifiedResult
        }
    }

    /**
     * Retries ONLY a single missing/failed language family (e.g. `en` after HTTP 429) and merges
     * the newly fetched track into the existing persisted task without touching already-saved tracks.
     */
    suspend fun retryMissingLanguage(
        existing: TranscriptResult,
        languageFamily: String,
        saveToHistory: Boolean = true,
        onStageChanged: (String) -> Unit = {},
    ): TranscriptResult {
        val link = ResolvedVideoLink(
            platform = existing.platform,
            canonicalUrl = existing.canonicalUrl,
            videoId = existing.videoId,
            pageNumber = existing.pageNumber,
        )
        val retryResult = extractFromResolvedLink(
            link = link,
            preferredLanguage = languageFamily,
            specificLanguageCode = null,
            targetLanguageFamilies = listOf(languageFamily),
            existingTaskId = existing.taskId,
            saveToHistory = false,
            onStageChanged = onStageChanged,
        )

        val remainingFailed = existing.failedLanguages.filterNot {
            it.languageFamily.equals(languageFamily, ignoreCase = true)
        }
        val combinedTracks = (existing.savedTracks + retryResult.savedTracks)
            .associateBy { it.languageCode.lowercase() }
            .values
            .toList()
        val combinedStatus = if (remainingFailed.isEmpty() &&
            combinedTracks.all { it.integrity.completeness == CompletenessStatus.COMPLETE }
        ) {
            ExtractionStatus.SUCCESS
        } else {
            ExtractionStatus.PARTIAL_SUCCESS
        }

        val merged = existing.copy(
            savedTracks = combinedTracks,
            failedLanguages = remainingFailed,
            extractionStatus = combinedStatus,
            fetchedAtMs = System.currentTimeMillis(),
        ).withActiveTrack(retryResult.languageCode)

        return if (saveToHistory) {
            historyRepository.save(merged)
        } else {
            merged
        }
    }

    /**
     * V2 concurrent subtitle + comment extraction with strict fault isolation:
     * - Subtitle & comment tasks run concurrently when [scope] == [ExtractionScope.BOTH].
     * - Comment failure NEVER blocks subtitle delivery.
     * - Subtitle failure/absence STILL delivers fetched comments so comment-only analysis works!
     */
    suspend fun extractVideoContext(
        rawInput: String,
        scope: ExtractionScope = ExtractionScope.BOTH,
        preferredLanguage: String = "",
        samplingMode: CommentSamplingMode = CommentSamplingMode.FAST,
        viewingPurpose: String = "",
        saveToHistory: Boolean = true,
        onStageChanged: (String) -> Unit = {},
    ): CombinedExtractionOutcome {
        onStageChanged("正在识别并解析视频链接…")
        val resolvedLink = linkResolver.resolve(rawInput)
        val videoKey = HistoryRepository.buildVideoKey(resolvedLink.platform, resolvedLink.videoId, resolvedLink.pageNumber)

        val (transcriptResult, subtitleErr, commentCollection) = coroutineScope {
            val subDeferred = if (scope == ExtractionScope.BOTH || scope == ExtractionScope.SUBTITLES_ONLY) {
                async {
                    try {
                        extractFromResolvedLink(
                            link = resolvedLink,
                            preferredLanguage = preferredLanguage,
                            saveToHistory = saveToHistory,
                            onStageChanged = onStageChanged,
                        ) to null
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (se: SubtitleExtractionException) {
                        null to se
                    } catch (e: Exception) {
                        null to SubtitleExtractionException(
                            errorType = SubtitleErrorType.ENGINE_FAILURE,
                            userMessage = e.message ?: "字幕提取失败",
                            cause = e,
                        )
                    }
                }
            } else {
                null
            }

            val commentDeferred = if (scope == ExtractionScope.BOTH || scope == ExtractionScope.COMMENTS_ONLY) {
                async {
                    fetchCommentsInternal(
                        link = resolvedLink,
                        samplingMode = samplingMode,
                        forceRefresh = false,
                        onProgress = { msg ->
                            if (scope == ExtractionScope.COMMENTS_ONLY) onStageChanged(msg)
                        },
                    )
                }
            } else {
                null
            }

            val subPair = subDeferred?.await()
            val comments = commentDeferred?.await()
            Triple(subPair?.first, subPair?.second, comments)
        }

        // If BOTH failed (no transcript and no comments), rethrow the primary subtitle error cleanly
        val hasComments = commentCollection != null &&
            (commentCollection.curatedComments.isNotEmpty() || commentCollection.rawComments.isNotEmpty())
        if (transcriptResult == null && !hasComments) {
            if (subtitleErr != null) throw subtitleErr
            throw SubtitleExtractionException(
                errorType = SubtitleErrorType.NO_SUBTITLES,
                userMessage = commentCollection?.statusNote?.takeIf { it.isNotBlank() } ?: "未能获取到字幕或评论内容",
                diagnostic = DiagnosticInfo(
                    errorType = SubtitleErrorType.NO_SUBTITLES,
                    platform = resolvedLink.platform,
                    sanitizedUrl = resolvedLink.canonicalUrl,
                    detail = commentCollection?.statusNote ?: "Empty transcript and comments",
                ),
            )
        }

        val canonicalVideoId = transcriptResult?.videoId?.takeIf { it.isNotBlank() } ?: resolvedLink.videoId
        val canonicalPage = transcriptResult?.pageNumber ?: resolvedLink.pageNumber
        val canonicalVideoKey = HistoryRepository.buildVideoKey(resolvedLink.platform, canonicalVideoId, canonicalPage)

        // Reconcile comments cache & library badge AFTER both subDeferred and commentDeferred finish:
        // 1) Fixes Bilibili av -> BV canonical videoKey split (av170001 comments now also cached under BV key)
        // 2) Fixes concurrent race where comments finished before transcript_history row was inserted
        val resolvedComments = commentCollection
            ?: analysisRepository?.loadComments(canonicalVideoKey)
            ?: if (canonicalVideoKey != videoKey) analysisRepository?.loadComments(videoKey) else null
        if (resolvedComments != null &&
            (resolvedComments.curatedComments.isNotEmpty() || resolvedComments.rawComments.isNotEmpty())
        ) {
            val normalizedComments = if (resolvedComments.videoId != canonicalVideoId) {
                resolvedComments.copy(videoId = canonicalVideoId)
            } else {
                resolvedComments
            }
            if (canonicalVideoKey != videoKey || commentCollection != null) {
                runCatching { analysisRepository?.saveComments(canonicalVideoKey, normalizedComments) }
            }
            runCatching {
                historyRepository.syncCommentsBadge(
                    canonicalVideoKey,
                    true,
                    normalizedComments.rawFetchedCount.coerceAtLeast(normalizedComments.rawComments.size),
                )
            }
        }

        val ctx = VideoContext(
            platform = resolvedLink.platform,
            videoId = canonicalVideoId,
            pageNumber = canonicalPage,
            canonicalUrl = transcriptResult?.canonicalUrl ?: resolvedLink.canonicalUrl,
            title = transcriptResult?.title?.takeIf { it.isNotBlank() } ?: canonicalVideoId,
            description = transcriptResult?.description.orEmpty(),
            author = transcriptResult?.author.orEmpty(),
            tags = transcriptResult?.tags.orEmpty(),
            videoDurationMs = transcriptResult?.videoDurationMs,
            transcript = transcriptResult,
            comments = resolvedComments,
            viewingPurpose = viewingPurpose.trim(),
        )
        return CombinedExtractionOutcome(videoContext = ctx, subtitleError = subtitleErr)
    }

    suspend fun fetchCommentsForVideo(
        link: ResolvedVideoLink,
        samplingMode: CommentSamplingMode = CommentSamplingMode.FAST,
        forceRefresh: Boolean = true,
        onProgress: (String) -> Unit = {},
    ): CommentCollection = fetchCommentsInternal(link, samplingMode, forceRefresh, onProgress)

    private suspend fun fetchCommentsInternal(
        link: ResolvedVideoLink,
        samplingMode: CommentSamplingMode,
        forceRefresh: Boolean,
        onProgress: (String) -> Unit,
    ): CommentCollection {
        val videoKey = HistoryRepository.buildVideoKey(link.platform, link.videoId, link.pageNumber)
        if (!forceRefresh) {
            analysisRepository?.loadComments(videoKey)?.let { cached ->
                if (cached.status == CommentFetchStatus.SUCCESS &&
                    cached.samplingMode.maxTotalComments >= samplingMode.maxTotalComments &&
                    cached.rawComments.isNotEmpty()
                ) {
                    return cached
                }
            }
        }
        val provider = when (link.platform) {
            VideoPlatform.BILIBILI -> bilibiliCommentProviderFactory?.invoke()
            VideoPlatform.YOUTUBE -> youtubeCommentProviderFactory?.invoke()
        } ?: return CommentCollection(
            platform = link.platform,
            videoId = link.videoId,
            samplingMode = samplingMode,
            status = CommentFetchStatus.NOT_REQUESTED,
            statusNote = "未启用该平台评论采集器",
        )

        val fetched = provider.fetchComments(
            CommentFetchRequest(
                link = link,
                samplingMode = samplingMode,
                knownAid = link.aid,
                onProgress = onProgress,
            ),
        )
        if (fetched.status == CommentFetchStatus.SUCCESS && fetched.rawComments.isNotEmpty()) {
            runCatching { analysisRepository?.saveComments(videoKey, fetched) }
            runCatching { historyRepository.syncCommentsBadge(videoKey, true, fetched.rawFetchedCount) }
        }
        return fetched
    }
}
