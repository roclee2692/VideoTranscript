package dev.videotranscript.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.videotranscript.app.forward.AIForwarder
import dev.videotranscript.app.ui.MainUiState
import dev.videotranscript.app.ui.components.AiAnalysisTabPanel
import dev.videotranscript.app.ui.components.CommentsTabPanel
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.AnalysisMode
import dev.videotranscript.core.model.AnalysisTemplate
import dev.videotranscript.core.model.CommentSamplingMode
import dev.videotranscript.core.model.CompletenessStatus
import dev.videotranscript.core.model.ExportFormat
import dev.videotranscript.core.model.VideoComment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TranscriptScreen(
    state: MainUiState,
    onBackToLibrary: () -> Unit,
    onToggleFavoriteCurrent: () -> Unit,
    onToggleWatchLaterCurrent: () -> Unit,
    onToggleLockedCurrent: () -> Unit,
    onSelectTemplate: (String) -> Unit,
    onSwitchLanguage: (String) -> Unit,
    onSwitchPart: (Int) -> Unit,
    onRetryMissingLanguage: (String) -> Unit,
    onCopyAll: () -> Unit,
    onSendToAi: (AiTarget) -> Unit,
    onShareFileToAi: (ExportFormat, AiTarget) -> Unit,
    onExport: (ExportFormat) -> Unit,
    onExportChunked: () -> Unit,
    onFetchComments: (CommentSamplingMode) -> Unit,
    onCopyComments: (Boolean) -> Unit,
    onCopySingleComment: (VideoComment) -> Unit,
    onUpdatePurpose: (String) -> Unit,
    onRunAnalysis: (AnalysisMode, Boolean) -> Unit,
    onCancelAnalysis: () -> Unit,
    onAskQuestion: (String) -> Unit,
    onJumpTimestamp: (String, String) -> Unit,
    onForwardBundleToAi: (AiTarget) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val transcript = state.currentTranscript
    val videoCtx = state.currentVideoContext
    if (transcript == null && videoCtx == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "尚未提取视频内容。请前往「首页」粘贴视频链接，或直接从 B 站 / YouTube 分享视频。",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    var selectedTab by remember(videoCtx?.videoKey, transcript?.taskId) {
        mutableIntStateOf(if (transcript != null) 0 else 1)
    }

    val commentsCount = videoCtx?.comments?.curatedComments?.size
        ?: videoCtx?.comments?.rawComments?.size
        ?: 0
    val tabTitles = listOf(
        "字幕",
        if (commentsCount > 0) "评论 ($commentsCount)" else "评论",
        if (state.currentAnalysis != null) "AI 分析 ✓" else "AI 分析",
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val currentSummary = remember(state.recentHistory, transcript?.taskId) {
            transcript?.taskId?.let { id -> state.recentHistory.firstOrNull { it.taskId == id } }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBackToLibrary) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回资料库")
                }
                Text(
                    text = "返回资料库",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (currentSummary != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleFavoriteCurrent) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = "收藏",
                            tint = if (currentSummary.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onToggleWatchLaterCurrent) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = "待看",
                            tint = if (currentSummary.isWatchLater) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onToggleLockedCurrent) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "锁定",
                            tint = if (currentSummary.isLocked) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Quick analysis template selector for zero-API copy / native AI forwarding
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnalysisTemplate.BUILT_IN_TEMPLATES.filterNot { it.id == "multi_video_compare" }.forEach { tpl ->
                FilterChip(
                    selected = state.activeTemplateId == tpl.id,
                    onClick = { onSelectTemplate(tpl.id) },
                    label = { Text(tpl.name, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }

        PrimaryTabRow(selectedTabIndex = selectedTab) {
            tabTitles.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }

        when (selectedTab) {
            1 -> {
                CommentsTabPanel(
                    state = state,
                    onFetchComments = onFetchComments,
                    onCopyComments = onCopyComments,
                    onCopySingleComment = onCopySingleComment,
                    modifier = Modifier.weight(1f),
                )
                return
            }
            2 -> {
                AiAnalysisTabPanel(
                    state = state,
                    onUpdatePurpose = onUpdatePurpose,
                    onRunAnalysis = onRunAnalysis,
                    onCancelAnalysis = onCancelAnalysis,
                    onAskQuestion = onAskQuestion,
                    onJumpTimestamp = onJumpTimestamp,
                    onForwardBundleToAi = onForwardBundleToAi,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.weight(1f),
                )
                return
            }
        }

        if (transcript == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "当前视频未获取到字幕正文，可切换到「评论」或「AI 分析」标签查看已采集的评论区洞察。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return
        }

    var searchQuery by remember(transcript.taskId, transcript.languageCode) { mutableStateOf("") }
    var showRawMode by remember(transcript.taskId, transcript.languageCode) { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var showAiMenu by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    val activeSourceText = if (showRawMode) transcript.rawSubtitle else transcript.cleanText
    var paragraphs by remember(transcript.taskId, transcript.languageCode, showRawMode) {
        mutableStateOf(emptyList<String>())
    }
    var matchBlockIndices by remember(transcript.taskId, transcript.languageCode, showRawMode) {
        mutableStateOf(emptyList<Int>())
    }
    var matchCount by remember(transcript.taskId, transcript.languageCode, showRawMode) {
        mutableIntStateOf(0)
    }
    var activeMatchCursor by remember(transcript.taskId, transcript.languageCode, showRawMode) {
        mutableIntStateOf(0)
    }

    LaunchedEffect(transcript.taskId, transcript.languageCode, showRawMode) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(activeSourceText) {
        paragraphs = withContext(Dispatchers.Default) {
            splitIntoRenderBlocks(activeSourceText)
        }
    }

    LaunchedEffect(paragraphs, searchQuery) {
        if (searchQuery.isBlank()) {
            matchCount = 0
            matchBlockIndices = emptyList()
            activeMatchCursor = 0
        } else {
            val (total, blocks) = withContext(Dispatchers.Default) {
                var count = 0
                val hitBlocks = mutableListOf<Int>()
                paragraphs.forEachIndexed { blockIdx, block ->
                    var idx = block.indexOf(searchQuery, startIndex = 0, ignoreCase = true)
                    if (idx >= 0) hitBlocks.add(blockIdx)
                    while (idx >= 0) {
                        count++
                        idx = block.indexOf(searchQuery, startIndex = idx + searchQuery.length.coerceAtLeast(1), ignoreCase = true)
                    }
                }
                count to hitBlocks
            }
            matchCount = total
            matchBlockIndices = blocks
            activeMatchCursor = 0
            if (blocks.isNotEmpty()) {
                listState.animateScrollToItem(blocks.first())
            }
        }
    }

    val highlightColor = MaterialTheme.colorScheme.primaryContainer
    val highlightTextColor = MaterialTheme.colorScheme.onPrimaryContainer
    val isLongTranscript = transcript.characterCount > AIForwarder.LONG_TEXT_FILE_THRESHOLD

    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Video metadata, origin, completeness, track switcher & Bilibili multi-part switcher
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = transcript.title.ifBlank { transcript.videoId },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${transcript.platform.displayName} · " +
                        "${transcript.languageName}（${transcript.origin.labelZh}） · " +
                        "${transcript.wordCount} 字/词（${transcript.characterCount} 字符）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "${transcript.integrity.completeness.labelZh}：${transcript.integrity.summaryNote}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (transcript.integrity.completeness == CompletenessStatus.COMPLETE) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )

                // Saved tracks + retry chips + Raw/Clean toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val savedLower = transcript.savedTracks.map { it.languageCode.lowercase() }.toSet()
                    val displayedTracks = buildList {
                        transcript.savedTracks.forEach {
                            add(it.languageCode to "${it.languageName}(${it.origin.labelZh})")
                        }
                        transcript.availableTracks.forEach { avail ->
                            if (avail.languageCode.lowercase() !in savedLower) {
                                add(avail.languageCode to "${avail.languageName}(可切)")
                            }
                        }
                    }
                    displayedTracks.forEach { (code, label) ->
                        FilterChip(
                            selected = code.equals(transcript.languageCode, ignoreCase = true),
                            onClick = { onSwitchLanguage(code) },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                    transcript.failedLanguages.forEach { failed ->
                        AssistChip(
                            onClick = { onRetryMissingLanguage(failed.languageFamily) },
                            enabled = !state.isExtracting,
                            leadingIcon = {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("重试 ${failed.languageFamily.uppercase()}") },
                        )
                    }
                    FilterChip(
                        selected = showRawMode,
                        onClick = { showRawMode = !showRawMode },
                        label = { Text(if (showRawMode) "查看清洗正文" else "查看原始字幕") },
                    )
                }

                // Multi-part Bilibili P1..PN switcher
                if (transcript.availableParts.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "分P：",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        transcript.availableParts.forEach { part ->
                            FilterChip(
                                selected = part.page == transcript.pageNumber,
                                onClick = { onSwitchPart(part.page) },
                                enabled = !state.isExtracting,
                                label = { Text("P${part.page} ${part.title.take(12)}", maxLines = 1) },
                            )
                        }
                    }
                }
            }
        }

        // In-transcript search with Prev/Next jump controls for multi-hour transcripts
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = { Text("在字幕全文中搜索关键词并跳转…") },
            supportingText = if (searchQuery.isNotBlank()) {
                {
                    if (matchBlockIndices.isNotEmpty()) {
                        Text("匹配 $matchCount 处（第 ${activeMatchCursor + 1}/${matchBlockIndices.size} 段）")
                    } else {
                        Text("未找到匹配内容")
                    }
                }
            } else if (isLongTranscript) {
                { Text("超长字幕已启用按需渲染与文件分享保护（避免截断）") }
            } else {
                null
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (matchBlockIndices.size > 1) {
                            IconButton(
                                onClick = {
                                    activeMatchCursor = (activeMatchCursor - 1 + matchBlockIndices.size) % matchBlockIndices.size
                                    coroutineScope.launch {
                                        listState.animateScrollToItem(matchBlockIndices[activeMatchCursor])
                                    }
                                },
                            ) {
                                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上一处")
                            }
                            IconButton(
                                onClick = {
                                    activeMatchCursor = (activeMatchCursor + 1) % matchBlockIndices.size
                                    coroutineScope.launch {
                                        listState.animateScrollToItem(matchBlockIndices[activeMatchCursor])
                                    }
                                },
                            ) {
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下一处")
                            }
                        }
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "清除搜索")
                        }
                    }
                }
            },
        )

        // Virtualized on-demand LazyColumn for 1h / 3h / 5h+ transcripts
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            tonalElevation = 1.dp,
        ) {
            SelectionContainer {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(paragraphs) { _, block ->
                        val rendered = remember(block, searchQuery, highlightColor) {
                            if (searchQuery.isBlank()) {
                                buildAnnotatedString { append(block) }
                            } else {
                                buildAnnotatedString {
                                    append(block)
                                    val step = searchQuery.length.coerceAtLeast(1)
                                    var idx = block.indexOf(searchQuery, startIndex = 0, ignoreCase = true)
                                    while (idx >= 0 && idx < block.length) {
                                        val end = (idx + step).coerceAtMost(block.length)
                                        addStyle(
                                            style = SpanStyle(
                                                background = highlightColor,
                                                color = highlightTextColor,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            start = idx,
                                            end = end,
                                        )
                                        idx = block.indexOf(searchQuery, startIndex = end, ignoreCase = true)
                                    }
                                }
                            }
                        }
                        Text(
                            text = rendered,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }

        // Primary actions: Copy All, Share as File, Export (TXT/MD/SRT/VTT/Raw/Chunked), Send to AI
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = onCopyAll,
                modifier = Modifier.weight(0.95f),
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("复制", maxLines = 1)
            }

            FilledTonalButton(
                onClick = { onShareFileToAi(ExportFormat.MARKDOWN, state.settings.defaultAiTarget) },
                modifier = Modifier.weight(1.05f),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("文件分享", maxLines = 1)
            }

            Box {
                FilledTonalButton(onClick = { showExportMenu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "导出", modifier = Modifier.size(18.dp))
                }
                DropdownMenu(
                    expanded = showExportMenu,
                    onDismissRequest = { showExportMenu = false },
                ) {
                    ExportFormat.entries.forEach { format ->
                        DropdownMenuItem(
                            text = { Text("导出 ${format.label} (.${format.extension})") },
                            onClick = {
                                showExportMenu = false
                                onExport(format)
                            },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("可选：无损分段导出（适配单次字数受限 AI）") },
                        onClick = {
                            showExportMenu = false
                            onExportChunked()
                        },
                    )
                }
            }

            Box(modifier = Modifier.weight(1.25f)) {
                Button(
                    onClick = { onSendToAi(state.settings.defaultAiTarget) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = state.settings.defaultAiTarget.displayName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Box {
                IconButton(onClick = { showAiMenu = true }) {
                    Icon(Icons.Default.Star, contentDescription = "选择其他 AI 目标")
                }
                DropdownMenu(
                    expanded = showAiMenu,
                    onDismissRequest = { showAiMenu = false },
                ) {
                    AiTarget.entries.forEach { target ->
                        DropdownMenuItem(
                            text = { Text("发送到 ${target.displayName}") },
                            onClick = {
                                showAiMenu = false
                                onSendToAi(target)
                            },
                        )
                    }
                }
            }
        }
    }
    }
}

private fun splitIntoRenderBlocks(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    val result = mutableListOf<String>()
    val paras = text.split("\n\n")
    for (p in paras) {
        val trimmed = p.trim()
        if (trimmed.isEmpty()) continue
        if (trimmed.length <= 1_500) {
            result.add(trimmed)
        } else {
            var offset = 0
            while (offset < trimmed.length) {
                val end = minOf(offset + 1_500, trimmed.length)
                result.add(trimmed.substring(offset, end))
                offset = end
            }
        }
    }
    return result
}
