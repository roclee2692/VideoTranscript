package dev.videotranscript.app.ui.components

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.videotranscript.app.ui.MainUiState
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.AnalysisMode
import dev.videotranscript.core.model.ClickbaitVerdict
import dev.videotranscript.core.model.CommentSamplingMode
import dev.videotranscript.core.model.VideoComment
import dev.videotranscript.core.model.WatchDecision

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CommentsTabPanel(
    state: MainUiState,
    onFetchComments: (CommentSamplingMode) -> Unit,
    onCopyComments: (Boolean) -> Unit,
    onCopySingleComment: (VideoComment) -> Unit,
    modifier: Modifier = Modifier,
) {
    val comments = state.currentVideoContext?.comments
    var showRaw by remember(comments?.fetchedAtMs) { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = comments?.statusNote?.ifBlank { "尚未采集该视频评论区" } ?: "尚未采集该视频评论区",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    if (!comments?.sourceMethod.isNullOrBlank()) {
                        Text(
                            text = "来源：${comments?.sourceMethod}（有限采样，不代表全部评论区）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = !showRaw,
                            onClick = { showRaw = false },
                            label = { Text("精选评论 (${comments?.curatedComments?.size ?: 0})") },
                        )
                        FilterChip(
                            selected = showRaw,
                            onClick = { showRaw = true },
                            label = { Text("原始评论 (${comments?.rawComments?.size ?: 0})") },
                        )
                        CommentSamplingMode.entries.forEach { mode ->
                            AssistChip(
                                onClick = { onFetchComments(mode) },
                                enabled = !state.isFetchingComments,
                                leadingIcon = {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(mode.labelZh) },
                            )
                        }
                        if (comments != null && comments.rawComments.isNotEmpty()) {
                            OutlinedButton(onClick = { onCopyComments(showRaw) }) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制全部评论")
                            }
                        }
                    }

                    if (comments != null && comments.rawComments.isNotEmpty()) {
                        Text(
                            text = "每条评论均可直接点右侧「复制」一键复制，或长按文字自由划词选择。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (state.isFetchingComments) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("正在采集并执行本地规则精选（YouTube 免 Key 模式约需 12–20 秒）…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        val displayList: List<VideoComment> = if (showRaw) {
            comments?.rawComments.orEmpty()
        } else {
            comments?.curatedComments.orEmpty().ifEmpty { comments?.rawComments.orEmpty() }
        }

        if (displayList.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                    Text(
                        text = "暂无评论数据。点击上方「快速 / 标准 / 深度」按钮即可单独采集评论，评论采集失败也不会影响字幕功能。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            itemsIndexed(displayList, key = { idx, c -> "${c.commentId}_${c.parentId}_$idx" }) { _, comment ->
                CommentItemCard(
                    comment = comment,
                    onCopy = { onCopySingleComment(comment) },
                )
            }
        }
    }
}

private fun formatAuthorHandle(author: String): String {
    val clean = author.trim().trimStart('@').trim()
    return if (clean.isBlank()) "@用户" else "@$clean"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommentItemCard(
    comment: VideoComment,
    onCopy: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append(formatAuthorHandle(comment.author))
                        if (comment.parentId.isNotBlank() && comment.parentAuthor.isNotBlank()) {
                            append(" ↩ ").append(formatAuthorHandle(comment.parentAuthor))
                        }
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "👍 ${comment.likes}  💬 ${comment.replyCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = onCopy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("复制", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (comment.curationTags.isNotEmpty() || comment.isPinned) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val tags = (if (comment.isPinned && "作者置顶" !in comment.curationTags) listOf("作者置顶") else emptyList()) +
                        comment.curationTags
                    tags.forEach { tag ->
                        Text(
                            text = "[$tag]",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            SelectionContainer {
                Text(
                    text = comment.text,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAnalysisTabPanel(
    state: MainUiState,
    onUpdatePurpose: (String) -> Unit,
    onRunAnalysis: (AnalysisMode, Boolean) -> Unit,
    onCancelAnalysis: () -> Unit,
    onAskQuestion: (String) -> Unit,
    onJumpTimestamp: (String, String) -> Unit,
    onForwardBundleToAi: (AiTarget) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val report = state.currentAnalysis
    var showFullDetail by remember(report?.cacheKey) { mutableStateOf(false) }
    var questionDraft by remember { mutableStateOf("") }
    val quickPurposes = listOf("技术实操/源码", "验证真伪/避坑", "找商业案例", "了解背景脉络", "单纯放松娱乐")

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Viewing purpose + trigger controls
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "观看目的匹配与 AI 决策",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OutlinedTextField(
                        value = state.viewingPurposeInput,
                        onValueChange = onUpdatePurpose,
                        label = { Text("本次观看目的（留空则默认核验标题是否兑现）") },
                        placeholder = { Text("例如：了解个人开发者可行的 AI 盈利模式") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        quickPurposes.forEach { preset ->
                            FilterChip(
                                selected = state.viewingPurposeInput == preset,
                                onClick = { onUpdatePurpose(if (state.viewingPurposeInput == preset) "" else preset) },
                                label = { Text(preset) },
                            )
                        }
                    }

                    Text(
                        text = "数据范围提示：点击分析后仅向 ${state.settings.llmProviderPreset.displayName}（${state.settings.llmModel}）发送本视频标题、简介、字幕、精选评论与观看目的，绝不上传 B 站/YouTube 登录凭据。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Button(
                            onClick = { onRunAnalysis(AnalysisMode.QUICK, false) },
                            enabled = !state.isAnalyzing,
                        ) {
                            Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("快速分析")
                        }
                        FilledTonalButton(
                            onClick = { onRunAnalysis(AnalysisMode.DEEP, false) },
                            enabled = !state.isAnalyzing,
                        ) {
                            Text("深度分析")
                        }
                        if (report != null) {
                            OutlinedButton(
                                onClick = { onRunAnalysis(report.mode, true) },
                                enabled = !state.isAnalyzing,
                            ) {
                                Text("跳过缓存重跑")
                            }
                        }
                        if (state.isAnalyzing) {
                            OutlinedButton(onClick = onCancelAnalysis) { Text("取消") }
                        }
                    }

                    if (state.isAnalyzing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = state.analysisStage.ifBlank { "AI 分析中…" },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }

                    state.analysisError?.let { err ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                                }
                                TextButton(onClick = onOpenSettings) {
                                    Text("前往设置配置 DeepSeek / 免费 API Key")
                                }
                            }
                        }
                    }

                    // Native AI App 1-tap joint material forward (no API key needed!)
                    HorizontalDivider()
                    Text(
                        text = "或免 API Key 直接把「字幕+精选评论+决策提示词」发给手机已装 AI App：",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val quickApps = remember(state.installedAiTargets) {
                        val installed = state.installedAiTargets
                        if (installed.isNotEmpty()) installed.take(6) else listOf(AiTarget.DOUBAO, AiTarget.DEEPSEEK_APP, AiTarget.CHATGPT, AiTarget.GEMINI)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        quickApps.forEach { target ->
                            AssistChip(
                                onClick = { onForwardBundleToAi(target) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                label = { Text(target.displayName) },
                            )
                        }
                        AssistChip(
                            onClick = { onForwardBundleToAi(AiTarget.CLIPBOARD) },
                            label = { Text("复制完整材料") },
                        )
                    }
                }
            }
        }

        // 2. Top Decision Card (Highest-signal conclusions first!)
        if (report != null) {
            item {
                val decisionContainer = when (report.watchDecision) {
                    WatchDecision.WATCH_FULL -> MaterialTheme.colorScheme.primaryContainer
                    WatchDecision.WATCH_KEY_SEGMENTS, WatchDecision.READ_SUMMARY_ONLY -> MaterialTheme.colorScheme.secondaryContainer
                    WatchDecision.SKIP_MISMATCH -> MaterialTheme.colorScheme.errorContainer
                    WatchDecision.INSUFFICIENT_INFO -> MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val decisionContent = when (report.watchDecision) {
                    WatchDecision.WATCH_FULL -> MaterialTheme.colorScheme.onPrimaryContainer
                    WatchDecision.WATCH_KEY_SEGMENTS, WatchDecision.READ_SUMMARY_ONLY -> MaterialTheme.colorScheme.onSecondaryContainer
                    WatchDecision.SKIP_MISMATCH -> MaterialTheme.colorScheme.onErrorContainer
                    WatchDecision.INSUFFICIENT_INFO -> MaterialTheme.colorScheme.onSurface
                }

                Card(colors = CardDefaults.cardColors(containerColor = decisionContainer)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "AI 建议：${report.watchDecision.labelZh}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = decisionContent,
                            )
                            report.suggestedWatchMinutes?.let { mins ->
                                Text(
                                    text = "建议观看 ~${mins} 分钟",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = decisionContent,
                                )
                            }
                        }

                        if (report.watchDecisionReason.isNotBlank()) {
                            Text(report.watchDecisionReason, style = MaterialTheme.typography.bodyMedium, color = decisionContent)
                        }

                        Text(
                            text = "标题党评估：${report.clickbaitVerdict.labelZh}" +
                                if (report.clickbaitReason.isNotBlank()) " — ${report.clickbaitReason}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = decisionContent,
                        )

                        if (report.purposeMatchSummary.isNotBlank()) {
                            Text(
                                text = "观看目的匹配：${report.purposeMatchSummary}",
                                style = MaterialTheme.typography.bodySmall,
                                color = decisionContent,
                            )
                        }

                        Text(
                            text = "模型：${report.modelUsed} · ${report.mode.labelZh}" +
                                (if (report.fromCache) " · 本地缓存" else "") +
                                (if (report.promptTokens > 0) " · ${report.promptTokens + report.completionTokens} tokens" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = decisionContent.copy(alpha = 0.78f),
                        )
                    }
                }
            }

            // 3. One-line summary & Clickable Key Segments
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("一句话总结", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(report.oneLineSummary.ifBlank { "暂无概括" }, style = MaterialTheme.typography.bodyMedium)

                        if (report.corePoints.isNotEmpty()) {
                            Text("核心观点", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            report.corePoints.forEach { pt ->
                                Text("• $pt", style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        if (report.keySegments.isNotEmpty()) {
                            HorizontalDivider()
                            Text("推荐观看的关键片段（点击跳转）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            report.keySegments.forEach { seg ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onJumpTimestamp(seg.jumpUrl, "${seg.startLabel}–${seg.endLabel}") },
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${seg.startLabel} – ${seg.endLabel}  ${seg.topic}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            if (seg.reason.isNotBlank()) {
                                                Text(
                                                    text = seg.reason + if (!seg.verifiedAgainstTranscript) "（未在字幕中精确定位）" else "",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Expand / Collapse detailed report & comment analysis
                        TextButton(onClick = { showFullDetail = !showFullDetail }) {
                            Icon(
                                imageVector = if (showFullDetail) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (showFullDetail) "收起详细报告与评论区拆解" else "展开详细报告、标题证据与评论区分析")
                        }

                        if (showFullDetail) {
                            HorizontalDivider()
                            if (report.informationGain.isNotBlank()) {
                                Text("实际信息增量：${report.informationGain}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (report.factsAndLogic.isNotBlank()) {
                                Text("论证与事实逻辑：${report.factsAndLogic}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (report.clickbaitEvidence.isNotEmpty()) {
                                Text("标题党核验字幕证据", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                report.clickbaitEvidence.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                            }
                            if (report.visualLimitationNote.isNotBlank()) {
                                Text("画面局限说明：${report.visualLimitationNote}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            }

                            val cs = report.commentSummary
                            if (cs.mainstreamViews.isNotEmpty() ||
                                cs.controversies.isNotEmpty() ||
                                cs.potentialErrors.isNotEmpty() ||
                                cs.knowledgeSupplements.isNotEmpty() ||
                                cs.userExperiences.isNotEmpty() ||
                                cs.featuredCitations.isNotEmpty()
                            ) {
                                HorizontalDivider()
                                Text("评论区核心发现（区分评论者观点与事实）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                if (cs.mainstreamViews.isNotEmpty()) {
                                    Text("主流观点：${cs.mainstreamViews.joinToString("；")}", style = MaterialTheme.typography.bodySmall)
                                }
                                if (cs.controversies.isNotEmpty()) {
                                    Text("主要争议：${cs.controversies.joinToString("；")}", style = MaterialTheme.typography.bodySmall)
                                }
                                if (cs.potentialErrors.isNotEmpty()) {
                                    Text("评论指出的潜在错误：${cs.potentialErrors.joinToString("；")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                                if (cs.knowledgeSupplements.isNotEmpty()) {
                                    Text("观众补充信息：${cs.knowledgeSupplements.joinToString("；")}", style = MaterialTheme.typography.bodySmall)
                                }
                                if (cs.userExperiences.isNotEmpty()) {
                                    Text("实际使用经验：${cs.userExperiences.joinToString("；")}", style = MaterialTheme.typography.bodySmall)
                                }
                                cs.featuredCitations.forEach { cit ->
                                    Text(
                                        text = "引用 ${formatAuthorHandle(cit.author)} (👍${cit.likes})：「${cit.quote}」— ${cit.note}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            if (report.unansweredQuestions.isNotEmpty()) {
                                HorizontalDivider()
                                Text("视频未展开的问题", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                report.unansweredQuestions.take(3).forEach { q ->
                                    Text("• $q", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (report.uncertainties.isNotEmpty()) {
                                HorizontalDivider()
                                Text("事实核查提醒", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                report.uncertainties.take(3).forEach { note ->
                                    Text("• $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Free-form Q&A grounded in subtitle & comments
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("针对本视频自由提问（直接从字幕与评论找答案）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = questionDraft,
                            onValueChange = { questionDraft = it },
                            placeholder = { Text("例如：作者有没有给出真实成本数据？") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                onAskQuestion(questionDraft)
                                questionDraft = ""
                            },
                            enabled = !state.isAnsweringQa && questionDraft.isNotBlank(),
                        ) {
                            Text(if (state.isAnsweringQa) "…" else "提问")
                        }
                    }
                    state.qaTurns.forEach { turn ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("问：${turn.question}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Text(turn.answer, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}
