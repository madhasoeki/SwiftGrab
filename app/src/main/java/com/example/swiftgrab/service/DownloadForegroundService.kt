package com.example.swiftgrab.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.swiftgrab.R
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.data.repository.DownloadRepository
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground Service for downloading media in the background using yt-dlp and aria2c.
 * Complies with Android 14+ dataSync foreground service type and Android 15 timeout handling.
 */
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var repository: DownloadRepository
    private lateinit var notificationManager: NotificationManager
    private lateinit var notifications: DownloadNotificationManager
    private lateinit var taskExecutor: DownloadTaskExecutor

    private var wakeLock: PowerManager.WakeLock? = null

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeMetadataJobs = ConcurrentHashMap<String, Job>()
    private val pausedTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val canceledTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val throttlers = ConcurrentHashMap<String, UpdateThrottler>()
    private val taskMutexes = Array(16) { Mutex() }
    private val jobLock = Any()
    private val serviceReadyDeferred = CompletableDeferred<Unit>()
    private val isForegroundRunning = AtomicBoolean(false)
    private val pendingCommandCount = AtomicInteger(0)
    private val slotTrigger = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    @Volatile
    private var latestStartId: Int = -1

    @Volatile
    private var isDestroying = false

    private var queueCollectorJob: Job? = null

    private fun taskMutex(taskId: String): Mutex =
        taskMutexes[(taskId.hashCode() and 0x7FFF_FFFF) % taskMutexes.size]

    override fun onCreate() {
        super.onCreate()
        repository = (application as SwiftGrabApp).repository
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notifications = DownloadNotificationManager(this, notificationManager)
        taskExecutor = DownloadTaskExecutor(
            app = application as SwiftGrabApp,
            repository = repository,
            notifications = notifications,
            activeJobs = activeJobs,
            activeMetadataJobs = activeMetadataJobs,
            pausedTaskIds = pausedTaskIds,
            canceledTaskIds = canceledTaskIds,
            throttlers = throttlers,
            isDestroying = { isDestroying },
            onTaskFinished = { taskId, currentJob ->
                activeJobs.remove(taskId, currentJob)
                throttlers.remove(taskId)
                notifications.removeActiveTask(taskId)
                releaseWakeLockIfIdle()
                slotTrigger.tryEmit(Unit)
                checkAndStopIfIdle()
            }
        )

        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            WAKELOCK_TAG
        )?.apply {
            setReferenceCounted(false)
        }

        serviceScope.launch {
            try {
                (application as? SwiftGrabApp)?.awaitPendingCleanup()
                val recovered = repository.reconcileInterruptedDownloads(activeTaskIds = activeJobs.keys.toSet())
                if (recovered > 0) {
                    Log.i(TAG, "Recovered $recovered orphaned DOWNLOADING task(s) to PAUSED in service onCreate")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Error reconciling orphaned DOWNLOADING tasks in onCreate", t)
            } finally {
                serviceReadyDeferred.complete(Unit)
            }
            startQueueObserver()
        }
    }

    private fun acquireWakeLockLocked() {
        try {
            if (wakeLock == null) {
                val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    WAKELOCK_TAG
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            wakeLock?.let { lock ->
                lock.acquire(WAKELOCK_TIMEOUT_MS)
                Log.d(TAG, "Acquired/refreshed partial WakeLock with ${WAKELOCK_TIMEOUT_MS}ms timeout")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error acquiring WakeLock", e)
        }
    }

    private fun releaseWakeLockLocked() {
        try {
            wakeLock?.let { lock ->
                if (lock.isHeld) {
                    lock.release()
                    Log.d(TAG, "Released partial WakeLock")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing WakeLock", e)
        }
    }

    private fun releaseWakeLockIfIdle() {
        synchronized(jobLock) {
            if (activeJobs.isEmpty()) {
                releaseWakeLockLocked()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        ensureForeground()

        when (intent?.action) {
            ACTION_START_DOWNLOAD -> {
                val url = intent.getStringExtra(EXTRA_URL)
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                val audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)
                val presetName = intent.getStringExtra(EXTRA_PRESET)
                val preFetchedTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
                val preFetchedThumb = intent.getStringExtra(EXTRA_THUMBNAIL_URL)?.takeIf { it.isNotBlank() }
                val preFetchedDuration = intent.getLongExtra(EXTRA_DURATION_SECONDS, 0L).coerceAtLeast(0L)
                val preset = if (presetName != null) {
                    DownloadPreset.fromName(presetName)
                } else if (audioOnly) {
                    DownloadPreset.AUDIO_ONLY
                } else {
                    DownloadPreset.BEST_VIDEO
                }

                pendingCommandCount.incrementAndGet()
                serviceScope.launch {
                    try {
                        serviceReadyDeferred.await()
                        if (!taskId.isNullOrBlank()) {
                            taskMutex(taskId).withLock {
                                pausedTaskIds.remove(taskId)
                                canceledTaskIds.remove(taskId)
                                DownloadFileManager.clearTaskCanceled(taskId)
                                notifications.cancelPausedNotification(taskId)
                                val existing = repository.getTask(taskId)
                                if (existing != null) {
                                    if (preFetchedTitle != null || preFetchedThumb != null || preFetchedDuration > 0L) {
                                        repository.updateMetadata(
                                            id = taskId,
                                            title = preFetchedTitle ?: existing.title,
                                            thumbnailUrl = preFetchedThumb ?: existing.thumbnailUrl,
                                            durationSeconds = if (preFetchedDuration > 0L) preFetchedDuration else existing.durationSeconds,
                                            formatLabel = existing.formatLabel
                                        )
                                    }
                                    repository.updateStatus(taskId, DownloadStatus.QUEUED)
                                    slotTrigger.tryEmit(Unit)
                                }
                            }
                        } else if (!url.isNullOrBlank()) {
                            repository.createTask(
                                url = url,
                                title = preFetchedTitle ?: url,
                                thumbnailUrl = preFetchedThumb,
                                durationSeconds = preFetchedDuration,
                                formatLabel = preset.formatLabel,
                                audioOnly = preset.audioOnly,
                                presetName = preset.name
                            )
                            slotTrigger.tryEmit(Unit)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Error processing start download intent", e)
                    } finally {
                        pendingCommandCount.decrementAndGet()
                        checkAndStopIfIdle()
                    }
                }
            }
            DownloadActionReceiver.ACTION_PAUSE -> {
                val taskId = intent.getStringExtra(DownloadActionReceiver.EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    pauseTask(taskId)
                } else {
                    checkAndStopIfIdle()
                }
            }
            DownloadActionReceiver.ACTION_RESUME -> {
                val taskId = intent.getStringExtra(DownloadActionReceiver.EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    resumeTask(taskId)
                } else {
                    checkAndStopIfIdle()
                }
            }
            DownloadActionReceiver.ACTION_CANCEL -> {
                val taskId = intent.getStringExtra(DownloadActionReceiver.EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    cancelTask(taskId)
                } else {
                    checkAndStopIfIdle()
                }
            }
            else -> {
                checkAndStopIfIdle()
            }
        }

        return START_NOT_STICKY
    }

    private fun startQueueObserver() {
        queueCollectorJob?.cancel()
        queueCollectorJob = serviceScope.launch {
            try {
                combine(
                    repository.observeTasksByStatusesAsc(listOf(DownloadStatus.QUEUED)),
                    slotTrigger.onStart { emit(Unit) }
                ) { _, _ -> Unit }
                    .collectLatest {
                        if (isDestroying) return@collectLatest
                        val freshQueuedTasks = repository.getTasksByStatus(DownloadStatus.QUEUED)
                        for (task in freshQueuedTasks) {
                            if (activeJobs.size >= MAX_CONCURRENT_DOWNLOADS) {
                                break
                            }
                            if (!activeJobs.containsKey(task.id)) {
                                startDownloadJob(task)
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Error in queue observer", t)
            }
        }
    }

    private fun startDownloadJob(task: DownloadTaskEntity) {
        synchronized(jobLock) {
            if (isDestroying || activeJobs.containsKey(task.id)) return
            if (pausedTaskIds.contains(task.id) || canceledTaskIds.contains(task.id)) return
            DownloadFileManager.clearTaskCanceled(task.id)

            acquireWakeLockLocked()

            var jobRef: Job? = null
            val job = serviceScope.launch(start = CoroutineStart.LAZY) {
                taskExecutor.execute(task, jobRef!!)
            }
            jobRef = job
            activeJobs[task.id] = job
            job.start()
        }
    }

    fun pauseTask(taskId: String) {
        pausedTaskIds.add(taskId)
        canceledTaskIds.remove(taskId)
        pendingCommandCount.incrementAndGet()

        serviceScope.launch(Dispatchers.IO) {
            try {
                serviceReadyDeferred.await()
                taskMutex(taskId).withLock {
                    activeMetadataJobs.remove(taskId)?.cancel()
                    runCatching { YoutubeDL.getInstance().destroyProcessById(metadataProcessId(taskId)) }
                    try {
                        Log.d(TAG, "Pausing process for task: $taskId")
                        YoutubeDL.getInstance().destroyProcessById(taskId)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error destroying process on pause: $taskId", e)
                    }
                    val job = activeJobs[taskId]
                    job?.cancelAndJoin()
                    if (job != null) {
                        activeJobs.remove(taskId, job)
                    }

                    val pausedByCommand = repository.pauseIfActive(taskId)
                    val task = repository.getTask(taskId)
                    if (task != null && (pausedByCommand || task.status == DownloadStatus.PAUSED) && !isDestroying) {
                        notifications.updatePausedNotification(taskId, task.title, task.progress)
                    }
                }
                notifications.removeActiveTask(taskId)
                releaseWakeLockIfIdle()
                slotTrigger.tryEmit(Unit)
            } finally {
                pendingCommandCount.decrementAndGet()
                checkAndStopIfIdle()
            }
        }
    }

    fun resumeTask(taskId: String) {
        pausedTaskIds.remove(taskId)
        canceledTaskIds.remove(taskId)
        DownloadFileManager.clearTaskCanceled(taskId)
        notifications.cancelPausedNotification(taskId)
        pendingCommandCount.incrementAndGet()

        serviceScope.launch {
            try {
                serviceReadyDeferred.await()
                taskMutex(taskId).withLock {
                    val existing = repository.getTask(taskId)
                    if (existing != null) {
                        repository.updateStatus(taskId, DownloadStatus.QUEUED)
                        slotTrigger.tryEmit(Unit)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error resuming task $taskId", e)
            } finally {
                pendingCommandCount.decrementAndGet()
                checkAndStopIfIdle()
            }
        }
    }

    fun cancelTask(taskId: String) {
        canceledTaskIds.add(taskId)
        pausedTaskIds.remove(taskId)
        DownloadFileManager.markTaskCanceled(taskId)
        pendingCommandCount.incrementAndGet()

        serviceScope.launch(Dispatchers.IO) {
            try {
                serviceReadyDeferred.await()
                taskMutex(taskId).withLock {
                    activeMetadataJobs.remove(taskId)?.cancel()
                    runCatching { YoutubeDL.getInstance().destroyProcessById(metadataProcessId(taskId)) }
                    try {
                        Log.d(TAG, "Canceling and destroying process for task: $taskId")
                        YoutubeDL.getInstance().destroyProcessById(taskId)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error destroying process on cancel: $taskId", e)
                    }
                    val job = activeJobs[taskId]
                    job?.cancelAndJoin()
                    if (job != null) {
                        activeJobs.remove(taskId, job)
                    }

                    DownloadFileManager.cleanupTemporaryFiles(this@DownloadForegroundService, taskId)
                    repository.cancelIfNotCompleted(taskId)
                    DownloadFileManager.clearTaskCanceled(taskId)
                    notifications.cancelPausedNotification(taskId)
                }
                notifications.removeActiveTask(taskId)
                releaseWakeLockIfIdle()
                slotTrigger.tryEmit(Unit)
            } finally {
                pendingCommandCount.decrementAndGet()
                checkAndStopIfIdle()
            }
        }
    }

    private fun checkAndStopIfIdle() {
        if (pendingCommandCount.get() > 0 || activeJobs.isNotEmpty()) return
        releaseWakeLockIfIdle()
        serviceScope.launch {
            serviceReadyDeferred.await()
            if (pendingCommandCount.get() > 0 || activeJobs.isNotEmpty()) return@launch
            val capturedStartId = latestStartId
            val queued = repository.getTasksByStatus(DownloadStatus.QUEUED)
            if (queued.isEmpty() && activeJobs.isEmpty() && pendingCommandCount.get() == 0 && latestStartId == capturedStartId) {
                withContext(Dispatchers.Main.immediate) {
                    if (pendingCommandCount.get() == 0 && activeJobs.isEmpty() && latestStartId == capturedStartId) {
                        val stopped = if (capturedStartId > 0) {
                            stopSelfResult(capturedStartId)
                        } else {
                            stopSelf()
                            true
                        }
                        if (stopped) {
                            Log.d(TAG, "No active or queued downloads remaining, stopping foreground service (startId=$capturedStartId).")
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            isForegroundRunning.set(false)
                            notifications.clearActiveTasks()
                        }
                    }
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        Log.w(TAG, "Foreground service dataSync timeout reached; stopping immediately and pausing tasks safely.")
        val (activeSnapshot, metadataSnapshot) = synchronized(jobLock) {
            isDestroying = true
            val jobsSnap = activeJobs.entries.toList()
            activeJobs.clear()
            val metaSnap = activeMetadataJobs.entries.toList()
            activeMetadataJobs.clear()
            releaseWakeLockLocked()
            jobsSnap to metaSnap
        }
        queueCollectorJob?.cancel()

        val activeIds = activeSnapshot.map { it.key }
        val activeJobList = activeSnapshot.map { it.value }
        activeIds.forEach { pausedTaskIds.add(it) }
        activeJobList.forEach { it.cancel() }

        val metadataIds = metadataSnapshot.map { it.key }
        metadataSnapshot.forEach { it.value.cancel() }
        notifications.clearActiveTasks()

        val app = application as? SwiftGrabApp
        if (activeIds.isNotEmpty()) {
            app?.pauseInterruptedDownloadsAsync(
                taskIds = activeIds,
                interruptedJobs = activeJobList,
                onTaskReconciled = { reconciledId ->
                    val task = repository.getTask(reconciledId)
                    if (task != null && task.status == DownloadStatus.PAUSED) {
                        notifications.updatePausedNotification(reconciledId, task.title, task.progress)
                    }
                }
            )
        }
        metadataIds.forEach { taskId ->
            app?.destroyProcessAsync(metadataProcessId(taskId))
        }

        isForegroundRunning.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        val (orphanedSnapshot, metadataSnapshot) = synchronized(jobLock) {
            isDestroying = true
            releaseWakeLockLocked()
            val orphaned = activeJobs.entries
                .filterNot { canceledTaskIds.contains(it.key) }
                .toList()
            activeJobs.clear()
            val meta = activeMetadataJobs.entries.toList()
            activeMetadataJobs.clear()
            orphaned to meta
        }
        val orphanedIds = orphanedSnapshot.map { it.key }
        val orphanedJobs = orphanedSnapshot.map { it.value }
        val metadataIds = metadataSnapshot.map { it.key }
        orphanedIds.forEach { pausedTaskIds.add(it) }
        queueCollectorJob?.cancel()
        metadataSnapshot.forEach { it.value.cancel() }
        notifications.clearActiveTasks()
        isForegroundRunning.set(false)
        val app = application as? SwiftGrabApp
        if (orphanedIds.isNotEmpty()) {
            app?.pauseInterruptedDownloadsAsync(
                taskIds = orphanedIds,
                interruptedJobs = orphanedJobs
            )
        }
        serviceScope.cancel()
        metadataIds.forEach { taskId ->
            app?.destroyProcessAsync(metadataProcessId(taskId))
        }
        super.onDestroy()
    }

    private fun ensureForeground() {
        if (!isForegroundRunning.compareAndSet(false, true)) return
        val notification = notifications.buildInitialNotification()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_FOREGROUND_ID, notification, serviceType)
    }

    companion object {
        private const val TAG = "DownloadForegroundSvc"
        const val NOTIFICATION_FOREGROUND_ID = DownloadNotificationManager.NOTIFICATION_FOREGROUND_ID
        const val MAX_CONCURRENT_DOWNLOADS = 2
        private const val WAKELOCK_TAG = "SwiftGrab::DownloadWakeLock"
        private const val WAKELOCK_TIMEOUT_MS = 60 * 60 * 1000L

        internal fun metadataProcessId(taskId: String): String = "meta_$taskId"

        fun pausedNotificationId(taskId: String): Int =
            DownloadNotificationManager.pausedNotificationId(taskId)

        const val ACTION_START_DOWNLOAD = "com.example.swiftgrab.action.START_DOWNLOAD"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_AUDIO_ONLY = "extra_audio_only"
        const val EXTRA_PRESET = "extra_preset"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_THUMBNAIL_URL = "extra_thumbnail_url"
        const val EXTRA_DURATION_SECONDS = "extra_duration_seconds"

        internal fun buildActionRequestCode(taskId: String, action: String): Int =
            DownloadNotificationManager.buildActionRequestCode(taskId, action)

        internal fun sanitizeErrorMessage(t: Throwable): String =
            DownloadErrorSanitizer.sanitize(t)

        internal fun startForegroundServiceSafely(context: Context, intent: Intent): Boolean {
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: Exception) {
                val isFgsStartNotAllowed =
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException
                if (isFgsStartNotAllowed || e is IllegalStateException || e is SecurityException) {
                    Log.w(TAG, "Unable to start foreground service safely for action=${intent.action}: ${e.message}", e)
                    false
                } else {
                    throw e
                }
            }
        }

        fun startDownload(
            context: Context,
            url: String,
            preset: DownloadPreset = DownloadPreset.BEST_VIDEO,
            taskId: String? = null,
            title: String? = null,
            thumbnailUrl: String? = null,
            durationSeconds: Long = 0L
        ): Boolean {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_AUDIO_ONLY, preset.audioOnly)
                putExtra(EXTRA_PRESET, preset.name)
                if (taskId != null) {
                    putExtra(EXTRA_TASK_ID, taskId)
                }
                if (!title.isNullOrBlank()) {
                    putExtra(EXTRA_TITLE, title)
                }
                if (!thumbnailUrl.isNullOrBlank()) {
                    putExtra(EXTRA_THUMBNAIL_URL, thumbnailUrl)
                }
                if (durationSeconds > 0L) {
                    putExtra(EXTRA_DURATION_SECONDS, durationSeconds)
                }
            }
            return startForegroundServiceSafely(context, intent)
        }

        fun startDownload(context: Context, url: String, audioOnly: Boolean = false, taskId: String? = null): Boolean {
            val preset = if (audioOnly) DownloadPreset.AUDIO_ONLY else DownloadPreset.BEST_VIDEO
            return startDownload(context = context, url = url, preset = preset, taskId = taskId)
        }

        fun pause(context: Context, taskId: String): Boolean {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadActionReceiver.ACTION_PAUSE
                putExtra(DownloadActionReceiver.EXTRA_TASK_ID, taskId)
            }
            return startForegroundServiceSafely(context, intent)
        }

        fun resume(context: Context, taskId: String): Boolean {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadActionReceiver.ACTION_RESUME
                putExtra(DownloadActionReceiver.EXTRA_TASK_ID, taskId)
            }
            return startForegroundServiceSafely(context, intent)
        }

        fun cancel(context: Context, taskId: String): Boolean {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadActionReceiver.ACTION_CANCEL
                putExtra(DownloadActionReceiver.EXTRA_TASK_ID, taskId)
            }
            return startForegroundServiceSafely(context, intent)
        }
    }
}
