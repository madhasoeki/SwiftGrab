package com.example.swiftgrab.ui

import android.Manifest
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.example.swiftgrab.R
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.data.cookies.CookieStorageManager
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.service.DownloadForegroundService
import com.example.swiftgrab.service.MediaMetadata
import com.example.swiftgrab.service.MediaMetadataExtractor
import com.example.swiftgrab.ui.components.QuickFormatMetadataState
import com.example.swiftgrab.ui.components.QuickFormatSheet
import com.example.swiftgrab.ui.theme.SwiftGrabTheme
import com.example.swiftgrab.util.StorageHelper
import com.example.swiftgrab.util.UrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Transparent activity that captures ACTION_SEND intents and Quick Settings clipboard triggers.
 * Supports two user-configurable modes:
 * 1. Instant / One-Tap Mode (default): Dispatches download directly, shows a short toast, and finishes.
 * 2. Quick Format Sheet Mode: Renders a compact ModalBottomSheet for selecting video/audio format presets.
 */
class ShareInterceptActivity : ComponentActivity() {

    private var pendingClipboardRead = false
    private var clipboardTimeoutDeadlineMs = 0L
    private var clipboardFocusTimeoutJob: Job? = null
    private var activeUrl by mutableStateOf<String?>(null)
    private var selectedPreset by mutableStateOf(DownloadPreset.BEST_VIDEO)
    private var metadataState by mutableStateOf<QuickFormatMetadataState>(QuickFormatMetadataState.Loading)
    private var contentInitialized = false

    private var metadataJob: Job? = null
    private var activePreviewProcessId: String? = null

    private var pendingLegacyUrl: String? = null
    private var pendingLegacyPreset: DownloadPreset? = null
    private var pendingLegacyMetadata: MediaMetadata? = null

    private val legacyStorageViewModel: ShareLegacyStorageViewModel by lazy {
        ViewModelProvider(this)[ShareLegacyStorageViewModel::class.java]
    }

    private val legacySafPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val url = pendingLegacyUrl
            val preset = pendingLegacyPreset ?: DownloadPreset.BEST_VIDEO
            val metadata = pendingLegacyMetadata
            pendingLegacyUrl = null
            pendingLegacyPreset = null
            pendingLegacyMetadata = null

            if (uri != null && url != null) {
                legacyStorageViewModel.saveFolderAndPrepare(uri, url, preset, metadata)
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.toast_legacy_storage_denied),
                    Toast.LENGTH_SHORT
                ).show()
                finish()
            }
        }

    private val legacyStoragePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            val url = pendingLegacyUrl
            val preset = pendingLegacyPreset ?: DownloadPreset.BEST_VIDEO
            val metadata = pendingLegacyMetadata
            if (url == null) {
                pendingLegacyMetadata = null
                finish()
                return@registerForActivityResult
            }
            if (isGranted) {
                pendingLegacyUrl = null
                pendingLegacyPreset = null
                pendingLegacyMetadata = null
                dispatchDownloadAndFinish(url, preset, metadata)
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.toast_legacy_storage_denied),
                    Toast.LENGTH_SHORT
                ).show()
                legacySafPickerLauncher.launch(null)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                legacyStorageViewModel.outcome.collect { outcome ->
                    if (outcome == null) return@collect
                    val consumed = legacyStorageViewModel.consumeOutcome() ?: return@collect
                    val display = consumed.displayName
                    if (display != null) {
                        Toast.makeText(
                            this@ShareInterceptActivity,
                            getString(R.string.toast_storage_dir_updated, display),
                            Toast.LENGTH_SHORT
                        ).show()
                        dispatchDownloadAndFinish(consumed.url, consumed.preset, consumed.metadata)
                    } else {
                        Toast.makeText(
                            this@ShareInterceptActivity,
                            getString(R.string.toast_storage_dir_error),
                            Toast.LENGTH_SHORT
                        ).show()
                        finish()
                    }
                }
            }
        }
        if (savedInstanceState != null) {
            restoreInstanceState(savedInstanceState)
            val restoredUrl = activeUrl
            if (restoredUrl != null) {
                ensureFormatSheetContent()
                if (metadataState is QuickFormatMetadataState.Loading) {
                    startPreviewMetadataFetch(restoredUrl)
                }
            } else {
                if (pendingClipboardRead) {
                    scheduleClipboardFocusTimeout()
                }
                if (pendingLegacyUrl == null &&
                    !pendingClipboardRead &&
                    !legacyStorageViewModel.hasActiveWork()
                ) {
                    finish()
                }
            }
        } else {
            processIntent(intent)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_URL, activeUrl)
        outState.putString(STATE_SELECTED_PRESET, selectedPreset.name)
        outState.putBoolean(STATE_PENDING_CLIPBOARD, pendingClipboardRead)
        outState.putLong(STATE_CLIPBOARD_DEADLINE_MS, clipboardTimeoutDeadlineMs)
        outState.putString(STATE_PENDING_LEGACY_URL, pendingLegacyUrl)
        outState.putString(STATE_PENDING_LEGACY_PRESET, pendingLegacyPreset?.name)
        pendingLegacyMetadata?.let { meta ->
            outState.putString(STATE_META_TITLE, meta.title)
            outState.putString(STATE_META_THUMB, meta.thumbnailUrl)
            outState.putLong(STATE_META_DURATION, meta.durationSeconds)
        }
        (metadataState as? QuickFormatMetadataState.Loaded)?.metadata?.let { meta ->
            outState.putString(STATE_LOADED_META_TITLE, meta.title)
            outState.putString(STATE_LOADED_META_THUMB, meta.thumbnailUrl)
            outState.putLong(STATE_LOADED_META_DURATION, meta.durationSeconds)
            outState.putBoolean(STATE_HAS_LOADED_META, true)
        } ?: run {
            outState.putBoolean(STATE_META_UNAVAILABLE, metadataState is QuickFormatMetadataState.Unavailable)
        }
    }

    private fun restoreInstanceState(state: Bundle) {
        activeUrl = state.getString(STATE_ACTIVE_URL)
        selectedPreset = DownloadPreset.fromName(state.getString(STATE_SELECTED_PRESET))
        pendingClipboardRead = state.getBoolean(STATE_PENDING_CLIPBOARD, false)
        clipboardTimeoutDeadlineMs = state.getLong(STATE_CLIPBOARD_DEADLINE_MS, 0L)
        pendingLegacyUrl = state.getString(STATE_PENDING_LEGACY_URL)
        pendingLegacyPreset = state.getString(STATE_PENDING_LEGACY_PRESET)?.let { DownloadPreset.fromName(it) }
        val legacyTitle = state.getString(STATE_META_TITLE)
        val legacyThumb = state.getString(STATE_META_THUMB)
        val legacyDuration = state.getLong(STATE_META_DURATION, 0L)
        if (legacyTitle != null || legacyThumb != null || legacyDuration > 0L) {
            pendingLegacyMetadata = MediaMetadata(legacyTitle, legacyThumb, legacyDuration)
        }
        metadataState = when {
            state.getBoolean(STATE_HAS_LOADED_META, false) -> QuickFormatMetadataState.Loaded(
                MediaMetadata(
                    title = state.getString(STATE_LOADED_META_TITLE),
                    thumbnailUrl = state.getString(STATE_LOADED_META_THUMB),
                    durationSeconds = state.getLong(STATE_LOADED_META_DURATION, 0L)
                )
            )
            state.getBoolean(STATE_META_UNAVAILABLE, false) -> QuickFormatMetadataState.Unavailable
            else -> QuickFormatMetadataState.Loading
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingClipboardRead) {
            pendingClipboardRead = false
            clipboardTimeoutDeadlineMs = 0L
            clipboardFocusTimeoutJob?.cancel()
            clipboardFocusTimeoutJob = null
            readClipboardAndDispatch()
        }
    }

    override fun onStop() {
        super.onStop()
        if (pendingClipboardRead && !isChangingConfigurations) {
            pendingClipboardRead = false
            clipboardTimeoutDeadlineMs = 0L
            clipboardFocusTimeoutJob?.cancel()
            clipboardFocusTimeoutJob = null
            finish()
        }
    }

    private fun processIntent(intent: Intent?) {
        if (intent == null) {
            finish()
            return
        }

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val url = UrlValidator.extractUrl(sharedText)
                if (url == null) {
                    Toast.makeText(
                        this,
                        getString(R.string.toast_invalid_url),
                        Toast.LENGTH_SHORT
                    ).show()
                    finish()
                    return
                }
                handleExtractedUrl(url)
            }
            ACTION_CLIPBOARD_DOWNLOAD -> {
                val token = intent.getStringExtra(EXTRA_INTERNAL_TOKEN)
                if (token != SwiftGrabApp.internalTileToken) {
                    Log.w(TAG, "Rejected unauthorized ACTION_CLIPBOARD_DOWNLOAD from external caller")
                    finish()
                    return
                }

                if (hasWindowFocus()) {
                    readClipboardAndDispatch()
                } else {
                    pendingClipboardRead = true
                    clipboardTimeoutDeadlineMs = SystemClock.elapsedRealtime() + CLIPBOARD_FOCUS_TIMEOUT_MS
                    scheduleClipboardFocusTimeout()
                }
            }
            else -> {
                finish()
            }
        }
    }

    private fun scheduleClipboardFocusTimeout() {
        clipboardFocusTimeoutJob?.cancel()
        val remainingMs = if (clipboardTimeoutDeadlineMs > 0L) {
            (clipboardTimeoutDeadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        } else {
            CLIPBOARD_FOCUS_TIMEOUT_MS
        }
        if (remainingMs == 0L) {
            Log.w(TAG, "Timed out waiting for window focus to read clipboard")
            pendingClipboardRead = false
            clipboardTimeoutDeadlineMs = 0L
            if (!isFinishing) {
                finish()
            }
            return
        }
        clipboardFocusTimeoutJob = lifecycleScope.launch {
            delay(remainingMs)
            if (pendingClipboardRead && !isFinishing) {
                Log.w(TAG, "Timed out waiting for window focus to read clipboard")
                pendingClipboardRead = false
                clipboardTimeoutDeadlineMs = 0L
                finish()
            }
        }
    }

    private fun readClipboardAndDispatch() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = try {
            val clipData = clipboard?.primaryClip
            if (clipData != null && clipData.itemCount > 0) {
                clipData.getItemAt(0)?.coerceToText(this)?.toString()
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read clipboard in ShareInterceptActivity", e)
            null
        }

        val url = UrlValidator.extractUrl(clipText)
        if (url == null) {
            Toast.makeText(
                this,
                getString(R.string.toast_clipboard_empty),
                Toast.LENGTH_SHORT
            ).show()
            finish()
            return
        }

        val prefs = (application as SwiftGrabApp).userPreferences
        prefs.setLastHandledClipboardUrl(url)
        handleExtractedUrl(url)
    }

    private fun handleExtractedUrl(url: String) {
        val prefs = (application as SwiftGrabApp).userPreferences
        val defaultPreset = prefs.getDefaultPreset()
        val forceSheet = intent?.getBooleanExtra(EXTRA_FORCE_FORMAT_SHEET, false) == true

        if (prefs.isInstantShareMode() && !forceSheet) {
            startDownloadAndFinish(url, defaultPreset)
        } else {
            showFormatSheet(url, defaultPreset)
        }
    }

    private fun showFormatSheet(url: String, defaultPreset: DownloadPreset) {
        activeUrl = url
        selectedPreset = defaultPreset
        startPreviewMetadataFetch(url)
        ensureFormatSheetContent()
    }

    private fun ensureFormatSheetContent() {
        if (contentInitialized) return
        contentInitialized = true
        setContent {
            SwiftGrabTheme {
                val currentUrl = activeUrl
                if (currentUrl != null) {
                    QuickFormatSheet(
                        url = currentUrl,
                        selectedPreset = selectedPreset,
                        metadataState = metadataState,
                        onSelectPreset = { selectedPreset = it },
                        onStartDownload = {
                            val resolvedMetadata = (metadataState as? QuickFormatMetadataState.Loaded)?.metadata
                            cancelPreviewMetadataFetch()
                            startDownloadAndFinish(currentUrl, selectedPreset, resolvedMetadata)
                        },
                        onDismiss = {
                            cancelPreviewMetadataFetch()
                            finish()
                        }
                    )
                }
            }
        }
    }

    private fun startPreviewMetadataFetch(url: String) {
        cancelPreviewMetadataFetch()
        metadataState = QuickFormatMetadataState.Loading
        val processId = "preview_${UUID.randomUUID()}"
        activePreviewProcessId = processId

        metadataJob = lifecycleScope.launch {
            val app = application as SwiftGrabApp
            val cookiesFile = withContext(Dispatchers.IO) {
                if (CookieStorageManager.isXDomain(url)) {
                    CookieStorageManager.getXCookiesFile(this@ShareInterceptActivity)
                } else {
                    null
                }
            }
            val result = withTimeoutOrNull(PREVIEW_METADATA_TIMEOUT_MS) {
                MediaMetadataExtractor.fetch(
                    app = app,
                    url = url,
                    cookiesFile = cookiesFile,
                    processId = processId
                )
            }
            if (activePreviewProcessId == processId) {
                activePreviewProcessId = null
            }
            if (activeUrl == url) {
                metadataState = if (result != null) {
                    QuickFormatMetadataState.Loaded(result)
                } else {
                    QuickFormatMetadataState.Unavailable
                }
            }
        }
    }

    private fun cancelPreviewMetadataFetch() {
        metadataJob?.cancel()
        metadataJob = null
        val processId = activePreviewProcessId
        activePreviewProcessId = null
        if (processId != null) {
            (application as? SwiftGrabApp)?.destroyProcessAsync(processId)
        }
    }

    override fun onDestroy() {
        clipboardFocusTimeoutJob?.cancel()
        cancelPreviewMetadataFetch()
        super.onDestroy()
    }

    private fun startDownloadAndFinish(
        url: String,
        preset: DownloadPreset,
        metadata: MediaMetadata? = null
    ) {
        val prefs = (application as SwiftGrabApp).userPreferences
        if (StorageHelper.needsLegacyWritePermission(this, prefs.getCustomDownloadUri())) {
            activeUrl = null
            pendingLegacyUrl = url
            pendingLegacyPreset = preset
            pendingLegacyMetadata = metadata
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        dispatchDownloadAndFinish(url, preset, metadata)
    }

    private fun dispatchDownloadAndFinish(
        url: String,
        preset: DownloadPreset,
        metadata: MediaMetadata? = null
    ) {
        val started = DownloadForegroundService.startDownload(
            context = this,
            url = url,
            preset = preset,
            title = metadata?.title,
            thumbnailUrl = metadata?.thumbnailUrl,
            durationSeconds = metadata?.durationSeconds ?: 0L
        )
        val toastText = if (started) {
            val domain = UrlValidator.extractDomain(url)
            getString(R.string.toast_download_started, domain.ifBlank { url })
        } else {
            getString(R.string.toast_service_start_failed)
        }
        Toast.makeText(
            this,
            toastText,
            Toast.LENGTH_SHORT
        ).show()
        finish()
    }

    companion object {
        private const val TAG = "ShareInterceptActivity"
        private const val PREVIEW_METADATA_TIMEOUT_MS = 12_000L
        private const val CLIPBOARD_FOCUS_TIMEOUT_MS = 2_000L
        const val ACTION_CLIPBOARD_DOWNLOAD = "com.example.swiftgrab.action.CLIPBOARD_DOWNLOAD"
        const val EXTRA_FORCE_FORMAT_SHEET = "extra_force_format_sheet"
        const val EXTRA_INTERNAL_TOKEN = "extra_internal_token"

        private const val STATE_ACTIVE_URL = "state_active_url"
        private const val STATE_SELECTED_PRESET = "state_selected_preset"
        private const val STATE_PENDING_CLIPBOARD = "state_pending_clipboard"
        private const val STATE_CLIPBOARD_DEADLINE_MS = "state_clipboard_deadline_ms"
        private const val STATE_PENDING_LEGACY_URL = "state_pending_legacy_url"
        private const val STATE_PENDING_LEGACY_PRESET = "state_pending_legacy_preset"
        private const val STATE_META_TITLE = "state_meta_title"
        private const val STATE_META_THUMB = "state_meta_thumb"
        private const val STATE_META_DURATION = "state_meta_duration"
        private const val STATE_HAS_LOADED_META = "state_has_loaded_meta"
        private const val STATE_LOADED_META_TITLE = "state_loaded_meta_title"
        private const val STATE_LOADED_META_THUMB = "state_loaded_meta_thumb"
        private const val STATE_LOADED_META_DURATION = "state_loaded_meta_duration"
        private const val STATE_META_UNAVAILABLE = "state_meta_unavailable"
    }
}

internal data class ShareLegacySaveOutcome(
    val displayName: String?,
    val url: String,
    val preset: DownloadPreset,
    val metadata: MediaMetadata?
)

internal class ShareLegacyStorageViewModel(
    application: Application
) : AndroidViewModel(application) {

    private var saveJob: Job? = null
    private val _outcome = MutableStateFlow<ShareLegacySaveOutcome?>(null)
    val outcome: StateFlow<ShareLegacySaveOutcome?> = _outcome.asStateFlow()

    fun hasActiveWork(): Boolean = saveJob?.isActive == true || _outcome.value != null

    fun saveFolderAndPrepare(
        uri: Uri,
        url: String,
        preset: DownloadPreset,
        metadata: MediaMetadata?
    ) {
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launch {
            val app = getApplication<SwiftGrabApp>()
            val display = withContext(Dispatchers.IO) {
                StorageHelper.saveCustomTreeUri(app, uri, app.userPreferences)
            }
            _outcome.value = ShareLegacySaveOutcome(
                displayName = display,
                url = url,
                preset = preset,
                metadata = metadata
            )
        }
    }

    fun consumeOutcome(): ShareLegacySaveOutcome? {
        val current = _outcome.value ?: return null
        _outcome.value = null
        return current
    }
}
