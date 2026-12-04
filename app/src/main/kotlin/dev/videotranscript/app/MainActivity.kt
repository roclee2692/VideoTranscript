package dev.videotranscript.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.videotranscript.app.share.ShareReceiver
import dev.videotranscript.app.ui.MainViewModel
import dev.videotranscript.app.ui.UiEvent
import dev.videotranscript.app.ui.components.BilibiliQrLoginDialog
import dev.videotranscript.app.ui.components.BilibiliWebLoginDialog
import dev.videotranscript.app.ui.screens.HomeScreen
import dev.videotranscript.app.ui.screens.LibraryScreen
import dev.videotranscript.app.ui.screens.SettingsScreen
import dev.videotranscript.app.ui.screens.TranscriptScreen
import dev.videotranscript.app.ui.theme.VideoTranscriptTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val DETAIL = "detail"
    const val SETTINGS = "settings"
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as VideoTranscriptApp).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            handleIntent(intent)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            VideoTranscriptTheme(
                themeMode = uiState.settings.themeMode,
                dynamicColor = uiState.settings.dynamicColor,
            ) {
                VideoTranscriptRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data
        if (data != null && data.scheme == "videotranscript" && data.host == "oauth" && data.path?.startsWith("/openrouter") == true) {
            val code = data.getQueryParameter("code").orEmpty()
            setIntent(Intent())
            if (code.isNotBlank()) {
                viewModel.handleOpenRouterOAuthCallback(code)
            }
            return
        }
        ShareReceiver.parseIntent(intent)?.let {
            setIntent(Intent())
            viewModel.handleIncomingShare(it)
        }
    }
}

@Composable
private fun VideoTranscriptRoot(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Routes.HOME
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        var snackbarJob: Job? = null
        viewModel.events.collect { event ->
            when (event) {
                UiEvent.OpenHomeScreen -> {
                    navigateTab(navController, Routes.HOME)
                }
                UiEvent.OpenLibraryScreen -> {
                    navigateTab(navController, Routes.LIBRARY)
                }
                UiEvent.OpenTranscriptScreen -> {
                    navController.navigate(Routes.DETAIL) {
                        launchSingleTop = true
                    }
                }
                UiEvent.OpenSettingsScreen -> {
                    navigateTab(navController, Routes.SETTINGS)
                }
                is UiEvent.ShowMessage -> {
                    snackbarJob?.cancel()
                    snackbarJob = launch {
                        snackbarHostState.showSnackbar(event.message)
                    }
                }
                is UiEvent.ShowUndoDelete -> {
                    snackbarJob?.cancel()
                    snackbarJob = launch {
                        val result = snackbarHostState.showSnackbar(
                            message = event.message,
                            actionLabel = "撤销",
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            viewModel.undoLastDelete(event.taskId)
                        } else {
                            viewModel.commitPendingDeleteIfNotUndone(event.taskId)
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentRoute == Routes.HOME,
                    onClick = { navigateTab(navController, Routes.HOME) },
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("首页") },
                )
                NavigationBarItem(
                    selected = currentRoute == Routes.LIBRARY || currentRoute == Routes.DETAIL,
                    onClick = { navigateTab(navController, Routes.LIBRARY) },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                    label = { Text("资料库") },
                )
                NavigationBarItem(
                    selected = currentRoute == Routes.SETTINGS,
                    onClick = { navigateTab(navController, Routes.SETTINGS) },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("设置") },
                )
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    state = uiState,
                    onInputChange = viewModel::updateInputUrl,
                    onViewingPurposeChange = viewModel::updateViewingPurpose,
                    onExtractionScopeChange = viewModel::setExtractionScope,
                    onAutoAnalyzeChange = viewModel::setAutoAnalyzeAfterExtract,
                    onClearInput = viewModel::clearInputUrl,
                    onExtractClick = { viewModel.startExtraction() },
                    onPasteAndExtract = { viewModel.readClipboardAndExtract(context) },
                    onCancelExtraction = viewModel::cancelExtraction,
                    onCopyDiagnostic = viewModel::copyDiagnosticReport,
                    onCopyVideoLink = viewModel::copyVideoLink,
                    onOpenYouTubeFallback = viewModel::openYouTubeFallback,
                    onStartBilibiliWebLogin = viewModel::openBilibiliWebLogin,
                    onStartBilibiliQrLogin = viewModel::startBilibiliQrLogin,
                    onDismissBiliLoginBanner = viewModel::dismissBiliLoginBanner,
                    onOpenHistory = viewModel::openHistoryItem,
                    onDeleteHistory = viewModel::deleteHistoryItem,
                    onOpenSettings = { navigateTab(navController, Routes.SETTINGS) },
                )
            }
            composable(Routes.LIBRARY) {
                LibraryScreen(
                    state = uiState,
                    onOpenRecord = viewModel::openHistoryItem,
                    onSearchQueryChange = viewModel::updateLibrarySearchQuery,
                    onSortOrderChange = viewModel::setLibrarySortOrder,
                    onToggleSelectTask = viewModel::toggleSelectTask,
                    onSelectAllVisible = viewModel::selectAllVisibleTasks,
                    onClearSelection = viewModel::clearTaskSelection,
                    onSwipeDeleteRecord = viewModel::swipeDeleteHistoryItem,
                    onToggleFavorite = viewModel::toggleFavoriteRecord,
                    onToggleWatchLater = viewModel::toggleWatchLaterRecord,
                    onToggleLocked = viewModel::toggleLockedRecord,
                    onSetRecordStatus = viewModel::setRecordStatus,
                    onBatchDelete = viewModel::batchDeleteRecords,
                    onBatchFavorite = viewModel::batchSetFavorite,
                    onBatchWatchLater = viewModel::batchSetWatchLater,
                    onCreateCollection = viewModel::createCollection,
                    onCreateCollectionAndAssign = viewModel::createCollectionAndAssign,
                    onDeleteCollectionKeepVideos = viewModel::deleteCollectionKeepVideos,
                    onAddTasksToCollection = viewModel::addTasksToCollection,
                    onAddTagsToTasks = viewModel::addTagsToTasks,
                    onComposeMultiVideo = viewModel::composeMultiVideoMaterial,
                    onClearMultiVideoPreview = viewModel::clearMultiVideoPreview,
                    onCopyMultiVideoFull = viewModel::copyMultiVideoFull,
                    onCopyMultiVideoChunk = viewModel::copyMultiVideoChunk,
                    onForwardMultiVideoToAi = viewModel::forwardMultiVideoToAi,
                    onExportMultiVideoFile = viewModel::exportMultiVideoFile,
                    onExportJsonBundle = viewModel::exportTransferJsonBundle,
                    onImportJsonBundle = viewModel::importTransferJsonBundle,
                    onQuickForwardSingle = viewModel::quickForwardSingleRecord,
                    onGoHome = { navigateTab(navController, Routes.HOME) },
                )
            }
            composable(Routes.DETAIL) {
                TranscriptScreen(
                    state = uiState,
                    onBackToLibrary = { navigateTab(navController, Routes.LIBRARY) },
                    onToggleFavoriteCurrent = {
                        uiState.currentTranscript?.taskId?.let(viewModel::toggleFavoriteRecord)
                    },
                    onToggleWatchLaterCurrent = {
                        uiState.currentTranscript?.taskId?.let(viewModel::toggleWatchLaterRecord)
                    },
                    onToggleLockedCurrent = {
                        uiState.currentTranscript?.taskId?.let(viewModel::toggleLockedRecord)
                    },
                    onSelectTemplate = viewModel::selectAnalysisTemplate,
                    onSwitchLanguage = viewModel::switchTranscriptLanguage,
                    onSwitchPart = viewModel::switchBilibiliPart,
                    onRetryMissingLanguage = viewModel::retryMissingLanguage,
                    onCopyAll = viewModel::copyTranscriptText,
                    onSendToAi = viewModel::sendToAi,
                    onShareFileToAi = viewModel::shareFileToAi,
                    onExport = viewModel::exportTranscript,
                    onExportChunked = viewModel::exportChunkedTranscript,
                    onFetchComments = { mode -> viewModel.fetchCommentsForCurrentVideo(mode, forceRefresh = true) },
                    onCopyComments = viewModel::copyCuratedComments,
                    onCopySingleComment = viewModel::copySingleComment,
                    onUpdatePurpose = viewModel::updateViewingPurpose,
                    onRunAnalysis = viewModel::runVideoAnalysis,
                    onCancelAnalysis = viewModel::cancelAnalysis,
                    onAskQuestion = viewModel::askVideoQuestion,
                    onJumpTimestamp = viewModel::jumpToTimestamp,
                    onForwardBundleToAi = viewModel::sendV2BundleToAi,
                    onOpenSettings = { navigateTab(navController, Routes.SETTINGS) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    state = uiState,
                    onRefreshEngineStatus = viewModel::refreshEngineStatus,
                    onWorkModeChange = viewModel::setWorkMode,
                    onDefaultAiTargetChange = viewModel::setDefaultAiTarget,
                    onSelectTemplate = viewModel::selectAnalysisTemplate,
                    onUpdateAutoCleanupPolicy = viewModel::updateAutoCleanupPolicy,
                    onRunAutoCleanupNow = viewModel::runManualAutoCleanupNow,
                    onPreferFileShareChange = viewModel::setPreferFileShareForLongText,
                    onPromptEnabledChange = viewModel::setPromptEnabled,
                    onCustomPromptSave = viewModel::setCustomPrompt,
                    onResetDefaultPrompt = viewModel::resetDefaultPrompt,
                    onPreferredLanguageSave = viewModel::setPreferredLanguage,
                    onEngineChannelChange = viewModel::setEngineChannel,
                    onCheckEngineUpdate = viewModel::checkAndUpdateEngine,
                    onCopyDiagnostic = viewModel::copyDiagnosticReport,
                    onThemeModeChange = viewModel::setThemeMode,
                    onDynamicColorChange = viewModel::setDynamicColor,
                    onSaveHistoryChange = viewModel::setSaveHistory,
                    onClearHistory = viewModel::clearAllHistory,
                    onStartBilibiliWebLogin = viewModel::openBilibiliWebLogin,
                    onStartBilibiliQrLogin = viewModel::startBilibiliQrLogin,
                    onSaveBilibiliCookie = viewModel::saveBilibiliCookie,
                    onClearBilibiliCookie = viewModel::clearBilibiliCookie,
                    onSaveYouTubeCookies = viewModel::saveYouTubeCookies,
                    onClearYouTubeCookies = viewModel::clearYouTubeCookies,
                    onSaveYouTubeDataApiKey = viewModel::saveYouTubeDataApiKey,
                    onTestYouTubeDataApiKey = viewModel::testYouTubeDataApiKey,
                    onClearYouTubeDataApiKey = viewModel::clearYouTubeDataApiKey,
                    onCommentSamplingModeChange = viewModel::setCommentSamplingMode,
                    onAiAnalysisEnabledChange = viewModel::setAiAnalysisEnabled,
                    onSelectLlmPreset = viewModel::selectLlmPreset,
                    onSaveLlmBaseUrl = viewModel::setLlmBaseUrl,
                    onSaveLlmModel = viewModel::setLlmModel,
                    onSaveLlmApiKey = viewModel::saveLlmApiKey,
                    onClearLlmApiKey = viewModel::clearLlmApiKey,
                    onLlmThinkingChange = viewModel::setLlmThinkingEnabled,
                    onDailyLimitChange = viewModel::setLlmDailyRequestLimit,
                    onDefaultAnalysisModeChange = viewModel::setDefaultAnalysisMode,
                    onTestLlmConnection = viewModel::testLlmConnection,
                    onFetchModels = viewModel::fetchAvailableModels,
                    onLaunchOpenRouterOAuth = viewModel::launchOpenRouterOAuth,
                )
            }
        }
    }

    if (uiState.showBilibiliWebLogin) {
        BilibiliWebLoginDialog(
            onCookieCaptured = viewModel::completeBilibiliWebLogin,
            onDismiss = viewModel::dismissBilibiliWebLogin,
        )
    }

    if (uiState.biliQrState.visible) {
        BilibiliQrLoginDialog(
            qrState = uiState.biliQrState,
            onRefresh = viewModel::startBilibiliQrLogin,
            onCopyUrl = viewModel::copyQrLoginUrl,
            onNotify = viewModel::notifyUser,
            onDismiss = viewModel::dismissBilibiliQrLogin,
        )
    }
}

private fun navigateTab(navController: androidx.navigation.NavHostController, route: String) {
    if (route == Routes.HOME) {
        val popped = navController.popBackStack(Routes.HOME, inclusive = false)
        if (!popped) {
            navController.navigate(Routes.HOME) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
        return
    }
    navController.navigate(route) {
        popUpTo(Routes.HOME) {
            inclusive = false
            saveState = false
        }
        launchSingleTop = true
        restoreState = false
    }
}
