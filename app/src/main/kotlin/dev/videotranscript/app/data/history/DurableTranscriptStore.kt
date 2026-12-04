package dev.videotranscript.app.data.history

import android.content.Context
import dev.videotranscript.core.model.SavedTrackTranscript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Durable on-device file storage under `context.filesDir/transcripts/<taskId>/` (never cacheDir).
 * Guarantees that raw and cleaned subtitles are written atomically and verified readable + non-empty
 * before a task can be marked succeeded, and never silently vanish on restart or sibling failure.
 */
class DurableTranscriptStore(
    private val rootDir: File,
) {
    constructor(context: Context) : this(File(context.filesDir, "transcripts"))

    suspend fun persistAndVerifyTrack(
        taskId: String,
        track: SavedTrackTranscript,
    ): SavedTrackTranscript = withContext(Dispatchers.IO) {
        val safeTaskId = sanitizeSegment(taskId)
        val safeLang = sanitizeSegment(track.languageCode.ifBlank { "default" })
        val taskDir = resolveSafeTaskDir(safeTaskId).apply { mkdirs() }

        val rawFile = File(taskDir, "raw_${safeLang}.${track.rawFormat.extension}")
        val cleanFile = File(taskDir, "clean_${safeLang}.txt")

        writeAtomic(rawFile, track.rawSubtitle)
        writeAtomic(cleanFile, track.cleanText)

        // Verification gate: file must exist, be readable, and contain non-empty content
        if (!rawFile.exists() || !rawFile.canRead() || rawFile.length() <= 0L) {
            throw IOException("Verification failed: raw subtitle file unreadable or empty at ${rawFile.name}")
        }
        if (!cleanFile.exists() || !cleanFile.canRead() || cleanFile.length() <= 0L) {
            throw IOException("Verification failed: clean subtitle file unreadable or empty at ${cleanFile.name}")
        }
        val readBack = cleanFile.readText(Charsets.UTF_8)
        if (readBack.isBlank()) {
            throw IOException("Verification failed: clean subtitle content blank after write")
        }

        track.copy(
            rawFilePath = rawFile.absolutePath,
            cleanFilePath = cleanFile.absolutePath,
        )
    }

    suspend fun verifyTrackFilesExist(track: SavedTrackTranscript): Boolean = withContext(Dispatchers.IO) {
        val rawOk = track.rawFilePath.isNotBlank() && File(track.rawFilePath).let { it.exists() && it.length() > 0L }
        val cleanOk = track.cleanFilePath.isNotBlank() && File(track.cleanFilePath).let { it.exists() && it.length() > 0L }
        rawOk && cleanOk
    }

    suspend fun deleteTaskFiles(taskId: String) = withContext(Dispatchers.IO) {
        val safeTaskId = sanitizeSegment(taskId)
        val taskDir = resolveSafeTaskDir(safeTaskId)
        if (taskDir.exists()) taskDir.deleteRecursively()
    }

    suspend fun clearAllFiles() = withContext(Dispatchers.IO) {
        if (rootDir.exists()) rootDir.deleteRecursively()
    }

    suspend fun computeStorageBytes(): Long = withContext(Dispatchers.IO) {
        if (!rootDir.exists()) return@withContext 0L
        rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun resolveSafeTaskDir(safeTaskId: String): File {
        rootDir.mkdirs()
        val canonicalRoot = rootDir.canonicalFile
        val candidate = File(canonicalRoot, safeTaskId)
        val canonicalCandidate = candidate.canonicalFile
        if (canonicalCandidate.parentFile != canonicalRoot) {
            throw SecurityException("Blocked path traversal outside transcript store: $safeTaskId")
        }
        return canonicalCandidate
    }

    private fun writeAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    internal fun sanitizeSegment(raw: String): String {
        val cleaned = raw
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .take(80)
        return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") "item" else cleaned
    }
}
