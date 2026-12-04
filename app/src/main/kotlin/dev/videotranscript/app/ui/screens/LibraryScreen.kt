/*
 * Subtitle Library screen inspired by:
 * - Seal VideoListPage (https://github.com/JunkFood02/Seal, GPL-3.0) for Compose multi-select & batch toolbar UX
 * - YTDLnis HistoryDao (https://github.com/deniscerri/ytdlnis, GPL-3.0) for stable-ID deletion safety
 * - Karakeep (https://github.com/karakeep-app/karakeep, MIT) for relational collections/tags management concepts
 */
package dev.videotranscript.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.videotranscript.app.data.history.HistorySummary
import dev.videotranscript.app.ui.MainUiState
import dev.videotranscript.core.model.AiTarget
import dev.videotranscript.core.model.AnalysisTemplate
import dev.videotranscript.core.model.LibraryCollection
import dev.videotranscript.core.model.LibrarySortOrder
import dev.videotranscript.core.model.MultiVideoMergeOptions
import dev.videotranscript.core.model.RecordStatus
import dev.videotranscript.core.model.VideoPlatform
import dev.videotranscript.core.transcript.ComposedMultiVideoBundle
import dev.videotranscript.core.transcript.SubtitleIntegrityValidator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LibraryStatusFilter(val label: String) {
    ALL("全部"),
    FAVORITE("收藏"),
    WATCH_LATER("待看"),
    PROCESSED("已处理"),
    LOCKED("已锁定"),
    BILIBILI("B站"),
    YOUTUBE("YouTube"),
}

private val PRESET_TAGS = listOf("人工智能", "英语学习", "科研", "金融", "软件开发", "娱乐")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    state: MainUiState,
    onOpenRecord: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSortOrderChange: (LibrarySortOrder) -> Unit,
    onToggleSelectTask: (String) -> Unit,
    onSelectAllVisible: (List<String>) -> Unit,
    onClearSelection: () -> Unit,
    onSwipeDeleteRecord: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleWatchLater: (String) -> Unit,
    onToggleLocked: (String) -> Unit,
    onSetRecordStatus: (String, RecordStatus) -> Unit,
    onBatchDelete: (Set<String>) -> Unit,
    onBatchFavorite: (Set<String>, Boolean) -> Unit,
    onBatchWatchLater: (Set<String>, Boolean) -> Unit,
    onCreateCollection: (String) -> Unit,
    onCreateCollectionAndAssign: (Set<String>, String) -> Unit = { _, name -> onCreateCollection(name) },
    onDeleteCollectionKeepVideos: (String) -> Unit,
    onAddTasksToCollection: (Set<String>, String) -> Unit,
    onAddTagsToTasks: (Set<String>, List<String>) -> Unit,
    onComposeMultiVideo: (List<String>, MultiVideoMergeOptions) -> Unit,
    onClearMultiVideoPreview: () -> Unit,
    onCopyMultiVideoFull: () -> Unit,
    onCopyMultiVideoChunk: (Int) -> Unit,
    onForwardMultiVideoToAi: (AiTarget) -> Unit,
    onExportMultiVideoFile: (Boolean) -> Unit,
    onExportJsonBundle: (Set<String>?) -> Unit,
    onImportJsonBundle: (String) -> Unit,
    onQuickForwardSingle: (String, AiTarget) -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var statusFilter by remember { mutableStateOf(LibraryStatusFilter.ALL) }
    var selectedCollectionId by remember { mutableStateOf<String?>(null) }
    var selectedTagFilter by remember { mutableStateOf<String?>(null) }

    var showCreateCollectionDialog by remember { mutableStateOf(false) }
    var pendingAssignCollectionTaskIds by remember { mutableStateOf<Set<String>?>(null) }
    var pendingAddTagTaskIds by remember { mutableStateOf<Set<String>?>(null) }
    var pendingBatchDeleteIds by remember { mutableStateOf<Set<String>?>(null) }
    var showMultiVideoDialogForIds by remember { mutableStateOf<List<String>?>(null) }
    var showImportJsonDialog by remember { mutableStateOf(false) }
    var pendingDeleteCollection by remember { mutableStateOf<LibraryCollection?>(null) }

    val inSelectionMode = state.selectedTaskIds.isNotEmpty()
    val sortOrder = state.settings.librarySortOrder

    val filteredRecords = remember(
        state.recentHistory,
        state.librarySearchQuery,
        state.librarySearchMatchedIds,
        statusFilter,
        selectedCollectionId,
        selectedTagFilter,
        sortOrder,
    ) {
        val searchTrimmed = state.librarySearchQuery.trim()
        val matched = state.recentHistory.filter { item ->
            val passSearch = if (searchTrimmed.isBlank()) {
                true
            } else {
                val matchedIds = state.librarySearchMatchedIds
                (matchedIds != null && item.taskId in matchedIds) ||
                    item.title.contains(searchTrimmed, ignoreCase = true) ||
                    item.preview.contains(searchTrimmed, ignoreCase = true) ||
                    item.tagNames.any { it.contains(searchTrimmed, ignoreCase = true) }
            }
            val passStatus = when (statusFilter) {
                LibraryStatusFilter.ALL -> true
                LibraryStatusFilter.FAVORITE -> item.isFavorite || item.recordStatus == RecordStatus.FAVORITE
                LibraryStatusFilter.WATCH_LATER -> item.isWatchLater || item.recordStatus == RecordStatus.WATCH_LATER
                LibraryStatusFilter.PROCESSED -> item.recordStatus == RecordStatus.PROCESSED
                LibraryStatusFilter.LOCKED -> item.isLocked || item.recordStatus == RecordStatus.LOCKED
                LibraryStatusFilter.BILIBILI -> item.platform == VideoPlatform.BILIBILI
                LibraryStatusFilter.YOUTUBE -> item.platform == VideoPlatform.YOUTUBE
            }
            val passCol = selectedCollectionId == null || selectedCollectionId in item.collectionIds
            val passTag = selectedTagFilter == null || selectedTagFilter in item.tagNames
            passSearch && passStatus && passCol && passTag
        }
        when (sortOrder) {
            LibrarySortOrder.RECENT_EXTRACTED -> matched.sortedByDescending { it.updatedAtMs }
            LibrarySortOrder.RECENT_USED -> matched.sortedByDescending { it.lastUsedAtMs }
            LibrarySortOrder.TITLE_ASC -> matched.sortedBy { it.title.lowercase() }
            LibrarySortOrder.WORD_COUNT_DESC -> matched.sortedByDescending { it.wordCount }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header or Multi-Select Contextual Bar
        if (inSelectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onClearSelection) {
                                Icon(Icons.Default.Close, contentDescription = "退出多选")
                            }
                            Text(
                                text = "已选 ${state.selectedTaskIds.size} 条",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = {
                                    val visibleIds = filteredRecords.map { it.taskId }
                                    if (state.selectedTaskIds.containsAll(visibleIds) && visibleIds.isNotEmpty()) {
                                        onClearSelection()
                                    } else {
                                        onSelectAllVisible(visibleIds)
                                    }
                                },
                            ) {
                                Text("全选/反选")
                            }
                            Button(
                                onClick = {
                                    showMultiVideoDialogForIds = state.selectedTaskIds.toList()
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("联合处理")
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AssistChip(
                            onClick = { onBatchFavorite(state.selectedTaskIds, true) },
                            label = { Text("批量收藏") },
                        )
                        AssistChip(
                            onClick = { onBatchWatchLater(state.selectedTaskIds, true) },
                            label = { Text("批量待看") },
                        )
                        AssistChip(
                            onClick = { pendingAssignCollectionTaskIds = state.selectedTaskIds },
                            label = { Text("移入分组") },
                        )
                        AssistChip(
                            onClick = { pendingAddTagTaskIds = state.selectedTaskIds },
                            label = { Text("批量加标签") },
                        )
                        AssistChip(
                            onClick = { onExportJsonBundle(state.selectedTaskIds) },
                            label = { Text("导出 JSON") },
                        )
                        AssistChip(
                            onClick = { pendingBatchDeleteIds = state.selectedTaskIds },
                            label = { Text("批量删除 (${state.selectedTaskIds.size})", color = MaterialTheme.colorScheme.error) },
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "字幕资料库 (${state.recentHistory.size})",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "左滑删除 · 右滑收藏 · 长按多选联合分析",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = { onExportJsonBundle(null) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        enabled = state.recentHistory.isNotEmpty(),
                    ) {
                        Text("导出", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { showImportJsonDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("导入", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Full-text Search Bar (Room FTS4 + CJK)
        OutlinedTextField(
            value = state.librarySearchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (state.librarySearchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "清除搜索")
                    }
                }
            },
            placeholder = { Text("全文搜索标题、标签或字幕正文…") },
        )

        // Status / Platform + Sort Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibraryStatusFilter.entries.forEach { f ->
                FilterChip(
                    selected = statusFilter == f,
                    onClick = { statusFilter = f },
                    label = { Text(f.label) },
                )
            }
        }

        // Collections + Sort Chips Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = selectedCollectionId == null,
                onClick = { selectedCollectionId = null },
                label = { Text("全部分组") },
            )
            state.collections.forEach { col ->
                var colMenuExpanded by remember { mutableStateOf(false) }
                Box {
                    FilterChip(
                        selected = selectedCollectionId == col.id,
                        onClick = {
                            selectedCollectionId = if (selectedCollectionId == col.id) null else col.id
                        },
                        label = { Text(col.name) },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "分组操作",
                                modifier = Modifier
                                    .size(16.dp)
                                    .combinedClickable(onClick = { colMenuExpanded = true }),
                            )
                        },
                    )
                    DropdownMenu(
                        expanded = colMenuExpanded,
                        onDismissRequest = { colMenuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("联合处理整组视频") },
                            onClick = {
                                colMenuExpanded = false
                                val ids = state.recentHistory.filter { col.id in it.collectionIds }.map { it.taskId }
                                if (ids.isNotEmpty()) showMultiVideoDialogForIds = ids
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("删除分组（保留视频）", color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                colMenuExpanded = false
                                pendingDeleteCollection = col
                            },
                        )
                    }
                }
            }
            AssistChip(
                onClick = { showCreateCollectionDialog = true },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("新建分组") },
            )
        }

        // Sort + Tag Filter compact row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibrarySortOrder.entries.forEach { ord ->
                FilterChip(
                    selected = sortOrder == ord,
                    onClick = { onSortOrderChange(ord) },
                    label = { Text("排序:${ord.labelZh}", style = MaterialTheme.typography.labelSmall) },
                )
            }
            state.tags.forEach { tag ->
                FilterChip(
                    selected = selectedTagFilter == tag.name,
                    onClick = { selectedTagFilter = if (selectedTagFilter == tag.name) null else tag.name },
                    label = { Text("#${tag.name}", style = MaterialTheme.typography.labelSmall) },
                )
            }
        }

        // Empty State ONLY when DB truly has 0 records (or current filter matches 0)
        if (state.recentHistory.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    Text(
                        text = "资料库暂无字幕记录",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "前往「首页」粘贴或从 B 站 / YouTube 分享任意视频链接，提取后的字幕会自动持久化保存在这里。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onGoHome) { Text("前往首页提取") }
                }
            }
        } else if (filteredRecords.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("当前筛选或搜索条件下没有匹配记录", style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = {
                            onSearchQueryChange("")
                            statusFilter = LibraryStatusFilter.ALL
                            selectedCollectionId = null
                            selectedTagFilter = null
                        },
                    ) { Text("重置筛选条件") }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(
                    items = filteredRecords,
                    key = { it.taskId },
                ) { item ->
                    val isSelected = item.taskId in state.selectedTaskIds
                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            when (value) {
                                SwipeToDismissBoxValue.StartToEnd -> {
                                    onToggleFavorite(item.taskId)
                                    false // snap back cleanly after toggling favorite
                                }
                                SwipeToDismissBoxValue.EndToStart -> {
                                    onSwipeDeleteRecord(item.taskId)
                                    // Let Room removal remove the row cleanly so Undo restores in Settled state instead of stuck red
                                    false
                                }
                                SwipeToDismissBoxValue.Settled -> false
                            }
                        },
                    )

                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromStartToEnd = !inSelectionMode,
                        enableDismissFromEndToStart = !inSelectionMode,
                        backgroundContent = {
                            val dir = dismissState.dismissDirection
                            val bgColor = when (dir) {
                                SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.primaryContainer
                                SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                                else -> Color.Transparent
                            }
                            val align = when (dir) {
                                SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                else -> Alignment.CenterEnd
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(bgColor)
                                    .padding(horizontal = 20.dp),
                                contentAlignment = align,
                            ) {
                                if (dir == SwipeToDismissBoxValue.StartToEnd) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Default.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                        Text(
                                            if (item.isFavorite) "取消收藏" else "重点收藏",
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                } else if (dir == SwipeToDismissBoxValue.EndToStart) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            "左滑删除（可撤销）",
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                                    }
                                }
                            }
                        },
                    ) {
                        LibraryRecordCard(
                            item = item,
                            isSelected = isSelected,
                            inSelectionMode = inSelectionMode,
                            defaultAiTarget = state.settings.defaultAiTarget,
                            onClick = {
                                if (inSelectionMode) {
                                    onToggleSelectTask(item.taskId)
                                } else {
                                    onOpenRecord(item.taskId)
                                }
                            },
                            onLongClick = { onToggleSelectTask(item.taskId) },
                            onToggleFavorite = { onToggleFavorite(item.taskId) },
                            onToggleWatchLater = { onToggleWatchLater(item.taskId) },
                            onToggleLocked = { onToggleLocked(item.taskId) },
                            onMarkProcessed = { onSetRecordStatus(item.taskId, RecordStatus.PROCESSED) },
                            onAssignCollection = { pendingAssignCollectionTaskIds = setOf(item.taskId) },
                            onAddTags = { pendingAddTagTaskIds = setOf(item.taskId) },
                            onForwardToAi = { onQuickForwardSingle(item.taskId, state.settings.defaultAiTarget) },
                            onDelete = { onSwipeDeleteRecord(item.taskId) },
                        )
                    }
                }
            }
        }
    }

    // ── Dialogs ──────────────────────────────────────────────────────────────────

    if (showCreateCollectionDialog) {
        var nameDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateCollectionDialog = false },
            title = { Text("新建分组") },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = { Text("分组名称（如 AI 教程、科研资料）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateCollection(nameDraft)
                        showCreateCollectionDialog = false
                    },
                    enabled = nameDraft.trim().isNotEmpty(),
                ) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateCollectionDialog = false }) { Text("取消") }
            },
        )
    }

    pendingDeleteCollection?.let { col ->
        AlertDialog(
            onDismissRequest = { pendingDeleteCollection = null },
            title = { Text("删除分组「${col.name}」？") },
            text = { Text("仅删除该分组及归属关系，分组内的所有视频字幕记录均会完好保留。") },
            confirmButton = {
                Button(
                    onClick = {
                        if (selectedCollectionId == col.id) selectedCollectionId = null
                        onDeleteCollectionKeepVideos(col.id)
                        pendingDeleteCollection = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("确认删除分组") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteCollection = null }) { Text("取消") }
            },
        )
    }

    pendingAssignCollectionTaskIds?.let { targetIds ->
        var newColName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingAssignCollectionTaskIds = null },
            title = { Text("移入分组（已选 ${targetIds.size} 条）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.collections.isEmpty()) {
                        Text("暂无分组，可直接新建：", style = MaterialTheme.typography.bodySmall)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.collections.forEach { col ->
                                FilledTonalButton(
                                    onClick = {
                                        onAddTasksToCollection(targetIds, col.id)
                                        pendingAssignCollectionTaskIds = null
                                    },
                                ) { Text(col.name) }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newColName,
                        onValueChange = { newColName = it },
                        label = { Text("或新建分组名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newColName.trim().isNotEmpty()) {
                            onCreateCollectionAndAssign(targetIds, newColName)
                        }
                        pendingAssignCollectionTaskIds = null
                    },
                    enabled = newColName.trim().isNotEmpty(),
                ) { Text("新建并移入") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAssignCollectionTaskIds = null }) { Text("关闭") }
            },
        )
    }

    pendingAddTagTaskIds?.let { targetIds ->
        var customTag by remember { mutableStateOf("") }
        var pickedTags by remember { mutableStateOf(setOf<String>()) }
        val allChoices = remember(state.tags) {
            (PRESET_TAGS + state.tags.map { it.name }).distinct()
        }
        AlertDialog(
            onDismissRequest = { pendingAddTagTaskIds = null },
            title = { Text("添加标签（已选 ${targetIds.size} 条）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        allChoices.forEach { t ->
                            FilterChip(
                                selected = t in pickedTags,
                                onClick = {
                                    pickedTags = if (t in pickedTags) pickedTags - t else pickedTags + t
                                },
                                label = { Text("#$t") },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = customTag,
                        onValueChange = { customTag = it },
                        label = { Text("自定义标签（多个可用逗号分隔）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val extras = customTag.split(",", "，", " ").map { it.trim() }.filter { it.isNotEmpty() }
                        val all = (pickedTags + extras).distinct()
                        if (all.isNotEmpty()) onAddTagsToTasks(targetIds, all)
                        pendingAddTagTaskIds = null
                    },
                    enabled = pickedTags.isNotEmpty() || customTag.isNotBlank(),
                ) { Text("保存标签") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAddTagTaskIds = null }) { Text("取消") }
            },
        )
    }

    pendingBatchDeleteIds?.let { ids ->
        val protectedCount = state.recentHistory.count {
            it.taskId in ids && it.isProtected(state.settings.autoCleanupPolicy)
        }
        AlertDialog(
            onDismissRequest = { pendingBatchDeleteIds = null },
            title = { Text("确认批量删除 ${ids.size} 条记录？") },
            text = {
                Text(
                    buildString {
                        append("将永久删除选中的 ${ids.size} 条字幕记录及其关联缓存（按稳定记录 ID 精确删除，不会误删其他记录，也不删除你已导出的外部文件）。")
                        if (protectedCount > 0) {
                            append("\n\n注意：选中项中包含 $protectedCount 条受保护记录（收藏/待看/锁定）。")
                        }
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onBatchDelete(ids)
                        pendingBatchDeleteIds = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("确认删除 (${ids.size})") }
            },
            dismissButton = {
                TextButton(onClick = { pendingBatchDeleteIds = null }) { Text("取消") }
            },
        )
    }

    showMultiVideoDialogForIds?.let { ids ->
        MultiVideoCombineDialog(
            taskIds = ids,
            defaultTemplateId = "multi_video_compare",
            defaultAiTarget = state.settings.defaultAiTarget,
            installedAiTargets = state.installedAiTargets,
            previewBundle = state.multiVideoBundlePreview,
            isComposing = state.isComposingMultiVideo,
            onCompose = { opts -> onComposeMultiVideo(ids, opts) },
            onCopyFull = onCopyMultiVideoFull,
            onCopyChunk = onCopyMultiVideoChunk,
            onForwardToAi = onForwardMultiVideoToAi,
            onExportFile = onExportMultiVideoFile,
            onDismiss = {
                onClearMultiVideoPreview()
                showMultiVideoDialogForIds = null
            },
        )
    }

    if (showImportJsonDialog) {
        var jsonDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportJsonDialog = false },
            title = { Text("导入跨端资料 JSON（Schema v1）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "粘贴由 VideoTranscript 浏览器扩展、Web 版或本机导出的 JSON 文本即可合并导入资料库。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = jsonDraft,
                        onValueChange = { jsonDraft = it },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("{\"schemaVersion\": 1, \"records\": [...]}") },
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onImportJsonBundle(jsonDraft)
                        showImportJsonDialog = false
                    },
                    enabled = jsonDraft.trim().startsWith("{"),
                ) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { showImportJsonDialog = false }) { Text("取消") }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun LibraryRecordCard(
    item: HistorySummary,
    isSelected: Boolean,
    inSelectionMode: Boolean,
    defaultAiTarget: AiTarget,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onToggleLocked: () -> Unit,
    onMarkProcessed: () -> Unit,
    onAssignCollection: () -> Unit,
    onAddTags: () -> Unit,
    onForwardToAi: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val timeLabel = remember(item.updatedAtMs) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(item.updatedAtMs))
    }
    val durationLabel = remember(item.durationMs) {
        if (item.durationMs > 0L) SubtitleIntegrityValidator.formatClock(item.durationMs) else ""
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                if (inSelectionMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onClick() },
                    )
                } else {
                    // Compact platform cover badge with duration overlay (clean, zero heavy image-loader bloat)
                    Box(
                        modifier = Modifier
                            .size(width = 64.dp, height = 46.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (item.platform == VideoPlatform.BILIBILI) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (item.platform == VideoPlatform.BILIBILI) "B站" else "YT",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (item.platform == VideoPlatform.BILIBILI) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                            )
                            if (durationLabel.isNotBlank()) {
                                Text(
                                    text = durationLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.platform == VideoPlatform.BILIBILI) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    },
                                )
                            }
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = item.title.ifBlank { item.videoId } + if (item.pageNumber > 1) " (P${item.pageNumber})" else "",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(item.platform.displayName)
                            append(" · ")
                            append(item.savedLanguagesSummary.ifBlank { item.languageName.ifBlank { "字幕" } })
                            if (item.wordCount > 0) append(" · ${item.wordCount} 字")
                            append(" · $timeLabel")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Visible overflow menu as non-gesture alternative
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "更多操作", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text(if (item.isFavorite) "取消收藏" else "重点收藏") },
                            onClick = { menuExpanded = false; onToggleFavorite() },
                        )
                        DropdownMenuItem(
                            text = { Text(if (item.isWatchLater) "取消待看" else "标记待看") },
                            onClick = { menuExpanded = false; onToggleWatchLater() },
                        )
                        DropdownMenuItem(
                            text = { Text(if (item.isLocked) "取消锁定" else "手动锁定（防自动清理）") },
                            onClick = { menuExpanded = false; onToggleLocked() },
                        )
                        DropdownMenuItem(
                            text = { Text("标记已处理") },
                            onClick = { menuExpanded = false; onMarkProcessed() },
                        )
                        DropdownMenuItem(
                            text = { Text("加入分组") },
                            onClick = { menuExpanded = false; onAssignCollection() },
                        )
                        DropdownMenuItem(
                            text = { Text("添加标签") },
                            onClick = { menuExpanded = false; onAddTags() },
                        )
                        DropdownMenuItem(
                            text = { Text("发送到 ${defaultAiTarget.displayName}") },
                            onClick = { menuExpanded = false; onForwardToAi() },
                        )
                        DropdownMenuItem(
                            text = { Text("删除记录", color = MaterialTheme.colorScheme.error) },
                            onClick = { menuExpanded = false; onDelete() },
                        )
                    }
                }
            }

            // Status / Comments / AI / Tags badges
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (item.isFavorite) {
                    StatusBadge("★ 收藏", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                }
                if (item.isWatchLater) {
                    StatusBadge("待看", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
                if (item.isLocked) {
                    StatusBadge("已锁定", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                }
                if (item.recordStatus == RecordStatus.PROCESSED) {
                    StatusBadge("已处理", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (item.hasComments) {
                    StatusBadge(
                        if (item.commentsCount > 0) "评论 ${item.commentsCount}" else "含评论",
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (item.hasAnalysis) {
                    StatusBadge("AI ✓", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                }
                item.tagNames.take(4).forEach { tag ->
                    StatusBadge("#$tag", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(text: String, bg: Color, fg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(6.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiVideoCombineDialog(
    taskIds: List<String>,
    defaultTemplateId: String,
    defaultAiTarget: AiTarget,
    installedAiTargets: List<AiTarget>,
    previewBundle: ComposedMultiVideoBundle?,
    isComposing: Boolean,
    onCompose: (MultiVideoMergeOptions) -> Unit,
    onCopyFull: () -> Unit,
    onCopyChunk: (Int) -> Unit,
    onForwardToAi: (AiTarget) -> Unit,
    onExportFile: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var includeSubtitles by remember { mutableStateOf(true) }
    var includeComments by remember { mutableStateOf(true) }
    var includeMetadata by remember { mutableStateOf(true) }
    var includeAnalysis by remember { mutableStateOf(false) }
    var includePrompt by remember { mutableStateOf(true) }
    var selectedTemplateId by remember { mutableStateOf(defaultTemplateId) }
    var purpose by remember { mutableStateOf("") }

    LaunchedEffect(
        taskIds,
        includeSubtitles,
        includeComments,
        includeMetadata,
        includeAnalysis,
        includePrompt,
        selectedTemplateId,
        purpose,
    ) {
        onCompose(
            MultiVideoMergeOptions(
                includeSubtitles = includeSubtitles,
                includeCuratedComments = includeComments,
                includeMetadata = includeMetadata,
                includeExistingAnalysis = includeAnalysis,
                includePrompt = includePrompt,
                templateId = selectedTemplateId,
                viewingPurpose = purpose,
            ),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("多视频联合分析材料（已选 ${taskIds.size} 个）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "合并时严格保留每个视频的标题、链接、分 P、字幕与评论来源，绝不静默截断或混淆时间戳。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("选择分析模板", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AnalysisTemplate.BUILT_IN_TEMPLATES.forEach { tpl ->
                        FilterChip(
                            selected = selectedTemplateId == tpl.id,
                            onClick = { selectedTemplateId = tpl.id },
                            label = { Text(tpl.name, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                OutlinedTextField(
                    value = purpose,
                    onValueChange = { purpose = it },
                    label = { Text("联合分析目的（可选，如对比观点/整理笔记）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = includeSubtitles, onClick = { includeSubtitles = !includeSubtitles }, label = { Text("含字幕") })
                    FilterChip(selected = includeComments, onClick = { includeComments = !includeComments }, label = { Text("含精选评论") })
                    FilterChip(selected = includeMetadata, onClick = { includeMetadata = !includeMetadata }, label = { Text("含元数据") })
                    FilterChip(selected = includeAnalysis, onClick = { includeAnalysis = !includeAnalysis }, label = { Text("含已有分析") })
                    FilterChip(selected = includePrompt, onClick = { includePrompt = !includePrompt }, label = { Text("附提示词") })
                }

                HorizontalDivider()

                if (isComposing) {
                    Text("正在合并多视频材料并估算 Token…", style = MaterialTheme.typography.bodySmall)
                } else if (previewBundle != null) {
                    Text(
                        text = "预计字符：${previewBundle.estimate.charCount} 字 · 估算 Token：约 ${previewBundle.estimate.estimatedTokens}（${previewBundle.estimate.noteZh}）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (previewBundle.needsChunkedDelivery) {
                        Text(
                            text = "材料较长，推荐使用下方「导出 MD/TXT 文件」或「分批复制」，避免被剪贴板或目标应用截断。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        val chunks = remember(previewBundle.fullText) {
                            dev.videotranscript.core.transcript.MultiVideoComposer.splitIntoCopyChunks(previewBundle.fullText)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            chunks.indices.forEach { idx ->
                                OutlinedButton(
                                    onClick = { onCopyChunk(idx) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("复制第 ${idx + 1}/${chunks.size} 段") }
                            }
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = onCopyFull) { Text("一键复制完整材料") }
                        FilledTonalButton(onClick = { onForwardToAi(defaultAiTarget) }) {
                            Text("发给 ${defaultAiTarget.displayName}")
                        }
                        OutlinedButton(onClick = { onExportFile(true) }) { Text("导出 MD") }
                        OutlinedButton(onClick = { onExportFile(false) }) { Text("导出 TXT") }
                    }

                    if (installedAiTargets.isNotEmpty()) {
                        Text("直达已安装原生 AI 客户端：", style = MaterialTheme.typography.labelSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            installedAiTargets.forEach { target ->
                                AssistChip(
                                    onClick = { onForwardToAi(target) },
                                    label = { Text(target.displayName) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}
