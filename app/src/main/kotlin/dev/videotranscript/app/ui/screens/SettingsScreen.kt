package dev.videotranscript.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.videotranscript.app.BuildConfig
import dev.videotranscript.app.ui.MainUiState
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.AnalysisMode
import dev.videotranscript.core.model.AnalysisTemplate
import dev.videotranscript.core.model.AutoCleanupPolicy
import dev.videotranscript.core.model.CleanupOrderBasis
import dev.videotranscript.core.model.CleanupRuleMode
import dev.videotranscript.core.model.CommentSamplingMode
import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.EngineChannel
import dev.videotranscript.core.model.LlmProviderPreset
import dev.videotranscript.core.model.ThemeMode
import dev.videotranscript.core.model.WorkMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: MainUiState,
    onRefreshEngineStatus: () -> Unit,
    onWorkModeChange: (WorkMode) -> Unit,
    onDefaultAiTargetChange: (AiTarget) -> Unit,
    onSelectTemplate: (String) -> Unit,
    onUpdateAutoCleanupPolicy: (AutoCleanupPolicy) -> Unit,
    onRunAutoCleanupNow: () -> Unit,
    onPreferFileShareChange: (Boolean) -> Unit,
    onPromptEnabledChange: (Boolean) -> Unit,
    onCustomPromptSave: (String) -> Unit,
    onResetDefaultPrompt: () -> Unit,
    onPreferredLanguageSave: (String) -> Unit,
    onEngineChannelChange: (EngineChannel) -> Unit,
    onCheckEngineUpdate: () -> Unit,
    onCopyDiagnostic: (DiagnosticInfo) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onSaveHistoryChange: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onStartBilibiliWebLogin: () -> Unit,
    onStartBilibiliQrLogin: () -> Unit,
    onSaveBilibiliCookie: (String) -> Unit,
    onClearBilibiliCookie: () -> Unit,
    onSaveYouTubeCookies: (String) -> Unit,
    onClearYouTubeCookies: () -> Unit,
    onSaveYouTubeDataApiKey: (String) -> Unit,
    onTestYouTubeDataApiKey: () -> Unit,
    onClearYouTubeDataApiKey: () -> Unit,
    onCommentSamplingModeChange: (CommentSamplingMode) -> Unit,
    onAiAnalysisEnabledChange: (Boolean) -> Unit,
    onSelectLlmPreset: (LlmProviderPreset) -> Unit,
    onSaveLlmBaseUrl: (String) -> Unit,
    onSaveLlmModel: (String) -> Unit,
    onSaveLlmApiKey: (String) -> Unit,
    onClearLlmApiKey: () -> Unit,
    onLlmThinkingChange: (Boolean) -> Unit,
    onDailyLimitChange: (Int) -> Unit,
    onDefaultAnalysisModeChange: (AnalysisMode) -> Unit,
    onTestLlmConnection: () -> Unit,
    onFetchModels: (Boolean) -> Unit,
    onLaunchOpenRouterOAuth: (android.content.Context) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val settings = state.settings
    var promptDraft by remember(settings.customPrompt) { mutableStateOf(settings.customPrompt) }
    var langDraft by remember(settings.preferredLanguage) { mutableStateOf(settings.preferredLanguage) }
    var llmBaseUrlDraft by remember(settings.llmBaseUrl) { mutableStateOf(settings.llmBaseUrl) }
    var llmModelDraft by remember(settings.llmModel) { mutableStateOf(settings.llmModel) }
    var dailyLimitDraft by remember(settings.llmDailyRequestLimit) { mutableStateOf(settings.llmDailyRequestLimit.toString()) }
    var showBiliCookieDialog by remember { mutableStateOf(false) }
    var showYtCookieDialog by remember { mutableStateOf(false) }
    var showYtDataKeyDialog by remember { mutableStateOf(false) }
    var showYtDataKeyGuideDialog by remember { mutableStateOf(false) }
    var showLlmKeyDialog by remember { mutableStateOf(false) }
    var showLlmGuideDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { onRefreshEngineStatus() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
        }

        // 1. Auto-forward mode, default AI target (incl. NotebookLM) & long-text file share
        item {
            SettingsCard(title = "分享与 AI 转发") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自动转发模式", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "从视频应用分享链接后，自动提取清洗并调用默认 AI 应用（不支持直接接收时自动复制并打开应用）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.workMode == WorkMode.AUTO_FORWARD,
                        onCheckedChange = { checked ->
                            onWorkModeChange(if (checked) WorkMode.AUTO_FORWARD else WorkMode.PREVIEW)
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("超长字幕优先以文件分享（推荐）", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "超过 6 万字符时自动以完整 Markdown/TXT 文件分享，避免剪贴板或 Intent 截断",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.preferFileShareForLongText,
                        onCheckedChange = onPreferFileShareChange,
                    )
                }

                Text("默认目标 AI（国内 + 海外原生客户端）", style = MaterialTheme.typography.titleSmall)
                if (state.installedAiTargets.isNotEmpty()) {
                    Text(
                        text = "本机已检测到原生 AI 客户端：${state.installedAiTargets.joinToString(" / ") { it.displayName }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AiTarget.entries.forEach { target ->
                        FilterChip(
                            selected = settings.defaultAiTarget == target,
                            onClick = { onDefaultAiTargetChange(target) },
                            label = { Text(target.displayName) },
                        )
                    }
                }

                Text("内置分析模板（免 API Key · 自动拼接提示词并复制/跳转）", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AnalysisTemplate.BUILT_IN_TEMPLATES.forEach { tpl ->
                        FilterChip(
                            selected = settings.defaultTemplateId == tpl.id,
                            onClick = { onSelectTemplate(tpl.id) },
                            label = { Text(tpl.name) },
                        )
                    }
                }
            }
        }

        // 1.2 Auto-Cleanup & Storage Management (LRU, Default OFF, Protected Records Excluded from Cap)
        item {
            val policy = settings.autoCleanupPolicy
            val stats = state.storageStats
            var customMaxCount by remember(policy.maxNormalRecords) { mutableStateOf(policy.maxNormalRecords.toString()) }
            var customMaxDays by remember(policy.maxAgeDays) { mutableStateOf(policy.maxAgeDays.toString()) }
            val mbText = remember(stats.storageBytes) {
                String.format(java.util.Locale.US, "%.2f MB", stats.storageBytes / (1024.0 * 1024.0))
            }

            SettingsCard(title = "自动清理与存储管理（LRU · 默认关闭）") {
                Text(
                    text = "当前存储：约 $mbText · 共 ${stats.totalRecords} 条（普通 ${stats.normalRecords} 条 / 受保护 ${stats.protectedRecords} 条 / 预计可清理 ${stats.estimatedCleanableRecords} 条）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "规则说明：受保护记录（重点收藏、待看、手动锁定及进行中任务）不计入普通记录数量上限，绝不会被自动清理；已导出到外部目录的文件也不会被删除。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("启用自动清理（默认关闭）", style = MaterialTheme.typography.titleSmall)
                    Switch(
                        checked = policy.enabled,
                        onCheckedChange = { onUpdateAutoCleanupPolicy(policy.copy(enabled = it)) },
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CleanupRuleMode.entries.forEach { mode ->
                        FilterChip(
                            selected = policy.mode == mode,
                            onClick = { onUpdateAutoCleanupPolicy(policy.copy(mode = mode)) },
                            label = { Text(mode.labelZh) },
                        )
                    }
                }

                if (policy.mode == CleanupRuleMode.MAX_COUNT) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(50, 100, 200).forEach { preset ->
                            FilterChip(
                                selected = policy.maxNormalRecords == preset,
                                onClick = { onUpdateAutoCleanupPolicy(policy.copy(maxNormalRecords = preset)) },
                                label = { Text("最多 $preset 条") },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = customMaxCount,
                            onValueChange = { customMaxCount = it.filter(Char::isDigit) },
                            label = { Text("自定义普通记录上限") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                customMaxCount.toIntOrNull()?.let { n ->
                                    val clamped = n.coerceIn(1, 5000)
                                    customMaxCount = clamped.toString()
                                    onUpdateAutoCleanupPolicy(policy.copy(maxNormalRecords = clamped))
                                }
                            },
                            enabled = customMaxCount.toIntOrNull() != null && customMaxCount.toIntOrNull() != policy.maxNormalRecords,
                        ) { Text("保存") }
                    }
                } else if (policy.mode == CleanupRuleMode.MAX_AGE_DAYS) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(30, 60, 90).forEach { days ->
                            FilterChip(
                                selected = policy.maxAgeDays == days,
                                onClick = { onUpdateAutoCleanupPolicy(policy.copy(maxAgeDays = days)) },
                                label = { Text("$days 天") },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = customMaxDays,
                            onValueChange = { customMaxDays = it.filter(Char::isDigit) },
                            label = { Text("自定义保留天数") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                customMaxDays.toIntOrNull()?.let { d ->
                                    val clamped = d.coerceIn(1, 3650)
                                    customMaxDays = clamped.toString()
                                    onUpdateAutoCleanupPolicy(policy.copy(maxAgeDays = clamped))
                                }
                            },
                            enabled = customMaxDays.toIntOrNull() != null && customMaxDays.toIntOrNull() != policy.maxAgeDays,
                        ) { Text("保存") }
                    }
                }

                Text("清理排序依据", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CleanupOrderBasis.entries.forEach { basis ->
                        FilterChip(
                            selected = policy.orderBy == basis,
                            onClick = { onUpdateAutoCleanupPolicy(policy.copy(orderBy = basis)) },
                            label = { Text(basis.labelZh) },
                        )
                    }
                }

                Text("受保护记录状态（不参与自动清理）", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = policy.protectFavorites,
                        onClick = { onUpdateAutoCleanupPolicy(policy.copy(protectFavorites = !policy.protectFavorites)) },
                        label = { Text("重点收藏") },
                    )
                    FilterChip(
                        selected = policy.protectWatchLater,
                        onClick = { onUpdateAutoCleanupPolicy(policy.copy(protectWatchLater = !policy.protectWatchLater)) },
                        label = { Text("待看") },
                    )
                    FilterChip(
                        selected = policy.protectLocked,
                        onClick = { onUpdateAutoCleanupPolicy(policy.copy(protectLocked = !policy.protectLocked)) },
                        label = { Text("手动锁定") },
                    )
                    FilterChip(
                        selected = policy.protectProcessed,
                        onClick = { onUpdateAutoCleanupPolicy(policy.copy(protectProcessed = !policy.protectProcessed)) },
                        label = { Text("已处理") },
                    )
                }

                OutlinedButton(
                    onClick = onRunAutoCleanupNow,
                    enabled = policy.enabled && policy.mode != CleanupRuleMode.NEVER,
                ) {
                    Text("立即按规则执行一次清理")
                }
            }
        }

        // 1.5 Optional In-App AI API Configuration (Completely optional; default workflow uses Copy + Native AI App)
        item {
            SettingsCard(title = "可选：应用内 API 直连（高级选项 · DeepSeek / OpenAI 兼容）") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用应用内 AI 观看决策分析", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "关闭或未配置 API Key 时，字幕提取、评论采集与原生 AI App 转发均不受影响",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.aiAnalysisEnabled,
                        onCheckedChange = onAiAnalysisEnabledChange,
                    )
                }

                Text("模型服务商预设", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LlmProviderPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = settings.llmProviderPreset == preset,
                            onClick = { onSelectLlmPreset(preset) },
                            label = { Text(preset.displayName) },
                        )
                    }
                }
                Text(
                    text = settings.llmProviderPreset.noteZh,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = llmBaseUrlDraft,
                        onValueChange = { llmBaseUrlDraft = it },
                        label = { Text("API Base URL") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { onSaveLlmBaseUrl(llmBaseUrlDraft) },
                        enabled = llmBaseUrlDraft.trim() != settings.llmBaseUrl,
                    ) { Text("保存") }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = llmModelDraft,
                        onValueChange = { llmModelDraft = it },
                        label = { Text("模型名称（如 deepseek-flash / openrouter/free）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { onSaveLlmModel(llmModelDraft) },
                        enabled = llmModelDraft.trim() != settings.llmModel,
                    ) { Text("保存") }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(onClick = { showLlmKeyDialog = true }) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (state.hasActiveLlmKey) "更新 API Key（已加密）" else "填写 API Key")
                    }
                    if (state.hasActiveLlmKey) {
                        TextButton(onClick = onClearLlmApiKey) { Text("清除 Key") }
                    }
                    if (settings.llmProviderPreset == LlmProviderPreset.OPENROUTER) {
                        FilledTonalButton(onClick = { onLaunchOpenRouterOAuth(context) }) {
                            Text("OpenRouter 官方 OAuth 一键登录")
                        }
                    }
                    OutlinedButton(onClick = onTestLlmConnection) { Text("测试连接") }
                    OutlinedButton(
                        onClick = { onFetchModels(false) },
                        enabled = !state.isFetchingModels,
                    ) { Text(if (state.isFetchingModels) "拉取中…" else "拉取模型列表") }
                    OutlinedButton(
                        onClick = { onFetchModels(true) },
                        enabled = !state.isFetchingModels,
                    ) { Text("仅看免费模型") }
                    TextButton(onClick = { showLlmGuideDialog = true }) {
                        Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("如何配置？")
                    }
                }

                if (state.availableModels.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.availableModels.take(16).forEach { modelId ->
                            FilterChip(
                                selected = settings.llmModel == modelId,
                                onClick = {
                                    llmModelDraft = modelId
                                    onSaveLlmModel(modelId)
                                },
                                label = { Text(modelId) },
                            )
                        }
                    }
                }

                state.llmTestMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (settings.llmProviderPreset.supportsThinkingToggle) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("深度分析开启思考模式", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "快速分析默认关闭思考模式以降低耗时和费用",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.llmThinkingEnabled,
                            onCheckedChange = onLlmThinkingChange,
                        )
                    }
                }

                Text("默认分析模式与评论采样", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalysisMode.entries.forEach { m ->
                        FilterChip(
                            selected = settings.defaultAnalysisMode == m,
                            onClick = { onDefaultAnalysisModeChange(m) },
                            label = { Text(m.labelZh) },
                        )
                    }
                    CommentSamplingMode.entries.forEach { sm ->
                        FilterChip(
                            selected = settings.commentSamplingMode == sm,
                            onClick = { onCommentSamplingModeChange(sm) },
                            label = { Text("评论:${sm.labelZh}") },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = dailyLimitDraft,
                        onValueChange = { dailyLimitDraft = it.filter { ch -> ch.isDigit() } },
                        label = { Text("每日调用次数预算上限") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            dailyLimitDraft.toIntOrNull()?.let { lim ->
                                val clamped = lim.coerceIn(1, 1000)
                                dailyLimitDraft = clamped.toString()
                                onDailyLimitChange(clamped)
                            }
                        },
                        enabled = dailyLimitDraft.toIntOrNull() != null &&
                            dailyLimitDraft.toIntOrNull() != settings.llmDailyRequestLimit,
                    ) { Text("保存") }
                }

                Text(
                    text = "今日调用统计：${state.usageStats.todayRequests}/${settings.llmDailyRequestLimit} 次 · " +
                        "Token：${state.usageStats.todayPromptTokens + state.usageStats.todayCompletionTokens}（累计 ${state.usageStats.totalRequests} 次）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 2. Prompt management
        item {
            SettingsCard(title = "提示词管理") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("发送时附加提示词", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "关闭后仅发送清洗后的原始视频文稿（含标题与链接）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.promptEnabled,
                        onCheckedChange = onPromptEnabledChange,
                    )
                }

                OutlinedTextField(
                    value = promptDraft,
                    onValueChange = { promptDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("默认提示词") },
                    minLines = 2,
                    maxLines = 5,
                    enabled = settings.promptEnabled,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onCustomPromptSave(promptDraft) },
                        enabled = settings.promptEnabled && promptDraft != settings.customPrompt,
                    ) {
                        Text("保存提示词")
                    }
                    OutlinedButton(onClick = onResetDefaultPrompt) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("恢复默认")
                    }
                }
            }
        }

        // 3. Subtitle language preference
        item {
            SettingsCard(title = "字幕语言偏好") {
                Text(
                    text = "YouTube 默认仅精准抓取中文（zh）与英文（en）各 1 条最佳轨道（人工 → 原语言自动 → 自动翻译），不触发多轨 429 限流；B 站默认优先原始人工字幕。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = langDraft,
                        onValueChange = { langDraft = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("可选优先语言代码（留空默认中/英优先）") },
                        placeholder = { Text("如 zh / en / ja") },
                    )
                    Button(
                        onClick = { onPreferredLanguageSave(langDraft) },
                        enabled = langDraft.trim() != settings.preferredLanguage,
                    ) {
                        Text("保存")
                    }
                }
            }
        }

        // 4. Engine independent update
        item {
            SettingsCard(title = "解析引擎管理（yt-dlp 独立更新）") {
                Text(
                    text = "当前版本：${state.engineStatus.currentVersion}（内置基准：${state.engineStatus.bundledVersion}）",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "B 站采用独立原生 WBI 接口，不受 YouTube 引擎状态影响；YouTube 引擎更新过程严格校验官方来源与 SHA-256，失败自动回滚保留旧版。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EngineChannel.entries.forEach { channel ->
                        FilterChip(
                            selected = settings.engineChannel == channel,
                            onClick = { onEngineChannelChange(channel) },
                            label = { Text(channel.labelZh) },
                        )
                    }
                }

                Button(
                    onClick = onCheckEngineUpdate,
                    enabled = !state.isUpdatingEngine,
                ) {
                    if (state.isUpdatingEngine) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.isUpdatingEngine) "正在检查并校验…" else "检查并更新引擎")
                }

                state.engineUpdateMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                state.engineUpdateDiagnostic?.let { diag ->
                    OutlinedButton(onClick = { onCopyDiagnostic(diag) }) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("复制引擎更新脱敏诊断")
                    }
                }
            }
        }

        // 5. Optional platform cookies (Android Keystore encrypted) + Bilibili Official QR Login
        item {
            SettingsCard(title = "可选平台授权（Android Keystore 加密）") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "所有凭据仅保存在本机并使用 Android Keystore AES-256-GCM 加密。用于 B 站提示需登录读取 CC/AI 字幕或 YouTube 账号校验场景，不绕过付费或 DRM。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val biliStatusText = when {
                    !state.hasBilibiliCookie -> "未登录"
                    state.biliAccountName.isNotBlank() -> "已登录：${state.biliAccountName}"
                    else -> "已加密配置"
                }
                Text(
                    text = "Bilibili 授权：$biliStatusText",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(onClick = onStartBilibiliWebLogin) {
                        Text("账号密码 / 验证码登录")
                    }
                    FilledTonalButton(onClick = onStartBilibiliQrLogin) {
                        Text("B 站 App / 相册扫码")
                    }
                    OutlinedButton(onClick = { showBiliCookieDialog = true }) {
                        Text("手动填 Cookie")
                    }
                    if (state.hasBilibiliCookie) {
                        TextButton(onClick = onClearBilibiliCookie) { Text("退出并清除") }
                    }
                }
                Text(
                    text = "网络分流提示：若手机开启了全局海外代理/VPN，B 站登录与短链可能超时或被风控，建议在代理规则中将 bilibili.com、bili2233.cn、b23.tv、passport.bilibili.com 设为国内直连（DIRECT）。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "YouTube Cookies：${if (state.hasYouTubeCookies) "已加密配置" else "未配置"}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { showYtCookieDialog = true }) {
                            Text(if (state.hasYouTubeCookies) "更新" else "配置")
                        }
                        if (state.hasYouTubeCookies) {
                            TextButton(onClick = onClearYouTubeCookies) { Text("清除") }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "YouTube Data API v3 Key（评论可选）：${if (state.hasYouTubeDataApiKey) "已加密配置" else "未配置"}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "不配也能通过本地 yt-dlp 免登录抓取评论；如果代理节点常遇风控或想 1 秒极速加载评论，可免费申请官方 API Key（每天 10,000 次免费配额）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Button(onClick = { showYtDataKeyDialog = true }) {
                            Text(if (state.hasYouTubeDataApiKey) "更新 Key" else "配置 Key")
                        }
                        OutlinedButton(
                            onClick = onTestYouTubeDataApiKey,
                            enabled = state.hasYouTubeDataApiKey && !state.isTestingYouTubeKey,
                        ) {
                            if (state.isTestingYouTubeKey) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("测试中…")
                            } else {
                                Text("测试连接")
                            }
                        }
                        FilledTonalButton(onClick = { showYtDataKeyGuideDialog = true }) {
                            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("如何配置教程")
                        }
                        if (state.hasYouTubeDataApiKey) {
                            TextButton(onClick = onClearYouTubeDataApiKey) { Text("清除") }
                        }
                    }
                    state.youtubeKeyTestMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = when (state.youtubeKeyTestSuccess) {
                                true -> MaterialTheme.colorScheme.primary
                                false -> MaterialTheme.colorScheme.error
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        // 6. Theme & AMOLED
        item {
            SettingsCard(title = "外观主题") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.labelZh) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("动态配色（Android 12+）", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.dynamicColor,
                        onCheckedChange = onDynamicColorChange,
                    )
                }
            }
        }

        // 7. History & Privacy
        item {
            SettingsCard(title = "历史记录与隐私") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("持久化保存字幕与历史记录到本机", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.saveHistory,
                        onCheckedChange = onSaveHistoryChange,
                    )
                }
                OutlinedButton(onClick = onClearHistory) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("清空全部本地历史与字幕文件")
                }
            }
        }

        // 8. About, Share, Open-Source Contribution & Sponsorship
        item {
            val repoUrl = "https://github.com/roclee2692/VideoTranscript"
            val releasesUrl = "https://github.com/roclee2692/VideoTranscript/releases/latest"
            val developerUrl = "https://github.com/roclee2692"
            val contributeUrl = "https://github.com/roclee2692/VideoTranscript/blob/main/CONTRIBUTING.md"
            val sponsorUrl = "https://github.com/sponsors/roclee2692"
            val shareText = "推荐一款免费开源（GPL-3.0）、本地优先、无广告的 B站/YouTube 字幕资料库与 AI 观看决策助手 VideoTranscript：\n" +
                "项目主页：$repoUrl\n" +
                "最新发行版下载：$releasesUrl"

            fun openExternalUrl(url: String) {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.onFailure {
                    Toast.makeText(context, "未找到可打开链接的浏览器：$url", Toast.LENGTH_SHORT).show()
                }
            }

            SettingsCard(title = "关于、分享与开源共建") {
                Text(
                    text = "VideoTranscript v${BuildConfig.VERSION_NAME} · GPL-3.0 开源软件",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "开发者：Raelon Veritas Lee (@roclee2692)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "永久免费、开源、本地优先、无广告、无付费墙。欢迎通过 Star、提交 Issue 或 Pull Request 参与开源共建；如果它帮你省下了不少时间，也欢迎自愿捐赠支持项目持续维护。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "分享与下载地址：$repoUrl",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "VideoTranscript — 开源视频字幕资料库与 AI 观看助手")
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(sendIntent, "分享 VideoTranscript"))
                            }
                        },
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("分享应用")
                    }
                    FilledTonalButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("VideoTranscript Share", shareText))
                            Toast.makeText(context, "已复制分享文案与下载链接", Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        Text("复制分享链接")
                    }
                    OutlinedButton(onClick = { openExternalUrl(releasesUrl) }) {
                        Text("发行版下载")
                    }
                    OutlinedButton(onClick = { openExternalUrl(contributeUrl) }) {
                        Text("参与开源贡献 (PR)")
                    }
                    OutlinedButton(onClick = { openExternalUrl(developerUrl) }) {
                        Text("开发者主页")
                    }
                    FilledTonalButton(onClick = { openExternalUrl(sponsorUrl) }) {
                        Icon(Icons.Default.Favorite, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("捐赠支持 (Sponsors)")
                    }
                }
            }
        }
    }

    if (showBiliCookieDialog) {
        CredentialInputDialog(
            title = "配置 Bilibili Cookie（可选）",
            hint = "粘贴 SESSDATA=...（可包含完整 Cookie 请求头），将使用 Android Keystore 加密存储在本地。",
            onDismiss = { showBiliCookieDialog = false },
            onConfirm = {
                onSaveBilibiliCookie(it)
                showBiliCookieDialog = false
            },
        )
    }

    if (showYtCookieDialog) {
        CredentialInputDialog(
            title = "配置 YouTube Netscape Cookies（可选）",
            hint = "粘贴 Netscape 格式 cookies.txt 内容，仅用于遭遇风控或需登录字幕时传递给本地 yt-dlp。",
            onDismiss = { showYtCookieDialog = false },
            onConfirm = {
                onSaveYouTubeCookies(it)
                showYtCookieDialog = false
            },
        )
    }

    if (showYtDataKeyDialog) {
        CredentialInputDialog(
            title = "配置 YouTube Data API v3 Key（可选）",
            hint = "用于通过官方 YouTube Data API v3 稳定抓取热门/最新评论；未配置时自动降级使用本地 yt-dlp 采样。",
            onDismiss = { showYtDataKeyDialog = false },
            onConfirm = {
                onSaveYouTubeDataApiKey(it)
                showYtDataKeyDialog = false
            },
        )
    }

    if (showYtDataKeyGuideDialog) {
        YouTubeApiKeyGuideDialog(
            onOpenConsole = {
                runCatching {
                    val intent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://console.cloud.google.com/apis/library/youtube.googleapis.com"),
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    context.startActivity(intent)
                }
            },
            onGoConfigure = {
                showYtDataKeyGuideDialog = false
                showYtDataKeyDialog = true
            },
            onDismiss = { showYtDataKeyGuideDialog = false },
        )
    }

    if (showLlmGuideDialog) {
        LlmSetupGuideDialog(
            onOpenUrl = { url ->
                runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
            },
            onDismiss = { showLlmGuideDialog = false },
        )
    }

    if (showLlmKeyDialog) {
        CredentialInputDialog(
            title = "配置 ${settings.llmProviderPreset.displayName} API Key",
            hint = "Key 将使用 Android Keystore AES-256-GCM 加密保存在本机，绝不写入日志或随 B 站/YouTube 凭据发送。",
            onDismiss = { showLlmKeyDialog = false },
            onConfirm = {
                onSaveLlmApiKey(it)
                showLlmKeyDialog = false
            },
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}

@Composable
private fun CredentialInputDialog(
    title: String,
    hint: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(hint, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(draft) },
                enabled = draft.isNotBlank(),
            ) {
                Text("加密保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun YouTubeApiKeyGuideDialog(
    onOpenConsole: () -> Unit,
    onGoConfigure: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("YouTube Data API v3 Key 配置教程") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "先说结论：不配置也能用！App 默认通过内置 yt-dlp 免登录抓评论。只有当你当前节点常触发人机验证，或想 1 秒极速拉评论时，才推荐免费申请一个官方 Key（每天 10,000 次免费配额，个人完全够用）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("免费申请 4 步曲（无需绑卡）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "1. 点击下方「打开 Google Cloud」并用 Google 账号登录，新建或选中任意项目。\n" +
                        "2. 在打开的 YouTube Data API v3 页面点击蓝色「启用 (Enable)」按钮。\n" +
                        "3. 打开左侧「凭据 (Credentials)」→ 顶部「创建凭据」→ 选择「API 密钥」，复制生成的 AIza... 密钥。\n" +
                        "4. （安全建议）点开这把密钥 →「API 限制」选「限制密钥」并仅勾选 YouTube Data API v3 → 保存。「应用限制」请保持为「无」（不要限制 IP/应用签名）。\n" +
                        "5. 回到本 App 点「配置 Key」粘贴保存，会自动测试连接，看到绿色成功提示即生效。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "补充说明：该 Key 仅用于 YouTube 评论区；若 YouTube 字幕提取提示人机验证，请切换干净的代理节点，或在上方可选配置 YouTube Cookies。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(onClick = onOpenConsole) { Text("打开 Google Cloud") }
                Button(onClick = onGoConfigure) { Text("去填 Key") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        },
    )
}

@Composable
private fun LlmSetupGuideDialog(
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI 分析引擎配置指引（优先免费 / 低成本）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "不配 API Key 也能正常使用：你可以在提取字幕与评论后，直接点「转发到原生 AI App」把材料发给手机里已装的豆包、DeepSeek、千问、ChatGPT 或 Gemini（无需任何 API 费用）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("推荐的 3 种应用内一键分析方案", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "• 方案 A · OpenRouter（完全免费，最省事）：\n" +
                        "  上方选中「OpenRouter (免费)」→ 点「OpenRouter 官方 OAuth 一键登录」，浏览器点授权后自动回填 Key 并使用 openrouter/free。\n\n" +
                        "• 方案 B · DeepSeek（国内直连、极低成本）：\n" +
                        "  前往 platform.deepseek.com 创建 API Key → 回到本页选「DeepSeek」点「填写 API Key」→ 默认 deepseek-flash 即可。\n\n" +
                        "• 方案 C · 硅基流动 / Google AI Studio / Ollama：\n" +
                        "  选中对应预设填入 API Key，点「仅看免费模型」挑选免费模型，最后点「测试连接」确认通过即可。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(onClick = { onOpenUrl("https://platform.deepseek.com/api_keys") }) {
                    Text("DeepSeek 控制台")
                }
                Button(onClick = onDismiss) { Text("知道了") }
            }
        },
        dismissButton = {
            TextButton(onClick = { onOpenUrl("https://openrouter.ai/") }) { Text("OpenRouter") }
        },
    )
}
