package com.example.swiftgrab.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.example.swiftgrab.util.StorageHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SwiftGrabSettings(
    val instantShareMode: Boolean = true,
    val defaultPreset: DownloadPreset = DownloadPreset.BEST_VIDEO,
    val autoStartClipboard: Boolean = false,
    val customDownloadPath: String? = null,
    val customDownloadUri: String? = null
)

/**
 * Abstraksi preferensi aplikasi agar komponen UI/ViewModel mudah diuji tanpa SharedPreferences nyata.
 */
interface DownloadPreferences {
    val settings: StateFlow<SwiftGrabSettings>
    fun isInstantShareMode(): Boolean
    fun setInstantShareMode(enabled: Boolean)
    fun getDefaultPreset(): DownloadPreset
    fun setDefaultPreset(preset: DownloadPreset)
    fun isAutoStartClipboard(): Boolean
    fun setAutoStartClipboard(enabled: Boolean)
    fun getLastHandledClipboardUrl(): String?
    fun setLastHandledClipboardUrl(url: String?)
    fun getCustomDownloadPath(): String?
    fun getCustomDownloadUri(): String?
    fun setCustomDownloadLocation(path: String?, uri: String?): Boolean
    fun clearCustomDownloadDir(): Boolean
    fun saveActiveApkDownload(downloadId: Long, releaseTag: String): Boolean
    fun getActiveApkDownload(): Pair<Long, String>?
    fun clearActiveApkDownload()
}

/**
 * SharedPreferences-backed settings store exposing reactive [StateFlow] and synchronous reads.
 */
class UserPreferences(context: Context) : DownloadPreferences {

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readSettings())
    override val settings: StateFlow<SwiftGrabSettings> = _settings.asStateFlow()

    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in SETTINGS_KEYS || key == null) {
            _settings.value = readSettings()
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
    }

    override fun isInstantShareMode(): Boolean =
        prefs.getBoolean(KEY_INSTANT_SHARE_MODE, true)

    override fun setInstantShareMode(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_INSTANT_SHARE_MODE, enabled) }
        _settings.update { it.copy(instantShareMode = enabled) }
    }

    override fun getDefaultPreset(): DownloadPreset =
        DownloadPreset.fromName(prefs.getString(KEY_DEFAULT_PRESET, DownloadPreset.BEST_VIDEO.name))

    override fun setDefaultPreset(preset: DownloadPreset) {
        prefs.edit { putString(KEY_DEFAULT_PRESET, preset.name) }
        _settings.update { it.copy(defaultPreset = preset) }
    }

    override fun isAutoStartClipboard(): Boolean =
        prefs.getBoolean(KEY_AUTO_START_CLIPBOARD, false)

    override fun setAutoStartClipboard(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_START_CLIPBOARD, enabled) }
        _settings.update { it.copy(autoStartClipboard = enabled) }
    }

    override fun getLastHandledClipboardUrl(): String? =
        prefs.getString(KEY_LAST_CLIPBOARD_URL, null)

    override fun setLastHandledClipboardUrl(url: String?) {
        prefs.edit {
            if (url.isNullOrBlank()) remove(KEY_LAST_CLIPBOARD_URL)
            else putString(KEY_LAST_CLIPBOARD_URL, url)
        }
    }

    override fun getCustomDownloadPath(): String? =
        prefs.getString(KEY_CUSTOM_DOWNLOAD_PATH, null)

    fun setCustomDownloadPath(path: String?) {
        prefs.edit {
            if (path.isNullOrBlank()) remove(KEY_CUSTOM_DOWNLOAD_PATH)
            else putString(KEY_CUSTOM_DOWNLOAD_PATH, path)
        }
        _settings.update { it.copy(customDownloadPath = path?.takeIf { p -> p.isNotBlank() }) }
    }

    override fun getCustomDownloadUri(): String? =
        prefs.getString(KEY_CUSTOM_DOWNLOAD_URI, null)

    fun setCustomDownloadUri(uri: String?): Boolean {
        return synchronized(StorageHelper.folderGrantLock) {
            val previousUri = getCustomDownloadUri()
            val cleanUri = uri?.takeIf { it.isNotBlank() }
            val editor = prefs.edit()
            if (cleanUri == null) editor.remove(KEY_CUSTOM_DOWNLOAD_URI)
            else editor.putString(KEY_CUSTOM_DOWNLOAD_URI, cleanUri)
            val committed = editor.commit()
            if (committed) {
                _settings.update { it.copy(customDownloadUri = cleanUri) }
                if (shouldReleasePreviousUri(previousUri, cleanUri)) {
                    StorageHelper.releasePersistablePermission(appContext, previousUri)
                }
            } else {
                prefs.edit {
                    if (previousUri == null) remove(KEY_CUSTOM_DOWNLOAD_URI)
                    else putString(KEY_CUSTOM_DOWNLOAD_URI, previousUri)
                }
                _settings.value = readSettings()
            }
            committed
        }
    }

    override fun setCustomDownloadLocation(path: String?, uri: String?): Boolean {
        return synchronized(StorageHelper.folderGrantLock) {
            val previousPath = getCustomDownloadPath()
            val previousUri = getCustomDownloadUri()
            val cleanPath = path?.takeIf { it.isNotBlank() }
            val cleanUri = uri?.takeIf { it.isNotBlank() }
            val editor = prefs.edit()
            if (cleanPath == null) editor.remove(KEY_CUSTOM_DOWNLOAD_PATH)
            else editor.putString(KEY_CUSTOM_DOWNLOAD_PATH, cleanPath)

            if (cleanUri == null) editor.remove(KEY_CUSTOM_DOWNLOAD_URI)
            else editor.putString(KEY_CUSTOM_DOWNLOAD_URI, cleanUri)

            val ok = editor.commit()
            if (ok) {
                _settings.update {
                    it.copy(
                        customDownloadPath = cleanPath,
                        customDownloadUri = cleanUri
                    )
                }
                if (shouldReleasePreviousUri(previousUri, cleanUri)) {
                    StorageHelper.releasePersistablePermission(appContext, previousUri)
                }
            } else {
                prefs.edit {
                    if (previousPath == null) remove(KEY_CUSTOM_DOWNLOAD_PATH)
                    else putString(KEY_CUSTOM_DOWNLOAD_PATH, previousPath)
                    if (previousUri == null) remove(KEY_CUSTOM_DOWNLOAD_URI)
                    else putString(KEY_CUSTOM_DOWNLOAD_URI, previousUri)
                }
                _settings.value = readSettings()
            }
            ok
        }
    }

    override fun clearCustomDownloadDir(): Boolean {
        return synchronized(StorageHelper.folderGrantLock) {
            val previousPath = getCustomDownloadPath()
            val previousUri = getCustomDownloadUri()
            val editor = prefs.edit()
            editor.remove(KEY_CUSTOM_DOWNLOAD_PATH)
            editor.remove(KEY_CUSTOM_DOWNLOAD_URI)
            val ok = editor.commit()
            if (ok) {
                _settings.update {
                    it.copy(
                        customDownloadPath = null,
                        customDownloadUri = null
                    )
                }
                if (shouldReleasePreviousUri(previousUri, null)) {
                    StorageHelper.releasePersistablePermission(appContext, previousUri)
                }
            } else {
                prefs.edit {
                    if (previousPath == null) remove(KEY_CUSTOM_DOWNLOAD_PATH)
                    else putString(KEY_CUSTOM_DOWNLOAD_PATH, previousPath)
                    if (previousUri == null) remove(KEY_CUSTOM_DOWNLOAD_URI)
                    else putString(KEY_CUSTOM_DOWNLOAD_URI, previousUri)
                }
                _settings.value = readSettings()
            }
            ok
        }
    }

    internal data class ActiveApkDownloadRecord(
        val downloadId: Long,
        val releaseTag: String,
        val checksumsUrl: String?,
        val apkFileName: String?,
        val apkDownloadUrl: String? = null,
        val expectedSizeBytes: Long = 0L
    )

    @android.annotation.SuppressLint("UseKtx")
    override fun saveActiveApkDownload(downloadId: Long, releaseTag: String): Boolean {
        return saveActiveApkDownload(
            downloadId = downloadId,
            releaseTag = releaseTag,
            checksumsUrl = null,
            apkFileName = null,
            apkDownloadUrl = null,
            expectedSizeBytes = 0L
        )
    }

    @android.annotation.SuppressLint("UseKtx")
    fun saveActiveApkDownload(
        downloadId: Long,
        releaseTag: String,
        checksumsUrl: String?,
        apkFileName: String?,
        apkDownloadUrl: String? = null,
        expectedSizeBytes: Long = 0L
    ): Boolean {
        return replaceActiveApkDownload(
            downloadId = downloadId,
            releaseTag = releaseTag,
            checksumsUrl = checksumsUrl,
            apkFileName = apkFileName,
            apkDownloadUrl = apkDownloadUrl,
            expectedSizeBytes = expectedSizeBytes
        ).first
    }

    @android.annotation.SuppressLint("UseKtx")
    internal fun replaceActiveApkDownload(
        downloadId: Long,
        releaseTag: String,
        checksumsUrl: String?,
        apkFileName: String?,
        apkDownloadUrl: String? = null,
        expectedSizeBytes: Long = 0L,
        isStillCurrent: () -> Boolean = { true }
    ): Pair<Boolean, Long?> {
        if (downloadId <= 0L || releaseTag.isBlank()) return false to null
        return synchronized(apkMetaLock) {
            if (!isStillCurrent()) {
                return@synchronized false to null
            }
            val previousRecord = getActiveApkDownloadRecordLocked()
            val editor = prefs.edit()
            editor.putLong(KEY_ACTIVE_APK_DOWNLOAD_ID, downloadId)
            editor.putString(KEY_ACTIVE_APK_RELEASE_TAG, releaseTag)
            if (checksumsUrl.isNullOrBlank()) editor.remove(KEY_ACTIVE_APK_CHECKSUMS_URL)
            else editor.putString(KEY_ACTIVE_APK_CHECKSUMS_URL, checksumsUrl)
            if (apkFileName.isNullOrBlank()) editor.remove(KEY_ACTIVE_APK_FILE_NAME)
            else editor.putString(KEY_ACTIVE_APK_FILE_NAME, apkFileName)
            if (apkDownloadUrl.isNullOrBlank()) editor.remove(KEY_ACTIVE_APK_DOWNLOAD_URL)
            else editor.putString(KEY_ACTIVE_APK_DOWNLOAD_URL, apkDownloadUrl)
            if (expectedSizeBytes > 0L) editor.putLong(KEY_ACTIVE_APK_EXPECTED_SIZE, expectedSizeBytes)
            else editor.remove(KEY_ACTIVE_APK_EXPECTED_SIZE)
            val committed = editor.commit()
            if (!committed) {
                restoreActiveApkDownloadLocked(previousRecord)
                false to null
            } else {
                true to previousRecord?.downloadId
            }
        }
    }

    override fun getActiveApkDownload(): Pair<Long, String>? {
        return synchronized(apkMetaLock) {
            val record = getActiveApkDownloadRecordLocked() ?: return@synchronized null
            record.downloadId to record.releaseTag
        }
    }

    fun getActiveApkVerificationMeta(): Pair<String?, String?> {
        return synchronized(apkMetaLock) {
            val record = getActiveApkDownloadRecordLocked()
            record?.checksumsUrl to record?.apkFileName
        }
    }

    internal fun getActiveApkDownloadRecord(): ActiveApkDownloadRecord? {
        return synchronized(apkMetaLock) {
            getActiveApkDownloadRecordLocked()
        }
    }

    private fun getActiveApkDownloadRecordLocked(): ActiveApkDownloadRecord? {
        val id = prefs.getLong(KEY_ACTIVE_APK_DOWNLOAD_ID, -1L)
        val tag = prefs.getString(KEY_ACTIVE_APK_RELEASE_TAG, null)
        if (id <= 0L || tag.isNullOrBlank()) return null
        return ActiveApkDownloadRecord(
            downloadId = id,
            releaseTag = tag,
            checksumsUrl = prefs.getString(KEY_ACTIVE_APK_CHECKSUMS_URL, null),
            apkFileName = prefs.getString(KEY_ACTIVE_APK_FILE_NAME, null),
            apkDownloadUrl = prefs.getString(KEY_ACTIVE_APK_DOWNLOAD_URL, null),
            expectedSizeBytes = prefs.getLong(KEY_ACTIVE_APK_EXPECTED_SIZE, 0L)
        )
    }

    private fun restoreActiveApkDownloadLocked(previous: ActiveApkDownloadRecord?) {
        prefs.edit {
            if (previous == null) {
                remove(KEY_ACTIVE_APK_DOWNLOAD_ID)
                remove(KEY_ACTIVE_APK_RELEASE_TAG)
                remove(KEY_ACTIVE_APK_CHECKSUMS_URL)
                remove(KEY_ACTIVE_APK_FILE_NAME)
                remove(KEY_ACTIVE_APK_DOWNLOAD_URL)
                remove(KEY_ACTIVE_APK_EXPECTED_SIZE)
            } else {
                putLong(KEY_ACTIVE_APK_DOWNLOAD_ID, previous.downloadId)
                putString(KEY_ACTIVE_APK_RELEASE_TAG, previous.releaseTag)
                if (previous.checksumsUrl.isNullOrBlank()) remove(KEY_ACTIVE_APK_CHECKSUMS_URL)
                else putString(KEY_ACTIVE_APK_CHECKSUMS_URL, previous.checksumsUrl)
                if (previous.apkFileName.isNullOrBlank()) remove(KEY_ACTIVE_APK_FILE_NAME)
                else putString(KEY_ACTIVE_APK_FILE_NAME, previous.apkFileName)
                if (previous.apkDownloadUrl.isNullOrBlank()) remove(KEY_ACTIVE_APK_DOWNLOAD_URL)
                else putString(KEY_ACTIVE_APK_DOWNLOAD_URL, previous.apkDownloadUrl)
                if (previous.expectedSizeBytes > 0L) putLong(KEY_ACTIVE_APK_EXPECTED_SIZE, previous.expectedSizeBytes)
                else remove(KEY_ACTIVE_APK_EXPECTED_SIZE)
            }
        }
    }

    override fun clearActiveApkDownload() {
        synchronized(apkMetaLock) {
            prefs.edit(commit = true) {
                remove(KEY_ACTIVE_APK_DOWNLOAD_ID)
                remove(KEY_ACTIVE_APK_RELEASE_TAG)
                remove(KEY_ACTIVE_APK_CHECKSUMS_URL)
                remove(KEY_ACTIVE_APK_FILE_NAME)
                remove(KEY_ACTIVE_APK_DOWNLOAD_URL)
                remove(KEY_ACTIVE_APK_EXPECTED_SIZE)
            }
        }
    }

    fun clearActiveApkDownloadIfMatches(downloadId: Long): Boolean {
        return synchronized(apkMetaLock) {
            val currentId = prefs.getLong(KEY_ACTIVE_APK_DOWNLOAD_ID, -1L)
            if (currentId == downloadId) {
                clearActiveApkDownload()
                true
            } else {
                false
            }
        }
    }

    private fun readSettings(): SwiftGrabSettings {
        return SwiftGrabSettings(
            instantShareMode = isInstantShareMode(),
            defaultPreset = getDefaultPreset(),
            autoStartClipboard = isAutoStartClipboard(),
            customDownloadPath = getCustomDownloadPath(),
            customDownloadUri = getCustomDownloadUri()
        )
    }

    companion object {
        private const val PREFS_NAME = "swiftgrab_prefs"
        private const val KEY_INSTANT_SHARE_MODE = "instant_share_mode"
        private const val KEY_DEFAULT_PRESET = "default_preset"
        private const val KEY_AUTO_START_CLIPBOARD = "auto_start_clipboard"
        private const val KEY_LAST_CLIPBOARD_URL = "last_clipboard_url"
        private const val KEY_CUSTOM_DOWNLOAD_PATH = "custom_download_path"
        private const val KEY_CUSTOM_DOWNLOAD_URI = "custom_download_uri"
        private const val KEY_ACTIVE_APK_DOWNLOAD_ID = "active_apk_download_id"
        private const val KEY_ACTIVE_APK_RELEASE_TAG = "active_apk_release_tag"
        private const val KEY_ACTIVE_APK_CHECKSUMS_URL = "active_apk_checksums_url"
        private const val KEY_ACTIVE_APK_FILE_NAME = "active_apk_file_name"
        private const val KEY_ACTIVE_APK_DOWNLOAD_URL = "active_apk_download_url"
        private const val KEY_ACTIVE_APK_EXPECTED_SIZE = "active_apk_expected_size"

        private val apkMetaLock = Any()

        private val SETTINGS_KEYS = setOf(
            KEY_INSTANT_SHARE_MODE,
            KEY_DEFAULT_PRESET,
            KEY_AUTO_START_CLIPBOARD,
            KEY_CUSTOM_DOWNLOAD_PATH,
            KEY_CUSTOM_DOWNLOAD_URI
        )

        internal fun shouldReleasePreviousUri(previousUri: String?, newUri: String?): Boolean {
            return !previousUri.isNullOrBlank() && previousUri != newUri
        }
    }
}
