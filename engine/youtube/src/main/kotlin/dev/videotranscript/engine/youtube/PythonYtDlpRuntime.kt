/*
 * Adapted from YTDLnis RuntimeManager.kt (https://github.com/deniscerri/ytdlnis),
 * licensed under the GNU General Public License v3.0.
 */
package dev.videotranscript.engine.youtube

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.Collections
import java.util.UUID
import java.util.concurrent.TimeUnit

data class YtDlpCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

interface YtDlpCommandRunner {
    suspend fun currentVersion(): String
    suspend fun run(args: List<String>, timeoutMs: Long = 35_000L): YtDlpCommandResult
}

interface YtDlpRuntimePort : YtDlpCommandRunner {
    fun installedVersionSync(): String
    fun isCustomUpdatedSync(): Boolean
    fun lastUpdatedMsSync(): Long
    suspend fun atomicReplaceYtDlp(stagedBinary: File, newVersionTag: String): String
}

/**
 * Manages the bundled Python 3.14 runtime (from ytdlnis_packages.python) and the independently
 * updatable yt-dlp zipapp binary on Android with process-tree cancellation and atomic swaps.
 */
class PythonYtDlpRuntime(
    private val appContext: Context,
) : YtDlpRuntimePort {

    private val baseDir = File(appContext.noBackupFilesDir, BASE_DIR_NAME)
    private val pythonDir = File(baseDir, "python")
    private val ytdlpDir = File(baseDir, "yt-dlp")
    val ytdlpFile = File(ytdlpDir, "yt-dlp")
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val initLock = Any()
    private val updateLock = Any()
    private val processLock = Any()
    private val activeProcesses = HashMap<String, Process>()
    private val cancelledProcessIds = HashSet<String>()

    @Volatile
    private var initialized = false

    fun ensureInitialized() {
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            baseDir.mkdirs()
            extractBundledPythonIfNeeded()
            extractBundledYtDlpIfNeeded()
            initialized = true
        }
    }

    private fun extractBundledPythonIfNeeded() {
        val bundledZip = File(appContext.applicationInfo.nativeLibraryDir, "libpython.zip.so")
        if (!bundledZip.exists()) {
            throw IllegalStateException("Bundled Python runtime (libpython.zip.so) missing from nativeLibraryDir")
        }
        val expectedStamp = "${bundledZip.length()}_${bundledZip.lastModified()}"
        val savedStamp = prefs.getString(KEY_PYTHON_STAMP, "")
        if (!pythonDir.exists() || savedStamp != expectedStamp) {
            pythonDir.deleteRecursively()
            pythonDir.mkdirs()
            ZipExtractor.unzipPreservingSymlinks(bundledZip, pythonDir)
            prefs.edit().putString(KEY_PYTHON_STAMP, expectedStamp).apply()
        }
    }

    private fun extractBundledYtDlpIfNeeded() {
        ytdlpDir.mkdirs()
        val savedBundled = prefs.getString(KEY_BUNDLED_YTDLP_VERSION, "").orEmpty()
        val needsRefresh = !ytdlpFile.exists() ||
            ytdlpFile.length() == 0L ||
            (!isCustomUpdatedSync() && savedBundled != BUNDLED_YTDLP_VERSION)
        if (needsRefresh) {
            val tmpFile = File(ytdlpDir, "yt-dlp.bundled.tmp")
            appContext.resources.openRawResource(R.raw.ytdlp).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (!tmpFile.renameTo(ytdlpFile)) {
                tmpFile.copyTo(ytdlpFile, overwrite = true)
                tmpFile.delete()
            }
            prefs.edit()
                .putString(KEY_YTDLP_VERSION, BUNDLED_YTDLP_VERSION)
                .putString(KEY_BUNDLED_YTDLP_VERSION, BUNDLED_YTDLP_VERSION)
                .putBoolean(KEY_IS_CUSTOM_UPDATED, false)
                .apply()
        }
    }

    override fun installedVersionSync(): String {
        val saved = prefs.getString(KEY_YTDLP_VERSION, "").orEmpty()
        return saved.ifBlank { BUNDLED_YTDLP_VERSION }
    }

    override fun isCustomUpdatedSync(): Boolean = prefs.getBoolean(KEY_IS_CUSTOM_UPDATED, false)

    override fun lastUpdatedMsSync(): Long = prefs.getLong(KEY_LAST_UPDATED_MS, 0L)

    override suspend fun currentVersion(): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        installedVersionSync()
    }

    override suspend fun run(args: List<String>, timeoutMs: Long): YtDlpCommandResult =
        withTimeout(timeoutMs) {
            withContext(Dispatchers.IO) {
                ensureInitialized()
                executeWithBinary(ytdlpFile, args)
            }
        }

    /**
     * Smoke-tests [stagedBinary] with a bounded timeout FIRST without disturbing the live binary,
     * then atomically swaps it into place via same-directory `renameTo`, rolling back cleanly on failure.
     */
    override suspend fun atomicReplaceYtDlp(stagedBinary: File, newVersionTag: String): String =
        withContext(Dispatchers.IO) {
            ensureInitialized()
            val probe = withTimeout(15_000L) {
                executeWithBinary(stagedBinary, listOf("--version"))
            }
            if (probe.exitCode != 0 || probe.stdout.isBlank()) {
                throw IllegalStateException("Smoke test failed: exit=${probe.exitCode} err=${probe.stderr}")
            }
            val reportedVersion = probe.stdout.trim().lines().firstOrNull()?.trim()
                ?.takeIf { it.isNotBlank() } ?: newVersionTag

            synchronized(updateLock) {
                val backupFile = File(ytdlpDir, "yt-dlp.bak")
                val candidateFile = File(ytdlpDir, "yt-dlp.new")
                if (backupFile.exists()) backupFile.delete()
                if (candidateFile.exists()) candidateFile.delete()

                val hadPrevious = ytdlpFile.exists()
                if (hadPrevious) {
                    ytdlpFile.copyTo(backupFile, overwrite = true)
                }

                try {
                    stagedBinary.copyTo(candidateFile, overwrite = true)
                    if (!candidateFile.renameTo(ytdlpFile)) {
                        candidateFile.copyTo(ytdlpFile, overwrite = true)
                        candidateFile.delete()
                    }
                    if (backupFile.exists()) backupFile.delete()
                    prefs.edit()
                        .putString(KEY_YTDLP_VERSION, reportedVersion)
                        .putBoolean(KEY_IS_CUSTOM_UPDATED, true)
                        .putLong(KEY_LAST_UPDATED_MS, System.currentTimeMillis())
                        .apply()
                    reportedVersion
                } catch (e: Throwable) {
                    candidateFile.delete()
                    // Roll back cleanly to preserved previous version
                    if (hadPrevious && backupFile.exists()) {
                        if (!backupFile.renameTo(ytdlpFile)) {
                            runCatching { backupFile.copyTo(ytdlpFile, overwrite = true) }
                            backupFile.delete()
                        }
                    } else {
                        extractBundledYtDlpIfNeeded()
                    }
                    throw e
                }
            }
        }

    private suspend fun executeWithBinary(binaryFile: File, args: List<String>): YtDlpCommandResult =
        coroutineScope {
            val processId = UUID.randomUUID().toString()
            val deferred = async(Dispatchers.IO) {
                executeWithBinaryBlocking(binaryFile, args, processId)
            }
            try {
                deferred.await()
            } catch (ce: CancellationException) {
                killProcessById(processId)
                throw ce
            } finally {
                synchronized(processLock) {
                    cancelledProcessIds.remove(processId)
                }
            }
        }

    private fun executeWithBinaryBlocking(
        binaryFile: File,
        args: List<String>,
        processId: String? = null,
    ): YtDlpCommandResult {
        val pythonExe = File(appContext.applicationInfo.nativeLibraryDir, "libpython.so")
        if (!pythonExe.exists()) {
            throw IllegalStateException("Bundled python executable not found at ${pythonExe.absolutePath}")
        }

        val command = mutableListOf(pythonExe.absolutePath, binaryFile.absolutePath, "--no-cache-dir")
        command.addAll(args)

        val pb = ProcessBuilder(command)
        val env = pb.environment()
        val usrDir = File(pythonDir, "usr")
        val libDir = File(usrDir, "lib")
        val certFile = File(usrDir, "etc/tls/cert.pem")

        env["PYTHONHOME"] = usrDir.absolutePath
        env["HOME"] = appContext.cacheDir.absolutePath
        env["TMPDIR"] = appContext.cacheDir.absolutePath
        env["LD_LIBRARY_PATH"] = listOf(
            libDir.absolutePath,
            appContext.applicationInfo.nativeLibraryDir,
        ).joinToString(":")
        if (certFile.exists()) {
            env["SSL_CERT_FILE"] = certFile.absolutePath
        }
        env["PYTHONUTF8"] = "1"
        env["LC_ALL"] = "C.UTF-8"

        val process = pb.start()
        if (processId != null) {
            val alreadyCancelled = synchronized(processLock) {
                if (cancelledProcessIds.contains(processId)) {
                    true
                } else {
                    activeProcesses[processId] = process
                    false
                }
            }
            if (alreadyCancelled) {
                destroyProcessTree(process)
                throw CancellationException("yt-dlp process cancelled before start")
            }
        }

        val stdoutBuf = StringBuilder()
        val stderrBuf = StringBuilder()
        val outThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                    reader.lineSequence().forEach { line -> stdoutBuf.append(line).append('\n') }
                }
            }
        }.apply { isDaemon = true }
        val errThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use { reader ->
                    reader.lineSequence().forEach { line -> stderrBuf.append(line).append('\n') }
                }
            }
        }.apply { isDaemon = true }
        outThread.start()
        errThread.start()

        return try {
            val exitCode = process.waitFor()
            outThread.join(3_000)
            errThread.join(3_000)
            YtDlpCommandResult(
                exitCode = exitCode,
                stdout = stdoutBuf.toString(),
                stderr = stderrBuf.toString(),
            )
        } catch (ie: InterruptedException) {
            destroyProcessTree(process)
            Thread.currentThread().interrupt()
            throw CancellationException("yt-dlp process interrupted", ie)
        } finally {
            if (processId != null) {
                synchronized(processLock) {
                    activeProcesses.remove(processId)
                }
            }
        }
    }

    private fun killProcessById(processId: String) {
        val proc = synchronized(processLock) {
            cancelledProcessIds.add(processId)
            activeProcesses.remove(processId)
        }
        proc?.let { destroyProcessTree(it) }
    }

    private fun destroyProcessTree(process: Process) {
        val pid = runCatching {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            field.getInt(process)
        }.getOrNull()
        if (pid != null) {
            findDescendantPids(pid).forEach { childPid ->
                runCatching { android.os.Process.killProcess(childPid) }
            }
        }
        process.destroy()
        runCatching {
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
            }
        }
    }

    private fun findDescendantPids(rootPid: Int): List<Int> {
        val childrenByParent = mutableMapOf<Int, MutableList<Int>>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
            val ppid = stat.substringAfterLast(')').trim().split(' ').getOrNull(1)?.toIntOrNull() ?: return@forEach
            childrenByParent.getOrPut(ppid) { mutableListOf() }.add(pid)
        }
        val result = mutableListOf<Int>()
        val queue = ArrayDeque(listOf(rootPid))
        while (queue.isNotEmpty()) {
            childrenByParent[queue.removeFirst()]?.forEach { child ->
                result.add(child)
                queue.add(child)
            }
        }
        return result
    }

    companion object {
        const val BUNDLED_YTDLP_VERSION = "2026.11.23"
        private const val BASE_DIR_NAME = "videotranscript_engine"
        private const val PREFS_NAME = "vt_engine_state"
        private const val KEY_PYTHON_STAMP = "python_stamp"
        private const val KEY_YTDLP_VERSION = "ytdlp_version"
        private const val KEY_BUNDLED_YTDLP_VERSION = "ytdlp_bundled_version"
        private const val KEY_IS_CUSTOM_UPDATED = "ytdlp_custom_updated"
        private const val KEY_LAST_UPDATED_MS = "ytdlp_last_updated_ms"
    }
}
