package com.example.swiftgrab

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.example.swiftgrab.data.db.AppDatabase
import com.example.swiftgrab.data.prefs.UserPreferences
import com.example.swiftgrab.data.repository.DownloadRepository
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class SwiftGrabApp : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val repository: DownloadRepository by lazy { DownloadRepository(database.downloadDao()) }
    val userPreferences: UserPreferences by lazy { UserPreferences(this) }

    private val _isEngineReady = MutableStateFlow(false)
    val isEngineReady: StateFlow<Boolean> = _isEngineReady.asStateFlow()

    @Volatile
    private var engineInitDeferred = CompletableDeferred<Result<Unit>>()
    @Volatile
    private var engineInitFailed = false
    private val startupReconciliationDeferred = CompletableDeferred<Unit>()
    private val pendingDestroyCleanupJob = AtomicReference<Job?>(null)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        createNotificationChannels()
        reconcileInterruptedDownloadsAsync()
        initDownloadEnginesAsync(engineInitDeferred)
    }

    suspend fun awaitStartupReconciliation() {
        startupReconciliationDeferred.await()
    }

    suspend fun awaitPendingCleanup() {
        startupReconciliationDeferred.await()
        pendingDestroyCleanupJob.get()?.join()
    }

    private fun reconcileInterruptedDownloadsAsync() {
        appScope.launch {
            try {
                val recovered = repository.reconcileInterruptedDownloads()
                if (recovered > 0) {
                    Log.i(TAG, "Recovered $recovered interrupted DOWNLOADING task(s) to PAUSED on startup")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to reconcile interrupted downloads on startup", t)
            } finally {
                startupReconciliationDeferred.complete(Unit)
            }
        }
    }

    internal fun destroyProcessAsync(processId: String) {
        appScope.launch {
            try {
                YoutubeDL.getInstance().destroyProcessById(processId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.d(TAG, "destroyProcessAsync ignored for $processId: ${t.message}")
            }
        }
    }

    internal suspend fun flushWebViewCookies(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { android.webkit.CookieManager.getInstance().flush() }
    }

    internal fun pauseInterruptedDownloadsAsync(
        taskIds: List<String>,
        interruptedJobs: List<Job> = emptyList(),
        onTaskReconciled: (suspend (String) -> Unit)? = null
    ) {
        if (taskIds.isEmpty()) return
        val previousJob = pendingDestroyCleanupJob.get()
        val job = appScope.launch {
            previousJob?.join()
            // Hentikan proses native (yt-dlp/aria2c) terlebih dahulu agar job blocking di IO segera keluar
            for (taskId in taskIds) {
                try {
                    YoutubeDL.getInstance().destroyProcessById(taskId)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to destroy process on service destroy for $taskId", t)
                }
            }
            // Tunggu job selesai agar status write worker lama tuntas sebelum rekonsiliasi
            interruptedJobs.forEach { interruptedJob ->
                interruptedJob.join()
            }
            for (taskId in taskIds) {
                try {
                    repository.reconcileInterruptedDownload(taskId)
                    onTaskReconciled?.invoke(taskId)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to pause interrupted task $taskId on service destroy", t)
                }
            }
        }
        pendingDestroyCleanupJob.set(job)
    }

    /**
     * Menunggu kesiapan mesin unduhan (yt-dlp, FFmpeg, dan aria2c), dan melakukan
     * satu kali percobaan ulang otomatis jika inisialisasi sebelumnya gagal.
     */
    suspend fun awaitEngineReady(): Result<Unit> {
        val result = engineInitDeferred.await()
        if (result.isFailure) {
            return retryEngineInit().await()
        }
        return result
    }

    /**
     * Memicu ulang inisialisasi mesin unduhan secara sinkron dan thread-safe apabila
     * percobaan sebelumnya telah selesai dengan status gagal.
     */
    @Synchronized
    fun retryEngineInit(): CompletableDeferred<Result<Unit>> {
        if (engineInitFailed && engineInitDeferred.isCompleted) {
            engineInitFailed = false
            val newDeferred = CompletableDeferred<Result<Unit>>()
            engineInitDeferred = newDeferred
            initDownloadEnginesAsync(newDeferred)
        }
        return engineInitDeferred
    }

    private fun createNotificationChannels() {
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS_ID,
            getString(R.string.download_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.download_channel_description)
            setShowBadge(false)
        }

        val completedChannel = NotificationChannel(
            CHANNEL_COMPLETE_ID,
            getString(R.string.notification_channel_completed_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_channel_completed_description)
            setShowBadge(true)
        }

        val updatesChannel = NotificationChannel(
            CHANNEL_UPDATES_ID,
            getString(R.string.notification_channel_updates_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_channel_updates_description)
            setShowBadge(true)
        }

        notificationManager.createNotificationChannels(
            listOf(progressChannel, completedChannel, updatesChannel)
        )
    }

    /**
     * Mengekstrak dan menginisialisasi biner native YoutubeDL, FFmpeg, dan Aria2c secara asinkron
     * di dispatcher IO agar tidak memblokir main thread saat aplikasi pertama kali dijalankan.
     */
    private fun initDownloadEnginesAsync(deferred: CompletableDeferred<Result<Unit>>) {
        appScope.launch {
            try {
                Log.d(TAG, "Initializing YoutubeDL, FFmpeg, and Aria2c on Dispatchers.IO...")
                val startTime = System.currentTimeMillis()

                val nativeDir = File(applicationInfo.nativeLibraryDir)
                Log.d(TAG, "nativeLibraryDir: ${nativeDir.absolutePath}, exists: ${nativeDir.exists()}")

                YoutubeDL.getInstance().init(this@SwiftGrabApp)
                FFmpeg.getInstance().init(this@SwiftGrabApp)
                Aria2c.getInstance().init(this@SwiftGrabApp)

                val elapsed = System.currentTimeMillis() - startTime
                engineInitFailed = false
                _isEngineReady.value = true
                deferred.complete(Result.success(Unit))
                Log.i(TAG, "Download engines successfully initialized in ${elapsed}ms")
            } catch (e: CancellationException) {
                engineInitFailed = true
                deferred.complete(Result.failure(e))
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to initialize YoutubeDL/FFmpeg/Aria2c native engines", t)
                engineInitFailed = true
                deferred.complete(Result.failure(t))
            }
        }
    }

    companion object {
        const val TAG = "SwiftGrabApp"
        const val CHANNEL_PROGRESS_ID = "download_progress_channel"
        const val CHANNEL_COMPLETE_ID = "download_complete_channel"
        const val CHANNEL_UPDATES_ID = "app_updates_channel"

        val internalTileToken: String = UUID.randomUUID().toString()
    }
}
