package com.example.swiftgrab.update

import android.Manifest
import android.app.DownloadManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.example.swiftgrab.BuildConfig
import com.example.swiftgrab.R
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.data.prefs.UserPreferences
import com.example.swiftgrab.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long = 0L
)

data class AppUpdateInfo(
    val versionName: String,
    val tagName: String,
    val changelog: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long = 0L,
    val checksumsUrl: String? = null
)

sealed interface AppUpdateCheckResult {
    data class UpdateAvailable(val info: AppUpdateInfo) : AppUpdateCheckResult
    data class UpToDate(val currentVersion: String) : AppUpdateCheckResult
    data class Error(val message: String) : AppUpdateCheckResult
}

sealed interface ApkDownloadState {
    data object Idle : ApkDownloadState
    data class Downloading(
        val downloadId: Long,
        val releaseTag: String,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val isPaused: Boolean = false
    ) : ApkDownloadState
    data class ReadyToInstall(
        val downloadId: Long,
        val releaseTag: String,
        val apkUri: Uri,
        val localFilePath: String?
    ) : ApkDownloadState
    data class PermissionRequired(
        val downloadId: Long,
        val releaseTag: String,
        val apkUri: Uri,
        val localFilePath: String?
    ) : ApkDownloadState
    data class Failed(
        val releaseTag: String,
        val message: String
    ) : ApkDownloadState

    fun matchesRelease(info: AppUpdateInfo): Boolean {
        return when (this) {
            Idle -> false
            is Downloading -> releaseTag == info.tagName
            is ReadyToInstall -> releaseTag == info.tagName
            is PermissionRequired -> releaseTag == info.tagName
            is Failed -> releaseTag == info.tagName
        }
    }
}

/**
 * Pengelola pembaruan aplikasi otomatis (In-App Auto-Updater) berbasis GitHub Releases API,
 * perbandingan versi SemVer, pengunduhan APK lewat Android [DownloadManager], verifikasi
 * checksum & tanda tangan paket, notifikasi, serta instalasi lewat [FileProvider].
 */
object AppUpdateManager {

    private const val TAG = "AppUpdateManager"
    const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/madhasoeki/SwiftGrab/releases/latest"
    const val GITHUB_RELEASES_PAGE_URL =
        "https://github.com/madhasoeki/SwiftGrab/releases"

    const val NOTIFICATION_UPDATE_ID = 1002
    const val EXTRA_SHOW_UPDATE_DIALOG = "extra_show_update_dialog"

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
    private const val DOWNLOAD_PROGRESS_EMIT_INTERVAL_MS = 250L
    private const val DEFAULT_MAX_APK_TRANSFER_BYTES = 250L * 1024L * 1024L
    private const val STALE_TMP_AGE_MS = 60L * 60L * 1000L
    private const val POLL_INTERVAL_ACTIVE_MS = 500L
    private const val POLL_INTERVAL_PAUSED_MS = 3_000L
    private const val MAX_API_RESPONSE_BYTES = 2 * 1024 * 1024 // 2 MB
    private const val MAX_UNIQUE_APK_ATTEMPTS = 999

    private data class PendingUpdateTransfer(
        val downloadId: Long,
        val releaseTag: String,
        val apkDownloadUrl: String,
        val checksumsUrl: String?,
        val apkFileName: String,
        val expectedSizeBytes: Long
    )

    private val activeTransfers = ConcurrentHashMap<Long, PendingUpdateTransfer>()
    private val nextTransferSeq = AtomicLong(0L)
    private val enqueueRequestSeq = AtomicLong(0L)

    private val ALLOWED_HTML_HOSTS get() = GitHubReleaseParser.ALLOWED_HTML_HOSTS
    private val ALLOWED_ASSET_HOSTS get() = GitHubReleaseParser.ALLOWED_ASSET_HOSTS

    /**
     * Memeriksa rilis terbaru di GitHub Releases pada [Dispatchers.IO] dan membandingkannya
     * secara SemVer dengan [currentVersionName].
     */
    suspend fun checkForUpdate(
        currentVersionName: String = BuildConfig.VERSION_NAME,
        supportedAbis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray(),
        endpointUrl: String = GITHUB_LATEST_RELEASE_URL
    ): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        if (!GitHubReleaseParser.isAllowedEndpointUrl(endpointUrl)) {
            return@withContext AppUpdateCheckResult.Error("URL pemeriksaan pembaruan tidak valid.")
        }
        var connection: HttpURLConnection? = null
        try {
            val url = URL(endpointUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "SwiftGrab/${normalizeVersion(currentVersionName)}")
            }

            val statusCode = connection.responseCode
            when (statusCode) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.use {
                        ApkVerifier.readTextBounded(it, MAX_API_RESPONSE_BYTES)
                    }
                    evaluateReleasePayload(body, currentVersionName, supportedAbis)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> {
                    AppUpdateCheckResult.Error("Belum ada rilis aplikasi yang dipublikasikan (HTTP 404)")
                }
                HttpURLConnection.HTTP_FORBIDDEN, 429 -> {
                    AppUpdateCheckResult.Error("Batas permintaan GitHub API tercapai. Coba lagi nanti.")
                }
                else -> {
                    AppUpdateCheckResult.Error("Gagal memeriksa pembaruan (HTTP $statusCode)")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: JSONException) {
            Log.w(TAG, "Malformed GitHub release JSON payload", e)
            AppUpdateCheckResult.Error("Format respons pembaruan tidak valid.")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to check GitHub releases", e)
            AppUpdateCheckResult.Error("Tidak dapat terhubung ke GitHub.")
        } finally {
            connection?.disconnect()
        }
    }

    internal fun evaluateReleasePayload(
        jsonBody: String,
        currentVersionName: String,
        supportedAbis: Array<String>
    ): AppUpdateCheckResult =
        GitHubReleaseParser.evaluateReleasePayload(jsonBody, currentVersionName, supportedAbis)

    internal fun parseLatestRelease(
        jsonBody: String,
        supportedAbis: Array<String> = emptyArray()
    ): AppUpdateInfo? =
        GitHubReleaseParser.parseLatestRelease(jsonBody, supportedAbis)

    internal fun selectBestApkAsset(
        assets: List<ReleaseAsset>,
        supportedAbis: Array<String>,
        releaseTag: String? = null
    ): ReleaseAsset? =
        GitHubReleaseParser.selectBestApkAsset(assets, supportedAbis, releaseTag)

    internal fun detectAbiInAssetName(fileName: String, releaseTag: String? = null): String? =
        GitHubReleaseParser.detectAbiInAssetName(fileName, releaseTag)

    fun normalizeVersion(version: String): String =
        SemVerComparator.normalizeVersion(version)

    fun isNewerVersion(latestTag: String, currentVersion: String): Boolean =
        SemVerComparator.isNewerVersion(latestTag, currentVersion)

    fun compareSemVer(v1: String, v2: String): Int =
        SemVerComparator.compareSemVer(v1, v2)

    internal fun isAllowedGitHubHttpsUrl(url: String?, allowedHosts: Set<String> = ALLOWED_ASSET_HOSTS): Boolean =
        GitHubReleaseParser.isAllowedGitHubHttpsUrl(url, allowedHosts)

    internal fun sanitizeApkFileName(rawName: String?, tagName: String): String =
        GitHubReleaseParser.sanitizeApkFileName(rawName, tagName)

    internal fun resolveUniqueApkFileName(destDir: File?, baseFileName: String): String {
        if (destDir == null) return baseFileName
        val candidate = File(destDir, baseFileName)
        if (!candidate.exists()) return baseFileName

        val dotIdx = baseFileName.lastIndexOf('.')
        val stem = if (dotIdx > 0) baseFileName.substring(0, dotIdx) else baseFileName
        val ext = if (dotIdx > 0) baseFileName.substring(dotIdx) else ""

        for (index in 1..MAX_UNIQUE_APK_ATTEMPTS) {
            val nextName = "${stem}_$index$ext"
            if (!File(destDir, nextName).exists()) {
                return nextName
            }
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    private fun verifiedApksDir(context: Context): File =
        File(context.cacheDir, "verified_apks").apply {
            if (!exists()) mkdirs()
        }

    private fun verifiedApkFile(context: Context, downloadId: Long): File =
        File(verifiedApksDir(context), "update_$downloadId.apk")

    internal fun sweepStaleStagingFiles(
        context: Context,
        activeId: Long?,
        nowMs: Long = System.currentTimeMillis()
    ) {
        verifiedApksDir(context).listFiles()?.forEach { file ->
            val stale = when {
                file.name.endsWith(".tmp") -> nowMs - file.lastModified() > STALE_TMP_AGE_MS
                file.name.endsWith(".apk") -> activeId == null || file.name != "update_$activeId.apk"
                else -> false
            }
            if (stale) {
                runCatching { file.delete() }
            }
        }
    }

    private fun retirePreviousApkDownload(context: Context, previousId: Long?) {
        if (previousId == null) return
        activeTransfers.remove(previousId)
        runCatching { verifiedApkFile(context, previousId).delete() }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        if (dm != null) {
            runCatching { dm.remove(previousId) }
        }
    }

    /**
     * Memulai pengunduhan berkas APK secara langsung lewat koneksi HTTP tervalidasi (redirect
     * divalidasi per hop terhadap allowlist host GitHub sebelum transfer) ke direktori cache privat.
     */
    fun enqueueApkDownload(
        context: Context,
        updateInfo: AppUpdateInfo,
        preferences: UserPreferences? = null
    ): Result<Long> {
        val apkUrl = updateInfo.apkDownloadUrl
        if (apkUrl.isNullOrBlank() || !isAllowedGitHubHttpsUrl(apkUrl, ALLOWED_ASSET_HOSTS)) {
            return Result.failure(IllegalArgumentException("URL berkas APK tidak valid atau tidak ditemukan pada rilis ini."))
        }

        val requestEpoch = enqueueRequestSeq.incrementAndGet()
        val approvedUrlResult = ApkVerifier.resolveValidatedAssetUrl(apkUrl, ALLOWED_ASSET_HOSTS)
        if (approvedUrlResult.isFailure) {
            return Result.failure(approvedUrlResult.exceptionOrNull()!!)
        }
        if (enqueueRequestSeq.get() != requestEpoch) {
            return Result.failure(CancellationException("Permintaan unduhan APK tergantikan oleh permintaan yang lebih baru."))
        }

        val fileName = sanitizeApkFileName(updateInfo.apkFileName, updateInfo.tagName)
        val prefs = preferences ?: UserPreferences(context)
        val seq = nextTransferSeq.incrementAndGet() and 0x3FFL
        val downloadId = ((System.currentTimeMillis() and 0x1FFFFFFFFFFFL) shl 10) or seq
        val effectiveFileName = updateInfo.apkFileName ?: fileName

        val transfer = PendingUpdateTransfer(
            downloadId = downloadId,
            releaseTag = updateInfo.tagName,
            apkDownloadUrl = apkUrl,
            checksumsUrl = updateInfo.checksumsUrl,
            apkFileName = effectiveFileName,
            expectedSizeBytes = updateInfo.apkSizeBytes
        )
        activeTransfers[downloadId] = transfer

        val (saved, displacedPreviousId) = prefs.replaceActiveApkDownload(
            downloadId = downloadId,
            releaseTag = updateInfo.tagName,
            checksumsUrl = updateInfo.checksumsUrl,
            apkFileName = effectiveFileName,
            apkDownloadUrl = apkUrl,
            expectedSizeBytes = updateInfo.apkSizeBytes,
            isStillCurrent = { enqueueRequestSeq.get() == requestEpoch }
        )
        if (!saved) {
            activeTransfers.remove(downloadId)
            if (enqueueRequestSeq.get() != requestEpoch) {
                return Result.failure(CancellationException("Permintaan unduhan APK tergantikan oleh permintaan yang lebih baru."))
            }
            return Result.failure(IllegalStateException("Gagal menyimpan metadata unduhan APK pembaruan."))
        }
        if (displacedPreviousId != null && displacedPreviousId != downloadId) {
            retirePreviousApkDownload(context, displacedPreviousId)
        }
        sweepStaleStagingFiles(context, activeId = downloadId)
        return Result.success(downloadId)
    }

    /**
     * Memulihkan state unduhan APK yang tersimpan secara atomik setelah proses dimulai ulang,
     * dan membersihkan state usang bila versi tersebut sudah terpasang.
     */
    fun restorePersistedApkDownloadState(
        context: Context,
        preferences: UserPreferences
    ): ApkDownloadState? {
        val record = preferences.getActiveApkDownloadRecord()
        if (record == null) {
            sweepStaleStagingFiles(context, activeId = null)
            return null
        }
        val downloadId = record.downloadId
        val releaseTag = record.releaseTag

        if (!isNewerVersion(releaseTag, BuildConfig.VERSION_NAME)) {
            retirePreviousApkDownload(context, downloadId)
            preferences.clearActiveApkDownloadIfMatches(downloadId)
            sweepStaleStagingFiles(context, activeId = null)
            return null
        }

        sweepStaleStagingFiles(context, activeId = downloadId)
        val stagedFile = verifiedApkFile(context, downloadId)
        if (stagedFile.exists() && stagedFile.length() > 0L) {
            val checksumLookup = ApkVerifier.lookupChecksum(record.checksumsUrl, record.apkFileName)
            if (checksumLookup is ChecksumLookupResult.Failed) {
                return ApkDownloadState.Failed(releaseTag, checksumLookup.reason)
            }
            val expectedSha256 = (checksumLookup as? ChecksumLookupResult.Found)?.sha256
            val verification = verifyDownloadedApk(context, stagedFile, expectedSha256)
            if (verification.isFailure) {
                stagedFile.delete()
                preferences.clearActiveApkDownloadIfMatches(downloadId)
                return null
            }
            val providerUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", stagedFile)
            }.getOrNull() ?: return null
            return if (canInstallPackages(context)) {
                ApkDownloadState.ReadyToInstall(downloadId, releaseTag, providerUri, stagedFile.absolutePath)
            } else {
                ApkDownloadState.PermissionRequired(downloadId, releaseTag, providerUri, stagedFile.absolutePath)
            }
        }

        if (!record.apkDownloadUrl.isNullOrBlank()) {
            if (!isAllowedGitHubHttpsUrl(record.apkDownloadUrl, ALLOWED_ASSET_HOSTS)) {
                preferences.clearActiveApkDownloadIfMatches(downloadId)
                return null
            }
            return ApkDownloadState.Downloading(
                downloadId = downloadId,
                releaseTag = releaseTag,
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = record.expectedSizeBytes.coerceAtLeast(0L)
            )
        }

        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        if (downloadManager != null) {
            var checksumLookup: ChecksumLookupResult? = null
            val legacySnapshot = queryApkDownloadSnapshot(
                context = context,
                downloadManager = downloadManager,
                downloadId = downloadId,
                releaseTag = releaseTag,
                checksumProvider = {
                    ApkVerifier.lookupChecksum(record.checksumsUrl, record.apkFileName).also {
                        checksumLookup = it
                    }
                }
            )
            if (legacySnapshot != null) {
                if (legacySnapshot is ApkDownloadState.Failed && checksumLookup !is ChecksumLookupResult.Failed) {
                    preferences.clearActiveApkDownloadIfMatches(downloadId)
                    return null
                }
                return legacySnapshot
            }
        }

        preferences.clearActiveApkDownloadIfMatches(downloadId)
        return null
    }

    /**
     * Mengunduh (bila belum tersimpan) dan memverifikasi APK dengan validasi allowlist per-redirect.
     */
    fun observeApkDownload(
        context: Context,
        downloadId: Long,
        releaseTag: String,
        preferences: UserPreferences? = null
    ): Flow<ApkDownloadState> = flow {
        val prefs = preferences ?: UserPreferences(context)
        val record = prefs.getActiveApkDownloadRecord()?.takeIf { it.downloadId == downloadId }
        val transfer = activeTransfers[downloadId]
        val apkDownloadUrl = transfer?.apkDownloadUrl ?: record?.apkDownloadUrl
        val checksumsUrl = transfer?.checksumsUrl ?: record?.checksumsUrl
        val apkFileName = transfer?.apkFileName ?: record?.apkFileName
        val expectedSize = transfer?.expectedSizeBytes?.takeIf { it > 0L }
            ?: record?.expectedSizeBytes?.takeIf { it > 0L }
            ?: 0L

        val stagedFile = verifiedApkFile(context, downloadId)
        try {
            if (!stagedFile.exists() || stagedFile.length() <= 0L) {
                if (apkDownloadUrl.isNullOrBlank()) {
                    observeLegacyDownloadManager(
                        context = context,
                        downloadId = downloadId,
                        releaseTag = releaseTag,
                        prefs = prefs,
                        checksumsUrl = checksumsUrl,
                        apkFileName = apkFileName,
                        emitState = { emit(it) }
                    )
                    return@flow
                }

                val connResult = ApkVerifier.openValidatedHttpConnection(
                    initialUrl = apkDownloadUrl,
                    method = "GET",
                    allowedHosts = ALLOWED_ASSET_HOSTS,
                    readTimeoutMs = DOWNLOAD_READ_TIMEOUT_MS
                )
                val conn = connResult.getOrElse { error ->
                    prefs.clearActiveApkDownloadIfMatches(downloadId)
                    emit(ApkDownloadState.Failed(releaseTag, error.message ?: "Gagal mengunduh berkas APK."))
                    return@flow
                }

                val verifiedDir = verifiedApksDir(context)
                val tempFile = File(verifiedDir, "update_${downloadId}_${UUID.randomUUID()}.tmp")
                try {
                    val trustedExpectedSize = expectedSize.takeIf { it > 0L }
                    val maxAllowedBytes = trustedExpectedSize ?: DEFAULT_MAX_APK_TRANSFER_BYTES
                    val headerLength = conn.contentLengthLong
                    if (headerLength > maxAllowedBytes) {
                        throw IOException("Ukuran berkas APK melebihi batas yang diharapkan ($headerLength bytes).")
                    }
                    val contentLength = headerLength.takeIf { it > 0L } ?: (trustedExpectedSize ?: 0L)
                    var downloadedBytes = 0L
                    var lastEmitMs = 0L
                    emit(
                        ApkDownloadState.Downloading(
                            downloadId = downloadId,
                            releaseTag = releaseTag,
                            progress = 0f,
                            downloadedBytes = 0L,
                            totalBytes = contentLength.coerceAtLeast(0L)
                        )
                    )
                    conn.inputStream.use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                if (!currentCoroutineContext().isActive ||
                                    prefs.getActiveApkDownloadRecord()?.downloadId != downloadId
                                ) {
                                    throw CancellationException("APK transfer superseded or canceled")
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                if (downloadedBytes + read > maxAllowedBytes) {
                                    throw IOException("Ukuran berkas APK melebihi batas maksimum transfer ($maxAllowedBytes bytes).")
                                }
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= DOWNLOAD_PROGRESS_EMIT_INTERVAL_MS) {
                                    lastEmitMs = now
                                    val progress = if (contentLength > 0L) {
                                        (downloadedBytes.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    emit(
                                        ApkDownloadState.Downloading(
                                            downloadId = downloadId,
                                            releaseTag = releaseTag,
                                            progress = progress,
                                            downloadedBytes = downloadedBytes,
                                            totalBytes = contentLength.coerceAtLeast(0L)
                                        )
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                    if (downloadedBytes <= 0L ||
                        (headerLength > 0L && downloadedBytes != headerLength) ||
                        (trustedExpectedSize != null && downloadedBytes != trustedExpectedSize)
                    ) {
                        throw IOException("Ukuran berkas APK tidak sesuai atau unduhan tidak lengkap ($downloadedBytes bytes).")
                    }
                    if (!tempFile.renameTo(stagedFile)) {
                        tempFile.copyTo(stagedFile, overwrite = true)
                    }
                    if (prefs.getActiveApkDownloadRecord()?.downloadId != downloadId) {
                        runCatching { stagedFile.delete() }
                        throw CancellationException("APK transfer superseded or canceled")
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    runCatching { stagedFile.delete() }
                    prefs.clearActiveApkDownloadIfMatches(downloadId)
                    emit(ApkDownloadState.Failed(releaseTag, e.message ?: "Gagal mengunduh berkas APK."))
                    return@flow
                } finally {
                    runCatching { tempFile.delete() }
                    conn.disconnect()
                }
            }

            val checksumLookup = ApkVerifier.lookupChecksum(checksumsUrl, apkFileName)
            if (checksumLookup is ChecksumLookupResult.Failed) {
                emit(ApkDownloadState.Failed(releaseTag, checksumLookup.reason))
                return@flow
            }
            val expectedSha256 = (checksumLookup as? ChecksumLookupResult.Found)?.sha256
            val verification = verifyDownloadedApk(context, stagedFile, expectedSha256)
            if (verification.isFailure) {
                stagedFile.delete()
                prefs.clearActiveApkDownloadIfMatches(downloadId)
                emit(
                    ApkDownloadState.Failed(
                        releaseTag,
                        verification.exceptionOrNull()?.message ?: "Berkas APK hasil unduhan tidak dapat diverifikasi."
                    )
                )
                return@flow
            }

            val providerUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                stagedFile
            )
            if (canInstallPackages(context)) {
                emit(ApkDownloadState.ReadyToInstall(downloadId, releaseTag, providerUri, stagedFile.absolutePath))
            } else {
                emit(ApkDownloadState.PermissionRequired(downloadId, releaseTag, providerUri, stagedFile.absolutePath))
            }
        } finally {
            activeTransfers.remove(downloadId)
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun observeLegacyDownloadManager(
        context: Context,
        downloadId: Long,
        releaseTag: String,
        prefs: UserPreferences,
        checksumsUrl: String?,
        apkFileName: String?,
        emitState: suspend (ApkDownloadState) -> Unit
    ) {
        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: run {
                emitState(ApkDownloadState.Failed(releaseTag, "DownloadManager tidak tersedia."))
                return
            }
        var cachedChecksumResult: ChecksumLookupResult? = null
        while (currentCoroutineContext().isActive) {
            val snapshot = queryApkDownloadSnapshot(
                context = context,
                downloadManager = downloadManager,
                downloadId = downloadId,
                releaseTag = releaseTag,
                checksumProvider = {
                    val current = cachedChecksumResult
                    if (current != null && current !is ChecksumLookupResult.Failed) {
                        current
                    } else {
                        ApkVerifier.lookupChecksum(checksumsUrl, apkFileName).also {
                            cachedChecksumResult = it
                        }
                    }
                }
            )
            if (snapshot == null) {
                prefs.clearActiveApkDownloadIfMatches(downloadId)
                emitState(ApkDownloadState.Failed(releaseTag, "Unduhan dibatalkan."))
                return
            }
            emitState(snapshot)
            when (snapshot) {
                is ApkDownloadState.ReadyToInstall,
                is ApkDownloadState.PermissionRequired -> return
                is ApkDownloadState.Failed -> {
                    if (cachedChecksumResult !is ChecksumLookupResult.Failed) {
                        prefs.clearActiveApkDownloadIfMatches(downloadId)
                    }
                    return
                }
                else -> Unit
            }
            val interval = if (snapshot is ApkDownloadState.Downloading && snapshot.isPaused) {
                POLL_INTERVAL_PAUSED_MS
            } else {
                POLL_INTERVAL_ACTIVE_MS
            }
            delay(interval)
        }
        throw CancellationException("Legacy observer canceled")
    }

    internal fun queryApkDownloadSnapshot(
        context: Context,
        downloadManager: DownloadManager,
        downloadId: Long,
        releaseTag: String,
        checksumProvider: (() -> ChecksumLookupResult)? = null
    ): ApkDownloadState? {
        val query = DownloadManager.Query().setFilterById(downloadId)
        return downloadManager.query(query)?.use { cursor ->
            if (!cursor.moveToFirst()) {
                return@use null
            }

            val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val downloadedIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val localUriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
            val reasonIdx = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)

            val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else -1
            val downloaded = if (downloadedIdx >= 0) cursor.getLong(downloadedIdx).coerceAtLeast(0L) else 0L
            val total = if (totalIdx >= 0) cursor.getLong(totalIdx) else -1L
            val localUriStr = if (localUriIdx >= 0) cursor.getString(localUriIdx) else null
            val reason = if (reasonIdx >= 0) cursor.getInt(reasonIdx) else 0

            when (status) {
                DownloadManager.STATUS_PENDING,
                DownloadManager.STATUS_PAUSED,
                DownloadManager.STATUS_RUNNING -> {
                    val progress = if (total > 0L) {
                        (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    ApkDownloadState.Downloading(
                        downloadId = downloadId,
                        releaseTag = releaseTag,
                        progress = progress,
                        downloadedBytes = downloaded,
                        totalBytes = total.coerceAtLeast(0L),
                        isPaused = status == DownloadManager.STATUS_PAUSED
                    )
                }
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val checksumResult = checksumProvider?.invoke() ?: ChecksumLookupResult.NotConfigured
                    if (checksumResult is ChecksumLookupResult.Failed) {
                        return@use ApkDownloadState.Failed(releaseTag, checksumResult.reason)
                    }
                    val expectedSha256 = (checksumResult as? ChecksumLookupResult.Found)?.sha256
                    val resolved = resolveAndVerifyInstallUri(
                        context = context,
                        downloadManager = downloadManager,
                        downloadId = downloadId,
                        localUriStr = localUriStr,
                        expectedSha256 = expectedSha256
                    )
                    if (resolved.isFailure) {
                        val failureMsg = resolved.exceptionOrNull()?.message
                            ?: "Berkas APK hasil unduhan tidak dapat diverifikasi."
                        runCatching { downloadManager.remove(downloadId) }
                        ApkDownloadState.Failed(releaseTag, failureMsg)
                    } else {
                        val (uri, path) = resolved.getOrThrow()
                        if (canInstallPackages(context)) {
                            ApkDownloadState.ReadyToInstall(
                                downloadId = downloadId,
                                releaseTag = releaseTag,
                                apkUri = uri,
                                localFilePath = path
                            )
                        } else {
                            ApkDownloadState.PermissionRequired(
                                downloadId = downloadId,
                                releaseTag = releaseTag,
                                apkUri = uri,
                                localFilePath = path
                            )
                        }
                    }
                }
                DownloadManager.STATUS_FAILED -> {
                    ApkDownloadState.Failed(releaseTag, mapDownloadFailureReason(reason))
                }
                else -> null
            }
        }
    }

    private fun resolveAndVerifyInstallUri(
        context: Context,
        downloadManager: DownloadManager,
        downloadId: Long,
        localUriStr: String?,
        expectedSha256: String?
    ): Result<Pair<Uri, String?>> {
        if (!localUriStr.isNullOrBlank() && localUriStr.startsWith("file://", ignoreCase = true)) {
            val filePath = localUriStr.toUri().path
            if (!filePath.isNullOrBlank()) {
                val apkFile = File(filePath)
                if (apkFile.exists() && apkFile.canRead()) {
                    val verification = verifyDownloadedApk(context, apkFile, expectedSha256)
                    if (verification.isFailure) {
                        apkFile.delete()
                        return Result.failure(verification.exceptionOrNull()!!)
                    }
                    val directProviderUri = runCatching {
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            apkFile
                        )
                    }.getOrNull()
                    if (directProviderUri != null) {
                        return Result.success(directProviderUri to apkFile.absolutePath)
                    }
                    // Fallback for legacy top-level Download/ APKs outside FileProvider roots
                    return stageAndVerifyApkStream(
                        context = context,
                        downloadId = downloadId,
                        streamOpener = { FileInputStream(apkFile) },
                        expectedSha256 = expectedSha256
                    )
                }
            }
        }

        val dmUri = try {
            downloadManager.getUriForDownloadedFile(downloadId)
        } catch (e: Exception) {
            Log.e(TAG, "DownloadManager.getUriForDownloadedFile failed for $downloadId", e)
            null
        } ?: return Result.failure(IllegalStateException("Berkas APK hasil unduhan tidak dapat diakses."))

        return stageAndVerifyApkStream(
            context = context,
            downloadId = downloadId,
            streamOpener = {
                context.contentResolver.openInputStream(dmUri)
                    ?: throw IllegalStateException("Tidak dapat membuka aliran APK hasil unduhan.")
            },
            expectedSha256 = expectedSha256
        )
    }

    private fun stageAndVerifyApkStream(
        context: Context,
        downloadId: Long,
        streamOpener: () -> InputStream,
        expectedSha256: String?
    ): Result<Pair<Uri, String?>> {
        val verifiedDir = File(context.cacheDir, "verified_apks").apply {
            if (!exists()) mkdirs()
        }
        val stagedFile = File(verifiedDir, "update_$downloadId.apk")
        val tempFile = File(verifiedDir, "update_${downloadId}_${UUID.randomUUID()}.tmp")

        return try {
            streamOpener().use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (!tempFile.renameTo(stagedFile)) {
                tempFile.copyTo(stagedFile, overwrite = true)
            }
            val verification = verifyDownloadedApk(context, stagedFile, expectedSha256)
            if (verification.isFailure) {
                stagedFile.delete()
                return Result.failure(verification.exceptionOrNull()!!)
            }
            val providerUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                stagedFile
            )
            Result.success(providerUri to stagedFile.absolutePath)
        } catch (e: Exception) {
            runCatching { stagedFile.delete() }
            Result.failure(e)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    internal fun verifyDownloadedApk(
        context: Context,
        apkFile: File,
        expectedSha256: String? = null
    ): Result<Unit> =
        ApkVerifier.verifyDownloadedApk(context, apkFile, expectedSha256)

    internal fun fetchExpectedSha256(checksumsUrl: String, assetFileName: String): String? =
        ApkVerifier.fetchExpectedSha256(checksumsUrl, assetFileName)

    internal fun parseChecksumForAsset(checksumsContent: String, assetFileName: String): String? =
        GitHubReleaseParser.parseChecksumForAsset(checksumsContent, assetFileName)

    internal fun computeSha256(input: InputStream): String =
        ApkVerifier.computeSha256(input)

    private fun mapDownloadFailureReason(reason: Int): String {
        return when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Ruang penyimpanan tidak mencukupi."
            DownloadManager.ERROR_CANNOT_RESUME -> "Unduhan terputus dan tidak dapat dilanjutkan."
            DownloadManager.ERROR_FILE_ERROR -> "Gagal menulis berkas APK ke penyimpanan."
            DownloadManager.ERROR_HTTP_DATA_ERROR -> "Koneksi terputus saat mengunduh APK."
            else -> "Gagal mengunduh berkas APK (kode: $reason)."
        }
    }

    /**
     * Memeriksa apakah aplikasi diizinkan memasang paket APK dari sumber tidak dikenal (Android 8+).
     * Fail-closed (`false`) jika terjadi kegagalan membaca izin.
     */
    fun canInstallPackages(context: Context): Boolean {
        return try {
            context.packageManager.canRequestPackageInstalls()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to check canRequestPackageInstalls; defaulting to false", e)
            false
        }
    }

    /**
     * Membuka installer APK sistem menggunakan [FileProvider] URI dan tipe MIME paket Android.
     */
    fun launchApkInstaller(context: Context, apkUri: Uri): Boolean {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "No package installer activity found", e)
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied launching APK installer", e)
            false
        }
    }

    /**
     * Membuka layar pengaturan sistem untuk mengizinkan instalasi aplikasi dari sumber ini.
     */
    fun launchUnknownSourcesSettings(context: Context): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri()
        ).apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Unable to open unknown app sources settings", e)
            false
        }
    }

    /**
     * Membuka halaman rilis GitHub di browser perangkat.
     */
    fun openReleasePage(context: Context, url: String) {
        val safeUrl = if (isAllowedGitHubHttpsUrl(url, ALLOWED_HTML_HOSTS)) url else GITHUB_RELEASES_PAGE_URL
        val intent = Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to open browser for release URL: $safeUrl", e)
            android.widget.Toast.makeText(
                context,
                context.getString(R.string.toast_update_browser_failed),
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * Menampilkan notifikasi pembaruan aplikasi jika izin notifikasi tersedia.
     */
    fun showUpdateNotification(context: Context, info: AppUpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_SHOW_UPDATE_DIALOG, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_UPDATE_ID,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_UPDATES_ID)
            .setSmallIcon(R.drawable.ic_stat_swiftgrab)
            .setColor(0xFFF04A24.toInt())
            .setContentTitle(context.getString(R.string.update_dialog_title, info.versionName))
            .setContentText(context.getString(R.string.update_notification_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(info.changelog.take(280)))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            notificationManager?.notify(NOTIFICATION_UPDATE_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing notification permission when posting update notification", e)
        }
    }
}
