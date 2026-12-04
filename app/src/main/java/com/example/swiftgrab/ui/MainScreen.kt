package com.example.swiftgrab.ui

import android.Manifest
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.swiftgrab.BuildConfig
import com.example.swiftgrab.R
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.data.repository.LiveProgress
import com.example.swiftgrab.ui.components.AddManualUrlDialog
import com.example.swiftgrab.ui.components.ClearCompletedConfirmDialog
import com.example.swiftgrab.ui.components.ClipboardSuggestionBanner
import com.example.swiftgrab.ui.components.DownloadTaskCard
import com.example.swiftgrab.ui.components.EmptyStateView
import com.example.swiftgrab.ui.components.SettingsBottomSheet
import com.example.swiftgrab.ui.components.SwiftGrabAppIconTile
import com.example.swiftgrab.ui.components.SwiftGrabHorizontalLockup
import com.example.swiftgrab.ui.components.TaskErrorDialog
import com.example.swiftgrab.ui.components.UpdateAvailableDialog
import com.example.swiftgrab.ui.components.XLoginDialog
import com.example.swiftgrab.ui.theme.SwiftGrabTheme
import com.example.swiftgrab.update.AppUpdateManager
import kotlinx.coroutines.launch

@Composable
fun MainRoute(
    viewModel: DownloadViewModel,
    onOpenFile: (String) -> Unit,
    onShareFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val liveProgressState = viewModel.liveProgress.collectAsStateWithLifecycle()
    val liveProgressProvider: (String) -> LiveProgress? = remember(liveProgressState) {
        { taskId -> liveProgressState.value[taskId] }
    }
    val context = LocalContext.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    var isSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var isXLoginDialogOpen by rememberSaveable { mutableStateOf(false) }
    var xLoginDialogSessionId by rememberSaveable { mutableLongStateOf(0L) }
    var isManualDialogOpen by rememberSaveable { mutableStateOf(false) }
    var isClearCompletedConfirmOpen by rememberSaveable { mutableStateOf(false) }
    var selectedErrorTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedErrorTask = remember(selectedErrorTaskId, uiState.tasks) {
        selectedErrorTaskId?.let { id -> uiState.tasks.firstOrNull { it.id == id } }
    }

    val legacySafPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.completeLegacyStoragePicker(uri)
        } else {
            Toast.makeText(
                context,
                resources.getString(R.string.toast_legacy_storage_denied),
                Toast.LENGTH_SHORT
            ).show()
            viewModel.clearPendingLegacyStorageDownload()
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.executePendingLegacyStorageDownload()
        } else {
            Toast.makeText(
                context,
                resources.getString(R.string.toast_legacy_storage_denied),
                Toast.LENGTH_SHORT
            ).show()
            legacySafPickerLauncher.launch(null)
        }
    }

    val unacknowledgedPermissionPrompt by viewModel.unacknowledgedLegacyPermissionRequest.collectAsStateWithLifecycle()
    LaunchedEffect(unacknowledgedPermissionPrompt, legacyStoragePermissionLauncher) {
        val prompt = unacknowledgedPermissionPrompt ?: return@LaunchedEffect
        viewModel.acknowledgeLegacyStoragePermissionPrompt(prompt.requestId)
        legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    val settingsFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val display = viewModel.setStorageDirFromUri(uri)
                if (display != null) {
                    Toast.makeText(
                        context,
                        resources.getString(R.string.toast_storage_dir_updated, display),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        context,
                        resources.getString(R.string.toast_storage_dir_error),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(viewModel, context) {
        viewModel.uiEvents.collect { event ->
            when (event) {
                is DownloadUiEvent.RequestLegacyStoragePermission -> Unit
                is DownloadUiEvent.LaunchApkInstaller -> {
                    if (viewModel.canLaunchApkInstaller(event.downloadId, event.releaseTag) &&
                        !AppUpdateManager.launchApkInstaller(context, event.apkUri)
                    ) {
                        Toast.makeText(
                            context,
                            resources.getString(R.string.toast_update_installer_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is DownloadUiEvent.OpenUnknownSourcesSettings -> {
                    if (!AppUpdateManager.launchUnknownSourcesSettings(context)) {
                        Toast.makeText(
                            context,
                            resources.getString(R.string.toast_update_settings_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is DownloadUiEvent.OpenReleasePage -> {
                    AppUpdateManager.openReleasePage(context, event.url)
                }
                is DownloadUiEvent.ShowToast -> {
                    val msg = if (event.formatArg != null) {
                        resources.getString(event.messageRes, event.formatArg)
                    } else {
                        resources.getString(event.messageRes)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    MainScreen(
        uiState = uiState,
        liveProgressProvider = liveProgressProvider,
        onSetFilter = viewModel::setFilter,
        onDownloadVideoFromBanner = { url -> viewModel.startDownload(url, DownloadPreset.BEST_VIDEO) },
        onDownloadAudioFromBanner = { url -> viewModel.startDownload(url, DownloadPreset.AUDIO_ONLY) },
        onDismissBanner = viewModel::dismissClipboardBanner,
        onPauseTask = viewModel::pauseTask,
        onResumeTask = viewModel::resumeTask,
        onCancelTask = viewModel::cancelTask,
        onDeleteTask = viewModel::deleteTask,
        onRetryTask = viewModel::retryTask,
        onClearCompletedTasks = { isClearCompletedConfirmOpen = true },
        onOpenFile = onOpenFile,
        onShareFile = onShareFile,
        onOpenSettings = { isSettingsOpen = true },
        onOpenManualDialog = { isManualDialogOpen = true },
        onShowErrorTask = { task -> selectedErrorTaskId = task.id },
        modifier = modifier
    )

    if (isSettingsOpen) {
        SettingsBottomSheet(
            settings = uiState.settings,
            ytDlpVersion = uiState.ytDlpVersion,
            updateState = uiState.ytdlUpdateStatus,
            isXLoggedIn = uiState.isXLoggedIn,
            appUpdateState = uiState.appUpdateState,
            currentAppVersion = BuildConfig.VERSION_NAME,
            onToggleInstantShare = viewModel::setInstantShareMode,
            onSelectDefaultPreset = viewModel::setDefaultPreset,
            onToggleAutoStartClipboard = viewModel::setAutoStartClipboard,
            onCheckYtDlpUpdate = viewModel::updateYoutubeDL,
            onCheckAppUpdate = { viewModel.checkForAppUpdate(manual = true) },
            onShowUpdateDialog = {
                isSettingsOpen = false
                viewModel.showUpdateDialogOrCheck()
            },
            onOpenXLogin = {
                xLoginDialogSessionId++
                isXLoginDialogOpen = true
            },
            onLogoutX = {
                viewModel.logoutXAccount()
                Toast.makeText(
                    context,
                    resources.getString(R.string.toast_x_logout_success),
                    Toast.LENGTH_SHORT
                ).show()
            },
            onPickStorageDir = { settingsFolderPickerLauncher.launch(null) },
            onResetStorageDir = {
                coroutineScope.launch {
                    if (viewModel.resetStorageDir()) {
                        Toast.makeText(
                            context,
                            resources.getString(R.string.toast_storage_dir_reset),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            resources.getString(R.string.toast_storage_dir_reset_error),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onDismiss = {
                viewModel.resetUpdateStatus()
                isSettingsOpen = false
            }
        )
    }

    val availableUpdate = (uiState.appUpdateState as? AppUpdateState.UpdateAvailable)?.info
    if (uiState.isUpdateDialogVisible && availableUpdate != null) {
        UpdateAvailableDialog(
            updateInfo = availableUpdate,
            currentVersion = BuildConfig.VERSION_NAME,
            downloadState = uiState.apkDownloadState,
            onDownloadAndInstall = { viewModel.startAppUpdateDownload(availableUpdate) },
            onInstallNow = viewModel::installDownloadedApk,
            onOpenInstallPermissionSettings = viewModel::openInstallPermissionSettings,
            onOpenGitHub = { viewModel.openReleaseOnGitHub(availableUpdate.htmlUrl) },
            onDismiss = viewModel::dismissUpdateDialog
        )
    }

    if (isXLoginDialogOpen) {
        val activeSessionId = xLoginDialogSessionId
        XLoginDialog(
            onDismiss = {
                if (xLoginDialogSessionId == activeSessionId) {
                    isXLoginDialogOpen = false
                }
            },
            onLoginSuccess = {
                viewModel.refreshXLoginState()
                if (xLoginDialogSessionId == activeSessionId) {
                    isXLoginDialogOpen = false
                }
            },
            isAlreadyLoggedIn = uiState.isXLoggedIn,
            onFlushCookies = {
                val app = context.applicationContext as? SwiftGrabApp ?: return@XLoginDialog
                coroutineScope.launch {
                    app.flushWebViewCookies().onFailure { error ->
                        Log.w("MainRoute", "Failed to flush WebView cookies", error)
                    }
                }
            }
        )
    }

    if (isManualDialogOpen) {
        AddManualUrlDialog(
            defaultPreset = uiState.settings.defaultPreset,
            onDismiss = { isManualDialogOpen = false },
            onStartDownloads = { urls, preset ->
                if (urls.size == 1) {
                    viewModel.startDownload(urls.first(), preset)
                } else {
                    viewModel.startBatchDownloads(urls, preset)
                }
                isManualDialogOpen = false
            }
        )
    }

    if (isClearCompletedConfirmOpen) {
        ClearCompletedConfirmDialog(
            onConfirm = {
                isClearCompletedConfirmOpen = false
                viewModel.clearCompletedTasks()
            },
            onDismiss = { isClearCompletedConfirmOpen = false }
        )
    }

    selectedErrorTask?.let { task ->
        TaskErrorDialog(
            task = task,
            onCopyError = { copied -> viewModel.markClipboardTextHandled(copied) },
            onDismiss = { selectedErrorTaskId = null }
        )
    }
}

/**
 * Layar utama aplikasi yang menampilkan daftar unduhan, filter status, saran clipboard,
 * dan aksi cepat untuk menambah tautan atau membuka pengaturan.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    uiState: DownloadUiState,
    onSetFilter: (TaskFilter) -> Unit,
    onDownloadVideoFromBanner: (String) -> Unit,
    onDownloadAudioFromBanner: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onRetryTask: (DownloadTaskEntity) -> Unit,
    onClearCompletedTasks: () -> Unit,
    onOpenFile: (String) -> Unit,
    onShareFile: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenManualDialog: () -> Unit,
    onShowErrorTask: (DownloadTaskEntity) -> Unit,
    modifier: Modifier = Modifier,
    liveProgressProvider: (String) -> LiveProgress? = { null }
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val layoutDirection = LocalLayoutDirection.current

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SwiftGrabHorizontalLockup(
                            symbolSize = 24.dp,
                            wordmarkHeight = 16.dp
                        )
                        EngineStatusBadge(isReady = uiState.isEngineReady)
                    }
                },
                actions = {
                    val hasCompleted = uiState.taskCounts.completed > 0
                    if (hasCompleted) {
                        TopBarActionButton(
                            icon = Icons.Rounded.DeleteSweep,
                            contentDescription = stringResource(R.string.btn_clear_completed),
                            onClick = onClearCompletedTasks
                        )
                    }

                    TopBarActionButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.cd_settings),
                        onClick = onOpenSettings
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenManualDialog,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.AddLink,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp)
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.btn_manual_link),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = MaterialTheme.shapes.medium,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 2.dp,
                    pressedElevation = 4.dp
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection)
                )
                .consumeWindowInsets(innerPadding)
        ) {
            // Filter Chips Strip
            FilterChipRow(
                activeFilter = uiState.activeFilter,
                counts = uiState.taskCounts,
                onSelectFilter = onSetFilter,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )

            ClipboardSuggestionBanner(
                url = uiState.clipboardSuggestionUrl,
                onDownloadVideo = onDownloadVideoFromBanner,
                onDownloadAudio = onDownloadAudioFromBanner,
                onDismiss = onDismissBanner,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = if (uiState.clipboardSuggestionUrl.isNullOrBlank()) 0.dp else 8.dp)
            )

            val showEmptyState = uiState.filteredTasks.isEmpty() &&
                (uiState.activeFilter != TaskFilter.ALL || uiState.clipboardSuggestionUrl.isNullOrBlank())

            // Content List or Empty State
            if (showEmptyState) {
                EmptyStateView(
                    filter = uiState.activeFilter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = innerPadding.calculateBottomPadding() + 92.dp)
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = innerPadding.calculateBottomPadding() + 92.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    // Task Cards with stable keys and deferred progress reads
                    items(
                        items = uiState.filteredTasks,
                        key = { it.id },
                        contentType = { "download_task_card" }
                    ) { task ->
                        val taskProgressProvider = remember(task.id, liveProgressProvider) {
                            { liveProgressProvider(task.id) }
                        }
                        DownloadTaskCard(
                            task = task,
                            liveProgressProvider = taskProgressProvider,
                            onPause = onPauseTask,
                            onResume = onResumeTask,
                            onCancel = onCancelTask,
                            onDelete = onDeleteTask,
                            onOpenFile = onOpenFile,
                            onShareFile = onShareFile,
                            onRetry = onRetryTask,
                            onShowError = onShowErrorTask
                        )
                    }
                }
            }
        }
    }
}

/**
 * Tombol aksi app bar bertarget sentuh 48dp dengan kontainer squircle tonal 36dp dan border presisi.
 */
@Composable
private fun TopBarActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Lencana indikator kesiapan mesin yt-dlp dan aria2c pada app bar.
 */
@Composable
private fun EngineStatusBadge(
    isReady: Boolean,
    modifier: Modifier = Modifier
) {
    val statusText = if (isReady) {
        stringResource(R.string.engine_ready)
    } else {
        stringResource(R.string.engine_initializing)
    }
    val containerColor = if (isReady) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
    } else {
        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
    }
    val borderColor = if (isReady) {
        MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
    }
    val dotColor = if (isReady) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.tertiary
    }
    val textColor = if (isReady) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }

    Surface(
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.semantics(mergeDescendants = true) {}
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FilterChipRow(
    activeFilter: TaskFilter,
    counts: TaskCounts,
    onSelectFilter: (TaskFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
    ) {
        TaskFilter.entries.forEach { filter ->
            val count = when (filter) {
                TaskFilter.ALL -> counts.all
                TaskFilter.ACTIVE -> counts.active
                TaskFilter.COMPLETED -> counts.completed
                TaskFilter.FAILED -> counts.failed
            }

            SwiftGrabFilterChip(
                label = "${stringResource(filter.titleRes)} ($count)",
                selected = filter == activeFilter,
                onClick = { onSelectFilter(filter) }
            )
        }
    }
}

@Composable
internal fun SwiftGrabFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                )
            )
        },
        leadingIcon = null,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outlineVariant,
            selectedBorderColor = Color.Transparent
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    )
}

private fun previewSampleTasks(): List<DownloadTaskEntity> = listOf(
    DownloadTaskEntity(
        id = "1",
        url = "https://youtube.com/watch?v=1",
        title = "Sample Active Download Video",
        formatLabel = "MP4 1080p",
        status = DownloadStatus.DOWNLOADING,
        progress = 55.4f,
        downloadedBytes = 35_000_000L,
        totalBytes = 63_000_000L,
        speed = "6.2 MB/s",
        eta = "00:05"
    ),
    DownloadTaskEntity(
        id = "2",
        url = "https://youtube.com/watch?v=2",
        title = "Finished Podcast Audio Mix",
        formatLabel = "MP3",
        audioOnly = true,
        status = DownloadStatus.COMPLETED,
        progress = 100f,
        downloadedBytes = 18_400_000L,
        totalBytes = 18_400_000L,
        outputPath = "Download/SwiftGrab/podcast.mp3"
    )
)

@Composable
private fun MainScreenPreviewHost(
    darkTheme: Boolean,
    uiState: DownloadUiState
) {
    SwiftGrabTheme(darkTheme = darkTheme) {
        MainScreen(
            uiState = uiState,
            onSetFilter = {},
            onDownloadVideoFromBanner = {},
            onDownloadAudioFromBanner = {},
            onDismissBanner = {},
            onPauseTask = {},
            onResumeTask = {},
            onCancelTask = {},
            onDeleteTask = {},
            onRetryTask = {},
            onClearCompletedTasks = {},
            onOpenFile = {},
            onShareFile = {},
            onOpenSettings = {},
            onOpenManualDialog = {},
            onShowErrorTask = {}
        )
    }
}

@Preview(name = "MainScreen Populated Dark", showBackground = true)
@Composable
private fun MainScreenPopulatedDarkPreview() {
    val tasks = previewSampleTasks()
    MainScreenPreviewHost(
        darkTheme = true,
        uiState = DownloadUiState(
            isEngineReady = true,
            tasks = tasks,
            filteredTasks = tasks,
            clipboardSuggestionUrl = "https://www.youtube.com/watch?v=xyz"
        )
    )
}

@Preview(name = "MainScreen Populated Light", showBackground = true)
@Composable
private fun MainScreenPopulatedLightPreview() {
    val tasks = previewSampleTasks()
    MainScreenPreviewHost(
        darkTheme = false,
        uiState = DownloadUiState(
            isEngineReady = true,
            tasks = tasks,
            filteredTasks = tasks,
            clipboardSuggestionUrl = "https://www.youtube.com/watch?v=xyz"
        )
    )
}

@Preview(name = "MainScreen Empty Dark", showBackground = true)
@Composable
private fun MainScreenEmptyDarkPreview() {
    MainScreenPreviewHost(
        darkTheme = true,
        uiState = DownloadUiState(
            isEngineReady = true,
            activeFilter = TaskFilter.ALL
        )
    )
}

@Preview(name = "MainScreen Empty Light", showBackground = true)
@Composable
private fun MainScreenEmptyLightPreview() {
    MainScreenPreviewHost(
        darkTheme = false,
        uiState = DownloadUiState(
            isEngineReady = false,
            activeFilter = TaskFilter.ALL
        )
    )
}
