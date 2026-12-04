package dev.videotranscript.app

import dev.videotranscript.app.data.history.LibraryCollectionEntity
import dev.videotranscript.app.data.history.LibraryTagEntity
import dev.videotranscript.app.data.history.TranscriptHistoryDao
import dev.videotranscript.app.data.history.TranscriptHistoryEntity
import dev.videotranscript.app.data.history.VideoAnalysisCacheDao
import dev.videotranscript.app.data.history.VideoAnalysisCacheEntity
import dev.videotranscript.app.data.history.VideoCollectionCrossRef
import dev.videotranscript.app.data.history.VideoCommentsCacheEntity
import dev.videotranscript.app.data.history.VideoTagCrossRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

open class FakeTranscriptHistoryDao(
    private val backing: LinkedHashMap<String, TranscriptHistoryEntity> = LinkedHashMap(),
) : TranscriptHistoryDao {
    private val historyFlow = MutableStateFlow(backing.values.toList())
    private val collections = LinkedHashMap<String, LibraryCollectionEntity>()
    private val collectionsFlow = MutableStateFlow<List<LibraryCollectionEntity>>(emptyList())
    private val tags = LinkedHashMap<String, LibraryTagEntity>()
    private val tagsFlow = MutableStateFlow<List<LibraryTagEntity>>(emptyList())
    private val colRefs = mutableSetOf<VideoCollectionCrossRef>()
    private val colRefsFlow = MutableStateFlow<List<VideoCollectionCrossRef>>(emptyList())
    private val tagRefs = mutableSetOf<VideoTagCrossRef>()
    private val tagRefsFlow = MutableStateFlow<List<VideoTagCrossRef>>(emptyList())

    private fun emitAll() {
        historyFlow.value = backing.values.toList()
        collectionsFlow.value = collections.values.toList()
        tagsFlow.value = tags.values.toList()
        colRefsFlow.value = colRefs.toList()
        tagRefsFlow.value = tagRefs.toList()
    }

    override fun observeRecent(limit: Int): Flow<List<TranscriptHistoryEntity>> =
        historyFlow.map { it.sortedByDescending { e -> e.updatedAtMs }.take(limit) }

    override suspend fun getAllSnapshot(): List<TranscriptHistoryEntity> =
        backing.values.sortedByDescending { it.updatedAtMs }

    override suspend fun findByTaskId(taskId: String): TranscriptHistoryEntity? = backing[taskId]

    override suspend fun findByTaskIds(taskIds: List<String>): List<TranscriptHistoryEntity> =
        taskIds.mapNotNull { backing[it] }

    override suspend fun findLatestByVideoKey(videoKey: String): TranscriptHistoryEntity? =
        backing.values.filter { it.videoKey == videoKey }.maxByOrNull { it.updatedAtMs }

    override suspend fun countByVideoKey(videoKey: String): Int =
        backing.values.count { it.videoKey == videoKey }

    override suspend fun searchMatchingTaskIds(ftsQuery: String, likeQuery: String): List<String> {
        val q = likeQuery.trim().replace("\\%", "%").replace("\\_", "_").replace("\\\\", "\\")
        val matchedTagIds = tags.values.filter { it.name.contains(q, ignoreCase = true) }.map { it.id }.toSet()
        val taggedTaskIds = tagRefs.filter { it.tagId in matchedTagIds }.map { it.taskId }.toSet()
        return backing.values
            .filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.searchableText.contains(q, ignoreCase = true) ||
                    it.videoId.contains(q, ignoreCase = true) ||
                    it.taskId in taggedTaskIds
            }
            .map { it.taskId }
    }

    override suspend fun upsert(entity: TranscriptHistoryEntity) {
        backing[entity.taskId] = entity
        emitAll()
    }

    override suspend fun updateLastUsedAt(taskId: String, ts: Long) {
        backing[taskId]?.let { backing[taskId] = it.copy(lastUsedAtMs = ts) }
        emitAll()
    }

    override suspend fun updateFavorite(taskId: String, fav: Boolean, status: String) {
        backing[taskId]?.let { backing[taskId] = it.copy(isFavorite = fav, recordStatus = status) }
        emitAll()
    }

    override suspend fun updateWatchLater(taskId: String, wl: Boolean, status: String) {
        backing[taskId]?.let { backing[taskId] = it.copy(isWatchLater = wl, recordStatus = status) }
        emitAll()
    }

    override suspend fun updateLocked(taskId: String, locked: Boolean, status: String) {
        backing[taskId]?.let { backing[taskId] = it.copy(isLocked = locked, recordStatus = status) }
        emitAll()
    }

    override suspend fun updateStatusFlags(taskId: String, status: String, fav: Boolean, wl: Boolean, locked: Boolean) {
        backing[taskId]?.let {
            backing[taskId] = it.copy(recordStatus = status, isFavorite = fav, isWatchLater = wl, isLocked = locked)
        }
        emitAll()
    }

    override suspend fun updateCommentsMetaByVideoKey(videoKey: String, hasComments: Boolean, count: Int) {
        backing.values.filter { it.videoKey == videoKey }.forEach {
            backing[it.taskId] = it.copy(hasComments = hasComments, commentsCount = count)
        }
        emitAll()
    }

    override suspend fun updateAnalysisMetaByVideoKey(videoKey: String, hasAnalysis: Boolean) {
        backing.values.filter { it.videoKey == videoKey }.forEach {
            backing[it.taskId] = it.copy(hasAnalysis = hasAnalysis)
        }
        emitAll()
    }

    override suspend fun deleteByTaskId(taskId: String) {
        backing.remove(taskId)
        emitAll()
    }

    override suspend fun deleteByTaskIds(taskIds: List<String>) {
        taskIds.forEach { backing.remove(it) }
        emitAll()
    }

    override suspend fun clearHistoryRows() {
        backing.clear()
        emitAll()
    }

    override suspend fun clearAllCollectionRefs() {
        colRefs.clear()
        emitAll()
    }

    override suspend fun clearAllTagRefs() {
        tagRefs.clear()
        emitAll()
    }

    override fun observeCollections(): Flow<List<LibraryCollectionEntity>> = collectionsFlow
    override suspend fun getAllCollections(): List<LibraryCollectionEntity> = collections.values.toList()
    override suspend fun upsertCollection(entity: LibraryCollectionEntity) {
        collections[entity.id] = entity
        emitAll()
    }

    override suspend fun clearCollectionRefs(collectionId: String) {
        colRefs.removeAll { it.collectionId == collectionId }
        emitAll()
    }

    override suspend fun deleteCollectionRow(collectionId: String) {
        collections.remove(collectionId)
        emitAll()
    }

    override fun observeCollectionRefs(): Flow<List<VideoCollectionCrossRef>> = colRefsFlow
    override suspend fun getCollectionRefsForTask(taskId: String): List<VideoCollectionCrossRef> =
        colRefs.filter { it.taskId == taskId }

    override suspend fun insertCollectionRefs(refs: List<VideoCollectionCrossRef>) {
        colRefs.addAll(refs)
        emitAll()
    }

    override suspend fun removeFromCollection(taskId: String, collectionId: String) {
        colRefs.removeAll { it.taskId == taskId && it.collectionId == collectionId }
        emitAll()
    }

    override suspend fun clearCollectionRefsForTasks(taskIds: List<String>) {
        val set = taskIds.toSet()
        colRefs.removeAll { it.taskId in set }
        emitAll()
    }

    override fun observeTags(): Flow<List<LibraryTagEntity>> = tagsFlow
    override suspend fun getAllTags(): List<LibraryTagEntity> = tags.values.toList()
    override suspend fun findTagByName(name: String): LibraryTagEntity? =
        tags.values.firstOrNull { it.name.equals(name, ignoreCase = true) }

    override suspend fun insertTag(tag: LibraryTagEntity) {
        if (findTagByName(tag.name) == null) {
            tags[tag.id] = tag
            emitAll()
        }
    }

    override fun observeTagRefs(): Flow<List<VideoTagCrossRef>> = tagRefsFlow
    override suspend fun getTagRefsForTask(taskId: String): List<VideoTagCrossRef> =
        tagRefs.filter { it.taskId == taskId }

    override suspend fun insertTagRefs(refs: List<VideoTagCrossRef>) {
        tagRefs.addAll(refs)
        emitAll()
    }

    override suspend fun removeTagFromTask(taskId: String, tagId: String) {
        tagRefs.removeAll { it.taskId == taskId && it.tagId == tagId }
        emitAll()
    }

    override suspend fun clearTagRefsForTasks(taskIds: List<String>) {
        val set = taskIds.toSet()
        tagRefs.removeAll { it.taskId in set }
        emitAll()
    }
}

class FakeVideoAnalysisCacheDao : VideoAnalysisCacheDao {
    private val comments = LinkedHashMap<String, VideoCommentsCacheEntity>()
    private val analyses = LinkedHashMap<String, VideoAnalysisCacheEntity>()

    override suspend fun findComments(videoKey: String) = comments[videoKey]
    override suspend fun upsertComments(entity: VideoCommentsCacheEntity) { comments[entity.videoKey] = entity }
    override suspend fun deleteCommentsByVideoKey(videoKey: String) { comments.remove(videoKey) }
    override suspend fun findAnalysisByKey(cacheKey: String) = analyses[cacheKey]
    override suspend fun findLatestAnalysisForVideo(videoKey: String) =
        analyses.values.filter { it.videoKey == videoKey }.maxByOrNull { it.updatedAtMs }
    override suspend fun upsertAnalysis(entity: VideoAnalysisCacheEntity) { analyses[entity.cacheKey] = entity }
    override suspend fun deleteAnalysesByVideoKey(videoKey: String) {
        analyses.entries.removeAll { it.value.videoKey == videoKey }
    }
    override suspend fun clearComments() { comments.clear() }
    override suspend fun clearAnalyses() { analyses.clear() }
}
