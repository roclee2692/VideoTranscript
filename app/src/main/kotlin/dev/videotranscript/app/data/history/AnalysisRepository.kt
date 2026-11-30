package dev.videotranscript.app.data.history

import dev.videotranscript.core.model.CommentCollection
import dev.videotranscript.core.model.VideoAnalysisReport
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Multi-layer cache for comments and AI video decision reports:
 * - Caches raw + curated comments independently per `videoKey`.
 * - Caches AI reports per deterministic `cacheKey` (encoding videoKey, subtitle hash,
 *   comments timestamp, model, prompt version, analysis mode, and viewing purpose)
 *   so repeated queries hit local cache with ZERO API cost.
 */
class AnalysisRepository(
    private val dao: VideoAnalysisCacheDao,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun saveComments(videoKey: String, collection: CommentCollection) {
        dao.upsertComments(
            VideoCommentsCacheEntity(
                videoKey = videoKey,
                serializedCommentsJson = json.encodeToString(collection),
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun loadComments(videoKey: String): CommentCollection? {
        val entity = dao.findComments(videoKey) ?: return null
        return runCatching {
            json.decodeFromString<CommentCollection>(entity.serializedCommentsJson)
        }.getOrNull()
    }

    suspend fun saveReport(report: VideoAnalysisReport) {
        dao.upsertAnalysis(
            VideoAnalysisCacheEntity(
                cacheKey = report.cacheKey,
                videoKey = report.videoKey,
                viewingPurpose = report.viewingPurpose,
                mode = report.mode.id,
                modelUsed = report.modelUsed,
                serializedReportJson = json.encodeToString(report),
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun findReportByCacheKey(cacheKey: String): VideoAnalysisReport? {
        val entity = dao.findAnalysisByKey(cacheKey) ?: return null
        return runCatching {
            json.decodeFromString<VideoAnalysisReport>(entity.serializedReportJson).copy(fromCache = true)
        }.getOrNull()
    }

    suspend fun findLatestReportForVideo(videoKey: String): VideoAnalysisReport? {
        val entity = dao.findLatestAnalysisForVideo(videoKey) ?: return null
        return runCatching {
            json.decodeFromString<VideoAnalysisReport>(entity.serializedReportJson).copy(fromCache = true)
        }.getOrNull()
    }

    suspend fun clearAll() {
        dao.clearComments()
        dao.clearAnalyses()
    }
}
