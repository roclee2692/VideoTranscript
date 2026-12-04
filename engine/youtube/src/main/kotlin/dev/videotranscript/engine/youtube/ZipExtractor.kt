/*
 * Adapted from YTDLnis ZipUtils.kt (https://github.com/deniscerri/ytdlnis),
 * licensed under the GNU General Public License v3.0.
 */
package dev.videotranscript.engine.youtube

import android.system.Os
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

internal object ZipExtractor {
    fun unzipPreservingSymlinks(sourceFile: File, targetDirectory: File) {
        val canonicalRoot = targetDirectory.canonicalPath + File.separator
        ZipFile.builder().setFile(sourceFile).get().use { zipFile ->
            val entries = zipFile.entries
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val destination = File(targetDirectory, entry.name)
                // Guard against Zip Slip path traversal
                if (!destination.canonicalPath.startsWith(canonicalRoot) &&
                    destination.canonicalPath != targetDirectory.canonicalPath
                ) {
                    throw SecurityException("Blocked zip entry outside target dir: ${entry.name}")
                }
                when {
                    entry.isDirectory -> destination.mkdirs()
                    entry.isUnixSymlink -> {
                        destination.parentFile?.mkdirs()
                        // Delete unconditionally so dangling/broken symlinks do not trigger EEXIST
                        destination.delete()
                        val linkTarget = zipFile.getInputStream(entry).use { input ->
                            input.readBytes().toString(StandardCharsets.UTF_8)
                        }
                        val resolvedTarget = if (File(linkTarget).isAbsolute) {
                            File(linkTarget)
                        } else {
                            File(destination.parentFile, linkTarget)
                        }
                        val canonicalTarget = resolvedTarget.canonicalPath
                        if (!canonicalTarget.startsWith(canonicalRoot) &&
                            canonicalTarget != targetDirectory.canonicalPath
                        ) {
                            throw SecurityException("Blocked zip symlink escaping target dir: ${entry.name} -> $linkTarget")
                        }
                        Os.symlink(linkTarget, destination.absolutePath)
                    }
                    else -> {
                        destination.parentFile?.mkdirs()
                        zipFile.getInputStream(entry).use { input ->
                            FileOutputStream(destination).use { out ->
                                input.copyTo(out)
                            }
                        }
                    }
                }
            }
        }
    }
}
