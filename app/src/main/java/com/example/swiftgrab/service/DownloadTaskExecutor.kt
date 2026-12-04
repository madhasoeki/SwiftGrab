package com.example.swiftgrab.service

import android.util.Log
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.data.cookies.CookieStorageManager
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.data.repository.DownloadRepository
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Menjalankan eksekusi satu tugas unduhan (metadata, progres, ekspor berkas, dan penanganan error).
 */
internal class DownloadTaskExecutor(
    private val app: SwiftGrabApp,
    private val repository: DownloadRepository,
    private val notifications: DownloadNotificationManager,
    private val activeJobs: ConcurrentHashMap<String, Job>,
    private val activeMetadataJobs: ConcurrentHashMap<String, Job>,
    private val pausedTaskIds: MutableSet<String>,
    private val canceledTaskIds: MutableSet<String>,
    private val throttlers: ConcurrentHashMap<String, UpdateThrottler>,
    private val isDestroying: () -> Boolean,
    private val onTaskFinished: (taskId: String, currentJob: Job) -> Unit
) {

    suspend fun execute(task: DownloadTaskEntity, currentJob: Job) {
        val taskId = task.id
        val taskScope = CoroutineScope(SupervisorJob(currentJob) + Dispatchers.IO)
        var taskCookiesFile: File? = null
        var metadataJob: Job? = null

        val execState = ExecutionState(
            progress = task.progress,
            downloadedBytes = task.downloadedBytes,
            totalBytes = task.totalBytes,
            speed = task.speed,
            eta = task.eta,
            title = task.title,
            thumbnailUrl = task.thumbnailUrl,
            durationSeconds = task.durationSeconds,
            hasExtractorTitle = task.title.isNotBlank() && task.title != task.url
        )

        var claimed = false
        try {
            if (pausedTaskIds.contains(taskId) || canceledTaskIds.contains(taskId) || !currentCoroutineContext().isActive) {
                throw CancellationException("Download paused/canceled before execution")
            }

            if (!repository.claimQueuedTask(taskId)) {
                Log.d(TAG, "Skipping task $taskId: no longer QUEUED when claimed")
                return
            }
            claimed = true
            Log.i(TAG, "Starting download execution for task: $taskId (url: ${task.url})")

            val stagingDir = DownloadFileManager.getStagingDir(app, taskId)
            val sourceCookiesFile = if (CookieStorageManager.isXDomain(task.url)) {
                CookieStorageManager.getXCookiesFile(app)
            } else {
                null
            }
            taskCookiesFile = copyCookiesForTask(sourceCookiesFile, taskId)
            val preset = DownloadPreset.fromTask(task.formatLabel, task.audioOnly, task.presetName)
            val request = DownloadRequestBuilder.build(
                url = task.url,
                outputDir = stagingDir,
                preset = preset,
                cookiesFile = taskCookiesFile
            )
            val throttler = throttlers.getOrPut(taskId) { UpdateThrottler(minIntervalMs = 250L) }

            val engineResult = app.awaitEngineReady()
            if (engineResult.isFailure) {
                val error = engineResult.exceptionOrNull()
                val rootCause = generateSequence(error) { it.cause }.lastOrNull()
                val details = listOfNotNull(
                    error?.message,
                    rootCause?.takeIf { it != error }?.let { "${it.javaClass.simpleName}: ${it.message}" }
                ).filter { it.isNotBlank() }.joinToString(" -> ")
                val err = details.ifBlank { error?.javaClass?.simpleName ?: "Engine init failed" }
                throw IllegalStateException("Download engine failed to initialize: $err")
            }

            metadataJob = launchMetadataFetchIfNeeded(taskScope, task, taskCookiesFile, execState)

            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                YoutubeDL.getInstance().execute(request, taskId) { progress, etaSeconds, line ->
                    if (pausedTaskIds.contains(taskId) || canceledTaskIds.contains(taskId)) {
                        return@execute
                    }

                    val parsed = DownloadProgressParser.parse(
                        callbackProgress = progress,
                        callbackEtaSeconds = etaSeconds,
                        rawLine = line,
                        lastKnownTotalBytes = execState.totalBytes,
                        lastKnownDownloadedBytes = execState.downloadedBytes,
                        lastKnownProgress = execState.progress
                    )

                    execState.progress = parsed.progress
                    if (parsed.speed.isNotEmpty()) execState.speed = parsed.speed
                    if (parsed.eta.isNotEmpty()) execState.eta = parsed.eta
                    if (parsed.totalBytes > 0L) execState.totalBytes = parsed.totalBytes
                    if (parsed.downloadedBytes > 0L) execState.downloadedBytes = parsed.downloadedBytes

                    maybeExtractFallbackTitle(taskScope, taskId, task.formatLabel, line, execState)

                    if (throttler.shouldUpdate()) {
                        if (isDestroying() || pausedTaskIds.contains(taskId) || canceledTaskIds.contains(taskId)) {
                            return@execute
                        }
                        repository.updateLiveProgress(
                            id = taskId,
                            progress = execState.progress,
                            downloadedBytes = execState.downloadedBytes,
                            totalBytes = execState.totalBytes,
                            speed = execState.speed,
                            eta = execState.eta
                        )
                        if (isDestroying() || pausedTaskIds.contains(taskId) || canceledTaskIds.contains(taskId)) {
                            return@execute
                        }
                        notifications.updateActiveProgress(
                            taskId = taskId,
                            title = execState.title,
                            progress = execState.progress,
                            speed = execState.speed,
                            eta = execState.eta
                        )
                    }
                }
            }

            awaitMetadataGracefully(metadataJob)

            if (pausedTaskIds.contains(taskId)) {
                throw CancellationException("Download paused before export")
            }
            if (canceledTaskIds.contains(taskId) || DownloadFileManager.isTaskCanceled(taskId) || !currentCoroutineContext().isActive) {
                throw CancellationException("Download canceled before export")
            }

            val completed = DownloadFileManager.finalizeCompletedMedia(
                context = app,
                taskId = taskId,
                isCanceled = { canceledTaskIds.contains(taskId) || DownloadFileManager.isTaskCanceled(taskId) },
                deferStagingCleanup = true
            ) ?: throw IOException("Berkas unduhan selesai tidak ditemukan di direktori staging")

            val finalPath = completed.outputPath
            val finalSize = completed.fileSize.takeIf { it > 0L } ?: execState.totalBytes
            val completedFile = completed.file

            withContext(NonCancellable) {
                if (canceledTaskIds.contains(taskId) || DownloadFileManager.isTaskCanceled(taskId)) {
                    DownloadFileManager.rollbackExportedDownload(app, completed)
                    DownloadFileManager.cleanupTemporaryFiles(app, taskId)
                    throw CancellationException("Download canceled during completion persistence")
                }

                runCatching {
                    updateTitleFromCompletedFileIfNeeded(task, completed, execState)
                }

                var persistError: Throwable? = null
                try {
                    repository.markCompleted(taskId, finalPath, finalSize)
                } catch (t: Throwable) {
                    persistError = t
                }
                if (persistError != null) {
                    try {
                        repository.markCompleted(taskId, finalPath, finalSize)
                        persistError = null
                    } catch (retryError: Throwable) {
                        persistError = retryError
                    }
                }
                if (persistError != null) {
                    throw persistError
                }

                // Ekspor berhasil dan Room sudah menyimpan COMPLETED: hapus staging dan abaikan pause terlambat
                pausedTaskIds.remove(taskId)
                DownloadFileManager.cleanupTemporaryFiles(app, taskId)
            }

            // Pemindaian MediaScannerConnection dipanggil satu kali di sini setelah persistensi berhasil
            // sehingga video/audio langsung muncul di Galeri HP tanpa mengindeks berkas hasil rollback.
            val scanTargetPath = completedFile?.takeIf { it.exists() }?.absolutePath
                ?: completed.scanPath?.takeIf { it.startsWith("/") && File(it).exists() }
                ?: finalPath.takeIf { it.startsWith("/") && File(it).exists() }
            if (scanTargetPath != null) {
                DownloadFileManager.scanMediaPath(app, scanTargetPath)
            }

            notifications.cancelPausedNotification(taskId)
            notifications.showCompletedNotification(taskId, execState.title, finalPath, finalSize)
            Log.i(TAG, "Download completed for task: $taskId -> $finalPath")
        } catch (t: Throwable) {
            if (claimed || t is CancellationException) {
                handleDownloadError(task, execState.title, t, execState.progress, claimed)
            } else {
                Log.e(TAG, "Task $taskId aborted before claiming", t)
            }
        } finally {
            runCatching { taskCookiesFile?.delete() }
            if (metadataJob != null) {
                activeMetadataJobs.remove(taskId, metadataJob)
                metadataJob.cancel()
            }
            taskScope.cancel()
            onTaskFinished(taskId, currentJob)
        }
    }

    private fun launchMetadataFetchIfNeeded(
        taskScope: CoroutineScope,
        task: DownloadTaskEntity,
        taskCookiesFile: File?,
        execState: ExecutionState
    ): Job? {
        val taskId = task.id
        val needsMetadata = task.thumbnailUrl.isNullOrBlank() ||
            task.durationSeconds <= 0L ||
            task.title.isBlank() ||
            task.title == task.url
        if (!needsMetadata) return null

        return taskScope.launch {
            val meta = withTimeoutOrNull(METADATA_FETCH_TIMEOUT_MS) {
                MediaMetadataExtractor.fetch(
                    app = app,
                    url = task.url,
                    cookiesFile = taskCookiesFile,
                    processId = DownloadForegroundService.metadataProcessId(taskId)
                )
            } ?: return@launch

            if (pausedTaskIds.contains(taskId) || canceledTaskIds.contains(taskId)) {
                return@launch
            }

            val resolvedTitle = meta.title?.takeIf { it.isNotBlank() }
            val resolvedThumb = meta.thumbnailUrl?.takeIf { it.isNotBlank() }
            val resolvedDuration = meta.durationSeconds.coerceAtLeast(0L)

            if (resolvedTitle != null || resolvedThumb != null || resolvedDuration > 0L) {
                var persistedTitle = execState.title
                execState.metadataMutex.withLock {
                    if (canceledTaskIds.contains(taskId)) return@withLock
                    if (resolvedTitle != null) {
                        execState.hasExtractorTitle = true
                        execState.title = resolvedTitle
                    }
                    if (resolvedThumb != null) {
                        execState.thumbnailUrl = resolvedThumb
                    }
                    if (resolvedDuration > 0L) {
                        execState.durationSeconds = resolvedDuration
                    }
                    persistedTitle = execState.title
                    repository.updateMetadata(
                        id = taskId,
                        title = persistedTitle,
                        thumbnailUrl = execState.thumbnailUrl,
                        durationSeconds = execState.durationSeconds,
                        formatLabel = task.formatLabel
                    )
                }
                if (activeJobs.containsKey(taskId) &&
                    !pausedTaskIds.contains(taskId) &&
                    !canceledTaskIds.contains(taskId)
                ) {
                    notifications.updateActiveProgress(
                        taskId = taskId,
                        title = persistedTitle,
                        progress = execState.progress,
                        speed = execState.speed,
                        eta = execState.eta
                    )
                }
            }
        }.also { job ->
            activeMetadataJobs[taskId] = job
        }
    }

    private fun maybeExtractFallbackTitle(
        taskScope: CoroutineScope,
        taskId: String,
        formatLabel: String,
        line: String,
        execState: ExecutionState
    ) {
        if (execState.hasExtractorTitle || !line.contains("Destination: ")) return

        val pathPart = line.substringAfter("Destination: ").trim()
        val fileName = File(pathPart).nameWithoutExtension
        val cleanTitle = if (fileName.contains(" [")) {
            fileName.substringBeforeLast(" [").trim()
        } else {
            fileName.trim()
        }
        if (cleanTitle.isNotBlank() && cleanTitle != taskId) {
            taskScope.launch {
                execState.metadataMutex.withLock {
                    if (!execState.hasExtractorTitle &&
                        !canceledTaskIds.contains(taskId) &&
                        cleanTitle != execState.title
                    ) {
                        execState.title = cleanTitle
                        repository.updateMetadata(
                            id = taskId,
                            title = cleanTitle,
                            thumbnailUrl = execState.thumbnailUrl,
                            durationSeconds = execState.durationSeconds,
                            formatLabel = formatLabel
                        )
                    }
                }
            }
        }
    }

    private suspend fun awaitMetadataGracefully(metadataJob: Job?) {
        if (metadataJob != null && metadataJob.isActive) {
            val joined = withTimeoutOrNull(METADATA_FINALIZE_GRACE_MS) {
                metadataJob.join()
                true
            } ?: false
            if (!joined && metadataJob.isActive) {
                metadataJob.cancel()
            }
        }
    }

    private suspend fun updateTitleFromCompletedFileIfNeeded(
        task: DownloadTaskEntity,
        completed: FinalizedDownload,
        execState: ExecutionState
    ) {
        val completedTitle = completed.file?.nameWithoutExtension
            ?: completed.displayName.takeIf { it.isNotBlank() }?.let { File(it).nameWithoutExtension }
        if (!execState.hasExtractorTitle && completedTitle != null && (execState.title == task.url || execState.title.isBlank())) {
            val cleanTitle = if (completedTitle.contains(" [")) completedTitle.substringBeforeLast(" [") else completedTitle
            if (cleanTitle.isNotBlank()) {
                execState.metadataMutex.withLock {
                    if (!execState.hasExtractorTitle && (execState.title == task.url || execState.title.isBlank())) {
                        execState.title = cleanTitle
                        repository.updateMetadata(
                            id = task.id,
                            title = cleanTitle,
                            thumbnailUrl = execState.thumbnailUrl,
                            durationSeconds = execState.durationSeconds,
                            formatLabel = task.formatLabel
                        )
                    }
                }
            }
        }
    }

    private fun copyCookiesForTask(sourceCookiesFile: File?, taskId: String): File? {
        if (sourceCookiesFile == null || !sourceCookiesFile.exists() || sourceCookiesFile.length() <= 0L) {
            return null
        }
        val cookieCacheDir = File(app.cacheDir, "task_cookies").apply {
            if (!exists()) mkdirs()
        }
        val safeTaskId = taskId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val copy = File(cookieCacheDir, "cookies_$safeTaskId.txt")
        try {
            sourceCookiesFile.copyTo(copy, overwrite = true)
        } catch (t: Throwable) {
            runCatching { copy.delete() }
            throw t
        }
        runCatching {
            copy.setReadable(false, false)
            copy.setReadable(true, true)
            copy.setWritable(false, false)
            copy.setWritable(true, true)
        }
        return copy
    }

    private suspend fun handleDownloadError(
        task: DownloadTaskEntity,
        latestTitle: String,
        t: Throwable,
        lastProgress: Float,
        claimed: Boolean
    ) {
        val taskId = task.id
        withContext(NonCancellable) {
            when {
                pausedTaskIds.remove(taskId) -> {
                    Log.d(TAG, "Task $taskId was paused by user")
                    if (claimed) {
                        repository.updateStatus(taskId, DownloadStatus.PAUSED)
                        if (!isDestroying()) {
                            notifications.updatePausedNotification(taskId, latestTitle, lastProgress)
                        }
                    }
                }
                canceledTaskIds.remove(taskId) -> {
                    Log.d(TAG, "Task $taskId was canceled by user")
                    if (claimed) {
                        DownloadFileManager.cleanupTemporaryFiles(app, taskId)
                        repository.updateStatus(taskId, DownloadStatus.CANCELED)
                        notifications.cancelPausedNotification(taskId)
                    }
                }
                t is CancellationException -> {
                    Log.d(TAG, "Task $taskId coroutine was canceled")
                    if (claimed) {
                        repository.updateStatus(taskId, DownloadStatus.PAUSED)
                        if (!isDestroying()) {
                            notifications.updatePausedNotification(taskId, latestTitle, lastProgress)
                        }
                    }
                }
                else -> {
                    Log.e(TAG, "Task $taskId failed with exception: ${t.message}", t)
                    val errorMessage = DownloadErrorSanitizer.sanitize(t)
                    repository.updateStatus(taskId, DownloadStatus.FAILED, errorMessage = errorMessage)
                    notifications.cancelPausedNotification(taskId)
                    notifications.showFailedNotification(taskId, latestTitle, errorMessage)
                }
            }
        }
        if (t is CancellationException) {
            throw t
        }
    }

    private class ExecutionState(
        @Volatile var progress: Float,
        @Volatile var downloadedBytes: Long,
        @Volatile var totalBytes: Long,
        @Volatile var speed: String,
        @Volatile var eta: String,
        @Volatile var title: String,
        @Volatile var thumbnailUrl: String?,
        @Volatile var durationSeconds: Long,
        @Volatile var hasExtractorTitle: Boolean,
        val metadataMutex: Mutex = Mutex()
    )

    companion object {
        private const val TAG = "DownloadTaskExecutor"
        private const val METADATA_FETCH_TIMEOUT_MS = 20_000L
        private const val METADATA_FINALIZE_GRACE_MS = 2_500L
    }
}
