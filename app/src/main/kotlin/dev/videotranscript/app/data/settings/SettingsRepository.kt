package dev.videotranscript.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.AnalysisMode
import dev.videotranscript.core.model.AutoCleanupPolicy
import dev.videotranscript.core.model.CleanupOrderBasis
import dev.videotranscript.core.model.CleanupRuleMode
import dev.videotranscript.core.model.CommentSamplingMode
import dev.videotranscript.core.model.EngineChannel
import dev.videotranscript.core.model.ExtractionScope
import dev.videotranscript.core.model.LibrarySortOrder
import dev.videotranscript.core.model.LlmProviderPreset
import dev.videotranscript.core.model.LlmUsageStats
import dev.videotranscript.core.model.ThemeMode
import dev.videotranscript.core.model.UserSettings
import dev.videotranscript.core.model.WorkMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.LocalDate

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vt_user_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsRepository(private val context: Context) {

    private val safePreferencesFlow: Flow<Preferences> = context.settingsDataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    val settingsFlow: Flow<UserSettings> = safePreferencesFlow.map { prefs ->
        val preset = LlmProviderPreset.fromId(prefs[KEY_LLM_PRESET])
        UserSettings(
            workMode = WorkMode.fromId(prefs[KEY_WORK_MODE]),
            defaultAiTarget = AiTarget.fromId(prefs[KEY_AI_TARGET]),
            promptEnabled = prefs[KEY_PROMPT_ENABLED] ?: true,
            customPrompt = prefs[KEY_CUSTOM_PROMPT] ?: UserSettings.DEFAULT_V2_ANALYSIS_PROMPT,
            preferredLanguage = prefs[KEY_PREFERRED_LANGUAGE] ?: "",
            engineChannel = EngineChannel.fromId(prefs[KEY_ENGINE_CHANNEL]),
            themeMode = ThemeMode.fromId(prefs[KEY_THEME_MODE]),
            dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: true,
            saveHistory = prefs[KEY_SAVE_HISTORY] ?: true,
            preferFileShareForLongText = prefs[KEY_PREFER_FILE_SHARE_LONG] ?: true,
            extractionScope = ExtractionScope.fromId(prefs[KEY_EXTRACTION_SCOPE]),
            autoAnalyzeAfterExtract = prefs[KEY_AUTO_ANALYZE] ?: false,
            commentSamplingMode = CommentSamplingMode.fromId(prefs[KEY_COMMENT_SAMPLING_MODE]),
            defaultViewingPurpose = prefs[KEY_DEFAULT_PURPOSE] ?: "",
            aiAnalysisEnabled = prefs[KEY_AI_ANALYSIS_ENABLED] ?: true,
            llmProviderPreset = preset,
            llmBaseUrl = prefs[KEY_LLM_BASE_URL]?.takeIf { it.isNotBlank() } ?: preset.defaultBaseUrl,
            llmModel = prefs[KEY_LLM_MODEL]?.takeIf { it.isNotBlank() } ?: preset.defaultModel,
            llmThinkingEnabled = prefs[KEY_LLM_THINKING] ?: false,
            llmMaxOutputTokens = prefs[KEY_LLM_MAX_TOKENS] ?: 2048,
            llmDailyRequestLimit = prefs[KEY_LLM_DAILY_LIMIT] ?: 50,
            defaultAnalysisMode = AnalysisMode.fromId(prefs[KEY_DEFAULT_ANALYSIS_MODE]),
            defaultTemplateId = prefs[KEY_DEFAULT_TEMPLATE_ID] ?: "default_comprehensive",
            librarySortOrder = LibrarySortOrder.fromId(prefs[KEY_LIBRARY_SORT_ORDER]),
            autoCleanupPolicy = AutoCleanupPolicy(
                enabled = prefs[KEY_CLEANUP_ENABLED] ?: false,
                mode = CleanupRuleMode.fromId(prefs[KEY_CLEANUP_MODE] ?: CleanupRuleMode.MAX_COUNT.id),
                maxNormalRecords = (prefs[KEY_CLEANUP_MAX_COUNT] ?: 50).coerceIn(1, 5000),
                maxAgeDays = (prefs[KEY_CLEANUP_MAX_DAYS] ?: 30).coerceIn(1, 3650),
                orderBy = CleanupOrderBasis.fromId(prefs[KEY_CLEANUP_ORDER_BY]),
                protectFavorites = prefs[KEY_CLEANUP_PROT_FAV] ?: true,
                protectWatchLater = prefs[KEY_CLEANUP_PROT_WL] ?: true,
                protectLocked = prefs[KEY_CLEANUP_PROT_LOCK] ?: true,
                protectProcessed = prefs[KEY_CLEANUP_PROT_PROC] ?: false,
            ),
        )
    }

    val usageStatsFlow: Flow<LlmUsageStats> = safePreferencesFlow.map { prefs ->
        val today = LocalDate.now().toString()
        val storedDate = prefs[KEY_USAGE_DATE] ?: today
        val sameDay = storedDate == today
        LlmUsageStats(
            todayDateIso = today,
            todayRequests = if (sameDay) (prefs[KEY_USAGE_TODAY_REQ] ?: 0) else 0,
            todayPromptTokens = if (sameDay) (prefs[KEY_USAGE_TODAY_PROMPT_TOK] ?: 0) else 0,
            todayCompletionTokens = if (sameDay) (prefs[KEY_USAGE_TODAY_COMP_TOK] ?: 0) else 0,
            totalRequests = prefs[KEY_USAGE_TOTAL_REQ] ?: 0,
        )
    }

    suspend fun currentSettings(): UserSettings = settingsFlow.first()
    suspend fun currentUsageStats(): LlmUsageStats = usageStatsFlow.first()

    suspend fun recordLlmCall(promptTokens: Int, completionTokens: Int) {
        val today = LocalDate.now().toString()
        context.settingsDataStore.edit { prefs ->
            val storedDate = prefs[KEY_USAGE_DATE]
            val sameDay = storedDate == today
            prefs[KEY_USAGE_DATE] = today
            prefs[KEY_USAGE_TODAY_REQ] = (if (sameDay) (prefs[KEY_USAGE_TODAY_REQ] ?: 0) else 0) + 1
            prefs[KEY_USAGE_TODAY_PROMPT_TOK] =
                (if (sameDay) (prefs[KEY_USAGE_TODAY_PROMPT_TOK] ?: 0) else 0) + promptTokens.coerceAtLeast(0)
            prefs[KEY_USAGE_TODAY_COMP_TOK] =
                (if (sameDay) (prefs[KEY_USAGE_TODAY_COMP_TOK] ?: 0) else 0) + completionTokens.coerceAtLeast(0)
            prefs[KEY_USAGE_TOTAL_REQ] = (prefs[KEY_USAGE_TOTAL_REQ] ?: 0) + 1
        }
    }

    suspend fun setWorkMode(mode: WorkMode) {
        context.settingsDataStore.edit { it[KEY_WORK_MODE] = mode.id }
    }

    suspend fun setDefaultAiTarget(target: AiTarget) {
        context.settingsDataStore.edit { it[KEY_AI_TARGET] = target.id }
    }

    suspend fun setPromptEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_PROMPT_ENABLED] = enabled }
    }

    suspend fun setCustomPrompt(prompt: String) {
        context.settingsDataStore.edit { it[KEY_CUSTOM_PROMPT] = prompt }
    }

    suspend fun resetDefaultPrompt() {
        setCustomPrompt(UserSettings.DEFAULT_V2_ANALYSIS_PROMPT)
    }

    suspend fun setPreferredLanguage(langCode: String) {
        context.settingsDataStore.edit { it[KEY_PREFERRED_LANGUAGE] = langCode.trim() }
    }

    suspend fun setEngineChannel(channel: EngineChannel) {
        context.settingsDataStore.edit { it[KEY_ENGINE_CHANNEL] = channel.id }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[KEY_THEME_MODE] = mode.id }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setSaveHistory(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_SAVE_HISTORY] = enabled }
    }

    suspend fun setPreferFileShareForLongText(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_PREFER_FILE_SHARE_LONG] = enabled }
    }

    suspend fun setExtractionScope(scope: ExtractionScope) {
        context.settingsDataStore.edit { it[KEY_EXTRACTION_SCOPE] = scope.id }
    }

    suspend fun setAutoAnalyzeAfterExtract(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_AUTO_ANALYZE] = enabled }
    }

    suspend fun setCommentSamplingMode(mode: CommentSamplingMode) {
        context.settingsDataStore.edit { it[KEY_COMMENT_SAMPLING_MODE] = mode.id }
    }

    suspend fun setDefaultViewingPurpose(purpose: String) {
        context.settingsDataStore.edit { it[KEY_DEFAULT_PURPOSE] = purpose.trim() }
    }

    suspend fun setAiAnalysisEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_AI_ANALYSIS_ENABLED] = enabled }
    }

    suspend fun selectLlmPreset(preset: LlmProviderPreset) {
        context.settingsDataStore.edit {
            it[KEY_LLM_PRESET] = preset.id
            it[KEY_LLM_BASE_URL] = preset.defaultBaseUrl
            it[KEY_LLM_MODEL] = preset.defaultModel
            if (!preset.supportsThinkingToggle) {
                it[KEY_LLM_THINKING] = false
            }
        }
    }

    suspend fun setLlmBaseUrl(url: String) {
        context.settingsDataStore.edit { it[KEY_LLM_BASE_URL] = url.trim().trimEnd('/') }
    }

    suspend fun setLlmModel(model: String) {
        context.settingsDataStore.edit { it[KEY_LLM_MODEL] = model.trim() }
    }

    suspend fun setLlmThinkingEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_LLM_THINKING] = enabled }
    }

    suspend fun setLlmMaxOutputTokens(tokens: Int) {
        context.settingsDataStore.edit { it[KEY_LLM_MAX_TOKENS] = tokens.coerceIn(512, 8192) }
    }

    suspend fun setLlmDailyRequestLimit(limit: Int) {
        context.settingsDataStore.edit { it[KEY_LLM_DAILY_LIMIT] = limit.coerceIn(1, 1000) }
    }

    suspend fun setDefaultAnalysisMode(mode: AnalysisMode) {
        context.settingsDataStore.edit { it[KEY_DEFAULT_ANALYSIS_MODE] = mode.id }
    }

    suspend fun setDefaultTemplateId(templateId: String) {
        context.settingsDataStore.edit { it[KEY_DEFAULT_TEMPLATE_ID] = templateId }
    }

    suspend fun setLibrarySortOrder(order: LibrarySortOrder) {
        context.settingsDataStore.edit { it[KEY_LIBRARY_SORT_ORDER] = order.id }
    }

    suspend fun setAutoCleanupPolicy(policy: AutoCleanupPolicy) {
        context.settingsDataStore.edit {
            it[KEY_CLEANUP_ENABLED] = policy.enabled
            it[KEY_CLEANUP_MODE] = policy.mode.id
            it[KEY_CLEANUP_MAX_COUNT] = policy.maxNormalRecords.coerceIn(1, 5000)
            it[KEY_CLEANUP_MAX_DAYS] = policy.maxAgeDays.coerceIn(1, 3650)
            it[KEY_CLEANUP_ORDER_BY] = policy.orderBy.id
            it[KEY_CLEANUP_PROT_FAV] = policy.protectFavorites
            it[KEY_CLEANUP_PROT_WL] = policy.protectWatchLater
            it[KEY_CLEANUP_PROT_LOCK] = policy.protectLocked
            it[KEY_CLEANUP_PROT_PROC] = policy.protectProcessed
        }
    }

    companion object {
        private val KEY_WORK_MODE = stringPreferencesKey("work_mode")
        private val KEY_AI_TARGET = stringPreferencesKey("default_ai_target")
        private val KEY_PROMPT_ENABLED = booleanPreferencesKey("prompt_enabled")
        private val KEY_CUSTOM_PROMPT = stringPreferencesKey("custom_prompt")
        private val KEY_PREFERRED_LANGUAGE = stringPreferencesKey("preferred_language")
        private val KEY_ENGINE_CHANNEL = stringPreferencesKey("engine_channel")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val KEY_SAVE_HISTORY = booleanPreferencesKey("save_history")
        private val KEY_PREFER_FILE_SHARE_LONG = booleanPreferencesKey("prefer_file_share_long")

        private val KEY_EXTRACTION_SCOPE = stringPreferencesKey("v2_extraction_scope")
        private val KEY_AUTO_ANALYZE = booleanPreferencesKey("v2_auto_analyze")
        private val KEY_COMMENT_SAMPLING_MODE = stringPreferencesKey("v2_comment_sampling_mode")
        private val KEY_DEFAULT_PURPOSE = stringPreferencesKey("v2_default_purpose")
        private val KEY_AI_ANALYSIS_ENABLED = booleanPreferencesKey("v2_ai_analysis_enabled")
        private val KEY_LLM_PRESET = stringPreferencesKey("v2_llm_preset")
        private val KEY_LLM_BASE_URL = stringPreferencesKey("v2_llm_base_url")
        private val KEY_LLM_MODEL = stringPreferencesKey("v2_llm_model")
        private val KEY_LLM_THINKING = booleanPreferencesKey("v2_llm_thinking")
        private val KEY_LLM_MAX_TOKENS = intPreferencesKey("v2_llm_max_tokens")
        private val KEY_LLM_DAILY_LIMIT = intPreferencesKey("v2_llm_daily_limit")
        private val KEY_DEFAULT_ANALYSIS_MODE = stringPreferencesKey("v2_default_analysis_mode")

        private val KEY_USAGE_DATE = stringPreferencesKey("v2_usage_date")
        private val KEY_USAGE_TODAY_REQ = intPreferencesKey("v2_usage_today_req")
        private val KEY_USAGE_TODAY_PROMPT_TOK = intPreferencesKey("v2_usage_today_prompt_tok")
        private val KEY_USAGE_TODAY_COMP_TOK = intPreferencesKey("v2_usage_today_comp_tok")
        private val KEY_USAGE_TOTAL_REQ = intPreferencesKey("v2_usage_total_req")

        private val KEY_DEFAULT_TEMPLATE_ID = stringPreferencesKey("v3_default_template_id")
        private val KEY_LIBRARY_SORT_ORDER = stringPreferencesKey("v3_library_sort_order")
        private val KEY_CLEANUP_ENABLED = booleanPreferencesKey("v3_cleanup_enabled")
        private val KEY_CLEANUP_MODE = stringPreferencesKey("v3_cleanup_mode")
        private val KEY_CLEANUP_MAX_COUNT = intPreferencesKey("v3_cleanup_max_count")
        private val KEY_CLEANUP_MAX_DAYS = intPreferencesKey("v3_cleanup_max_days")
        private val KEY_CLEANUP_ORDER_BY = stringPreferencesKey("v3_cleanup_order_by")
        private val KEY_CLEANUP_PROT_FAV = booleanPreferencesKey("v3_cleanup_prot_fav")
        private val KEY_CLEANUP_PROT_WL = booleanPreferencesKey("v3_cleanup_prot_wl")
        private val KEY_CLEANUP_PROT_LOCK = booleanPreferencesKey("v3_cleanup_prot_lock")
        private val KEY_CLEANUP_PROT_PROC = booleanPreferencesKey("v3_cleanup_prot_proc")
    }
}
