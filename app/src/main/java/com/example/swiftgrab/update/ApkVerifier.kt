package com.example.swiftgrab.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.example.swiftgrab.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

internal sealed interface ChecksumLookupResult {
    data object NotConfigured : ChecksumLookupResult
    data class Found(val sha256: String) : ChecksumLookupResult
    data class Failed(val reason: String) : ChecksumLookupResult
}

/**
 * Verifikator integritas berkas APK pembaruan (SHA-256 checksum, ID paket, dan tanda tangan sertifikat).
 */
internal object ApkVerifier {

    private const val TAG = "ApkVerifier"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_CHECKSUMS_RESPONSE_BYTES = 256 * 1024 // 256 KB
    private const val MAX_REDIRECTS = 5

    fun verifyDownloadedApk(
        context: Context,
        apkFile: File,
        expectedSha256: String? = null
    ): Result<Unit> {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            return Result.failure(IllegalStateException("Berkas APK kosong atau tidak valid."))
        }

        if (!expectedSha256.isNullOrBlank()) {
            val actualSha256 = try {
                FileInputStream(apkFile).use(::computeSha256)
            } catch (e: IOException) {
                Log.w(TAG, "Failed to read APK for SHA-256 verification: ${e.message}")
                return Result.failure(IOException("Gagal membaca berkas APK untuk verifikasi checksum.", e))
            }
            if (!actualSha256.equals(expectedSha256.trim(), ignoreCase = true)) {
                return Result.failure(SecurityException("Checksum SHA-256 APK pembaruan tidak cocok."))
            }
        }

        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

        val archiveInfo = try {
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect archive info for ${apkFile.absolutePath}", e)
            null
        } ?: return Result.failure(SecurityException("Berkas APK pembaruan rusak atau bukan paket Android yang valid."))

        if (archiveInfo.packageName != context.packageName) {
            return Result.failure(SecurityException("ID paket APK pembaruan tidak cocok (${archiveInfo.packageName})."))
        }

        val installedSigners = getPackageCertDigests(pm, context.packageName, flags)
        val archiveSigners = extractCertDigests(archiveInfo)
        if (installedSigners.isEmpty()) {
            return Result.failure(SecurityException("Sertifikat aplikasi terpasang tidak tersedia untuk verifikasi pembaruan."))
        }
        if (archiveSigners.isEmpty() || archiveSigners.none { it in installedSigners }) {
            return Result.failure(SecurityException("Tanda tangan sertifikat APK pembaruan tidak cocok dengan aplikasi terpasang."))
        }

        return Result.success(Unit)
    }

    fun getPackageCertDigests(pm: PackageManager, packageName: String, flags: Int): Set<String> {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags)
            }
            extractCertDigests(info)
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun extractCertDigests(info: PackageInfo): Set<String> {
        val certBytesList: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            val signers = signingInfo?.apkContentsSigners ?: signingInfo?.signingCertificateHistory
            signers?.map { it.toByteArray() }.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        return certBytesList.mapNotNull { bytes ->
            runCatching {
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                digest.joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }.toSet()
    }

    fun resolveValidatedAssetUrl(
        initialUrl: String,
        allowedHosts: Set<String> = GitHubReleaseParser.ALLOWED_ASSET_HOSTS
    ): Result<String> {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!GitHubReleaseParser.isAllowedGitHubHttpsUrl(currentUrl, allowedHosts)) {
                return Result.failure(SecurityException("Host tujuan pembaruan tidak dipercaya."))
            }
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty(
                        "User-Agent",
                        "SwiftGrab/${SemVerComparator.normalizeVersion(BuildConfig.VERSION_NAME)}"
                    )
                }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")?.trim()
                        ?: return Result.failure(SecurityException("Redirect pembaruan tidak memiliki header Location."))
                    currentUrl = URI(currentUrl).resolve(location).toString()
                    continue
                }
                return if (code in 200..299 || code == HttpURLConnection.HTTP_BAD_METHOD) {
                    Result.success(currentUrl)
                } else {
                    Result.failure(IOException("Gagal mengakses berkas pembaruan (HTTP $code)."))
                }
            } catch (e: Exception) {
                return Result.failure(e)
            } finally {
                connection?.disconnect()
            }
        }
        return Result.failure(SecurityException("Terlalu banyak pengalihan saat memverifikasi URL pembaruan."))
    }

    fun lookupChecksum(checksumsUrl: String?, assetFileName: String?): ChecksumLookupResult {
        if (checksumsUrl.isNullOrBlank()) return ChecksumLookupResult.NotConfigured
        if (assetFileName.isNullOrBlank()) {
            return ChecksumLookupResult.Failed("Nama aset APK untuk verifikasi checksum tidak tersedia.")
        }
        val sha = fetchExpectedSha256(checksumsUrl, assetFileName)
            ?: return ChecksumLookupResult.Failed(
                "Gagal mengambil atau mencocokkan checksums.txt. Periksa koneksi lalu coba verifikasi ulang."
            )
        return ChecksumLookupResult.Found(sha)
    }

    fun fetchExpectedSha256(checksumsUrl: String, assetFileName: String): String? {
        var currentUrl = checksumsUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!GitHubReleaseParser.isAllowedGitHubHttpsUrl(currentUrl, GitHubReleaseParser.ALLOWED_ASSET_HOSTS)) {
                return null
            }
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty(
                        "User-Agent",
                        "SwiftGrab/${SemVerComparator.normalizeVersion(BuildConfig.VERSION_NAME)}"
                    )
                }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")?.trim() ?: return null
                    currentUrl = URI(currentUrl).resolve(location).toString()
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) return null
                val body = connection.inputStream.use { readTextBounded(it, MAX_CHECKSUMS_RESPONSE_BYTES) }
                return GitHubReleaseParser.parseChecksumForAsset(body, assetFileName)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to fetch checksums.txt: ${e.message}")
                return null
            } finally {
                connection?.disconnect()
            }
        }
        return null
    }

    fun computeSha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun readTextBounded(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Respons melebihi batas ukuran maksimum ($maxBytes bytes).")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
