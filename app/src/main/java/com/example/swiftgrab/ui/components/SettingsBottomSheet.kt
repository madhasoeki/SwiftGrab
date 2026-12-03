package com.example.swiftgrab.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.swiftgrab.R
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.data.prefs.SwiftGrabSettings
import com.example.swiftgrab.service.DownloadFileManager
import com.example.swiftgrab.ui.AppUpdateState
import com.example.swiftgrab.ui.YtDlpUpdateState
import com.example.swiftgrab.ui.theme.SwiftGrabTheme
import com.example.swiftgrab.update.AppUpdateInfo
import com.example.swiftgrab.util.StorageHelper

/**
 * Lembar pengaturan aplikasi untuk mengonfigurasi preferensi unduhan, format default,
 * clipboard auto-start, pembaruan yt-dlp, dan autentikasi akun X.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    settings: SwiftGrabSettings,
    ytDlpVersion: String,
    updateState: YtDlpUpdateState,
    isXLoggedIn: Boolean,
    appUpdateState: AppUpdateState,
    currentAppVersion: String,
    onToggleInstantShare: (Boolean) -> Unit,
    onSelectDefaultPreset: (DownloadPreset) -> Unit,
    onToggleAutoStartClipboard: (Boolean) -> Unit,
    onCheckYtDlpUpdate: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onShowUpdateDialog: () -> Unit,
    onOpenXLogin: () -> Unit,
    onLogoutX: () -> Unit,
    onPickStorageDir: () -> Unit,
    onResetStorageDir: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline)
        },
        modifier = modifier
    ) {
        SettingsBottomSheetContent(
            settings = settings,
            ytDlpVersion = ytDlpVersion,
            updateState = updateState,
            isXLoggedIn = isXLoggedIn,
            appUpdateState = appUpdateState,
            currentAppVersion = currentAppVersion,
            onToggleInstantShare = onToggleInstantShare,
            onSelectDefaultPreset = onSelectDefaultPreset,
            onToggleAutoStartClipboard = onToggleAutoStartClipboard,
            onCheckYtDlpUpdate = onCheckYtDlpUpdate,
            onCheckAppUpdate = onCheckAppUpdate,
            onShowUpdateDialog = onShowUpdateDialog,
            onOpenXLogin = onOpenXLogin,
            onLogoutX = onLogoutX,
            onPickStorageDir = onPickStorageDir,
            onResetStorageDir = onResetStorageDir,
            onDismiss = onDismiss
        )
    }
}

@Composable
internal fun SettingsBottomSheetContent(
    settings: SwiftGrabSettings,
    ytDlpVersion: String,
    updateState: YtDlpUpdateState,
    isXLoggedIn: Boolean,
    appUpdateState: AppUpdateState,
    currentAppVersion: String,
    onToggleInstantShare: (Boolean) -> Unit,
    onSelectDefaultPreset: (DownloadPreset) -> Unit,
    onToggleAutoStartClipboard: (Boolean) -> Unit,
    onCheckYtDlpUpdate: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onShowUpdateDialog: () -> Unit,
    onOpenXLogin: () -> Unit,
    onLogoutX: () -> Unit,
    onPickStorageDir: () -> Unit,
    onResetStorageDir: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    defaultStorageDisplayPath: String = remember { DownloadFileManager.getDisplayDefaultDownloadPath() }
) {
    val customUriLabel = remember(settings.customDownloadUri) {
        settings.customDownloadUri?.let { StorageHelper.getDisplayLabelFromTreeUri(it.toUri()) }
    }
    val storageDir = settings.customDownloadPath
        ?: customUriLabel
        ?: defaultStorageDisplayPath
    val isCustomStorage = settings.customDownloadPath != null || settings.customDownloadUri != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp)
    ) {
        BrandIdentityHeaderCard(
            currentAppVersion = currentAppVersion,
            onDismiss = onDismiss
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() }
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Section 1: Share Mode (Instant 1-Tap vs Quick Format Sheet)
        SectionHeader(
            title = stringResource(R.string.settings_share_mode),
            icon = Icons.Rounded.FlashOn
        )
        Spacer(modifier = Modifier.height(8.dp))
        SettingsToggleCard(
            title = stringResource(R.string.settings_one_tap),
            description = if (settings.instantShareMode) {
                stringResource(R.string.settings_one_tap_desc)
            } else {
                stringResource(R.string.settings_format_sheet_desc)
            },
            checked = settings.instantShareMode,
            onCheckedChange = onToggleInstantShare
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Section 2: Default Preset
        SectionHeader(
            title = stringResource(R.string.settings_default_preset),
            icon = Icons.Rounded.HighQuality
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
        ) {
            DownloadPreset.entries.forEach { preset ->
                SwiftGrabPresetOptionCard(
                    preset = preset,
                    isSelected = preset == settings.defaultPreset,
                    onClick = { onSelectDefaultPreset(preset) }
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Section 3: Auto-Clipboard
        SectionHeader(
            title = stringResource(R.string.settings_auto_clipboard),
            icon = Icons.Rounded.ContentPaste
        )
        Spacer(modifier = Modifier.height(8.dp))
        SettingsToggleCard(
            title = stringResource(R.string.settings_auto_clipboard),
            description = stringResource(R.string.settings_auto_clipboard_desc),
            checked = settings.autoStartClipboard,
            onCheckedChange = onToggleAutoStartClipboard
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Section 4: Akun X / Twitter
        SectionHeader(
            title = stringResource(R.string.x_account_section_title),
            icon = Icons.Rounded.Security
        )
        Spacer(modifier = Modifier.height(8.dp))
        XAccountCard(
            isXLoggedIn = isXLoggedIn,
            onOpenXLogin = onOpenXLogin,
            onLogoutX = onLogoutX
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Section 5: Storage Directory
        SectionHeader(
            title = stringResource(R.string.settings_storage_dir),
            icon = Icons.Rounded.Folder
        )
        Spacer(modifier = Modifier.height(8.dp))
        StorageDirectoryCard(
            storageDir = storageDir,
            isCustomStorage = isCustomStorage,
            onPickStorageDir = onPickStorageDir,
            onResetStorageDir = onResetStorageDir
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Section 6: yt-dlp Binary Update
        SectionHeader(
            title = stringResource(R.string.settings_ytdlp_update),
            icon = Icons.Rounded.SystemUpdate
        )
        Spacer(modifier = Modifier.height(8.dp))
        YtDlpUpdateCard(
            ytDlpVersion = ytDlpVersion,
            updateState = updateState,
            onCheckYtDlpUpdate = onCheckYtDlpUpdate
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Section 7: In-App Auto-Updater (SwiftGrab Application)
        SectionHeader(
            title = stringResource(R.string.settings_app_update),
            icon = Icons.Rounded.SystemUpdate
        )
        Spacer(modifier = Modifier.height(8.dp))
        AppUpdateCard(
            currentAppVersion = currentAppVersion,
            appUpdateState = appUpdateState,
            onCheckAppUpdate = onCheckAppUpdate,
            onShowUpdateDialog = onShowUpdateDialog
        )
    }
}

@Composable
private fun SettingsBottomSheetPreviewContainer(
    darkTheme: Boolean,
    settings: SwiftGrabSettings,
    updateState: YtDlpUpdateState,
    isXLoggedIn: Boolean,
    appUpdateState: AppUpdateState
) {
    SwiftGrabTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            SettingsBottomSheetContent(
                settings = settings,
                ytDlpVersion = "2026.03.17",
                updateState = updateState,
                isXLoggedIn = isXLoggedIn,
                appUpdateState = appUpdateState,
                currentAppVersion = "0.0.5",
                onToggleInstantShare = {},
                onSelectDefaultPreset = {},
                onToggleAutoStartClipboard = {},
                onCheckYtDlpUpdate = {},
                onCheckAppUpdate = {},
                onShowUpdateDialog = {},
                onOpenXLogin = {},
                onLogoutX = {},
                onPickStorageDir = {},
                onResetStorageDir = {},
                onDismiss = {},
                defaultStorageDisplayPath = "/storage/emulated/0/Download/SwiftGrab"
            )
        }
    }
}

@Preview(name = "SettingsBottomSheet Default Dark", showBackground = true, heightDp = 1500)
@Composable
private fun SettingsBottomSheetDefaultDarkPreview() {
    SettingsBottomSheetPreviewContainer(
        darkTheme = true,
        settings = SwiftGrabSettings(),
        updateState = YtDlpUpdateState.Idle,
        isXLoggedIn = false,
        appUpdateState = AppUpdateState.Idle
    )
}

@Preview(name = "SettingsBottomSheet Default Light", showBackground = true, heightDp = 1500)
@Composable
private fun SettingsBottomSheetDefaultLightPreview() {
    SettingsBottomSheetPreviewContainer(
        darkTheme = false,
        settings = SwiftGrabSettings(),
        updateState = YtDlpUpdateState.Idle,
        isXLoggedIn = false,
        appUpdateState = AppUpdateState.Idle
    )
}

@Preview(name = "SettingsBottomSheet Active Dark", showBackground = true, heightDp = 1620)
@Composable
private fun SettingsBottomSheetActiveDarkPreview() {
    SettingsBottomSheetPreviewContainer(
        darkTheme = true,
        settings = SwiftGrabSettings(
            instantShareMode = false,
            defaultPreset = DownloadPreset.DATA_SAVER,
            autoStartClipboard = true,
            customDownloadPath = "/storage/emulated/0/Movies/SwiftGrab"
        ),
        updateState = YtDlpUpdateState.Success("2026.03.18"),
        isXLoggedIn = true,
        appUpdateState = AppUpdateState.UpdateAvailable(
            AppUpdateInfo(
                versionName = "0.0.6",
                tagName = "v0.0.6",
                changelog = "Pembaruan desain Meteor Catch",
                htmlUrl = "https://github.com/example/SwiftGrab/releases/tag/v0.0.6",
                apkDownloadUrl = null,
                apkFileName = null
            )
        )
    )
}

@Preview(name = "SettingsBottomSheet Active Light", showBackground = true, heightDp = 1620)
@Composable
private fun SettingsBottomSheetActiveLightPreview() {
    SettingsBottomSheetPreviewContainer(
        darkTheme = false,
        settings = SwiftGrabSettings(
            instantShareMode = false,
            defaultPreset = DownloadPreset.AUDIO_ONLY,
            autoStartClipboard = true,
            customDownloadPath = "/storage/emulated/0/Music/SwiftGrab"
        ),
        updateState = YtDlpUpdateState.Success("2026.03.18"),
        isXLoggedIn = true,
        appUpdateState = AppUpdateState.UpdateAvailable(
            AppUpdateInfo(
                versionName = "0.0.6",
                tagName = "v0.0.6",
                changelog = "Pembaruan desain Meteor Catch",
                htmlUrl = "https://github.com/example/SwiftGrab/releases/tag/v0.0.6",
                apkDownloadUrl = null,
                apkFileName = null
            )
        )
    )
}
