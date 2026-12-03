package com.example.swiftgrab.ui

import android.app.Application
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.swiftgrab.R
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import com.example.swiftgrab.data.prefs.DownloadPreferences
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.data.prefs.SwiftGrabSettings
import com.example.swiftgrab.data.repository.DownloadRepository
import com.example.swiftgrab.data.repository.LiveProgress
import com.example.swiftgrab.update.ApkDownloadState
import com.example.swiftgrab.update.AppUpdateCheckResult
import com.example.swiftgrab.update.AppUpdateInfo
import com.example.swiftgrab.util.UrlValidator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class TaskFilter(
    val title: String,
    @param:StringRes val titleRes: Int
) {
    ALL("Semua", R.string.filter_all),
    ACTIVE("Aktif", R.string.filter_active),
    COMPLETED("Selesai", R.string.filter_completed),
    FAILED("Gagal", R.string.filter_failed)
}

data class TaskCounts(
    val all: Int = 0,
    val active: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0
)

sealed interface PendingDownloadRequest {
    data class Single(val url: String, val preset: DownloadPreset) : PendingDownloadRequest
    data class Batch(val urls: List<String>, val preset: DownloadPreset) : PendingDownloadRequest
    data class Retry(val task: DownloadTaskEntity) : PendingDownloadRequest
    data class Resume(val taskId: String) : PendingDownloadRequest
}

sealed interface YtDlpUpdateState {
    data object Idle : YtDlpUpdateState
    data object Updating : YtDlpUpdateState
    data class Success(val version: String) : YtDlpUpdateState
    data class Error(val message: String) : YtDlpUpdateState
}

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpdateAvailable(val info: AppUpdateInfo) : AppUpdateState
    data class UpToDate(val version: String) : AppUpdateState
    data class Error(val message: String) : AppUpdateState
}

sealed interface DownloadUiEvent {
    data class LaunchApkInstaller(
        val apkUri: Uri,
        val downloadId: Long = -1L,
        val releaseTag: String = ""
    ) : DownloadUiEvent
    data object OpenUnknownSourcesSettings : DownloadUiEvent
    data class OpenReleasePage(val url: String) : DownloadUiEvent
    data object RequestLegacyStoragePermission : DownloadUiEvent
    data class ShowToast(
        @param:StringRes val messageRes: Int,
        val formatArg: String? = null
    ) : DownloadUiEvent
}

data class PendingStoragePermissionPrompt(val requestId: Long)

data class DownloadUiState(
    val tasks: List<DownloadTaskEntity> = emptyList(),
    val filteredTasks: List<DownloadTaskEntity> = emptyList(),
    val taskCounts: TaskCounts = TaskCounts(),
    val activeFilter: TaskFilter = TaskFilter.ALL,
    val clipboardSuggestionUrl: String? = null,
    val isEngineReady: Boolean = false,
    val ytDlpVersion: String = "",
    val ytdlUpdateStatus: YtDlpUpdateState = YtDlpUpdateState.Idle,
    val settings: SwiftGrabSettings = SwiftGrabSettings(),
    val isXLoggedIn: Boolean = false,
    val appUpdateState: AppUpdateState = AppUpdateState.Idle,
    val apkDownloadState: ApkDownloadState = ApkDownloadState.Idle,
    val isUpdateDialogVisible: Boolean = false
)

class DownloadViewModel internal constructor(
    application: Application,
    private val repository: DownloadRepository,
    private val preferences: DownloadPreferences,
    private val engineGateway: DownloadEngineGateway,
    private val taskDispatcher: DownloadServiceGateway,
    private val storageGateway: StorageGateway,
    private val cookieGateway: XCookieGateway,
    private val updateGateway: AppUpdateGateway,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        swiftGrabApp = application as SwiftGrabApp
    )

    private constructor(
        application: Application,
        swiftGrabApp: SwiftGrabApp
    ) : this(
        application = application,
        repository = swiftGrabApp.repository,
        preferences = swiftGrabApp.userPreferences,
        engineGateway = AndroidDownloadEngineGateway(swiftGrabApp),
        taskDispatcher = AndroidDownloadServiceGateway(application),
        storageGateway = AndroidStorageGateway(application, swiftGrabApp.userPreferences),
        cookieGateway = AndroidXCookieGateway(application),
        updateGateway = AndroidAppUpdateGateway(application, swiftGrabApp.userPreferences),
        ioDispatcher = Dispatchers.IO
    )

    private val _activeFilter = MutableStateFlow(TaskFilter.ALL)
    private val _clipboardSuggestionUrl = MutableStateFlow<String?>(null)
    private val _ytDlpVersion = MutableStateFlow("")
    private val _ytdlUpdateStatus = MutableStateFlow<YtDlpUpdateState>(YtDlpUpdateState.Idle)
    private val _isXLoggedIn = MutableStateFlow(false)
    private val _appUpdateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    private val _apkDownloadState = MutableStateFlow<ApkDownloadState>(ApkDownloadState.Idle)
    private val _isUpdateDialogVisible = MutableStateFlow(false)
    private val _pendingLegacyStorageDownload = MutableStateFlow<PendingDownloadRequest?>(null)
    val pendingLegacyStorageDownload: StateFlow<PendingDownloadRequest?> = _pendingLegacyStorageDownload.asStateFlow()

    private val _unacknowledgedLegacyPermissionRequest = MutableStateFlow<PendingStoragePermissionPrompt?>(null)
    val unacknowledgedLegacyPermissionRequest: StateFlow<PendingStoragePermissionPrompt?> =
        _unacknowledgedLegacyPermissionRequest.asStateFlow()

    private val _uiEvents = Channel<DownloadUiEvent>(Channel.BUFFERED)
    val uiEvents: Flow<DownloadUiEvent> = _uiEvents.receiveAsFlow()

    val liveProgress: StateFlow<Map<String, LiveProgress>> = repository.liveProgress

    private var hasAutoCheckedAppUpdate = false
    private var apkDownloadObserverJob: Job? = null
    private var activeApkDownloadId: Long? = null
    private var apkEnqueueGeneration = 0L
    private var legacyPermissionRequestSeq = 0L
    private val xAuthGeneration = AtomicLong(0L)
    private val activeLogoutCount = AtomicInteger(0)
    private val cookieMutationMutex = Mutex()

    init {
        loadInitialState()
    }

    private fun loadInitialState() {
        refreshXLoginState()
        restorePersistedApkDownload()
        viewModelScope.launch {
            engineGateway.isEngineReady.collect { ready ->
                if (ready) {
                    _ytDlpVersion.value = withContext(ioDispatcher) {
                        engineGateway.getYtDlpVersion()
                    }
                }
            }
        }
    }

    private data class FilteredTasksSnapshot(
        val tasks: List<DownloadTaskEntity>,
        val filtered: List<DownloadTaskEntity>,
        val counts: TaskCounts,
        val filter: TaskFilter
    )

    private val tasksAndFilter = combine(repository.allTasks, _activeFilter) { tasks, filter ->
        var active = 0
        var completed = 0
        var failed = 0
        val filtered = ArrayList<DownloadTaskEntity>(tasks.size)

        for (task in tasks) {
            when (task.status) {
                DownloadStatus.DOWNLOADING,
                DownloadStatus.PAUSED,
                DownloadStatus.QUEUED -> {
                    active++
                    if (filter == TaskFilter.ALL || filter == TaskFilter.ACTIVE) {
                        filtered.add(task)
                    }
                }
                DownloadStatus.COMPLETED -> {
                    completed++
                    if (filter == TaskFilter.ALL || filter == TaskFilter.COMPLETED) {
                        filtered.add(task)
                    }
                }
                DownloadStatus.FAILED,
                DownloadStatus.CANCELED -> {
                    failed++
                    if (filter == TaskFilter.ALL || filter == TaskFilter.FAILED) {
                        filtered.add(task)
                    }
                }
            }
        }

        FilteredTasksSnapshot(
            tasks = tasks,
            filtered = filtered,
            counts = TaskCounts(
                all = tasks.size,
                active = active,
                completed = completed,
                failed = failed
            ),
            filter = filter
        )
    }

    private val stateGroup1 = combine(tasksAndFilter, _clipboardSuggestionUrl) { snapshot, clipboardUrl ->
        Pair(snapshot, clipboardUrl)
    }

    private val stateGroup2 = combine(
        engineGateway.isEngineReady,
        _ytDlpVersion,
        _ytdlUpdateStatus,
        preferences.settings,
        _isXLoggedIn
    ) { isReady, version, updateStatus, settings, isXLoggedIn ->
        EngineAndSettingsSnapshot(isReady, version, updateStatus, settings, isXLoggedIn)
    }

    private data class EngineAndSettingsSnapshot(
        val isReady: Boolean,
        val ytDlpVersion: String,
        val updateStatus: YtDlpUpdateState,
        val settings: SwiftGrabSettings,
        val isXLoggedIn: Boolean
    )

    private val stateGroup3 = combine(
        _appUpdateState,
        _apkDownloadState,
        _isUpdateDialogVisible
    ) { appUpdateState, apkDownloadState, isUpdateDialogVisible ->
        Triple(appUpdateState, apkDownloadState, isUpdateDialogVisible)
    }

    val uiState: StateFlow<DownloadUiState> = combine(stateGroup1, stateGroup2, stateGroup3) { g1, g2, g3 ->
        val (tasksSnapshot, clipboardUrl) = g1
        val (appUpdateState, apkDownloadState, isUpdateDialogVisible) = g3

        DownloadUiState(
            tasks = tasksSnapshot.tasks,
            filteredTasks = tasksSnapshot.filtered,
            taskCounts = tasksSnapshot.counts,
            activeFilter = tasksSnapshot.filter,
            clipboardSuggestionUrl = clipboardUrl,
            isEngineReady = g2.isReady,
            ytDlpVersion = g2.ytDlpVersion,
            ytdlUpdateStatus = g2.updateStatus,
            settings = g2.settings,
            isXLoggedIn = g2.isXLoggedIn,
            appUpdateState = appUpdateState,
            apkDownloadState = apkDownloadState,
            isUpdateDialogVisible = isUpdateDialogVisible
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DownloadUiState()
    )

    fun setFilter(filter: TaskFilter) {
        _activeFilter.value = filter
    }

    fun onClipboardUrlDetected(url: String) {
        val safeUrl = UrlValidator.extractUrl(url) ?: return
        val lastUrl = preferences.getLastHandledClipboardUrl()
        if (safeUrl != lastUrl) {
            if (preferences.isAutoStartClipboard()) {
                preferences.setLastHandledClipboardUrl(safeUrl)
                startDownload(safeUrl, preferences.getDefaultPreset())
            } else {
                _clipboardSuggestionUrl.value = safeUrl
            }
        }
    }

    /**
     * Mencatat URL yang terkandung dalam teks yang baru disalin pengguna di dalam aplikasi
     * (mis. log kesalahan) agar fokus ulang tidak memicu banner atau auto-download clipboard.
     */
    fun markClipboardTextHandled(copiedText: String?) {
        val extracted = UrlValidator.extractUrl(copiedText) ?: return
        preferences.setLastHandledClipboardUrl(extracted)
        if (_clipboardSuggestionUrl.value == extracted) {
            _clipboardSuggestionUrl.value = null
        }
    }

    fun dismissClipboardBanner() {
        val current = _clipboardSuggestionUrl.value
        if (current != null) {
            preferences.setLastHandledClipboardUrl(current)
        }
        _clipboardSuggestionUrl.value = null
    }

    private fun queueLegacyStorageRequest(request: PendingDownloadRequest) {
        _pendingLegacyStorageDownload.value = request
        _unacknowledgedLegacyPermissionRequest.value = PendingStoragePermissionPrompt(++legacyPermissionRequestSeq)
        _uiEvents.trySend(DownloadUiEvent.RequestLegacyStoragePermission)
    }

    fun acknowledgeLegacyStoragePermissionPrompt(requestId: Long) {
        val current = _unacknowledgedLegacyPermissionRequest.value
        if (current?.requestId == requestId) {
            _unacknowledgedLegacyPermissionRequest.value = null
        }
    }

    fun startDownload(url: String, preset: DownloadPreset) {
        val safeUrl = UrlValidator.extractUrl(url) ?: return
        if (storageGateway.needsLegacyWritePermission(preferences.getCustomDownloadUri())) {
            queueLegacyStorageRequest(PendingDownloadRequest.Single(safeUrl, preset))
            return
        }
        val dispatched = taskDispatcher.startDownload(
            url = safeUrl,
            preset = preset
        )
        if (dispatched) {
            preferences.setLastHandledClipboardUrl(safeUrl)
            _clipboardSuggestionUrl.value = null
        } else {
            _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_service_start_failed))
        }
    }

    fun startBatchDownloads(urls: List<String>, preset: DownloadPreset) {
        val validUrls = urls.mapNotNull { UrlValidator.extractUrl(it) }.distinct()
        if (validUrls.isEmpty()) return

        if (storageGateway.needsLegacyWritePermission(preferences.getCustomDownloadUri())) {
            queueLegacyStorageRequest(PendingDownloadRequest.Batch(validUrls, preset))
            return
        }
        var anyDispatched = false
        for (url in validUrls) {
            if (taskDispatcher.startDownload(url = url, preset = preset)) {
                anyDispatched = true
            }
        }
        if (anyDispatched) {
            val currentBannerUrl = _clipboardSuggestionUrl.value
            if (currentBannerUrl != null && validUrls.contains(currentBannerUrl)) {
                preferences.setLastHandledClipboardUrl(currentBannerUrl)
                _clipboardSuggestionUrl.value = null
            }
        } else {
            _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_service_start_failed))
        }
    }

    fun pauseTask(taskId: String) {
        if (!taskDispatcher.pause(taskId)) {
            _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_service_start_failed))
        }
    }

    fun resumeTask(taskId: String) {
        if (storageGateway.needsLegacyWritePermission(preferences.getCustomDownloadUri())) {
            queueLegacyStorageRequest(PendingDownloadRequest.Resume(taskId))
            return
        }
        if (!taskDispatcher.resume(taskId)) {
            _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_service_start_failed))
        }
    }

    fun cancelTask(taskId: String) {
        if (!taskDispatcher.cancel(taskId)) {
            _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_service_start_failed))
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch(ioDispatcher) {
            taskDispatcher.cleanupTemporaryFiles(taskId)
            repository.deleteTaskById(taskId)
        }
    }

    fun retryTask(task: DownloadTaskEntity) {
        if (storageGateway.needsLegacyWritePermission(preferences.getCustomDownloadUri())) {
            queueLegacyStorageRequest(PendingDownloadRequest.Retry(task))
            return
        }
        val preset = DownloadPreset.fromTask(task.formatLabel, task.audioOnly, task.presetName)
        if (!taskDispatcher.startDownload(url = task.url, preset = preset, taskId = task.id)) {
            _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_service_start_failed))
        }
    }

    /**
     * Melanjutkan permintaan unduhan tertunda setelah izin penyimpanan legacy atau folder SAF tersedia.
     */
    fun executePendingLegacyStorageDownload() {
        val pending = _pendingLegacyStorageDownload.value ?: return
        _pendingLegacyStorageDownload.value = null
        _unacknowledgedLegacyPermissionRequest.value = null
        dispatchPendingLegacyRequest(pending)
    }

    private fun dispatchPendingLegacyRequest(pending: PendingDownloadRequest) {
        when (pending) {
            is PendingDownloadRequest.Single -> startDownload(pending.url, pending.preset)
            is PendingDownloadRequest.Batch -> startBatchDownloads(pending.urls, pending.preset)
            is PendingDownloadRequest.Retry -> retryTask(pending.task)
            is PendingDownloadRequest.Resume -> resumeTask(pending.taskId)
        }
    }

    fun clearPendingLegacyStorageDownload() {
        _pendingLegacyStorageDownload.value = null
        _unacknowledgedLegacyPermissionRequest.value = null
    }

    fun completeLegacyStoragePicker(uri: Uri) {
        val capturedPending = _pendingLegacyStorageDownload.value
        viewModelScope.launch {
            val display = setStorageDirFromUri(uri)
            if (display != null) {
                _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_storage_dir_updated, display))
                if (capturedPending != null) {
                    if (_pendingLegacyStorageDownload.value === capturedPending) {
                        _pendingLegacyStorageDownload.value = null
                        _unacknowledgedLegacyPermissionRequest.value = null
                    }
                    dispatchPendingLegacyRequest(capturedPending)
                }
            } else {
                _uiEvents.trySend(DownloadUiEvent.ShowToast(R.string.toast_storage_dir_error))
                if (capturedPending != null && _pendingLegacyStorageDownload.value === capturedPending) {
                    _pendingLegacyStorageDownload.value = null
                    _unacknowledgedLegacyPermissionRequest.value = null
                }
            }
        }
    }

    fun clearCompletedTasks() {
        viewModelScope.launch(ioDispatcher) {
            repository.deleteCompletedTasks()
        }
    }

    /**
     * Mengembalikan versi biner yt-dlp yang terakhir diketahui tanpa melakukan I/O di main thread.
     */
    fun getYtDlpVersion(): String = _ytDlpVersion.value

    fun setInstantShareMode(enabled: Boolean) {
        preferences.setInstantShareMode(enabled)
    }

    fun setDefaultPreset(preset: DownloadPreset) {
        preferences.setDefaultPreset(preset)
    }

    fun setAutoStartClipboard(enabled: Boolean) {
        preferences.setAutoStartClipboard(enabled)
    }

    /**
     * Mengatur folder unduhan kustom dari URI Storage Access Framework yang dipilih pengguna di [ioDispatcher].
     */
    suspend fun setStorageDirFromUri(uri: Uri): String? = withContext(ioDispatcher) {
        storageGateway.saveCustomTreeUri(uri)
    }

    /**
     * Mengembalikan folder penyimpanan unduhan ke folder publik default di [ioDispatcher].
     */
    suspend fun resetStorageDir(): Boolean = withContext(ioDispatcher) {
        preferences.clearCustomDownloadDir()
    }

    /**
     * Memeriksa kesiapan mesin unduhan terlebih dahulu lalu memperbarui biner yt-dlp ke kanal stabil.
     */
    fun updateYoutubeDL() {
        if (_ytdlUpdateStatus.value is YtDlpUpdateState.Updating) return
        _ytdlUpdateStatus.value = YtDlpUpdateState.Updating

        viewModelScope.launch {
            val result = withContext(ioDispatcher) {
                engineGateway.updateYtDlp()
            }
            result
                .onSuccess { currentVersion ->
                    _ytDlpVersion.value = currentVersion
                    _ytdlUpdateStatus.value = YtDlpUpdateState.Success(currentVersion)
                }
                .onFailure { throwable ->
                    _ytdlUpdateStatus.value = YtDlpUpdateState.Error(throwable.message ?: "Gagal memperbarui")
                }
        }
    }

    fun resetUpdateStatus() {
        _ytdlUpdateStatus.value = YtDlpUpdateState.Idle
        if (_appUpdateState.value is AppUpdateState.UpToDate || _appUpdateState.value is AppUpdateState.Error) {
            _appUpdateState.value = AppUpdateState.Idle
        }
    }

    /**
     * Memeriksa pembaruan aplikasi SwiftGrab melalui GitHub Releases API.
     * Jika [manual] bernilai false, pengecekan otomatis hanya berjalan sekali per sesi aplikasi.
     */
    fun checkForAppUpdate(manual: Boolean = false) {
        if (!manual && hasAutoCheckedAppUpdate) return
        if (_appUpdateState.value is AppUpdateState.Checking) return

        hasAutoCheckedAppUpdate = true
        _appUpdateState.value = AppUpdateState.Checking

        viewModelScope.launch {
            when (val result = updateGateway.checkForUpdate()) {
                is AppUpdateCheckResult.UpdateAvailable -> {
                    val currentApkState = _apkDownloadState.value
                    if (currentApkState !is ApkDownloadState.Idle && !currentApkState.matchesRelease(result.info)) {
                        if (currentApkState !is ApkDownloadState.Downloading) {
                            _apkDownloadState.value = ApkDownloadState.Idle
                            withContext(ioDispatcher) {
                                preferences.clearActiveApkDownload()
                            }
                        }
                    }
                    _appUpdateState.value = AppUpdateState.UpdateAvailable(result.info)
                    _isUpdateDialogVisible.value = true
                    if (!manual) {
                        updateGateway.showUpdateNotification(result.info)
                    }
                }
                is AppUpdateCheckResult.UpToDate -> {
                    _appUpdateState.value = if (manual) {
                        AppUpdateState.UpToDate(result.currentVersion)
                    } else {
                        AppUpdateState.Idle
                    }
                }
                is AppUpdateCheckResult.Error -> {
                    _appUpdateState.value = if (manual) {
                        AppUpdateState.Error(result.message)
                    } else {
                        AppUpdateState.Idle
                    }
                }
            }
        }
    }

    /**
     * Menampilkan modal pembaruan aplikasi jika informasi rilis terbaru sudah tersedia,
     * atau memulai pemeriksaan ulang secara manual jika belum tersedia.
     */
    fun showUpdateDialogOrCheck() {
        if (_appUpdateState.value is AppUpdateState.UpdateAvailable) {
            _isUpdateDialogVisible.value = true
        } else {
            checkForAppUpdate(manual = true)
        }
    }

    fun dismissUpdateDialog() {
        _isUpdateDialogVisible.value = false
    }

    /**
     * Memulihkan pengamatan atau status APK siap-pasang dari [android.app.DownloadManager]
     * secara aman di main thread setelah bacaan IO selesai agar state job tetap tersinkron.
     */
    private fun restorePersistedApkDownload() {
        viewModelScope.launch {
            val restored = withContext(ioDispatcher) {
                updateGateway.restorePersistedApkDownloadState()
            } ?: return@launch
            if (activeApkDownloadId != null) return@launch
            val discoveredUpdate = (_appUpdateState.value as? AppUpdateState.UpdateAvailable)?.info
            if (discoveredUpdate != null && !restored.matchesRelease(discoveredUpdate)) {
                withContext(ioDispatcher) {
                    preferences.clearActiveApkDownload()
                }
                return@launch
            }
            when (restored) {
                is ApkDownloadState.Downloading -> {
                    activeApkDownloadId = restored.downloadId
                    _apkDownloadState.value = restored
                    observeApkDownloadById(
                        downloadId = restored.downloadId,
                        releaseTag = restored.releaseTag,
                        autoLaunchInstaller = false
                    )
                }
                is ApkDownloadState.ReadyToInstall,
                is ApkDownloadState.PermissionRequired,
                is ApkDownloadState.Failed -> {
                    activeApkDownloadId = (restored as? ApkDownloadState.ReadyToInstall)?.downloadId
                        ?: (restored as? ApkDownloadState.PermissionRequired)?.downloadId
                    _apkDownloadState.value = restored
                }
                else -> Unit
            }
        }
    }

    /**
     * Memulai unduhan APK pembaruan via [android.app.DownloadManager] di [ioDispatcher]
     * dan mengirim event UI pemasangan segera setelah selesai apabila izin tersedia.
     */
    fun startAppUpdateDownload(updateInfo: AppUpdateInfo) {
        val currentState = _apkDownloadState.value
        if (currentState is ApkDownloadState.Downloading && currentState.matchesRelease(updateInfo)) {
            return
        }

        val generation = ++apkEnqueueGeneration
        apkDownloadObserverJob?.cancel()
        activeApkDownloadId = null

        val releaseTag = updateInfo.tagName
        _apkDownloadState.value = ApkDownloadState.Downloading(
            downloadId = -1L,
            releaseTag = releaseTag,
            progress = 0f,
            downloadedBytes = 0L,
            totalBytes = updateInfo.apkSizeBytes
        )

        viewModelScope.launch {
            val enqueueResult = withContext(ioDispatcher) {
                updateGateway.enqueueApkDownload(updateInfo)
            }
            if (generation != apkEnqueueGeneration) {
                return@launch
            }
            enqueueResult.onFailure { error ->
                activeApkDownloadId = null
                _apkDownloadState.value = ApkDownloadState.Failed(
                    releaseTag = releaseTag,
                    message = error.message ?: "Gagal memulai pengunduhan APK."
                )
                return@launch
            }

            val downloadId = enqueueResult.getOrNull() ?: return@launch
            activeApkDownloadId = downloadId
            observeApkDownloadById(
                downloadId = downloadId,
                releaseTag = releaseTag,
                autoLaunchInstaller = true
            )
        }
    }

    private fun observeApkDownloadById(
        downloadId: Long,
        releaseTag: String,
        autoLaunchInstaller: Boolean
    ) {
        apkDownloadObserverJob?.cancel()
        apkDownloadObserverJob = viewModelScope.launch {
            updateGateway.observeApkDownload(downloadId, releaseTag).collect { state ->
                if (activeApkDownloadId != downloadId) return@collect
                _apkDownloadState.value = state
                if (autoLaunchInstaller && state is ApkDownloadState.ReadyToInstall) {
                    _uiEvents.trySend(
                        DownloadUiEvent.LaunchApkInstaller(
                            apkUri = state.apkUri,
                            downloadId = state.downloadId,
                            releaseTag = state.releaseTag
                        )
                    )
                }
            }
        }
    }

    fun canLaunchApkInstaller(downloadId: Long, releaseTag: String): Boolean {
        val state = _apkDownloadState.value as? ApkDownloadState.ReadyToInstall ?: return false
        val availableInfo = (_appUpdateState.value as? AppUpdateState.UpdateAvailable)?.info
        if (availableInfo != null && !state.matchesRelease(availableInfo)) return false
        if (downloadId > 0L && state.downloadId != downloadId) return false
        if (releaseTag.isNotBlank() && state.releaseTag != releaseTag) return false
        return true
    }

    /**
     * Meluncurkan pemasang APK hasil unduhan, atau membuka pengaturan izin sumber tidak dikenal
     * jika sistem Android belum mengizinkan instalasi paket dari SwiftGrab.
     */
    fun installDownloadedApk() {
        val availableInfo = (_appUpdateState.value as? AppUpdateState.UpdateAvailable)?.info
        when (val state = _apkDownloadState.value) {
            is ApkDownloadState.ReadyToInstall -> {
                if (availableInfo != null && !state.matchesRelease(availableInfo)) return
                _uiEvents.trySend(
                    DownloadUiEvent.LaunchApkInstaller(
                        apkUri = state.apkUri,
                        downloadId = state.downloadId,
                        releaseTag = state.releaseTag
                    )
                )
            }
            is ApkDownloadState.PermissionRequired -> {
                if (availableInfo != null && !state.matchesRelease(availableInfo)) return
                if (updateGateway.canInstallPackages()) {
                    _apkDownloadState.value = ApkDownloadState.ReadyToInstall(
                        downloadId = state.downloadId,
                        releaseTag = state.releaseTag,
                        apkUri = state.apkUri,
                        localFilePath = state.localFilePath
                    )
                    _uiEvents.trySend(
                        DownloadUiEvent.LaunchApkInstaller(
                            apkUri = state.apkUri,
                            downloadId = state.downloadId,
                            releaseTag = state.releaseTag
                        )
                    )
                } else {
                    _uiEvents.trySend(DownloadUiEvent.OpenUnknownSourcesSettings)
                }
            }
            else -> Unit
        }
    }

    fun openInstallPermissionSettings() {
        _uiEvents.trySend(DownloadUiEvent.OpenUnknownSourcesSettings)
    }

    fun openReleaseOnGitHub(url: String) {
        _uiEvents.trySend(DownloadUiEvent.OpenReleasePage(url))
    }

    /**
     * Dipanggil saat [MainActivity] kembali aktif untuk otomatis melanjutkan instalasi APK
     * apabila pengguna baru saja menyalakan izin "Install aplikasi tidak dikenal".
     */
    fun recheckInstallPermissionOnResume() {
        val state = _apkDownloadState.value as? ApkDownloadState.PermissionRequired ?: return
        val availableInfo = (_appUpdateState.value as? AppUpdateState.UpdateAvailable)?.info
        if (availableInfo != null && !state.matchesRelease(availableInfo)) return

        if (updateGateway.canInstallPackages()) {
            _apkDownloadState.value = ApkDownloadState.ReadyToInstall(
                downloadId = state.downloadId,
                releaseTag = state.releaseTag,
                apkUri = state.apkUri,
                localFilePath = state.localFilePath
            )
            _uiEvents.trySend(
                DownloadUiEvent.LaunchApkInstaller(
                    apkUri = state.apkUri,
                    downloadId = state.downloadId,
                    releaseTag = state.releaseTag
                )
            )
        }
    }

    fun refreshXLoginState() {
        val capturedGeneration = xAuthGeneration.get()
        viewModelScope.launch {
            val valid = withContext(ioDispatcher) {
                cookieMutationMutex.withLock {
                    cookieGateway.hasValidXCookies()
                }
            }
            if (activeLogoutCount.get() == 0 && xAuthGeneration.get() == capturedGeneration) {
                _isXLoggedIn.value = valid
            }
        }
    }

    fun logoutXAccount() {
        xAuthGeneration.incrementAndGet()
        activeLogoutCount.incrementAndGet()
        _isXLoggedIn.value = false
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    cookieMutationMutex.withLock {
                        cookieGateway.clearXCookies()
                        xAuthGeneration.incrementAndGet()
                    }
                }
            } finally {
                activeLogoutCount.decrementAndGet()
            }
        }
    }
}
