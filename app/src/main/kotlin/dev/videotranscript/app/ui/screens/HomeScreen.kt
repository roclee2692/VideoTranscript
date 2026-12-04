package dev.videotranscript.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.videotranscript.app.data.history.HistorySummary
import dev.videotranscript.app.ui.ExtractionErrorUi
import dev.videotranscript.app.ui.MainUiState
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.CompletenessStatus
import dev.videotranscript.core.model.DiagnosticInfo
import dev.videotranscript.core.model.ExtractionScope
import dev.videotranscript.core.model.ExtractionStatus
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.VideoPlatform
import dev.videotranscript.core.model.WorkMode

private enum class HistoryFilter(val label: String) {
    ALL("全部"),
    BILIBILI("Bilibili"),
    YOUTUBE("YouTube"),
    PARTIAL("部分成功"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    state: MainUiState,
    onInputChange: (String) -> Unit,
    onViewingPurposeChange: (String) -> Unit,
    onExtractionScopeChange: (ExtractionScope) -> Unit,
    onAutoAnalyzeChange: (Boolean) -> Unit,
    onClearInput: () -> Unit,
    onExtractClick: () -> Unit,
    onPasteAndExtract: () -> Unit,
    onCancelExtraction: () -> Unit,
    onCopyDiagnostic: (DiagnosticInfo) -> Unit,
    onCopyVideoLink: (String) -> Unit,
    onOpenYouTubeFallback: (String, AiTarget) -> Unit,
    onStartBilibiliWebLogin: () -> Unit,
    onStartBilibiliQrLogin: () -> Unit,
    onDismissBiliLoginBanner: () -> Unit,
    onOpenHistory: (String) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeFilter by remember { mutableStateOf(HistoryFilter.ALL) }
    val filteredHistory = remember(state.recentHistory, activeFilter) {
        when (activeFilter) {
            HistoryFilter.ALL -> state.recentHistory
            HistoryFilter.BILIBILI -> state.recentHistory.filter { it.platform == VideoPlatform.BILIBILI }
            HistoryFilter.YOUTUBE -> state.recentHistory.filter { it.platform == VideoPlatform.YOUTUBE }
            HistoryFilter.PARTIAL -> state.recentHistory.filter {
                it.extractionStatus == ExtractionStatus.PARTIAL_SUCCESS ||
                    it.completenessStatus != CompletenessStatus.COMPLETE
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "VideoTranscript",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "直接粘贴完整分享文案或聊天消息即可提取，无需手动删改链接",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssistChip(
                    onClick = onOpenSettings,
                    label = { Text("默认 AI：${state.settings.defaultAiTarget.displayName}") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = onOpenSettings,
                    label = {
                        Text(
                            if (state.settings.workMode == WorkMode.AUTO_FORWARD) {
                                "分享自动转发"
                            } else {
                                "预览模式"
                            },
                        )
                    },
                )
            }
        }

        // Link input card with 1-tap Paste & Extract + dedicated Clear button
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = state.inputUrl,
                        onValueChange = onInputChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("粘贴任意 B 站 / YouTube 分享文案或链接") },
                        placeholder = { Text("支持 [标题-bilibili] https://bili2233.cn/...、b23.tv、youtu.be 等") },
                        maxLines = 4,
                        enabled = !state.isExtracting,
                        trailingIcon = {
                            if (state.inputUrl.isNotEmpty() && !state.isExtracting) {
                                IconButton(onClick = onClearInput) {
                                    Icon(Icons.Default.Close, contentDescription = "清空输入")
                                }
                            }
                        },
                    )

                    // V2: Compact extraction scope + auto-AI toggle + optional viewing purpose
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ExtractionScope.entries.forEach { scope ->
                            FilterChip(
                                selected = state.settings.extractionScope == scope,
                                onClick = { onExtractionScopeChange(scope) },
                                enabled = !state.isExtracting,
                                label = { Text(scope.labelZh) },
                            )
                        }
                        FilterChip(
                            selected = state.settings.autoAnalyzeAfterExtract,
                            onClick = { onAutoAnalyzeChange(!state.settings.autoAnalyzeAfterExtract) },
                            enabled = !state.isExtracting,
                            label = { Text("自动 AI 分析") },
                        )
                    }

                    OutlinedTextField(
                        value = state.viewingPurposeInput,
                        onValueChange = onViewingPurposeChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !state.isExtracting,
                        label = { Text("本次观看目的（可选，留空默认核验标题兑现）") },
                        placeholder = { Text("如：学习 Transformer 实现 / 查证新闻真伪 / 放松娱乐") },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onPasteAndExtract,
                            enabled = !state.isExtracting,
                            modifier = Modifier.weight(1.25f),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("粘贴并提取", maxLines = 1)
                        }

                        Button(
                            onClick = onExtractClick,
                            enabled = !state.isExtracting && state.inputUrl.isNotBlank(),
                            modifier = Modifier.weight(0.95f),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("提取", maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = onClearInput,
                            enabled = !state.isExtracting && state.inputUrl.isNotEmpty(),
                        ) {
                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("清空", maxLines = 1)
                        }
                    }
                }
            }
        }

        // Active extraction status card
        if (state.isExtracting) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                            )
                            Text(
                                text = state.extractionStage.ifBlank { "正在提取字幕…" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        OutlinedButton(onClick = onCancelExtraction) {
                            Text("取消")
                        }
                    }
                }
            }
        }

        // Persistent visible confirmation banner after Bilibili login returns from foreground/background
        state.biliLoginBanner?.let { banner ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = banner,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismissBiliLoginBanner) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "关闭提示",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }
        }

        // Categorized error card + Bilibili 1-tap login / YouTube fallback path
        state.error?.let { err ->
            item {
                ErrorDiagnosticCard(
                    error = err,
                    onCopyDiagnostic = { onCopyDiagnostic(err.diagnostic) },
                    onCopyVideoLink = onCopyVideoLink,
                    onOpenYouTubeFallback = onOpenYouTubeFallback,
                    onStartBilibiliWebLogin = onStartBilibiliWebLogin,
                    onStartBilibiliQrLogin = onStartBilibiliQrLogin,
                )
            }
        }

        // Recent durable history header + quick filter chips
        item {
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.List,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "已永久保存的字幕记录 (${state.recentHistory.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (state.recentHistory.size > 1 || activeFilter != HistoryFilter.ALL) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HistoryFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = activeFilter == filter,
                                onClick = { activeFilter = filter },
                                label = { Text(filter.label) },
                            )
                        }
                    }
                }
            }
        }

        if (filteredHistory.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (state.recentHistory.isEmpty()) {
                                "暂无记录。在 B 站或 YouTube 点击「分享 → VideoTranscript」，提取完成后会立即写入永久存储，重启不丢失。"
                            } else {
                                "当前筛选条件下暂无记录。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.recentHistory.isNotEmpty() && activeFilter != HistoryFilter.ALL) {
                            TextButton(onClick = { activeFilter = HistoryFilter.ALL }) {
                                Text("重置筛选（查看全部）")
                            }
                        }
                    }
                }
            }
        } else {
            items(filteredHistory, key = { it.taskId }) { item ->
                HistoryItemCard(
                    item = item,
                    onClick = { onOpenHistory(item.taskId) },
                    onDelete = { onDeleteHistory(item.taskId) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ErrorDiagnosticCard(
    error: ExtractionErrorUi,
    onCopyDiagnostic: () -> Unit,
    onCopyVideoLink: (String) -> Unit,
    onOpenYouTubeFallback: (String, AiTarget) -> Unit,
    onStartBilibiliWebLogin: () -> Unit,
    onStartBilibiliQrLogin: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = error.errorType.titleZh,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = error.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = error.errorType.guidanceZh,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
            )
            if (error.diagnostic.detail.isNotBlank()) {
                Text(
                    text = "诊断详情：${error.diagnostic.detail}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.78f),
                )
            }

            // Bilibili split-tunneling tip when foreign VPN/proxy triggers timeout or WAF 412
            if (error.platform == VideoPlatform.BILIBILI &&
                (error.errorType == SubtitleErrorType.NETWORK_ERROR ||
                    error.errorType == SubtitleErrorType.PLATFORM_RATE_LIMITED)
            ) {
                Text(
                    text = "分流建议：B 站常屏蔽海外代理节点，请在代理软件中将 bilibili.com、bili2233.cn、b23.tv、passport.bilibili.com 设为国内直连（DIRECT）。",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }

            // Direct single-phone Bilibili login when Bilibili returns need_login_subtitle=true
            if (error.platform == VideoPlatform.BILIBILI && error.errorType == SubtitleErrorType.AUTH_REQUIRED) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(onClick = onStartBilibiliWebLogin) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("账号密码 / 验证码登录 B 站")
                    }
                    FilledTonalButton(onClick = onStartBilibiliQrLogin) {
                        Text("B 站 App / 相册扫码")
                    }
                }
            }

            // V1.1 Section 7: YouTube fallback path (Copy link / Open Gemini / Open NotebookLM)
            if (error.platform == VideoPlatform.YOUTUBE && !error.failedVideoUrl.isNullOrBlank()) {
                val ytUrl = error.failedVideoUrl
                Text(
                    text = "YouTube 替代处理入口（仅复制原链接并打开外部应用，不伪造直接导入）：",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalButton(onClick = { onCopyVideoLink(ytUrl) }) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制视频链接")
                    }
                    FilledTonalButton(onClick = { onOpenYouTubeFallback(ytUrl, AiTarget.GEMINI) }) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("打开 Gemini")
                    }
                    FilledTonalButton(onClick = { onOpenYouTubeFallback(ytUrl, AiTarget.NOTEBOOKLM) }) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("打开 NotebookLM")
                    }
                }
            }

            OutlinedButton(onClick = onCopyDiagnostic) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("复制脱敏诊断信息")
            }
        }
    }
}

@Composable
private fun HistoryItemCard(
    item: HistorySummary,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.title.ifBlank { item.videoId },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusTag = buildString {
                    append(item.platform.displayName)
                    append(" · ")
                    append(item.extractionStatus.labelZh)
                    if ((item.extractionStatus == ExtractionStatus.SUCCESS ||
                            item.extractionStatus == ExtractionStatus.PARTIAL_SUCCESS) &&
                        item.completenessStatus != CompletenessStatus.COMPLETE
                    ) {
                        append("（").append(item.completenessStatus.labelZh).append("）")
                    }
                    if (item.wordCount > 0) {
                        append(" · ").append(item.wordCount).append(" 字/词")
                    }
                }
                Text(
                    text = statusTag,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (item.extractionStatus == ExtractionStatus.PARTIAL_SUCCESS ||
                        item.extractionStatus == ExtractionStatus.FAILED ||
                        item.completenessStatus != CompletenessStatus.COMPLETE
                    ) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
                if (item.savedLanguagesSummary.isNotBlank()) {
                    Text(
                        text = "已存轨道：${item.savedLanguagesSummary}" +
                            if (item.failedLanguagesSummary.isNotBlank()) {
                                " ｜ 待重试：${item.failedLanguagesSummary}"
                            } else {
                                ""
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.preview.isNotBlank()) {
                    Text(
                        text = item.preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "删除记录",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
