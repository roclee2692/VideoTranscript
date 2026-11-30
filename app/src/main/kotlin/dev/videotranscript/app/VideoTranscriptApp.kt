package dev.videotranscript.app

import android.app.Application
import android.content.Context
import dev.videotranscript.app.coordinator.SubtitleCoordinator
import dev.videotranscript.app.data.ai.OpenAiCompatibleLlmClient
import dev.videotranscript.app.data.ai.VideoAnalyzer
import dev.videotranscript.app.data.history.AnalysisRepository
import dev.videotranscript.app.data.history.DurableTranscriptStore
import dev.videotranscript.app.data.history.HistoryDatabase
import dev.videotranscript.app.data.history.HistoryRepository
import dev.videotranscript.app.data.security.SecureCredentialStore
import dev.videotranscript.app.data.settings.SettingsRepository
import dev.videotranscript.app.forward.AIForwarder
import dev.videotranscript.core.link.LinkResolver
import dev.videotranscript.engine.bilibili.BilibiliCommentProvider
import dev.videotranscript.engine.bilibili.BilibiliCookieProvider
import dev.videotranscript.engine.bilibili.BilibiliProvider
import dev.videotranscript.engine.bilibili.BilibiliQrAuthClient
import dev.videotranscript.engine.youtube.EngineManager
import dev.videotranscript.engine.youtube.PythonYtDlpRuntime
import dev.videotranscript.engine.youtube.YouTubeApiKeyProvider
import dev.videotranscript.engine.youtube.YouTubeCommentProvider
import dev.videotranscript.engine.youtube.YouTubeCookiesProvider
import dev.videotranscript.engine.youtube.YouTubeProvider
import java.io.File

class AppContainer(appContext: Context) {
    val settingsRepository = SettingsRepository(appContext)
    val credentialStore = SecureCredentialStore(appContext)
    val durableTranscriptStore = DurableTranscriptStore(appContext)
    private val historyDatabase = HistoryDatabase.create(appContext)
    val historyRepository = HistoryRepository(
        dao = historyDatabase.historyDao(),
        durableStore = durableTranscriptStore,
        analysisDao = historyDatabase.analysisCacheDao(),
        dbFileProvider = { appContext.getDatabasePath("videotranscript_history.db") },
    )
    val analysisRepository = AnalysisRepository(historyDatabase.analysisCacheDao())

    val linkResolver = LinkResolver()

    // Bilibili engine is completely independent of Python / yt-dlp
    val bilibiliProvider: BilibiliProvider by lazy {
        BilibiliProvider(
            cookieProvider = BilibiliCookieProvider { credentialStore.getBilibiliCookie() },
        )
    }
    val bilibiliCommentProvider: BilibiliCommentProvider by lazy {
        BilibiliCommentProvider(
            cookieProvider = BilibiliCookieProvider { credentialStore.getBilibiliCookie() },
        )
    }
    val bilibiliQrAuthClient: BilibiliQrAuthClient by lazy { BilibiliQrAuthClient() }

    // YouTube runtime & engine are lazily initialized so YouTube errors never impact Bilibili
    val pythonRuntime: PythonYtDlpRuntime by lazy { PythonYtDlpRuntime(appContext) }
    val engineManager: EngineManager by lazy { EngineManager(appContext, pythonRuntime) }

    val youtubeProvider: YouTubeProvider by lazy {
        YouTubeProvider(
            commandRunner = pythonRuntime,
            cookiesProvider = YouTubeCookiesProvider { credentialStore.getYouTubeCookies() },
            tempDirProvider = { appContext.cacheDir },
            checkpointRootProvider = { File(appContext.filesDir, "transcript_checkpoints") },
        )
    }
    val youtubeCommentProvider: YouTubeCommentProvider by lazy {
        YouTubeCommentProvider(
            commandRunner = pythonRuntime,
            apiKeyProvider = YouTubeApiKeyProvider { credentialStore.getYouTubeDataApiKey() },
            cookiesProvider = YouTubeCookiesProvider { credentialStore.getYouTubeCookies() },
            tempDirProvider = { appContext.cacheDir },
        )
    }

    val llmClient: OpenAiCompatibleLlmClient by lazy { OpenAiCompatibleLlmClient() }
    val videoAnalyzer: VideoAnalyzer by lazy { VideoAnalyzer(llmClient) }

    val coordinator = SubtitleCoordinator(
        linkResolver = linkResolver,
        bilibiliProviderFactory = { bilibiliProvider },
        youtubeProviderFactory = { youtubeProvider },
        historyRepository = historyRepository,
        durableStore = durableTranscriptStore,
        bilibiliCommentProviderFactory = { bilibiliCommentProvider },
        youtubeCommentProviderFactory = { youtubeCommentProvider },
        analysisRepository = analysisRepository,
    )

    val aiForwarder = AIForwarder(appContext)
}

class VideoTranscriptApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
    }
}
