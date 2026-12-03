package com.example.swiftgrab.service

import android.content.Context
import android.os.Environment
import android.util.Log
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.data.prefs.UserPreferences
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Mengelola direktori staging sementara per tugas, kunci sinkronisasi, pembersihan berkas part/aria2,
 * serta pemilihan berkas media selesai dari staging.
 */
internal object StagingDirectoryManager {

    private const val TAG = "StagingDirectoryManager"
    private const val FOLDER_NAME = "SwiftGrab"
    private val taskLocks = Array(16) { Any() }
    private val canceledExportTasks = ConcurrentHashMap.newKeySet<String>()

    private val MEDIA_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "m4v", "3gp", "avi", "flv", "ts",
        "mp3", "m4a", "opus", "ogg", "flac", "wav", "aac", "weba"
    )
    private val IGNORED_EXTENSIONS = setOf(
        "part", "aria2", "ytdl", "temp", "tmp", "webp", "jpg", "jpeg", "png",
        "vtt", "srt", "ass", "lrc", "description"
    )
    private val PART_SUFFIX_REGEX = Regex("""\.part\d+$""")

    fun getTaskLock(taskId: String): Any =
        taskLocks[(taskId.hashCode() and 0x7FFF_FFFF) % taskLocks.size]

    fun markTaskCanceled(taskId: String) {
        canceledExportTasks.add(taskId)
    }

    fun clearTaskCanceled(taskId: String) {
        canceledExportTasks.remove(taskId)
    }

    fun isTaskCanceled(taskId: String): Boolean =
        canceledExportTasks.contains(taskId)

    fun getStagingDir(context: Context, taskId: String, defaultPublicDirProvider: () -> File): File {
        val candidates = candidateStagingDirs(context, taskId, defaultPublicDirProvider)
        candidates.firstOrNull { it.exists() }?.let { return it }

        val primary = candidates.first()
        if (!primary.exists()) {
            primary.mkdirs()
        }
        return primary
    }

    fun candidateStagingDirs(
        context: Context,
        taskId: String,
        defaultPublicDirProvider: () -> File
    ): List<File> {
        val appDownloadsBase = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        val primaryStaging = safeStagingDir(File(appDownloadsBase, "staging"), taskId)
        val previousLayoutStaging = safeStagingDir(File(appDownloadsBase, FOLDER_NAME), taskId)

        val legacyBases = buildList {
            val customPath = try {
                val prefs = (context.applicationContext as? SwiftGrabApp)?.userPreferences
                    ?: UserPreferences(context)
                prefs.getCustomDownloadPath()?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
            if (customPath != null) {
                add(File(customPath))
            }
            runCatching { defaultPublicDirProvider() }.getOrNull()?.let { add(it) }
        }.distinctBy { it.absolutePath }

        return buildList {
            add(primaryStaging)
            add(previousLayoutStaging)
            legacyBases.forEach { add(safeStagingDir(it, taskId)) }
        }
    }

    fun cleanupTemporaryFiles(
        context: Context,
        taskId: String,
        defaultPublicDirProvider: () -> File
    ) {
        synchronized(getTaskLock(taskId)) {
            try {
                for (stagingDir in candidateStagingDirs(context, taskId, defaultPublicDirProvider)) {
                    if (stagingDir.exists()) {
                        stagingDir.deleteRecursively()
                        Log.d(TAG, "Deleted staging directory for task: $taskId (${stagingDir.absolutePath})")
                    }
                }

                // Bersihkan berkas sisa di direktori unduhan jika ada tanpa memicu mkdirs
                val customPath = try {
                    val prefs = (context.applicationContext as? SwiftGrabApp)?.userPreferences
                        ?: UserPreferences(context)
                    prefs.getCustomDownloadPath()?.takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                }
                val downloadDir = customPath?.let(::File)?.takeIf { it.exists() }
                    ?: runCatching { defaultPublicDirProvider() }.getOrNull()?.takeIf { it.exists() }
                downloadDir?.listFiles { file ->
                    file.name.contains(taskId) && (
                        file.name.endsWith(".part") ||
                            file.name.contains(".part-Frag", ignoreCase = true) ||
                            file.name.endsWith(".aria2") ||
                            file.name.endsWith(".ytdl")
                        )
                }?.forEach { it.delete() }
            } catch (e: Exception) {
                Log.e(TAG, "Error cleaning up temporary files for task: $taskId", e)
            }
        }
    }

    fun safeStagingDir(baseDir: File, taskId: String): File {
        require(taskId.isNotBlank() && !taskId.contains('/') && !taskId.contains('\\') && !taskId.contains("..")) {
            "Invalid taskId for staging directory"
        }
        val child = File(baseDir, ".staging_$taskId")
        val baseCanonical = baseDir.canonicalFile
        val childCanonical = child.canonicalFile
        require(childCanonical.parentFile == baseCanonical) {
            "Staging directory escaped base directory"
        }
        return child
    }

    fun findCompletedMediaFile(stagingDir: File): File? {
        if (!stagingDir.exists()) return null
        val candidates = stagingDir.listFiles { file ->
            if (!file.isFile || file.length() <= 0L) return@listFiles false
            val fileName = file.name
            if (fileName.startsWith(".")) return@listFiles false
            val lowerName = fileName.lowercase(Locale.ROOT)
            val ext = file.extension.lowercase(Locale.ROOT)
            !lowerName.endsWith(".part") &&
                !lowerName.contains(".part-frag") &&
                !PART_SUFFIX_REGEX.containsMatchIn(lowerName) &&
                !lowerName.endsWith(".info.json") &&
                ext !in IGNORED_EXTENSIONS
        } ?: return null

        val preferred = candidates.filter { it.extension.lowercase(Locale.ROOT) in MEDIA_EXTENSIONS }
        val pool = if (preferred.isNotEmpty()) preferred else candidates.toList()
        return pool.maxWithOrNull(compareBy<File> { it.length() }.thenBy { it.lastModified() })
    }
}
