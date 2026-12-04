package dev.videotranscript.app.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.videotranscript.app.AppContainer
import dev.videotranscript.app.data.ai.LlmErrorCode
import dev.videotranscript.app.data.ai.LlmException
import dev.videotranscript.app.data.ai.LlmRequestConfig
import dev.videotranscript.app.data.ai.OpenRouterOAuthHelper
import dev.videotranscript.app.data.history.DeletedRecordSnapshot
import dev.videotranscript.app.data.history.HistoryRepository
import dev.videotranscript.app.data.history.HistorySummary
import dev.videotranscript.app.forward.ForwardOutcome
import dev.videotranscript.app.share.IncomingShareEvent
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.AnalysisMode
import dev.videotranscript.core.model.AnalysisTemplate
import dev.videotranscript.core.model.AutoCleanupPolicy
import dev.videotranscript.core.model.CommentSamplingMode
import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.EngineChannel
import dev.videotranscript.core.model.EngineStatus
import dev.videotranscript.core.model.EngineUpdateResult
import dev.videotranscript.core.model.ExportFormat
import dev.videotranscript.core.model.ExtractionScope
import dev.videotranscript.core.model.LibraryCollection
import dev.videotranscript.core.model.LibrarySortOrder
import dev.videotranscript.core.model.LibraryTag
import dev.videotranscript.core.model.LlmProviderPreset
import dev.videotranscript.core.model.LlmUsageStats
import dev.videotranscript.core.model.MultiVideoMergeOptions
import dev.videotranscript.core.model.RecordStatus
import dev.videotranscript.core.model.ResolvedVideoLink
import dev.videotranscript.core.model.StorageStats
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.ThemeMode
import dev.videotranscript.core.model.TranscriptResult
import dev.videotranscript.core.model.UserSettings
import dev.videotranscript.core.model.VideoAnalysisReport
import dev.videotranscript.core.model.VideoComment
import dev.videotranscript.core.model.VideoContext
import dev.videotranscript.core.model.VideoPlatform
import dev.videotranscript.core.model.VideoQaTurn
import dev.videotranscript.core.model.WorkMode
import dev.videotranscript.core.transcript.ComposedMultiVideoBundle
import dev.videotranscript.core.transcript.MultiVideoComposer
import dev.videotranscript.core.transcript.MultiVideoMaterialItem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import dev.videotranscript.engine.bilibili.BiliQrPollState
import dev.videotranscript.engine.youtube.PythonYtDlpRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ExtractionErrorUi(
    val errorType: SubtitleErrorType,
    val message: String,
    val diagnostic: DiagnosticInfo,
    val failedVideoUrl: String? = null,
    val platform: VideoPlatform? = null,
)

data class BiliQrUiState(
    val visible: Boolean = false,
    val isLoading: Boolean = false,
    val loginUrl: String = "",
    val statusText: String = "",
    val isExpired: Boolean = false,
)

data class MainUiState(
    val inputUrl: String = "",
    val viewingPurposeInput: String = "",
    val isExtracting: Boolean = false,
    val extractionStage: String = "",
    val error: ExtractionErrorUi? = null,
    val currentTranscript: TranscriptResult? = null,
    val currentVideoContext: VideoContext? = null,
    val currentAnalysis: VideoAnalysisReport? = null,
    val qaTurns: List<VideoQaTurn> = emptyList(),
    val isFetchingComments: Boolean = false,
    val isAnalyzing: Boolean = false,
    val analysisStage: String = "",
    val analysisError: String? = null,
    val isAnsweringQa: Boolean = false,
    val recentHistory: List<HistorySummary> = emptyList(),
    val collections: List<LibraryCollection> = emptyList(),
    val tags: List<LibraryTag> = emptyList(),
    val librarySearchQuery: String = "",
    val librarySearchMatchedIds: Set<String>? = null,
    val selectedTaskIds: Set<String> = emptySet(),
    val storageStats: StorageStats = StorageStats(),
    val isComposingMultiVideo: Boolean = false,
    val multiVideoBundlePreview: ComposedMultiVideoBundle? = null,
    val activeTemplateId: String = "default_comprehensive",
    val settings: UserSettings = UserSettings(),
    val usageStats: LlmUsageStats = LlmUsageStats(),
    val engineStatus: EngineStatus = EngineStatus(
        currentVersion = PythonYtDlpRuntime.BUNDLED_YTDLP_VERSION,
        bundledVersion = PythonYtDlpRuntime.BUNDLED_YTDLP_VERSION,
    ),
    val isUpdatingEngine: Boolean = false,
    val engineUpdateMessage: String? = null,
    val engineUpdateDiagnostic: DiagnosticInfo? = null,
    val hasBilibiliCookie: Boolean = false,
    val biliAccountName: String = "",
    val biliLoginBanner: String? = null,
    val hasYouTubeCookies: Boolean = false,
    val hasYouTubeDataApiKey: Boolean = false,
    val isTestingYouTubeKey: Boolean = false,
    val youtubeKeyTestMessage: String? = null,
    val youtubeKeyTestSuccess: Boolean? = null,
    val hasActiveLlmKey: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val isFetchingModels: Boolean = false,
    val llmTestMessage: String? = null,
    val installedAiTargets: List<AiTarget> = emptyList(),
    val showBilibiliWebLogin: Boolean = false,
    val biliQrState: BiliQrUiState = BiliQrUiState(),
)

sealed interface UiEvent {
    data object OpenHomeScreen : UiEvent
    data object OpenLibraryScreen : UiEvent
    data object OpenTranscriptScreen : UiEvent
    data object OpenSettingsScreen : UiEvent
    data class ShowMessage(val message: String) : UiEvent
    data class ShowUndoDelete(val taskId: String, val message: String) : UiEvent
}

class MainViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MainUiState(
            hasBilibiliCookie = container.credentialStore.hasBilibiliCookie(),
            hasYouTubeCookies = container.credentialStore.hasYouTubeCookies(),
            hasYouTubeDataApiKey = container.credentialStore.hasYouTubeDataApiKey(),
            hasActiveLlmKey = container.credentialStore.hasLlmApiKey(LlmProviderPreset.DEEPSEEK.id),
            installedAiTargets = container.aiForwarder.installedNativeAiTargets(),
        ),
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private var extractionJob: Job? = null
    private var analysisJob: Job? = null
    private var commentsJob: Job? = null
    private var qaJob: Job? = null
    private var qrLoginJob: Job? = null
    private var searchJob: Job? = null
    private var lastHandledShareEventId: Long = -1L
    private val undoMutex = Mutex()
    private val pendingUndoSnapshots = LinkedHashMap<String, DeletedRecordSnapshot>()
    private val protectionLock = Any()
    private val activeProtectionCounts = HashMap<String, Int>()
    private val exportJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private fun acquireProtectedTasks(taskIds: Collection<String>) {
        synchronized(protectionLock) {
            for (id in taskIds) {
                if (id.isNotBlank()) {
                    activeProtectionCounts[id] = (activeProtectionCounts[id] ?: 0) + 1
                }
            }
        }
    }

    private fun releaseProtectedTasks(taskIds: Collection<String>) {
        synchronized(protectionLock) {
            for (id in taskIds) {
                val next = (activeProtectionCounts[id] ?: 0) - 1
                if (next <= 0) activeProtectionCounts.remove(id) else activeProtectionCounts[id] = next
            }
        }
    }

    private fun snapshotProtectedTaskIds(): Set<String> = synchronized(protectionLock) {
        activeProtectionCounts.keys.toSet()
    }

    init {
        viewModelScope.launch {
            container.settingsRepository.settingsFlow.collect { settings ->
                _uiState.update { state ->
                    state.copy(
                        settings = settings,
                        activeTemplateId = settings.defaultTemplateId,
                        hasActiveLlmKey = container.credentialStore.hasLlmApiKey(settings.llmProviderPreset.id),
                        viewingPurposeInput = state.viewingPurposeInput.ifBlank { settings.defaultViewingPurpose },
                    )
                }
                refreshStorageStats()
            }
        }
        viewModelScope.launch {
            container.settingsRepository.usageStatsFlow.collect { stats ->
                _uiState.update { it.copy(usageStats = stats) }
            }
        }
        viewModelScope.launch {
            container.historyRepository.recentHistory.collect { list ->
                val validIds = list.map { it.taskId }.toSet()
                _uiState.update { state ->
                    state.copy(
                        recentHistory = list,
                        selectedTaskIds = state.selectedTaskIds.intersect(validIds),
                    )
                }
                refreshStorageStats()
            }
        }
        viewModelScope.launch {
            container.historyRepository.collectionsFlow.collect { cols ->
                _uiState.update { it.copy(collections = cols) }
            }
        }
        viewModelScope.launch {
            container.historyRepository.tagsFlow.collect { tags ->
                _uiState.update { it.copy(tags = tags) }
            }
        }
        viewModelScope.launch {
            // Startup check for age-based or count-based auto-cleanup (only runs when user explicitly enabled it)
            val policy = container.settingsRepository.currentSettings().autoCleanupPolicy
            if (policy.enabled) {
                container.historyRepository.runAutoCleanup(policy, snapshotProtectedTaskIds())
                refreshStorageStats()
            }
        }
        if (container.credentialStore.hasBilibiliCookie()) {
            refreshBilibiliAccountStatus()
        }
    }

    fun updateInputUrl(text: String) {
        _uiState.update { it.copy(inputUrl = text, error = null) }
    }

    fun updateViewingPurpose(purpose: String) {
        _uiState.update { state ->
            state.copy(
                viewingPurposeInput = purpose,
                currentVideoContext = state.currentVideoContext?.copy(viewingPurpose = purpose.trim()),
            )
        }
    }

    fun clearInputUrl() {
        _uiState.update { it.copy(inputUrl = "", error = null) }
    }

    fun readClipboardAndExtract(context: Context) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
        if (text.isBlank()) {
            _events.tryEmit(UiEvent.ShowMessage("剪贴板为空，请先复制视频分享链接"))
            return
        }
        startExtraction(rawInput = text)
    }

    fun handleIncomingShare(event: IncomingShareEvent) {
        if (event.eventId == lastHandledShareEventId) return
        lastHandledShareEventId = event.eventId
        _uiState.update { it.copy(inputUrl = event.rawText, error = null) }
        _events.tryEmit(UiEvent.OpenHomeScreen)
        startExtraction(
            rawInput = event.rawText,
            isFromShareAction = event.isFromShareAction,
        )
    }

    fun startExtraction(
        rawInput: String = _uiState.value.inputUrl,
        specificLanguageCode: String? = null,
        autoForwardAfterExtract: Boolean = false,
        isFromShareAction: Boolean = false,
    ) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            _uiState.update {
                it.copy(
                    error = ExtractionErrorUi(
                        errorType = SubtitleErrorType.UNRECOGNIZED_LINK,
                        message = "请先粘贴或分享 Bilibili / YouTube 视频链接",
                        diagnostic = DiagnosticInfo(
                            errorType = SubtitleErrorType.UNRECOGNIZED_LINK,
                            detail = "Empty URL input",
                        ),
                    ),
                )
            }
            return
        }

        extractionJob?.cancel()
        analysisJob?.cancel()
        commentsJob?.cancel()
        qaJob?.cancel()
        lateinit var thisJob: Job
        thisJob = viewModelScope.launch {
            val settings = container.settingsRepository.currentSettings()
            val shouldAutoForward = autoForwardAfterExtract ||
                (isFromShareAction && settings.workMode == WorkMode.AUTO_FORWARD)
            val purpose = _uiState.value.viewingPurposeInput.trim()
            _uiState.update {
                it.copy(
                    inputUrl = trimmed,
                    isExtracting = true,
                    extractionStage = "正在识别并解析视频链接…",
                    error = null,
                    analysisError = null,
                )
            }
            try {
                // Specific language switch keeps the lightweight direct subtitle path
                if (!specificLanguageCode.isNullOrBlank()) {
                    val result = container.coordinator.extractFromRawInput(
                        rawInput = trimmed,
                        preferredLanguage = settings.preferredLanguage,
                        specificLanguageCode = specificLanguageCode,
                        saveToHistory = settings.saveHistory,
                        onStageChanged = { stage -> _uiState.update { it.copy(extractionStage = stage) } },
                    )
                    val prevComments = _uiState.value.currentVideoContext?.comments
                    val ctx = VideoContext(
                        platform = result.platform,
                        videoId = result.videoId,
                        pageNumber = result.pageNumber,
                        canonicalUrl = result.canonicalUrl,
                        title = result.title,
                        description = result.description,
                        author = result.author,
                        tags = result.tags,
                        videoDurationMs = result.videoDurationMs,
                        transcript = result,
                        comments = prevComments,
                        viewingPurpose = purpose,
                    )
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            extractionStage = "",
                            currentTranscript = result,
                            currentVideoContext = ctx,
                            error = null,
                        )
                    }
                    _events.tryEmit(UiEvent.OpenTranscriptScreen)
                    return@launch
                }

                // V2 concurrent extraction (Subtitle + Comments with strict fault isolation)
                val outcome = container.coordinator.extractVideoContext(
                    rawInput = trimmed,
                    scope = settings.extractionScope,
                    preferredLanguage = settings.preferredLanguage,
                    samplingMode = settings.commentSamplingMode,
                    viewingPurpose = purpose,
                    saveToHistory = settings.saveHistory,
                    onStageChanged = { stage -> _uiState.update { it.copy(extractionStage = stage) } },
                )
                val ctx = outcome.videoContext
                val cachedReport = container.analysisRepository.findLatestReportForVideo(ctx.videoKey)
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        extractionStage = "",
                        currentTranscript = ctx.transcript,
                        currentVideoContext = ctx,
                        currentAnalysis = cachedReport,
                        qaTurns = emptyList(),
                        error = outcome.subtitleError?.let { se ->
                            ExtractionErrorUi(
                                errorType = se.errorType,
                                message = se.userMessage,
                                diagnostic = se.diagnostic,
                                failedVideoUrl = ctx.canonicalUrl,
                                platform = ctx.platform,
                            )
                        },
                    )
                }

                if (outcome.subtitleError != null && ctx.hasComments) {
                    _events.tryEmit(UiEvent.ShowMessage("字幕未获取，但已成功提取 ${ctx.comments?.rawFetchedCount ?: 0} 条评论"))
                }

                // Trigger count-based LRU auto-cleanup strictly AFTER new record is saved
                val policy = settings.autoCleanupPolicy
                if (saveToHistoryAllowed(settings) && policy.enabled) {
                    val protectedNow = snapshotProtectedTaskIds().toMutableSet().apply {
                        ctx.transcript?.taskId?.let(::add)
                    }
                    val cleaned = container.historyRepository.runAutoCleanup(policy, protectedNow)
                    if (cleaned.deletedCount > 0) {
                        _events.tryEmit(UiEvent.ShowMessage("已按自动清理规则清理 ${cleaned.deletedCount} 条最久未使用的普通记录"))
                    }
                }

                if (shouldAutoForward) {
                    val tr = ctx.transcript
                    val forwardOutcome = if (ctx.hasComments) {
                        container.aiForwarder.forwardV2Bundle(
                            videoContext = ctx,
                            prompt = settings.customPrompt,
                            promptEnabled = settings.promptEnabled,
                            target = settings.defaultAiTarget,
                            preferFileForLongText = settings.preferFileShareForLongText,
                        )
                    } else if (tr != null) {
                        container.aiForwarder.forwardResult(
                            result = tr,
                            prompt = settings.customPrompt,
                            promptEnabled = settings.promptEnabled,
                            target = settings.defaultAiTarget,
                            preferFileForLongText = settings.preferFileShareForLongText,
                        )
                    } else {
                        ForwardOutcome.Failed("没有可转发的字幕或评论内容")
                    }
                    handleForwardOutcome(forwardOutcome)
                    if (forwardOutcome is ForwardOutcome.TargetNotInstalled || forwardOutcome is ForwardOutcome.Failed) {
                        _events.tryEmit(UiEvent.OpenTranscriptScreen)
                    }
                } else {
                    _events.tryEmit(UiEvent.OpenTranscriptScreen)
                    if (settings.autoAnalyzeAfterExtract && settings.aiAnalysisEnabled) {
                        val hasKey = settings.llmProviderPreset == LlmProviderPreset.OLLAMA ||
                            container.credentialStore.hasLlmApiKey(settings.llmProviderPreset.id)
                        if (hasKey) {
                            runVideoAnalysis(mode = settings.defaultAnalysisMode, forceRefresh = false)
                        }
                    }
                }
            } catch (_: CancellationException) {
                if (extractionJob === thisJob) {
                    _uiState.update { it.copy(isExtracting = false, extractionStage = "") }
                }
            } catch (e: SubtitleExtractionException) {
                if (extractionJob === thisJob) {
                    val extractedUrl = extractUrlHint(trimmed)
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            extractionStage = "",
                            error = ExtractionErrorUi(
                                errorType = e.errorType,
                                message = e.userMessage,
                                diagnostic = e.diagnostic,
                                failedVideoUrl = e.diagnostic.sanitizedUrl.takeIf { u -> u.startsWith("http") } ?: extractedUrl,
                                platform = e.diagnostic.platform ?: guessPlatform(trimmed),
                            ),
                        )
                    }
                }
            } catch (e: Exception) {
                if (extractionJob === thisJob) {
                    val diag = DiagnosticInfo(
                        errorType = SubtitleErrorType.ENGINE_FAILURE,
                        detail = "${e.javaClass.simpleName}: ${e.message}",
                    )
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            extractionStage = "",
                            error = ExtractionErrorUi(
                                errorType = SubtitleErrorType.ENGINE_FAILURE,
                                message = e.message ?: "提取发生未知异常",
                                diagnostic = diag,
                                failedVideoUrl = extractUrlHint(trimmed),
                                platform = guessPlatform(trimmed),
                            ),
                        )
                    }
                }
            }
        }
        extractionJob = thisJob
    }

    fun fetchCommentsForCurrentVideo(
        samplingMode: CommentSamplingMode = _uiState.value.settings.commentSamplingMode,
        forceRefresh: Boolean = true,
    ) {
        val ctx = _uiState.value.currentVideoContext ?: return
        val targetVideoKey = ctx.videoKey
        commentsJob?.cancel()
        lateinit var thisJob: Job
        thisJob = viewModelScope.launch {
            _uiState.update { it.copy(isFetchingComments = true) }
            try {
                val link = ResolvedVideoLink(
                    platform = ctx.platform,
                    canonicalUrl = ctx.canonicalUrl,
                    videoId = ctx.videoId,
                    pageNumber = ctx.pageNumber,
                )
                val comments = container.coordinator.fetchCommentsForVideo(
                    link = link,
                    samplingMode = samplingMode,
                    forceRefresh = forceRefresh,
                )
                _uiState.update { state ->
                    val sameVideo = state.currentVideoContext?.videoKey == targetVideoKey
                    state.copy(
                        isFetchingComments = if (commentsJob === thisJob) false else state.isFetchingComments,
                        currentVideoContext = if (sameVideo) {
                            state.currentVideoContext?.copy(comments = comments)
                        } else {
                            state.currentVideoContext
                        },
                    )
                }
                _events.tryEmit(UiEvent.ShowMessage(comments.statusNote.ifBlank { "评论更新完成" }))
            } catch (ce: CancellationException) {
                if (commentsJob === thisJob) _uiState.update { it.copy(isFetchingComments = false) }
                throw ce
            } catch (e: Exception) {
                if (commentsJob === thisJob) _uiState.update { it.copy(isFetchingComments = false) }
                _events.tryEmit(UiEvent.ShowMessage("评论采集失败：${e.message ?: "未知异常"}"))
            }
        }
        commentsJob = thisJob
    }

    fun runVideoAnalysis(
        mode: AnalysisMode = _uiState.value.settings.defaultAnalysisMode,
        forceRefresh: Boolean = false,
    ) {
        val baseCtx = _uiState.value.currentVideoContext ?: return
        val purpose = _uiState.value.viewingPurposeInput.trim()
        val ctx = baseCtx.copy(viewingPurpose = purpose)
        val targetVideoKey = ctx.videoKey

        analysisJob?.cancel()
        lateinit var thisJob: Job
        thisJob = viewModelScope.launch {
            val settings = container.settingsRepository.currentSettings()
            if (!settings.aiAnalysisEnabled) {
                _uiState.update { it.copy(analysisError = "AI 分析功能已在设置中关闭") }
                return@launch
            }

            val cacheKey = container.videoAnalyzer.buildCacheKey(
                context = ctx,
                mode = mode,
                modelId = settings.llmModel,
                promptTemplate = settings.customPrompt,
            )
            if (!forceRefresh) {
                container.analysisRepository.findReportByCacheKey(cacheKey)?.let { cached ->
                    _uiState.update { state ->
                        if (state.currentVideoContext?.videoKey != targetVideoKey) return@update state
                        state.copy(
                            currentVideoContext = ctx,
                            currentAnalysis = cached,
                            isAnalyzing = false,
                            analysisStage = "",
                            analysisError = null,
                        )
                    }
                    _events.tryEmit(UiEvent.ShowMessage("已命中本地分析缓存（0 Token 消耗）"))
                    return@launch
                }
            }

            val usage = container.settingsRepository.currentUsageStats()
            if (usage.todayRequests >= settings.llmDailyRequestLimit) {
                _uiState.update {
                    it.copy(
                        analysisError = "已达到今日 AI 调用预算上限（${usage.todayRequests}/${settings.llmDailyRequestLimit} 次）。可在「设置 → AI 模型配置」调高上限，或使用原生 AI App 转发。",
                    )
                }
                return@launch
            }

            val apiKey = container.credentialStore.getLlmApiKey(settings.llmProviderPreset.id).orEmpty()
            val config = LlmRequestConfig(
                preset = settings.llmProviderPreset,
                baseUrl = settings.llmBaseUrl,
                apiKey = apiKey,
                model = settings.llmModel,
                maxOutputTokens = settings.llmMaxOutputTokens,
                thinkingEnabled = settings.llmThinkingEnabled && mode == AnalysisMode.DEEP,
            )

            _uiState.update {
                it.copy(
                    currentVideoContext = ctx,
                    isAnalyzing = true,
                    analysisStage = "正在准备字幕与精选评论进行 AI 分析…",
                    analysisError = null,
                )
            }
            val analyzingTaskId = ctx.transcript?.taskId
            if (analyzingTaskId != null) acquireProtectedTasks(listOf(analyzingTaskId))
            try {
                val report = container.videoAnalyzer.analyze(
                    context = ctx,
                    config = config,
                    mode = mode,
                    customPromptTemplate = settings.customPrompt,
                    onStageChanged = { stage ->
                        if (analysisJob === thisJob) _uiState.update { it.copy(analysisStage = stage) }
                    },
                )
                container.analysisRepository.saveReport(report)
                container.historyRepository.syncAnalysisBadge(ctx.videoKey, true)
                ctx.transcript?.taskId?.let { container.historyRepository.markUsed(it) }
                container.settingsRepository.recordLlmCall(report.promptTokens, report.completionTokens)
                _uiState.update { state ->
                    val sameVideo = state.currentVideoContext?.videoKey == targetVideoKey
                    state.copy(
                        isAnalyzing = if (analysisJob === thisJob) false else state.isAnalyzing,
                        analysisStage = if (analysisJob === thisJob) "" else state.analysisStage,
                        currentAnalysis = if (sameVideo) report else state.currentAnalysis,
                        analysisError = if (sameVideo) null else state.analysisError,
                    )
                }
            } catch (_: CancellationException) {
                if (analysisJob === thisJob) {
                    _uiState.update { it.copy(isAnalyzing = false, analysisStage = "") }
                }
            } catch (e: LlmException) {
                if (analysisJob === thisJob) {
                    _uiState.update {
                        it.copy(
                            isAnalyzing = false,
                            analysisStage = "",
                            analysisError = e.message,
                        )
                    }
                }
            } catch (e: Exception) {
                if (analysisJob === thisJob) {
                    _uiState.update {
                        it.copy(
                            isAnalyzing = false,
                            analysisStage = "",
                            analysisError = "AI 分析失败：${e.message ?: "未知异常"}",
                        )
                    }
                }
            } finally {
                if (analyzingTaskId != null) releaseProtectedTasks(listOf(analyzingTaskId))
            }
        }
        analysisJob = thisJob
    }

    fun cancelAnalysis() {
        analysisJob?.cancel()
        analysisJob = null
        _uiState.update { it.copy(isAnalyzing = false, analysisStage = "") }
    }

    fun askVideoQuestion(question: String) {
        val ctx = _uiState.value.currentVideoContext ?: return
        val trimmed = question.trim()
        if (trimmed.isBlank()) return
        val targetVideoKey = ctx.videoKey

        qaJob?.cancel()
        lateinit var thisJob: Job
        thisJob = viewModelScope.launch {
            val settings = container.settingsRepository.currentSettings()
            val usage = container.settingsRepository.currentUsageStats()
            if (usage.todayRequests >= settings.llmDailyRequestLimit) {
                _events.tryEmit(UiEvent.ShowMessage("已达今日调用上限（${usage.todayRequests}/${settings.llmDailyRequestLimit}）"))
                return@launch
            }
            val apiKey = container.credentialStore.getLlmApiKey(settings.llmProviderPreset.id).orEmpty()
            val config = LlmRequestConfig(
                preset = settings.llmProviderPreset,
                baseUrl = settings.llmBaseUrl,
                apiKey = apiKey,
                model = settings.llmModel,
                maxOutputTokens = 1024,
                thinkingEnabled = false,
            )
            _uiState.update { it.copy(isAnsweringQa = true, analysisError = null) }
            try {
                val turn = container.videoAnalyzer.answerQuestion(ctx, trimmed, config)
                container.settingsRepository.recordLlmCall(turn.promptTokens, turn.completionTokens)
                _uiState.update { state ->
                    val sameVideo = state.currentVideoContext?.videoKey == targetVideoKey
                    state.copy(
                        isAnsweringQa = if (qaJob === thisJob) false else state.isAnsweringQa,
                        qaTurns = if (sameVideo) listOf(turn) + state.qaTurns else state.qaTurns,
                    )
                }
            } catch (ce: CancellationException) {
                if (qaJob === thisJob) _uiState.update { it.copy(isAnsweringQa = false) }
                throw ce
            } catch (e: Exception) {
                if (qaJob === thisJob) {
                    _uiState.update { it.copy(isAnsweringQa = false, analysisError = e.message) }
                }
            }
        }
        qaJob = thisJob
    }

    fun jumpToTimestamp(url: String, fallbackLabel: String) {
        if (url.isBlank()) {
            container.aiForwarder.copyPlainText(fallbackLabel, label = "Timestamp", showToast = false)
            _events.tryEmit(UiEvent.ShowMessage("已复制时间戳 $fallbackLabel"))
            return
        }
        val opened = container.aiForwarder.openTimestampUrl(url)
        if (!opened) {
            container.aiForwarder.copyPlainText(url, label = "Timestamp Link", showToast = false)
            _events.tryEmit(UiEvent.ShowMessage("无法直接跳转，已复制时间点链接 $fallbackLabel"))
        }
    }

    fun sendV2BundleToAi(target: AiTarget = _uiState.value.settings.defaultAiTarget) {
        val ctx = _uiState.value.currentVideoContext
        if (ctx == null) {
            sendToAi(target)
            return
        }
        val settings = _uiState.value.settings
        ctx.transcript?.taskId?.let { tid -> viewModelScope.launch { container.historyRepository.markUsed(tid) } }
        val outcome = container.aiForwarder.forwardV2Bundle(
            videoContext = ctx.copy(viewingPurpose = _uiState.value.viewingPurposeInput.trim()),
            prompt = settings.customPrompt,
            promptEnabled = settings.promptEnabled,
            target = target,
            preferFileForLongText = settings.preferFileShareForLongText,
        )
        handleForwardOutcome(outcome)
    }

    fun copySingleComment(comment: VideoComment) {
        val text = comment.text.trim()
        if (text.isBlank()) {
            _events.tryEmit(UiEvent.ShowMessage("该条评论内容为空"))
            return
        }
        container.aiForwarder.copyPlainText(text, label = "VideoComment", showToast = false)
        _events.tryEmit(UiEvent.ShowMessage("已复制该条评论内容"))
    }

    fun copyCuratedComments(rawMode: Boolean = false) {
        val comments = _uiState.value.currentVideoContext?.comments ?: return
        val list = if (rawMode) comments.rawComments else comments.curatedComments.ifEmpty { comments.rawComments }
        if (list.isEmpty()) {
            _events.tryEmit(UiEvent.ShowMessage("暂无可复制的评论"))
            return
        }
        val text = buildString {
            appendLine("# 评论导出（${comments.statusNote}）")
            list.forEachIndexed { idx, c ->
                val tags = if (c.curationTags.isNotEmpty()) " [${c.curationTags.joinToString("/")}]" else ""
                val handle = if (c.author.trim().startsWith("@")) c.author.trim() else "@${c.author.trim()}"
                appendLine("${idx + 1}. $handle (👍${c.likes}, 💬${c.replyCount})$tags: ${c.text}")
            }
        }
        container.aiForwarder.copyPlainText(text, label = "VideoComments", showToast = false)
        _events.tryEmit(UiEvent.ShowMessage("已复制 ${list.size} 条${if (rawMode) "原始" else "精选"}评论"))
    }

    // Official OpenRouter OAuth PKCE (verifier persisted encrypted in Keystore to survive task switch / process death)
    fun launchOpenRouterOAuth(context: Context) {
        val session = OpenRouterOAuthHelper.createPkceSession()
        viewModelScope.launch {
            container.credentialStore.savePendingOpenRouterVerifier(session.codeVerifier)
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(session.authUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                _events.tryEmit(UiEvent.ShowMessage("正在浏览器打开 OpenRouter 官方 OAuth 授权…"))
            }.onFailure {
                _events.tryEmit(UiEvent.ShowMessage("无法打开浏览器：${it.message}"))
            }
        }
    }

    fun handleOpenRouterOAuthCallback(code: String) {
        viewModelScope.launch {
            val verifier = container.credentialStore.consumePendingOpenRouterVerifier()
            if (code.isBlank() || verifier.isNullOrBlank()) {
                _uiState.update { it.copy(llmTestMessage = "OpenRouter OAuth 会话已失效，请重新发起授权") }
                _events.tryEmit(UiEvent.ShowMessage("OpenRouter OAuth 会话已失效，请重新发起授权"))
                return@launch
            }
            try {
                val key = OpenRouterOAuthHelper.exchangeCodeForApiKey(code, verifier)
                container.credentialStore.saveLlmApiKey(LlmProviderPreset.OPENROUTER.id, key)
                container.settingsRepository.selectLlmPreset(LlmProviderPreset.OPENROUTER)
                _uiState.update {
                    it.copy(
                        hasActiveLlmKey = true,
                        llmTestMessage = "OpenRouter 官方 OAuth 授权成功，已自动切换为 openrouter/free 并加密保存 Key！",
                    )
                }
                _events.tryEmit(UiEvent.ShowMessage("OpenRouter OAuth 授权成功！"))
            } catch (e: Exception) {
                _uiState.update { it.copy(llmTestMessage = "OpenRouter 授权失败：${e.message}") }
            }
        }
    }

    fun testLlmConnection() {
        viewModelScope.launch {
            val settings = container.settingsRepository.currentSettings()
            val apiKey = container.credentialStore.getLlmApiKey(settings.llmProviderPreset.id).orEmpty()
            _uiState.update { it.copy(llmTestMessage = "正在测试 ${settings.llmModel} 连接…") }
            val result = runCatching {
                container.llmClient.testConnection(
                    LlmRequestConfig(
                        preset = settings.llmProviderPreset,
                        baseUrl = settings.llmBaseUrl,
                        apiKey = apiKey,
                        model = settings.llmModel,
                    ),
                )
            }
            _uiState.update {
                it.copy(
                    llmTestMessage = result.getOrElse { err -> "连接失败：${err.message}" },
                )
            }
        }
    }

    fun fetchAvailableModels(freeOnly: Boolean = false) {
        viewModelScope.launch {
            val settings = container.settingsRepository.currentSettings()
            val apiKey = container.credentialStore.getLlmApiKey(settings.llmProviderPreset.id).orEmpty()
            _uiState.update { it.copy(isFetchingModels = true, llmTestMessage = null) }
            val result = runCatching {
                container.llmClient.fetchModels(
                    LlmRequestConfig(
                        preset = settings.llmProviderPreset,
                        baseUrl = settings.llmBaseUrl,
                        apiKey = apiKey,
                        model = settings.llmModel,
                    ),
                    freeOnly = freeOnly,
                )
            }
            result.onSuccess { models ->
                _uiState.update {
                    it.copy(
                        isFetchingModels = false,
                        availableModels = models,
                        llmTestMessage = if (models.isEmpty()) "未返回匹配模型，请手动输入模型名" else "已获取 ${models.size} 个可用模型",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isFetchingModels = false,
                        llmTestMessage = "拉取模型列表失败：${err.message}",
                    )
                }
            }
        }
    }

    fun saveLlmApiKey(apiKey: String) = viewModelScope.launch {
        val presetId = _uiState.value.settings.llmProviderPreset.id
        container.credentialStore.saveLlmApiKey(presetId, apiKey)
        _uiState.update {
            it.copy(
                hasActiveLlmKey = container.credentialStore.hasLlmApiKey(presetId),
                llmTestMessage = null,
            )
        }
        _events.tryEmit(UiEvent.ShowMessage("已使用 Android Keystore 加密保存 API Key"))
    }

    fun clearLlmApiKey() = viewModelScope.launch {
        val presetId = _uiState.value.settings.llmProviderPreset.id
        container.credentialStore.clearLlmApiKey(presetId)
        _uiState.update { it.copy(hasActiveLlmKey = false, llmTestMessage = null) }
        _events.tryEmit(UiEvent.ShowMessage("已清除当前服务商 API Key"))
    }

    fun saveYouTubeDataApiKey(apiKey: String) = viewModelScope.launch {
        container.credentialStore.saveYouTubeDataApiKey(apiKey)
        val hasKey = container.credentialStore.hasYouTubeDataApiKey()
        _uiState.update {
            it.copy(
                hasYouTubeDataApiKey = hasKey,
                youtubeKeyTestMessage = if (hasKey) "已加密保存，正在自动验证 Key 有效性…" else null,
                youtubeKeyTestSuccess = null,
            )
        }
        _events.tryEmit(UiEvent.ShowMessage("已加密保存 YouTube Data API v3 Key，正在验证…"))
        if (hasKey) {
            testYouTubeDataApiKey()
        }
    }

    fun testYouTubeDataApiKey() = viewModelScope.launch {
        if (_uiState.value.isTestingYouTubeKey) return@launch
        val key = container.credentialStore.getYouTubeDataApiKey().orEmpty()
        _uiState.update {
            it.copy(
                isTestingYouTubeKey = true,
                youtubeKeyTestMessage = "正在测试 YouTube Data API v3 连接…",
                youtubeKeyTestSuccess = null,
            )
        }
        val res = container.youtubeCommentProvider.testDataApiKey(key)
        _uiState.update {
            it.copy(
                isTestingYouTubeKey = false,
                youtubeKeyTestMessage = res.message,
                youtubeKeyTestSuccess = res.isValid,
            )
        }
    }

    fun clearYouTubeDataApiKey() = viewModelScope.launch {
        container.credentialStore.clearYouTubeDataApiKey()
        _uiState.update {
            it.copy(
                hasYouTubeDataApiKey = false,
                isTestingYouTubeKey = false,
                youtubeKeyTestMessage = null,
                youtubeKeyTestSuccess = null,
            )
        }
        _events.tryEmit(UiEvent.ShowMessage("已清除 YouTube Data API Key"))
    }

    fun switchBilibiliPart(pageNumber: Int) {
        val current = _uiState.value.currentTranscript ?: return
        if (current.platform != VideoPlatform.BILIBILI || current.pageNumber == pageNumber) return
        val partUrl = if (pageNumber > 1) {
            "https://www.bilibili.com/video/${current.videoId}?p=$pageNumber"
        } else {
            "https://www.bilibili.com/video/${current.videoId}"
        }
        startExtraction(rawInput = partUrl)
    }

    fun retryMissingLanguage(languageFamily: String) {
        val current = _uiState.value.currentTranscript ?: return
        extractionJob?.cancel()
        lateinit var thisJob: Job
        thisJob = viewModelScope.launch {
            val settings = container.settingsRepository.currentSettings()
            _uiState.update {
                it.copy(isExtracting = true, extractionStage = "正在单独重试缺失语言（$languageFamily）…", error = null)
            }
            try {
                val merged = container.coordinator.retryMissingLanguage(
                    existing = current,
                    languageFamily = languageFamily,
                    saveToHistory = settings.saveHistory,
                    onStageChanged = { stage ->
                        if (extractionJob === thisJob) _uiState.update { it.copy(extractionStage = stage) }
                    },
                )
                _uiState.update { state ->
                    state.copy(
                        isExtracting = if (extractionJob === thisJob) false else state.isExtracting,
                        extractionStage = if (extractionJob === thisJob) "" else state.extractionStage,
                        currentTranscript = merged,
                        currentVideoContext = state.currentVideoContext?.copy(transcript = merged),
                    )
                }
                _events.tryEmit(UiEvent.ShowMessage("已成功补全 $languageFamily 字幕并永久保存"))
            } catch (_: CancellationException) {
                if (extractionJob === thisJob) _uiState.update { it.copy(isExtracting = false, extractionStage = "") }
            } catch (e: Exception) {
                if (extractionJob === thisJob) _uiState.update { it.copy(isExtracting = false, extractionStage = "") }
                _events.tryEmit(UiEvent.ShowMessage("重试 $languageFamily 失败，已保留原成功字幕：${e.message}"))
            }
        }
        extractionJob = thisJob
    }

    fun cancelExtraction() {
        extractionJob?.cancel()
        extractionJob = null
        _uiState.update { it.copy(isExtracting = false, extractionStage = "") }
        _events.tryEmit(UiEvent.ShowMessage("已取消提取任务"))
    }

    fun openHistoryItem(taskId: String) {
        analysisJob?.cancel()
        analysisJob = null
        commentsJob?.cancel()
        commentsJob = null
        qaJob?.cancel()
        qaJob = null
        viewModelScope.launch {
            val loaded = container.historyRepository.loadByTaskId(taskId, markAsUsed = true)
            if (loaded != null) {
                val videoKey = HistoryRepository.buildVideoKey(loaded.platform, loaded.videoId, loaded.pageNumber)
                val cachedComments = container.analysisRepository.loadComments(videoKey)
                val cachedReport = container.analysisRepository.findLatestReportForVideo(videoKey)
                val ctx = VideoContext(
                    platform = loaded.platform,
                    videoId = loaded.videoId,
                    pageNumber = loaded.pageNumber,
                    canonicalUrl = loaded.canonicalUrl,
                    title = loaded.title,
                    description = loaded.description,
                    author = loaded.author,
                    tags = loaded.tags,
                    videoDurationMs = loaded.videoDurationMs,
                    transcript = loaded,
                    comments = cachedComments,
                    viewingPurpose = _uiState.value.viewingPurposeInput.trim(),
                )
                _uiState.update {
                    it.copy(
                        currentTranscript = loaded,
                        currentVideoContext = ctx,
                        currentAnalysis = cachedReport,
                        qaTurns = emptyList(),
                        isAnalyzing = false,
                        analysisStage = "",
                        isFetchingComments = false,
                        isAnsweringQa = false,
                        error = null,
                        analysisError = null,
                    )
                }
                _events.tryEmit(UiEvent.OpenTranscriptScreen)
            } else {
                _events.tryEmit(UiEvent.ShowMessage("该记录尚未包含可读字幕正文"))
            }
        }
    }

    fun deleteHistoryItem(taskId: String) {
        swipeDeleteHistoryItem(taskId)
    }

    fun swipeDeleteHistoryItem(taskId: String) {
        viewModelScope.launch {
            val snap = undoMutex.withLock {
                val deletedSnap = container.historyRepository.deleteWithUndoSnapshot(taskId) ?: return@launch
                pendingUndoSnapshots[deletedSnap.entity.taskId] = deletedSnap
                deletedSnap
            }
            if (_uiState.value.currentTranscript?.taskId == taskId) {
                analysisJob?.cancel()
                commentsJob?.cancel()
                qaJob?.cancel()
                _uiState.update {
                    it.copy(
                        currentTranscript = null,
                        currentVideoContext = null,
                        currentAnalysis = null,
                        qaTurns = emptyList(),
                        isAnalyzing = false,
                        analysisStage = "",
                        isFetchingComments = false,
                        isAnsweringQa = false,
                    )
                }
            }
            _events.tryEmit(UiEvent.ShowUndoDelete(snap.entity.taskId, "已删除「${snap.entity.title.take(18)}」"))
        }
    }

    fun undoLastDelete(taskId: String? = null) {
        viewModelScope.launch {
            val snap = undoMutex.withLock {
                if (taskId != null) {
                    pendingUndoSnapshots.remove(taskId)
                } else {
                    val lastKey = pendingUndoSnapshots.keys.lastOrNull()
                    if (lastKey != null) pendingUndoSnapshots.remove(lastKey) else null
                }
            } ?: return@launch
            container.historyRepository.restoreSnapshot(snap)
            _events.tryEmit(UiEvent.ShowMessage("已撤销删除：${snap.entity.title.take(20)}"))
        }
    }

    /** Called when the Undo Snackbar expires/dismisses without Undo being clicked. */
    fun commitPendingDeleteIfNotUndone(taskId: String? = null) {
        viewModelScope.launch {
            val toPurge = undoMutex.withLock {
                if (taskId != null) {
                    listOfNotNull(pendingUndoSnapshots.remove(taskId))
                } else {
                    val all = pendingUndoSnapshots.values.toList()
                    pendingUndoSnapshots.clear()
                    all
                }
            }
            if (toPurge.isEmpty()) return@launch
            toPurge.forEach { container.historyRepository.purgeSnapshotArtifacts(it) }
            refreshStorageStats()
        }
    }

    fun updateLibrarySearchQuery(query: String) {
        _uiState.update { it.copy(librarySearchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(librarySearchMatchedIds = null) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(150L)
            val ids = container.historyRepository.searchTaskIds(query)
            _uiState.update { it.copy(librarySearchMatchedIds = ids) }
        }
    }

    fun setLibrarySortOrder(order: LibrarySortOrder) = viewModelScope.launch {
        container.settingsRepository.setLibrarySortOrder(order)
    }

    fun toggleSelectTask(taskId: String) {
        _uiState.update { state ->
            val next = if (taskId in state.selectedTaskIds) {
                state.selectedTaskIds - taskId
            } else {
                state.selectedTaskIds + taskId
            }
            state.copy(selectedTaskIds = next)
        }
    }

    fun selectAllVisibleTasks(visibleIds: List<String>) {
        _uiState.update { it.copy(selectedTaskIds = visibleIds.toSet()) }
    }

    fun clearTaskSelection() {
        _uiState.update { it.copy(selectedTaskIds = emptySet()) }
    }

    fun toggleFavoriteRecord(taskId: String) = viewModelScope.launch {
        val nowFav = container.historyRepository.toggleFavorite(taskId)
        _events.tryEmit(UiEvent.ShowMessage(if (nowFav) "已加入重点收藏（受自动清理保护）" else "已取消收藏"))
    }

    fun toggleWatchLaterRecord(taskId: String) = viewModelScope.launch {
        val nowWl = container.historyRepository.toggleWatchLater(taskId)
        _events.tryEmit(UiEvent.ShowMessage(if (nowWl) "已标记为待看（受自动清理保护）" else "已取消待看"))
    }

    fun toggleLockedRecord(taskId: String) = viewModelScope.launch {
        val nowLocked = container.historyRepository.toggleLocked(taskId)
        _events.tryEmit(UiEvent.ShowMessage(if (nowLocked) "已手动锁定（永久防自动清理）" else "已解除锁定"))
    }

    fun setRecordStatus(taskId: String, status: RecordStatus) = viewModelScope.launch {
        container.historyRepository.setRecordStatus(taskId, status)
        _events.tryEmit(UiEvent.ShowMessage("状态已更新为「${status.labelZh}」"))
    }

    fun batchDeleteRecords(taskIds: Set<String>) = viewModelScope.launch {
        val deleted = container.historyRepository.deleteBatchByTaskIds(taskIds)
        val clearCurrent = _uiState.value.currentTranscript?.taskId in taskIds
        if (clearCurrent) {
            analysisJob?.cancel()
            commentsJob?.cancel()
            qaJob?.cancel()
        }
        _uiState.update { state ->
            state.copy(
                selectedTaskIds = state.selectedTaskIds - taskIds,
                currentTranscript = if (clearCurrent) null else state.currentTranscript,
                currentVideoContext = if (clearCurrent) null else state.currentVideoContext,
                currentAnalysis = if (clearCurrent) null else state.currentAnalysis,
                qaTurns = if (clearCurrent) emptyList() else state.qaTurns,
                isAnalyzing = if (clearCurrent) false else state.isAnalyzing,
                analysisStage = if (clearCurrent) "" else state.analysisStage,
            )
        }
        _events.tryEmit(UiEvent.ShowMessage("已精确删除 $deleted 条字幕记录"))
    }

    fun batchSetFavorite(taskIds: Set<String>, fav: Boolean) = viewModelScope.launch {
        container.historyRepository.batchSetFavorite(taskIds, fav)
        _uiState.update { it.copy(selectedTaskIds = emptySet()) }
        _events.tryEmit(UiEvent.ShowMessage("已批量收藏 ${taskIds.size} 条记录"))
    }

    fun batchSetWatchLater(taskIds: Set<String>, wl: Boolean) = viewModelScope.launch {
        container.historyRepository.batchSetWatchLater(taskIds, wl)
        _uiState.update { it.copy(selectedTaskIds = emptySet()) }
        _events.tryEmit(UiEvent.ShowMessage("已批量标记待看 ${taskIds.size} 条记录"))
    }

    fun createCollection(name: String) = viewModelScope.launch {
        val created = container.historyRepository.createCollection(name)
        if (created != null) {
            _events.tryEmit(UiEvent.ShowMessage("已创建分组「${created.name}」"))
        }
    }

    fun createCollectionAndAssign(taskIds: Set<String>, name: String) = viewModelScope.launch {
        val created = container.historyRepository.createCollection(name) ?: return@launch
        if (taskIds.isNotEmpty()) {
            container.historyRepository.addTasksToCollection(taskIds, created.id)
            _uiState.update { it.copy(selectedTaskIds = emptySet()) }
            _events.tryEmit(UiEvent.ShowMessage("已新建分组「${created.name}」并移入 ${taskIds.size} 条记录"))
        } else {
            _events.tryEmit(UiEvent.ShowMessage("已创建分组「${created.name}」"))
        }
    }

    fun deleteCollectionKeepVideos(collectionId: String) = viewModelScope.launch {
        container.historyRepository.deleteCollectionKeepVideos(collectionId)
        _events.tryEmit(UiEvent.ShowMessage("已删除分组，所有视频字幕均已完好保留"))
    }

    fun addTasksToCollection(taskIds: Set<String>, collectionId: String) = viewModelScope.launch {
        container.historyRepository.addTasksToCollection(taskIds, collectionId)
        _uiState.update { it.copy(selectedTaskIds = emptySet()) }
        _events.tryEmit(UiEvent.ShowMessage("已将 ${taskIds.size} 条记录加入分组"))
    }

    fun addTagsToTasks(taskIds: Set<String>, tags: List<String>) = viewModelScope.launch {
        container.historyRepository.addTagsToTasks(taskIds, tags)
        _uiState.update { it.copy(selectedTaskIds = emptySet()) }
        _events.tryEmit(UiEvent.ShowMessage("已为 ${taskIds.size} 条记录添加标签：${tags.joinToString(", ")}"))
    }

    // ── Multi-Video Joint Processing ────────────────────────────────────────────

    fun composeMultiVideoMaterial(taskIds: List<String>, options: MultiVideoMergeOptions) {
        viewModelScope.launch {
            _uiState.update { it.copy(isComposingMultiVideo = true) }
            acquireProtectedTasks(taskIds)
            try {
                val items = taskIds.distinct().mapIndexedNotNull { idx, tid ->
                    val tr = container.historyRepository.loadByTaskId(tid, markAsUsed = true) ?: return@mapIndexedNotNull null
                    val vk = HistoryRepository.buildVideoKey(tr.platform, tr.videoId, tr.pageNumber)
                    val comments = if (options.includeCuratedComments) container.analysisRepository.loadComments(vk) else null
                    val report = if (options.includeExistingAnalysis) container.analysisRepository.findLatestReportForVideo(vk) else null
                    MultiVideoMaterialItem(
                        index = idx + 1,
                        context = VideoContext(
                            platform = tr.platform,
                            videoId = tr.videoId,
                            pageNumber = tr.pageNumber,
                            canonicalUrl = tr.canonicalUrl,
                            title = tr.title,
                            description = tr.description,
                            author = tr.author,
                            tags = tr.tags,
                            videoDurationMs = tr.videoDurationMs,
                            transcript = tr,
                            comments = comments,
                            viewingPurpose = options.viewingPurpose,
                        ),
                        existingAnalysis = report,
                    )
                }
                val bundle = MultiVideoComposer.compose(items, options)
                _uiState.update { it.copy(multiVideoBundlePreview = bundle) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _events.tryEmit(UiEvent.ShowMessage("组合多视频材料失败：${e.message ?: "未知异常"}"))
            } finally {
                _uiState.update { it.copy(isComposingMultiVideo = false) }
                releaseProtectedTasks(taskIds)
            }
        }
    }

    fun clearMultiVideoPreview() {
        _uiState.update { it.copy(multiVideoBundlePreview = null, isComposingMultiVideo = false) }
    }

    fun copyMultiVideoFull() {
        val text = _uiState.value.multiVideoBundlePreview?.fullText.orEmpty()
        if (text.isBlank()) return
        container.aiForwarder.copyPlainText(text, label = "MultiVideoBundle", showToast = false)
        _events.tryEmit(UiEvent.ShowMessage("已复制多视频联合分析材料（${text.length} 字符）"))
    }

    fun copyMultiVideoChunk(chunkIndex: Int) {
        val text = _uiState.value.multiVideoBundlePreview?.fullText.orEmpty()
        if (text.isBlank()) return
        val chunks = MultiVideoComposer.splitIntoCopyChunks(text)
        val chunk = chunks.getOrNull(chunkIndex) ?: return
        container.aiForwarder.copyPlainText(chunk, label = "MultiVideoChunk_${chunkIndex + 1}", showToast = false)
        _events.tryEmit(UiEvent.ShowMessage("已复制第 ${chunkIndex + 1}/${chunks.size} 段（${chunk.length} 字符）"))
    }

    fun forwardMultiVideoToAi(target: AiTarget) {
        val bundle = _uiState.value.multiVideoBundlePreview ?: return
        val outcome = container.aiForwarder.forwardRawTextToAi(
            title = "VideoTranscript 多视频联合分析 (${bundle.videoCount}个视频)",
            fileBaseName = "multi_video_${bundle.videoCount}",
            payload = bundle.fullText,
            target = target,
            preferFileForLongText = _uiState.value.settings.preferFileShareForLongText,
        )
        handleForwardOutcome(outcome)
    }

    fun exportMultiVideoFile(asMarkdown: Boolean) {
        val bundle = _uiState.value.multiVideoBundlePreview ?: return
        val ext = if (asMarkdown) "md" else "txt"
        val mime = if (asMarkdown) "text/markdown" else "text/plain"
        val res = container.aiForwarder.exportAndShareRawFile(
            fileName = "videotranscript_multi_${bundle.videoCount}.$ext",
            mimeType = mime,
            subject = "多视频联合分析材料（${bundle.videoCount} 个视频）",
            content = bundle.fullText,
        )
        res.onFailure { _events.tryEmit(UiEvent.ShowMessage("导出失败：${it.message}")) }
    }

    // ── Cross-Platform JSON Transfer Protocol v1 ────────────────────────────────

    fun exportTransferJsonBundle(taskIds: Set<String>?) = viewModelScope.launch {
        val bundle = container.historyRepository.exportTransferBundle(taskIds, container.analysisRepository)
        val raw = exportJson.encodeToString(bundle)
        val res = container.aiForwarder.exportAndShareRawFile(
            fileName = "videotranscript_library_v1.json",
            mimeType = "application/json",
            subject = "VideoTranscript 资料库导出 (${bundle.records.size} 条)",
            content = raw,
        )
        res.onSuccess {
            _events.tryEmit(UiEvent.ShowMessage("已导出 ${bundle.records.size} 条跨端资料 JSON"))
        }.onFailure {
            container.aiForwarder.copyPlainText(raw, label = "VideoTranscriptJSON", showToast = false)
            _events.tryEmit(UiEvent.ShowMessage("无法打开分享，已复制跨端 JSON 到剪贴板"))
        }
    }

    fun importTransferJsonBundle(rawJson: String) = viewModelScope.launch {
        val res = runCatching {
            container.historyRepository.importTransferBundle(rawJson, container.analysisRepository)
        }
        res.onSuccess { count ->
            _events.tryEmit(UiEvent.ShowMessage("成功导入 $count 条视频字幕记录"))
        }.onFailure { err ->
            _events.tryEmit(UiEvent.ShowMessage("JSON 导入失败：${err.message}"))
        }
    }

    // ── Simplified AI Template Forwarding & Auto-Cleanup ───────────────────────

    fun selectAnalysisTemplate(templateId: String) = viewModelScope.launch {
        val tpl = AnalysisTemplate.byId(templateId)
        container.settingsRepository.setDefaultTemplateId(tpl.id)
        container.settingsRepository.setCustomPrompt(tpl.prompt)
        _uiState.update { it.copy(activeTemplateId = tpl.id) }
        _events.tryEmit(UiEvent.ShowMessage("已切换分析模板：${tpl.name}"))
    }

    fun quickForwardSingleRecord(taskId: String, target: AiTarget) = viewModelScope.launch {
        val loaded = container.historyRepository.loadByTaskId(taskId, markAsUsed = true) ?: return@launch
        val vk = HistoryRepository.buildVideoKey(loaded.platform, loaded.videoId, loaded.pageNumber)
        val comments = container.analysisRepository.loadComments(vk)
        val ctx = VideoContext(
            platform = loaded.platform,
            videoId = loaded.videoId,
            pageNumber = loaded.pageNumber,
            canonicalUrl = loaded.canonicalUrl,
            title = loaded.title,
            description = loaded.description,
            author = loaded.author,
            tags = loaded.tags,
            videoDurationMs = loaded.videoDurationMs,
            transcript = loaded,
            comments = comments,
            viewingPurpose = _uiState.value.viewingPurposeInput.trim(),
        )
        val settings = _uiState.value.settings
        ctx.transcript?.taskId?.let { tid -> viewModelScope.launch { container.historyRepository.markUsed(tid) } }
        val outcome = container.aiForwarder.forwardV2Bundle(
            videoContext = ctx,
            prompt = settings.customPrompt,
            promptEnabled = settings.promptEnabled,
            target = target,
            preferFileForLongText = settings.preferFileShareForLongText,
        )
        handleForwardOutcome(outcome)
    }

    fun updateAutoCleanupPolicy(policy: AutoCleanupPolicy) = viewModelScope.launch {
        container.settingsRepository.setAutoCleanupPolicy(policy)
        refreshStorageStats()
    }

    fun runManualAutoCleanupNow() = viewModelScope.launch {
        val policy = container.settingsRepository.currentSettings().autoCleanupPolicy
        if (!policy.enabled) {
            _events.tryEmit(UiEvent.ShowMessage("请先开启自动清理开关后再执行"))
            return@launch
        }
        val outcome = container.historyRepository.runAutoCleanup(policy, snapshotProtectedTaskIds())
        refreshStorageStats()
        if (outcome.deletedCount > 0) {
            _events.tryEmit(UiEvent.ShowMessage("已按规则清理 ${outcome.deletedCount} 条普通记录（受保护记录完好保留）"))
        } else {
            _events.tryEmit(UiEvent.ShowMessage("当前没有超出上限或过期的普通记录需要清理"))
        }
    }

    private fun refreshStorageStats() = viewModelScope.launch {
        val policy = _uiState.value.settings.autoCleanupPolicy
        val stats = container.historyRepository.computeStorageStats(policy, snapshotProtectedTaskIds())
        _uiState.update { it.copy(storageStats = stats) }
    }

    private fun saveToHistoryAllowed(settings: UserSettings): Boolean = settings.saveHistory

    fun clearAllHistory() {
        analysisJob?.cancel()
        commentsJob?.cancel()
        qaJob?.cancel()
        viewModelScope.launch {
            undoMutex.withLock { pendingUndoSnapshots.clear() }
            container.historyRepository.clearAll()
            container.analysisRepository.clearAll()
            _uiState.update {
                it.copy(
                    currentTranscript = null,
                    currentVideoContext = null,
                    currentAnalysis = null,
                    qaTurns = emptyList(),
                    selectedTaskIds = emptySet(),
                    multiVideoBundlePreview = null,
                    librarySearchMatchedIds = null,
                )
            }
            refreshStorageStats()
            _events.tryEmit(UiEvent.ShowMessage("已清空全部本地历史记录、字幕文件与分析缓存"))
        }
    }

    fun switchTranscriptLanguage(languageCode: String) {
        val current = _uiState.value.currentTranscript ?: return
        if (current.languageCode.equals(languageCode, ignoreCase = true)) return

        if (current.savedTracks.any { it.languageCode.equals(languageCode, ignoreCase = true) }) {
            val updated = current.withActiveTrack(languageCode)
            _uiState.update { state ->
                state.copy(
                    currentTranscript = updated,
                    currentVideoContext = state.currentVideoContext?.copy(transcript = updated),
                )
            }
            return
        }

        startExtraction(
            rawInput = current.canonicalUrl,
            specificLanguageCode = languageCode,
            autoForwardAfterExtract = false,
        )
    }

    fun copyTranscriptText() {
        val transcript = _uiState.value.currentTranscript ?: return
        viewModelScope.launch { container.historyRepository.markUsed(transcript.taskId) }
        val full = "${transcript.title}\n${transcript.canonicalUrl}\n\n${transcript.cleanText}"
        container.aiForwarder.copyPlainText(full, label = "VideoTranscript", showToast = false)
        _events.tryEmit(UiEvent.ShowMessage("已复制完整字幕（含标题与链接）"))
    }

    fun copyVideoLink(url: String) {
        container.aiForwarder.copyPlainText(url, label = "Video Link", showToast = false)
        _events.tryEmit(UiEvent.ShowMessage("已复制视频链接"))
    }

    fun openYouTubeFallback(url: String, target: AiTarget) {
        val outcome = container.aiForwarder.openYouTubeFallback(url, target)
        handleForwardOutcome(outcome)
    }

    fun copyDiagnosticReport(diagnostic: DiagnosticInfo) {
        container.aiForwarder.copyPlainText(
            diagnostic.toCopyableReport(),
            label = "VideoTranscript Diagnostic",
            showToast = false,
        )
        _events.tryEmit(UiEvent.ShowMessage("已复制脱敏诊断信息"))
    }

    fun sendToAi(target: AiTarget = _uiState.value.settings.defaultAiTarget) {
        val transcript = _uiState.value.currentTranscript ?: return
        viewModelScope.launch { container.historyRepository.markUsed(transcript.taskId) }
        val settings = _uiState.value.settings
        val outcome = container.aiForwarder.forwardResult(
            result = transcript,
            prompt = settings.customPrompt,
            promptEnabled = settings.promptEnabled,
            target = target,
            preferFileForLongText = settings.preferFileShareForLongText,
        )
        handleForwardOutcome(outcome)
    }

    fun shareFileToAi(format: ExportFormat = ExportFormat.MARKDOWN, target: AiTarget = _uiState.value.settings.defaultAiTarget) {
        val transcript = _uiState.value.currentTranscript ?: return
        viewModelScope.launch { container.historyRepository.markUsed(transcript.taskId) }
        val settings = _uiState.value.settings
        val outcome = container.aiForwarder.shareFileToAi(
            result = transcript,
            format = format,
            prompt = settings.customPrompt,
            promptEnabled = settings.promptEnabled,
            target = target,
        )
        handleForwardOutcome(outcome)
    }

    fun exportTranscript(format: ExportFormat) {
        val transcript = _uiState.value.currentTranscript ?: return
        viewModelScope.launch { container.historyRepository.markUsed(transcript.taskId) }
        val res = container.aiForwarder.exportAndShareFile(transcript, format)
        res.onFailure { _events.tryEmit(UiEvent.ShowMessage("导出失败：${it.message}")) }
    }

    fun exportChunkedTranscript() {
        val transcript = _uiState.value.currentTranscript ?: return
        viewModelScope.launch { container.historyRepository.markUsed(transcript.taskId) }
        val res = container.aiForwarder.exportChunkedFiles(transcript)
        res.onSuccess { files ->
            _events.tryEmit(UiEvent.ShowMessage("已生成 ${files.size} 个无损分段文件并打开分享"))
        }.onFailure {
            _events.tryEmit(UiEvent.ShowMessage("分段导出失败：${it.message}"))
        }
    }

    // Bilibili Official Single-Phone WebView Login (SMS code / password)
    fun openBilibiliWebLogin() {
        _uiState.update { it.copy(showBilibiliWebLogin = true) }
    }

    fun dismissBilibiliWebLogin() {
        _uiState.update { it.copy(showBilibiliWebLogin = false) }
    }

    fun completeBilibiliWebLogin(cookieHeader: String) {
        viewModelScope.launch { handleBilibiliLoginSuccess(cookieHeader, sourceLabel = "网页登录") }
    }

    fun dismissBiliLoginBanner() {
        _uiState.update { it.copy(biliLoginBanner = null) }
    }

    private suspend fun handleBilibiliLoginSuccess(cookieHeader: String, sourceLabel: String) {
        container.credentialStore.saveBilibiliCookie(cookieHeader)
        val profile = container.bilibiliQrAuthClient.verifyAccount(cookieHeader)
        val prevState = _uiState.value
        val shouldAutoRetryBili = prevState.error?.platform == VideoPlatform.BILIBILI &&
            prevState.error.errorType == SubtitleErrorType.AUTH_REQUIRED &&
            prevState.inputUrl.isNotBlank() &&
            !prevState.isExtracting

        val label = if (profile.username.isNotBlank()) "（${profile.username}）" else ""
        val bannerText = if (shouldAutoRetryBili) {
            "B 站${sourceLabel}成功$label，已加密保存，正在自动重新提取刚才的视频…"
        } else {
            "B 站${sourceLabel}成功$label，已通过 Android Keystore 加密保存"
        }

        _uiState.update { state ->
            state.copy(
                showBilibiliWebLogin = false,
                biliQrState = BiliQrUiState(visible = false),
                hasBilibiliCookie = container.credentialStore.hasBilibiliCookie(),
                biliAccountName = profile.username,
                error = if (state.error?.platform == VideoPlatform.BILIBILI &&
                    state.error.errorType == SubtitleErrorType.AUTH_REQUIRED
                ) {
                    null
                } else {
                    state.error
                },
                biliLoginBanner = bannerText,
            )
        }
        _events.tryEmit(UiEvent.ShowMessage(bannerText))
        if (shouldAutoRetryBili) startExtraction(rawInput = prevState.inputUrl)
    }

    fun notifyUser(message: String) {
        _events.tryEmit(UiEvent.ShowMessage(message))
    }

    // Bilibili Official QR / App Jump Login
    fun startBilibiliQrLogin() {
        qrLoginJob?.cancel()
        qrLoginJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    biliQrState = BiliQrUiState(
                        visible = true,
                        isLoading = true,
                        statusText = "正在向 B 站申请官方登录授权…",
                    ),
                )
            }
            try {
                val session = container.bilibiliQrAuthClient.generateQr()
                _uiState.update {
                    it.copy(
                        biliQrState = BiliQrUiState(
                            visible = true,
                            isLoading = false,
                            loginUrl = session.loginUrl,
                            statusText = "等待 B 站确认授权（跳转确认后切回本应用将自动识别）…",
                            isExpired = false,
                        ),
                    )
                }
                var transientErrorCount = 0
                while (isActive) {
                    delay(2_000L)
                    val poll = runCatching { container.bilibiliQrAuthClient.pollQr(session.qrcodeKey) }.getOrNull()
                    if (poll == null) {
                        transientErrorCount++
                        if (transientErrorCount >= 10) {
                            _uiState.update { state ->
                                state.copy(
                                    biliQrState = state.biliQrState.copy(
                                        statusText = "轮询网络中断，请刷新二维码或改用网页登录",
                                        isExpired = true,
                                    ),
                                )
                            }
                            break
                        }
                        continue
                    }
                    transientErrorCount = 0
                    when (poll.state) {
                        BiliQrPollState.WAITING, BiliQrPollState.SCANNED ->
                            _uiState.update { state ->
                                state.copy(biliQrState = state.biliQrState.copy(statusText = poll.message))
                            }
                        BiliQrPollState.EXPIRED -> {
                            _uiState.update { state ->
                                state.copy(
                                    biliQrState = state.biliQrState.copy(statusText = poll.message, isExpired = true),
                                )
                            }
                            break
                        }
                        BiliQrPollState.CONFIRMED -> {
                            handleBilibiliLoginSuccess(poll.cookieHeader.orEmpty(), sourceLabel = "授权登录")
                            break
                        }
                        BiliQrPollState.ERROR -> {
                            _uiState.update { state ->
                                state.copy(
                                    biliQrState = state.biliQrState.copy(
                                        statusText = "轮询异常：${poll.message}",
                                        isExpired = true,
                                    ),
                                )
                            }
                            break
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Dialog dismissed
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        biliQrState = BiliQrUiState(
                            visible = true,
                            isLoading = false,
                            statusText = "获取授权失败：${e.message}",
                            isExpired = true,
                        ),
                    )
                }
            }
        }
    }

    fun dismissBilibiliQrLogin() {
        qrLoginJob?.cancel()
        qrLoginJob = null
        _uiState.update { it.copy(biliQrState = BiliQrUiState(visible = false)) }
    }

    fun copyQrLoginUrl() {
        val url = _uiState.value.biliQrState.loginUrl
        if (url.isNotBlank()) {
            container.aiForwarder.copyPlainText(url, label = "Bilibili Login URL", showToast = false)
            _events.tryEmit(UiEvent.ShowMessage("已复制官方登录链接"))
        }
    }

    fun refreshBilibiliAccountStatus() {
        viewModelScope.launch {
            val cookie = container.credentialStore.getBilibiliCookie().orEmpty()
            if (cookie.isBlank()) {
                _uiState.update { it.copy(hasBilibiliCookie = false, biliAccountName = "") }
                return@launch
            }
            val profile = container.bilibiliQrAuthClient.verifyAccount(cookie)
            _uiState.update {
                it.copy(
                    hasBilibiliCookie = true,
                    biliAccountName = if (profile.isLoggedIn) profile.username else "登录态可能已过期",
                )
            }
        }
    }

    private fun handleForwardOutcome(outcome: ForwardOutcome) {
        when (outcome) {
            is ForwardOutcome.SentDirectly -> _events.tryEmit(UiEvent.ShowMessage("已发送给 ${outcome.target.displayName}"))
            is ForwardOutcome.SentAsFile -> _events.tryEmit(UiEvent.ShowMessage("已以完整文件分享（${outcome.file.name}），避免长文本截断"))
            is ForwardOutcome.CopiedAndOpenedApp -> _events.tryEmit(UiEvent.ShowMessage("已复制内容并打开 ${outcome.target.displayName}，请直接粘贴"))
            is ForwardOutcome.OpenedWebFallback -> _events.tryEmit(UiEvent.ShowMessage("已复制链接并在浏览器打开 ${outcome.target.displayName}"))
            ForwardOutcome.CopiedToClipboard -> _events.tryEmit(UiEvent.ShowMessage("已复制到剪贴板"))
            ForwardOutcome.OpenedSystemShare -> Unit
            is ForwardOutcome.TargetNotInstalled -> _events.tryEmit(UiEvent.ShowMessage("未安装 ${outcome.target.displayName}"))
            is ForwardOutcome.Failed -> _events.tryEmit(UiEvent.ShowMessage(outcome.reason))
        }
    }

    fun setWorkMode(mode: WorkMode) = viewModelScope.launch { container.settingsRepository.setWorkMode(mode) }
    fun setDefaultAiTarget(target: AiTarget) = viewModelScope.launch { container.settingsRepository.setDefaultAiTarget(target) }
    fun setPromptEnabled(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setPromptEnabled(enabled) }
    fun setCustomPrompt(prompt: String) = viewModelScope.launch { container.settingsRepository.setCustomPrompt(prompt) }
    fun resetDefaultPrompt() = viewModelScope.launch {
        container.settingsRepository.resetDefaultPrompt()
        _events.tryEmit(UiEvent.ShowMessage("已恢复 V2 默认观看决策提示词"))
    }
    fun setPreferredLanguage(lang: String) = viewModelScope.launch { container.settingsRepository.setPreferredLanguage(lang) }
    fun setEngineChannel(channel: EngineChannel) = viewModelScope.launch { container.settingsRepository.setEngineChannel(channel) }
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { container.settingsRepository.setThemeMode(mode) }
    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setDynamicColor(enabled) }
    fun setSaveHistory(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setSaveHistory(enabled) }
    fun setPreferFileShareForLongText(enabled: Boolean) = viewModelScope.launch {
        container.settingsRepository.setPreferFileShareForLongText(enabled)
    }

    // V2 Settings Setters
    fun setExtractionScope(scope: ExtractionScope) = viewModelScope.launch { container.settingsRepository.setExtractionScope(scope) }
    fun setAutoAnalyzeAfterExtract(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setAutoAnalyzeAfterExtract(enabled) }
    fun setCommentSamplingMode(mode: CommentSamplingMode) = viewModelScope.launch { container.settingsRepository.setCommentSamplingMode(mode) }
    fun setAiAnalysisEnabled(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setAiAnalysisEnabled(enabled) }
    fun selectLlmPreset(preset: LlmProviderPreset) = viewModelScope.launch {
        container.settingsRepository.selectLlmPreset(preset)
        _uiState.update {
            it.copy(
                hasActiveLlmKey = container.credentialStore.hasLlmApiKey(preset.id),
                availableModels = emptyList(),
                llmTestMessage = null,
            )
        }
    }
    fun setLlmBaseUrl(url: String) = viewModelScope.launch { container.settingsRepository.setLlmBaseUrl(url) }
    fun setLlmModel(model: String) = viewModelScope.launch { container.settingsRepository.setLlmModel(model) }
    fun setLlmThinkingEnabled(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setLlmThinkingEnabled(enabled) }
    fun setLlmMaxOutputTokens(tokens: Int) = viewModelScope.launch { container.settingsRepository.setLlmMaxOutputTokens(tokens) }
    fun setLlmDailyRequestLimit(limit: Int) = viewModelScope.launch { container.settingsRepository.setLlmDailyRequestLimit(limit) }
    fun setDefaultAnalysisMode(mode: AnalysisMode) = viewModelScope.launch { container.settingsRepository.setDefaultAnalysisMode(mode) }

    fun refreshEngineStatus() {
        val channel = _uiState.value.settings.engineChannel
        _uiState.update {
            it.copy(
                engineStatus = container.engineManager.getStatus(channel),
                installedAiTargets = container.aiForwarder.installedNativeAiTargets(),
            )
        }
    }

    fun checkAndUpdateEngine() {
        if (_uiState.value.isUpdatingEngine) return
        viewModelScope.launch {
            val channel = _uiState.value.settings.engineChannel
            _uiState.update {
                it.copy(
                    isUpdatingEngine = true,
                    engineUpdateMessage = "正在从官方渠道检查并校验更新…",
                    engineUpdateDiagnostic = null,
                )
            }
            when (val result = container.engineManager.updateEngine(channel)) {
                is EngineUpdateResult.AlreadyUpToDate -> _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        engineStatus = container.engineManager.getStatus(channel),
                        engineUpdateMessage = "当前已是最新版本 (${result.version})",
                    )
                }
                is EngineUpdateResult.Updated -> _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        engineStatus = container.engineManager.getStatus(channel),
                        engineUpdateMessage = "已安全更新：${result.fromVersion} → ${result.toVersion}（SHA-256 校验通过）",
                    )
                }
                is EngineUpdateResult.Failed -> _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        engineStatus = container.engineManager.getStatus(channel),
                        engineUpdateMessage = "更新失败（已保留旧版 ${result.preservedVersion}）：${result.reason}",
                        engineUpdateDiagnostic = result.diagnostic,
                    )
                }
            }
        }
    }

    fun saveBilibiliCookie(cookie: String) = viewModelScope.launch {
        container.credentialStore.saveBilibiliCookie(cookie)
        _uiState.update { it.copy(hasBilibiliCookie = container.credentialStore.hasBilibiliCookie()) }
        refreshBilibiliAccountStatus()
        _events.tryEmit(UiEvent.ShowMessage("已使用 Android Keystore 加密保存 B 站 Cookie"))
    }

    fun clearBilibiliCookie() = viewModelScope.launch {
        container.credentialStore.clearBilibiliCookie()
        _uiState.update { it.copy(hasBilibiliCookie = false, biliAccountName = "") }
        _events.tryEmit(UiEvent.ShowMessage("已清除 B 站 Cookie"))
    }

    fun saveYouTubeCookies(cookies: String) = viewModelScope.launch {
        container.credentialStore.saveYouTubeCookies(cookies)
        _uiState.update { it.copy(hasYouTubeCookies = container.credentialStore.hasYouTubeCookies()) }
        _events.tryEmit(UiEvent.ShowMessage("已使用 Android Keystore 加密保存 YouTube Cookies"))
    }

    fun clearYouTubeCookies() = viewModelScope.launch {
        container.credentialStore.clearYouTubeCookies()
        _uiState.update { it.copy(hasYouTubeCookies = false) }
        _events.tryEmit(UiEvent.ShowMessage("已清除 YouTube Cookies"))
    }

    private fun extractUrlHint(raw: String): String? =
        Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(raw)?.value

    private fun guessPlatform(raw: String): VideoPlatform? = when {
        raw.contains("youtu", ignoreCase = true) -> VideoPlatform.YOUTUBE
        raw.contains("bili", ignoreCase = true) || raw.contains("b23.tv", ignoreCase = true) -> VideoPlatform.BILIBILI
        else -> null
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(container) as T
    }
}
